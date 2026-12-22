package dev.gsm.features.events

import dev.gsm.features.farming.GardenMenusLogic
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.formatCoins
import dev.gsm.util.formatRemaining
import dev.gsm.util.stripFormatting
import net.minecraft.core.component.DataComponents
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

internal object ChocolateFactoryLogic {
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
        val bestAffordable: Upgrade?
            get() {
                val balance = chocolate ?: return null
                return upgrades.firstOrNull { it.cost <= balance }
            }

        fun upgradeForSlot(slot: Int): Upgrade? = upgrades.firstOrNull { it.slot == slot }

        fun paybackMillis(upgrade: Upgrade): Long? {
            val millis = upgrade.paybackSeconds.multiply(BigDecimal(1000)).setScale(0, RoundingMode.CEILING)
            return millis.takeIf { it <= BigDecimal(Long.MAX_VALUE) }?.toLong()
        }

        fun millisUntilAffordable(upgrade: Upgrade): Long? =
            ChocolateFactoryStatsLogic.millisUntil(upgrade.cost, chocolate, production)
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
        val dashboard = cleanSlots.filter { cost(it.lore) == null }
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
        val price = cost(slot.lore) ?: return null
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

    private fun cost(lore: List<String>): BigDecimal? =
        GardenMenusLogic.costs(lore).firstOrNull { it.name.equals(CHOCOLATE, ignoreCase = true) }?.count?.toBigDecimal()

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
    private const val CHOCOLATE = "Chocolate"
}

internal object ChocolateFactoryStatsLogic {
    enum class Line(val label: String, val defaultShown: Boolean = true) {
        CHOCOLATE("Chocolate"),
        PER_SECOND("Per second"),
        PER_HOUR("Per hour", defaultShown = false),
        THIS_PRESTIGE("This prestige"),
        ALL_TIME("All-time"),
        PRESTIGE("Prestige progress"),
        TIME_TO_PRESTIGE("Time to prestige"),
        MULTIPLIER("Multiplier"),
        BARN("Barn"),
        TIME_TOWER("Time tower"),
        LEADERBOARD("Leaderboard", defaultShown = false),
        BEST_UPGRADE("Time to best upgrade"),
        HITMAN("hitman"),
        HITMAN_FULL("hitman full in"),
        HITMAN_COST("hitman slot cost", defaultShown = false),
    }

    data class Ratio(val current: Int, val max: Int)

    data class Stats(
        val chocolate: BigDecimal? = null,
        val perSecond: BigDecimal? = null,
        val allTime: BigDecimal? = null,
        val thisPrestige: BigDecimal? = null,
        val prestigeLevel: Int? = null,
        val prestigeCost: BigDecimal? = null,
        val multiplier: BigDecimal? = null,
        val barn: Ratio? = null,
        val towerCharges: Ratio? = null,
        val towerStatus: ChocolateFactoryLogic.TowerStatus? = null,
        val leaderboard: Long? = null,
        val bestUpgradeCost: BigDecimal? = null,
        val hitman: ChocolateHitman.Status? = null,
    )

    data class Snapshot(val stats: Stats, val capturedAt: Long)

    private const val CHOCOLATE_COLOR = 0xFFFFAA00.toInt()

    private const val INTEGER = """\d+(?:,\d{3})*"""
    private val allTime = Regex("""All-time Chocolate: ($INTEGER)""")
    private val thisPrestige = Regex("""Chocolate this Prestige: ($INTEGER)""")
    private val prestigeCost = Regex("""Requires (\S+) Chocolate this\b""")
    private val prestigeName = Regex("""^Chocolate Factory ([IVXL]+)$""")
    private val multiplier = Regex("""Total Multiplier: (\d+(?:\.\d+)?)x""")
    private val barn = Regex("""Your Barn: (\d+)/(\d+) Rabbits""")
    private val charges = Regex("""Charges: (\d+)/(\d+)""")
    private val leaderboard = Regex("""You are #($INTEGER)""")

    fun parse(slots: List<ChocolateFactoryLogic.SlotLore>): Stats {
        val clean = slots.map { slot ->
            slot.copy(name = stripFormatting(slot.name).trim(), lore = slot.lore.map { stripFormatting(it).trim() })
        }
        val analysis = ChocolateFactoryLogic.analyze(clean)
        val lines = clean.flatMap { it.lore }
        return Stats(
            chocolate = analysis.chocolate,
            perSecond = analysis.production,
            allTime = allTime.first(lines)?.groupValues?.get(1)?.let(::decimal),
            thisPrestige = thisPrestige.first(lines)?.groupValues?.get(1)?.let(::decimal),
            prestigeLevel = clean.firstNotNullOfOrNull { prestigeName.matchEntire(it.name)?.groupValues?.get(1) }
                ?.let(SkyBlockNumbers::parseRomanNumeral),
            prestigeCost = prestigeCost.first(lines)?.groupValues?.get(1)
                ?.let(SkyBlockNumbers::parseCompactNumber)?.takeIf { it > 0.0 }?.toBigDecimal(),
            multiplier = multiplier.first(lines)?.groupValues?.get(1)?.toBigDecimalOrNull(),
            barn = barn.first(lines)?.ratio(),
            towerCharges = charges.first(lines)?.ratio(),
            towerStatus = analysis.towerStatus,
            leaderboard = leaderboard.first(lines)?.groupValues?.get(1)?.let(SkyBlockNumbers::parseGroupedLong),
            bestUpgradeCost = analysis.best?.cost,
            hitman = ChocolateHitman.parse(lines),
        )
    }

    fun extrapolate(value: BigDecimal, perSecond: BigDecimal?, elapsedMillis: Long): BigDecimal {
        if (perSecond == null || elapsedMillis <= 0) return value
        return value + perSecond * BigDecimal(elapsedMillis).divide(BigDecimal(1000), MathContext.DECIMAL64)
    }

    fun millisUntil(target: BigDecimal?, current: BigDecimal?, perSecond: BigDecimal?): Long? {
        if (target == null || current == null) return null
        val missing = target - current
        if (missing.signum() <= 0) return 0
        if (perSecond == null || perSecond.signum() <= 0) return null
        val millis = missing.multiply(BigDecimal(1000)).divide(perSecond, 0, RoundingMode.CEILING)
        return millis.takeIf { it <= BigDecimal(Long.MAX_VALUE) }?.toLong()
    }

    fun barnNearlyFull(barn: Ratio, freeSpaceWarning: Int): Boolean = barn.max - barn.current <= freeSpaceWarning

    fun affordableUpgrade(snapshot: Snapshot, now: Long): BigDecimal? {
        val stats = snapshot.stats
        val cost = stats.bestUpgradeCost ?: return null
        val chocolate = stats.chocolate ?: return null
        val elapsed = (now - snapshot.capturedAt).coerceAtLeast(0)
        return cost.takeIf { extrapolate(chocolate, stats.perSecond, elapsed) >= it }
    }

    fun formatTime(millis: Long?): String = if (millis == null) "never" else formatRemaining(millis)

    fun lines(snapshot: Snapshot, now: Long, selected: Set<Line>, hitmanSlotCosts: List<Long> = emptyList()): List<HudLine> {
        val stats = snapshot.stats
        val elapsed = (now - snapshot.capturedAt).coerceAtLeast(0)
        val rate = stats.perSecond
        val chocolate = stats.chocolate?.let { extrapolate(it, rate, elapsed) }
        val prestigeProgress = (stats.thisPrestige ?: stats.allTime)?.let { extrapolate(it, rate, elapsed) }
        return buildList {
            for (line in Line.entries) {
                if (line !in selected) continue
                val hudLine = when (line) {
                    Line.CHOCOLATE -> chocolate?.let { chocolateLine("Chocolate", it) }
                    Line.PER_SECOND -> rate?.let { chocolateLine("Per second", it) }
                    Line.PER_HOUR -> rate?.let { chocolateLine("Per hour", it * BigDecimal(3_600)) }
                    Line.THIS_PRESTIGE -> stats.thisPrestige?.takeIf { stats.prestigeLevel != 1 }
                        ?.let { chocolateLine("This prestige", extrapolate(it, rate, elapsed)) }
                    Line.ALL_TIME -> stats.allTime?.let { chocolateLine("All-time", extrapolate(it, rate, elapsed)) }
                    Line.PRESTIGE -> prestigeRatio(prestigeProgress, stats.prestigeCost)?.let { prestigeLine(stats.prestigeLevel, it) }
                    Line.TIME_TO_PRESTIGE -> stats.prestigeCost?.let { timeLine("Time to prestige", millisUntil(it, prestigeProgress, rate)) }
                    Line.MULTIPLIER -> stats.multiplier?.let { HudText.line("Multiplier", "${it.stripTrailingZeros().toPlainString()}x", HudText.AQUA) }
                    Line.BARN -> stats.barn?.let { HudText.line("Barn", "${it.current}/${it.max}", if (it.current >= it.max) HudText.BAD else HudText.GOOD) }
                    Line.TIME_TOWER -> stats.towerCharges?.let { towerLine(it, stats.towerStatus) }
                    Line.LEADERBOARD -> stats.leaderboard?.let { HudText.line("Leaderboard", "#$it", HudText.AQUA) }
                    Line.BEST_UPGRADE -> stats.bestUpgradeCost?.let { timeLine("Best upgrade in", millisUntil(it, chocolate, rate)) }
                    Line.HITMAN -> stats.hitman?.let(::hitmanLine)
                    Line.HITMAN_FULL -> stats.hitman?.takeIf { HoppityLogic.huntYear(now) != null }?.let { hitmanFillLine(ChocolateHitman.fillTime(it, snapshot.capturedAt), now) }
                    Line.HITMAN_COST -> stats.hitman?.let { hitman ->
                        ChocolateHitman.remainingSlotCost(hitmanSlotCosts, hitman.purchasedSlots)?.let {
                            HudText.line("Hitman slots left", "${hitman.maxSlots - hitman.purchasedSlots}, ${amount(BigDecimal(it))} coins", HudText.COINS)
                        }
                    }
                }
                if (hudLine != null) add(hudLine)
            }
        }
    }

    fun chocolateLine(label: String, value: BigDecimal): HudLine = HudText.line(label, amount(value), CHOCOLATE_COLOR)

    fun prestigeLine(level: Int?, ratio: BigDecimal): HudLine {
        val label = "Prestige" + level?.let { " (${SkyBlockNumbers.toRomanNumeral(it)})" }.orEmpty()
        val percent = "${(ratio * BigDecimal(100)).setScale(0, RoundingMode.FLOOR).toPlainString()}%"
        return HudText.line(label, percent, if (ratio >= BigDecimal.ONE) HudText.GOOD else HudText.WARN)
    }

    fun timeLine(label: String, millis: Long?): HudLine = when {
        millis == null -> HudText.line(label, formatTime(null), HudText.MUTED)
        millis <= 0 -> HudText.line(label, formatTime(millis), HudText.GOOD)
        else -> HudText.line(label, formatTime(millis), HudText.AQUA)
    }

    private fun towerLine(charges: Ratio, status: ChocolateFactoryLogic.TowerStatus?): HudLine {
        val line = HudText.line("Time tower", "${charges.current}/${charges.max}", HudText.progressColor(charges.current, charges.max))
        return if (status == ChocolateFactoryLogic.TowerStatus.ACTIVE) HudLine(line.spans + HudSpan(" active", HudText.GOOD)) else line
    }

    private fun hitmanLine(hitman: ChocolateHitman.Status): HudLine = HudLine(listOf(
        HudSpan("Hitman: ", HudText.LABEL),
        HudSpan("${hitman.availableEggs} eggs", if (hitman.availableEggs > 0) HudText.GOOD else HudText.MUTED),
        HudSpan(", ", HudText.LABEL),
        HudSpan("${hitman.purchasedSlots}/${hitman.maxSlots} slots", HudText.progressColor(hitman.purchasedSlots, hitman.maxSlots)),
    ))

    private fun hitmanFillLine(fill: ChocolateHitman.FillTime, now: Long): HudLine = when (fill) {
        ChocolateHitman.FillTime.Full -> HudText.text("Hitman full", HudText.GOOD)
        ChocolateHitman.FillTime.AfterHunt -> HudText.text("Hitman won't fill before the hunt ends", HudText.MUTED)
        is ChocolateHitman.FillTime.At -> HudText.line("Hitman full in", formatRemaining(fill.wallMs - now), HudText.AQUA)
    }

    private fun prestigeRatio(progress: BigDecimal?, cost: BigDecimal?): BigDecimal? {
        if (progress == null || cost == null || cost.signum() <= 0) return null
        return progress.divide(cost, MathContext.DECIMAL64).coerceAtMost(BigDecimal.ONE)
    }

    private fun amount(value: BigDecimal): String = formatCoins(value.toDouble())

    private fun decimal(text: String): BigDecimal? = text.replace(",", "").toBigDecimalOrNull()

    private fun Regex.first(lines: List<String>): MatchResult? = lines.firstNotNullOfOrNull { find(it) }

    private fun MatchResult.ratio(): Ratio? {
        val current = groupValues[1].toIntOrNull() ?: return null
        val max = groupValues[2].toIntOrNull()?.takeIf { it > 0 } ?: return null
        return Ratio(current, max)
    }
}

internal object ChocolateShopLogic {
    const val TITLE = "Chocolate Shop"
    private const val CHOCOLATE = "Chocolate"
    private const val PER_MILLION = 1_000_000.0

    data class Offer(val name: String, val chocolate: Long, val coinsPerMillion: Double)

    fun offer(name: String, lore: List<String>, itemValue: Double, priceOf: (String) -> Double?): Offer? {
        val costs = GardenMenusLogic.costs(lore)
        val chocolate = costs.firstOrNull { it.name.equals(CHOCOLATE, ignoreCase = true) }?.count ?: return null
        val other = costs.filterNot { it.name.equals(CHOCOLATE, ignoreCase = true) }
            .sumOf { cost -> (priceOf(cost.name) ?: return null) * cost.count }
        val perChocolate = GardenMenusLogic.perUnit(itemValue, other, chocolate) ?: return null
        return Offer(name, chocolate, perChocolate * PER_MILLION)
    }
}
