package dev.gsm.features.economy

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.crimson.KuudraChestProfit
import dev.gsm.features.hud.SackParser
import dev.gsm.features.inventory.PetExtrasLogic
import dev.gsm.features.inventory.StorageOverlay
import dev.gsm.features.settings.GsmSettings
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudItems
import dev.gsm.ui.hud.HudLayoutMath
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudRect
import dev.gsm.ui.hud.HudSize
import dev.gsm.ui.hud.HudText
import dev.gsm.util.chestSlots
import dev.gsm.util.drawChestHeader
import dev.gsm.util.drawHeaderPanel
import dev.gsm.util.formatCoins
import dev.gsm.util.headerPanelSize
import dev.gsm.util.panelBounds
import dev.gsm.util.reserveOverlayBounds
import dev.gsm.util.stripFormatting
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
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
    private val position = hud("position", "Position", HudBounds(y = 8f, anchor = HudAnchor.TOP_CENTER))
    private var currentScreen: AbstractContainerScreen<*>? = null
    private var header: Header? = null

    private class Header(val lines: List<Component>, val singleLineForms: List<Component>)

    init {
        listen<ClientTickEvent>(GsmMod.events) { event -> update(event.client.gui.screen() as? AbstractContainerScreen<*>) }
        listen<ContainerRenderEvent>(GsmMod.events) { event ->
            if (event.screen !== currentScreen) return@listen
            header?.let { draw(event, it) }
        }
        HudManager.registerCustomHud(this, position) { preview ->
            if (!preview) return@registerCustomHud null
            val lines = previewLines()
            HudContent(emptyList(), headerPanelSize(lines)) { graphics, rect, scale, _ ->
                drawHeaderPanel(graphics, rect, scale, lines, HEADER_BORDER, HEADER_ALPHA)
            }
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun draw(event: ContainerRenderEvent, header: Header) {
        val lines = header.lines
        val viewport = HudSize(event.screen.width.toFloat(), event.screen.height.toFloat())
        val size = headerPanelSize(lines)
        val moved = ChestValueLogic.movedRect(position.bounds, position.defaultValue, size, viewport, GsmSettings.hudScale.value.toFloat())
        when {
            moved != null -> {
                reserveOverlayBounds(event.screen, moved.panelBounds())
                drawHeaderPanel(event.graphics, moved, moved.width / size.width, lines, HEADER_BORDER, HEADER_ALPHA)
            }
            StorageOverlay.showsLivePage(event.screen) -> drawInStoragePage(event, header.singleLineForms)
            else -> drawChestHeader(event.graphics, event.screen, lines, HEADER_BORDER, HEADER_ALPHA, rightAligned = true)
        }
    }

    private fun drawInStoragePage(event: ContainerRenderEvent, forms: List<Component>) {
        val space = StorageOverlay.livePageHeaderSpace(event.screen) ?: return
        val font = Minecraft.getInstance().font
        val text = forms.firstOrNull { font.width(it) <= space.width } ?: return
        event.graphics.text(font, text, space.x + space.width - font.width(text), space.y, -1, false)
    }

    private fun previewLines(): List<Component> = buildList {
        add(headerLine(ChestValueLogic.Total(69_400_000.0, priced = 20, unpriced = 7)))
        repeat(topItems.value.toInt()) { add(itemLine(ChestValueLogic.PricedItem("Enchanted Diamond", 64, 81_920.0, "ENCHANTED_DIAMOND"))) }
    }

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
        val slotItems = screen.chestSlots().filter { it.isActive && it.hasItem() }.map { it.item to SkyBlockItemUtil.metadata(it.item) }
        if (!sackMenu && ChestValueLogic.isNpcShop(slotItems.map { (_, meta) -> meta.displayName to meta.lore })) {
            clear()
            return
        }
        val items = slotItems.map { (stack, metadata) ->
            val count = if (sackMenu) SackParser.storedAmount(metadata.lore) ?: 0L else stack.count.toLong()
            val estimated = if (!sackMenu && stack.count == 1) {
                ItemValueTooltip.estimate(stack, metadata)?.total?.takeIf { it.isFinite() && it > 0.0 }
            } else null
            ChestValueLogic.Item(metadata.marketId, count, stripFormatting(metadata.displayName).trim(), estimated)
        }
        val price = GsmMod.prices.currentSnapshot()::unitPrice
        val total = ChestValueLogic.total(items, price)
        currentScreen = screen
        header = if (total.coins <= 0.0 || total.coins < minimumValue.value) null else Header(
            lines = listOf(headerLine(total)) + ChestValueLogic.topItems(items, price, topItems.value.toInt()).map(::itemLine),
            singleLineForms = listOf(headerLine(total), valueWithUnpriced(total), coinValue(total)),
        )
    }

    private fun itemLine(item: ChestValueLogic.PricedItem): Component =
        HudItems.component(item.name, item.id, HudText.LABEL).copy()
            .append(Component.literal(" x${formatCount(item.count)}: ").withStyle(ChatFormatting.GRAY))
            .append(Component.literal(formatCoins(item.coins)).withStyle(ChatFormatting.GOLD))

    private fun formatCount(count: Long): String = if (count >= 10_000) formatCoins(count.toDouble()) else count.toString()

    private fun headerLine(total: ChestValueLogic.Total): Component =
        Component.literal("Chest Value: ").withStyle(ChatFormatting.GRAY).append(valueWithUnpriced(total))

    private fun valueWithUnpriced(total: ChestValueLogic.Total): Component {
        val value = Component.empty().append(coinValue(total))
        if (showUnpriced.value && total.unpriced > 0) {
            value.append(Component.literal(" (${total.unpriced} unpriced)").withStyle(ChatFormatting.DARK_GRAY))
        }
        return value
    }

    private fun coinValue(total: ChestValueLogic.Total): Component =
        Component.literal(formatCoins(total.coins)).withStyle(ChatFormatting.GOLD)

    private fun clear() {
        currentScreen = null
        header = null
    }
}

internal object ChestValueLogic {
    data class Item(
        val marketId: String?,
        val count: Long,
        val name: String = marketId.orEmpty(),
        val estimatedUnitPrice: Double? = null,
    )

    data class PricedItem(val name: String, val count: Long, val coins: Double, val id: String? = null)

    data class Total(val coins: Double, val priced: Int, val unpriced: Int)

    private val excludedTitles = setOf(
        "SkyBlock Menu",
        "Your SkyBlock Profile",
        "Profile Management",
        "Profile Upgrades",
        "Your Skills",
        "Skills",
        "SkyBlock Leveling",
        "Heart of the Mountain",
        "Heart of the Forest",
        "Collection",
        "Collections",
        "Calendar and Events",
        "SkyBlock Calendar",
        "Calendar",
        "Create Auction",
        "Create BIN Auction",
        "Confirm Auction",
        "Confirm BIN Auction",
        "Confirm Trade",
        "Confirm Donation",
        "Autopet Rules",
        "Pet Rules",
        "Bits Shop",
        "Community Shop",
        "Booster Cookie",
        "Recipe Book",
        "Bestiary",
        "Fast Travel",
        "Quest Log",
        "SkyBlock Settings",
        "Settings",
        "Active Effects",
        "Reforge Item",
        "Reforge Anvil",
        "Anvil",
        "Enchant Item",
        "Craft Item",
        "Salvage Items",
        "The Hex",
        "Party Finder",
        "Accessory Bag Thaumaturgy",
        "Slayer",
        "Bank",
        "Personal Bank",
        "Co-op Bank",
        "Your Equipment and Stats",
    )
    private val npcSellButtons = setOf("Sell Item", "Sell Inventory")
    private val dungeonRewardChest = Regex("""^(?:Wood|Gold|Diamond|Emerald|Obsidian|Bedrock) Chest$""")
    private val wardrobeTitle = Regex("""^(?:\(\d+/\d+\) )?(?:Wardrobe|Armor Sets|Equipment Sets)(?: \(\d+/\d+\))?$""")
    private val experimentTitle = Regex("""^(?:Chronomatron|Ultrasequencer|Superpairs) \([^)]+\)$""")

    fun applies(title: String): Boolean {
        val clean = stripFormatting(title).trim()
        if (clean.isEmpty() || clean in excludedTitles || dungeonRewardChest.matches(clean)) return false
        if (MarketOverlayLogic.menu(clean) != null) return false
        if (MuseumOverlayLogic.isMuseumMenu(clean) || clean.startsWith("Museum ")) return false
        if (PetExtrasLogic.isPetsMenu(clean) || wardrobeTitle.matches(clean) || experimentTitle.matches(clean)) return false
        if (clean.startsWith("You  ")) return false
        if (clean.endsWith(" Collection") || clean.endsWith(" Collections")) return false
        if (clean.endsWith(" Skill") || clean.endsWith("'s Profile")) return false
        if (clean.endsWith(" Shop") || clean.endsWith(" Merchant")) return false
        return true
    }

    fun isNpcShop(slots: Iterable<Pair<String, List<String>>>): Boolean = slots.any { (name, lore) ->
        stripFormatting(name).trim() in npcSellButtons ||
            lore.any { stripFormatting(it).contains("buyback", ignoreCase = true) }
    }

    fun movedRect(bounds: HudBounds, default: HudBounds, size: HudSize, viewport: HudSize, hudScale: Float = 1f): HudRect? {
        if (bounds == default) return null
        val sized = bounds.copy(width = size.width, height = size.height)
        return HudLayoutMath.resolve(HudLayoutMath.scaled(sized, size, viewport, hudScale), size, viewport)
    }

    fun topItems(items: Iterable<Item>, price: (String) -> Double?, limit: Int): List<PricedItem> {
        if (limit <= 0) return emptyList()
        return items.filter { it.marketId != null && it.count > 0 }
            .groupBy { checkNotNull(it.marketId) }
            .mapNotNull { (id, stacks) ->
                var coins = 0.0
                var count = 0L
                for (stack in stacks) {
                    val unit = stack.estimatedUnitPrice ?: price(id) ?: continue
                    coins += unit * stack.count
                    count += stack.count
                }
                if (count <= 0L) null else PricedItem(stacks.first().name.ifEmpty { id }, count, coins)
            }
            .sortedByDescending(PricedItem::coins)
            .take(limit)
    }

    fun total(items: Iterable<Item>, price: (String) -> Double?): Total {
        var coins = 0.0
        var priced = 0
        var unpriced = 0
        for (item in items) {
            if (item.count <= 0) continue
            val unit = item.estimatedUnitPrice ?: item.marketId?.let(price)
            if (unit == null) {
                if (item.marketId != null) unpriced++
                continue
            }
            coins += unit * item.count
            priced++
        }
        return Total(coins, priced, unpriced)
    }
}
