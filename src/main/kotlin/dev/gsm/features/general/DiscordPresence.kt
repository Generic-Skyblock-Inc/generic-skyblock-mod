package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.util.ClientFeedback
import net.minecraft.client.Minecraft
import org.slf4j.LoggerFactory
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.LockSupport

@GsmFeature
internal object DiscordPresence : Feature(
    "discord_presence", "Discord Presence", "shows your island and purse, bits or area on discord", Category.GENERAL,
) {
    private const val UPDATE_TICKS = 40

    private val applicationId = text("application_id", "Discord application id").describedAs("from discord.com/developers")
    private val secondLine = dropdown("second_line", "Second line", PresenceLine.entries.map(PresenceLine::label), PresenceLine.PURSE.label)
    private val customText = text("custom_text", "custom text").describedAs("shown when second line is custom text")
    private val showTimer = toggle("show_timer", "show time played", true)

    private val worker = DiscordPresenceWorker()
    private var ticks = 0
    private var startedAtEpochSeconds: Long? = null
    private var warnedId: String? = null

    init {
        GsmMod.events.subscribe<ClientTickEvent>(enabledCheck = { enabled }) { if (++ticks % UPDATE_TICKS == 0) publish() }
        GsmMod.events.subscribe<ServerDisconnectEvent>(enabledCheck = { enabled }) { publish() }
    }

    override fun onEnable() {
        ticks = 0
        worker.start()
        publish()
    }

    override fun onDisable() {
        worker.stop()
        startedAtEpochSeconds = null
    }

    private fun publish() {
        val id = applicationId.value.trim()
        if (!DiscordPresenceLogic.validApplicationId(id)) {
            if (warnedId != id && Minecraft.getInstance().player != null) {
                ClientFeedback.sendClientMessage("discord presence needs a valid discord application id")
                warnedId = id
            }
            worker.publish(null)
            return
        }
        warnedId = null
        val state = GsmMod.skyBlock
        if (!state.onHypixel || !state.inSkyBlock) {
            startedAtEpochSeconds = null
            worker.publish(DiscordPresenceWorker.Request(id, null))
            return
        }
        val started = startedAtEpochSeconds ?: (System.currentTimeMillis() / 1000).also { startedAtEpochSeconds = it }
        val island = state.island.takeIf { it != SkyBlockIsland.UNKNOWN }?.displayName ?: state.area
        val line = PresenceLine.entries.firstOrNull { it.label == secondLine.value } ?: PresenceLine.PURSE
        val snapshot = PresenceSnapshot(island, state.area, state.purse, state.bits, started.takeIf { showTimer.value }, customText.value)
        worker.publish(DiscordPresenceWorker.Request(id, DiscordPresenceLogic.activity(snapshot, line)))
    }
}

internal class DiscordPresenceWorker(private val connect: (String) -> DiscordIpcClient? = ::connectToDiscord) {
    data class Request(val applicationId: String, val activity: PresenceActivity?)

    private val logger = LoggerFactory.getLogger(DiscordPresenceWorker::class.java)
    private val pid = ProcessHandle.current().pid()
    private val lock = Any()

    @Volatile
    private var desired: Request? = null

    @Volatile
    private var running = false

    @Volatile
    private var thread: Thread? = null

    fun start() {
        synchronized(lock) {
            running = true
            val current = thread
            if (current != null) {
                LockSupport.unpark(current)
            } else {
                thread = Thread(::run, "GSM Discord Presence").apply {
                    isDaemon = true
                    start()
                }
            }
        }
    }

    fun stop() {
        val current = synchronized(lock) {
            running = false
            desired = null
            thread
        }
        current?.interrupt()
    }

    fun publish(request: Request?) {
        if (request == desired) return
        desired = request
        thread?.let(LockSupport::unpark)
    }

    private fun run() {
        val self = Thread.currentThread()
        try {
            serve(self)
        } catch (error: RuntimeException) {
            logger.error("Discord presence worker stopped unexpectedly", error)
        } finally {
            synchronized(lock) { if (thread === self) thread = null }
        }
    }

    private fun serve(self: Thread) {
        var client: DiscordIpcClient? = null
        var connectedId: String? = null
        var sent: Request? = null
        var sentAt = 0L
        var backoff = MIN_BACKOFF_NANOS
        var lastWarning: String? = null
        try {
            while (true) {
                if (!running) {
                    client?.let(::clearAndClose)
                    client = null
                    sent = null
                    if (retire(self)) return
                    continue
                }
                Thread.interrupted()
                val request = desired
                if (client != null && (request == null || request.applicationId != connectedId)) {
                    client.close()
                    client = null
                    sent = null
                }
                if (request == null) {
                    LockSupport.parkNanos(IDLE_NANOS)
                    continue
                }
                if (client == null) {
                    client = try {
                        connect(request.applicationId)
                    } catch (error: IOException) {
                        if (running && error.message != lastWarning) logger.warn("Discord presence could not connect", error)
                        lastWarning = error.message
                        null
                    }
                    if (client == null) {
                        if (running) {
                            LockSupport.parkNanos(backoff)
                            backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF_NANOS)
                        }
                        continue
                    }
                    connectedId = request.applicationId
                    backoff = MIN_BACKOFF_NANOS
                }
                val now = System.nanoTime()
                val due = sent != request || now - sentAt >= REFRESH_NANOS
                val wait = sentAt + MIN_SEND_INTERVAL_NANOS - now
                if (due && (sent == null || wait <= 0)) {
                    try {
                        client.setActivity(pid, request.activity)
                    } catch (error: DiscordRpcError) {
                        if (error.message != lastWarning) logger.warn("Discord rejected the presence: {}", error.message)
                        lastWarning = error.message
                    } catch (error: IOException) {
                        if (running) logger.debug("Discord presence connection lost", error)
                        client.close()
                        client = null
                        sent = null
                        continue
                    }
                    sent = request
                    sentAt = now
                } else {
                    LockSupport.parkNanos(if (due) wait else IDLE_NANOS)
                }
            }
        } finally {
            client?.let(::clearAndClose)
        }
    }

    private fun retire(self: Thread): Boolean = synchronized(lock) {
        if (running) {
            false
        } else {
            if (thread === self) thread = null
            true
        }
    }

    private fun clearAndClose(client: DiscordIpcClient) {
        Thread.interrupted()
        try {
            client.setActivity(pid, null)
        } catch (error: IOException) {
            logger.debug("Could not clear Discord presence", error)
        } catch (error: DiscordRpcError) {
            logger.debug("Could not clear Discord presence: {}", error.message)
        } finally {
            client.close()
        }
    }

    private companion object {
        val IDLE_NANOS = TimeUnit.SECONDS.toNanos(1)
        val MIN_SEND_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(5)
        val REFRESH_NANOS = TimeUnit.SECONDS.toNanos(60)
        val MIN_BACKOFF_NANOS = TimeUnit.SECONDS.toNanos(5)
        val MAX_BACKOFF_NANOS = TimeUnit.SECONDS.toNanos(60)
    }
}

private val DISCORD_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(5)

private fun connectToDiscord(applicationId: String): DiscordIpcClient? {
    val windows = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)
    val transport = DiscordIpcEndpoints.open(windows, System.getenv()) ?: return null
    val client = DiscordIpcClient(transport, DISCORD_TIMEOUT_NANOS)
    try {
        client.handshake(applicationId)
    } catch (error: IOException) {
        client.close()
        throw error
    }
    return client
}
