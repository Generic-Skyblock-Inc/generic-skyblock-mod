package dev.gsm.features.economy

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.crimson.KuudraChestProfit
import dev.gsm.features.general.SackParser
import dev.gsm.util.chestSlots
import dev.gsm.util.drawChestHeader
import dev.gsm.util.formatCoins
import dev.gsm.util.stripFormatting
import net.minecraft.ChatFormatting
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component

@GsmFeature
internal object ChestValue : Feature(
    "chest_value", "Chest Value", "total value of the open container", Category.ECONOMY,
) {
    private const val HEADER_BORDER = 0xDF171C20.toInt()
    private const val HEADER_ALPHA = 0xDF

    private val showUnpriced = toggle("show_unpriced", "Show Unpriced Item Count", true)
    private val topItems = slider("top_items", "Top Items Shown", 0.0, 0.0..10.0)
    private val minimumValue = slider("minimum_value", "Hide Below", 0.0, 0.0..10_000_000.0)
    private val inDungeons = toggle("in_dungeons", "Show in Dungeons", true)
    private var currentScreen: AbstractContainerScreen<*>? = null
    private var header: List<Component>? = null

    init {
        listen<ClientTickEvent>(GsmMod.events) { event -> update(event.client.gui.screen() as? AbstractContainerScreen<*>) }
        listen<ContainerRenderEvent>(GsmMod.events) { event ->
            if (event.screen !== currentScreen) return@listen
            val lines = header ?: return@listen
            drawChestHeader(event.graphics, event.screen, lines, HEADER_BORDER, HEADER_ALPHA, rightAligned = true)
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun update(screen: AbstractContainerScreen<*>?) {
        val title = screen?.title?.string
        val hiddenHere = !inDungeons.value && GsmMod.skyBlock.island == SkyBlockIsland.CATACOMBS
        if (screen == null || title == null || hiddenHere || !ChestValueLogic.applies(title) ||
            KuudraChestProfit.Chest.fromTitle(title) != null
        ) {
            clear()
            return
        }
        val sackMenu = SackParser.isSackMenu(title)
        val items = screen.chestSlots().filter { it.isActive && it.hasItem() }.map { slot ->
            val metadata = SkyBlockItemUtil.metadata(slot.item)
            val count = if (sackMenu) SackParser.storedAmount(metadata.lore) ?: 0L else slot.item.count.toLong()
            ChestValueLogic.Item(metadata.marketId, count, stripFormatting(metadata.displayName).trim())
        }
        val price = GsmMod.prices.currentSnapshot()::unitPrice
        val total = ChestValueLogic.total(items, price)
        currentScreen = screen
        header = if (total.coins <= 0.0 || total.coins < minimumValue.value) null else buildList {
            add(headerLine(total))
            ChestValueLogic.topItems(items, price, topItems.value.toInt()).forEach { add(itemLine(it)) }
        }
    }

    private fun itemLine(item: ChestValueLogic.PricedItem): Component =
        Component.literal("${item.name} x${formatCount(item.count)}: ").withStyle(ChatFormatting.GRAY)
            .append(Component.literal(formatCoins(item.coins)).withStyle(ChatFormatting.GOLD))

    private fun formatCount(count: Long): String = if (count >= 10_000) formatCoins(count.toDouble()) else count.toString()

    private fun headerLine(total: ChestValueLogic.Total): Component {
        val line = Component.literal("Chest Value: ").withStyle(ChatFormatting.GRAY)
            .append(Component.literal(formatCoins(total.coins)).withStyle(ChatFormatting.GOLD))
        if (showUnpriced.value && total.unpriced > 0) {
            line.append(Component.literal(" (${total.unpriced} unpriced)").withStyle(ChatFormatting.DARK_GRAY))
        }
        return line
    }

    private fun clear() {
        currentScreen = null
        header = null
    }
}

internal object ChestValueLogic {
    data class Item(val marketId: String?, val count: Long, val name: String = marketId.orEmpty())

    data class PricedItem(val name: String, val count: Long, val coins: Double)

    data class Total(val coins: Double, val priced: Int, val unpriced: Int)

    private val excludedTitles = setOf("SkyBlock Menu")
    private val dungeonRewardChest = Regex("""^(?:Wood|Gold|Diamond|Emerald|Obsidian|Bedrock) Chest$""")

    fun applies(title: String): Boolean {
        val clean = stripFormatting(title).trim()
        return clean.isNotEmpty() && clean !in excludedTitles && !dungeonRewardChest.matches(clean)
    }

    fun topItems(items: Iterable<Item>, price: (String) -> Double?, limit: Int): List<PricedItem> {
        if (limit <= 0) return emptyList()
        return items.filter { it.marketId != null && it.count > 0 }
            .groupBy { checkNotNull(it.marketId) }
            .mapNotNull { (id, stacks) ->
                val unit = price(id) ?: return@mapNotNull null
                val count = stacks.sumOf(Item::count)
                PricedItem(stacks.first().name.ifEmpty { id }, count, unit * count)
            }
            .sortedByDescending(PricedItem::coins)
            .take(limit)
    }

    fun total(items: Iterable<Item>, price: (String) -> Double?): Total {
        var coins = 0.0
        var priced = 0
        var unpriced = 0
        for (item in items) {
            val id = item.marketId ?: continue
            if (item.count <= 0) continue
            val unit = price(id)
            if (unit == null) {
                unpriced++
                continue
            }
            coins += unit * item.count
            priced++
        }
        return Total(coins, priced, unpriced)
    }
}
