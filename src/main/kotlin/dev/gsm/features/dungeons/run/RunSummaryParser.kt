package dev.gsm.features.dungeons.run

import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.cleanText
import dev.gsm.util.formatCoins

internal class RunSummaryParser {
    private var score: String? = null
    private var time: String? = null
    private val experience = mutableListOf<String>()
    private var bits: String? = null
    private var damage: String? = null
    private var kills: String? = null
    private var healing: String? = null
    private var deaths: String? = null

    fun observe(raw: String): String? {
        val line = cleanText(raw)
        if (line == EXTRA_STATS) return summaryLine()
        teamScore.matchEntire(line)?.let { score = "${it.groupValues[2].lowercase()} ${it.groupValues[1]}" }
        defeated.matchEntire(line)?.let { time = it.groupValues[2].trim() }
        gainedExperience.matchEntire(line)?.let { match ->
            val skill = match.groupValues[2].lowercase().let { if (it == "catacombs") "cata" else it }
            experience += "+${compact(match.groupValues[1])} $skill"
        }
        gainedBits.matchEntire(line)?.let { bits = "+${it.groupValues[1]} bits" }
        totalDamage.matchEntire(line)?.let { damage = "${compact(it.groupValues[1])} damage" }
        enemiesKilled.matchEntire(line)?.let { kills = "${it.groupValues[1]} kills" }
        allyHealing.matchEntire(line)?.let { healing = "${compact(it.groupValues[1])} healing" }
        deathCount.matchEntire(line)?.let { deaths = "${it.groupValues[1]} deaths" }
        val secrets = secretsFound.matchEntire(line)?.groupValues?.get(1) ?: return null
        val combat = listOfNotNull(damage, kills, healing, "$secrets secrets", deaths).joinToString(", ")
        damage = null
        kills = null
        healing = null
        deaths = null
        return combat
    }

    fun clear() {
        score = null
        time = null
        experience.clear()
        bits = null
        damage = null
        kills = null
        healing = null
        deaths = null
    }

    private fun summaryLine(): String? {
        val parts = listOfNotNull(score, time) + experience + listOfNotNull(bits)
        score = null
        time = null
        experience.clear()
        bits = null
        return parts.takeIf { it.isNotEmpty() }?.joinToString(", ")
    }

    private fun compact(number: String): String {
        val value = SkyBlockNumbers.parseGroupedDouble(number) ?: return number
        return formatCoins(value).lowercase()
    }

    companion object {
        private const val EXTRA_STATS = "> EXTRA STATS <"
        private const val RECORD = """(?:\s*\(NEW RECORD!\))?"""
        private val teamScore = Regex("""Team Score: (\d+) \(([A-Z+]{1,2})\)$RECORD""")
        private val defeated = Regex("""☠ Defeated (.+?) in ([\dhms ]+?)$RECORD""")
        private val gainedExperience = Regex("""\+([\d,.]+) (\w+) Experience(?: \(.+\))?""")
        private val gainedBits = Regex("""\+([\d,]+) Bits""")
        private val totalDamage = Regex("""Total Damage as \w+: ([\d,.]+)$RECORD""")
        private val enemiesKilled = Regex("""Enemies Killed: (\d+)$RECORD""")
        private val allyHealing = Regex("""Ally Healing: ([\d,.]+)$RECORD""")
        private val deathCount = Regex("""Deaths: (\d+)""")
        private val secretsFound = Regex("""Secrets Found: (\d+)""")
        private val floorHeader = Regex("""(?:Master Mode )?(?:The )?Catacombs - (?:Entrance|Floor [IVX]+)(?: Stats)?""")
        private val hiddenLines = listOf(
            teamScore, defeated, gainedExperience, gainedBits, totalDamage, enemiesKilled, allyHealing, deathCount,
            secretsFound, floorHeader, Regex("""\+0 Experience \(No Class Milestone Reached\)"""),
        )

        fun isHypixelSummary(raw: String): Boolean {
            val line = cleanText(raw)
            return hiddenLines.any { it.matches(line) }
        }
    }
}
