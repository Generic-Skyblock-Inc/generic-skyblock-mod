package dev.gsm.features.general.profileviewer

import dev.gsm.core.repo.NeuLeveling
import dev.gsm.core.repo.NeuPetLeveling

internal data class LevelProgress(
    val level: Int,
    val maxLevel: Int,
    val xp: Double,
    val progress: Double,
    val xpToNext: Double?,
    val xpToMax: Double?,
    val cap: Int = maxLevel,
) {
    val maxed: Boolean get() = level >= maxLevel
    val capped: Boolean get() = !maxed && level >= cap
    val fractional: Double get() = level + if (level >= cap) 0.0 else progress
}

internal object ProfileLeveling {
    private const val PET_MAX_LEVEL = 100

    fun fromIncrements(xp: Double, increments: List<Long>, cap: Int = increments.size, startLevel: Int = 0): LevelProgress =
        fromThresholds(xp, increments.take(cap).runningReduce(Long::plus), startLevel)

    fun fromThresholds(xp: Double, thresholds: List<Long>, startLevel: Int = 0): LevelProgress {
        val safeXp = if (xp.isFinite()) xp.coerceAtLeast(0.0) else 0.0
        val reached = thresholds.count { it <= safeXp }
        val maxLevel = startLevel + thresholds.size
        if (reached >= thresholds.size) return LevelProgress(maxLevel, maxLevel, safeXp, 1.0, null, null)
        val floor = thresholds.getOrNull(reached - 1)?.toDouble() ?: 0.0
        val next = thresholds[reached].toDouble()
        val span = next - floor
        val progress = if (span > 0) ((safeXp - floor) / span).coerceIn(0.0, 1.0) else 0.0
        return LevelProgress(startLevel + reached, maxLevel, safeXp, progress, next - safeXp, thresholds.last() - safeXp)
    }

    fun skill(skill: Skill, xp: Double, leveling: NeuLeveling, capBonus: Int): LevelProgress {
        val table = when (skill) {
            Skill.RUNECRAFTING -> leveling.runecraftingXp
            Skill.SOCIAL -> leveling.socialXp
            else -> leveling.skillXp
        }
        val baseCap = leveling.skillCaps[skill.capKey] ?: table.size
        val maxLevel = (leveling.skillMaxLevels[skill.capKey] ?: if (skill.raisedCap) table.size else baseCap).coerceAtMost(table.size)
        val cap = if (skill.raisedCap) (baseCap + capBonus).coerceAtMost(maxLevel) else maxLevel
        val progress = fromIncrements(xp, table, maxLevel)
        return if (progress.level < cap || cap == maxLevel) progress.copy(cap = cap)
        else LevelProgress(cap, maxLevel, progress.xp, 1.0, null, null, cap)
    }

    fun catacombs(xp: Double, leveling: NeuLeveling): LevelProgress =
        fromIncrements(xp, leveling.catacombsXp, leveling.skillCaps["catacombs"] ?: leveling.catacombsXp.size)

    fun catacombsOverflow(xp: Double, leveling: NeuLeveling): Double = fromIncrements(xp, leveling.catacombsXp).fractional

    fun slayer(slayer: Slayer, xp: Double, leveling: NeuLeveling): LevelProgress =
        fromThresholds(xp, leveling.slayerXp[slayer.key].orEmpty())

    fun hotm(xp: Double, leveling: NeuLeveling): LevelProgress =
        fromIncrements(xp, leveling.hotmXp.drop(1), startLevel = 1)

    fun pet(type: String, rarity: String, xp: Double, leveling: NeuPetLeveling): LevelProgress {
        val offset = leveling.offset(type, rarity.uppercase())
        val maxLevel = leveling.maxLevels[type] ?: PET_MAX_LEVEL
        val increments = leveling.levels.drop(offset).take(PET_MAX_LEVEL - 1) + leveling.extraLevels[type].orEmpty()
        return fromIncrements(xp, increments, maxLevel - 1, startLevel = 1)
    }

    fun average(levels: Collection<LevelProgress>): Double =
        if (levels.isEmpty()) 0.0 else levels.sumOf { it.fractional } / levels.size
}
