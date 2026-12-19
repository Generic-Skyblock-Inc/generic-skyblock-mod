package dev.gsm.features.dungeons

import net.minecraft.core.BlockPos
import net.minecraft.world.phys.AABB
import kotlin.math.abs

internal enum class WitherDragon(
    val label: String,
    val color: Int,
    val spawn: BlockPos,
    val statue: BlockPos,
    val spawnBox: AABB,
    val relicPad: BlockPos,
    val relicCauldron: BlockPos,
    private val flameX: ClosedFloatingPointRange<Double>,
    private val flameZ: ClosedFloatingPointRange<Double>,
) {
    RED(
        "Red", 0xFFFF5555.toInt(), BlockPos(27, 14, 59), BlockPos(32, 22, 59),
        AABB(14.5, 13.0, 45.5, 39.5, 28.0, 70.5), BlockPos(20, 6, 59), BlockPos(51, 7, 42),
        24.0..30.0, 56.0..62.0,
    ),
    ORANGE(
        "Orange", 0xFFFFAA00.toInt(), BlockPos(85, 14, 56), BlockPos(80, 23, 56),
        AABB(72.0, 8.0, 47.0, 102.0, 28.0, 77.0), BlockPos(90, 6, 56), BlockPos(57, 7, 42),
        82.0..88.0, 53.0..59.0,
    ),
    GREEN(
        "Green", 0xFF55FF55.toInt(), BlockPos(27, 14, 94), BlockPos(32, 23, 94),
        AABB(7.0, 8.0, 80.0, 37.0, 28.0, 110.0), BlockPos(20, 6, 94), BlockPos(49, 7, 44),
        23.0..29.0, 91.0..97.0,
    ),
    BLUE(
        "Blue", 0xFF55FFFF.toInt(), BlockPos(84, 14, 94), BlockPos(79, 23, 94),
        AABB(71.5, 13.0, 82.5, 96.5, 26.0, 107.5), BlockPos(91, 6, 94), BlockPos(59, 7, 44),
        82.0..88.0, 91.0..97.0,
    ),
    PURPLE(
        "Purple", 0xFFAA55FF.toInt(), BlockPos(56, 14, 125), BlockPos(56, 22, 120),
        AABB(45.5, 13.0, 113.5, 68.5, 23.0, 136.5), BlockPos(56, 8, 132), BlockPos(54, 7, 41),
        53.0..59.0, 122.0..128.0,
    );

    val relicId = "${name}_KING_RELIC"
    val spawnColumn = AABB(spawn.x - 1.5, 13.0, spawn.z - 1.5, spawn.x + 1.5, 30.0, spawn.z + 1.5)

    fun matchesSpawn(x: Double, y: Double, z: Double): Boolean =
        abs(x - spawn.x) <= 1.5 && y in 13.0..30.0 && abs(z - spawn.z) <= 1.5

    companion object {
        fun fromSpawnFlames(x: Double, y: Double, z: Double): WitherDragon? {
            if ((y != 19.0 && y != 27.0) || x % 1.0 != 0.0 || z % 1.0 != 0.0) return null
            return entries.firstOrNull { x in it.flameX && z in it.flameZ }
        }
    }
}

internal const val DRAGON_SPAWN_TICKS = 100
internal const val RELIC_SPAWN_TICKS = 59

internal val defaultDragonOrder = listOf(
    WitherDragon.RED, WitherDragon.ORANGE, WitherDragon.BLUE, WitherDragon.PURPLE, WitherDragon.GREEN,
)

internal fun effectiveDragonPower(power: Int, timeLevel: Int): Double =
    power.toDouble() + if (timeLevel >= 5) 2.5 else 0.0

internal fun selectPriorityDragon(
    spawning: List<WitherDragon>,
    splitPower: Int,
    playerClass: String,
    order: List<WitherDragon>,
): WitherDragon? = selectPriorityDragon(spawning, splitPower.toDouble(), playerClass, order, soloDebuff = "Off")

internal fun selectPriorityDragon(
    spawning: List<WitherDragon>,
    splitPower: Double,
    playerClass: String,
    order: List<WitherDragon>,
    soloDebuff: String = "Off",
): WitherDragon? {
    val ranked = (order + spawning).distinct().filter { it in spawning }
    val splitThreshold = if (WitherDragon.PURPLE in ranked) 19.0 else 22.0
    if (ranked.size == 2 && splitPower >= splitThreshold) {
        val cls = playerClass.trim().lowercase()
        when (soloDebuff.lowercase()) {
            "tank" -> return if (cls == "tank" || cls == "archer" || cls == "healer") ranked[0] else ranked[1]
            "healer" -> return if (cls == "archer") ranked[0] else ranked[1]
        }
        when (cls) {
            "archer", "tank" -> return ranked[0]
            "bers", "berserk", "berserker", "mage", "healer" -> return ranked[1]
        }
    }
    return ranked.firstOrNull()
}

internal fun relicForClass(playerClass: String): WitherDragon? = when (playerClass.trim().lowercase()) {
    "archer" -> WitherDragon.RED
    "bers", "berserk", "berserker" -> WitherDragon.ORANGE
    "healer" -> WitherDragon.PURPLE
    "mage" -> WitherDragon.BLUE
    "tank" -> WitherDragon.GREEN
    else -> null
}

private val relicPickupPattern = Regex("""^(.+) picked the Corrupted (Red|Purple|Orange|Green|Blue) Relic!$""")

internal data class RelicPickup(val player: String, val dragon: WitherDragon)

internal fun parseRelicPickup(line: String): RelicPickup? {
    val (player, color) = relicPickupPattern.matchEntire(line)?.destructured ?: return null
    if (player.isBlank()) return null
    return RelicPickup(player, WitherDragon.entries.first { it.label == color })
}

internal fun endsM7Boss(line: String, message: DungeonBossMessage?): Boolean =
    line.startsWith("☠ Defeated ") || DungeonBossParser.isDefeat(line) || DungeonState.progress?.abandoned == true ||
        message == DungeonBossMessage.RunCompleted

internal fun arrowCount(hits: Int): String = if (hits == 1) "1 arrow" else "$hits arrows"

internal fun dragonKillMessage(dragon: WitherDragon, aliveTicks: Int, arrowHits: Int?): String {
    val arrows = arrowHits?.let { ", ${arrowCount(it)}" }.orEmpty()
    return "${dragon.label} dragon killed in ${tickSeconds(aliveTicks)}$arrows"
}

internal class DimensionalSlashZones {
    data class ChunkBlocks(val glowstone: Set<BlockPos>, val packedIce: Set<BlockPos>)

    private val baseline = mutableSetOf<BlockPos>()
    private val fromIce = mutableSetOf<BlockPos>()
    private val knownChunks = mutableSetOf<Long>()
    private var lastIce = emptySet<BlockPos>()

    var slashBlocks = emptySet<BlockPos>()
        private set

    fun observe(chunks: Map<Long, ChunkBlocks>) {
        for ((chunk, blocks) in chunks) {
            if (chunk !in knownChunks) baseline += blocks.glowstone
        }
        knownChunks += chunks.keys
        val glowstone = chunks.values.flatMapTo(mutableSetOf()) { it.glowstone }
        fromIce += glowstone.filter { it in lastIce }
        fromIce.retainAll(glowstone)
        lastIce = chunks.values.flatMapTo(mutableSetOf()) { it.packedIce }
        slashBlocks = glowstone - baseline - fromIce
    }

    fun inside(x: Double, y: Double, z: Double): Boolean = slashBlocks.any { block ->
        x >= block.x - REACH && x <= block.x + REACH &&
            y >= block.y - REACH && y <= block.y + REACH &&
            z >= block.z - REACH && z <= block.z + REACH
    }

    fun clear() {
        baseline.clear()
        fromIce.clear()
        knownChunks.clear()
        lastIce = emptySet()
        slashBlocks = emptySet()
    }

    private companion object {
        const val REACH = 5.0
    }
}
