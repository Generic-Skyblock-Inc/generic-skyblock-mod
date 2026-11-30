package dev.gsm.features.mining

import dev.gsm.features.mining.HotmLogic.PerkState
import dev.gsm.util.stripFormatting

internal object HotmPresetsLogic {
    enum class Toggle(val label: String) { TURN_ON("on"), TURN_OFF("off") }

    class Layout {
        private val perks = linkedMapOf<String, Boolean>()

        val isEmpty: Boolean get() = perks.isEmpty()

        val enabled: List<String> get() = perks.filterValues { it }.keys.sorted()

        fun read(displayName: String, state: PerkState?) {
            val enabled = when (state) {
                PerkState.ENABLED -> true
                PerkState.DISABLED -> false
                else -> return
            }
            perks[perkName(displayName)] = enabled
        }

        fun clear() {
            perks.clear()
        }
    }

    private val presetName = Regex("""[A-Za-z0-9 _-]{1,32}""")

    fun perkName(displayName: String): String = stripFormatting(displayName).trim().replace('’', '\'')

    fun toggle(state: PerkState?, displayName: String, preset: Collection<String>): Toggle? {
        val wanted = perkName(displayName) in preset
        return when {
            state == PerkState.ENABLED && !wanted -> Toggle.TURN_OFF
            state == PerkState.DISABLED && wanted -> Toggle.TURN_ON
            else -> null
        }
    }

    fun validName(raw: String): String? = raw.trim().takeIf(presetName::matches)
}
