package dev.gsm.features.economy

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.economy.FancyAuctionHouseLogic.RenderedSlot
import dev.gsm.features.overlay.ContainerOverlay
import dev.gsm.features.overlay.ContainerOverlays
import dev.gsm.features.overlay.OverlayButton
import dev.gsm.features.overlay.OverlayClick
import dev.gsm.features.overlay.OverlayTarget
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ContainerPanelBounds
import dev.gsm.util.formatCoins
import dev.gsm.util.slotStack
import dev.gsm.util.stripFormatting
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import java.util.WeakHashMap
import kotlin.math.roundToInt

@GsmFeature
internal object FancyAuctionHouse : Feature(
    "fancy_auction_house", "Fancy Auction House", "cleaner auction browser with prices, time left and bin tags", Category.ECONOMY,
), ContainerOverlay {
    private const val CARD_WIDTH = 116
    private const val CARD_HEIGHT = 32
    private const val GAP = 4
    private const val TAB_SIZE = 22
    private const val CONTROL_HEIGHT = 16
    private const val SCROLL_STEP = 20
    private const val MARGIN = ContainerOverlays.MARGIN
    private const val TOP_BAR = ContainerOverlays.TOP_BAR

    private val maxColumns = slider("columns", "Max Listings per Row", 6.0, 1.0..8.0)

    private class Parsed(val metadata: SkyBlockItemUtil.Metadata, val listing: AuctionListing?, val identity: ListingIdentity)

    private data class Card(val slot: Int, val x: Int, val y: Int, val identity: ListingIdentity)

    private data class Control(val slot: Int?, val label: String, val bounds: ContainerPanelBounds, val active: Boolean)

    private val panes by lazy { Items.STAINED_GLASS_PANE.asList().toSet() }
    private val target = OverlayTarget()
    private val parsed = WeakHashMap<ItemStack, Parsed>()
    private var scroll = 0
    private var frame: List<RenderedSlot> = emptyList()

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
        frame = emptyList()
        ContainerOverlays.captureInput(screen, this, { click(screen, it) }) { vertical ->
            scroll -= (vertical * SCROLL_STEP).roundToInt()
        }
        ScreenKeyboardEvents.allowKeyPress(screen).register { _, key ->
            if (!covers(screen) || key.isEscape || Minecraft.getInstance().options.keyInventory.matches(key)) return@register true
            val slot = when (key.key()) {
                InputConstants.KEY_LEFT, InputConstants.KEY_PAGEUP -> FancyAuctionHouseLogic.PREVIOUS_PAGE
                InputConstants.KEY_RIGHT, InputConstants.KEY_PAGEDOWN -> FancyAuctionHouseLogic.NEXT_PAGE
                InputConstants.KEY_SLASH -> FancyAuctionHouseLogic.SEARCH
                InputConstants.KEY_F -> if (key.hasControlDown()) FancyAuctionHouseLogic.SEARCH else return@register true
                InputConstants.KEY_UP, InputConstants.KEY_DOWN -> {
                    scroll += if (key.isUp) -SCROLL_STEP else SCROLL_STEP
                    return@register false
                }
                else -> return@register true
            }
            val target = frame.firstOrNull { it.slot == slot } ?: return@register true
            if (matches(screen, target)) ContainerOverlays.clickSlot(screen, slot, OverlayButton.LEFT)
            false
        }
    }

    private fun parse(stack: ItemStack): Parsed {
        val metadata = SkyBlockItemUtil.metadata(stack)
        parsed[stack]?.takeIf { it.metadata === metadata }?.let { return it }
        return Parsed(
            metadata, FancyAuctionHouseLogic.listing(metadata.lore),
            FancyAuctionHouseLogic.identity(metadata.uuid ?: BuiltInRegistries.ITEM.getKey(stack.item).toString(), metadata.displayName, metadata.lore),
        ).also { parsed[stack] = it }
    }

    private fun listing(stack: ItemStack): AuctionListing? = parse(stack).listing

    private fun identity(stack: ItemStack): ListingIdentity = parse(stack).identity

    private fun lore(screen: AbstractContainerScreen<*>, slot: Int): List<String> = SkyBlockItemUtil.metadata(screen.slotStack(slot)).lore

    private fun gridLeft() = MARGIN + TAB_SIZE + 2 * GAP

    private fun cards(screen: AbstractContainerScreen<*>): List<Card> {
        val left = gridLeft()
        val columns = FancyAuctionHouseLogic.gridColumns(screen.width - left - MARGIN, CARD_WIDTH, GAP, maxColumns.value.roundToInt())
        val gridWidth = columns * (CARD_WIDTH + GAP) - GAP
        val x0 = left + (screen.width - left - MARGIN - gridWidth).coerceAtLeast(0) / 2
        val filled = FancyAuctionHouseLogic.LISTING_SLOTS.filter { slot ->
            val stack = screen.slotStack(slot)
            if (stack.isEmpty) return@filter false
            val item = parse(stack)
            val name = item.metadata.displayName
            item.listing != null || stack.item !in panes && !FancyAuctionHouseLogic.loadingItem(name) && !FancyAuctionHouseLogic.emptyItem(name)
        }
        return filled.mapIndexed { index, slot ->
            Card(slot, x0 + index % columns * (CARD_WIDTH + GAP), TOP_BAR + GAP + index / columns * (CARD_HEIGHT + GAP), identity(screen.slotStack(slot)))
        }
    }

    private fun controls(screen: AbstractContainerScreen<*>): List<Control> {
        val font = Minecraft.getInstance().font
        val entries = buildList<Pair<Int?, String>> {
            add(FancyAuctionHouseLogic.PREVIOUS_PAGE to "<")
            add(null to pageLabel(screen))
            add(FancyAuctionHouseLogic.NEXT_PAGE to ">")
            for (slot in FancyAuctionHouseLogic.FILTER_BUTTONS) {
                val stack = screen.slotStack(slot)
                if (stack.isEmpty) continue
                val name = stripFormatting(stack.hoverName.string).trim().lowercase()
                val option = FancyAuctionHouseLogic.selectedOption(lore(screen, slot))
                add(slot to if (option == null) name else "$name: ${option.lowercase()}")
            }
            if (!screen.slotStack(FancyAuctionHouseLogic.SEARCH).isEmpty) add(FancyAuctionHouseLogic.SEARCH to "search")
            if (screen.slotStack(FancyAuctionHouseLogic.RESET_FILTERS).`is`(Items.ANVIL)) add(FancyAuctionHouseLogic.RESET_FILTERS to "reset")
            if (!screen.slotStack(FancyAuctionHouseLogic.BACK).isEmpty) add(FancyAuctionHouseLogic.BACK to "back")
        }
        val bounds = FancyAuctionHouseLogic.footer(entries.map { font.width(it.second) + 10 }, screen.width, screen.height, MARGIN, GAP, CONTROL_HEIGHT)
        return entries.mapIndexed { index, (slot, label) ->
            val active = when (slot) {
                FancyAuctionHouseLogic.PREVIOUS_PAGE, FancyAuctionHouseLogic.NEXT_PAGE -> screen.slotStack(slot).`is`(Items.ARROW)
                null -> false
                else -> true
            }
            Control(slot, label, bounds[index], active)
        }
    }

    private fun pageLabel(screen: AbstractContainerScreen<*>): String {
        val page = listOf(FancyAuctionHouseLogic.NEXT_PAGE, FancyAuctionHouseLogic.PREVIOUS_PAGE)
            .filter { screen.slotStack(it).`is`(Items.ARROW) }
            .firstNotNullOfOrNull { FancyAuctionHouseLogic.page(lore(screen, it)) }
        return page?.let { "page ${it.current}/${it.total}" } ?: "pages"
    }

    override fun draw(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val font = Minecraft.getInstance().font
        val filter = FancyAuctionHouseLogic.searchFilter(lore(screen, FancyAuctionHouseLogic.SEARCH))
        ContainerOverlays.drawFrame(graphics, screen, screen.title.string, filter?.let { "filtered: $it" } ?: "click a listing to open it", mouseX, mouseY)
        val controls = controls(screen)
        val viewTop = TOP_BAR + GAP
        val viewBottom = (controls.first().bounds.y - GAP).coerceAtLeast(viewTop)
        val rendered = mutableListOf<RenderedSlot>()

        val tabStep = ((viewBottom - viewTop + GAP) / FancyAuctionHouseLogic.CATEGORY_SLOTS.size).coerceIn(0, TAB_SIZE + GAP)
        val tabHeight = (tabStep - GAP).coerceAtLeast(minOf(16, tabStep))
        for ((index, slot) in FancyAuctionHouseLogic.CATEGORY_SLOTS.withIndex()) {
            val stack = screen.slotStack(slot)
            if (stack.isEmpty) continue
            val y = viewTop + index * tabStep
            if (tabHeight < 16 || y + tabHeight > viewBottom) continue
            val selected = FancyAuctionHouseLogic.isSelectedCategory(lore(screen, slot))
            val inside = mouseX in MARGIN until MARGIN + TAB_SIZE && mouseY in y until y + tabHeight
            graphics.fill(MARGIN, y, MARGIN + TAB_SIZE, y + tabHeight, if (inside) UiTheme.hover else UiTheme.panel)
            graphics.outline(MARGIN, y, TAB_SIZE, tabHeight, if (selected) UiTheme.accent else UiTheme.outline)
            graphics.item(stack, MARGIN + 3, y + (tabHeight - 16) / 2)
            rendered += RenderedSlot(slot, ContainerPanelBounds(MARGIN, y, TAB_SIZE, tabHeight), identity(stack), stack.count)
        }

        val cards = cards(screen)
        val contentHeight = (cards.maxOfOrNull { it.y + CARD_HEIGHT } ?: viewTop) - viewTop
        scroll = scroll.coerceIn(0, (contentHeight - (viewBottom - viewTop)).coerceAtLeast(0))
        graphics.enableScissor(0, viewTop, screen.width, viewBottom)
        try {
            for (card in cards) {
                val y = card.y - scroll
                val bounds = FancyAuctionHouseLogic.clippedCard(card.x, y, CARD_WIDTH, CARD_HEIGHT, viewTop, viewBottom) ?: continue
                val stack = screen.slotStack(card.slot)
                drawCard(graphics, stack, card.x, y, bounds.contains(mouseX, mouseY), MarketOverlay.listingHighlight(screen, card.slot))
                rendered += RenderedSlot(card.slot, bounds, card.identity, stack.count)
            }
        } finally {
            graphics.disableScissor()
        }
        if (cards.isEmpty()) {
            val names = FancyAuctionHouseLogic.LISTING_SLOTS.mapNotNull { slot ->
                screen.slotStack(slot).takeUnless { it.isEmpty }?.let { parse(it).metadata.displayName }
            }
            val ready = FancyAuctionHouseLogic.FILTER_BUTTONS.all { !screen.slotStack(it).isEmpty }
            val message = FancyAuctionHouseLogic.emptyPageLabel(ready, names)
            graphics.centeredText(font, message, screen.width / 2, (viewTop + viewBottom) / 2, UiTheme.muted)
        }

        graphics.fill(0, viewBottom, screen.width, screen.height, UiTheme.panel)
        for (control in controls) {
            val (x, y, width, height) = control.bounds
            val inside = control.active && control.bounds.contains(mouseX, mouseY)
            if (control.slot != null) {
                graphics.fill(x, y, x + width, y + height, if (inside) UiTheme.hover else UiTheme.raised)
                if (control.active) {
                    val stack = screen.slotStack(control.slot)
                    rendered += RenderedSlot(control.slot, control.bounds, identity(stack), stack.count)
                }
            }
            val color = when {
                inside -> UiTheme.text
                control.active -> UiTheme.secondary
                else -> UiTheme.muted
            }
            graphics.text(font, font.plainSubstrByWidth(control.label, (width - 10).coerceAtLeast(0)), x + 5, y + (height - font.lineHeight) / 2 + 1, color, false)
        }
        frame = rendered
        hoveredStack(screen, mouseX, mouseY)?.let { graphics.setTooltipForNextFrame(font, it, mouseX, mouseY) }
    }

    private fun drawCard(
        graphics: GuiGraphicsExtractor, stack: ItemStack, x: Int, y: Int, hovered: Boolean, highlight: MarketOverlayLogic.Highlight?,
    ) {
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
        val tag = if (listing.bin) "bin" else "${listing.bids} bids"
        graphics.text(font, tag, x + CARD_WIDTH - 4 - font.width(tag), y + 12, if (listing.bin) HudText.GREEN else UiTheme.secondary, false)
        val badgeWidth = highlight?.let {
            val width = font.width(it.label)
            graphics.text(font, it.label, x + CARD_WIDTH - 4 - width, y + 21, it.color or 0xFF000000.toInt(), false)
            width + GAP
        } ?: 0
        FancyAuctionHouseLogic.timeLabel(listing.time)?.let {
            val color = if (listing.time is AuctionTime.Remaining) UiTheme.muted else HudText.RED
            graphics.text(font, font.plainSubstrByWidth(it, (textWidth - badgeWidth).coerceAtLeast(0)), textX, y + 21, color, false)
        }
    }

    private fun click(screen: AbstractContainerScreen<*>, click: OverlayClick) {
        if (ContainerOverlays.hitsVanillaButton(screen, click.x, click.y)) {
            target.dismiss(screen)
            return
        }
        val hit = FancyAuctionHouseLogic.hit(frame, click.x, click.y) ?: return
        if (matches(screen, hit)) ContainerOverlays.clickSlot(screen, hit.slot, click.button)
    }

    private fun matches(screen: AbstractContainerScreen<*>, hit: RenderedSlot): Boolean {
        val stack = screen.slotStack(hit.slot)
        return !stack.isEmpty && stack.count == hit.count && identity(stack) == hit.identity
    }

    override fun hoveredStack(screen: AbstractContainerScreen<*>, mouseX: Int, mouseY: Int): ItemStack? {
        if (!covers(screen)) return null
        val hit = FancyAuctionHouseLogic.hit(frame, mouseX, mouseY) ?: return null
        return screen.slotStack(hit.slot).takeIf { matches(screen, hit) }
    }

    override fun isDismissed(screen: AbstractContainerScreen<*>): Boolean =
        enabled && GsmMod.skyBlock.inSkyBlock && target.isDismissed(screen)

    override fun restore(screen: AbstractContainerScreen<*>) {
        frame = emptyList()
        target.restore(screen)
    }
}
