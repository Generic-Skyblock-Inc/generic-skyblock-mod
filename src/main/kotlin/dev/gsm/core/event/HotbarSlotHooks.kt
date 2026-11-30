package dev.gsm.core.event

import dev.gsm.GsmMod
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.item.ItemStack

sealed interface HotbarSlotRenderEvent : GsmEvent {
    val graphics: GuiGraphicsExtractor
    val x: Int
    val y: Int
    val stack: ItemStack
    val inventorySlot: Int

    data class Before(
        override val graphics: GuiGraphicsExtractor,
        override val x: Int,
        override val y: Int,
        override val stack: ItemStack,
        override val inventorySlot: Int,
    ) : HotbarSlotRenderEvent

    data class After(
        override val graphics: GuiGraphicsExtractor,
        override val x: Int,
        override val y: Int,
        override val stack: ItemStack,
        override val inventorySlot: Int,
    ) : HotbarSlotRenderEvent
}

object HotbarSlotHooks {
    private const val OFFHAND_SEED = Inventory.SELECTION_SIZE + 1

    @JvmStatic
    fun beforeSlot(graphics: GuiGraphicsExtractor, x: Int, y: Int, stack: ItemStack, seed: Int) {
        if (!GsmMod.events.hasSubscribers<HotbarSlotRenderEvent.Before>()) return
        val slot = inventorySlot(seed) ?: return
        GsmMod.events.post(HotbarSlotRenderEvent.Before(graphics, x, y, stack, slot))
    }

    @JvmStatic
    fun afterSlot(graphics: GuiGraphicsExtractor, x: Int, y: Int, stack: ItemStack, seed: Int) {
        if (stack.isEmpty || !GsmMod.events.hasSubscribers<HotbarSlotRenderEvent.After>()) return
        val slot = inventorySlot(seed) ?: return
        GsmMod.events.post(HotbarSlotRenderEvent.After(graphics, x, y, stack, slot))
    }

    internal fun inventorySlot(seed: Int): Int? = when (seed) {
        in 1..Inventory.SELECTION_SIZE -> seed - 1
        OFFHAND_SEED -> Inventory.SLOT_OFFHAND
        else -> null
    }
}
