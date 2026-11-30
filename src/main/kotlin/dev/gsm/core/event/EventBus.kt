package dev.gsm.core.event

import dev.gsm.core.skyblock.SkyBlockIsland
import org.slf4j.LoggerFactory
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

class EventBus(private val currentIsland: () -> SkyBlockIsland? = { null }) {
    private class Listener(
        val priority: Int,
        val islands: Set<SkyBlockIsland>?,
        val enabled: () -> Boolean,
        val owner: String,
        val handle: (GsmEvent) -> Unit,
    ) {
        val reportedFailure = AtomicBoolean()
    }

    private val listeners = ConcurrentHashMap<Class<out GsmEvent>, List<Listener>>()

    inline fun <reified T : GsmEvent> subscribe(
        priority: Int = 0,
        islandScope: Set<SkyBlockIsland>? = null,
        noinline enabledCheck: () -> Boolean = { true },
        noinline handler: (T) -> Unit,
    ): AutoCloseable = subscribe(T::class.java, priority, islandScope, enabledCheck, handler)

    fun <T : GsmEvent> subscribe(
        type: Class<T>,
        priority: Int,
        islandScope: Set<SkyBlockIsland>?,
        enabledCheck: () -> Boolean,
        handler: (T) -> Unit,
    ): AutoCloseable {
        val listener = Listener(priority, islandScope?.toSet(), enabledCheck, handler.javaClass.name) { handler(type.cast(it)) }
        listeners.compute(type) { _, existing ->
            (existing.orEmpty() + listener).sortedByDescending(Listener::priority)
        }
        return AutoCloseable {
            listeners.computeIfPresent(type) { _, existing -> (existing - listener).ifEmpty { null } }
        }
    }

    inline fun <reified T : GsmEvent> hasSubscribers(): Boolean = hasSubscribers(T::class.java)

    fun hasSubscribers(type: Class<out GsmEvent>): Boolean = listeners.containsKey(type)

    fun post(event: GsmEvent) {
        val snapshot = listeners[event.javaClass] ?: return
        val island = currentIsland()
        for (listener in snapshot) {
            val scope = listener.islands
            if (scope != null && (island == null || (scope.isNotEmpty() && island !in scope))) continue
            dispatch(listener, event)
        }
    }

    private fun dispatch(listener: Listener, event: GsmEvent) {
        try {
            if (listener.enabled()) listener.handle(event)
        } catch (failure: Exception) {
            report(listener, event, failure)
        }
    }

    private fun report(listener: Listener, event: GsmEvent, failure: Exception) {
        val message = "Event handler ${listener.owner} failed for ${event.javaClass.simpleName}"
        if (listener.reportedFailure.compareAndSet(false, true)) {
            logger.warn(message, failure)
        } else {
            logger.debug(message, failure)
        }
    }

    private companion object {
        val logger = LoggerFactory.getLogger(EventBus::class.java)
    }
}
