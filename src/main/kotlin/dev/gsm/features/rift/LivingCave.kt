package dev.gsm.features.rift

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.rift.RiftLogic.Area
import dev.gsm.ui.hud.HudLine
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.nowMs
import net.fabricmc.fabric.api.event.player.AttackBlockCallback
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.level.block.Blocks

@GsmFeature
internal object LivingCave : Feature(
    "living_cave", "Living Cave", "living metal blocks and suit progress", Category.RIFT,
    setOf(SkyBlockIsland.RIFT),
) {
    private val livingMetal = toggle("living_metal", "Living Metal Helper", true)
    private val livingMetalSuit = toggle("living_metal_suit", "Living Metal Suit Progress", true)

    private var livingMetalClick: BlockPos? = null
    private var livingMetalClickMs = 0L
    private var ticks = 0

    @Volatile
    private var livingMetalTarget: BlockPos? = null

    @Volatile
    private var livingMetalLines = emptyList<HudLine>()

    init {
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        AttackBlockCallback.EVENT.register { player, level, hand, pos, _ ->
            if (player is LocalPlayer && level is ClientLevel && hand == InteractionHand.MAIN_HAND) onAttackBlock(level, pos)
            else InteractionResult.PASS
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clearWorld() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clearWorld() }
    }

    override fun onDisable() = clearWorld()

    internal fun suitLines(): List<HudLine> = if (enabled) livingMetalLines else emptyList()

    private fun inLivingCave(): Boolean {
        val area = Area.of(GsmMod.skyBlock.area)
        return area == Area.LIVING_CAVE || area == Area.LIVING_STILLNESS
    }

    private fun clearWorld() {
        livingMetalClick = null
        livingMetalTarget = null
        livingMetalLines = emptyList()
        ticks = 0
    }

    private fun onAttackBlock(level: ClientLevel, pos: BlockPos): InteractionResult {
        if (enabled && livingMetal.value && GsmMod.skyBlock.island == SkyBlockIsland.RIFT && inLivingCave() &&
            level.getBlockState(pos).`is`(Blocks.LAPIS_ORE)
        ) {
            livingMetalClick = pos.immutable()
            livingMetalClickMs = nowMs()
        }
        return InteractionResult.PASS
    }

    private fun tick(client: Minecraft) {
        val level = client.level ?: return
        val player = client.player ?: return
        if (ticks++ % SCAN_INTERVAL != 0) return
        updateLivingMetal(level)
        if (ticks % SLOW_SCAN_INTERVAL == 1) {
            livingMetalLines = if (livingMetalSuit.value) LivingMetalSuit.lines(armorPieces(player)) else emptyList()
        }
    }

    private fun updateLivingMetal(level: ClientLevel) {
        val clicked = livingMetalClick
        if (!livingMetal.value || clicked == null || !inLivingCave() || nowMs() - livingMetalClickMs > LIVING_METAL_MS) {
            livingMetalClick = null
            livingMetalTarget = null
            return
        }
        livingMetalTarget = BlockPos.betweenClosed(clicked.offset(-1, -1, -1), clicked.offset(1, 1, 1))
            .firstOrNull { it != clicked && level.getBlockState(it).`is`(Blocks.LAPIS_ORE) }?.immutable()
    }

    private fun armorPieces(player: LocalPlayer): List<LivingMetalSuit.Piece> = ARMOR_SLOTS.mapNotNull { slot ->
        val stack = player.getItemBySlot(slot)
        if (stack.isEmpty) return@mapNotNull null
        val progress = stack.get(DataComponents.CUSTOM_DATA)?.copyTag()?.getInt(LivingMetalSuit.ATTRIBUTE)?.orElse(null)
        LivingMetalSuit.Piece(stack.hoverName.string, progress)
    }

    private fun render(event: WorldRenderEvent) {
        val metal = livingMetalTarget ?: return
        WorldRenderUtil.drawGizmos(event.context) {
            WorldRenderUtil.emitBlockBox(this, metal.x, metal.y, metal.z, METAL_COLOR, ColorUtil.withAlpha(METAL_COLOR, 0x50))
        }
    }

    private val ARMOR_SLOTS = listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)
    private const val SCAN_INTERVAL = 4
    private const val SLOW_SCAN_INTERVAL = 10
    private const val LIVING_METAL_MS = 4_000L
    private const val METAL_COLOR = 0xFF5555FF.toInt()
}
