package dev.gsm.features.farming

import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting
import kotlin.math.ceil
import kotlin.math.floor

internal object ComposterLogic {
    const val MENU_TITLE = "Composter"
    const val UPGRADES_TITLE = "Composter Upgrades"
    private val composterNoises = setOf("block.piston.extend", "block.water.ambient", "entity.chicken.egg", "entity.wolf.growl")
    private const val BASE_COMPOST_MILLIS = 600_000.0
    private const val BASE_ORGANIC_MATTER = 4_000.0
    private const val BASE_FUEL = 2_000.0

    enum class Upgrade(val displayName: String, val slot: Int) {
        SPEED("Composter Speed", 20),
        MULTI_DROP("Multi Drop", 21),
        FUEL_CAP("Fuel Cap", 22),
        ORGANIC_MATTER_CAP("Organic Matter Cap", 23),
        COST_REDUCTION("Cost Reduction", 24),
    }

    data class Levels(val levels: Map<Upgrade, Int>) {
        operator fun get(upgrade: Upgrade): Int = levels[upgrade] ?: 0
        val maxOrganicMatter: Long get() = 40_000L + get(Upgrade.ORGANIC_MATTER_CAP) * 30_000L
        val maxFuel: Long get() = 100_000L + get(Upgrade.FUEL_CAP) * 30_000L
        val compostMillis: Double get() = BASE_COMPOST_MILLIS / (1 + get(Upgrade.SPEED) * 0.2)
        val organicMatterPerCompost: Double get() = BASE_ORGANIC_MATTER * costFactor
        val fuelPerCompost: Double get() = BASE_FUEL * costFactor
        private val costFactor: Double get() = 1.0 - get(Upgrade.COST_REDUCTION) / 100.0

        fun encode(): Map<String, Int> = levels.mapKeys { it.key.name }

        companion object {
            fun decode(raw: Map<String, Int>): Levels =
                Levels(raw.mapNotNull { (key, level) -> Upgrade.entries.firstOrNull { it.name == key }?.let { it to level } }.toMap())
        }
    }

    data class Supply(val id: String, val perItem: Double, val coinsPerUnit: Double, val itemsToFill: Long, val fillCost: Double)

    private val upgradeName = Regex("""^(${Upgrade.entries.joinToString("|") { Regex.escape(it.displayName) }})(?: ([IVXLCDM]+|\d+))?$""")

    fun upgrade(name: String): Pair<Upgrade, Int>? {
        val match = upgradeName.matchEntire(stripFormatting(name).trim()) ?: return null
        val upgrade = Upgrade.entries.first { it.displayName == match.groupValues[1] }
        val raw = match.groupValues[2]
        val level = when {
            raw.isEmpty() -> 0
            raw.all(Char::isDigit) -> raw.toIntOrNull() ?: return null
            else -> SkyBlockNumbers.parseRomanNumeral(raw) ?: return null
        }
        return upgrade to level
    }

    fun isComposterNoise(soundPath: String): Boolean = soundPath in composterNoises

    fun amount(raw: String?): Double? =
        raw?.let { SkyBlockNumbers.parseCompactNumber(stripFormatting(it).substringBefore('/').trim().substringBefore(' ')) }
            ?.takeIf { it >= 0 }

    fun emptyInMillis(organicMatter: Double, fuel: Double, nextCompostMillis: Long?, levels: Levels): Long {
        val perCompost = levels.compostMillis
        val nextLeft = nextCompostMillis ?: 0L
        val fraction = nextLeft / perCompost
        val byMatter = untilExhausted(organicMatter, fraction, levels.organicMatterPerCompost)
        val byFuel = untilExhausted(fuel, fraction, levels.fuelPerCompost)
        return nextLeft + (minOf(byMatter, byFuel) * perCompost).toLong()
    }

    private fun untilExhausted(amount: Double, fraction: Double, perCompost: Double): Double {
        val afterNext = amount - fraction * perCompost
        return floor(afterNext / perCompost).coerceAtLeast(0.0)
    }

    fun cheapest(values: Map<String, Double>, current: Double, capacity: Long, price: (String) -> Double?): Supply? =
        values.mapNotNull { (id, perItem) ->
            if (!perItem.isFinite() || perItem <= 0) return@mapNotNull null
            val coins = price(id)?.takeIf { it.isFinite() && it > 0 } ?: return@mapNotNull null
            val missing = (capacity - current).coerceAtLeast(0.0)
            val items = ceil(missing / perItem).toLong()
            Supply(id, perItem, coins / perItem, items, items * coins)
        }.minByOrNull { it.coinsPerUnit }
}

internal class ComposterLowWatch {
    enum class Resource(val label: String) { ORGANIC_MATTER("organic matter"), FUEL("fuel") }

    private val low = mutableSetOf<Resource>()

    fun update(levels: Map<Resource, Double?>, limits: Map<Resource, Double>): List<Resource> = buildList {
        for ((resource, amount) in levels) {
            val limit = limits[resource] ?: continue
            if (amount == null) continue
            if (amount >= limit) {
                low.remove(resource)
            } else if (low.add(resource)) {
                add(resource)
            }
        }
    }

    fun clear() = low.clear()
}

internal class ComposterEmptyWatch {
    private var wasEmpty: Boolean? = null

    fun update(composter: GardenSuiteLogic.Composter): String? {
        val shortage = composter.shortage
        val newlyEmpty = shortage?.takeIf { wasEmpty == false }
        val reported = composter.status != null || composter.timeLeft != null || composter.fuel != null || composter.organicMatter != null
        if (shortage != null || reported) wasEmpty = shortage != null
        return newlyEmpty
    }

    fun clear() {
        wasEmpty = null
    }
}
