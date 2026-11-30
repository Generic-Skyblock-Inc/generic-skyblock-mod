package dev.gsm.features.overlay.scoreboard

import dev.gsm.util.stripFormatting

internal data class ScoreboardTabData(
    val profileName: String? = null,
    val profileSymbol: Char? = null,
    val skyblockLevel: Int? = null,
    val skyblockXp: Int? = null,
    val bank: String? = null,
    val gems: String? = null,
    val soulflow: String? = null,
    val copper: String? = null,
    val sowdust: String? = null,
    val pet: List<String> = emptyList(),
    val powders: List<Powder> = emptyList(),
) {
    data class Powder(val kind: PowderKind, val amount: String)

    enum class PowderKind(val label: String) { MITHRIL("Mithril"), GEMSTONE("Gemstone"), GLACITE("Glacite") }

    companion object {
        private val profile = Regex("""^Profile: (.+?)(?:\s+([♲☀Ⓑ]))?$""")
        private val level = Regex("""^SB Level: \[(\d+)](?:\s+(\d+)/100(?: XP)?)?.*""")
        private val bankLine = Regex("""^Bank: (.+)$""")
        private val gemsLine = Regex("""^Gems: (.+)$""")
        private val soulflowLine = Regex("""^Soulflow: (.+)$""")
        private val copperLine = Regex("""^Copper: (.+)$""")
        private val sowdustLine = Regex("""^Sowdust: (.+)$""")
        private val powderLine = Regex("""^(?:᠅\s*)?(Mithril|Gemstone|Glacite)(?: Powder)?: ([\d,.]+[kKmMbB]?)$""")
        private const val PET_HEADING = "Pet:"
        private const val POWDERS_HEADING = "Powders:"

        fun parse(rawLines: List<String>): ScoreboardTabData {
            val lines = rawLines.map { stripFormatting(it) }
            val trimmed = lines.map(String::trim)
            val profileMatch = trimmed.firstNotNullOfOrNull(profile::matchEntire)
            val levelMatch = trimmed.firstNotNullOfOrNull(level::matchEntire)
            return ScoreboardTabData(
                profileName = profileMatch?.groupValues?.get(1)?.trim(),
                profileSymbol = profileMatch?.groupValues?.get(2)?.firstOrNull(),
                skyblockLevel = levelMatch?.groupValues?.get(1)?.toIntOrNull(),
                skyblockXp = levelMatch?.groupValues?.get(2)?.toIntOrNull(),
                bank = trimmed.firstValue(bankLine),
                gems = trimmed.firstValue(gemsLine),
                soulflow = trimmed.firstValue(soulflowLine),
                copper = trimmed.firstValue(copperLine),
                sowdust = trimmed.firstValue(sowdustLine),
                pet = section(lines, PET_HEADING).take(2),
                powders = section(lines, POWDERS_HEADING).mapNotNull { line ->
                    val match = powderLine.matchEntire(line) ?: return@mapNotNull null
                    val kind = PowderKind.entries.first { it.label == match.groupValues[1] }
                    Powder(kind, match.groupValues[2])
                },
            )
        }

        private fun List<String>.firstValue(pattern: Regex): String? =
            firstNotNullOfOrNull { pattern.matchEntire(it)?.groupValues?.get(1)?.trim() }

        private fun section(lines: List<String>, heading: String): List<String> {
            val start = lines.indexOfFirst { it.trim().equals(heading, ignoreCase = true) }
            if (start < 0) return emptyList()
            return lines.asSequence().drop(start + 1)
                .takeWhile { it.startsWith(" ") && it.isNotBlank() }
                .map(String::trim)
                .toList()
        }
    }
}
