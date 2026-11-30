package dev.gsm.features.mining

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.HudRenderEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import net.minecraft.sounds.SoundEvents
import kotlin.math.abs

internal val glaciteIslands = setOf(SkyBlockIsland.DWARVEN_MINES, SkyBlockIsland.CRYSTAL_HOLLOWS,
    SkyBlockIsland.GLACITE_TUNNELS, SkyBlockIsland.MINESHAFT)

internal object GlaciteCold : Feature(
    "glacite_cold", "Glacite Cold", "cold and mineshaft alerts", Category.MINING, glaciteIslands,
) {
    private val coldDisplay = group(DISPLAY) {
        hud("cold", "Cold HUD", HudBounds(x = -8f, y = 40f, anchor = HudAnchor.TOP_RIGHT))
    }
    private val coldOverlay = group(DISPLAY) { toggle("cold_overlay", "Cold overlay").describedAs("frosts the screen as you get colder") }
    private val coldOverlayStart = group(DISPLAY) { slider("cold_overlay_start", "Cold overlay start", 25.0, 0.0..99.0) }
    private val coldOverlayOpacity = group(DISPLAY) { slider("cold_overlay_opacity", "Cold overlay max opacity", 60.0, 5.0..100.0) }
    private val commissions = group(DISPLAY) { toggle("show_commissions", "Show commissions") }
    private val hideDoneCommissions = group(DISPLAY) { toggle("hide_done_commissions", "Hide done commissions") }
    private val commissionDisplay = group(DISPLAY) {
        hud("commissions", "Commissions HUD", HudBounds(x = -8f, y = 128f, anchor = HudAnchor.TOP_RIGHT),
            listOf("Titanium Miner: 62%", "Glacite Walker Slayer: DONE"))
    }
    private val coldWarning = group(ALERTS) { toggle("cold_alert", "Cold alert", true) }
    private val threshold = group(ALERTS) {
        slider("cold_threshold", "Cold threshold", -75.0, -100.0..-1.0).describedAs("alerts once cold reaches this")
    }
    private val mineshaft = group(ALERTS) { toggle("mineshaft_alert", "Mineshaft alert", true) }
    private var warned = false

    init {
        GsmMod.events.subscribe<WorldChangeEvent> { reset() }
        listen<ClientTickEvent>(GsmMod.events) {
            val cold = GsmMod.skyBlock.cold
            val warn = cold != null && -abs(cold) <= threshold.value && coldWarning.value
            if (warn && !warned) {
                ClientFeedback.sendTitle("Low temperature", "Cold: $cold")
                ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
            }
            warned = warn
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            if (mineshaft.value && MiningParsers.isMineshaftSpawn(event.plain)) {
                ClientFeedback.sendTitle("Glacite Mineshaft")
                ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
            }
        }
        listen<HudRenderEvent>(GsmMod.events, handler = ::renderColdOverlay)
        HudManager.registerCustomHud(this, coldDisplay) { preview ->
            val cold = (if (preview) -62 else GsmMod.skyBlock.cold) ?: return@registerCustomHud null
            val color = if (-abs(cold) <= threshold.value) HudText.RED else HudText.AQUA
            HudText.value("Cold", "❄ $cold", color)
        }
        HudManager.registerTextHud(this, commissionDisplay, "Active commissions") {
            if (!commissions.value) emptyList()
            else GsmMod.skyBlock.commissions
                .filterNot { (_, progress) -> hideDoneCommissions.value && CommissionWaypointsLogic.isDone(progress) }
                .map { (name, progress) -> "$name: $progress" }
        }
    }

    private fun renderColdOverlay(event: HudRenderEvent) {
        if (!coldOverlay.value) return
        val cold = GsmMod.skyBlock.cold ?: return
        val opacity = GlaciteColdLogic.overlayOpacity(cold, coldOverlayStart.value, coldOverlayOpacity.value / 100.0)
        if (opacity <= 0f) return
        val graphics = event.graphics
        graphics.fill(0, 0, graphics.guiWidth(), graphics.guiHeight(), ColorUtil.withAlpha(FROST, opacity))
    }

    override fun onDisable() = reset()

    private fun reset() {
        warned = false
    }

    private const val DISPLAY = "Display"
    private const val ALERTS = "Alerts"
    private const val FROST = 0xFFCDEBFF.toInt()
}

internal object GlaciteColdLogic {
    private const val MAX_COLD = 100.0

    fun overlayOpacity(cold: Int, start: Double, maxOpacity: Double): Float {
        val depth = abs(cold).toDouble()
        if (depth <= start || start >= MAX_COLD) return 0f
        val fraction = ((depth - start) / (MAX_COLD - start)).coerceAtMost(1.0)
        return (fraction * maxOpacity).toFloat()
    }
}
