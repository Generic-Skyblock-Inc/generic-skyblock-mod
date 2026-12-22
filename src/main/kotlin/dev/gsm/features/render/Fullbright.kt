package dev.gsm.features.render

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import net.minecraft.client.Minecraft
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects

@GsmFeature
internal object Fullbright : Feature("fullbright", "Fullbright", "lights up everything", Category.RENDER) {
    private val mode = dropdown("mode", "Mode", FullbrightMode.entries.map(FullbrightMode::label), FullbrightMode.AMBIENT.label)
    private var appliedNightVision: MobEffectInstance? = null

    const val GAMMA_BRIGHTNESS = 1600f

    init {
        GsmMod.events.subscribe<ClientTickEvent>(enabledCheck = { enabled }) { event -> syncNightVision(event.client.player) }
    }

    override fun onDisable() = removeNightVision(Minecraft.getInstance().player)

    @JvmStatic
    fun lightsAmbient(): Boolean = enabled && currentMode() == FullbrightMode.AMBIENT

    @JvmStatic
    fun boostsGamma(): Boolean = enabled && currentMode() == FullbrightMode.GAMMA

    @JvmStatic
    fun usesNightVision(): Boolean = enabled && currentMode() == FullbrightMode.POTION

    private fun currentMode(): FullbrightMode = FullbrightMode.fromLabel(mode.value)

    private fun syncNightVision(player: LocalPlayer?) {
        if (player == null) return
        if (currentMode() != FullbrightMode.POTION) {
            removeNightVision(player)
            return
        }
        if (player.hasEffect(MobEffects.NIGHT_VISION)) return
        val effect = MobEffectInstance(MobEffects.NIGHT_VISION, MobEffectInstance.INFINITE_DURATION, 0, false, false, false)
        player.addEffect(effect)
        appliedNightVision = effect
    }

    private fun removeNightVision(player: LocalPlayer?) {
        val effect = appliedNightVision ?: return
        appliedNightVision = null
        if (player != null && player.getEffect(MobEffects.NIGHT_VISION) === effect) player.removeEffect(MobEffects.NIGHT_VISION)
    }
}

internal enum class FullbrightMode(val label: String) {
    AMBIENT("Ambient"),
    GAMMA("Gamma"),
    POTION("Potion");

    companion object {
        fun fromLabel(label: String): FullbrightMode = entries.first { it.label == label }
    }
}
