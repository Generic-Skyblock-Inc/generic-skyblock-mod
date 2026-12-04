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
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.sounds.SoundEvents

@GsmFeature
internal object BobberTimer : Feature(
    "bobber_timer", "Bobber Timer", "cast timer and bite alerts", Category.FISHING,
) {
    private val timer = toggle("bobber_timer", "Timer", true)
    private val startOnLiquid = toggle("start_on_liquid", "Start When Bobber Lands")
    private val biteTitle = toggle("bite_title", "Title on Bite")
    private val biteSound = toggle("bite_sound", "Sound on Bite")
    private val display = hud("bobber_hud", "Bobber", HudBounds(x = 0f, y = 24f, anchor = HudAnchor.CENTER), listOf("bobber: 12.4s", "fish: !!!"))

    private val bobber = BobberWatch()

    init {
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        GsmMod.events.subscribe<WorldChangeEvent> { bobber.clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { bobber.clear() }
        HudManager.registerTextHud(this, display, everyFrame = true, linesProvider = ::lines)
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
        if (biteTitle.value) ClientFeedback.sendTitle("!!!", stay = 15)
        if (biteSound.value) ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_PLING.value(), volume = 1f, pitch = 2f)
    }

    private fun lines(): List<String> {
        if (!timer.value) return emptyList()
        val state = bobber.state ?: return emptyList()
        val start = if (startOnLiquid.value) state.landedAt ?: return emptyList() else state.castAt
        val elapsed = (nowMs() - start) / 100 / 10.0
        return buildList {
            add("bobber: ${elapsed}s")
            when (val cue = state.cue) {
                BobberCue.Waiting -> Unit
                is BobberCue.Approaching -> add("fish: ${cue.seconds}s")
                BobberCue.Bite -> add("fish: !!!")
            }
        }
    }
}
