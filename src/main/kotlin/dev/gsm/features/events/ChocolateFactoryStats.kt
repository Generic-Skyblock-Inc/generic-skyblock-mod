package dev.gsm.features.events

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.overlay.StorageProfileSelector
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.chestSlots
import dev.gsm.util.formatCoins
import dev.gsm.util.stripFormatting
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

internal object ChocolateFactoryStats : Feature(
    "chocolate_factory_stats", "Chocolate Factory Stats", "hud with chocolate, production and prestige progress", Category.EVENTS,
    defaultEnabled = true,
) {
    private val shownLines = multiSelect(
        "lines", "Lines", ChocolateFactoryStatsLogic.Line.entries.map { it.label },
        ChocolateFactoryStatsLogic.Line.entries.filter { it.defaultShown }.map { it.label }.toSet(),
    )
    private val statsHud = hud(
        "stats_hud", "Chocolate factory stats", HudBounds(x = 10f, y = 210f),
        listOf("Chocolate: 1.2B", "Per second: 85.3K", "Prestige: 62%", "Time to prestige: 3h 12m"),
    )
    private val profiles = StorageProfileSelector()
    private var profile: String? = null
    private var snapshot: ChocolateFactoryStatsLogic.Snapshot? = null
    private var ticks = 0

    init {
        listen<ClientTickEvent>(GsmMod.events) { event ->
            if (++ticks % SCAN_INTERVAL_TICKS != 0) return@listen
            val screen = event.client.gui.screen() as? AbstractContainerScreen<*> ?: return@listen
            if (stripFormatting(screen.title.string).trim() != ChocolateFactory.TITLE) return@listen
            capture(screen)
        }
        listen<TabListUpdateEvent>(GsmMod.events) { event -> profiles.tab(event.lines)?.let(::observeProfile) }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar) profiles.chat(event.plain)?.let(::observeProfile)
        }
        GsmMod.events.subscribe<WorldChangeEvent> { profiles.worldChanged() }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            snapshot = null
            profile = null
        }
        HudManager.registerTextHud(this, statsHud, title = "Chocolate Factory", linesProvider = ::hudLines)
    }

    override fun onDisable() {
        snapshot = null
    }

    private fun observeProfile(name: String) {
        if (profile != null && profile != name) snapshot = null
        profile = name
    }

    private fun capture(screen: AbstractContainerScreen<*>) {
        val slots = screen.chestSlots().mapIndexedNotNull { index, slot ->
            if (!slot.isActive || !slot.hasItem()) return@mapIndexedNotNull null
            val item = SkyBlockItemUtil.metadata(slot.item)
            ChocolateFactory.SlotLore(index, item.displayName, item.lore)
        }
        val stats = ChocolateFactoryStatsLogic.parse(slots)
        if (stats.chocolate != null || stats.perSecond != null) {
            snapshot = ChocolateFactoryStatsLogic.Snapshot(stats, System.currentTimeMillis())
        }
    }

    private fun hudLines(): List<String> {
        if (!GsmMod.skyBlock.inSkyBlock) return emptyList()
        val current = snapshot ?: return emptyList()
        val selected = ChocolateFactoryStatsLogic.Line.entries.filter { it.label in shownLines.value }.toSet()
        return ChocolateFactoryStatsLogic.lines(current, System.currentTimeMillis(), selected)
    }

    private const val SCAN_INTERVAL_TICKS = 10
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
        val towerStatus: ChocolateFactory.TowerStatus? = null,
        val leaderboard: Long? = null,
        val bestUpgradeCost: BigDecimal? = null,
    )

    data class Snapshot(val stats: Stats, val capturedAt: Long)

    private const val INTEGER = """\d+(?:,\d{3})*"""
    private val allTime = Regex("""All-time Chocolate: ($INTEGER)""")
    private val thisPrestige = Regex("""Chocolate this Prestige: ($INTEGER)""")
    private val prestigeCost = Regex("""Requires (\S+) Chocolate this\b""")
    private val prestigeName = Regex("""^Chocolate Factory ([IVXL]+)$""")
    private val multiplier = Regex("""Total Multiplier: (\d+(?:\.\d+)?)x""")
    private val barn = Regex("""Your Barn: (\d+)/(\d+) Rabbits""")
    private val charges = Regex("""Charges: (\d+)/(\d+)""")
    private val leaderboard = Regex("""You are #($INTEGER)""")

    fun parse(slots: List<ChocolateFactory.SlotLore>): Stats {
        val clean = slots.map { slot ->
            slot.copy(name = stripFormatting(slot.name).trim(), lore = slot.lore.map { stripFormatting(it).trim() })
        }
        val analysis = ChocolateFactory.analyze(clean)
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
            leaderboard = leaderboard.first(lines)?.groupValues?.get(1)?.replace(",", "")?.toLongOrNull(),
            bestUpgradeCost = analysis.best?.cost,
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
        return missing.multiply(BigDecimal(1000)).divide(perSecond, 0, RoundingMode.CEILING).toLong()
    }

    fun formatTime(millis: Long?): String = when {
        millis == null -> "never"
        millis <= 0 -> "now"
        else -> {
            val totalSeconds = (millis + 999) / 1000
            val days = totalSeconds / 86_400
            val hours = totalSeconds % 86_400 / 3_600
            val minutes = totalSeconds % 3_600 / 60
            val seconds = totalSeconds % 60
            when {
                days > 0 -> "${days}d ${hours}h"
                hours > 0 -> "${hours}h ${minutes}m"
                minutes > 0 -> "${minutes}m ${seconds}s"
                else -> "${seconds}s"
            }
        }
    }

    fun lines(snapshot: Snapshot, now: Long, selected: Set<Line>): List<String> {
        val stats = snapshot.stats
        val elapsed = (now - snapshot.capturedAt).coerceAtLeast(0)
        val rate = stats.perSecond
        val chocolate = stats.chocolate?.let { extrapolate(it, rate, elapsed) }
        val prestigeProgress = (stats.thisPrestige ?: stats.allTime)?.let { extrapolate(it, rate, elapsed) }
        return buildList {
            for (line in Line.entries) {
                if (line !in selected) continue
                val text = when (line) {
                    Line.CHOCOLATE -> chocolate?.let { "Chocolate: ${amount(it)}" }
                    Line.PER_SECOND -> rate?.let { "Per second: ${amount(it)}" }
                    Line.PER_HOUR -> rate?.let { "Per hour: ${amount(it * BigDecimal(3_600))}" }
                    Line.THIS_PRESTIGE -> stats.thisPrestige?.takeIf { stats.prestigeLevel != 1 }
                        ?.let { "This prestige: ${amount(extrapolate(it, rate, elapsed))}" }
                    Line.ALL_TIME -> stats.allTime?.let { "All-time: ${amount(extrapolate(it, rate, elapsed))}" }
                    Line.PRESTIGE -> percent(prestigeProgress, stats.prestigeCost)?.let { progress ->
                        val level = stats.prestigeLevel?.let { " (${SkyBlockNumbers.toRomanNumeral(it)})" }.orEmpty()
                        "Prestige$level: $progress"
                    }
                    Line.TIME_TO_PRESTIGE -> stats.prestigeCost?.let {
                        "Time to prestige: ${formatTime(millisUntil(it, prestigeProgress, rate))}"
                    }
                    Line.MULTIPLIER -> stats.multiplier?.let { "Multiplier: ${it.stripTrailingZeros().toPlainString()}x" }
                    Line.BARN -> stats.barn?.let { "Barn: ${it.current}/${it.max}" }
                    Line.TIME_TOWER -> stats.towerCharges?.let { charges ->
                        val status = when (stats.towerStatus) {
                            ChocolateFactory.TowerStatus.ACTIVE -> " active"
                            else -> ""
                        }
                        "Time tower: ${charges.current}/${charges.max}$status"
                    }
                    Line.LEADERBOARD -> stats.leaderboard?.let { "Leaderboard: #$it" }
                    Line.BEST_UPGRADE -> stats.bestUpgradeCost?.let {
                        "Best upgrade in: ${formatTime(millisUntil(it, chocolate, rate))}"
                    }
                }
                if (text != null) add(text)
            }
        }
    }

    private fun percent(progress: BigDecimal?, cost: BigDecimal?): String? {
        if (progress == null || cost == null || cost.signum() <= 0) return null
        val ratio = progress.divide(cost, MathContext.DECIMAL64).coerceAtMost(BigDecimal.ONE)
        return "${(ratio * BigDecimal(100)).setScale(0, RoundingMode.FLOOR).toPlainString()}%"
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
