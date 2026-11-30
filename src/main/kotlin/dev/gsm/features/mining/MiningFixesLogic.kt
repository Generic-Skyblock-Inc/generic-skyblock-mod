package dev.gsm.features.mining

import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import net.minecraft.core.Direction
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.CrossCollisionBlock
import net.minecraft.world.level.block.StainedGlassBlock
import net.minecraft.world.level.block.StainedGlassPaneBlock
import net.minecraft.world.level.block.state.BlockState

internal object MiningFixesLogic {
    val gemstoneIslands = setOf(
        SkyBlockIsland.DWARVEN_MINES, SkyBlockIsland.GLACITE_TUNNELS, SkyBlockIsland.CRYSTAL_HOLLOWS,
        SkyBlockIsland.MINESHAFT, SkyBlockIsland.CRIMSON_ISLE, SkyBlockIsland.RIFT,
    )

    val paneSides: List<Direction> = Direction.Plane.HORIZONTAL.toList()

    fun keepsBreakProgress(current: ItemStack, started: ItemStack): Boolean {
        if (current.isEmpty || current.item != started.item) return false
        val now = SkyBlockItemUtil.metadata(current)
        val before = SkyBlockItemUtil.metadata(started)
        return now.id != null && now.id == before.id && now.uuid == before.uuid
    }

    fun isGemstone(state: BlockState): Boolean = state.block is StainedGlassBlock || state.block is StainedGlassPaneBlock

    fun touchesGemstone(before: BlockState, after: BlockState): Boolean =
        before != after && (isGemstone(before) || isGemstone(after))

    fun serverPane(pane: BlockState, joinsToward: (Direction) -> Boolean): BlockState {
        val joined = paneSides.filter(joinsToward).ifEmpty { paneSides }
        return paneSides.fold(pane) { state, side -> state.setValue(sideProperty(side), side in joined) }
    }

    private fun sideProperty(side: Direction) = CrossCollisionBlock.PROPERTY_BY_DIRECTION.getValue(side)
}
