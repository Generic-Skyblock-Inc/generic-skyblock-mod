package dev.gsm.features.mining

import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.features.render.WaypointParser.Position
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import net.minecraft.util.ARGB
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal object MiningWaypointRender {
    data class Mark(val position: Position, val label: String, val color: Int)

    enum class Style { BOX, LABEL }

    fun render(event: WorldRenderEvent, marks: List<Mark>, style: Style, beacon: Boolean) {
        if (marks.isEmpty()) return
        val camera = WorldRenderUtil.cameraPos(event.context)
        val labelOrigin = camera.add(0.0, LABEL_HEIGHT, 0.0)
        WorldRenderUtil.drawGizmos(event.context, throughWalls = true) {
            for (mark in marks) {
                val (x, y, z) = mark.position
                val color = ARGB.opaque(mark.color)
                val centerX = x + 0.5
                val centerY = y + 0.5
                val centerZ = z + 0.5
                if (style == Style.BOX) WorldRenderUtil.emitBlockBox(this, x, y, z, color, ColorUtil.withAlpha(color, 0x26))
                val distance = sqrt(camera.distanceToSqr(centerX, centerY, centerZ)).roundToInt()
                WorldRenderUtil.emitDistanceText(
                    this, labelOrigin, centerX, centerY + LABEL_HEIGHT, centerZ, "${mark.label} (${distance}m)", color,
                )
                if (beacon) WorldRenderUtil.emitBeacon(this, centerX, centerY, centerZ, color, height = 48.0, lineWidth = 1.5f)
            }
        }
    }

    private const val LABEL_HEIGHT = 1.0
}
