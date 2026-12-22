package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
import dev.gsm.util.nowMs
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.sounds.SoundEvents

@GsmFeature
internal object BobberTimer : Feature(
    "bobber_timer", "Bobber Timer", "cast timer and bite alerts", Category.FISHING,
) {
    private val timer = toggle("bobber_timer", "Timer", true)
    private val startOnLiquid = toggle("start_on_liquid", "Start When Bobber Lands") { timer.value }
    private val biteTitle = toggle("bite_title", "Title on Bite")
    private val biteSound = toggle("bite_sound", "Sound on Bite")
    private val display = hud(
        "bobber_hud", "Bobber", HudBounds(x = 0f, y = 24f, anchor = HudAnchor.CENTER),
        listOf("Bobber: 12.4s", "Fish: !!!"), toggle = timer,
    )

    private val bobber = BobberWatch()

    init {
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        GsmMod.events.subscribe<WorldChangeEvent> { bobber.clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { bobber.clear() }
        HudManager.registerLineHud(this, display, everyFrame = true, preview = ::previewLines, lines = ::lines)
    }

    override fun onDisable() = bobber.clear()

    private fun tick(client: Minecraft) {
        val level = client.level ?: return
        val player = client.player ?: return
        val now = nowMs()
        val hook = player.fishing?.takeIf { it.isAlive }
        val cue = hook?.let { OwnBobber.cue(level, player, it) }
        val update = bobber.update(hook?.id, cue, now)
        if (OwnBobber.inLiquid(hook)) bobber.landed(now)
        if (!update.bite) return
        if (biteTitle.value) ClientFeedback.sendTitle("!!!", "", ChatFormatting.RED, fadeIn = 0, stay = 20, fadeOut = 5)
        if (biteSound.value) ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_PLING.value(), volume = 1f, pitch = 2f)
    }

    private fun lines(): List<HudLine> {
        if (!timer.value) return emptyList()
        val state = bobber.state ?: return emptyList()
        val start = if (startOnLiquid.value) state.landedAt ?: return emptyList() else state.castAt
        val elapsed = (nowMs() - start) / 100 / 10.0
        return listOfNotNull(bobberLine(elapsed), fishLine(state.cue))
    }

    private fun previewLines(): List<HudLine> = listOfNotNull(bobberLine(12.4), fishLine(BobberCue.Bite))

    private fun bobberLine(elapsedSeconds: Double): HudLine = HudText.line("Bobber", "${elapsedSeconds}s", HudText.AQUA)

    private fun fishLine(cue: BobberCue): HudLine? = when (cue) {
        BobberCue.Waiting -> null
        is BobberCue.Approaching -> HudText.line("Fish", "${cue.seconds}s", HudText.WARN)
        BobberCue.Bite -> HudText.line("Fish", "!!!", HudText.GOOD)
    }
}
