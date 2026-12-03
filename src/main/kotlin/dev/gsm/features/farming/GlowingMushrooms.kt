package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.event.ParticleSpawnCheck
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.util.ARGB
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState

internal object GlowingMushroomLogic {
    const val CAVE_AREA = "Glowing Mushroom Cave"

    fun inCave(area: String?): Boolean = area == CAVE_AREA
}

@GsmFeature
internal object GlowingMushrooms : Feature(
    "glowing_mushrooms", "Glowing Mushrooms", "highlights glowing mushrooms in the mushroom cave", Category.FARMING,
    setOf(SkyBlockIsland.FARMING_ISLANDS),
) {
    private val color = color("color", "Color", 0xFF00FF00.toInt())
    private val mushrooms = linkedSetOf<BlockPos>()

    init {
        listen<ParticleSpawnCheck>(GsmMod.events) { event ->
            if (event.particle.type == ParticleTypes.ENTITY_EFFECT && GlowingMushroomLogic.inCave(GsmMod.skyBlock.area)) {
                mark(BlockPos.containing(event.x, event.y, event.z))
            }
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { mushrooms.clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { mushrooms.clear() }
    }

    override fun onDisable() = mushrooms.clear()

    private fun mark(pos: BlockPos) {
        val level = Minecraft.getInstance().level ?: return
        if (isMushroom(level.getBlockState(pos))) mushrooms.add(pos)
    }

    private fun render(event: WorldRenderEvent) {
        if (mushrooms.isEmpty()) return
        val level = Minecraft.getInstance().level ?: return
        if (!GlowingMushroomLogic.inCave(GsmMod.skyBlock.area)) {
            mushrooms.clear()
            return
        }
        mushrooms.removeIf { !isMushroom(level.getBlockState(it)) }
        val stroke = ARGB.opaque(color.value)
        val fill = ColorUtil.withAlpha(stroke, FILL_ALPHA)
        WorldRenderUtil.drawGizmos(event.context) {
            for (pos in mushrooms) WorldRenderUtil.emitBlockBox(this, pos.x, pos.y, pos.z, stroke, fill)
        }
    }

    private fun isMushroom(state: BlockState): Boolean = state.`is`(Blocks.RED_MUSHROOM) || state.`is`(Blocks.BROWN_MUSHROOM)

    private const val FILL_ALPHA = 0x60
}
