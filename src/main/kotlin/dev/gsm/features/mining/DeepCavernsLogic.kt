package dev.gsm.features.mining

import dev.gsm.features.render.WaypointParser.Position
import dev.gsm.util.JsonFiles
import dev.gsm.util.stripFormatting
import kotlinx.serialization.Serializable
import kotlin.math.floor

internal object DeepCavernsLogic {
    const val START_AREA = "Gunpowder Mines"
    const val LIFT_MENU = "Lift"
    const val LAST_LIFT_SLOT = 31
    const val LAST_LIFT = "Obsidian Sanctuary"
    const val DETECTION_RANGE = 3.5
    private const val LIFT_LOCKED = "[NPC] Lift Operator: Venture down into the Lapis Quarry to unlock my Lift Menu!"

    @Serializable
    private data class ParkourJson(val locations: List<String>)

    fun parseRoute(content: String): List<Position> {
        val points = JsonFiles.prettyJson.decodeFromString(ParkourJson.serializer(), content).locations.map { text ->
            val parts = text.split(':').map { it.trim().toDouble() }
            require(parts.size == 3 && parts.all { it.isFinite() }) { "Bad deep caverns point: $text" }
            Position(floor(parts[0]).toInt(), floor(parts[1]).toInt(), floor(parts[2]).toInt())
        }
        require(points.isNotEmpty()) { "No deep caverns route points" }
        return points
    }

    fun isLiftLocked(raw: String): Boolean = stripFormatting(raw).trim() == LIFT_LOCKED

    fun needsGuide(lastLiftName: String): Boolean = stripFormatting(lastLiftName).trim() != LAST_LIFT
}
