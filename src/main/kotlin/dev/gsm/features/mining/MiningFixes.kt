package dev.gsm.features.mining

import dev.gsm.GsmMod
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.StainedGlassPaneBlock
import net.minecraft.world.level.block.state.BlockState

internal object MiningFixes {
    @JvmStatic
    fun keepsBreakProgress(current: ItemStack, started: ItemStack): Boolean =
        MiningSuite.breakResetFixOn && GsmMod.skyBlock.inSkyBlock && MiningFixesLogic.keepsBreakProgress(current, started)

    @JvmStatic
    fun serverBlockChanged(level: ClientLevel, pos: BlockPos, before: BlockState) {
        if (!gemstoneFixActive()) return
        if (!MiningFixesLogic.touchesGemstone(before, level.getBlockState(pos))) return
        resyncPane(level, pos)
        for (side in MiningFixesLogic.paneSides) resyncPane(level, pos.relative(side))
    }

    private fun resyncPane(level: ClientLevel, pos: BlockPos) {
        val pane = level.getBlockState(pos)
        val block = pane.block as? StainedGlassPaneBlock ?: return
        val synced = MiningFixesLogic.serverPane(pane) { side ->
            val neighbourPos = pos.relative(side)
            val neighbour = level.getBlockState(neighbourPos)
            block.attachsTo(neighbour, neighbour.isFaceSturdy(level, neighbourPos, side.opposite))
        }
        if (synced != pane) level.setBlock(pos, synced, Block.UPDATE_CLIENTS or Block.UPDATE_KNOWN_SHAPE)
    }

    private fun gemstoneFixActive(): Boolean =
        MiningSuite.gemstoneDesyncFixOn && GsmMod.skyBlock.inSkyBlock && GsmMod.skyBlock.island in MiningFixesLogic.gemstoneIslands
}
