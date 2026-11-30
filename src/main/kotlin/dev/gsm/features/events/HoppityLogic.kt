package dev.gsm.features.events

import dev.gsm.util.stripFormatting
import net.minecraft.core.component.DataComponents
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import java.math.BigDecimal
import java.math.MathContext

internal object HoppityLogic {
    enum class Meal(val displayName: String) {
        BREAKFAST("Breakfast"),
        LUNCH("Lunch"),
        DINNER("Dinner"),
        BRUNCH("Brunch"),
        DEJEUNER("Déjeuner"),
        SUPPER("Supper"),
    }

    enum class EggEvent { SPAWNED, FOUND, ALREADY_COLLECTED }
    enum class EggStatus { AVAILABLE, COLLECTED }

    data class EggMessage(val meal: Meal, val event: EggEvent)

    private val mealsByName = Meal.entries.associateBy(Meal::displayName)
    private val mealNames = mealsByName.keys.joinToString("|")
    private val prefix = "HOPPITY'S HUNT"
    private val spawned = Regex("""$prefix A Chocolate ($mealNames) Egg has appeared!""")
    private val found = Regex("""$prefix You found a Chocolate ($mealNames) Egg(?: [^\r\n]+)?[!.]""")
    private val alreadyCollected = Regex("""You have already collected this Chocolate ($mealNames) Egg!(?: Try again when it respawns!)?""")

    fun parse(raw: String): EggMessage? {
        val line = stripFormatting(raw).trim().replace('’', '\'')
        return eggMessage(spawned, line, EggEvent.SPAWNED)
            ?: eggMessage(found, line, EggEvent.FOUND)
            ?: eggMessage(alreadyCollected, line, EggEvent.ALREADY_COLLECTED)
    }

    private fun eggMessage(pattern: Regex, line: String, event: EggEvent): EggMessage? {
        val name = pattern.matchEntire(line)?.groupValues?.get(1) ?: return null
        return EggMessage(mealsByName.getValue(name), event)
    }

    class EggTracker {
        private val meals = mutableMapOf<Meal, EggStatus>()
        private var huntYear: Long? = null

        operator fun get(meal: Meal): EggStatus? = meals[meal]

        fun updateHunt(now: Long): Boolean {
            val year = huntYear(now)
            if (huntYear != year) {
                meals.clear()
                huntYear = year
            }
            return year != null
        }

        fun record(message: EggMessage, now: Long): Boolean {
            if (!updateHunt(now)) return false
            meals[message.meal] = when (message.event) {
                EggEvent.SPAWNED -> EggStatus.AVAILABLE
                EggEvent.FOUND, EggEvent.ALREADY_COLLECTED -> EggStatus.COLLECTED
            }
            return true
        }

        fun clear() {
            huntYear = null
            meals.clear()
        }
    }

    fun huntYear(now: Long): Long? {
        val elapsed = now - SkyBlockCalendar.EPOCH_MS
        return if (elapsed >= 0 && elapsed % SkyBlockCalendar.YEAR_MS < HUNT_DURATION) elapsed / SkyBlockCalendar.YEAR_MS + 1 else null
    }

    private const val HUNT_DURATION = 3 * SkyBlockCalendar.MONTH_MS
}

internal object ChocolateFactory {
    enum class TowerStatus { ACTIVE, INACTIVE }
    enum class StrayRabbit(val label: String) {
        STRAY("Stray Rabbit"),
        GOLDEN("Golden Rabbit"),
    }

    data class SlotLore(val index: Int, val name: String, val lore: List<String>)

    data class Upgrade(val slot: Int, val cost: BigDecimal, val deltaProduction: BigDecimal) {
        val paybackSeconds: BigDecimal get() = cost.divide(deltaProduction, MathContext.DECIMAL128)
    }

    data class Analysis(
        val chocolate: BigDecimal?,
        val production: BigDecimal?,
        val towerStatus: TowerStatus?,
        val upgrades: List<Upgrade>,
    ) {
        val best: Upgrade? get() = upgrades.firstOrNull()
    }

    data class ChocolateFactorySnapshot(val analysis: Analysis, val strayRabbits: Map<Int, StrayRabbit>, val readyTowerSlot: Int?)

    class SnapshotCache {
        private var menu: Any? = null
        private var previousItems = emptyList<ItemStack>()
        private var snapshot: ChocolateFactorySnapshot? = null

        fun update(menu: Any, size: Int, itemAt: (Int) -> ItemStack): ChocolateFactorySnapshot {
            val current = get(menu)
            if (current != null && size == previousItems.size && previousItems.indices.all { index ->
                    ItemStack.matches(previousItems[index], itemAt(index))
                }) return current

            val items = List(size) { itemAt(it).copy() }
            val lore = items.mapIndexedNotNull { index, item ->
                if (item.isEmpty) return@mapIndexedNotNull null
                SlotLore(index, item.hoverName.string, item.get(DataComponents.LORE)?.lines()?.map { it.string }.orEmpty())
            }
            val rabbits = buildMap {
                for (slot in lore) {
                    if (slot.index !in straySlots || !items[slot.index].`is`(Items.PLAYER_HEAD)) continue
                    strayRabbit(slot.name)?.let { put(slot.index, it) }
                }
            }
            val next = ChocolateFactorySnapshot(analyze(lore), rabbits, readyTowerSlot(lore))
            this.menu = menu
            previousItems = items
            snapshot = next
            return next
        }

        fun get(menu: Any): ChocolateFactorySnapshot? = snapshot.takeIf { this.menu === menu }

        fun matchesSlot(index: Int, item: ItemStack): Boolean =
            previousItems.getOrNull(index)?.let { ItemStack.matches(it, item) } == true

        fun clear() {
            menu = null
            previousItems = emptyList()
            snapshot = null
        }
    }

    const val TITLE = "Chocolate Factory"
    val straySlots = 0..26

    private const val INTEGER = """\d+(?:,\d{3})*"""
    private const val DECIMAL = """$INTEGER(?:\.\d+)?"""
    private val balance = Regex("""($INTEGER) Chocolate""")
    private val production = Regex("""(?<![+\d.,])($DECIMAL) Chocolate per second""")
    private val cost = Regex("""\bCost:?\s+($INTEGER) Chocolate\b""")
    private val status = Regex("""\bStatus: (ACTIVE|INACTIVE)\b""")
    private val towerCharges = Regex("""\bCharges: (\d+)/\d+""")
    private val totalMultiplier = Regex("""\bTotal Multiplier: ($DECIMAL)x\b""")
    private val flatGain = Regex("""\+\s*($DECIMAL) Chocolate(?:/s| per second)\b""")
    private val bareGain = Regex("""\+\s*($DECIMAL)""")
    private val multiplierGain = Regex("""\+\s*($DECIMAL)x Chocolate per second\b""")

    fun readyTowerSlot(slots: List<SlotLore>): Int? = slots.firstOrNull { slot ->
        val lore = slot.lore.map { stripFormatting(it).trim() }
        val charges = lore.firstNotNullOfOrNull { towerCharges.find(it)?.groupValues?.get(1)?.toIntOrNull() }
        charges != null && charges > 0 && lore.any { status.find(it)?.groupValues?.get(1) == TowerStatus.INACTIVE.name }
    }?.index

    fun strayRabbit(raw: String): StrayRabbit? {
        val name = stripFormatting(raw).trim()
        return when {
            name == "Golden Rabbit" || name.startsWith("Golden Rabbit - ") -> StrayRabbit.GOLDEN
            name == "CLICK ME!" || name == "Stray Rabbit" -> StrayRabbit.STRAY
            else -> null
        }
    }

    fun analyze(slots: List<SlotLore>): Analysis {
        val cleanSlots = slots.map { slot ->
            slot.copy(name = stripFormatting(slot.name).trim(), lore = slot.lore.map { stripFormatting(it).trim() })
        }
        val dashboard = cleanSlots.filter { cost.valueIn(it.lore) == null }
        val dashboardLines = (dashboard.filter { it.index == PRODUCTION_SLOT } + dashboard.filter { it.index != PRODUCTION_SLOT })
            .flatMap { listOf(it.name) + it.lore }
        val chocolate = dashboardLines.firstNotNullOfOrNull { balance.matchEntire(it)?.groupValues?.get(1)?.asDecimal() }
        val cps = production.valueIn(dashboardLines)
        val multiplier = totalMultiplier.valueIn(dashboardLines)?.takeIf { it.signum() > 0 }
        val tower = cleanSlots.firstNotNullOfOrNull { slot ->
            slot.lore.firstNotNullOfOrNull { status.find(it)?.groupValues?.get(1)?.let(TowerStatus::valueOf) }
        }
        val upgrades = cleanSlots.mapNotNull { slot -> upgrade(slot, cps, multiplier) }
            .sortedWith { first, second ->
                val byPayback = (first.cost * second.deltaProduction).compareTo(second.cost * first.deltaProduction)
                if (byPayback == 0) first.slot.compareTo(second.slot) else byPayback
            }
        return Analysis(chocolate, cps, tower, upgrades)
    }

    private fun upgrade(slot: SlotLore, production: BigDecimal?, multiplier: BigDecimal?): Upgrade? {
        val price = cost.valueIn(slot.lore) ?: return null
        val flat = flatGain.valuesIn(slot.lore).ifEmpty {
            slot.lore.mapNotNull { bareGain.matchEntire(it)?.groupValues?.get(1)?.asDecimal() }
        }
        val boosts = multiplierGain.valuesIn(slot.lore)
        val delta = when {
            flat.isNotEmpty() -> increase(flat) * (multiplier ?: BigDecimal.ONE)
            boosts.isNotEmpty() && production != null && multiplier != null ->
                production.divide(multiplier, MathContext.DECIMAL128) * increase(boosts)
            else -> return null
        }
        return Upgrade(slot.index, price, delta).takeIf { delta.signum() > 0 }
    }

    private fun increase(values: List<BigDecimal>): BigDecimal = when (values.size) {
        1 -> values.single()
        else -> values[1] - values[0]
    }

    private fun Regex.valueIn(lines: List<String>): BigDecimal? = lines.firstNotNullOfOrNull { line ->
        find(line)?.groupValues?.get(1)?.asDecimal()
    }

    private fun Regex.valuesIn(lines: List<String>): List<BigDecimal> = lines.flatMap { line ->
        findAll(line).mapNotNull { it.groupValues[1].asDecimal() }.toList()
    }

    private fun String.asDecimal(): BigDecimal? = replace(",", "").toBigDecimalOrNull()

    private const val PRODUCTION_SLOT = 45
}
