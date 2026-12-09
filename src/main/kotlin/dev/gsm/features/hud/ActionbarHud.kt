package dev.gsm.features.hud

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.ActionbarParser
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import net.minecraft.network.chat.Component

@GsmFeature
internal object ActionbarHud : Feature(
    "actionbar_hud", "Action Bar Stats", "moves health, defense, mana and vitality out of the action bar", Category.HUD,
) {
    private val display = hud("stats", "Action Bar Stats", HudBounds(x = 0f, y = -68f, anchor = HudAnchor.BOTTOM_CENTER))

    @JvmStatic
    fun withoutStats(message: Component): Component {
        if (!enabled || !GsmMod.skyBlock.inSkyBlock) return message
        val text = message.string
        val remaining = ActionbarParser.withoutStats(text)
        return if (remaining == text) message else Component.literal(remaining)
    }

    init {
        HudManager.registerCustomHud(this, display) { preview ->
            val state = GsmMod.skyBlock
            if (!preview && !state.inSkyBlock) return@registerCustomHud null
            val stats = if (preview) ActionbarHudLogic.PREVIEW else ActionbarParser.Stats(
                health = state.health, maxHealth = state.maxHealth, defense = state.defense,
                mana = state.mana, maxMana = state.maxMana, overflowMana = state.overflowMana,
                vitality = state.vitality, maxVitality = state.maxVitality,
            )
            val spans = ActionbarHudLogic.spans(stats)
            if (spans.isEmpty()) null else HudText.row(spans)
        }
    }
}
