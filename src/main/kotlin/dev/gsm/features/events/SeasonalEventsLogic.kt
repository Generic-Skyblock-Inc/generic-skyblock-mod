package dev.gsm.features.events

import dev.gsm.util.JsonFiles
import dev.gsm.util.SkyBlockCalculator
import dev.gsm.util.formatCoins
import dev.gsm.util.stripFormatting
import kotlinx.serialization.Serializable
import java.nio.file.Path
import kotlin.math.roundToLong

internal object SpookyLogic {
    enum class Chest(val title: String) { TRICK_OR_TREAT("spooky chest"), PARTY("party chest") }

    private val primalFear = Regex("""FEAR\. A Primal Fear has been summoned!""")
    private val quickMaths = Regex("""QUICK MATHS! Solve: (.+)""")
    private val chest = Regex("""(?:SPOOKY|PARTY)! A (Trick or Treat Chest|Party Chest) has appeared!""")
    private val fearStat = Regex("""^Fear:?\s*\D*?(\d+)""")

    fun isPrimalFearSpawn(raw: String): Boolean = primalFear.matches(clean(raw))

    fun mathQuestion(raw: String): String? = quickMaths.matchEntire(clean(raw))?.groupValues?.get(1)?.trim()

    fun solve(question: String): Long? {
        val expression = question.replace('x', '*').replace('X', '*').replace('×', '*')
        return SkyBlockCalculator.evaluate(expression).getOrNull()?.roundToLong()
    }

    fun chest(raw: String): Chest? = when (chest.matchEntire(clean(raw))?.groupValues?.get(1)) {
        "Trick or Treat Chest" -> Chest.TRICK_OR_TREAT
        "Party Chest" -> Chest.PARTY
        else -> null
    }

    fun fear(tabLines: List<String>): Int? = tabLines.firstNotNullOfOrNull { line ->
        fearStat.find(clean(line))?.groupValues?.get(1)?.toIntOrNull()
    }

    fun primalFearReadyAt(spawnedAt: Long, fear: Int?): Long = spawnedAt + PRIMAL_FEAR_COOLDOWN_MS - (fear ?: 0) * FEAR_SECOND_MS

    private fun clean(raw: String) = stripFormatting(raw).trim()

    private const val PRIMAL_FEAR_COOLDOWN_MS = 6 * 60_000L
    private const val FEAR_SECOND_MS = 3_000L
}

internal object WinterLogic {
    private val jyrre = Regex("""You consumed a Refined Bottle of Jyrre and gained .+ for (\d+)m!""")
    private val treasure = Regex("""FROZEN TREASURE! You found (?:an? )?(.+)!""")
    private val compact = Regex("""COMPACT! You found an Enchanted Ice!""")

    private val iceValues = mapOf("Packed Ice" to 32L * 9, "Enchanted Ice" to 9L * 160, "Enchanted Packed Ice" to 25_600L)
    private const val COMPACT_ICE = 160L

    fun jyrreDurationMs(raw: String): Long? = jyrre.matchEntire(clean(raw))?.groupValues?.get(1)?.toLongOrNull()?.times(60_000L)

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
            val line = clean(raw)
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
            val elapsed = now - started
            if (elapsed < MIN_RATE_MS) return null
            return ice * HOUR_MS / elapsed
        }

        fun lines(now: Long): List<String> {
            if (mined == 0 && compactProcs == 0) return emptyList()
            val rate = icePerHour(now)?.let { " · ${formatCoins(it.toDouble())}/h" }.orEmpty()
            return buildList {
                add("frozen treasures: $mined")
                add("ice: ${formatCoins(ice.toDouble())}$rate")
                if (compactProcs > 0) add("compact procs: $compactProcs")
                counts.entries.sortedByDescending { it.value }.take(TOP_TREASURES).forEach { (name, count) -> add(" ${name.lowercase()}: $count") }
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

    private fun clean(raw: String) = stripFormatting(raw).trim()

    private const val HOUR_MS = 3_600_000L
    private const val MIN_RATE_MS = 60_000L
    private const val TOP_TREASURES = 5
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
    private val newYearCakeItem = Regex("""New Year Cake \(Year (\d{1,5})\)""")
    private val newYearCakePurchase = Regex("""You purchased New Year Cake \(Year (\d{1,5})\) for .+ coins!""")
    private val centuryCake = Regex("""(?:Big )?Yum! You (?:gain|refresh) \+?[\d.,]+\S*\s*(.+?) for (\d+) ?(hours|hour|h)!""")
    private val raffleLine = Regex("""^Century Raffle\s+[\d:]+$""")

    fun isNewYearCakeClaim(raw: String): Boolean = newYearCakeClaimed.matches(clean(raw))

    fun newYearCakeYear(itemName: String): Int? = newYearCakeItem.matchEntire(clean(itemName))?.groupValues?.get(1)?.toIntOrNull()

    fun purchasedNewYearCake(raw: String): Int? = newYearCakePurchase.matchEntire(clean(raw))?.groupValues?.get(1)?.toIntOrNull()

    fun centuryCake(raw: String): CenturyCake? {
        val match = centuryCake.matchEntire(clean(raw)) ?: return null
        val hours = match.groupValues[2].toLongOrNull() ?: return null
        return CenturyCake(match.groupValues[1].trim(), hours * 3_600_000L)
    }

    fun raffleActive(scoreboard: List<String>): Boolean = scoreboard.any { raffleLine.matches(clean(it)) }

    fun raffleTaskState(lore: List<String>): Boolean? = when (lore.lastOrNull()?.let(::clean)) {
        "COMPLETE" -> true
        "INCOMPLETE" -> false
        else -> null
    }

    fun centuryCakeLines(cakes: Map<String, Long>, now: Long): List<String> {
        val active = cakes.filterValues { it > now }
        if (active.isEmpty()) return emptyList()
        val next = active.minBy { it.value }
        return listOf("century cakes: ${active.size}", "next ends: ${formatRemaining(next.value - now)} (${next.key.lowercase()})")
    }

    fun expired(cakes: Map<String, Long>, previousNow: Long, now: Long): List<String> =
        cakes.filterValues { it in (previousNow + 1)..now }.keys.sorted()

    private fun clean(raw: String) = stripFormatting(raw).trim()
}

internal class CakeStore(private val path: Path) {
    fun load(): CakeLogic.Data? = JsonFiles.readRecoverable(path) { content, _ ->
        JsonFiles.prettyJson.decodeFromString<CakeLogic.Data>(content)
    }

    fun save(data: CakeLogic.Data) {
        JsonFiles.writeAtomic(path, "gsm-cakes-", JsonFiles.prettyJson.encodeToString(CakeLogic.Data.serializer(), data))
    }
}
