package dev.gsm.features.farming

import dev.gsm.features.farming.GardenSuiteLogic.Crop
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting

internal object GardenMenusLogic {
    data class Cost(val name: String, val count: Long)

    enum class Medal(val label: String, val bronzeValue: Int) {
        GOLD("Gold medal", 8), SILVER("Silver medal", 2), BRONZE("Bronze medal", 1),
    }

    enum class Bracket { DIAMOND, PLATINUM, GOLD, SILVER, BRONZE }

    data class ContestBrackets(val crop: Crop, val amounts: Map<Bracket, Long>)

    enum class Cloak { UNKNOWN, ZORROS_CAPE, OTHER }

    const val SKYMART_PREFIX = "SkyMart "
    const val ANITA_TITLE = "Anita"
    private const val ZORROS_CAPE = "ZORROS_CAPE"
    const val CLOAK_SLOT = 19
    const val CONTEST_BLOCKS_PER_SECOND = 20.0
    private const val CONTEST_SECONDS = 1_200.0
    private const val COPPER = "Copper"

    private val costHeader = Regex("""^(?:Donation )?Costs?(?: to unlock)?:?(?: (.+))?$""")
    private val amountFirst = Regex("""^([\d,]+) ([\w' -]+)$""")
    private val nameFirst = Regex("""^(.+?)(?: x([\d,]+))?$""")
    private val stopLine = Regex("""^(?:Left |Right )?Click to .*|^You can'?t afford.*|^Requires .*""")
    private val yourContests = Regex("""^(?:\(\d+/\d+\) )?Your Contests$""")
    private val contestCrop = Regex("""^(.+) Contest$""")
    private val bracketLine = Regex("""(Diamond|Platinum|Gold|Silver|Bronze) \(Top \d{1,2}%\): ([\d,]+)""", RegexOption.IGNORE_CASE)
    private val equipped = Regex("""^You equipped an? (.+)!$""")

    private val baseDrops = mapOf(
        Crop.WHEAT to 1.0, Crop.CARROT to 3.0, Crop.POTATO to 3.0, Crop.NETHER_WART to 2.5, Crop.PUMPKIN to 1.0,
        Crop.MELON to 5.0, Crop.COCOA to 3.0, Crop.CANE to 2.0, Crop.CACTUS to 2.0, Crop.MUSHROOM to 1.0,
        Crop.SUNFLOWER to 2.0, Crop.MOONFLOWER to 2.0, Crop.WILD_ROSE to 2.0,
    )

    fun costs(lore: List<String>): List<Cost> {
        val lines = lore.map { stripFormatting(it).trim() }
        val heading = lines.indexOfFirst { costHeader.matches(it) }
        if (heading < 0) return emptyList()
        costHeader.matchEntire(lines[heading])?.groupValues?.get(1)?.takeIf(String::isNotEmpty)?.let { inline ->
            return listOfNotNull(cost(inline))
        }
        return lines.drop(heading + 1).takeWhile { it.isNotEmpty() && !stopLine.matches(it) }.mapNotNull(::cost)
    }

    private fun cost(line: String): Cost? {
        amountFirst.matchEntire(line)?.let { match ->
            val count = SkyBlockNumbers.parseGroupedLong(match.groupValues[1]) ?: return null
            return Cost(match.groupValues[2].trim(), count)
        }
        val match = nameFirst.matchEntire(line) ?: return null
        val count = match.groupValues[2].ifEmpty { "1" }.let(SkyBlockNumbers::parseGroupedLong) ?: return null
        return Cost(match.groupValues[1].trim(), count)
    }

    fun copper(costs: List<Cost>): Long? = costs.firstOrNull { it.name.equals(COPPER, true) }?.count

    fun bronzeMedals(costs: List<Cost>): Long? {
        var total = 0L
        var found = false
        for (cost in costs) {
            val medal = Medal.entries.firstOrNull { it.label.equals(cost.name, true) } ?: continue
            total += cost.count * medal.bronzeValue
            found = true
        }
        return total.takeIf { found }
    }

    fun otherCosts(costs: List<Cost>): List<Cost> = costs.filter { cost ->
        !cost.name.equals(COPPER, true) && Medal.entries.none { it.label.equals(cost.name, true) }
    }

    fun perUnit(itemValue: Double, otherCost: Double, units: Long): Double? =
        units.takeIf { it > 0 }?.let { (itemValue - otherCost) / it }

    fun isYourContests(title: String): Boolean = yourContests.matches(title)

    fun contestBrackets(lore: List<String>): ContestBrackets? {
        val lines = lore.map { stripFormatting(it).trim() }
        val crop = lines.firstNotNullOfOrNull { contestCrop.matchEntire(it)?.groupValues?.get(1)?.let(GardenSuiteLogic::cropByName) }
            ?: return null
        val amounts = buildMap {
            for (line in lines) {
                val match = bracketLine.find(line) ?: continue
                val bracket = Bracket.valueOf(match.groupValues[1].uppercase())
                SkyBlockNumbers.parseGroupedLong(match.groupValues[2])?.let { put(bracket, it) }
            }
        }
        return ContestBrackets(crop, amounts).takeIf { amounts.isNotEmpty() }
    }

    fun fortuneNeeded(crops: Long, crop: Crop, blocksPerSecond: Double = CONTEST_BLOCKS_PER_SECOND): Double {
        val drops = baseDrops.getValue(crop)
        return (crops * 100.0 / (blocksPerSecond * drops * CONTEST_SECONDS) - 100).coerceAtLeast(0.0)
    }

    fun millisNeeded(crops: Long, cropsPerHour: Double): Long? =
        cropsPerHour.takeIf { it > 0 }?.let { (crops / it * 3_600_000).toLong() }

    fun isClaimable(name: String, lore: List<String>): Boolean =
        stripFormatting(name).trim() == "Bulk Claim" || isClaimableContest(lore)

    fun isClaimableContest(lore: List<String>): Boolean =
        lore.lastOrNull()?.let { stripFormatting(it).trim() } == "Click to claim reward!"

    fun equippedItem(raw: String): String? = equipped.matchEntire(stripFormatting(raw).trim())?.groupValues?.get(1)

    fun isCloakName(name: String): Boolean = name.endsWith("Cape") || name.endsWith("Cloak")

    fun equippedCloak(raw: String): Cloak? = equippedItem(raw)?.takeIf(::isCloakName)?.let { name ->
        if (name == "Zorro's Cape") Cloak.ZORROS_CAPE else Cloak.OTHER
    }

    fun cloakFromItemId(id: String?): Cloak = if (id == ZORROS_CAPE) Cloak.ZORROS_CAPE else Cloak.OTHER

    fun blocksContestClaim(cloak: Cloak): Boolean = cloak == Cloak.OTHER

    private val deskPlotPestCount = Regex("""(?:Pests?:\s*|This plot has\s+)(\d+)\s*(?:pests?)?""", RegexOption.IGNORE_CASE)

    fun isDeskPlotsMenu(title: String): Boolean {
        val clean = stripFormatting(title).trim()
        return clean == "Configure Plots" || clean == "The Garden" || clean.startsWith("Desk")
    }

    fun deskPlotPests(lore: List<String>): Int? = lore.firstNotNullOfOrNull { line ->
        deskPlotPestCount.find(stripFormatting(line).trim())?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
    }
}
