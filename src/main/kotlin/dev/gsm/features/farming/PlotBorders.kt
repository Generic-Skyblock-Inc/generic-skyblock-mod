package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.farming.GardenPlotsLogic.PlotArea
import dev.gsm.util.WorldRenderUtil
import net.minecraft.client.Minecraft
import net.minecraft.client.player.LocalPlayer
import net.minecraft.gizmos.GizmoPrimitives
import net.minecraft.util.ARGB
import net.minecraft.world.phys.Vec3
import kotlin.math.floor

@GsmFeature
internal object PlotBorders : Feature(
    "plot_borders", "Plot Border", "border of the plot you stand in",
    Category.FARMING, setOf(SkyBlockIsland.GARDEN),
) {
    private val borderColor = color("border_color", "Border Color", 0x55FFFF)

    init {
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
    }

    private fun render(event: WorldRenderEvent) {
        val player = Minecraft.getInstance().player ?: return
        val current = GardenPlotsLogic.plotAt(player.x, player.z)?.let(GardenPlotsLogic::area) ?: return
        if (Pests.outlinesInfested(current.plot)) return
        WorldRenderUtil.drawGizmos(event.context) {
            PlotBorder.emit(this, current, PlotBorder.baseY(player), ARGB.opaque(borderColor.value))
        }
    }
}

internal object PlotBorder {
    private const val BELOW_PLAYER = 3
    private const val HEIGHT = 10
    private const val POST_SPACING = 8

    fun baseY(player: LocalPlayer): Int = floor(player.y).toInt() - BELOW_PLAYER

    fun emit(primitives: GizmoPrimitives, area: PlotArea, base: Int, color: Int) {
        val bottom = base.toDouble()
        val top = (base + HEIGHT).toDouble()
        val corners = listOf(
            area.minX.toDouble() to area.minZ.toDouble(), area.maxX.toDouble() to area.minZ.toDouble(),
            area.maxX.toDouble() to area.maxZ.toDouble(), area.minX.toDouble() to area.maxZ.toDouble(),
        )
        for (y in listOf(bottom, top)) {
            WorldRenderUtil.emitPolyline(primitives, corners.map { (x, z) -> Vec3(x, y, z) }, color, closed = true)
        }
        for (offset in 0..GardenPlotsLogic.PLOT_SIZE step POST_SPACING) {
            for ((x, z) in listOf(
                area.minX + offset to area.minZ, area.minX + offset to area.maxZ,
                area.minX to area.minZ + offset, area.maxX to area.minZ + offset,
            )) {
                primitives.addLine(Vec3(x.toDouble(), bottom, z.toDouble()), Vec3(x.toDouble(), top, z.toDouble()), color, 1.5f)
            }
        }
    }
}
