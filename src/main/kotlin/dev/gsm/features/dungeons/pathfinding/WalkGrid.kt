package dev.gsm.features.dungeons.pathfinding

internal enum class BlockKind {
    OPEN,
    CLIMB,
    LOW_FLOOR,
    FLOOR,
    BLOCKED,
    HAZARD;

    val passable get() = this == OPEN || this == CLIMB
    val holdsFeet get() = passable || this == LOW_FLOOR
}

internal data class GridPos(val x: Int, val y: Int, val z: Int)

internal data class GridBounds(val minX: Int, val minY: Int, val minZ: Int, val maxX: Int, val maxY: Int, val maxZ: Int) {
    init {
        require(minX <= maxX && minY <= maxY && minZ <= maxZ)
    }

    val sizeX get() = maxX - minX + 1
    val sizeY get() = maxY - minY + 1
    val sizeZ get() = maxZ - minZ + 1

    fun contains(x: Int, y: Int, z: Int) = x in minX..maxX && y in minY..maxY && z in minZ..maxZ

    fun covers(other: GridBounds) =
        other.minX >= minX && other.maxX <= maxX && other.minY >= minY && other.maxY <= maxY &&
            other.minZ >= minZ && other.maxZ <= maxZ
}

internal class WalkGrid(val bounds: GridBounds) {
    private val cells = ByteArray(bounds.sizeX * bounds.sizeY * bounds.sizeZ)

    operator fun get(x: Int, y: Int, z: Int): BlockKind =
        if (bounds.contains(x, y, z)) KINDS[cells[index(x, y, z)].toInt()] else BlockKind.BLOCKED

    operator fun set(x: Int, y: Int, z: Int, kind: BlockKind) {
        require(bounds.contains(x, y, z))
        cells[index(x, y, z)] = kind.ordinal.toByte()
    }

    private fun index(x: Int, y: Int, z: Int) =
        ((y - bounds.minY) * bounds.sizeZ + (z - bounds.minZ)) * bounds.sizeX + (x - bounds.minX)

    private companion object {
        val KINDS = BlockKind.entries.toTypedArray()
    }
}
