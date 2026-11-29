package dev.gsm.features.mining

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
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
    private val commissions = group(DISPLAY) { toggle("show_commissions", "Show commissions") }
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
        HudManager.registerCustomHud(this, coldDisplay) { preview ->
            val cold = (if (preview) -62 else GsmMod.skyBlock.cold) ?: return@registerCustomHud null
            val color = if (-abs(cold) <= threshold.value) HudText.RED else HudText.AQUA
            HudText.value("Cold", "❄ $cold", color)
        }
        HudManager.registerTextHud(this, commissionDisplay, "Active commissions") {
            if (!commissions.value) emptyList()
            else GsmMod.skyBlock.commissions.map { (name, progress) -> "$name: $progress" }
        }
    }

    override fun onDisable() = reset()

    private fun reset() {
        warned = false
    }

    private const val DISPLAY = "Display"
    private const val ALERTS = "Alerts"
}
