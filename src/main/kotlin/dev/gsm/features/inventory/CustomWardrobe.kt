package dev.gsm.features.inventory

import dev.gsm.GsmMod
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.UiTheme
import dev.gsm.ui.skija.roundedFill
import dev.gsm.util.ContainerOverlay
import dev.gsm.util.ContainerOverlays
import dev.gsm.util.ContainerPanelBounds
import dev.gsm.util.OverlayButton
import dev.gsm.util.OverlayClick
import dev.gsm.util.OverlayTarget
import dev.gsm.util.slotStack
import dev.gsm.util.stripFormatting
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import kotlin.math.abs

@GsmFeature
internal object CustomWardrobe : Feature(
    "custom_wardrobe", "Custom Wardrobe", "shows each wardrobe set on your character", Category.INVENTORY,
), ContainerOverlay {
    private const val EQUIPPED_TINT = .2f
    private const val LABEL_TOP = 4

    private enum class Nav(val slot: Int, val step: Int) {
        PREVIOUS(WardrobeLogic.PREVIOUS_PAGE_SLOT, -1),
        NEXT(WardrobeLogic.NEXT_PAGE_SLOT, 1),
    }

    private class WardrobeSet(val state: WardrobeSlotState, val button: ItemStack, val pieces: List<ItemStack>)

    private data class PageKey(val menu: WardrobeMenu, val page: Int)

    private class View(
        val menu: WardrobeMenu, val page: WardrobePage, val sets: List<WardrobeSet?>, val exits: List<WardrobeExit>, val layout: WardrobeLayout,
    )

    private val target = OverlayTarget()
    private val panes by lazy { Items.STAINED_GLASS_PANE.asList().toSet() }
    private val seenSets = WardrobeMemory<PageKey, WardrobeSet>()
    private val seenExits = WardrobeMemory<WardrobeMenu, Int>()
    private var filledContainer: Int? = null

    init {
        ContainerOverlays.register(this)
        GsmMod.events.subscribe<ServerDisconnectEvent> { forget() }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen is AbstractContainerScreen<*> && isWardrobe(screen)) bind(screen)
        }
    }

    override fun onDisable() = forget()

    private fun forget() {
        target.clear()
        seenSets.clear()
        seenExits.clear()
        filledContainer = null
    }

    override fun covers(screen: AbstractContainerScreen<*>): Boolean =
        enabled && GsmMod.skyBlock.inSkyBlock && target.shows(screen) && isWardrobe(screen)

    private fun isWardrobe(screen: AbstractContainerScreen<*>): Boolean =
        screen.menu is ChestMenu && WardrobeLogic.matchesTitle(screen.title.string)

    private fun bind(screen: AbstractContainerScreen<*>) {
        if (!enabled || !GsmMod.skyBlock.inSkyBlock) return
        target.bind(screen)
        ContainerOverlays.captureInput(screen, this, { click(screen, it) }) { vertical ->
            if (vertical != 0.0) turnPage(screen, if (vertical > 0) Nav.PREVIOUS else Nav.NEXT)
        }
    }

    private fun view(screen: AbstractContainerScreen<*>): View? {
        val title = screen.title.string
        val menu = WardrobeLogic.menu(title) ?: return null
        val page = CustomWardrobeLogic.page(title)
        val live = List(CustomWardrobeLogic.SLOTS_PER_PAGE) { index -> liveSet(screen, index) }
        val sets = seenSets.update(PageKey(menu, page.current), live)
        val container = screen.menu.containerId
        val firstFill = container != filledContainer && live.any { it != null }
        if (firstFill) filledContainer = container
        val exitSlots = seenExits.update(menu, WardrobeExit.entries.map { exitSlot(screen, it) }, replace = firstFill)
        val exits = WardrobeExit.entries.zip(exitSlots).mapNotNull { (exit, slot) -> exit.takeIf { slot != null } }
        val font = Minecraft.getInstance().font
        val header = WardrobeHeader(
            font.width(menu.title), font.width(pageLabel(page)), exits.map { exit -> font.width(exit.label) + 2 * CustomWardrobeLogic.BUTTON_PADDING },
        )
        val style = if (menu == WardrobeMenu.ARMOR) WardrobeStyle.MODEL else WardrobeStyle.ICONS
        return View(menu, page, sets, exits, CustomWardrobeLogic.layout(screen.width, screen.height, style, header))
    }

    private fun liveSet(screen: AbstractContainerScreen<*>, index: Int): WardrobeSet? {
        val slot = CustomWardrobeLogic.buttonSlot(index)
        val button = screen.slotStack(slot).takeUnless(ItemStack::isEmpty) ?: return null
        return WardrobeSet(CustomWardrobeLogic.state(screen, slot), button, CustomWardrobeLogic.pieceSlots(index).map { piece(screen, it) })
    }

    private fun piece(screen: AbstractContainerScreen<*>, slot: Int): ItemStack =
        screen.slotStack(slot).takeUnless { it.item in panes } ?: ItemStack.EMPTY

    private fun exitSlot(screen: AbstractContainerScreen<*>, exit: WardrobeExit): Int? =
        CustomWardrobeLogic.exitSlot(exit) { slot ->
            screen.slotStack(slot).takeUnless(ItemStack::isEmpty)?.let { stripFormatting(it.hoverName.string).trim() }
        }

    private fun pageLabel(page: WardrobePage): String = "Page ${page.current} of ${page.total}"

    override fun hoveredStack(screen: AbstractContainerScreen<*>, mouseX: Int, mouseY: Int): ItemStack? =
        view(screen)?.let { hoveredStack(screen, it, mouseX, mouseY) }

    private fun hoveredStack(screen: AbstractContainerScreen<*>, view: View, mouseX: Int, mouseY: Int): ItemStack? {
        val card = view.layout.cards.firstOrNull { it.bounds.contains(mouseX, mouseY) }
        if (card != null) {
            val set = view.sets[card.index] ?: return null
            val piece = set.pieces.getOrNull(card.pieces.indexOfFirst { it.contains(mouseX, mouseY) })
            return listOfNotNull(piece, set.button).firstOrNull { !it.isEmpty }
        }
        val slot = navAt(view, mouseX, mouseY)?.slot?.takeIf { CustomWardrobeLogic.isPageButton(screen, it) }
            ?: exitAt(view, mouseX, mouseY)?.let { exitSlot(screen, it) }
        return slot?.let(screen::slotStack)
    }

    private fun navAt(view: View, x: Int, y: Int): Nav? = Nav.entries.firstOrNull { navBounds(view, it).contains(x, y) }

    private fun exitAt(view: View, x: Int, y: Int): WardrobeExit? =
        view.exits.getOrNull(view.layout.exits.indexOfFirst { it.contains(x, y) })

    private fun navBounds(view: View, nav: Nav): ContainerPanelBounds = if (nav == Nav.PREVIOUS) view.layout.previous else view.layout.next

    override fun draw(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val font = Minecraft.getInstance().font
        val view = view(screen) ?: return
        val layout = view.layout
        ContainerOverlays.drawBackdrop(graphics, screen)
        val panel = layout.panel
        RoundedBoxes.outlined(graphics, panel.x, panel.y, panel.x + panel.width, panel.y + panel.height, UiTheme.panel, UiTheme.outline)
        graphics.text(font, view.menu.title, layout.title.x, textY(layout.title), UiTheme.text, false)
        val open = Nav.entries.filter { view.page.current + it.step in 1..view.page.total || CustomWardrobeLogic.isPageButton(screen, it.slot) }
        if (open.isNotEmpty()) {
            graphics.text(font, pageLabel(view.page), layout.page.x, textY(layout.page), UiTheme.secondary, false)
            Nav.entries.forEach { drawNav(graphics, it, navBounds(view, it), it in open, mouseX, mouseY) }
        }
        view.exits.zip(layout.exits).forEach { (exit, bounds) ->
            val hovered = bounds.contains(mouseX, mouseY)
            drawButton(graphics, bounds, hovered)
            graphics.text(
                font, exit.label, bounds.x + CustomWardrobeLogic.BUTTON_PADDING, textY(bounds), if (hovered) UiTheme.text else UiTheme.secondary, false,
            )
        }
        if (view.sets.all { it == null }) {
            val top = layout.cards.first().bounds.y
            val bottom = layout.cards.last().bounds.let { it.y + it.height }
            val area = ContainerPanelBounds(panel.x, top, panel.width, bottom - top)
            centered(graphics, "Loading sets", area, textY(area), UiTheme.muted)
        }
        for (card in layout.cards) {
            view.sets[card.index]?.let { drawCard(graphics, view, card, it, mouseX, mouseY) }
        }
        hoveredStack(screen, view, mouseX, mouseY)?.let { graphics.setTooltipForNextFrame(font, it, mouseX, mouseY) }
    }

    private fun textY(bounds: ContainerPanelBounds): Int = bounds.y + (bounds.height - Minecraft.getInstance().font.lineHeight) / 2 + 1

    private fun drawButton(graphics: GuiGraphicsExtractor, bounds: ContainerPanelBounds, hovered: Boolean) = graphics.roundedFill(
        bounds.x, bounds.y, bounds.x + bounds.width, bounds.y + bounds.height,
        if (hovered) UiTheme.pressed else UiTheme.hover, RoundedBoxes.CONTROL_RADIUS,
    )

    private fun drawNav(graphics: GuiGraphicsExtractor, nav: Nav, bounds: ContainerPanelBounds, available: Boolean, mouseX: Int, mouseY: Int) {
        val hovered = available && bounds.contains(mouseX, mouseY)
        if (available) drawButton(graphics, bounds, hovered)
        val color = if (!available) UiTheme.edge else if (hovered) UiTheme.text else UiTheme.secondary
        val center = bounds.x + bounds.width / 2
        val middle = bounds.y + bounds.height / 2
        for (row in -3..3) {
            val x = center + nav.step * (2 - abs(row)) - (nav.step + 1) / 2
            graphics.fill(x, middle + row, x + 1, middle + row + 1, color)
        }
    }

    private fun drawCard(graphics: GuiGraphicsExtractor, view: View, card: WardrobeCard, set: WardrobeSet, mouseX: Int, mouseY: Int) {
        val bounds = card.bounds
        val equipped = set.state == WardrobeSlotState.EQUIPPED
        val usable = CustomWardrobeLogic.clickable(set.state)
        val hovered = usable && bounds.contains(mouseX, mouseY)
        val surface = when {
            hovered -> UiTheme.pressed
            usable -> UiTheme.raised
            else -> UiTheme.panel
        }
        RoundedBoxes.outlined(
            graphics, bounds.x, bounds.y, bounds.x + bounds.width, bounds.y + bounds.height,
            if (equipped) UiTheme.blend(surface, UiTheme.accent, EQUIPPED_TINT) else surface,
            when {
                equipped -> UiTheme.accent
                hovered -> UiTheme.edge
                usable -> UiTheme.outline
                else -> UiTheme.divider
            },
        )
        val number = CustomWardrobeLogic.slotNumber(view.page, card.index).toString()
        val label = if (equipped) "$number Worn" else number
        centered(graphics, label, bounds, bounds.y + LABEL_TOP, if (equipped || hovered) UiTheme.text else if (usable) UiTheme.secondary else UiTheme.muted)
        if (!usable) {
            centered(graphics, if (set.state == WardrobeSlotState.LOCKED) "Locked" else "Empty", bounds, textY(bounds), UiTheme.muted)
        } else if (view.menu == WardrobeMenu.ARMOR) {
            val player = Minecraft.getInstance().player ?: return
            CustomWardrobeModel.draw(graphics, player, set.pieces, card.body, mouseX, mouseY)
        } else {
            set.pieces.zip(card.pieces).forEach { (piece, box) -> drawPiece(graphics, piece, box) }
        }
    }

    private fun centered(graphics: GuiGraphicsExtractor, label: String, bounds: ContainerPanelBounds, y: Int, color: Int) {
        val font = Minecraft.getInstance().font
        graphics.text(font, label, bounds.x + (bounds.width - font.width(label) + 1) / 2, y, color, false)
    }

    private fun drawPiece(graphics: GuiGraphicsExtractor, piece: ItemStack, box: ContainerPanelBounds) {
        if (piece.isEmpty) return
        val pose = graphics.pose()
        val scale = box.width / CustomWardrobeLogic.SMALL_ICON.toFloat()
        pose.pushMatrix()
        try {
            pose.translate(box.x.toFloat(), box.y.toFloat())
            pose.scale(scale, scale)
            graphics.item(piece, 0, 0)
        } finally {
            pose.popMatrix()
        }
    }

    private fun click(screen: AbstractContainerScreen<*>, click: OverlayClick) {
        if (click.button != OverlayButton.LEFT || !screen.menu.carried.isEmpty) return
        val view = view(screen) ?: return
        val card = view.layout.cards.firstOrNull { it.bounds.contains(click.x, click.y) }
        if (card != null) {
            val slot = CustomWardrobeLogic.buttonSlot(card.index)
            if (CustomWardrobeLogic.clickable(CustomWardrobeLogic.state(screen, slot))) ContainerOverlays.clickSlot(screen, slot, OverlayButton.LEFT)
            return
        }
        val nav = navAt(view, click.x, click.y)
        if (nav != null) {
            turnPage(screen, nav)
            return
        }
        val exit = exitAt(view, click.x, click.y)?.let { exitSlot(screen, it) } ?: return
        ContainerOverlays.clickSlot(screen, exit, OverlayButton.LEFT)
    }

    private fun turnPage(screen: AbstractContainerScreen<*>, nav: Nav) {
        if (!CustomWardrobeLogic.isPageButton(screen, nav.slot) || !screen.menu.carried.isEmpty) return
        ContainerOverlays.clickSlot(screen, nav.slot, OverlayButton.LEFT)
    }
}
