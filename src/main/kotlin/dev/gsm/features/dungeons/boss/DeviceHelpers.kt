package dev.gsm.features.dungeons.boss

import net.minecraft.core.BlockPos

internal object LightsOnLogic {
    val levers = listOf(
        BlockPos(62, 136, 142), BlockPos(58, 136, 142),
        BlockPos(60, 135, 142), BlockPos(60, 134, 142),
        BlockPos(62, 133, 142), BlockPos(58, 133, 142),
    )

    fun unlit(powered: Map<BlockPos, Boolean>): List<BlockPos> = levers.filter { powered[it] == false }
}

internal class PressurePlateRelease {
    private var power: Int? = null

    fun observe(next: Int?): Boolean {
        val released = (power ?: 0) > 0 && next == 0
        power = next
        return released
    }

    fun clear() {
        power = null
    }

    companion object {
        val targetPracticePlate = BlockPos(63, 127, 35)
    }
}
