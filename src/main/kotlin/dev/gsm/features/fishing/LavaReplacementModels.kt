package dev.gsm.features.fishing

import net.minecraft.client.color.block.BlockTintSource
import net.minecraft.client.renderer.block.FluidModel
import net.minecraft.client.renderer.chunk.ChunkSectionLayer
import net.minecraft.util.ARGB
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.material.Fluid
import net.minecraft.world.level.material.FluidState
import net.minecraft.world.level.material.Fluids

internal data class LavaModel(val tint: Int?)

internal object LavaReplacementModels {
    @Volatile
    private var waterModel: FluidModel? = null

    @Volatile
    private var replacement: FluidModel? = null

    @Volatile
    var model: LavaModel? = null
        set(value) {
            field = value
            replacement = build()
        }

    @Volatile
    var hideFog = false

    @JvmStatic
    fun onBaked(models: Map<Fluid, FluidModel>) {
        waterModel = models[Fluids.WATER]
        replacement = build()
    }

    @JvmStatic
    fun replace(state: FluidState, original: FluidModel): FluidModel =
        if (state.type.isSame(Fluids.LAVA)) replacement ?: original else original

    @JvmStatic
    fun hidesLavaFog(): Boolean = hideFog

    private fun build(): FluidModel? {
        val shown = model ?: return null
        val water = waterModel ?: return null
        val tint = shown.tint?.let { color -> ConstantTint(ARGB.opaque(color)) } ?: water.tintSource()
        return FluidModel(ChunkSectionLayer.SOLID, water.stillMaterial(), water.flowingMaterial(), water.overlayMaterial(), tint)
    }

    private class ConstantTint(private val color: Int) : BlockTintSource {
        override fun color(state: BlockState): Int = color
    }
}
