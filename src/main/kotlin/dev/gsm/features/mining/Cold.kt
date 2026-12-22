package dev.gsm.features.mining

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.HudRenderEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import net.minecraft.ChatFormatting
import net.minecraft.sounds.SoundEvents
import kotlin.math.abs

internal val glaciteIslands = setOf(SkyBlockIsland.DWARVEN_MINES, SkyBlockIsland.CRYSTAL_HOLLOWS,
    SkyBlockIsland.GLACITE_TUNNELS, SkyBlockIsland.MINESHAFT)

@GsmFeature
internal object Cold : Feature(
    "cold", "Cold", "cold hud, overlay and alert", Category.MINING,
    setOf(SkyBlockIsland.GLACITE_TUNNELS, SkyBlockIsland.MINESHAFT, SkyBlockIsland.CRITTER_SAFARI), defaultEnabled = true,
) {
    private val showHud = group(DISPLAY) { toggle("show_hud", "Cold HUD", true) }
    private val coldDisplay = group(DISPLAY) {
        hud("cold", "Cold", HudBounds(x = 0f, y = 28f, anchor = HudAnchor.TOP_CENTER), toggle = showHud)
    }
    private val coldOverlay = group(DISPLAY) {
        toggle("cold_overlay", "Cold Overlay").describedAs("frost tint on screen as cold rises")
    }
    private val coldOverlayStart = group(DISPLAY) {
        slider("cold_overlay_start", "Overlay Start (%)", 25.0, 0.0..99.0, visibleWhen = { coldOverlay.value })
    }
    private val coldOverlayOpacity = group(DISPLAY) {
        slider("cold_overlay_opacity", "Overlay Max Opacity (%)", 60.0, 1.0..100.0, visibleWhen = { coldOverlay.value })
    }
    private val coldWarning = group(ALERTS) { toggle("cold_alert", "Cold Alert", true) }
    private val threshold = group(ALERTS) {
        slider("cold_threshold", "Cold Alert Threshold", -75.0, -100.0..-1.0)
    }
    private var warned = false
    private var criticalWarned = false

    init {
        GsmMod.events.subscribe<WorldChangeEvent> { reset() }
        listen<ClientTickEvent>(GsmMod.events) {
            val cold = GsmMod.skyBlock.cold
            val depth = cold?.let(::abs) ?: 0
            val critical = cold != null && depth >= CRITICAL_COLD && coldWarning.value
            val warn = cold != null && -depth <= threshold.value && coldWarning.value
            if (critical && !criticalWarned) {
                ClientFeedback.sendTitle("Cold $cold", "freezing!", ChatFormatting.RED)
                ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_PLING.value(), pitch = 2f)
            } else if (warn && !warned && !critical) {
                ClientFeedback.sendTitle("Cold $cold", "warm up", if (depth >= 75) ChatFormatting.RED else ChatFormatting.AQUA)
                ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
            }
            warned = warn
            criticalWarned = critical
        }
        listen<HudRenderEvent>(GsmMod.events, handler = ::renderColdOverlay)
        HudManager.registerCustomHud(this, coldDisplay) { preview ->
            val cold = (if (preview) -62 else GsmMod.skyBlock.cold) ?: return@registerCustomHud null
            val color = if (-abs(cold) <= threshold.value) HudText.BAD else HudText.AQUA
            HudText.value("Cold", "❄ $cold", color)
        }
    }

    private fun renderColdOverlay(event: HudRenderEvent) {
        if (!coldOverlay.value) return
        val cold = GsmMod.skyBlock.cold ?: return
        val opacity = ColdLogic.overlayOpacity(cold, coldOverlayStart.value, coldOverlayOpacity.value / 100.0)
        if (opacity <= 0f) return
        val graphics = event.graphics
        graphics.fill(0, 0, graphics.guiWidth(), graphics.guiHeight(), ColorUtil.withAlpha(FROST, opacity))
    }

    override fun onDisable() = reset()

    private fun reset() {
        warned = false
        criticalWarned = false
    }

    private const val DISPLAY = "Display"
    private const val ALERTS = "Alerts"
    private const val CRITICAL_COLD = 90
    private const val FROST = 0xFFCDEBFF.toInt()
}

internal object ColdLogic {
    private const val MAX_COLD = 100.0

    fun overlayOpacity(cold: Int, start: Double, maxOpacity: Double): Float {
        val depth = abs(cold).toDouble()
        if (depth <= start || start >= MAX_COLD) return 0f
        val fraction = ((depth - start) / (MAX_COLD - start)).coerceAtMost(1.0)
        return (fraction * maxOpacity).toFloat()
    }
}
