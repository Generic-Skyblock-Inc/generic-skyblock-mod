package dev.gsm.features.slayers

import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudText
import dev.gsm.util.stripFormatting

internal object CrimsonArmorStacksLogic {
    enum class Stack(val label: String, val symbol: Char) {
        DOMINUS("dominus", 'ᝐ'),
        HYDRA_STRIKE("hydra strike", '⁑'),
        ARCANE_VISION("arcane vision", 'Ѫ'),
        FERVOR("fervor", '҉'),
        SPIRIT("spirit", '⚶'),
    }

    const val STALE_MS = 3_000L
    const val STACK_COLOR = 0xFFFFAA00.toInt()
    private val bySymbol = Stack.entries.associateBy(Stack::symbol)
    private val stackPattern = Regex("""(?<![\d,.])(\d{1,3})\s*([${Stack.entries.joinToString("") { it.symbol.toString() }}])""")

    fun parse(actionbar: String): Map<Stack, Int> = stackPattern.findAll(stripFormatting(actionbar))
        .mapNotNull { match ->
            val stack = bySymbol[match.groupValues[2].single()] ?: return@mapNotNull null
            val count = match.groupValues[1].toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
            stack to count
        }
        .toMap()

    fun line(stack: Stack, count: Int): HudLine = HudText.line(stack.label, "$count ${stack.symbol}", STACK_COLOR)
}
