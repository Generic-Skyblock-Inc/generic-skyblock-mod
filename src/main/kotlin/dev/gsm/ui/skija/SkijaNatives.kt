package dev.gsm.ui.skija

import io.github.humbleui.skija.impl.Library
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.components.toasts.SystemToast
import net.minecraft.network.chat.Component
import org.slf4j.LoggerFactory
import java.util.concurrent.atomic.AtomicBoolean

object SkijaNatives {
    sealed interface State {
        data object Pending : State
        data object Ready : State
        data class Unavailable(val reason: String) : State
    }

    private const val TOAST_MS = 10_000L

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

    private fun prepare() {
        val system = "${System.getProperty("os.name")} ${System.getProperty("os.arch")}"
        try {
            val source = SkijaNativeLoader.load()
            state = State.Ready
            logger.info("skija natives ready for {} from {}", system, source)
        } catch (failure: InterruptedException) {
            Thread.currentThread().interrupt()
            fail("$system: native installation interrupted")
        } catch (failure: Exception) {
            fail("$system: $failure")
        } catch (failure: LinkageError) {
            fail("$system: $failure")
        }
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
}
