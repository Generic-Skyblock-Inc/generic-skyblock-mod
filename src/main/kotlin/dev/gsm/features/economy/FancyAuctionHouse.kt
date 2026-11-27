package dev.gsm.features.economy

import dev.gsm.GsmMod
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.overlay.ContainerOverlay
import dev.gsm.features.overlay.ContainerOverlays
import dev.gsm.features.overlay.OverlayClick
import dev.gsm.features.overlay.OverlayTarget
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.formatCoins
import dev.gsm.util.stripFormatting
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import java.util.WeakHashMap
import kotlin.math.roundToInt

internal object FancyAuctionHouse : Feature(
    "fancy_auction_house", "Fancy Auction House", "cleaner auction browser with prices, time left and bin tags", Category.ECONOMY,
), ContainerOverlay {
    private const val CARD_WIDTH = 116
    private const val CARD_HEIGHT = 32
    private const val GAP = 4
    private const val TAB_SIZE = 22
    private const val BOTTOM_BAR = 24
    private const val CONTROL_HEIGHT = 16
    private const val SCROLL_STEP = 20
    private const val MARGIN = ContainerOverlays.MARGIN
    private const val TOP_BAR = ContainerOverlays.TOP_BAR

    private val maxColumns = slider("columns", "Max listings per row", 6.0, 1.0..8.0)

    private class Parsed(val listing: AuctionListing?, val identity: ListingIdentity)

    private data class Card(val slot: Int, val x: Int, val y: Int, val identity: ListingIdentity)

    private data class Control(val slot: Int?, val label: String, val x: Int, val width: Int, val active: Boolean)

    private val target = OverlayTarget()
    private val parsed = WeakHashMap<ItemStack, Parsed>()
    private var scroll = 0
    private var drawnCards: List<Card> = emptyList()

    init {
        ContainerOverlays.register(this)
        GsmMod.events.subscribe<ServerDisconnectEvent> { target.clear() }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen is AbstractContainerScreen<*> && isBrowser(screen)) bind(screen)
        }
    }

    override fun onDisable() = target.clear()

    override fun covers(screen: AbstractContainerScreen<*>): Boolean =
        enabled && GsmMod.skyBlock.inSkyBlock && target.shows(screen) && isBrowser(screen)

    private fun isBrowser(screen: AbstractContainerScreen<*>): Boolean {
        val menu = screen.menu as? ChestMenu ?: return false
        return FancyAuctionHouseLogic.isBrowser(screen.title.string, menu.rowCount)
    }

    private fun bind(screen: AbstractContainerScreen<*>) {
        if (!enabled || !GsmMod.skyBlock.inSkyBlock) return
        target.bind(screen)
        scroll = 0
        drawnCards = emptyList()
        ContainerOverlays.captureInput(screen, this, { click(screen, it) }) { vertical ->
            scroll -= (vertical * SCROLL_STEP).roundToInt()
        }
    }

    private fun stack(screen: AbstractContainerScreen<*>, slot: Int): ItemStack = screen.menu.slots.getOrNull(slot)?.item ?: ItemStack.EMPTY

    private fun parse(stack: ItemStack): Parsed = parsed.getOrPut(stack) {
        val lore = SkyBlockItemUtil.metadata(stack).lore
        Parsed(
            FancyAuctionHouseLogic.listing(lore),
            FancyAuctionHouseLogic.identity(BuiltInRegistries.ITEM.getKey(stack.item).toString(), stack.hoverName.string, lore),
        )
    }

    private fun listing(stack: ItemStack): AuctionListing? = parse(stack).listing

    private fun identity(stack: ItemStack): ListingIdentity = parse(stack).identity

    private fun lore(screen: AbstractContainerScreen<*>, slot: Int): List<String> = SkyBlockItemUtil.metadata(stack(screen, slot)).lore

    private fun gridLeft() = MARGIN + TAB_SIZE + 2 * GAP

    private fun cards(screen: AbstractContainerScreen<*>): List<Card> {
        val left = gridLeft()
        val columns = FancyAuctionHouseLogic.gridColumns(screen.width - left - MARGIN, CARD_WIDTH, GAP, maxColumns.value.roundToInt())
        val gridWidth = columns * (CARD_WIDTH + GAP) - GAP
        val x0 = left + (screen.width - left - MARGIN - gridWidth).coerceAtLeast(0) / 2
        val filled = FancyAuctionHouseLogic.LISTING_SLOTS.filter { !stack(screen, it).isEmpty }
        return filled.mapIndexed { index, slot ->
            Card(slot, x0 + index % columns * (CARD_WIDTH + GAP), TOP_BAR + GAP + index / columns * (CARD_HEIGHT + GAP), identity(stack(screen, slot)))
        }
    }

    private fun controls(screen: AbstractContainerScreen<*>): List<Control> {
        val font = Minecraft.getInstance().font
        val entries = buildList<Pair<Int?, String>> {
            add(FancyAuctionHouseLogic.PREVIOUS_PAGE to "<")
            add(null to pageLabel(screen))
            add(FancyAuctionHouseLogic.NEXT_PAGE to ">")
            for (slot in FancyAuctionHouseLogic.FILTER_BUTTONS) {
                val stack = stack(screen, slot)
                if (stack.isEmpty) continue
                val name = stripFormatting(stack.hoverName.string).trim()
                val option = FancyAuctionHouseLogic.selectedOption(lore(screen, slot))
                add(slot to if (option == null) name else "$name: $option")
            }
            add(FancyAuctionHouseLogic.SEARCH to "search")
            if (stack(screen, FancyAuctionHouseLogic.RESET_FILTERS).`is`(Items.ANVIL)) add(FancyAuctionHouseLogic.RESET_FILTERS to "reset")
            if (!stack(screen, FancyAuctionHouseLogic.BACK).isEmpty) add(FancyAuctionHouseLogic.BACK to "back")
        }
        var x = MARGIN
        return entries.map { (slot, label) ->
            val active = when (slot) {
                FancyAuctionHouseLogic.PREVIOUS_PAGE, FancyAuctionHouseLogic.NEXT_PAGE -> stack(screen, slot).`is`(Items.ARROW)
                null -> false
                else -> true
            }
            Control(slot, label, x, font.width(label) + 10, active).also { x += it.width + GAP }
        }
    }

    private fun pageLabel(screen: AbstractContainerScreen<*>): String {
        val page = listOf(FancyAuctionHouseLogic.NEXT_PAGE, FancyAuctionHouseLogic.PREVIOUS_PAGE)
            .filter { stack(screen, it).`is`(Items.ARROW) }
            .firstNotNullOfOrNull { FancyAuctionHouseLogic.page(lore(screen, it)) }
        return page?.let { "page ${it.current}/${it.total}" } ?: "page 1"
    }

    override fun draw(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val font = Minecraft.getInstance().font
        val filter = FancyAuctionHouseLogic.searchFilter(lore(screen, FancyAuctionHouseLogic.SEARCH))
        ContainerOverlays.drawFrame(graphics, screen, screen.title.string, filter?.let { "filtered: $it" } ?: "click a listing to open it", mouseX, mouseY)
        var hovered: ItemStack? = null

        for ((index, slot) in FancyAuctionHouseLogic.CATEGORY_SLOTS.withIndex()) {
            val stack = stack(screen, slot)
            if (stack.isEmpty) continue
            val y = TOP_BAR + GAP + index * (TAB_SIZE + GAP)
            val selected = FancyAuctionHouseLogic.isSelectedCategory(lore(screen, slot))
            val inside = mouseX in MARGIN until MARGIN + TAB_SIZE && mouseY in y until y + TAB_SIZE
            graphics.fill(MARGIN, y, MARGIN + TAB_SIZE, y + TAB_SIZE, if (inside) UiTheme.hover else UiTheme.panel)
            graphics.outline(MARGIN, y, TAB_SIZE, TAB_SIZE, if (selected) UiTheme.accent else UiTheme.outline)
            graphics.item(stack, MARGIN + 3, y + 3)
            if (inside) hovered = stack
        }

        val viewTop = TOP_BAR + GAP
        val viewBottom = screen.height - BOTTOM_BAR
        val cards = cards(screen)
        drawnCards = cards
        val contentHeight = (cards.maxOfOrNull { it.y + CARD_HEIGHT } ?: viewTop) - viewTop
        scroll = scroll.coerceIn(0, (contentHeight - (viewBottom - viewTop)).coerceAtLeast(0))
        val inView = mouseY in viewTop until viewBottom
        graphics.enableScissor(0, viewTop, screen.width, viewBottom)
        try {
            for (card in cards) {
                val y = card.y - scroll
                if (y > viewBottom || y + CARD_HEIGHT < viewTop) continue
                val inside = inView && mouseX in card.x until card.x + CARD_WIDTH && mouseY in y until y + CARD_HEIGHT
                drawCard(graphics, stack(screen, card.slot), card.x, y, inside)
                if (inside) hovered = stack(screen, card.slot)
            }
        } finally {
            graphics.disableScissor()
        }
        if (cards.isEmpty()) graphics.centeredText(font, "no listings on this page", screen.width / 2, screen.height / 2, UiTheme.muted)

        val barY = screen.height - BOTTOM_BAR + (BOTTOM_BAR - CONTROL_HEIGHT) / 2
        graphics.fill(0, screen.height - BOTTOM_BAR, screen.width, screen.height, UiTheme.panel)
        for (control in controls(screen)) {
            val inside = control.active && mouseX in control.x until control.x + control.width && mouseY in barY until barY + CONTROL_HEIGHT
            if (control.slot != null) {
                graphics.fill(control.x, barY, control.x + control.width, barY + CONTROL_HEIGHT, if (inside) UiTheme.hover else UiTheme.raised)
            }
            val color = when {
                inside -> UiTheme.text
                control.active -> UiTheme.secondary
                else -> UiTheme.muted
            }
            graphics.text(font, control.label, control.x + 5, barY + (CONTROL_HEIGHT - font.lineHeight) / 2 + 1, color, false)
            if (inside && control.slot != null && control.slot in FancyAuctionHouseLogic.FILTER_BUTTONS) hovered = stack(screen, control.slot)
        }
        hovered?.let { graphics.setTooltipForNextFrame(font, it, mouseX, mouseY) }
    }

    private fun drawCard(graphics: GuiGraphicsExtractor, stack: ItemStack, x: Int, y: Int, hovered: Boolean) {
        val font = Minecraft.getInstance().font
        graphics.fill(x, y, x + CARD_WIDTH, y + CARD_HEIGHT, if (hovered) UiTheme.hover else UiTheme.panel)
        graphics.outline(x, y, CARD_WIDTH, CARD_HEIGHT, if (hovered) UiTheme.accent else UiTheme.outline)
        graphics.item(stack, x + 4, y + (CARD_HEIGHT - 16) / 2)
        graphics.itemDecorations(font, stack, x + 4, y + (CARD_HEIGHT - 16) / 2)
        val textX = x + 24
        val textWidth = CARD_WIDTH - 28
        graphics.text(font, font.plainSubstrByWidth(stripFormatting(stack.hoverName.string), textWidth), textX, y + 3, UiTheme.text, false)
        val listing = listing(stack) ?: return
        val price = formatCoins(listing.price.toDouble())
        graphics.text(font, price, textX, y + 12, HudText.YELLOW, false)
        val tag = if (listing.bin) "BIN" else "${listing.bids} bids"
        graphics.text(font, tag, x + CARD_WIDTH - 4 - font.width(tag), y + 12, if (listing.bin) HudText.GREEN else UiTheme.secondary, false)
        FancyAuctionHouseLogic.timeLabel(listing.time)?.let {
            val color = if (listing.time is AuctionTime.Remaining) UiTheme.muted else HudText.RED
            graphics.text(font, font.plainSubstrByWidth(it, textWidth), textX, y + 21, color, false)
        }
    }

    private fun click(screen: AbstractContainerScreen<*>, click: OverlayClick) {
        if (ContainerOverlays.hitsVanillaButton(screen, click.x, click.y)) {
            target.dismiss(screen)
            return
        }
        val barY = screen.height - BOTTOM_BAR + (BOTTOM_BAR - CONTROL_HEIGHT) / 2
        if (click.y in barY until barY + CONTROL_HEIGHT) {
            val control = controls(screen).firstOrNull { it.active && click.x in it.x until it.x + it.width } ?: return
            control.slot?.let { ContainerOverlays.clickSlot(screen, it, click.button) }
            return
        }
        if (click.x in MARGIN until MARGIN + TAB_SIZE) {
            val index = (click.y - TOP_BAR - GAP).takeIf { it >= 0 }?.let { it / (TAB_SIZE + GAP) } ?: return
            val slot = FancyAuctionHouseLogic.CATEGORY_SLOTS.getOrNull(index) ?: return
            if (!stack(screen, slot).isEmpty) ContainerOverlays.clickSlot(screen, slot, click.button)
            return
        }
        if (click.y !in TOP_BAR + GAP until screen.height - BOTTOM_BAR) return
        val contentY = click.y + scroll
        val card = drawnCards.firstOrNull { click.x in it.x until it.x + CARD_WIDTH && contentY in it.y until it.y + CARD_HEIGHT } ?: return
        if (identity(stack(screen, card.slot)) != card.identity) return
        ContainerOverlays.clickSlot(screen, card.slot, click.button)
    }
}
