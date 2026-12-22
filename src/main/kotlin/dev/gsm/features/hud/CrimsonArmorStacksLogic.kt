package dev.gsm.features.hud

import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudText
import dev.gsm.util.stripFormatting

internal object CrimsonArmorStacksLogic {
    enum class Stack(val label: String, val symbol: Char) {
        DOMINUS("Dominus", 'ᝐ'),
        HYDRA_STRIKE("Hydra Strike", '⁑'),
        ARCANE_VISION("Arcane Vision", 'Ѫ'),
        FERVOR("Fervor", '҉'),
        SPIRIT("Spirit", '⚶'),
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
