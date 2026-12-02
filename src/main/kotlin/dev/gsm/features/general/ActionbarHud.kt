package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText

@GsmFeature
internal object ActionbarHud : Feature(
    "actionbar_hud", "Actionbar HUD", "shows health, defense and mana", Category.GENERAL,
) {
    private val display = hud("stats", "Actionbar stats", HudBounds(x = 0f, y = -68f, anchor = HudAnchor.BOTTOM_CENTER))

    init {
        HudManager.registerCustomHud(this, display) { preview ->
            val state = GsmMod.skyBlock
            if (!preview && !state.inSkyBlock) return@registerCustomHud null
            val stats = buildList {
                (if (preview) 1420 else state.health)?.let { health ->
                    val max = if (preview) 1500 else state.maxHealth
                    val amount = if (max == null) "$health" else "$health/$max"
                    add(HudSpan("❤ $amount", HudText.RED))
                }
                (if (preview) 430 else state.defense)?.let { add(HudSpan("❈ $it", HudText.GREEN)) }
                (if (preview) 950 else state.mana)?.let { mana ->
                    val max = if (preview) 1200 else state.maxMana
                    val overflow = if (preview) 200 else state.overflowMana ?: 0
                    val bonus = if (overflow > 0) " +$overflow" else ""
                    val amount = if (max == null) "$mana" else "$mana/$max"
                    add(HudSpan("✎ $amount$bonus", HudText.AQUA))
                }
            }
            if (stats.isEmpty()) null else HudText.row(stats)
        }
    }
}
