package dev.gsm.features.dungeons

import kotlinx.serialization.Serializable
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3

internal enum class RoomRotation(val dx: Int, val dz: Int) {
    NORTH(15, 15),
    SOUTH(-15, -15),
    WEST(15, -15),
    EAST(-15, 15),
    ;

    fun toWorld(offset: Vec3): Vec3 = when (this) {
        NORTH -> Vec3(-offset.x, offset.y, -offset.z)
        WEST -> Vec3(-offset.z, offset.y, offset.x)
        SOUTH -> offset
        EAST -> Vec3(offset.z, offset.y, -offset.x)
    }

    fun toRoom(offset: Vec3): Vec3 = when (this) {
        NORTH -> Vec3(-offset.x, offset.y, -offset.z)
        WEST -> Vec3(offset.z, offset.y, -offset.x)
        SOUTH -> offset
        EAST -> Vec3(-offset.z, offset.y, offset.x)
    }
}

@Serializable
internal data class RoomPos(val x: Int, val y: Int, val z: Int) {
    val center get() = Vec3(x + 0.5, y + 0.5, z + 0.5)
    val box get() = AABB(x.toDouble(), y.toDouble(), z.toDouble(), x + 1.0, y + 1.0, z + 1.0)

    fun distanceSquared(other: RoomPos): Int {
        val dx = x - other.x
        val dy = y - other.y
        val dz = z - other.z
        return dx * dx + dy * dy + dz * dz
    }
}

internal data class RoomFrame(val clayX: Int, val clayZ: Int, val rotation: RoomRotation) {
    fun real(pos: RoomPos): RoomPos = when (rotation) {
        RoomRotation.NORTH -> RoomPos(-pos.x, pos.y, -pos.z)
        RoomRotation.WEST -> RoomPos(-pos.z, pos.y, pos.x)
        RoomRotation.SOUTH -> pos
        RoomRotation.EAST -> RoomPos(pos.z, pos.y, -pos.x)
    }.let { RoomPos(it.x + clayX, it.y, it.z + clayZ) }

    fun relative(pos: RoomPos): RoomPos {
        val x = pos.x - clayX
        val z = pos.z - clayZ
        return when (rotation) {
            RoomRotation.NORTH -> RoomPos(-x, pos.y, -z)
            RoomRotation.WEST -> RoomPos(z, pos.y, -x)
            RoomRotation.SOUTH -> RoomPos(x, pos.y, z)
            RoomRotation.EAST -> RoomPos(-z, pos.y, x)
        }
    }

    fun realShape(shape: AABB): AABB = rotateAroundBlockCenter(shape, rotation::toWorld)

    fun relativeShape(shape: AABB): AABB = rotateAroundBlockCenter(shape, rotation::toRoom)

    private fun rotateAroundBlockCenter(shape: AABB, rotate: (Vec3) -> Vec3): AABB {
        val center = Vec3(0.5, 0.5, 0.5)
        return AABB(
            rotate(shape.minPosition.subtract(center)).add(center),
            rotate(shape.maxPosition.subtract(center)).add(center),
        )
    }
}

internal data class RoomTile(val x: Int, val z: Int) {
    val minX get() = x * SIZE - GRID_OFFSET
    val minZ get() = z * SIZE - GRID_OFFSET
    val maxX get() = minX + SIZE - 1
    val maxZ get() = minZ + SIZE - 1
    val centerX get() = minX + CENTER_OFFSET
    val centerZ get() = minZ + CENTER_OFFSET
    val inGrid get() = x in GRID_RANGE && z in GRID_RANGE

    fun neighbours() = listOf(RoomTile(x + 1, z), RoomTile(x - 1, z), RoomTile(x, z + 1), RoomTile(x, z - 1))

    companion object {
        const val SIZE = 32
        private const val GRID_OFFSET = 200
        private const val CENTER_OFFSET = 15
        private val GRID_RANGE = 0..5

        fun at(blockX: Int, blockZ: Int) =
            RoomTile(Math.floorDiv(blockX + GRID_OFFSET, SIZE), Math.floorDiv(blockZ + GRID_OFFSET, SIZE))
    }
}

internal data class RoomCore(val hash: Int, val highestY: Int?)

internal object RoomIdentity {
    const val AIR = "minecraft:air"
    private const val GOLD_BLOCK = "minecraft:gold_block"
    private const val BEDROCK = "minecraft:bedrock"
    private const val CORE_TOP_Y = 140
    private const val CORE_BOTTOM_Y = 12
    private const val CORE_FLOOR_Y = 69
    private val airBlocks = setOf(AIR, "minecraft:cave_air", "minecraft:void_air")
    private val coreSkippedBlocks = setOf("minecraft:oak_planks", "minecraft:trapped_chest", "minecraft:chest")

    fun isAir(blockId: String) = blockId in airBlocks

    fun roomCore(blockAt: (y: Int) -> String): RoomCore {
        val text = StringBuilder(1024)
        var highest: Int? = null
        var bedrock = 0
        for (y in CORE_TOP_Y downTo CORE_BOTTOM_Y) {
            val block = blockAt(y)
            val air = isAir(block)
            if (highest == null) {
                if (!air && block != GOLD_BLOCK) highest = y else text.append('0')
            }
            if (highest == null) continue
            if (air && bedrock >= 2 && y < CORE_FLOOR_Y) {
                repeat(y - CORE_BOTTOM_Y + 1) { text.append('0') }
                break
            }
            if (block == BEDROCK) {
                bedrock++
            } else {
                bedrock = 0
                if (block in coreSkippedBlocks) continue
            }
            text.append("Block{").append(block).append('}')
        }
        return RoomCore(text.toString().hashCode(), highest)
    }

    fun roomFrame(centerX: Int, centerZ: Int, roofY: Int, isClay: (RoomPos) -> Boolean): RoomFrame? =
        RoomRotation.entries.firstOrNull { isClay(RoomPos(centerX + it.dx, roofY, centerZ + it.dz)) }
            ?.let { RoomFrame(centerX + it.dx, centerZ + it.dz, it) }
}
