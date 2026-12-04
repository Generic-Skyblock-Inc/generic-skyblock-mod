package dev.gsm.features.dungeons.boss

import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudText
import dev.gsm.util.stripFormatting
import net.minecraft.world.phys.AABB

internal data class GuardianHealth(val name: String, val health: String)

internal object GuardianHealthParser {
    const val PROFESSOR_OPENING = "[BOSS] The Professor: I was burdened with terrible news recently..."
    val bossRoom = AABB(-32.0, 65.0, -32.0, 34.0, 100.0, 36.0)
    private val guardian = Regex("""^(?:.*\s)?(\w+) Guardian ([\d.,]+[kKmMbB]?)❤$""")
    private val professor = Regex("""^﴾ The Professor ([\d.,]+[kKmMbB]?)❤ ﴿$""")

    fun parse(nameplate: String): GuardianHealth? {
        val line = stripFormatting(nameplate).trim()
        professor.matchEntire(line)?.let { return GuardianHealth("professor", it.groupValues[1]) }
        val (kind, health) = guardian.matchEntire(line)?.destructured ?: return null
        return GuardianHealth("${kind.lowercase()} guardian", health)
    }

    private const val HEALTH_COLOR = HudText.RED

    fun lines(nameplates: List<String>): List<HudLine> =
        nameplates.mapNotNull(::parse).distinctBy(GuardianHealth::name).sortedBy(GuardianHealth::name)
            .map { HudText.line(it.name, it.health, HEALTH_COLOR) }
}
