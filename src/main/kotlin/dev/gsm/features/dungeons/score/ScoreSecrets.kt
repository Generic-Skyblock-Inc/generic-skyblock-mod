package dev.gsm.features.dungeons.score

import dev.gsm.features.dungeons.DungeonProgress
import dev.gsm.features.dungeons.DungeonScoreCalculator
import kotlin.math.ceil
import kotlin.math.roundToInt

internal data class SecretsNeeded(val forMaxSecretScore: Int, val forSPlus: Int?)

internal object ScoreSecrets {
    private const val S_PLUS = 300

    fun totalSecrets(found: Int, percent: Double): Int? =
        if (found > 0 && percent > 0.0) (found * 100 / percent).roundToInt() else null

    fun needed(progress: DungeonProgress, found: Int, paul: Boolean, spiritPet: Boolean): SecretsNeeded? {
        val total = totalSecrets(found, progress.secretsPercent) ?: return null
        val forMax = (ceil(total * progress.floor.secretRequirement / 100.0).toInt() - found).coerceAtLeast(0)
        val cleared = progress.copy(clearedPercent = 100.0, completedPercent = 100.0, completedRooms = null, pendingPuzzles = 0)
        val forSPlus = (found..maxOf(found, total)).firstOrNull { secrets ->
            val score = DungeonScoreCalculator.calculate(cleared.copy(secretsPercent = secrets * 100.0 / total), paul, spiritPet)
            score.total >= S_PLUS
        }?.let { it - found }
        return SecretsNeeded(forMax, forSPlus)
    }
}

internal object BloodDoneWarning {
    private const val MAX_CRYPTS = 5

    fun missing(progress: DungeonProgress, secretsForSPlus: Int?): List<String> = buildList {
        if (progress.crypts < MAX_CRYPTS) add(count(MAX_CRYPTS - progress.crypts, "crypt") + " left")
        if (progress.clearedPercent < 100.0) add("rooms ${progress.clearedPercent.roundToInt()}% cleared")
        if (progress.pendingPuzzles > 0) add(count(progress.pendingPuzzles, "puzzle") + " left")
        if (secretsForSPlus != null && secretsForSPlus > 0) add(count(secretsForSPlus, "secret") + " for 300")
    }

    private fun count(amount: Int, noun: String): String = if (amount == 1) "1 $noun" else "$amount ${noun}s"
}
