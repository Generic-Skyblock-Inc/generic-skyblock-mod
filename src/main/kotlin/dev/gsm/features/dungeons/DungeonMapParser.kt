package dev.gsm.features.dungeons

internal enum class RoomType(val mapColor: Int) {
    EMPTY(0),
    ENTRANCE(30),
    NORMAL(63),
    BLOOD(18),
    FAIRY(82),
    PUZZLE(66),
    TRAP(62),
    YELLOW(74),
    UNEXPLORED(85);

    companion object {
        private val byColor = entries.associateBy(RoomType::mapColor)

        fun fromColor(color: Int): RoomType = byColor[color] ?: EMPTY
    }
}

internal enum class RoomCheckmark { NONE, WHITE, GREEN, FAILED }

internal enum class DoorType {
    NORMAL, WITHER, BLOOD, ENTRANCE, UNOPENED;

    companion object {
        fun fromColor(color: Int): DoorType? = when (color) {
            119 -> WITHER
            RoomType.BLOOD.mapColor -> BLOOD
            RoomType.ENTRANCE.mapColor -> ENTRANCE
            RoomType.UNEXPLORED.mapColor -> UNOPENED
            RoomType.EMPTY.mapColor -> null
            else -> NORMAL.takeIf { RoomType.fromColor(color) != RoomType.EMPTY }
        }
    }
}

internal data class DungeonMapCell(val x: Int, val y: Int)

internal data class DungeonMapEdge(val from: DungeonMapCell, val to: DungeonMapCell)

internal data class DungeonMapRoom(
    val type: RoomType,
    val cells: Set<DungeonMapCell>,
    val bridges: Set<DungeonMapEdge>,
    val checkmark: RoomCheckmark,
    val markerCell: DungeonMapCell,
)

internal data class DungeonMapDoor(val edge: DungeonMapEdge, val type: DoorType)

internal data class DungeonMapLayout(
    val startX: Int,
    val startY: Int,
    val roomSize: Int,
    val columns: Int,
    val rows: Int,
) {
    val spacing: Int get() = roomSize + DungeonMapParser.ROOM_GAP
    val width: Int get() = roomSize + (columns - 1) * spacing
    val height: Int get() = roomSize + (rows - 1) * spacing

    fun left(cell: DungeonMapCell): Int = startX + cell.x * spacing
    fun top(cell: DungeonMapCell): Int = startY + cell.y * spacing
}

internal data class DungeonMapDecoration(val x: Byte, val y: Byte, val rotation: Byte, val self: Boolean)

internal data class DungeonMapWorldPosition(val x: Double, val z: Double, val yaw: Float)

internal data class DungeonMapPlayer(
    val x: Float,
    val y: Float,
    val yaw: Float,
    val self: Boolean,
    val name: String? = null,
    val dungeonClass: DungeonClass? = null,
)

internal data class DungeonMapSnapshot(
    val layout: DungeonMapLayout,
    val rooms: List<DungeonMapRoom>,
    val doors: List<DungeonMapDoor>,
    val players: List<DungeonMapPlayer>,
) {
    fun roomTypeAt(x: Int, y: Int): RoomType {
        val cell = DungeonMapCell(x, y)
        return rooms.firstOrNull { cell in it.cells }?.type ?: RoomType.EMPTY
    }
}

internal object DungeonMapParser {
    const val MAP_SIZE = 128
    const val ROOM_GAP = 4
    private const val MAX_GRID_SIZE = 6
    private const val LARGE_ROOM = 18
    private const val SMALL_ROOM = 16
    private const val WORLD_GRID_ORIGIN = -185.0
    private const val WORLD_ROOM_SPACING = 32.0
    private const val ROTATION_STEPS = 16
    private const val WHITE_CHECKMARK = 34

    fun parse(
        colors: ByteArray,
        decorations: List<DungeonMapDecoration> = emptyList(),
        selfPosition: DungeonMapWorldPosition? = null,
    ): DungeonMapSnapshot? {
        if (colors.size != MAP_SIZE * MAP_SIZE) return null
        val pixels = MapPixels(colors)
        val layout = pixels.calibrate() ?: return null
        val tiles = buildMap {
            for (y in 0 until layout.rows) for (x in 0 until layout.columns) {
                val cell = DungeonMapCell(x, y)
                val left = layout.left(cell)
                val top = layout.top(cell)
                val type = pixels.roomType(left, top, layout.roomSize)
                if (type != RoomType.EMPTY) {
                    val center = pixels[left + layout.roomSize / 2, top + layout.roomSize / 2]
                    put(cell, Tile(type, checkmark(type, center)))
                }
            }
        }
        val bridges = mutableSetOf<DungeonMapEdge>()
        val doors = mutableListOf<DungeonMapDoor>()
        for (y in 0 until layout.rows) for (x in 0 until layout.columns) {
            val cell = DungeonMapCell(x, y)
            if (x + 1 < layout.columns) {
                val edge = DungeonMapEdge(cell, DungeonMapCell(x + 1, y))
                readEdge(pixels, layout, tiles, edge, bridges, doors)
            }
            if (y + 1 < layout.rows) {
                val edge = DungeonMapEdge(cell, DungeonMapCell(x, y + 1))
                readEdge(pixels, layout, tiles, edge, bridges, doors)
            }
        }
        return DungeonMapSnapshot(layout, mergeRooms(tiles, bridges), doors, players(layout, decorations, selfPosition))
    }

    fun players(
        layout: DungeonMapLayout,
        decorations: List<DungeonMapDecoration>,
        selfPosition: DungeonMapWorldPosition?,
    ): List<DungeonMapPlayer> = buildList {
        for (decoration in decorations) {
            if (decoration.self && any(DungeonMapPlayer::self)) continue
            add(
                DungeonMapPlayer(
                    (decoration.x.toInt() + MAP_SIZE) / (MAP_SIZE * 2f),
                    (decoration.y.toInt() + MAP_SIZE) / (MAP_SIZE * 2f),
                    (decoration.rotation.toInt() and (ROTATION_STEPS - 1)) * (360f / ROTATION_STEPS),
                    decoration.self,
                ),
            )
        }
        if (selfPosition != null && none(DungeonMapPlayer::self)) worldPlayer(layout, selfPosition, self = true)?.let(::add)
    }

    fun worldPlayer(layout: DungeonMapLayout, position: DungeonMapWorldPosition, self: Boolean): DungeonMapPlayer? {
        val pixelsPerBlock = layout.spacing / WORLD_ROOM_SPACING
        val x = layout.startX + layout.roomSize / 2f + (position.x - WORLD_GRID_ORIGIN) * pixelsPerBlock
        val y = layout.startY + layout.roomSize / 2f + (position.z - WORLD_GRID_ORIGIN) * pixelsPerBlock
        if (x < 0 || x >= MAP_SIZE || y < 0 || y >= MAP_SIZE || !position.yaw.isFinite()) return null
        val yaw = ((position.yaw % 360f) + 360f) % 360f
        return DungeonMapPlayer((x / MAP_SIZE).toFloat(), (y / MAP_SIZE).toFloat(), yaw, self)
    }

    private fun checkmark(type: RoomType, center: Int): RoomCheckmark = when {
        center == type.mapColor -> RoomCheckmark.NONE
        center == WHITE_CHECKMARK -> RoomCheckmark.WHITE
        center == RoomType.ENTRANCE.mapColor -> RoomCheckmark.GREEN
        center == RoomType.BLOOD.mapColor -> RoomCheckmark.FAILED
        else -> RoomCheckmark.NONE
    }

    private fun readEdge(
        pixels: MapPixels,
        layout: DungeonMapLayout,
        tiles: Map<DungeonMapCell, Tile>,
        edge: DungeonMapEdge,
        bridges: MutableSet<DungeonMapEdge>,
        doors: MutableList<DungeonMapDoor>,
    ) {
        val from = tiles[edge.from]?.type
        val to = tiles[edge.to]?.type
        if (from == null && to == null) return

        val horizontal = edge.from.y == edge.to.y
        val halfRoom = layout.roomSize / 2
        val halfSpacing = layout.spacing / 2
        val x = layout.left(edge.from) + halfRoom + if (horizontal) halfSpacing else 0
        val y = layout.top(edge.from) + halfRoom + if (horizontal) 0 else halfSpacing
        val center = pixels[x, y]
        val sideA = if (horizontal) pixels[x, y - ROOM_GAP] else pixels[x - ROOM_GAP, y]
        val sideB = if (horizontal) pixels[x, y + ROOM_GAP] else pixels[x + ROOM_GAP, y]
        if (from != null && from == to && center == from.mapColor && sideA == center && sideB == center) {
            bridges.add(edge)
        } else if (sideA == 0 && sideB == 0) {
            DoorType.fromColor(center)?.let { doors.add(DungeonMapDoor(edge, it)) }
        }
    }

    private fun mergeRooms(tiles: Map<DungeonMapCell, Tile>, bridges: Set<DungeonMapEdge>): List<DungeonMapRoom> {
        val connections = buildMap<DungeonMapCell, MutableList<DungeonMapEdge>> {
            for (edge in bridges) {
                getOrPut(edge.from, ::mutableListOf).add(edge)
                getOrPut(edge.to, ::mutableListOf).add(edge)
            }
        }
        val visited = mutableSetOf<DungeonMapCell>()
        return buildList {
            for ((start, tile) in tiles) {
                if (!visited.add(start)) continue
                val cells = linkedSetOf(start)
                val roomBridges = mutableSetOf<DungeonMapEdge>()
                val queue = ArrayDeque<DungeonMapCell>()
                queue.add(start)
                while (queue.isNotEmpty()) {
                    val cell = queue.removeFirst()
                    for (edge in connections[cell].orEmpty()) {
                        roomBridges.add(edge)
                        val next = if (cell == edge.from) edge.to else edge.from
                        if (visited.add(next)) {
                            cells.add(next)
                            queue.add(next)
                        }
                    }
                }
                val marker = cells.maxBy { tiles.getValue(it).checkmark }
                add(DungeonMapRoom(tile.type, cells, roomBridges, tiles.getValue(marker).checkmark, marker))
            }
        }
    }

    private data class Tile(val type: RoomType, val checkmark: RoomCheckmark)

    private class MapPixels(private val colors: ByteArray) {
        operator fun get(x: Int, y: Int): Int =
            if (x in 0 until MAP_SIZE && y in 0 until MAP_SIZE) colors[y * MAP_SIZE + x].toInt() and 0xFF else 0

        fun roomType(x: Int, y: Int, size: Int): RoomType {
            val color = this[x, y]
            if (this[x + size - 1, y] != color || this[x, y + size - 1] != color) return RoomType.EMPTY
            return RoomType.fromColor(color)
        }

        fun calibrate(): DungeonMapLayout? {
            val green = RoomType.ENTRANCE.mapColor
            for (y in 0 until MAP_SIZE - SMALL_ROOM + 1) for (x in 0 until MAP_SIZE - SMALL_ROOM + 1) {
                if (this[x, y] != green || this[x - 1, y] == green || this[x, y - 1] == green) continue
                val size = when {
                    this[x + SMALL_ROOM, y] != green && this[x + SMALL_ROOM - 1, y] == green -> SMALL_ROOM
                    this[x + LARGE_ROOM, y] != green && this[x + LARGE_ROOM - 1, y] == green -> LARGE_ROOM
                    else -> continue
                }
                if (x + size > MAP_SIZE || y + size > MAP_SIZE) continue
                if ((0 until size).any { offset ->
                        this[x + offset, y] != green || this[x + offset, y + size - 1] != green ||
                            this[x, y + offset] != green || this[x + size - 1, y + offset] != green
                    } || this[x, y + size] == green
                ) continue
                return layout(x, y, size)
            }
            return null
        }

        private fun layout(entranceX: Int, entranceY: Int, size: Int): DungeonMapLayout {
            val spacing = size + ROOM_GAP
            val baseX = entranceX % spacing
            val baseY = entranceY % spacing
            var startX = baseX
            var startY = baseY
            if (size == LARGE_ROOM) {
                if (baseX == 0 && entranceX >= spacing && !hasRoomOnAxis(0, baseY, size, column = true)) startX = spacing
                if (baseY == 0 && entranceY >= spacing && !hasRoomOnAxis(0, baseX, size, column = false)) startY = spacing
            }
            val columns = axisSize(startX, startY, size, column = true)
            val rows = axisSize(startY, startX, size, column = false)
            return DungeonMapLayout(startX, startY, size, columns, rows)
        }

        private fun axisSize(start: Int, crossStart: Int, size: Int, column: Boolean): Int {
            val spacing = size + ROOM_GAP
            val capacity = ((MAP_SIZE - start + ROOM_GAP) / spacing).coerceAtMost(MAX_GRID_SIZE)
            val centered = (MAP_SIZE - 2 * start + ROOM_GAP) / spacing
            if (size != LARGE_ROOM || start != spacing || centered >= capacity) return capacity
            val last = start + (capacity - 1) * spacing
            return if (hasRoomOnAxis(last, crossStart, size, column)) capacity else centered
        }

        private fun hasRoomOnAxis(along: Int, crossStart: Int, size: Int, column: Boolean): Boolean {
            val spacing = size + ROOM_GAP
            return (crossStart..MAP_SIZE - size step spacing).any { cross ->
                val type = if (column) roomType(along, cross, size) else roomType(cross, along, size)
                type != RoomType.EMPTY
            }
        }
    }
}
