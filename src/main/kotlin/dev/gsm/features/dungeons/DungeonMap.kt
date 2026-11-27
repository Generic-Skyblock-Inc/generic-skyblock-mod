package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.dungeons.score.DungeonScore as DungeonScoreHud
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudRect
import dev.gsm.ui.hud.HudSize
import dev.gsm.ui.skija.SkijaFonts
import dev.gsm.ui.skija.SkijaSurface
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ColorUtil
import io.github.humbleui.skija.PaintStrokeCap
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.core.component.DataComponents
import net.minecraft.world.item.Items
import net.minecraft.world.level.saveddata.maps.MapDecoration
import net.minecraft.world.level.saveddata.maps.MapDecorationTypes
import net.minecraft.world.level.saveddata.maps.MapId
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

internal object DungeonMap : Feature(
    "dungeon_map", "Dungeon Map", "live map of the run", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS), defaultEnabled = true,
) {
    private val mapHud = hud("map_hud", "Dungeon Map", HudBounds(x = 8f, y = 8f, anchor = HudAnchor.TOP_LEFT))
    private val mapSize = slider("map_size", "Map size", 136.0, 96.0..220.0)
    private val showScoreFooter = toggle("show_score_footer", "Score footer", true)
    private val showPlayerArrows = toggle("show_player_arrows", "Player arrows", true)
    private val showRoomLabels = toggle("show_room_labels", "Room labels", true)
    private val hideInBoss = toggle("hide_in_boss", "Hide in boss")
    private val backgroundAlpha = slider("background_alpha", "Background opacity", 0.72, 0.2..0.95)

    private val surface = SkijaSurface("dungeon-map")
    private val preview by lazy(::previewMap)
    private var run = -1
    private var cachedMap: CachedMap? = null
    private var ticksUntilMapCheck = 0
    private var geometry: DungeonMapSnapshot? = null
    private var displayMap: DungeonMapSnapshot? = null
    private var lastRaster: MapRaster? = null

    init {
        HudManager.registerCustomHud(this, mapHud, ::prepare)
        listen<ClientTickEvent>(GsmMod.events) { update(it.client) }
        GsmMod.events.subscribe<WorldChangeEvent> { clearMap() }
        ClientLifecycleEvents.CLIENT_STOPPING.register { surface.close() }
    }

    override fun onDisable() {
        clearMap()
        surface.close()
    }

    private fun clearMap() {
        cachedMap = null
        ticksUntilMapCheck = 0
        geometry = null
        displayMap = null
        lastRaster = null
    }

    private fun update(client: Minecraft) {
        if (run != DungeonState.run) {
            clearMap()
            run = DungeonState.run
        }
        val player = client.player ?: return
        val level = client.level ?: return
        val inBoss = DungeonState.progress?.bossEntered == true
        val stack = player.inventory.getItem(MAP_SLOT)
        val id = if (stack.`is`(Items.FILLED_MAP)) stack.get(DataComponents.MAP_ID) else null
        val map = id?.let(level::getMapData)
        if (id == null || map == null) {
            if (!inBoss) clearMap()
            updatePlayers(emptyList())
            return
        }

        val previous = cachedMap
        if (previous?.id != id || ticksUntilMapCheck-- <= 0) {
            ticksUntilMapCheck = MAP_CHECK_INTERVAL - 1
            if (previous?.id != id || !previous.colors.contentEquals(map.colors)) {
                val colors = map.colors.copyOf()
                cachedMap = CachedMap(id, colors, DungeonMapParser.parse(colors))
            }
        }

        val snapshot = cachedMap?.snapshot
        if (!inBoss || snapshot != null) {
            if (geometry !== snapshot) displayMap = null
            geometry = snapshot
        }
        val layout = snapshot?.layout
        if (layout == null) {
            updatePlayers(emptyList())
            return
        }
        val decorations = map.decorations.mapNotNull(::playerDecoration)
        val self = if (inBoss) null else DungeonMapWorldPosition(player.x, player.z, player.yRot)
        updatePlayers(DungeonMapParser.players(layout, decorations, self).sortedBy(DungeonMapPlayer::self))
    }

    private fun updatePlayers(players: List<DungeonMapPlayer>) {
        if (displayMap?.players == players) return
        displayMap = geometry?.copy(players = players)
    }

    private fun playerDecoration(decoration: MapDecoration): DungeonMapDecoration? {
        val type = decoration.type().value()
        val self = type == MapDecorationTypes.FRAME.value()
        if (!self && type != MapDecorationTypes.PLAYER.value() &&
            type != MapDecorationTypes.RED_MARKER.value() && type != MapDecorationTypes.BLUE_MARKER.value()
        ) return null
        return DungeonMapDecoration(decoration.x(), decoration.y(), decoration.rot(), self)
    }

    private fun prepare(inEditor: Boolean): HudContent? {
        val map = when {
            inEditor -> preview
            run != DungeonState.run -> return null
            hideInBoss.value && DungeonState.progress?.bossEntered == true -> return null
            else -> displayMap ?: return null
        }
        val footer = if (showScoreFooter.value) footer(inEditor) else null
        val side = mapSize.value.toFloat()
        val size = HudSize(side, side + if (footer == null) 0f else FOOTER_HEIGHT)
        return HudContent(emptyList(), size) { graphics, rect, scale, dimmed ->
            render(graphics, rect, scale, dimmed, map, size, footer)
        }
    }

    private fun footer(inEditor: Boolean): String {
        if (inEditor) return "Score 298   S 28   C 5   D 1"
        return scoreFooter(DungeonState.progress, DungeonState.secretsFound, DungeonState.secretsKnown)
    }

    internal fun scoreFooter(progress: DungeonProgress?, secretsFound: Int?, secretsKnown: Boolean): String {
        if (progress == null) return "Score —   S —   C —   D —"
        val score = DungeonScoreHud.currentScore(progress)?.total ?: "—"
        val secrets = secretsFound ?: if (secretsKnown) {
            "${progress.secretsPercent.roundToInt()}%"
        } else {
            "—"
        }
        return "Score $score   S $secrets   C ${progress.crypts}   D ${progress.deaths}"
    }

    private fun render(
        graphics: GuiGraphicsExtractor,
        rect: HudRect,
        scale: Float,
        dimmed: Boolean,
        map: DungeonMapSnapshot,
        size: HudSize,
        footer: String?,
    ) {
        val window = Minecraft.getInstance().window
        val guiScale = window.guiScale
        val pixelsPerUnit = guiScale * scale
        if (pixelsPerUnit <= 0 || !pixelsPerUnit.isFinite() || window.width <= 0 || window.height <= 0) return
        val pixelWidth = ceil(size.width * pixelsPerUnit).toInt().coerceIn(1, window.width)
        val pixelHeight = ceil(size.height * pixelsPerUnit).toInt().coerceIn(1, window.height)
        val opacity = backgroundAlpha.value.toFloat()
        val showLabels = showRoomLabels.value
        val showArrows = showPlayerArrows.value
        val previous = lastRaster
        if (previous == null || previous.map != map || previous.size != size || previous.footer != footer ||
            previous.pixelWidth != pixelWidth || previous.pixelHeight != pixelHeight || previous.pixelsPerUnit != pixelsPerUnit ||
            previous.dimmed != dimmed || previous.backgroundAlpha != opacity ||
            previous.showLabels != showLabels || previous.showArrows != showArrows
        ) {
            val raster = MapRaster(map, size, footer, pixelWidth, pixelHeight, pixelsPerUnit, dimmed, opacity, showLabels, showArrows)
            updateRaster(raster)
            lastRaster = raster
        }
        surface.blit(graphics, rect.x, rect.y, guiScale)
    }

    private fun updateRaster(raster: MapRaster) {
        val (map, size, footer, pixelWidth, pixelHeight, pixelsPerUnit) = raster
        val opacity = if (raster.dimmed) 0.5f else 1f
        surface.update(pixelWidth, pixelHeight) { canvas ->
            canvas.scale(pixelsPerUnit, pixelsPerUnit)
            val draw = UiDraw(canvas, 0f, 0f, pixelsPerUnit = pixelsPerUnit)
            val panel = UiRect(0f, 0f, size.width, size.height)
            draw.fill(panel, ColorUtil.scaleAlpha(UiTheme.popup, raster.backgroundAlpha * opacity), UiTheme.cardRadius)
            draw.border(panel, ColorUtil.scaleAlpha(UiTheme.outline, opacity), UiTheme.cardRadius)

            val square = UiRect(PADDING, PADDING, size.width - 2 * PADDING, size.width - 2 * PADDING)
            val projection = MapProjection(map.layout, square)
            for (door in map.doors) drawDoor(draw, projection, door, opacity)
            for (room in map.rooms) drawRoom(draw, projection, room, opacity)
            for (room in map.rooms) drawRoomDetails(draw, projection, room, opacity, raster.showLabels)
            for (player in map.players) drawPlayer(draw, projection, player, opacity, raster.showArrows)

            if (footer != null) {
                draw.divider(PADDING, size.width - PADDING, size.width, ColorUtil.scaleAlpha(UiTheme.outline, opacity))
                centeredText(draw, footer, square.cx, size.width + FOOTER_HEIGHT / 2, square.w,
                    ColorUtil.scaleAlpha(UiTheme.secondary, opacity), 8f)
            }
        }
    }

    private fun drawDoor(draw: UiDraw, projection: MapProjection, door: DungeonMapDoor, opacity: Float) {
        val bridge = projection.bridge(door.edge)
        val width = projection.roomSide * 0.38f
        val box = if (door.edge.from.y == door.edge.to.y) {
            UiRect(bridge.x - 1f, bridge.cy - width / 2, bridge.w + 2, width)
        } else {
            UiRect(bridge.cx - width / 2, bridge.y - 1f, width, bridge.h + 2)
        }
        val color = when (door.type) {
            DoorType.NORMAL -> 0xFF8A7567.toInt()
            DoorType.WITHER -> 0xFF0A0B0E.toInt()
            DoorType.BLOOD -> 0xFFE84750.toInt()
            DoorType.ENTRANCE -> 0xFF68C87F.toInt()
        }
        if (door.type == DoorType.WITHER) draw.fill(box.inset(-1f), ColorUtil.scaleAlpha(0xFF52535B.toInt(), opacity), 1f)
        draw.fill(box, ColorUtil.scaleAlpha(color, opacity), 1f)
    }

    private fun drawRoom(draw: UiDraw, projection: MapProjection, room: DungeonMapRoom, opacity: Float) {
        val color = ColorUtil.scaleAlpha(roomColor(room.type), opacity)
        for (cell in room.cells) draw.fill(projection.tile(cell), color)
        for (edge in room.bridges) draw.fill(projection.bridge(edge), color)
        for (cell in room.cells) {
            val right = DungeonMapCell(cell.x + 1, cell.y)
            val below = DungeonMapCell(cell.x, cell.y + 1)
            val diagonal = DungeonMapCell(cell.x + 1, cell.y + 1)
            if (DungeonMapEdge(cell, right) in room.bridges && DungeonMapEdge(cell, below) in room.bridges &&
                DungeonMapEdge(right, diagonal) in room.bridges && DungeonMapEdge(below, diagonal) in room.bridges
            ) {
                val tile = projection.tile(cell)
                draw.fill(UiRect(tile.right, tile.bottom, projection.gap, projection.gap), color)
            }
        }
    }

    private fun drawRoomDetails(draw: UiDraw, projection: MapProjection, room: DungeonMapRoom, opacity: Float, showLabels: Boolean) {
        val box = projection.tile(room.markerCell)
        val label = if (showLabels) roomLabel(room.type) else null
        val markColor = when (room.checkmark) {
            RoomCheckmark.NONE -> null
            RoomCheckmark.WHITE -> 0xFFF8FAFC.toInt()
            RoomCheckmark.GREEN -> 0xFF9BFFAC.toInt()
            RoomCheckmark.FAILED -> 0xFFFF7474.toInt()
        }
        if (markColor != null) {
            val cx = box.cx
            val cy = if (label == null) box.cy else box.y + box.h * 0.31f
            val extent = (box.w * 0.22f).coerceIn(2f, 5f)
            val color = ColorUtil.scaleAlpha(markColor, opacity)
            if (room.checkmark == RoomCheckmark.FAILED) {
                draw.line(cx - extent, cy - extent, cx + extent, cy + extent, color, 1.6f, PaintStrokeCap.ROUND)
                draw.line(cx - extent, cy + extent, cx + extent, cy - extent, color, 1.6f, PaintStrokeCap.ROUND)
            } else {
                draw.line(cx - extent, cy, cx - extent * 0.25f, cy + extent * 0.65f, color, 1.6f, PaintStrokeCap.ROUND)
                draw.line(cx - extent * 0.25f, cy + extent * 0.65f, cx + extent, cy - extent * 0.65f,
                    color, 1.6f, PaintStrokeCap.ROUND)
            }
        }
        if (label != null) {
            val cy = if (markColor == null) box.cy else box.y + box.h * 0.75f
            centeredText(draw, label, box.cx, cy, box.w - 2, ColorUtil.scaleAlpha(UiTheme.text, opacity), 8f)
        }
    }

    private fun drawPlayer(draw: UiDraw, projection: MapProjection, player: DungeonMapPlayer, opacity: Float, showArrows: Boolean) {
        val x = projection.playerX(player.x)
        val y = projection.playerY(player.y)
        if (!projection.area.contains(x, y)) return
        val size = (projection.roomSide * 0.23f).coerceIn(2f, 5f)
        val color = ColorUtil.scaleAlpha(if (player.self) 0xFFFFFFFF.toInt() else 0xFF9BD9F5.toInt(), opacity)
        val outline = ColorUtil.scaleAlpha(0xFF141820.toInt(), opacity)
        if (!showArrows) {
            draw.circle(x, y, size * 0.75f, outline)
            draw.circle(x, y, size * 0.5f, color)
            return
        }
        val canvas = draw.canvas
        canvas.save()
        try {
            canvas.translate(x, y)
            canvas.rotate(player.yaw + 180f)
            for ((stroke, width) in listOf(outline to 3f, color to 1.5f)) {
                draw.line(-size * 0.65f, size * 0.45f, 0f, -size, stroke, width, PaintStrokeCap.ROUND)
                draw.line(0f, -size, size * 0.65f, size * 0.45f, stroke, width, PaintStrokeCap.ROUND)
            }
        } finally {
            canvas.restore()
        }
    }

    private fun centeredText(draw: UiDraw, value: String, x: Float, y: Float, width: Float, color: Int, size: Float) {
        val fullWidth = SkijaFonts.measureWidth(value, size, strong = true)
        val fitted = (floor(size * minOf(1f, width / fullWidth) * 2) / 2).coerceAtLeast(5f)
        val text = SkijaFonts.truncate(value, width, fitted, strong = true)
        draw.text(text, x - SkijaFonts.measureWidth(text, fitted, strong = true) / 2, y, color, fitted, strong = true)
    }

    private fun roomColor(type: RoomType): Int = when (type) {
        RoomType.EMPTY -> 0
        RoomType.ENTRANCE -> 0xFF36784F.toInt()
        RoomType.NORMAL -> 0xFF785443.toInt()
        RoomType.BLOOD -> 0xFFA12F3A.toInt()
        RoomType.FAIRY -> 0xFFA95178.toInt()
        RoomType.PUZZLE -> 0xFF76519F.toInt()
        RoomType.TRAP -> 0xFF9F612E.toInt()
        RoomType.YELLOW -> 0xFF8A702A.toInt()
        RoomType.UNEXPLORED -> 0xFF515761.toInt()
    }

    private fun roomLabel(type: RoomType): String? = when (type) {
        RoomType.PUZZLE -> "Puzzle"
        RoomType.TRAP -> "Trap"
        RoomType.BLOOD -> "Blood"
        RoomType.FAIRY -> "Fairy"
        RoomType.YELLOW -> "Yellow"
        else -> null
    }

    private data class CachedMap(val id: MapId, val colors: ByteArray, val snapshot: DungeonMapSnapshot?)

    private data class MapRaster(
        val map: DungeonMapSnapshot,
        val size: HudSize,
        val footer: String?,
        val pixelWidth: Int,
        val pixelHeight: Int,
        val pixelsPerUnit: Float,
        val dimmed: Boolean,
        val backgroundAlpha: Float,
        val showLabels: Boolean,
        val showArrows: Boolean,
    )

    private class MapProjection(val layout: DungeonMapLayout, val area: UiRect) {
        private val scale = area.w / maxOf(layout.width, layout.height)
        private val left = area.cx - layout.width * scale / 2
        private val top = area.cy - layout.height * scale / 2
        val roomSide = layout.roomSize * scale
        val gap = DungeonMapParser.ROOM_GAP * scale

        fun tile(cell: DungeonMapCell): UiRect =
            UiRect(left + cell.x * layout.spacing * scale, top + cell.y * layout.spacing * scale, roomSide, roomSide)

        fun bridge(edge: DungeonMapEdge): UiRect {
            val tile = tile(edge.from)
            return if (edge.from.y == edge.to.y) UiRect(tile.right, tile.y, gap, tile.h)
            else UiRect(tile.x, tile.bottom, tile.w, gap)
        }

        fun playerX(x: Float) = left + (x * DungeonMapParser.MAP_SIZE - layout.startX) * scale
        fun playerY(y: Float) = top + (y * DungeonMapParser.MAP_SIZE - layout.startY) * scale
    }

    private fun previewMap(): DungeonMapSnapshot {
        val mapSide = DungeonMapParser.MAP_SIZE
        val colors = ByteArray(mapSide * mapSide)
        val start = 11
        val roomSize = 18
        val pitch = roomSize + DungeonMapParser.ROOM_GAP
        fun fill(x: Int, y: Int, width: Int, height: Int, color: Int) {
            for (row in y until y + height) colors.fill(color.toByte(), row * mapSide + x, row * mapSide + x + width)
        }
        fun room(x: Int, y: Int, type: RoomType, check: Int = type.mapColor) {
            val left = start + x * pitch
            val top = start + y * pitch
            fill(left, top, roomSize, roomSize, type.mapColor)
            fill(left + roomSize / 2, top + roomSize / 2, 1, 1, check)
        }
        fun door(x: Int, y: Int, horizontal: Boolean, color: Int) {
            val left = start + x * pitch
            val top = start + y * pitch
            if (horizontal) fill(left + roomSize, top + roomSize / 2 - 2, 4, 5, color)
            else fill(left + roomSize / 2 - 2, top + roomSize, 5, 4, color)
        }
        fun player(x: Int, y: Int, rotation: Byte, self: Boolean = false) =
            DungeonMapDecoration(
                ((start + x * pitch + 6 - mapSide / 2) * 2).toByte(),
                ((start + y * pitch + 6 - mapSide / 2) * 2).toByte(),
                rotation, self,
            )

        room(2, 4, RoomType.ENTRANCE)
        room(2, 3, RoomType.NORMAL)
        room(0, 2, RoomType.PUZZLE, 18)
        room(1, 3, RoomType.FAIRY)
        room(3, 2, RoomType.YELLOW, 34)
        room(3, 1, RoomType.TRAP)
        room(3, 0, RoomType.NORMAL)
        room(4, 0, RoomType.BLOOD)
        room(4, 1, RoomType.UNEXPLORED)
        fill(start + pitch, start + pitch, pitch + roomSize, pitch + roomSize, RoomType.NORMAL.mapColor)
        fill(start + 2 * pitch + roomSize / 2, start + pitch + roomSize / 2, 1, 1, 30)
        door(2, 3, false, 30)
        door(2, 2, false, 63)
        door(0, 2, true, 66)
        door(1, 2, false, 82)
        door(2, 2, true, 74)
        door(3, 1, false, 119)
        door(3, 0, false, 63)
        door(3, 0, true, 18)
        door(4, 0, false, 85)
        val map = checkNotNull(DungeonMapParser.parse(
            colors, listOf(player(2, 3, 8, self = true), player(3, 2, 12), player(3, 0, 4)),
        ))
        return map.copy(players = map.players.sortedBy(DungeonMapPlayer::self))
    }

    private const val MAP_SLOT = 8
    private const val MAP_CHECK_INTERVAL = 5
    private const val PADDING = 8f
    private const val FOOTER_HEIGHT = 16f
}
