package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.util.highlightSlot
import net.minecraft.client.Minecraft
import net.minecraft.core.component.DataComponents

internal object DungeonItemHelpers : Feature(
    "dungeon_item_helpers", "Dungeon Item Helpers", "highlights items to salvage or sell", Category.DUNGEONS,
    defaultEnabled = true,
) {
    private val salvage = group("Salvage") { toggle("salvage_highlight", "Highlight items to salvage", true) }
    private val salvageMaxPrice = group("Salvage") {
        slider("salvage_max_price_k", "Max item value (k coins)", 100.0, 10.0..1_000.0)
    }
    private val sellable = group("Sell") { toggle("sellable_highlight", "Highlight items to NPC sell", true) }
    private val highlightColor = color("highlight_color", "Highlight color", 0xFFFFFF00.toInt())

    init {
        listen<ContainerRenderEvent.BeforeSlots>(GsmMod.events, priority = -50, handler = ::render)
    }

    private fun render(event: ContainerRenderEvent.BeforeSlots) {
        if (!GsmMod.skyBlock.inSkyBlock) return
        val title = event.screen.title.string
        when {
            salvage.value && DungeonItemHelpersLogic.isSalvageScreen(title) -> highlightSalvage(event)
            sellable.value && DungeonItemHelpersLogic.isSellScreen(title) -> highlightSellable(event)
        }
    }

    private fun highlightSalvage(event: ContainerRenderEvent.BeforeSlots) {
        val prices = GsmMod.prices.currentSnapshot()
        val maxPrice = salvageMaxPrice.value * 1_000
        for (slot in event.screen.menu.slots) {
            if (!slot.isActive || !slot.hasItem()) continue
            val item = SkyBlockItemUtil.metadata(slot.item)
            val price = item.marketId?.let(prices::unitPrice)
            val customData = slot.item.get(DataComponents.CUSTOM_DATA)?.copyTag()
            if (DungeonItemHelpersLogic.shouldSalvage(item, customData, price, maxPrice)) {
                event.highlightSlot(slot, highlightColor.value)
            }
        }
    }

    private fun highlightSellable(event: ContainerRenderEvent.BeforeSlots) {
        val inventory = Minecraft.getInstance().player?.inventory ?: return
        for (slot in event.screen.menu.slots) {
            if (slot.container !== inventory || !slot.isActive || !slot.hasItem()) continue
            if (DungeonItemHelpersLogic.isSellable(SkyBlockItemUtil.metadata(slot.item))) {
                event.highlightSlot(slot, highlightColor.value)
            }
        }
    }
}
