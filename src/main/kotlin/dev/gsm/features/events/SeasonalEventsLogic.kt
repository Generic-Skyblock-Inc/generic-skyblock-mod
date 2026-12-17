package dev.gsm.features.events

import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.JsonStore
import dev.gsm.util.SkyBlockCalculator
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.cleanText
import dev.gsm.util.formatCoins
import dev.gsm.util.formatRemaining
import dev.gsm.util.perHour
import kotlinx.serialization.Serializable
import java.nio.file.Path
import kotlin.math.roundToLong

internal object SpookyLogic {
    enum class Chest(val title: String) { TRICK_OR_TREAT("spooky chest"), PARTY("party chest") }

    private val primalFear = Regex("""FEAR\. A Primal Fear has been summoned!""")
    private val quickMaths = Regex("""QUICK MATHS! Solve: (.+)""")
    private val chest = Regex("""(?:SPOOKY|PARTY)! A (Trick or Treat Chest|Party Chest) has appeared!""")
    private val fearStat = Regex("""^Fear:?\s*\D*?(\d+)""")

    fun isPrimalFearSpawn(raw: String): Boolean = primalFear.matches(cleanText(raw))

    fun mathQuestion(raw: String): String? = quickMaths.matchEntire(cleanText(raw))?.groupValues?.get(1)?.trim()

    fun solve(question: String): Long? {
        val expression = question.replace('x', '*').replace('X', '*').replace('×', '*')
        return SkyBlockCalculator.evaluate(expression).getOrNull()?.roundToLong()
    }

    fun chest(raw: String): Chest? = when (chest.matchEntire(cleanText(raw))?.groupValues?.get(1)) {
        "Trick or Treat Chest" -> Chest.TRICK_OR_TREAT
        "Party Chest" -> Chest.PARTY
        else -> null
    }

    fun fear(tabLines: List<String>): Int? = tabLines.firstNotNullOfOrNull { line ->
        fearStat.find(cleanText(line))?.groupValues?.get(1)?.toIntOrNull()
    }

    fun primalFearReadyAt(spawnedAt: Long, fear: Int?): Long = spawnedAt + PRIMAL_FEAR_COOLDOWN_MS - (fear ?: 0) * FEAR_SECOND_MS

    private const val PRIMAL_FEAR_COOLDOWN_MS = 6 * 60_000L
    private const val FEAR_SECOND_MS = 3_000L
}

internal object WinterLogic {
    private val jyrre = Regex("""You consumed a Refined Bottle of Jyrre and gained .+ for (\d+)m!""")
    private val treasure = Regex("""FROZEN TREASURE! You found (?:an? )?(.+)!""")
    private val compact = Regex("""COMPACT! You found an Enchanted Ice!""")

    private val iceValues = mapOf("Packed Ice" to 32L * 9, "Enchanted Ice" to 9L * 160, "Enchanted Packed Ice" to 25_600L)
    private const val COMPACT_ICE = 160L

    fun jyrreDurationMs(raw: String): Long? = jyrre.matchEntire(cleanText(raw))?.groupValues?.get(1)?.toLongOrNull()?.times(60_000L)

    class TreasureTracker {
        var mined = 0
            private set
        var compactProcs = 0
            private set
        var ice = 0L
            private set
        private val counts = linkedMapOf<String, Int>()
        private var startedAt: Long? = null

        fun chat(raw: String, now: Long): Boolean {
            val line = cleanText(raw)
            if (compact.matches(line)) {
                compactProcs++
                ice += COMPACT_ICE
                start(now)
                return true
            }
            val name = treasure.matchEntire(line)?.groupValues?.get(1) ?: return false
            mined++
            counts[name] = (counts[name] ?: 0) + 1
            ice += iceValues[name] ?: 0
            start(now)
            return true
        }

        fun icePerHour(now: Long): Long? {
            val started = startedAt ?: return null
            return perHour(ice, now - started, MIN_RATE_MS)
        }

        fun lines(now: Long): List<HudLine> {
            if (mined == 0 && compactProcs == 0) return emptyList()
            return buildList {
                add(treasuresLine(mined))
                add(iceLine(ice, icePerHour(now)))
                if (compactProcs > 0) add(HudText.line("compact procs", compactProcs.toString(), HudText.GOOD))
                counts.entries.sortedByDescending { it.value }.take(TOP_TREASURES).forEach { (name, count) -> add(HudText.line(" ${name.lowercase()}", count.toString())) }
            }
        }

        fun reset() {
            mined = 0
            compactProcs = 0
            ice = 0
            counts.clear()
            startedAt = null
        }

        private fun start(now: Long) {
            if (startedAt == null) startedAt = now
        }
    }

    private const val MIN_RATE_MS = 60_000L
    private const val TOP_TREASURES = 5

    fun jyrreLine(leftMs: Long): HudLine =
        if (leftMs > 0) HudText.line("jyrre", formatRemaining(leftMs), HudText.AQUA) else HudText.line("jyrre", "expired", HudText.BAD)

    fun treasuresLine(mined: Int): HudLine = HudText.line("frozen treasures", mined.toString(), HudText.GOOD)

    fun iceLine(ice: Long, perHour: Long?): HudLine {
        val line = HudText.line("ice", formatCoins(ice.toDouble()), HudText.AQUA)
        val rate = perHour?.let { HudSpan(", ${formatCoins(it.toDouble())}/h", HudText.MUTED) }
        return HudLine(line.spans + listOfNotNull(rate))
    }
}

internal object CakeLogic {
    @Serializable
    data class Data(
        val newYearCakeClaimedYear: Long? = null,
        val ownedNewYearCakes: Set<Int> = emptySet(),
        val centuryCakes: Map<String, Long> = emptyMap(),
    )

    data class CenturyCake(val stat: String, val durationMs: Long)

    private val newYearCakeClaimed = Regex("""You claimed a New Year Cake!""")
    private val newYearCakeItem = Regex("""New Year Cake \(Year ([\d,]+)\)""")
    private val newYearCakePurchase = Regex("""You purchased New Year Cake \(Year ([\d,]+)\) for .+ coins!""")
    private val centuryCake = Regex("""(?:Big )?Yum! You (?:gain|refresh) \+?[\d.,]+\S*\s*(.+?) for (\d+) ?(hours|hour|h)!""")
    private val raffleLine = Regex("""^Century Raffle\s+[\d:]+$""")

    fun isNewYearCakeClaim(raw: String): Boolean = newYearCakeClaimed.matches(cleanText(raw))

    fun newYearCakeYear(itemName: String): Int? =
        newYearCakeItem.matchEntire(cleanText(itemName))?.groupValues?.get(1)?.let(SkyBlockNumbers::parseGroupedInt)

    fun purchasedNewYearCake(raw: String): Int? =
        newYearCakePurchase.matchEntire(cleanText(raw))?.groupValues?.get(1)?.let(SkyBlockNumbers::parseGroupedInt)

    fun centuryCake(raw: String): CenturyCake? {
        val match = centuryCake.matchEntire(cleanText(raw)) ?: return null
        val hours = match.groupValues[2].toLongOrNull() ?: return null
        return CenturyCake(match.groupValues[1].trim(), hours * 3_600_000L)
    }

    fun raffleActive(scoreboard: List<String>): Boolean = scoreboard.any { raffleLine.matches(cleanText(it)) }

    fun raffleTaskState(lore: List<String>): Boolean? = when (lore.lastOrNull()?.let(::cleanText)) {
        "COMPLETE" -> true
        "INCOMPLETE" -> false
        else -> null
    }

    fun centuryCakeLines(cakes: Map<String, Long>, now: Long): List<HudLine> {
        val active = cakes.filterValues { it > now }
        if (active.isEmpty()) return emptyList()
        val next = active.minBy { it.value }
        return listOf(activeCakesLine(active.size), nextCakeLine(next.value - now, next.key))
    }

    fun activeCakesLine(count: Int): HudLine = HudText.line("century cakes", count.toString(), HudText.GOOD)

    fun nextCakeLine(leftMs: Long, stat: String): HudLine =
        HudLine(HudText.line("next ends", formatRemaining(leftMs), HudText.AQUA).spans + HudSpan(" (${stat.lowercase()})", HudText.MUTED))

    fun expired(cakes: Map<String, Long>, previousNow: Long, now: Long): List<String> =
        cakes.filterValues { it in (previousNow + 1)..now }.keys.sorted()
}

internal class CakeStore(path: Path) :
    JsonStore<CakeLogic.Data?>(path, "gsm-cakes-", CakeLogic.Data.serializer(), null, { it == CakeLogic.Data() })
