package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.features.overlay.ContainerOverlay
import dev.gsm.features.overlay.ContainerOverlays
import dev.gsm.features.overlay.OverlayButton
import dev.gsm.features.overlay.OverlayClick
import dev.gsm.features.overlay.OverlayTarget
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.slotStack
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items

@GsmFeature
internal object CustomWardrobe : Feature(
    "custom_wardrobe", "Custom Wardrobe", "shows wardrobe sets as cards", Category.GENERAL,
), ContainerOverlay {
    private const val NAV_SIZE = 16
    private const val NAV_GAP = 6
    private val equippedColor = 0xFF5BC26A.toInt()

    private enum class Nav(val slot: Int, val glyph: String) {
        PREVIOUS(WardrobeLogic.PREVIOUS_PAGE_SLOT, "<"),
        NEXT(WardrobeLogic.NEXT_PAGE_SLOT, ">"),
    }

    private class NavButton(val nav: Nav, val x: Int, val y: Int) {
        fun contains(px: Int, py: Int): Boolean = px in x until x + NAV_SIZE && py in y until y + NAV_SIZE
    }

    private val target = OverlayTarget()
    private val panes by lazy { Items.STAINED_GLASS_PANE.asList().toSet() }

    init {
        ContainerOverlays.register(this)
        GsmMod.events.subscribe<ServerDisconnectEvent> { target.clear() }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen is AbstractContainerScreen<*> && isWardrobe(screen)) bind(screen)
        }
    }

    override fun onDisable() = target.clear()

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

    override fun isDismissed(screen: AbstractContainerScreen<*>) = enabled && target.isDismissed(screen)

    override fun restore(screen: AbstractContainerScreen<*>) = target.restore(screen)

    override fun hoveredStack(screen: AbstractContainerScreen<*>, mouseX: Int, mouseY: Int): ItemStack? {
        val cards = CustomWardrobeLogic.layout(screen.width, top())
        val card = cards.firstOrNull { it.contains(mouseX, mouseY) }
        if (card != null) {
            val left = card.x + (card.width - CustomWardrobeLogic.PIECE_SIZE) / 2
            val y = mouseY - card.y - CustomWardrobeLogic.CARD_HEADER
            if (mouseX in left until left + CustomWardrobeLogic.PIECE_SIZE && y in 0 until CustomWardrobeLogic.PIECES * CustomWardrobeLogic.PIECE_SIZE) {
                val slot = CustomWardrobeLogic.pieceSlots(card.index)[y / CustomWardrobeLogic.PIECE_SIZE]
                piece(screen, slot).takeUnless(ItemStack::isEmpty)?.let { return it }
            }
            return screen.slotStack(CustomWardrobeLogic.buttonSlot(card.index)).takeUnless(ItemStack::isEmpty)
        }
        return navButtons(screen, cards).firstOrNull { it.contains(mouseX, mouseY) }?.let { screen.slotStack(it.nav.slot) }
    }

    private fun piece(screen: AbstractContainerScreen<*>, slot: Int): ItemStack =
        screen.slotStack(slot).takeUnless { it.isEmpty || isPane(it) } ?: ItemStack.EMPTY

    private fun isPane(stack: ItemStack): Boolean = stack.item in panes

    private fun top(): Int = ContainerOverlays.TOP_BAR + 8

    private fun navButtons(screen: AbstractContainerScreen<*>, cards: List<WardrobeCard>): List<NavButton> {
        val y = (cards.maxOfOrNull { it.y + it.height } ?: top()) + NAV_GAP
        val center = screen.width / 2
        return Nav.entries.filter { CustomWardrobeLogic.isPageButton(screen, it.slot) }.map { nav ->
            val x = if (nav == Nav.PREVIOUS) center - NAV_SIZE - 30 else center + 30
            NavButton(nav, x, y)
        }
    }

    override fun draw(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val font = Minecraft.getInstance().font
        ContainerOverlays.drawFrame(graphics, screen, screen.title.string, "click a set to equip", mouseX, mouseY)
        val page = CustomWardrobeLogic.page(screen.title.string)
        val cards = CustomWardrobeLogic.layout(screen.width, top())
        for (card in cards) {
            val state = CustomWardrobeLogic.state(screen, CustomWardrobeLogic.buttonSlot(card.index))
            val hovered = card.contains(mouseX, mouseY) && CustomWardrobeLogic.clickable(state)
            val border = when (state) {
                WardrobeSlotState.EQUIPPED -> equippedColor
                WardrobeSlotState.LOCKED -> UiTheme.error
                else -> if (hovered) UiTheme.accent else UiTheme.outline
            }
            graphics.fill(card.x, card.y, card.x + card.width, card.y + card.height, if (hovered) UiTheme.hover else UiTheme.raised)
            graphics.outline(card.x, card.y, card.width, card.height, border)
            val label = CustomWardrobeLogic.slotNumber(page, card.index).toString()
            graphics.text(font, label, card.x + (card.width - font.width(label)) / 2, card.y + 2, UiTheme.secondary, false)
            val pieceX = card.x + (card.width - CustomWardrobeLogic.PIECE_SIZE) / 2
            CustomWardrobeLogic.pieceSlots(card.index).forEachIndexed { row, slot ->
                val pieceY = card.y + CustomWardrobeLogic.CARD_HEADER + row * CustomWardrobeLogic.PIECE_SIZE
                graphics.fill(pieceX, pieceY, pieceX + CustomWardrobeLogic.PIECE_SIZE - 1, pieceY + CustomWardrobeLogic.PIECE_SIZE - 1, UiTheme.input)
                val stack = piece(screen, slot)
                if (stack.isEmpty) return@forEachIndexed
                graphics.item(stack, pieceX + 1, pieceY + 1)
            }
            if (state == WardrobeSlotState.LOCKED || state == WardrobeSlotState.EMPTY) {
                val text = if (state == WardrobeSlotState.LOCKED) "locked" else "empty"
                graphics.text(font, text, card.x + (card.width - font.width(text)) / 2, card.y + card.height / 2, UiTheme.muted, false)
            }
        }
        val nav = navButtons(screen, cards)
        for (button in nav) {
            val hovered = button.contains(mouseX, mouseY)
            graphics.fill(button.x, button.y, button.x + NAV_SIZE, button.y + NAV_SIZE, if (hovered) UiTheme.hover else UiTheme.raised)
            graphics.text(font, button.nav.glyph, button.x + (NAV_SIZE - font.width(button.nav.glyph)) / 2, button.y + 4,
                if (hovered) UiTheme.text else UiTheme.secondary, false)
        }
        if (page.total > 1) {
            val label = "${page.current}/${page.total}"
            val y = nav.firstOrNull()?.y?.plus(4) ?: ((cards.maxOfOrNull { it.y + it.height } ?: top()) + NAV_GAP + 4)
            graphics.text(font, label, (screen.width - font.width(label)) / 2, y, UiTheme.muted, false)
        }
        hoveredStack(screen, mouseX, mouseY)?.let { graphics.setTooltipForNextFrame(font, it, mouseX, mouseY) }
    }

    private fun click(screen: AbstractContainerScreen<*>, click: OverlayClick) {
        if (ContainerOverlays.hitsVanillaButton(screen, click.x, click.y)) {
            target.dismiss(screen)
            return
        }
        if (click.button != OverlayButton.LEFT || !screen.menu.carried.isEmpty) return
        val cards = CustomWardrobeLogic.layout(screen.width, top())
        navButtons(screen, cards).firstOrNull { it.contains(click.x, click.y) }?.let {
            turnPage(screen, it.nav)
            return
        }
        val card = cards.firstOrNull { it.contains(click.x, click.y) } ?: return
        if (!CustomWardrobeLogic.clickable(CustomWardrobeLogic.state(screen, CustomWardrobeLogic.buttonSlot(card.index)))) return
        ContainerOverlays.clickSlot(screen, CustomWardrobeLogic.buttonSlot(card.index), OverlayButton.LEFT)
    }

    private fun turnPage(screen: AbstractContainerScreen<*>, nav: Nav) {
        if (!CustomWardrobeLogic.isPageButton(screen, nav.slot) || !screen.menu.carried.isEmpty) return
        ContainerOverlays.clickSlot(screen, nav.slot, OverlayButton.LEFT)
    }
}
