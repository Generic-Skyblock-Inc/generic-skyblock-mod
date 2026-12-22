package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ActiveClock
import dev.gsm.util.formatInteger
import dev.gsm.util.nowMs
import dev.gsm.util.perHour
import net.minecraft.client.Minecraft
import java.util.Locale

internal object FishingEfficiency {
    private val counts = EfficiencyCounts()
    private val clock = ActiveClock(PAUSE_AFTER_MS)
    private val reels = ReelWatch()
    private var fishedAt: Long? = null

    fun caught(catch: FishingCatch) {
        if (clock.running) counts.seaCreature(catch.quantity)
    }

    fun tick(client: Minecraft) {
        val player = client.player ?: return
        val level = client.level ?: return
        val now = nowMs()
        val hook = player.fishing?.takeIf { it.isAlive }
        if (OwnBobber.inLiquid(hook)) {
            fishedAt = now
            clock.activity(now)
        }
        clock.tick(now)
        val bite = hook != null && OwnBobber.cue(level, player, hook) == BobberCue.Bite
        if (reels.update(hook?.id, bite, now)) counts.reeled()
    }

    fun lines(): List<HudLine> {
        val now = nowMs()
        if (!GsmMod.skyBlock.inSkyBlock || !fishedRecently(now) || counts.catches == 0 && counts.seaCreatures == 0) return emptyList()
        val elapsed = clock.elapsed
        return buildList {
            add(rateLine("Catches", perHour(counts.catches, elapsed), counts.catches))
            add(rateLine("Sea creatures", perHour(counts.seaCreatures, elapsed), counts.seaCreatures))
            counts.doubleHookPercent?.let { add(doubleHookLine(it)) }
            add(timeLine(formatAgo(elapsed), clock.running))
        }
    }

    fun previewLines(): List<HudLine> = listOf(
        rateLine("Catches", 500L, 1_000),
        rateLine("Sea creatures", 600L, 1_200),
        doubleHookLine(12.5),
        timeLine("2h 0m", running = true),
    )

    private fun rateLine(label: String, perHour: Long?, total: Int): HudLine {
        val rate = perHour?.let { HudSpan("${formatInteger(it)}/h ", HudText.AQUA) }
        return HudLine(listOfNotNull(HudSpan("$label: ", HudText.LABEL), rate, HudSpan("(${formatInteger(total)})", HudText.MUTED)))
    }

    private fun doubleHookLine(percent: Double): HudLine =
        HudText.line("Double hook", "${String.format(Locale.US, "%.1f", percent)}%", HudText.AQUA)

    private fun timeLine(elapsed: String, running: Boolean): HudLine {
        val line = HudText.line("Time", elapsed)
        return if (running) line else HudLine(line.spans + HudSpan(" (paused)", HudText.WARN))
    }

    private fun fishedRecently(now: Long): Boolean = fishedAt?.let { now - it <= VISIBLE_AFTER_FISHING_MS } == true

    fun reset() {
        counts.reset()
        clock.reset()
    }

    fun resetSession() {
        leaveWorld()
        reset()
    }

    fun leaveWorld() {
        fishedAt = null
        clock.pause()
        reels.clear()
    }

    private const val PAUSE_AFTER_MS = 30_000L
    private const val VISIBLE_AFTER_FISHING_MS = 300_000L
}
