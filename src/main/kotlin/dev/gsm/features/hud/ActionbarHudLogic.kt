package dev.gsm.features.hud

import dev.gsm.core.skyblock.ActionbarParser
import dev.gsm.features.chat.StyledLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.formatInteger
import net.minecraft.network.chat.Component

internal fun Component.withoutSegments(drops: (String) -> Boolean): Component {
    val line = StyledLine.of(this)
    val kept = ActionbarParser.keptSegments(line.text, drops) ?: return this
    val remaining = Component.empty()
    kept.forEachIndexed { index, segment ->
        if (index > 0) remaining.append(ActionbarParser.SEGMENT_SEPARATOR)
        remaining.append(line.slice(segment))
    }
    return remaining
}

internal object ActionbarHudLogic {
    val PREVIEW = ActionbarParser.Stats(
        health = 1420, maxHealth = 1500, defense = 430, mana = 950, maxMana = 1200, overflowMana = 200,
        vitality = 132, maxVitality = 132,
    )

    fun spans(stats: ActionbarParser.Stats, shows: (TextStat) -> Boolean = { true }): List<HudSpan> = buildList {
        stats.health?.takeIf { shows(TextStat.HEALTH) }?.let { health ->
            val overHealed = stats.maxHealth != null && health > stats.maxHealth
            add(HudSpan("❤ ${amount(health, stats.maxHealth)}", if (overHealed) HudText.GOLD else HudText.RED))
        }
        stats.defense?.takeIf { shows(TextStat.DEFENSE) }?.let { add(HudSpan("❈ ${formatInteger(it)}", HudText.GREEN)) }
        stats.mana?.takeIf { shows(TextStat.MANA) }?.let { add(HudSpan("✎ ${amount(it, stats.maxMana)}", HudText.AQUA)) }
        stats.overflowMana?.takeIf { it > 0 && shows(TextStat.MANA) }?.let { add(HudSpan("ʬ ${formatInteger(it)}", HudText.DARK_AQUA)) }
        stats.vitality?.takeIf { shows(TextStat.VITALITY) }?.let { add(HudSpan("♨ ${amount(it, stats.maxVitality)}", HudText.DARK_RED)) }
    }

    private fun amount(current: Int, max: Int?): String =
        if (max == null) formatInteger(current) else "${formatInteger(current)}/${formatInteger(max)}"
}
