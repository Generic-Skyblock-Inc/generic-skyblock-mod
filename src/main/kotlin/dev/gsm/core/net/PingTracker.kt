package dev.gsm.core.net

import dev.gsm.core.event.EventBus
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import net.minecraft.client.Minecraft
import net.minecraft.network.protocol.ping.ServerboundPingRequestPacket
import net.minecraft.util.Util

class PingTracker(private val clock: () -> Long = Util::getMillis) {
    @Volatile
    private var measuredPingMs: Int? = null
    @Volatile
    private var lastSentAtMs: Long = Long.MIN_VALUE

    val lastPingMs: Int? get() = measuredPingMs

    internal fun register(events: EventBus) {
        events.subscribe<ServerDisconnectEvent> { reset() }
        events.subscribe<WorldChangeEvent> { event -> if (event.current == null) reset() }
    }

    internal fun tick(client: Minecraft) {
        val connection = client.connection ?: return
        if (client.player == null || client.isLocalServer) return
        val now = clock()
        if (lastSentAtMs != Long.MIN_VALUE && now - lastSentAtMs < PROBE_INTERVAL_MS) return
        lastSentAtMs = now
        connection.send(ServerboundPingRequestPacket(now))
    }

    internal fun onPongReceived(sentAtMs: Long) {
        val rtt = clock() - sentAtMs
        if (rtt !in 0L..MAX_PING_MS) return
        measuredPingMs = rtt.toInt()
    }

    internal fun reset() {
        measuredPingMs = null
        lastSentAtMs = Long.MIN_VALUE
    }

    private companion object {
        const val PROBE_INTERVAL_MS = 5_000L
        const val MAX_PING_MS = 60_000L
    }
}
