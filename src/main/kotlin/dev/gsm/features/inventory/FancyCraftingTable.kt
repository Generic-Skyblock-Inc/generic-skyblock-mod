package dev.gsm.features.inventory

import dev.gsm.GsmMod
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ContainerOverlay
import dev.gsm.util.ContainerOverlays
import dev.gsm.util.ContainerPanelBounds
import dev.gsm.util.OverlayButton
import dev.gsm.util.OverlayClick
import dev.gsm.util.OverlayTarget
import dev.gsm.util.containerBounds
import dev.gsm.util.slotStack
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.inventory.AbstractContainerMenu
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items

@GsmFeature
internal object FancyCraftingTable : Feature(
    "fancy_crafting_table", "Fancy Crafting Table", "cleaner layout for the craft item menu", Category.INVENTORY,
), ContainerOverlay {
    private const val CELL = 18
    private const val RESULT_SIZE = 26
    private const val LABEL_X = 8
    private const val TITLE_Y = 6
    private const val INVENTORY_LABEL_FROM_BOTTOM = 94
    private const val HOVER_TINT = 0x50FFFFFF
    private const val ARROW = ">"

    private enum class Role { GRID, RESULT, QUICK_CRAFT, MENU_BUTTON, RECIPE_BOOK, INVENTORY }

    private data class PlacedSlot(val slot: Int, val x: Int, val y: Int, val size: Int, val role: Role) {
        fun contains(px: Int, py: Int) = px in x until x + size && py in y until y + size
    }

    private class Layout(val panel: ContainerPanelBounds, val arrowX: Int, val arrowY: Int, val slots: List<PlacedSlot>)

    private val target = OverlayTarget()
    private var distribution: CraftDistribution? = null
    private var held: ItemStack? = null

    init {
        ContainerOverlays.register(this)
        GsmMod.events.subscribe<ServerDisconnectEvent> { target.clear() }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen is AbstractContainerScreen<*> && isCraftingMenu(screen)) bind(screen)
        }
    }

    override fun onDisable() {
        target.clear()
        distribution = null
        held = null
    }

    override fun covers(screen: AbstractContainerScreen<*>): Boolean =
        enabled && GsmMod.skyBlock.inSkyBlock && GsmMod.skyBlock.island != SkyBlockIsland.RIFT && target.shows(screen) &&
            isCraftingMenu(screen)

    private fun isCraftingMenu(screen: AbstractContainerScreen<*>): Boolean {
        val menu = screen.menu as? ChestMenu ?: return false
        return FancyCraftingTableLogic.isCraftingMenu(screen.title.string, menu.rowCount)
    }

    private fun bind(screen: AbstractContainerScreen<*>) {
        if (!enabled || !GsmMod.skyBlock.inSkyBlock || GsmMod.skyBlock.island == SkyBlockIsland.RIFT) return
        target.bind(screen)
        distribution = null
        held = null
        ContainerOverlays.captureInput(screen, this, { click(screen, it) }, {}, { drag ->
            val gesture = distribution
            if (gesture?.button == drag.button.containerButton) {
                visit(screen, gesture, drag.x, drag.y)
            }
        }, { release ->
            val gesture = distribution
            if (gesture?.button == release.button.containerButton) {
                if (covers(screen) && held?.let { ItemStack.matches(it, screen.menu.carried) } == true) {
                    visit(screen, gesture, release.x, release.y)
                    gesture.finish({ accepts(screen, it) }, { ContainerOverlays.clickSlot(screen, it, release.button) }) { slots ->
                        distribute(screen, release.button, slots)
                    }
                }
                distribution = null
                held = null
            }
        })
    }

    private fun visit(screen: AbstractContainerScreen<*>, gesture: CraftDistribution, x: Int, y: Int) {
        val placed = placedAt(screen, x, y) ?: return
        if (placed.role in distributionRoles && accepts(screen, placed.slot)) gesture.visit(placed.slot, screen.menu.carried.count)
    }

    private val distributionRoles = setOf(Role.GRID, Role.INVENTORY)

    private fun accepts(screen: AbstractContainerScreen<*>, index: Int): Boolean {
        val slot = screen.menu.slots[index]
        val carried = screen.menu.carried
        return slot.isActive && !carried.isEmpty && slot.mayPlace(carried) && screen.menu.canDragTo(slot) &&
            AbstractContainerMenu.canItemQuickReplace(slot, carried, true) && slot.item.count < slot.getMaxStackSize(carried)
    }

    private fun distribute(screen: AbstractContainerScreen<*>, button: OverlayButton, slots: List<Int>) {
        val client = Minecraft.getInstance()
        val player = client.player ?: return
        val gameMode = client.gameMode ?: return
        fun send(slot: Int, header: Int) {
            val mask = AbstractContainerMenu.getQuickcraftMask(header, button.containerButton)
            gameMode.handleContainerInput(screen.menu.containerId, slot, mask, ContainerInput.QUICK_CRAFT, player)
        }
        send(AbstractContainerMenu.SLOT_CLICKED_OUTSIDE, AbstractContainerMenu.QUICKCRAFT_HEADER_START)
        slots.forEach { send(it, AbstractContainerMenu.QUICKCRAFT_HEADER_CONTINUE) }
        send(AbstractContainerMenu.SLOT_CLICKED_OUTSIDE, AbstractContainerMenu.QUICKCRAFT_HEADER_END)
    }

    private fun placedAt(screen: AbstractContainerScreen<*>, x: Int, y: Int) = layout(screen).slots.firstOrNull { it.contains(x, y) }

    override fun hoveredStack(screen: AbstractContainerScreen<*>, mouseX: Int, mouseY: Int) =
        placedAt(screen, mouseX, mouseY)?.let { screen.slotStack(it.slot) }?.takeUnless(ItemStack::isEmpty)

    private fun layout(screen: AbstractContainerScreen<*>): Layout {
        val panel = containerBounds(screen)
        val chestSize = (screen.menu as ChestMenu).rowCount * 9
        val names = (0 until chestSize).map { slot -> screen.slotStack(slot).takeUnless(ItemStack::isEmpty)?.hoverName?.string }
        fun place(slot: Int, role: Role, size: Int = CELL): PlacedSlot {
            val vanilla = screen.menu.slots[slot]
            val inset = 1 + (size - CELL) / 2
            return PlacedSlot(slot, panel.x + vanilla.x - inset, panel.y + vanilla.y - inset, size, role)
        }
        val slots = buildList {
            FancyCraftingTableLogic.GRID_SLOTS.forEach { add(place(it, Role.GRID)) }
            add(place(FancyCraftingTableLogic.RESULT_SLOT, Role.RESULT, RESULT_SIZE))
            FancyCraftingTableLogic.QUICK_CRAFT_SLOTS.forEach { add(place(it, Role.QUICK_CRAFT)) }
            FancyCraftingTableLogic.menuButtonSlots(names).forEach { slot ->
                add(place(slot, if (FancyCraftingTableLogic.isRecipeBook(names[slot].orEmpty())) Role.RECIPE_BOOK else Role.MENU_BUTTON))
            }
            for (slot in chestSize until screen.menu.slots.size) add(place(slot, Role.INVENTORY))
        }
        val grid = slots.filter { it.role == Role.GRID }
        val result = slots.first { it.role == Role.RESULT }
        val gridRight = grid.maxOf { it.x + it.size }
        val font = Minecraft.getInstance().font
        val arrowX = (gridRight + result.x - font.width(ARROW)) / 2
        val arrowY = result.y + (result.size - font.lineHeight) / 2 + 1
        return Layout(panel, arrowX, arrowY, slots)
    }

    override fun draw(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val font = Minecraft.getInstance().font
        ContainerOverlays.drawBackdrop(graphics, screen)
        val layout = layout(screen)
        val panel = layout.panel
        RoundedBoxes.outlined(graphics, panel.x, panel.y, panel.x + panel.width, panel.y + panel.height, UiTheme.panel, UiTheme.outline)
        graphics.text(font, "crafting", panel.x + LABEL_X, panel.y + TITLE_Y, UiTheme.secondary, false)
        val quickLabel = "quick"
        graphics.text(font, quickLabel, panel.x + panel.width - LABEL_X - font.width(quickLabel), panel.y + TITLE_Y, UiTheme.muted, false)
        graphics.text(font, ARROW, layout.arrowX, layout.arrowY, UiTheme.muted, false)
        graphics.text(font, "inventory", panel.x + LABEL_X, panel.y + panel.height - INVENTORY_LABEL_FROM_BOTTOM, UiTheme.secondary, false)

        val carried = screen.menu.carried
        var hovered: ItemStack? = null
        for (placed in layout.slots) {
            val stack = screen.slotStack(placed.slot)
            val inside = placed.contains(mouseX, mouseY)
            drawSlot(graphics, placed, stack, inside)
            if (inside && !stack.isEmpty) hovered = stack
        }
        if (!carried.isEmpty) {
            graphics.nextStratum()
            graphics.item(carried, mouseX - 8, mouseY - 8)
            graphics.itemDecorations(font, carried, mouseX - 8, mouseY - 8)
        } else {
            hovered?.let { graphics.setTooltipForNextFrame(font, it, mouseX, mouseY) }
        }
    }

    private fun drawSlot(graphics: GuiGraphicsExtractor, placed: PlacedSlot, stack: ItemStack, hovered: Boolean) {
        val font = Minecraft.getInstance().font
        val disabled = unavailable(placed, stack)
        val border = if (disabled) UiTheme.muted else when (placed.role) {
            Role.RESULT, Role.RECIPE_BOOK -> UiTheme.accent
            else -> UiTheme.divider
        }
        graphics.fill(placed.x, placed.y, placed.x + placed.size, placed.y + placed.size, UiTheme.input)
        graphics.outline(placed.x, placed.y, placed.size, placed.size, border)
        val offset = (placed.size - 16) / 2
        if (!stack.isEmpty) {
            graphics.item(stack, placed.x + offset, placed.y + offset)
            graphics.itemDecorations(font, stack, placed.x + offset, placed.y + offset)
        }
        val tint = when {
            disabled -> 0x80000000.toInt()
            hovered || distribution?.slots?.contains(placed.slot) == true -> HOVER_TINT
            else -> return
        }
        graphics.fill(placed.x + 1, placed.y + 1, placed.x + placed.size - 1, placed.y + placed.size - 1, tint)
    }

    private fun unavailable(placed: PlacedSlot, stack: ItemStack): Boolean =
        (placed.role == Role.RESULT || placed.role == Role.QUICK_CRAFT) &&
            FancyCraftingTableLogic.unavailable(placed.slot, stack.isEmpty, stack.`is`(Items.BARRIER), stack.hoverName.string)

    private fun click(screen: AbstractContainerScreen<*>, click: OverlayClick) {
        if (distribution != null) return
        val placed = placedAt(screen, click.x, click.y) ?: return
        if (unavailable(placed, screen.slotStack(placed.slot))) return
        if (!click.shift && placed.role in distributionRoles && accepts(screen, placed.slot)) {
            distribution = CraftDistribution(click.button.containerButton, placed.slot)
            held = screen.menu.carried.copy()
            return
        }
        val input = if (click.shift && placed.role != Role.MENU_BUTTON && placed.role != Role.RECIPE_BOOK) {
            ContainerInput.QUICK_MOVE
        } else {
            ContainerInput.PICKUP
        }
        ContainerOverlays.clickSlot(screen, placed.slot, click.button, input)
    }
}
