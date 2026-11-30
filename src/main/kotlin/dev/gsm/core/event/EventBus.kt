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
        val handle: (GsmEvent) -> Unit,
    ) {
        val reportedFailure = AtomicBoolean()
    }

    private class Snapshot(val entries: Array<Listener>, val scopedCount: Int)

    private val listeners = ConcurrentHashMap<Class<out GsmEvent>, Snapshot>()
    private val registrationLock = Any()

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
        @Suppress("UNCHECKED_CAST")
        val listener = Listener(priority, islandScope?.toSet(), enabledCheck, handler as (GsmEvent) -> Unit)
        synchronized(registrationLock) {
            val previous = listeners[type] ?: emptySnapshot
            val entries = previous.entries
            var index = 0
            while (index < entries.size && entries[index].priority >= priority) index++
            val updated = Array(entries.size + 1) { position ->
                when {
                    position < index -> entries[position]
                    position == index -> listener
                    else -> entries[position - 1]
                }
            }
            val scopedCount = previous.scopedCount + if (islandScope == null) 0 else 1
            listeners[type] = Snapshot(updated, scopedCount)
        }
        return AutoCloseable { unsubscribe(type, listener) }
    }

    private fun unsubscribe(type: Class<out GsmEvent>, listener: Listener) {
        synchronized(registrationLock) {
            val previous = listeners[type] ?: return
            val entries = previous.entries
            val index = entries.indexOf(listener)
            if (index < 0) return
            if (entries.size == 1) {
                listeners.remove(type)
            } else {
                val updated = Array(entries.size - 1) { position ->
                    entries[if (position < index) position else position + 1]
                }
                val scopedCount = previous.scopedCount - if (listener.islands == null) 0 else 1
                listeners[type] = Snapshot(updated, scopedCount)
            }
        }
    }

    inline fun <reified T : GsmEvent> hasSubscribers(): Boolean = hasSubscribers(T::class.java)

    fun hasSubscribers(type: Class<out GsmEvent>): Boolean = listeners.containsKey(type)

    fun post(event: GsmEvent) {
        val snapshot = listeners[event.javaClass] ?: return
        val entries = snapshot.entries
        if (snapshot.scopedCount == 0) {
            for (index in entries.indices) dispatch(entries[index], event)
            return
        }

        val island = currentIsland()
        for (index in entries.indices) {
            val listener = entries[index]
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
        val message = "Event handler ${listener.handle.javaClass.name} failed for ${event.javaClass.simpleName}"
        if (listener.reportedFailure.compareAndSet(false, true)) {
            logger.warn(message, failure)
        } else {
            logger.debug(message, failure)
        }
    }

    private companion object {
        val emptySnapshot = Snapshot(emptyArray(), 0)
        val logger = LoggerFactory.getLogger(EventBus::class.java)
    }
}
