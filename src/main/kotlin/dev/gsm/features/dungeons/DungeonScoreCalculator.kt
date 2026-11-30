package dev.gsm.features.dungeons

import kotlin.math.roundToInt

enum class DungeonFloor(val secretRequirement: Int, val fullSpeedSeconds: Int, val hasMimic: Boolean = false) {
    E(30, 1200),
    F1(30, 600),
    F2(40, 600),
    F3(50, 600),
    F4(60, 720),
    F5(70, 600),
    F6(85, 720, true),
    F7(100, 840, true),
    M1(100, 480),
    M2(100, 480),
    M3(100, 480),
    M4(100, 480),
    M5(100, 480),
    M6(100, 600, true),
    M7(100, 840, true),
}

data class DungeonProgress(
    val floor: DungeonFloor,
    val elapsedSeconds: Int = 0,
    val clearedPercent: Double = 0.0,
    val secretsPercent: Double = 0.0,
    val crypts: Int = 0,
    val deaths: Int = 0,
    val failedPuzzles: Int = 0,
    val mimicKilled: Boolean = false,
    val princeKilled: Boolean = false,
    val completedPercent: Double = clearedPercent,
    val abandoned: Boolean = false,
    val completedRooms: Int? = null,
    val pendingPuzzles: Int = 0,
    val batKilled: Boolean = false,
    val bloodCleared: Boolean = false,
    val bossEntered: Boolean = false,
)

data class DungeonScore(val skill: Int, val explore: Int, val speed: Int, val bonus: Int) {
    val total: Int get() = skill + explore + speed + bonus
}

object DungeonScoreCalculator {
    fun calculate(progress: DungeonProgress, paul: Boolean = false, spiritPet: Boolean = false): DungeonScore {
        val cleared = progress.clearedPercent.coerceIn(0.0, 100.0)
        val completed = progress.completedRooms?.takeIf { it > 0 && cleared > 0.0 }?.let { rooms ->
            val total = (rooms * 100.0 / cleared).roundToInt()
            val estimatedRooms = if (progress.abandoned) 0 else {
                (if (progress.bloodCleared) 0 else 1) +
                    (if (progress.floor != DungeonFloor.E && !progress.bossEntered) 1 else 0)
            }
            ((rooms.toLong() + estimatedRooms) * 100.0 / total).coerceAtMost(100.0)
        } ?: progress.completedPercent.coerceIn(0.0, 100.0)
        val deaths = progress.deaths.coerceAtLeast(0)
        val deathPenalty = 2L * deaths - if (spiritPet && deaths > 0) 1 else 0
        val skill = (20 + (80 * completed / 100).toInt() - 10L * (progress.failedPuzzles.coerceAtLeast(0).toLong() + progress.pendingPuzzles.coerceAtLeast(0)) - deathPenalty)
            .coerceAtLeast(20).toInt()
        val secretScore = (40 * progress.secretsPercent.coerceIn(0.0, 100.0) / progress.floor.secretRequirement)
            .toInt().coerceAtMost(40)
        val explore = (60 * (if (progress.completedRooms == null) cleared else completed) / 100).toInt() + secretScore
        val speed = if (progress.abandoned) cleared.toInt() else speed(progress.elapsedSeconds, progress.floor.fullSpeedSeconds)
        var bonus = progress.crypts.coerceIn(0, 5)
        if (progress.floor.hasMimic && (progress.mimicKilled || progress.secretsPercent >= 100.0)) bonus += 2
        if (progress.princeKilled) bonus++
        if (progress.batKilled) bonus++
        if (paul) bonus += 10
        if (progress.floor == DungeonFloor.E) {
            return DungeonScore(entrance(skill), entrance(explore), entrance(speed), entrance(bonus))
        }
        return DungeonScore(skill, explore, speed, bonus)
    }

    private fun entrance(score: Int): Int = (score * 0.7).roundToInt()

    private fun speed(elapsed: Int, limit: Int): Int {
        val overtime = (elapsed.toDouble() - limit) * 100 / limit
        val penalty = when {
            overtime < 0 -> 0.0
            overtime < 20 -> overtime / 2
            overtime < 40 -> 10 + (overtime - 20) / 4
            overtime < 50 -> 15 + (overtime - 40) / 5
            overtime < 60 -> 17 + (overtime - 50) / 6
            else -> 18 + 2.0 / 3 + (overtime - 60) / 7
        }
        return (100 - penalty.toInt()).coerceAtLeast(0)
    }
}
