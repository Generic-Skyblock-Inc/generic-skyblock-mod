package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.CategoryVolumeCheck
import dev.gsm.core.event.WindowFocusEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import net.minecraft.client.Minecraft
import net.minecraft.sounds.SoundSource
import kotlin.math.roundToInt

@GsmFeature
internal object UnfocusedTweaks : Feature(
    "unfocused_tweaks", "Unfocused Tweaks", "mutes audio and limits fps when unfocused", Category.GENERAL,
) {
    private val muteAudio = toggle("mute_audio", "Mute When Unfocused", true)
    private val unfocusedVolume = stepper("unfocused_volume", "Unfocused Volume", 0.0, 0.0..100.0, 5.0,
        visibleWhen = { muteAudio.value }) { "${it.roundToInt()}%" }
    private val limitFps = toggle("limit_fps", "Limit FPS When Unfocused", true)
    private val fpsLimit = stepper("fps_limit", "Unfocused FPS Limit", 30.0, 5.0..120.0, 5.0,
        visibleWhen = { limitFps.value }) { "${it.roundToInt()}" }

    init {
        listen<CategoryVolumeCheck>(GsmMod.events) { check ->
            if (!muteAudio.value) return@listen
            val client: Minecraft? = Minecraft.getInstance()
            if (client != null && !client.isWindowActive) check.multiply(UnfocusedTweaksLogic.volumeScale(unfocusedVolume.value))
        }
        listen<WindowFocusEvent>(GsmMod.events) {
            if (muteAudio.value) refreshAudio()
        }
    }

    override fun onEnable() = refreshAudio()

    override fun onDisable() = refreshAudio()

    @JvmStatic
    fun limitFramerate(currentLimit: Int, windowActive: Boolean): Int {
        if (!enabled || !limitFps.value) return currentLimit
        return UnfocusedTweaksLogic.limitFramerate(currentLimit, windowActive, fpsLimit.value.roundToInt())
    }

    private fun refreshAudio() {
        val client: Minecraft? = Minecraft.getInstance()
        client?.soundManager?.refreshCategoryVolume(SoundSource.MASTER)
    }
}

internal object UnfocusedTweaksLogic {
    fun volumeScale(percent: Double): Float = (percent / 100.0).coerceIn(0.0, 1.0).toFloat()

    fun limitFramerate(currentLimit: Int, windowActive: Boolean, cap: Int): Int {
        if (windowActive) return currentLimit
        val safeCap = cap.coerceAtLeast(1)
        return if (currentLimit <= 0) safeCap else minOf(currentLimit, safeCap)
    }
}
