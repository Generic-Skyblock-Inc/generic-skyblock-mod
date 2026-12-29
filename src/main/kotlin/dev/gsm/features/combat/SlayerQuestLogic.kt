package dev.gsm.features.combat

import dev.gsm.features.combat.SlayerBossLogic.Family
import dev.gsm.ui.hud.HudText
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.SortedMapStore
import dev.gsm.util.formatDuration
import dev.gsm.util.formatSecondsTenths
import dev.gsm.util.lowercaseKeepingNumerals
import dev.gsm.util.stripFormatting
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.nio.file.Path
import kotlin.math.ceil

internal class SlayerTimesStore(path: Path) {
    private val data = SortedMapStore(
        path, "gsm-slayer-times-", MapSerializer(String.serializer(), Long.serializer()), Map<String, Map<String, Long>>::isEmpty,
    )

    fun load(): Map<String, Map<String, Long>> = data.load().mapValues { (_, times) -> times.filterValues { it > 0 } }

    fun save(bests: Map<String, Map<String, Long>>) = data.save(bests.mapValues { (_, times) -> times.toSortedMap() })
}

internal object SlayerQuestLogic {
    const val COCOON_HATCH_MS = 5_000L
    private const val GAIN_SAMPLES = 8
    private const val XP_BUFF = 1.25

    enum class ProgressUnit { XP, KILLS }

    data class Progress(val current: Double, val total: Double, val unit: ProgressUnit) {
        val remaining: Double get() = (total - current).coerceAtLeast(0.0)
        val fraction: Double get() = if (total <= 0.0) 0.0 else (current / total).coerceIn(0.0, 1.0)
    }

    @Serializable
    data class LevelProgress(val family: Family, val level: Int, val xpToNext: Long?)

    data class KillRecord(val timeMs: Long, val previousBestMs: Long?) {
        val newBest: Boolean get() = previousBestMs == null || timeMs < previousBestMs
    }

    private const val AMOUNT = """[\d,.]+[kKmM]?"""
    private val fractionProgress = Regex("""\(?($AMOUNT)\s*/\s*($AMOUNT)\)?\s*(Combat XP|Combat Xp|Kills?)""")
    private val labelledProgress = Regex("""(Combat XP|Combat Xp|Kills?):\s*($AMOUNT)\s*/\s*($AMOUNT)""")
    private val levelPattern = Regex(
        """(Zombie|Spider|Wolf|Enderman|Blaze|Vampire) Slayer LVL (\d+) - (?:Next LVL in ([\d,]+) XP!|LVL MAXED OUT!)""",
    )
    private val levelUpPattern = Regex("""LVL UP! ➜ (Zombie|Spider|Wolf|Enderman|Blaze|Vampire) Slayer LVL (\d+)!""")
    private val fifthTierNames = setOf("Atoned Horror", "Conjoined Brood", "Packmaster Soul")
    private val standardXp = intArrayOf(5, 25, 100, 500, 1_500)
    private val vampireXp = intArrayOf(10, 25, 60, 120, 150)
    private val tierColors = listOf(HudText.GREEN, HudText.YELLOW, HudText.RED, 0xFFAA0000.toInt(), 0xFFAA00AA.toInt())

    fun progress(raw: String): Progress? {
        val text = stripFormatting(raw).trim()
        fractionProgress.matchEntire(text)?.let { match ->
            return progress(match.groupValues[1], match.groupValues[2], match.groupValues[3])
        }
        val match = labelledProgress.matchEntire(text) ?: return null
        return progress(match.groupValues[2], match.groupValues[3], match.groupValues[1])
    }

    private fun progress(current: String, total: String, unit: String): Progress? {
        val have = SkyBlockNumbers.parseCompactNumber(current) ?: return null
        val need = SkyBlockNumbers.parseCompactNumber(total)?.takeIf { it > 0.0 } ?: return null
        return Progress(have, need, if (unit.startsWith("Kill")) ProgressUnit.KILLS else ProgressUnit.XP)
    }

    fun levelProgress(raw: String): LevelProgress? {
        val match = levelPattern.matchEntire(stripFormatting(raw).trim()) ?: return null
        val family = Family.entries.first { it.rngName == match.groupValues[1] }
        val level = match.groupValues[2].toIntOrNull() ?: return null
        val remaining = match.groups[3]?.value?.let { SkyBlockNumbers.parseGroupedLong(it) ?: return null }
        return LevelProgress(family, level, remaining)
    }

    fun levelUp(raw: String): Pair<Family, Int>? {
        val (mob, level) = levelUpPattern.matchEntire(stripFormatting(raw).trim())?.destructured ?: return null
        return Family.entries.first { it.rngName == mob } to (level.toIntOrNull() ?: return null)
    }

    fun leveledUp(before: LevelProgress?, family: Family, level: Int, thresholds: List<Long>, gained: Double): LevelProgress? {
        val reached = thresholds.getOrNull(level - 1) ?: return null
        val next = thresholds.getOrNull(level) ?: return LevelProgress(family, level, null)
        val carried = before?.takeIf { it.level == level - 1 }?.xpToNext?.let { (gained - it).toLong().coerceAtLeast(0) } ?: 0
        return LevelProgress(family, level, (next - reached - carried).coerceAtLeast(1))
    }

    fun tier(bossTitle: String): Int? {
        val numeral = bossTitle.substringAfterLast(' ', "")
        SkyBlockNumbers.parseRomanNumeral(numeral)?.takeIf { it in 1..5 }?.let { return it }
        return 5.takeIf { bossTitle in fifthTierNames }
    }

    fun tierColor(bossTitle: String): Int? = tier(bossTitle)?.let { tierColors.getOrNull(it - 1) }

    fun xpPerBoss(family: Family, tier: Int, xpBuff: Boolean = false): Double? =
        (if (family == Family.BLOODFIEND) vampireXp else standardXp).getOrNull(tier - 1)?.let { if (xpBuff) it * XP_BUFF else it.toDouble() }

    fun bossesToLevel(xpToNext: Long, family: Family, tier: Int, xpBuff: Boolean = false): Int? {
        val perBoss = xpPerBoss(family, tier, xpBuff) ?: return null
        return ceil(xpToNext / perBoss).toInt()
    }

    fun cocoonRemainingMs(cocoonedAtMs: Long?, nowMs: Long): Long? {
        val start = cocoonedAtMs ?: return null
        return (COCOON_HATCH_MS - (nowMs - start)).takeIf { it > 0 }
    }

    fun spawnMessage(boss: String, spawnMs: Long): String = "${lowercaseKeepingNumerals(boss)} spawned in ${formatSecondsTenths(spawnMs)}"

    fun killMessage(boss: String, killMs: Long?, questMs: Long?, record: KillRecord?): String? {
        if (killMs == null && questMs == null) return null
        return buildString {
            append(lowercaseKeepingNumerals(boss))
            if (killMs != null) append(" took ${formatSecondsTenths(killMs)}")
            if (questMs != null) append(if (killMs != null) ", quest ${formatDuration(questMs)}" else " quest took ${formatDuration(questMs)}")
            when {
                record == null -> Unit
                record.previousBestMs == null -> append(", first pb")
                record.newBest -> append(", new pb, was ${formatSecondsTenths(record.previousBestMs)}")
                else -> append(", pb ${formatSecondsTenths(record.previousBestMs)}")
            }
        }
    }

    class SpawnEstimate {
        private var last: Progress? = null
        private val gains = ArrayDeque<Double>()

        fun update(progress: Progress) {
            val previous = last
            last = progress
            if (previous == null) return
            if (previous.total != progress.total || previous.unit != progress.unit) {
                gains.clear()
                return
            }
            val gain = progress.current - previous.current
            if (gain <= 0.0) return
            gains.addLast(gain)
            while (gains.size > GAIN_SAMPLES) gains.removeFirst()
        }

        fun killsLeft(progress: Progress): Int? = when (progress.unit) {
            ProgressUnit.KILLS -> ceil(progress.remaining).toInt()
            ProgressUnit.XP -> gains.takeIf { it.isNotEmpty() }?.average()?.let { ceil(progress.remaining / it).toInt() }
        }

        fun reset() {
            last = null
            gains.clear()
        }
    }

    class SpawnSoonAlert {
        private var warned = false

        fun update(progress: Progress, threshold: Double): Boolean {
            if (progress.fraction < threshold) {
                warned = false
                return false
            }
            if (warned) return false
            warned = true
            return true
        }

        fun reset() {
            warned = false
        }
    }

    class PersonalBests {
        private val best = mutableMapOf<String, Long>()

        val all: Map<String, Long> get() = best.toMap()

        fun best(boss: String): Long? = best[boss]

        fun record(boss: String, timeMs: Long): KillRecord {
            val record = KillRecord(timeMs, best[boss])
            if (record.newBest) best[boss] = timeMs
            return record
        }

        fun replace(stored: Map<String, Long>) {
            best.clear()
            best.putAll(stored.filterValues { it > 0 })
        }
    }
}
