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
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean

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
    private val client = lazy { HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build() }
    private val closed = AtomicBoolean()

    init {
        lifetime.invokeOnCompletion {
            if (client.isInitialized()) client.value.shutdownNow()
        }
    }

    fun <T : Any> file(path: String, parse: (String) -> T): RepoFile<T> {
        require(path.isNotBlank() && !path.startsWith("/") && ".." !in path) { "Invalid repo path: $path" }
        return RepoFile(path, parse)
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) scope.cancel()
    }

    inner class RepoFile<T : Any> internal constructor(val path: String, private val parse: (String) -> T) {
        private val loading = AtomicBoolean()

        @Volatile
        private var current: T? = null

        @Volatile
        private var fetchedAt: Long? = null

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
                readCache()
                cacheChecked = true
            }
            val now = clock()
            if (!RepoSchedule.isStale(fetchedAt, now)) {
                nextCheckAt = RepoSchedule.nextCheckAfterSuccess(fetchedAt ?: now)
                return
            }
            nextCheckAt = try {
                fetch(now)
                RepoSchedule.nextCheckAfterSuccess(now)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (!closed.get()) logger.warn("Could not refresh repo file {}: {}", path, failure.message)
                RepoSchedule.nextCheckAfterFailure(now)
            }
        }

        private fun readCache() {
            val cached = cachePath()
            val content = try {
                Files.readString(cached)
            } catch (_: NoSuchFileException) {
                return
            } catch (failure: Exception) {
                logger.warn("Could not read cached repo file {}: {}", path, failure.message)
                return
            }
            try {
                current = parse(content)
                fetchedAt = Files.getLastModifiedTime(cached).toMillis()
            } catch (failure: Exception) {
                logger.warn("Ignoring unusable cached repo file {}: {}", path, failure.message)
            }
        }

        private suspend fun fetch(now: Long) {
            val request = HttpRequest.newBuilder(URI.create("${baseUrl.trimEnd('/')}/$path"))
                .timeout(REQUEST_TIMEOUT)
                .header("User-Agent", USER_AGENT)
                .GET()
                .build()
            val body = runInterruptible {
                val response = client.value.send(request, HttpResponse.BodyHandlers.ofInputStream())
                if (response.statusCode() != 200) {
                    response.body().close()
                    error("HTTP ${response.statusCode()}")
                }
                BoundedBody.read(response.body(), MAX_BODY_BYTES)
            }
            val parsed = parse(body)
            if (closed.get()) return
            current = parsed
            fetchedAt = now
            try {
                JsonFiles.writeAtomic(cachePath(), "gsm-repo-", body)
            } catch (failure: Exception) {
                logger.warn("Could not cache repo file {}: {}", path, failure.message)
            }
        }

        private fun cachePath(): Path = cacheRoot.resolve(path)
    }

    private companion object {
        val CONNECT_TIMEOUT: Duration = Duration.ofSeconds(10)
        val REQUEST_TIMEOUT: Duration = Duration.ofSeconds(20)
        const val USER_AGENT = "GenericSkyblockMod"
        const val MAX_BODY_BYTES = 16 * 1024 * 1024
    }
}

internal object RepoSchedule {
    val MAX_AGE_MILLIS = Duration.ofDays(1).toMillis()
    val RETRY_MILLIS = Duration.ofHours(1).toMillis()

    fun isStale(fetchedAt: Long?, now: Long): Boolean = fetchedAt == null || now - fetchedAt !in 0 until MAX_AGE_MILLIS

    fun nextCheckAfterSuccess(fetchedAt: Long): Long = fetchedAt + MAX_AGE_MILLIS

    fun nextCheckAfterFailure(now: Long): Long = now + RETRY_MILLIS
}
