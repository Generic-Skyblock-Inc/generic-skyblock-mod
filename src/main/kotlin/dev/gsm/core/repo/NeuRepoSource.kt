package dev.gsm.core.repo

import dev.gsm.core.net.BoundedBody
import dev.gsm.util.JsonFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import org.slf4j.LoggerFactory
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.attribute.FileTime
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class NeuRepoSource internal constructor(
    private val archiveUrl: String,
    cacheDir: () -> Path,
    private val clock: () -> Long,
    dispatcher: CoroutineDispatcher,
    private val archiveFilter: NeuRepoIndexBuilder = NeuRepoIndexBuilder(),
) : AutoCloseable {
    constructor(archiveUrl: String, cacheDir: () -> Path) : this(archiveUrl, cacheDir, System::currentTimeMillis, Dispatchers.IO)

    sealed interface Status {
        data object Idle : Status
        data object Loading : Status
        data object Ready : Status
        data class Failed(val message: String) : Status
        data object Closed : Status
    }

    private val logger = LoggerFactory.getLogger(NeuRepoSource::class.java)
    private val cacheRoot by lazy(cacheDir)
    private val lifetime = SupervisorJob()
    private val scope = CoroutineScope(lifetime + dispatcher)
    private val client = lazy {
        HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).followRedirects(HttpClient.Redirect.NORMAL).build()
    }
    private val closed = AtomicBoolean()
    private val loading = AtomicBoolean()

    @Volatile
    private var current: NeuRepoIndex? = null

    @Volatile
    private var checkedAt: Long? = null

    @Volatile
    private var cacheChecked = false

    @Volatile
    private var nextCheckAt = 0L

    @Volatile
    private var lastFailure: Status.Failed? = null

    init {
        lifetime.invokeOnCompletion {
            if (client.isInitialized()) client.value.shutdownNow()
        }
    }

    val index: NeuRepoIndex?
        get() {
            refreshIfDue()
            return current
        }

    val status: Status
        get() = when {
            closed.get() -> Status.Closed
            current != null -> Status.Ready
            loading.get() -> Status.Loading
            else -> lastFailure ?: Status.Idle
        }

    fun refreshIfDue() {
        if (closed.get() || clock() < nextCheckAt || !loading.compareAndSet(false, true)) return
        if (clock() < nextCheckAt) {
            loading.set(false)
            return
        }
        scope.launch {
            try {
                load()
            } finally {
                loading.set(false)
            }
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) scope.cancel()
    }

    private suspend fun load() {
        if (!cacheChecked) {
            runInterruptible {
                deleteStaleTemps()
                readCache()
            }
            cacheChecked = true
        }
        val now = clock()
        if (!RepoSchedule.isStale(checkedAt, now)) {
            nextCheckAt = RepoSchedule.nextCheckAfterSuccess(checkedAt ?: now)
            return
        }
        nextCheckAt = try {
            refresh(now)
            lastFailure = null
            RepoSchedule.nextCheckAfterSuccess(now)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (!closed.get()) {
                val message = failure.message?.takeIf(String::isNotBlank) ?: failure.javaClass.simpleName
                lastFailure = Status.Failed(message)
                logger.warn("Could not refresh NEU repo: {}", message)
            }
            RepoSchedule.nextCheckAfterFailure(clock())
        }
    }

    private fun readCache() {
        try {
            val archive = archivePath()
            if (!Files.isRegularFile(archive)) return
            if (Files.size(archive) > MAX_ARCHIVE_BYTES) throw IOException("Cached NEU repo archive exceeds the size limit")
            val marker = versionPath()
            val reusable = Files.isRegularFile(marker) && !prunedEntriesNowRead(archive)
            val version = if (reusable) BoundedBody.read(Files.newInputStream(marker), MAX_VERSION_BYTES).trim() else ""
            val modified = if (reusable) Files.getLastModifiedTime(marker).toMillis() else null
            current = parse(archive, version)
            checkedAt = modified
        } catch (interrupted: InterruptedException) {
            throw interrupted
        } catch (failure: Exception) {
            logger.warn("Ignoring unusable cached NEU repo: {}", failure.message)
        }
    }

    private fun deleteStaleTemps() {
        try {
            val directory = archivePath().parent
            if (!Files.isDirectory(directory)) return
            val cutoff = clock() - STALE_TEMP_MILLIS
            Files.newDirectoryStream(directory, "$TEMP_PREFIX*").use { temps ->
                for (temp in temps) {
                    if (Files.getLastModifiedTime(temp).toMillis() < cutoff) Files.deleteIfExists(temp)
                }
            }
        } catch (failure: Exception) {
            if (failure !is IOException && failure !is SecurityException) throw failure
            logger.warn("Could not delete stale NEU repo temp files: {}", failure.message)
        }
    }

    private suspend fun refresh(now: Long) {
        val directory = archivePath().parent
        Files.createDirectories(directory)
        val download = Files.createTempFile(directory, TEMP_PREFIX, ".zip")
        val pruned = Files.createTempFile(directory, TEMP_PREFIX, ".zip")
        try {
            val version = runInterruptible { download(download) }
            if (version == null) {
                check(current != null) { "HTTP 304 without a cached NEU repo" }
                checkedAt = now
                touchVersion(now)
                return
            }
            runInterruptible { prune(download, pruned) }
            val parsed = runInterruptible { parse(pruned, version) }
            if (closed.get()) return
            current = parsed
            checkedAt = now
            storeCache(pruned, version)
        } finally {
            Files.deleteIfExists(download)
            Files.deleteIfExists(pruned)
        }
    }

    private fun prune(source: Path, target: Path) {
        val dropped = ArrayList<String>()
        var remaining = MAX_EXPANDED_BYTES
        ZipFile(source.toFile()).use { zip ->
            ZipOutputStream(Files.newOutputStream(target)).use { output ->
                for (entry in zip.entries()) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    if (entry.isDirectory) continue
                    if (!isKept(entry.name)) {
                        dropped += entry.name
                        continue
                    }
                    val content = BoundedBody.readBytes(zip.getInputStream(entry), minOf(MAX_ENTRY_BYTES, remaining))
                    remaining -= content.size
                    output.putNextEntry(ZipEntry(entry.name))
                    output.write(content)
                    output.closeEntry()
                }
                output.putNextEntry(ZipEntry(PRUNED_ENTRIES))
                output.write(dropped.joinToString("\n").toByteArray(Charsets.UTF_8))
                output.closeEntry()
            }
        }
    }

    private fun prunedEntriesNowRead(archive: Path): Boolean = ZipFile(archive.toFile()).use { zip ->
        val pruned = zip.getEntry(PRUNED_ENTRIES) ?: return false
        BoundedBody.read(zip.getInputStream(pruned), MAX_PRUNED_LIST_BYTES).lineSequence().any(::isKept)
    }

    private fun isKept(entryName: String): Boolean {
        val path = entryName.substringAfter('/', "")
        return path.startsWith(OVERLAY_DIRECTORY) || archiveFilter.accepts(path)
    }

    private fun download(target: Path): String? {
        val request = HttpRequest.newBuilder(URI.create(archiveUrl))
            .timeout(REQUEST_TIMEOUT)
            .header("User-Agent", USER_AGENT)
            .apply { current?.version?.takeIf(String::isNotEmpty)?.let { header("If-None-Match", it) } }
            .GET()
            .build()
        val handler = HttpResponse.BodyHandler { info ->
            if (info.statusCode() == 200) HttpResponse.BodySubscribers.ofFile(target)
            else HttpResponse.BodySubscribers.replacing(target)
        }
        val response = BoundedBody.send(client.value, request, handler, MAX_ARCHIVE_BYTES, DOWNLOAD_TIMEOUT)
        return when (response.statusCode()) {
            304 -> null
            200 -> response.headers().firstValue("ETag").orElse("")
            else -> error("HTTP ${response.statusCode()}")
        }
    }

    private fun parse(archive: Path, version: String): NeuRepoIndex {
        val (index, skipped) = NeuRepoParser.readArchive(archive, version)
        if (skipped > 0) logger.warn("Skipped {} unreadable NEU repo files", skipped)
        logger.info("Loaded NEU repo: {} items, {} recipes", index.items.size, index.recipes.size)
        return index
    }

    private fun storeCache(archive: Path, version: String) {
        try {
            Files.deleteIfExists(versionPath())
            try {
                Files.move(archive, archivePath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(archive, archivePath(), REPLACE_EXISTING)
            }
            JsonFiles.writeAtomic(versionPath(), TEMP_PREFIX, version)
        } catch (failure: Exception) {
            logger.warn("Could not cache NEU repo: {}", failure.message)
        }
    }

    private fun touchVersion(now: Long) {
        try {
            val marker = versionPath()
            if (!Files.isRegularFile(marker)) return
            Files.setLastModifiedTime(marker, FileTime.fromMillis(now))
        } catch (failure: Exception) {
            logger.warn("Could not update NEU repo cache time: {}", failure.message)
        }
    }

    private fun archivePath(): Path = cacheRoot.resolve("neu/NotEnoughUpdates-REPO.zip")

    private fun versionPath(): Path = cacheRoot.resolve("neu/version.txt")

    private companion object {
        val CONNECT_TIMEOUT: Duration = Duration.ofSeconds(10)
        val REQUEST_TIMEOUT: Duration = Duration.ofSeconds(30)
        val DOWNLOAD_TIMEOUT: Duration = Duration.ofMinutes(5)
        const val USER_AGENT = "GenericSkyblockMod"
        const val MAX_ARCHIVE_BYTES = 256 * 1024 * 1024
        const val MAX_VERSION_BYTES = 1024
        const val MAX_ENTRY_BYTES = 8 * 1024 * 1024
        const val MAX_EXPANDED_BYTES = 512 * 1024 * 1024
        const val MAX_PRUNED_LIST_BYTES = 8 * 1024 * 1024
        const val PRUNED_ENTRIES = "gsm-pruned-entries.txt"
        const val TEMP_PREFIX = "gsm-neu-"
        const val OVERLAY_DIRECTORY = "itemsOverlay/"
        val STALE_TEMP_MILLIS = Duration.ofHours(1).toMillis()
    }
}
