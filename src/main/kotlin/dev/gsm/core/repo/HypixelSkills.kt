package dev.gsm.core.repo

import dev.gsm.util.JsonFiles
import kotlinx.serialization.Serializable

class HypixelSkills internal constructor(private val totals: Map<String, List<Long>>) {
    fun applyTo(leveling: NeuLeveling): NeuLeveling = leveling.copy(
        runecraftingXp = increments("RUNECRAFTING") ?: leveling.runecraftingXp,
        socialXp = increments("SOCIAL") ?: leveling.socialXp,
        skillMaxLevels = totals.entries.associate { (skill, levels) -> skill.lowercase() to levels.size },
    )

    private fun increments(skill: String): List<Long>? =
        totals[skill]?.let { levels -> levels.mapIndexed { index, total -> total - (levels.getOrNull(index - 1) ?: 0L) } }

    internal fun toCache(): String = JsonFiles.compactJson.encodeToString(SkillsJson(
        true, totals.mapValues { (_, levels) -> SkillJson(levels.map { LevelJson(it.toDouble()) }) },
    ))

    @Serializable
    private data class LevelJson(val totalExpRequired: Double)

    @Serializable
    private data class SkillJson(val levels: List<LevelJson> = emptyList())

    @Serializable
    private data class SkillsJson(val success: Boolean = false, val skills: Map<String, SkillJson> = emptyMap())

    companion object {
        fun parse(content: String): HypixelSkills {
            val root = JsonFiles.compactJson.decodeFromString<SkillsJson>(content)
            require(root.success) { "Hypixel skills response failed" }
            val totals = root.skills.mapValues { (_, skill) -> skill.levels.map { it.totalExpRequired.toLong() } }.filterValues { it.isNotEmpty() }
            require(totals.isNotEmpty()) { "No Hypixel skills" }
            return HypixelSkills(totals)
        }
    }
}
