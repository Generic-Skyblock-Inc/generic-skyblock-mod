package dev.gsm.features.mining

import dev.gsm.features.mining.CrystalHollowsLogic.HollowsLocation
import dev.gsm.features.mining.CrystalHollowsLogic.Marker
import dev.gsm.features.mining.CrystalHollowsLogic.MarkerSource
import dev.gsm.features.mining.CrystalHollowsLogic.Zone
import dev.gsm.features.mining.MiningSuiteLogic.Crystal
import dev.gsm.features.mining.MiningSuiteLogic.CrystalStatus
import dev.gsm.features.render.WaypointParser.Position
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudRect
import dev.gsm.ui.hud.HudSize
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.roundedFill
import dev.gsm.ui.skija.roundedOutline
import dev.gsm.util.ColorUtil
import net.minecraft.client.gui.GuiGraphicsExtractor
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal object CrystalsMap {
    data class Pixel(val x: Int, val y: Int)

    data class Area(val zone: Zone, val left: Int, val top: Int, val right: Int, val bottom: Int)

    data class PlayerDot(val x: Double, val y: Double, val z: Double, val yaw: Float)

    data class State(val markers: List<Marker>, val crystals: Map<Crystal, CrystalStatus>, val player: PlayerDot?)

    const val MAP_SIZE = 64
    private const val MIN_COORD = 202.0
    private const val MAX_COORD = 824.0
    private const val PADDING = 2
    private const val CRYSTAL_DOT = 6
    private const val CRYSTAL_GAP = 2
    private const val LARGE_MARKER = 4
    private const val SMALL_MARKER = 2
    private const val BACKGROUND = 0xA0101010.toInt()
    private const val PLAYER_COLOR = 0xFFFFFFFF.toInt()
    private const val PLAYER_BORDER = 0xFF000000.toInt()
    private const val MAGMA_COLOR = 0xFFFF5555.toInt()
    private const val ZONE_ALPHA = 0x38
    private const val NOT_FOUND_ALPHA = 0x40

    val size = HudSize((MAP_SIZE + PADDING * 2).toFloat(), (MAP_SIZE + CRYSTAL_GAP + CRYSTAL_DOT + PADDING * 2).toFloat())

    private val crystalOrder = listOf(Crystal.AMETHYST, Crystal.JADE, Crystal.AMBER, Crystal.SAPPHIRE, Crystal.TOPAZ)
    private val crystalColors = mapOf(
        Crystal.AMETHYST to 0xFFAA00AA.toInt(), Crystal.JADE to 0xFF55FF55.toInt(), Crystal.AMBER to 0xFFFFAA00.toInt(),
        Crystal.SAPPHIRE to 0xFF5555FF.toInt(), Crystal.TOPAZ to 0xFFFFFF55.toInt(),
    )
    private val largeLocations = setOf(
        HollowsLocation.JUNGLE_TEMPLE, HollowsLocation.MINES_OF_DIVAN, HollowsLocation.GOBLIN_QUEENS_DEN,
        HollowsLocation.LOST_PRECURSOR_CITY, HollowsLocation.KHAZAD_DUM, HollowsLocation.DRAGONS_LAIR,
    )

    val areas: List<Area> = listOf(Zone.JUNGLE, Zone.MITHRIL_DEPOSITS, Zone.GOBLIN_HOLDOUT, Zone.PRECURSOR_REMNANTS, Zone.CRYSTAL_NUCLEUS)
        .map { zone ->
            Area(zone, edge(zone.minX), edge(zone.minZ), edge(zone.maxX), edge(zone.maxZ))
        }

    fun pixel(x: Double, z: Double): Pixel = Pixel(axis(x), axis(z))

    fun markerSize(location: HollowsLocation): Int = if (location in largeLocations) LARGE_MARKER else SMALL_MARKER

    fun heading(yaw: Float): Pixel {
        val radians = Math.toRadians(yaw.toDouble())
        return Pixel((-sin(radians)).roundToInt(), cos(radians).roundToInt())
    }

    fun inMagmaFields(player: PlayerDot): Boolean = player.y < CrystalHollowsLogic.HEAT_TOP

    val preview = State(
        markers = listOf(
            Marker(HollowsLocation.MINES_OF_DIVAN, Position(700, 80, 300), MarkerSource.CHAT),
            Marker(HollowsLocation.JUNGLE_TEMPLE, Position(320, 110, 350), MarkerSource.COMPASS),
            Marker(HollowsLocation.FAIRY_GROTTO, Position(400, 90, 650), MarkerSource.CHAT),
        ),
        crystals = mapOf(Crystal.JADE to CrystalStatus.PLACED, Crystal.AMETHYST to CrystalStatus.FOUND),
        player = PlayerDot(560.0, 110.0, 420.0, 45f),
    )

    fun content(state: State): HudContent =
        HudContent(emptyList(), customSize = size) { graphics, rect, scale, _ -> draw(graphics, rect, scale, state) }

    private fun scaled(coordinate: Double): Double = (coordinate - MIN_COORD) / (MAX_COORD - MIN_COORD) * MAP_SIZE

    private fun axis(coordinate: Double): Int = scaled(coordinate).toInt().coerceIn(0, MAP_SIZE - 1)

    private fun edge(coordinate: Int): Int = scaled(coordinate.toDouble()).roundToInt().coerceIn(0, MAP_SIZE)

    private fun draw(graphics: GuiGraphicsExtractor, rect: HudRect, scale: Float, state: State) {
        val pose = graphics.pose()
        pose.pushMatrix()
        try {
            pose.translate(rect.x, rect.y)
            pose.scale(scale, scale)
            graphics.roundedFill(0, 0, size.width.toInt(), size.height.toInt(), BACKGROUND)
            pose.translate(PADDING.toFloat(), PADDING.toFloat())
            drawAreas(graphics)
            for (marker in state.markers) drawMarker(graphics, marker)
            state.player?.let { drawPlayer(graphics, it) }
            drawCrystals(graphics, state.crystals)
        } finally {
            pose.popMatrix()
        }
    }

    private fun drawAreas(graphics: GuiGraphicsExtractor) {
        for (area in areas) {
            graphics.fill(area.left, area.top, area.right, area.bottom, ColorUtil.withAlpha(CrystalHollowsLogic.zoneColor(area.zone), ZONE_ALPHA))
        }
    }

    private fun drawMarker(graphics: GuiGraphicsExtractor, marker: Marker) {
        val center = pixel(marker.position.x.toDouble(), marker.position.z.toDouble())
        val markerSize = markerSize(marker.location)
        val left = center.x - markerSize / 2
        val top = center.y - markerSize / 2
        if (marker.source.verified) graphics.fill(left, top, left + markerSize, top + markerSize, marker.location.color)
        else graphics.outline(left - 1, top - 1, markerSize + 2, markerSize + 2, marker.location.color)
    }

    private fun drawPlayer(graphics: GuiGraphicsExtractor, player: PlayerDot) {
        if (inMagmaFields(player)) graphics.outline(0, 0, MAP_SIZE, MAP_SIZE, MAGMA_COLOR)
        val center = pixel(player.x, player.z)
        graphics.fill(center.x - 2, center.y - 2, center.x + 2, center.y + 2, PLAYER_BORDER)
        graphics.fill(center.x - 1, center.y - 1, center.x + 1, center.y + 1, PLAYER_COLOR)
        val heading = heading(player.yaw)
        for (step in 2..3) {
            val x = center.x + heading.x * step
            val y = center.y + heading.y * step
            graphics.fill(x, y, x + 1, y + 1, PLAYER_COLOR)
        }
    }

    private fun drawCrystals(graphics: GuiGraphicsExtractor, crystals: Map<Crystal, CrystalStatus>) {
        val top = MAP_SIZE + CRYSTAL_GAP
        val spacing = (MAP_SIZE - CRYSTAL_DOT) / (crystalOrder.size - 1)
        for ((index, crystal) in crystalOrder.withIndex()) {
            val left = index * spacing
            val color = crystalColors.getValue(crystal)
            val status = crystals[crystal] ?: CrystalStatus.NOT_FOUND
            val fill = if (status == CrystalStatus.NOT_FOUND) ColorUtil.withAlpha(color, NOT_FOUND_ALPHA) else color
            graphics.roundedFill(left, top, left + CRYSTAL_DOT, top + CRYSTAL_DOT, fill, RoundedBoxes.CONTROL_RADIUS)
            if (status == CrystalStatus.PLACED) graphics.roundedOutline(left, top, CRYSTAL_DOT, CRYSTAL_DOT, PLAYER_COLOR, RoundedBoxes.CONTROL_RADIUS)
        }
    }
}
