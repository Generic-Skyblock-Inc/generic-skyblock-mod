package dev.gsm.features.slayers

import dev.gsm.util.stripFormatting

internal object SlayerHelpersLogic {
    enum class Shield(val color: Int) {
        ASHEN(0xFF555555.toInt()),
        AURIC(0xFFFFFF55.toInt()),
        SPIRIT(0xFFFFFFFF.toInt()),
        CRYSTAL(0xFF55FFFF.toInt()),
        IMMUNE(0xFFFF5555.toInt()),
    }

    const val ATTUNEMENT_TAG_RANGE = 2.5
    const val LAZER_DURATION_MS = 8_000L
    const val LAZER_COOLDOWN_MS = 10_000L
    const val MADDOX_COMMAND = "/call slayer"

    private val shieldPattern = Regex("""\b(ASHEN|AURIC|SPIRIT|CRYSTAL|IMMUNE)\b""")
    private val rewardsMenu = Regex(""".*Slayer LVL Rewards""")

    fun shield(raw: String): Shield? = shieldPattern.find(clean(raw))?.groupValues?.get(1)?.let(Shield::valueOf)

    fun isQuestFailure(raw: String): Boolean = when (clean(raw)) {
        "SLAYER QUEST FAILED!", "Your Slayer Quest has been cancelled!" -> true
        else -> false
    }

    fun isRewardsMenu(title: String): Boolean = rewardsMenu.matches(clean(title))

    fun isUnclaimedReward(lore: List<String>): Boolean = lore.lastOrNull()?.let(::clean) == "Click to claim rewards!"

    class LazerTimer {
        private var startedAtMs: Long? = null
        private var riding = false

        fun update(ridingNow: Boolean, nowMs: Long) {
            val start = startedAtMs
            if (ridingNow && !riding && (start == null || nowMs - start >= LAZER_COOLDOWN_MS)) startedAtMs = nowMs
            riding = ridingNow
        }

        fun remainingMs(nowMs: Long): Long? {
            val start = startedAtMs ?: return null
            if (!riding) return null
            return (LAZER_DURATION_MS - (nowMs - start)).takeIf { it > 0 }
        }

        fun reset() {
            startedAtMs = null
            riding = false
        }
    }

    private fun clean(text: String) = stripFormatting(text).trim()
}
