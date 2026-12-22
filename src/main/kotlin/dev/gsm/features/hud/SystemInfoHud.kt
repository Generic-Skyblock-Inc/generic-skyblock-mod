package dev.gsm.features.hud

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.util.formatDecimal
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

@GsmFeature
internal object SystemInfoHud : Feature(
    "system_info_hud", "System Info HUD", "fps, ping, coordinates, tps and clock", Category.HUD,
) {
    private val display = group("HUD") {
        hud("system_hud", "System Info", HudBounds(x = -8f, y = -56f, anchor = HudAnchor.BOTTOM_RIGHT))
    }
    private val showFps = group("Performance") { toggle("show_fps", "Show FPS", true) }
    private val showPing = group("Performance") { toggle("show_ping", "Show Ping", true) }
    private val showTps = group("Performance") { toggle("show_tps", "Show Client TPS", true) }
    private val showServerTps = group("Performance") { toggle("show_server_tps", "Show Server TPS") }
    private val showCps = group("Performance") { toggle("show_cps", "Show Clicks per Second") }
    private val showCoords = group("World") { toggle("show_coords", "Show Coordinates", true) }
    private val showFacing = group("World") { toggle("show_facing", "Show Facing", true) }
    private val showDay = group("World") { toggle("show_day", "Server Day").describedAs("how long the lobby has been up") }
    private val showClock = group("World") { toggle("show_clock", "Real Time Clock") }
    private val clockFormat = group("World") {
        dropdown("clock_format", "Clock Format", StatusClock.entries.map(StatusClock::label), StatusClock.H24.label,
            visibleWhen = { showClock.value })
    }

    private val tps = ClientTpsTracker()
    private val serverTicks = ServerTickMeter()
    private val leftClicks = ClickRateTracker()
    private val rightClicks = ClickRateTracker()

    init {
        GsmMod.events.subscribe<WorldChangeEvent>(enabledCheck = { enabled }) { clear() }
        GsmMod.events.subscribe<WorldChangeEvent> { serverTicks.reset() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { serverTicks.reset() }
        listen<ClientTickEvent>(GsmMod.events) {
            if (it.client.player == null || !showTps.value) tps.reset()
            else tps.tick(nowMs())
        }
        HudManager.registerCustomHud(this, display, everyFrame = true, renderer = ::render)
    }

    override fun onDisable() = clear()

    private fun clear() {
        tps.reset()
        leftClicks.reset()
        rightClicks.reset()
    }

    @JvmStatic
    fun onTimePacket(gameTime: Long) = serverTicks.record(gameTime, nowMs())

    internal fun serverTps(): Double? = serverTicks.tps()

    @JvmStatic
    fun onMouseButton(button: Int, action: Int) {
        if (!enabled || !showCps.value || action != InputConstants.PRESS || Minecraft.getInstance().gui.screen() != null) return
        when (button) {
            InputConstants.MOUSE_BUTTON_LEFT -> leftClicks.click(nowMs())
            InputConstants.MOUSE_BUTTON_RIGHT -> rightClicks.click(nowMs())
        }
    }

    private fun render(preview: Boolean): HudContent? {
        if (!preview && !GsmMod.skyBlock.inSkyBlock) return null
        val client = Minecraft.getInstance()
        val player = client.player
        if (!preview && player == null) return null
        val lines = buildList {
            if (showFps.value) {
                val fps = if (preview) 144 else client.fps
                add(statusLine("FPS", fps.toString(), fpsColor(fps)))
            }
            if (showPing.value) {
                val ping = if (preview) 42 else GsmMod.ping.lastPingMs
                add(statusLine("Ping", ping?.let { "$it ms" }, ping?.let(::pingColor) ?: HudText.VALUE))
            }
            if (showCoords.value) {
                val coords = if (preview) "-24 72 112" else player?.blockPosition()?.let { "${it.x} ${it.y} ${it.z}" }
                add(statusLine("XYZ", coords, HudText.AQUA))
            }
            if (showFacing.value) {
                val facing = if (preview) "North" else player?.direction?.getName()?.replaceFirstChar(Char::uppercase)
                add(statusLine("Facing", facing))
            }
            if (showTps.value) {
                val rate = if (preview) 20.0 else tps.rate
                add(statusLine("Client TPS", rate?.let { formatDecimal(it, 1, 1) }, rate?.let(::tpsColor) ?: HudText.VALUE))
            }
            if (showServerTps.value) {
                add(if (preview) serverTpsLine(PREVIEW_SERVER_TPS, null) else serverTpsLine(serverTicks.tps(), serverTicks.sinceLastUpdate(nowMs())))
            }
            if (showCps.value) {
                val now = nowMs()
                val rates = if (preview) "8 | 3" else "${leftClicks.rate(now)} | ${rightClicks.rate(now)}"
                add(statusLine("CPS", rates))
            }
            if (showDay.value) {
                val day = if (preview) 3L else client.level?.let { StatusClock.serverDay(it.overworldClockTime) }
                add(statusLine("Day", day?.toString()))
            }
            if (showClock.value) {
                val clock = StatusClock.entries.firstOrNull { it.label == clockFormat.value } ?: StatusClock.H24
                add(statusLine("Time", clock.format(LocalTime.now())))
            }
        }
        return lines.takeIf { it.isNotEmpty() }?.let(::HudContent)
    }

    internal fun serverTpsLine(rate: Double?, sinceTickMs: Long?): HudLine {
        val line = statusLine("Server TPS", rate?.let { formatDecimal(it, 1, 1) }, rate?.let(::tpsColor) ?: HudText.VALUE)
        if (sinceTickMs == null || sinceTickMs < STALL_MS) return line
        return HudLine(line.spans + HudSpan(" no tick for ${formatDecimal(sinceTickMs / 1000.0, 1, 1)}s", HudText.BAD))
    }

    private fun tpsColor(tps: Double): Int = when {
        tps >= GOOD_TPS -> HudText.GOOD
        tps >= OKAY_TPS -> HudText.WARN
        else -> HudText.BAD
    }

    private fun fpsColor(fps: Int): Int = when {
        fps >= GOOD_FPS -> HudText.GOOD
        fps >= OKAY_FPS -> HudText.WARN
        else -> HudText.BAD
    }

    private fun pingColor(ping: Int): Int = when {
        ping <= GOOD_PING_MS -> HudText.GOOD
        ping <= OKAY_PING_MS -> HudText.WARN
        else -> HudText.BAD
    }

    private const val STALL_MS = 1_500L
    private const val PREVIEW_SERVER_TPS = 19.9
    private const val GOOD_TPS = 18.0
    private const val OKAY_TPS = 15.0
    private const val GOOD_FPS = 60
    private const val OKAY_FPS = 30
    private const val GOOD_PING_MS = 100
    private const val OKAY_PING_MS = 200
}

internal fun statusLine(label: String, value: String?, color: Int = HudText.VALUE): HudLine =
    HudLine(listOf(HudSpan("$label: ", HudText.LABEL), HudSpan(value ?: "Unknown", if (value == null) HudText.MUTED else color)))

internal class ClickRateTracker {
    private val clicks = ArrayDeque<Long>()

    fun click(now: Long) {
        prune(now)
        clicks.addLast(now)
    }

    fun rate(now: Long): Int {
        prune(now)
        return clicks.size
    }

    fun reset() = clicks.clear()

    private fun prune(now: Long) {
        while (clicks.isNotEmpty() && now - clicks.first() >= WINDOW_MS) clicks.removeFirst()
    }

    private companion object {
        const val WINDOW_MS = 1_000L
    }
}

internal enum class StatusClock(val label: String, private val pattern: String) {
    H24("24 hour", "HH:mm"),
    H12("12 hour", "h:mm a");

    private val formatter = DateTimeFormatter.ofPattern(pattern, Locale.US)

    fun format(time: LocalTime): String = formatter.format(time).lowercase()

    companion object {
        private const val TICKS_PER_DAY = 24_000L

        fun serverDay(clockTicks: Long): Long = clockTicks.coerceAtLeast(0) / TICKS_PER_DAY
    }
}
