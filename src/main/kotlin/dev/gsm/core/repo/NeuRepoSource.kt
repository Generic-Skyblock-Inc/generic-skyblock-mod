package dev.gsm.core.repo

import dev.gsm.util.JsonFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeout
import org.slf4j.LoggerFactory
import java.io.IOException
import java.io.InputStream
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

class NeuRepoSource internal constructor(
    private val archiveUrl: String,
    cacheDir: () -> Path,
    private val clock: () -> Long,
    dispatcher: CoroutineDispatcher,
) : AutoCloseable {
    constructor(archiveUrl: String, cacheDir: () -> Path) : this(archiveUrl, cacheDir, System::currentTimeMillis, Dispatchers.IO)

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

    fun refreshIfDue() {
        if (closed.get() || clock() < nextCheckAt || !loading.compareAndSet(false, true)) return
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
            runInterruptible { readCache() }
            cacheChecked = true
        }
        val now = clock()
        if (!RepoSchedule.isStale(checkedAt, now)) {
            nextCheckAt = RepoSchedule.nextCheckAfterSuccess(checkedAt ?: now)
            return
        }
        nextCheckAt = try {
            refresh(now)
            RepoSchedule.nextCheckAfterSuccess(now)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (!closed.get()) logger.warn("Could not refresh NEU repo: {}", failure.message)
            RepoSchedule.nextCheckAfterFailure(now)
        }
    }

    private fun readCache() {
        val archive = archivePath()
        val marker = versionPath()
        if (!Files.isRegularFile(archive) || !Files.isRegularFile(marker)) return
        try {
            val version = Files.readString(marker).trim()
            current = parse(archive, version)
            checkedAt = Files.getLastModifiedTime(marker).toMillis()
        } catch (failure: Exception) {
            logger.warn("Ignoring unusable cached NEU repo: {}", failure.message)
        }
    }

    private suspend fun refresh(now: Long) {
        Files.createDirectories(archivePath().parent)
        val download = Files.createTempFile(archivePath().parent, "gsm-neu-", ".zip")
        try {
            val version = withTimeout(DOWNLOAD_TIMEOUT.toMillis()) { runInterruptible { download(download) } }
            if (version == null) {
                checkedAt = now
                touchVersion(now)
                return
            }
            val parsed = runInterruptible { parse(download, version) }
            if (closed.get()) return
            current = parsed
            checkedAt = now
            storeCache(download, version)
        } finally {
            Files.deleteIfExists(download)
        }
    }

    private fun download(target: Path): String? {
        val request = HttpRequest.newBuilder(URI.create(archiveUrl))
            .timeout(REQUEST_TIMEOUT)
            .header("User-Agent", USER_AGENT)
            .apply { current?.version?.takeIf(String::isNotEmpty)?.let { header("If-None-Match", it) } }
            .GET()
            .build()
        val response = client.value.send(request, HttpResponse.BodyHandlers.ofInputStream())
        response.body().use { body ->
            when (response.statusCode()) {
                304 -> return null
                200 -> copyBounded(body, target)
                else -> error("HTTP ${response.statusCode()}")
            }
        }
        return response.headers().firstValue("ETag").orElse("")
    }

    private fun copyBounded(input: InputStream, target: Path) {
        Files.newOutputStream(target).use { output ->
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > MAX_ARCHIVE_BYTES) throw IOException("NEU repo archive is over $MAX_ARCHIVE_BYTES bytes")
                output.write(buffer, 0, read)
            }
        }
    }

    private fun parse(archive: Path, version: String): NeuRepoIndex {
        val (index, skipped) = NeuRepoParser.readArchive(archive, version)
        if (skipped > 0) logger.warn("Skipped {} unreadable NEU repo files", skipped)
        logger.info("Loaded NEU repo: {} items, {} recipes", index.items.size, index.recipes.size)
        return index
    }

    private fun storeCache(download: Path, version: String) {
        try {
            try {
                Files.move(download, archivePath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(download, archivePath(), REPLACE_EXISTING)
            }
            JsonFiles.writeAtomic(versionPath(), "gsm-neu-", version)
        } catch (failure: Exception) {
            logger.warn("Could not cache NEU repo: {}", failure.message)
        }
    }

    private fun touchVersion(now: Long) {
        try {
            Files.setLastModifiedTime(versionPath(), FileTime.fromMillis(now))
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
        const val MAX_ARCHIVE_BYTES = 256L * 1024 * 1024
    }
}
