package dev.gsm.features.mining

import dev.gsm.GsmMod
import dev.gsm.core.event.SoundPlayCheck
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.StainedGlassPaneBlock
import net.minecraft.world.level.block.state.BlockState

@GsmFeature
internal object MiningQol : Feature(
    "mining_qol", "Mining Fixes", "high heat mute, break reset and gemstone fixes", Category.MINING,
    MiningFixesLogic.gemstoneIslands, defaultEnabled = true,
) {
    private val muteHighHeat = toggle("mute_high_heat", "Mute High Heat Panting")
    private val breakResetFix = toggle("break_reset_fix", "Break Reset Fix")
        .describedAs("keeps break progress when your drill updates")
    private val gemstoneDesyncFix = toggle("gemstone_desync_fix", "Gemstone Desync Fix")
        .describedAs("fixes gemstone panes next to mined gems")
    private val breakPrediction = toggle("break_prediction", "Break Prediction")
        .describedAs("hides mined blocks when the server should break them")

    val breakResetFixOn: Boolean get() = enabled && breakResetFix.value
    val gemstoneDesyncFixOn: Boolean get() = enabled && gemstoneDesyncFix.value
    val breakPredictionOn: Boolean get() = enabled && breakPrediction.value

    init {
        GsmMod.events.subscribe<SoundPlayCheck>(islandScope = setOf(SkyBlockIsland.CRYSTAL_HOLLOWS), enabledCheck = { enabled }) { check ->
            if (!muteHighHeat.value) return@subscribe
            val y = Minecraft.getInstance().player?.y ?: return@subscribe
            val heat = MiningSuiteLogic.heat(GsmMod.skyBlock.scoreboardLines)
            if (MiningSuiteLogic.isHighHeatPant(check.sound.identifier.toString(), heat, y)) check.cancel()
        }
        BreakPrediction.register()
    }

    override fun onDisable() {
        BreakPrediction.clear()
    }
}

internal object MiningFixes {
    @JvmStatic
    fun keepsBreakProgress(current: ItemStack, started: ItemStack): Boolean =
        MiningQol.breakResetFixOn && GsmMod.skyBlock.inSkyBlock && MiningFixesLogic.keepsBreakProgress(current, started)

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
        MiningQol.gemstoneDesyncFixOn && GsmMod.skyBlock.inSkyBlock && GsmMod.skyBlock.island in MiningFixesLogic.gemstoneIslands
}
