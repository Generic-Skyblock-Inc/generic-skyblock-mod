package dev.gsm

import dev.gsm.features.dungeons.pathfinding.SecretPathfinding
import dev.gsm.features.general.ChatImagePreview
import dev.gsm.features.general.UpdateChecker
import dev.gsm.ui.skija.SkijaNatives
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents
import org.slf4j.LoggerFactory
import java.util.concurrent.atomic.AtomicBoolean

internal object CoreShutdown {
    private val logger = LoggerFactory.getLogger(CoreShutdown::class.java)
    private val stopActions = mutableListOf<() -> Unit>()
    private val stopped = AtomicBoolean()

    init {
        ClientLifecycleEvents.CLIENT_STOPPING.register { run() }
    }

    fun onStop(action: () -> Unit) {
        synchronized(stopActions) { stopActions.add(action) }
    }

    fun unload() {
        step("update checker", UpdateChecker::close)
        run()
    }

    private fun run() {
        if (!stopped.compareAndSet(false, true)) return
        step("chat image previews", ChatImagePreview::close)
        step("secret pathfinding", SecretPathfinding::close)
        step("skija natives", SkijaNatives::close)
        synchronized(stopActions) { stopActions.toList() }.forEach { step("stop hook", it) }
    }

    private fun step(name: String, action: () -> Unit) {
        try {
            action()
        } catch (failure: Exception) {
            logger.warn("Could not shut down {}", name, failure)
        } catch (failure: LinkageError) {
            logger.warn("Could not shut down {}", name, failure)
        }
    }
}
