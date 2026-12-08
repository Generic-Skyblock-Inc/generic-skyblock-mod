package dev.gsm.ui.skija

import io.github.humbleui.skija.impl.Library
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.components.toasts.SystemToast
import net.minecraft.network.chat.Component
import org.slf4j.LoggerFactory
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object SkijaNatives {
    sealed interface State {
        data object Pending : State
        data object Ready : State
        data class Unavailable(val reason: String) : State
    }

    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 30_000
    private const val DOWNLOAD_TIMEOUT_SECONDS = 60L
    private const val MAX_JAR_BYTES = 64L * 1024 * 1024
    private const val TOAST_MS = 10_000L
    private const val LIBRARY_PATH_PROPERTY = "skija.library.path"

    private val logger = LoggerFactory.getLogger(SkijaNatives::class.java)
    private val started = AtomicBoolean()

    @Volatile
    private var worker: Thread? = null

    @Volatile
    var state: State = State.Pending
        private set

    val isReady: Boolean get() = state == State.Ready

    fun start() {
        if (!started.compareAndSet(false, true)) return
        if (Library._loaded) {
            state = State.Ready
            return
        }
        worker = Thread(::prepare, "gsm-skija-natives").apply { isDaemon = true }.also(Thread::start)
    }

    internal fun close() {
        worker?.interrupt()
    }

    internal fun cacheDir(gameDir: Path, platform: SkijaPlatform): Path =
        gameDir.resolve("gsm/natives/skija-$SKIJA_VERSION/${platform.id}")

    private fun prepare() {
        val osName = System.getProperty("os.name")
        val osArch = System.getProperty("os.arch")
        val platform = SkijaPlatform.detect(osName, osArch)
        if (platform == null) {
            fail("unsupported platform $osName $osArch")
            return
        }
        try {
            val source = installAndLoad(FabricLoader.getInstance().gameDir, platform)
            state = State.Ready
            logger.info("skija natives ready for {} from {}", platform.id, source.label)
        } catch (failure: InterruptedException) {
            Thread.currentThread().interrupt()
            fail("${platform.id}: native installation interrupted")
        } catch (failure: Exception) {
            fail("${platform.id}: $failure")
        } catch (failure: LinkageError) {
            fail("${platform.id}: $failure")
        }
    }

    internal fun installAndLoad(gameDir: Path, platform: SkijaPlatform): NativeSource {
        val dir = cacheDir(gameDir, platform).toAbsolutePath()
        val source = SkijaNativeInstaller(::fetchOverHttps).install(platform, dir)
        synchronized(Library::class.java) {
            val previous = System.setProperty(LIBRARY_PATH_PROPERTY, dir.toString())
            try {
                Library.load()
            } finally {
                if (previous == null) System.clearProperty(LIBRARY_PATH_PROPERTY)
                else System.setProperty(LIBRARY_PATH_PROPERTY, previous)
            }
        }
        return source
    }

    private fun fail(reason: String) {
        state = State.Unavailable(reason)
        logger.warn("skija natives unavailable, gsm menus and skija hud elements are off: {}", reason)
        val client = Minecraft.getInstance()
        client.execute {
            SystemToast.add(
                client.gui.toastManager(), SystemToast.SystemToastId(TOAST_MS),
                Component.literal("gsm menus unavailable"), Component.literal("couldnt load skija natives, check the log"),
            )
        }
    }

    private fun fetchOverHttps(uri: URI, target: Path) {
        require(uri.scheme == "https") { "refusing non-https native download $uri" }
        val connection = uri.toURL().openConnection() as HttpURLConnection
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = READ_TIMEOUT_MS
        connection.instanceFollowRedirects = false
        connection.setRequestProperty("User-Agent", "gsm-mod")
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(DOWNLOAD_TIMEOUT_SECONDS)
        try {
            val status = connection.responseCode
            if (status != HttpURLConnection.HTTP_OK) throw IOException("http $status from $uri")
            if (connection.contentLengthLong > MAX_JAR_BYTES) throw IOException("skija jar too large: ${connection.contentLengthLong} bytes")
            connection.inputStream.use { input -> Files.newOutputStream(target).use { copyBounded(input, it, deadline) } }
        } finally {
            connection.disconnect()
        }
    }

    private fun copyBounded(input: InputStream, output: OutputStream, deadline: Long) {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            if (System.nanoTime() - deadline >= 0) throw SocketTimeoutException("skija download timed out")
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val read = input.read(buffer)
            if (read < 0) return
            total += read
            if (total > MAX_JAR_BYTES) throw IOException("skija jar exceeds $MAX_JAR_BYTES bytes")
            output.write(buffer, 0, read)
        }
    }
}
