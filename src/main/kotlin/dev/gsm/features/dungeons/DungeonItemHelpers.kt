package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemData
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.ui.hud.HudText
import dev.gsm.util.highlightSlot
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component

@GsmFeature
internal object DungeonItemHelpers : Feature(
    "dungeon_item_helpers", "Salvage and Sell", "highlights items to salvage or sell", Category.DUNGEONS,
    defaultEnabled = true,
) {
    private val salvage = group("Salvage") { toggle("salvage_highlight", "Highlight Items to Salvage", true) }
    private val salvageMaxPrice = group("Salvage") {
        slider("salvage_max_price_k", "Max Item Value (k coins)", 100.0, 10.0..1_000.0, visibleWhen = { salvage.value })
    }
    private val highlightColor = group("Salvage") {
        color("highlight_color", "Salvage Color", 0xFFFFFF00.toInt(), visibleWhen = { salvage.value })
    }
    private val sellable = group("Sell") { toggle("sellable_highlight", "Highlight Items to NPC Sell", true) }
    private val sellColor = group("Sell") { color("sell_color", "Sell Color", 0xFFFFFF00.toInt(), visibleWhen = { sellable.value }) }
    private val qualityTooltip = group("Tooltip") { toggle("quality_tooltip", "Quality and Floor in Tooltip", true) }

    init {
        listen<ContainerRenderEvent.BeforeSlots>(GsmMod.events, priority = -50, handler = ::render)
        listen<TooltipEvent>(GsmMod.events, handler = ::tooltip)
    }

    private fun tooltip(event: TooltipEvent) {
        if (!qualityTooltip.value || !GsmMod.skyBlock.inSkyBlock) return
        val data = SkyBlockItemData.tag(event.stack) ?: return
        val origin = DungeonItemHelpersLogic.origin(data) ?: return
        val color = if (origin.maxQuality) MAX_QUALITY_COLOR else HudText.GRAY and 0xFFFFFF
        event.lines.add(Component.literal(DungeonItemHelpersLogic.originLine(origin)).withColor(color))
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
            val customData = SkyBlockItemData.tag(slot.item)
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
                event.highlightSlot(slot, sellColor.value)
            }
        }
    }

    private const val MAX_QUALITY_COLOR = 0xFFAA00
}
