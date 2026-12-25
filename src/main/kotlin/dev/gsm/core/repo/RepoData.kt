package dev.gsm.core.repo

import dev.gsm.core.config.GsmPaths
import dev.gsm.core.net.BoundedBody
import dev.gsm.core.net.newHttpClient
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
import java.net.URLEncoder
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean

internal fun repoSourceDir(source: GsmPaths.() -> Path): Path = GsmPaths.default.run { resolveRepoSource(source()) }

class RepoData internal constructor(
    private val baseUrl: String,
    cacheDir: () -> Path,
    private val clock: () -> Long,
    dispatcher: CoroutineDispatcher,
) : AutoCloseable {
    constructor(baseUrl: String, cacheDir: () -> Path) : this(baseUrl, cacheDir, System::currentTimeMillis, Dispatchers.IO)

    private val logger = LoggerFactory.getLogger(RepoData::class.java)
    private val cacheRoot by lazy(cacheDir)
    private val lifetime = SupervisorJob()
    private val scope = CoroutineScope(lifetime + dispatcher)
    private val client = lazy { newHttpClient() }
    private val closed = AtomicBoolean()

    init {
        lifetime.invokeOnCompletion {
            if (client.isInitialized()) client.value.shutdownNow()
        }
    }

    fun <T : Any> file(path: String, parse: (String) -> T): RepoFile<T> {
        requireValidPath(path)
        return RepoFile(path, "", path, parse, { body, _ -> body }, parse, RepoSchedule.MAX_AGE_MILLIS)
    }

    fun <T : Any> file(
        path: String, parse: (String) -> T, cache: CompactCache<T>, query: Map<String, String> = emptyMap(),
        maxAgeMillis: Long = RepoSchedule.MAX_AGE_MILLIS,
    ): RepoFile<T> {
        requireValidPath(path)
        requireValidPath(cache.path)
        require(cache.path != path) { "Compact cache must not replace the raw repo path: $path" }
        val encoded = query.entries.joinToString("&") { (key, value) -> "${encode(key)}=${encode(value)}" }
        return RepoFile(path, encoded, cache.path, parse, { _, parsed -> cache.encode(parsed) }, cache.decode, maxAgeMillis)
    }

    private fun encode(part: String): String = URLEncoder.encode(part, StandardCharsets.UTF_8)

    private fun requireValidPath(path: String) = require(FILE_PATH.matches(path) && ".." !in path) { "Invalid repo path: $path" }

    override fun close() {
        if (closed.compareAndSet(false, true)) scope.cancel()
    }

    inner class RepoFile<T : Any> internal constructor(
        val path: String,
        private val query: String,
        private val cacheFile: String,
        private val parse: (String) -> T,
        private val storedForm: (body: String, parsed: T) -> String,
        private val readStored: (String) -> T,
        private val maxAgeMillis: Long,
    ) {
        private val loading = AtomicBoolean()

        @Volatile
        private var current: T? = null

        @Volatile
        private var fetchedAt: Long? = null

        @Volatile
        private var etag: String? = null

        @Volatile
        private var cacheChecked = false

        @Volatile
        private var nextCheckAt = 0L

        val value: T?
            get() {
                refreshIfDue()
                return current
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

        private suspend fun load() {
            if (!cacheChecked) {
                if (cacheFile != path) deleteRawCache()
                readCache()
                cacheChecked = true
            }
            val now = clock()
            if (!RepoSchedule.isStale(fetchedAt, now, maxAgeMillis)) {
                nextCheckAt = RepoSchedule.nextCheckAfterSuccess(fetchedAt ?: now, maxAgeMillis)
                return
            }
            nextCheckAt = try {
                fetch(now)
                RepoSchedule.nextCheckAfterSuccess(now, maxAgeMillis)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (!closed.get()) logger.warn("Could not refresh repo file {}: {}", path, failure.message)
                RepoSchedule.nextCheckAfterFailure(clock(), maxAgeMillis)
            }
        }

        private fun readCache() {
            try {
                val cached = cachePath()
                val bytes = BoundedBody.readBytes(Files.newInputStream(cached), MAX_BODY_BYTES)
                val content = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
                val modified = Files.getLastModifiedTime(cached).toMillis()
                current = readStored(content)
                fetchedAt = modified
                etag = readEtag()
            } catch (_: NoSuchFileException) {
                return
            } catch (failure: Exception) {
                logger.warn("Ignoring unusable cached repo file {}: {}", path, failure.message)
            }
        }

        private fun readEtag(): String? = try {
            val file = etagPath()
            if (!Files.isRegularFile(file)) null
            else BoundedBody.read(Files.newInputStream(file), MAX_ETAG_BYTES).trim()
                .takeIf { it.isNotEmpty() && '\r' !in it && '\n' !in it }
        } catch (_: Exception) {
            null
        }

        private fun deleteRawCache() {
            try {
                Files.deleteIfExists(cacheRoot.resolve(path))
            } catch (failure: Exception) {
                if (failure !is IOException && failure !is SecurityException) throw failure
                logger.warn("Could not delete old cached repo file {}: {}", path, failure.message)
            }
        }

        private suspend fun fetch(now: Long) {
            val currentEtag = etag.takeIf { current != null }
            val url = "${baseUrl.trimEnd('/')}/$path" + if (query.isEmpty()) "" else "?$query"
            val request = HttpRequest.newBuilder(URI.create(url))
                .timeout(REQUEST_TIMEOUT)
                .header("User-Agent", USER_AGENT)
                .apply { if (currentEtag != null) header("If-None-Match", currentEtag) }
                .GET()
                .build()
            val response = runInterruptible {
                BoundedBody.send(client.value, request, HttpResponse.BodyHandlers.ofString(Charsets.UTF_8), MAX_BODY_BYTES)
            }
            if (response.statusCode() == 304) {
                check(current != null) { "HTTP 304 without a cached repo file" }
                if (closed.get()) return
                fetchedAt = now
                touchCache(now)
                return
            }
            check(response.statusCode() == 200) { "HTTP ${response.statusCode()}" }
            val body = response.body()
            val responseEtag = response.headers().firstValue("ETag").orElse("").trim()
                .takeIf { it.isNotEmpty() && it.length <= MAX_ETAG_BYTES && '\r' !in it && '\n' !in it }
            val parsed = parse(body)
            if (closed.get()) return
            current = parsed
            fetchedAt = now
            etag = responseEtag
            try {
                storeCache(storedForm(body, parsed), now)
                storeEtag(responseEtag)
            } catch (failure: Exception) {
                logger.warn("Could not cache repo file {}: {}", path, failure.message)
            }
        }

        private fun touchCache(now: Long) {
            try {
                val cached = cachePath()
                if (Files.isRegularFile(cached)) Files.setLastModifiedTime(cached, FileTime.fromMillis(now))
            } catch (failure: Exception) {
                logger.warn("Could not update cached repo file time {}: {}", path, failure.message)
            }
        }

        private fun storeEtag(value: String?) {
            val file = etagPath()
            if (value == null) {
                Files.deleteIfExists(file)
                return
            }
            val bytes = value.toByteArray(Charsets.UTF_8)
            if (!cacheHolds(file, bytes)) JsonFiles.writeAtomic(file, "gsm-repo-", value)
        }

        private fun storeCache(content: String, now: Long) {
            val cached = cachePath()
            val bytes = content.toByteArray(Charsets.UTF_8)
            if (cacheHolds(cached, bytes)) Files.setLastModifiedTime(cached, FileTime.fromMillis(now))
            else JsonFiles.writeAtomic(cached, "gsm-repo-", content)
        }

        private fun cacheHolds(cached: Path, bytes: ByteArray): Boolean =
            Files.isRegularFile(cached) && Files.size(cached) == bytes.size.toLong() && Files.readAllBytes(cached).contentEquals(bytes)

        private fun cachePath(): Path = cacheRoot.resolve(cacheFile)

        private fun etagPath(): Path = cachePath().let { it.resolveSibling("${it.fileName}.etag") }
    }

    private companion object {
        val REQUEST_TIMEOUT: Duration = Duration.ofSeconds(20)
        val FILE_PATH = Regex("[A-Za-z0-9_.-]+(?:/[A-Za-z0-9_.-]+)*")
        const val USER_AGENT = "GenericSkyblockMod"
        const val MAX_BODY_BYTES = 16 * 1024 * 1024
        const val MAX_ETAG_BYTES = 1024
    }
}

class CompactCache<T : Any>(val path: String, val encode: (T) -> String, val decode: (String) -> T)

internal object RepoSchedule {
    val MAX_AGE_MILLIS = Duration.ofDays(1).toMillis()
    val RETRY_MILLIS = Duration.ofHours(1).toMillis()

    fun isStale(fetchedAt: Long?, now: Long, maxAgeMillis: Long = MAX_AGE_MILLIS): Boolean =
        fetchedAt == null || now - fetchedAt !in 0 until maxAgeMillis

    fun nextCheckAfterSuccess(fetchedAt: Long, maxAgeMillis: Long = MAX_AGE_MILLIS): Long = fetchedAt + maxAgeMillis

    fun nextCheckAfterFailure(now: Long, maxAgeMillis: Long = MAX_AGE_MILLIS): Long = now + minOf(RETRY_MILLIS, maxAgeMillis)
}
