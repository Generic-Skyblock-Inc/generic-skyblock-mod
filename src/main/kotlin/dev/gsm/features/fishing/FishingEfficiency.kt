package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.ActiveClock
import dev.gsm.util.nowMs
import dev.gsm.util.perHour
import net.minecraft.client.Minecraft
import java.text.NumberFormat
import java.util.Locale

@GsmFeature
internal object FishingEfficiency : Feature(
    "fishing_efficiency", "Fishing Efficiency", "catches and sea creatures per hour", Category.FISHING,
) {
    private val hud = hud("efficiency_hud", "Fishing Efficiency", HudBounds(x = 8f, y = 124f), listOf(
        "catches: 500/h (1,000)", "sea creatures: 600/h (1,200)", "double hook: 12.5%", "time: 2h 0m",
    ))

    private val numbers = NumberFormat.getIntegerInstance(Locale.US)
    private val counts = EfficiencyCounts()
    private val clock = ActiveClock(PAUSE_AFTER_MS)
    private val reels = ReelWatch()
    private var fishedAt: Long? = null

    init {
        action("reset_efficiency", "Reset Efficiency", ::reset)
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<FishingCatch>(GsmMod.events) { catch -> if (clock.running) counts.seaCreature(catch.quantity) }
        GsmMod.events.subscribe<WorldChangeEvent> { leaveWorld() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { resetSession() }
        HudManager.registerTextHud(this, hud, "efficiency", ::lines)
    }

    override fun onDisable() = resetSession()

    private fun tick(client: Minecraft) {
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

    private fun lines(): List<String> {
        val now = nowMs()
        if (!GsmMod.skyBlock.inSkyBlock || !fishedRecently(now) || counts.catches == 0 && counts.seaCreatures == 0) return emptyList()
        val elapsed = clock.elapsed
        fun rate(amount: Int) = perHour(amount, elapsed)?.let { "${numbers.format(it)}/h " }.orEmpty()
        return buildList {
            add("catches: ${rate(counts.catches)}(${numbers.format(counts.catches)})")
            add("sea creatures: ${rate(counts.seaCreatures)}(${numbers.format(counts.seaCreatures)})")
            counts.doubleHookPercent?.let { add("double hook: ${String.format(Locale.US, "%.1f", it)}%") }
            add("time: ${formatAgo(elapsed)}${if (clock.running) "" else " (paused)"}")
        }
    }

    private fun fishedRecently(now: Long): Boolean = fishedAt?.let { now - it <= VISIBLE_AFTER_FISHING_MS } == true

    private fun reset() {
        counts.reset()
        clock.reset()
    }

    private fun resetSession() {
        leaveWorld()
        reset()
    }

    private fun leaveWorld() {
        fishedAt = null
        clock.pause()
        reels.clear()
    }

    private const val PAUSE_AFTER_MS = 30_000L
    private const val VISIBLE_AFTER_FISHING_MS = 300_000L
}
