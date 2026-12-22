package dev.gsm.features.dungeons.score

import dev.gsm.features.dungeons.DungeonProgress
import dev.gsm.features.dungeons.DungeonScoreCalculator
import kotlin.math.roundToInt

internal data class SecretsNeeded(val forMaxSecretScore: Int, val forSPlus: Int?)

internal data class SecretGoals(val forMaxSecretScore: Int, val forSPlus: Int?) {
    fun remaining(found: Int) = SecretsNeeded(
        (forMaxSecretScore - found).coerceAtLeast(0),
        forSPlus?.let { (it - found).coerceAtLeast(0) },
    )
}

internal enum class NeededStyle(val label: String) { REMAINING("Remaining"), TOTAL("Total") }

internal object ScoreSecrets {
    private const val S_PLUS = 300

    fun totalSecrets(found: Int, percent: Double): Int? {
        if (found <= 0 || percent <= 0.0 || percent > 100.0 || !percent.isFinite()) return null
        val total = found * 100.0 / percent
        return total.takeIf { it <= Int.MAX_VALUE }?.roundToInt()
    }

    fun assuming(progress: DungeonProgress, mimic: Boolean, prince: Boolean): DungeonProgress {
        if (progress.bossEntered || progress.abandoned) return progress
        return progress.copy(
            mimicKilled = progress.mimicKilled || mimic && progress.floor.hasMimic,
            princeKilled = progress.princeKilled || prince,
        )
    }

    fun needed(progress: DungeonProgress, found: Int, paul: Boolean, spiritPet: Boolean): SecretsNeeded? =
        goals(progress, found, paul, spiritPet)?.remaining(found)

    fun goals(progress: DungeonProgress, found: Int, paul: Boolean, spiritPet: Boolean): SecretGoals? {
        if (progress.abandoned) return null
        val total = totalSecrets(found, progress.secretsPercent) ?: return null
        val forMax = ((total.toLong() * progress.floor.secretRequirement + 99) / 100).toInt()
        val cleared = progress.copy(clearedPercent = 100.0, completedPercent = 100.0, completedRooms = null, pendingPuzzles = 0)
        fun scoreAt(secrets: Int): Int {
            val projected = cleared.copy(secretsPercent = secrets * 100.0 / total)
            return DungeonScoreCalculator.calculate(projected, paul, spiritPet).total
        }
        val forSPlus = if (scoreAt(total) < S_PLUS) null else {
            var low = 0
            var high = total
            while (low < high) {
                val middle = low + (high - low) / 2
                if (scoreAt(middle) >= S_PLUS) high = middle else low = middle + 1
            }
            low
        }
        return SecretGoals(forMax, forSPlus)
    }
}

internal object BloodDoneWarning {
    private const val MAX_CRYPTS = 5

    fun missing(progress: DungeonProgress, secretsForSPlus: Int?, checkMimic: Boolean = false): List<String> = buildList {
        if (progress.crypts < MAX_CRYPTS) add(count(MAX_CRYPTS - progress.crypts, "crypt") + " left")
        if (progress.clearedPercent < 100.0) add("rooms ${progress.clearedPercent.roundToInt()}% cleared")
        if (progress.pendingPuzzles > 0) add(count(progress.pendingPuzzles, "puzzle") + " left")
        if (secretsForSPlus != null && secretsForSPlus > 0) add(count(secretsForSPlus, "secret") + " for 300")
        if (checkMimic && progress.floor.hasMimic && !progress.mimicKilled) add("mimic not killed")
    }

    private fun count(amount: Int, noun: String): String = if (amount == 1) "1 $noun" else "$amount ${noun}s"
}
