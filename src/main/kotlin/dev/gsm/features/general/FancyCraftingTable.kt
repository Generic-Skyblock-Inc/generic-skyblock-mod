package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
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
import net.minecraft.world.inventory.AbstractContainerMenu
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items

@GsmFeature
internal object FancyCraftingTable : Feature(
    "fancy_crafting_table", "Fancy Crafting Table", "cleaner layout for the craft item menu", Category.GENERAL,
), ContainerOverlay {
    private const val CELL = 18
    private const val RESULT_SIZE = 26
    private const val PADDING = 8
    private const val PANEL_WIDTH = 9 * CELL + 2 * PADDING
    private const val LABEL_HEIGHT = 12
    private const val HOTBAR_GAP = 4
    private const val INVENTORY_ROWS = 3
    private const val HOVER_TINT = 0x50FFFFFF

    private enum class Role { GRID, RESULT, QUICK_CRAFT, MENU_BUTTON, RECIPE_BOOK, INVENTORY }

    private data class PlacedSlot(val slot: Int, val x: Int, val y: Int, val size: Int, val role: Role) {
        fun contains(px: Int, py: Int) = px in x until x + size && py in y until y + size
    }

    private class Layout(val x: Int, val y: Int, val height: Int, val inventoryLabelY: Int, val arrowX: Int, val arrowY: Int, val slots: List<PlacedSlot>)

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

    override fun onDisable() = target.clear()

    override fun covers(screen: AbstractContainerScreen<*>): Boolean =
        enabled && GsmMod.skyBlock.inSkyBlock && GsmMod.skyBlock.island != SkyBlockIsland.RIFT && target.shows(screen) &&
            isCraftingMenu(screen)

    private fun isCraftingMenu(screen: AbstractContainerScreen<*>): Boolean {
        val menu = screen.menu as? ChestMenu ?: return false
        return FancyCraftingTableLogic.isCraftingMenu(screen.title.string, menu.rowCount)
    }

    private fun bind(screen: AbstractContainerScreen<*>) {
        if (!enabled || !GsmMod.skyBlock.inSkyBlock) return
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

    override fun isDismissed(screen: AbstractContainerScreen<*>) = enabled && target.isDismissed(screen)

    override fun restore(screen: AbstractContainerScreen<*>) = target.restore(screen)

    private fun placedAt(screen: AbstractContainerScreen<*>, x: Int, y: Int) = layout(screen).slots.firstOrNull { it.contains(x, y) }

    override fun hoveredStack(screen: AbstractContainerScreen<*>, mouseX: Int, mouseY: Int) =
        placedAt(screen, mouseX, mouseY)?.let { screen.slotStack(it.slot) }?.takeUnless(ItemStack::isEmpty)

    private fun layout(screen: AbstractContainerScreen<*>): Layout {
        val chestSize = (screen.menu as ChestMenu).rowCount * 9
        val names = (0 until chestSize).map { slot -> screen.slotStack(slot).takeUnless(ItemStack::isEmpty)?.hoverName?.string }
        val buttons = FancyCraftingTableLogic.menuButtonSlots(names)
        val buttonRows = (buttons.size + 8) / 9
        val craftHeight = LABEL_HEIGHT + 3 * CELL + PADDING
        val buttonsHeight = buttonRows * CELL + if (buttonRows > 0) PADDING else 0
        val inventoryHeight = LABEL_HEIGHT + INVENTORY_ROWS * CELL + HOTBAR_GAP + CELL
        val height = PADDING + craftHeight + buttonsHeight + inventoryHeight + PADDING
        val x = (screen.width - PANEL_WIDTH) / 2
        val y = (ContainerOverlays.TOP_BAR + (screen.height - ContainerOverlays.TOP_BAR - height) / 2).coerceAtLeast(ContainerOverlays.TOP_BAR + 4)

        val gridX = x + PADDING + CELL
        val gridY = y + PADDING + LABEL_HEIGHT
        val arrowX = gridX + 3 * CELL + 6
        val resultX = arrowX + 18
        val resultY = gridY + (3 * CELL - RESULT_SIZE) / 2
        val quickX = x + PANEL_WIDTH - PADDING - CELL
        val buttonsY = gridY + 3 * CELL + PADDING
        val inventoryLabelY = buttonsY + buttonsHeight
        val inventoryY = inventoryLabelY + LABEL_HEIGHT

        val slots = buildList {
            FancyCraftingTableLogic.GRID_SLOTS.forEachIndexed { index, slot ->
                add(PlacedSlot(slot, gridX + index % 3 * CELL, gridY + index / 3 * CELL, CELL, Role.GRID))
            }
            add(PlacedSlot(FancyCraftingTableLogic.RESULT_SLOT, resultX, resultY, RESULT_SIZE, Role.RESULT))
            FancyCraftingTableLogic.QUICK_CRAFT_SLOTS.forEachIndexed { index, slot ->
                add(PlacedSlot(slot, quickX, gridY + index * CELL, CELL, Role.QUICK_CRAFT))
            }
            buttons.forEachIndexed { index, slot ->
                val role = if (FancyCraftingTableLogic.isRecipeBook(names[slot].orEmpty())) Role.RECIPE_BOOK else Role.MENU_BUTTON
                add(PlacedSlot(slot, x + PADDING + index % 9 * CELL, buttonsY + index / 9 * CELL, CELL, role))
            }
            for (index in 0 until INVENTORY_ROWS * 9) {
                add(PlacedSlot(chestSize + index, x + PADDING + index % 9 * CELL, inventoryY + index / 9 * CELL, CELL, Role.INVENTORY))
            }
            val hotbarY = inventoryY + INVENTORY_ROWS * CELL + HOTBAR_GAP
            for (index in 0 until 9) {
                add(PlacedSlot(chestSize + INVENTORY_ROWS * 9 + index, x + PADDING + index * CELL, hotbarY, CELL, Role.INVENTORY))
            }
        }
        return Layout(x, y, height, inventoryLabelY, arrowX, gridY + 3 * CELL / 2 - 4, slots)
    }

    override fun draw(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val font = Minecraft.getInstance().font
        ContainerOverlays.drawFrame(graphics, screen, "craft item", "shift click to move stacks", mouseX, mouseY)
        val layout = layout(screen)
        graphics.fill(layout.x, layout.y, layout.x + PANEL_WIDTH, layout.y + layout.height, UiTheme.panel)
        graphics.outline(layout.x, layout.y, PANEL_WIDTH, layout.height, UiTheme.outline)
        graphics.text(font, "crafting", layout.x + PADDING, layout.y + PADDING, UiTheme.secondary, false)
        val quickLabel = "quick"
        graphics.text(font, quickLabel, layout.x + PANEL_WIDTH - PADDING - font.width(quickLabel), layout.y + PADDING, UiTheme.muted, false)
        graphics.text(font, ">", layout.arrowX, layout.arrowY, UiTheme.muted, false)
        graphics.text(font, "inventory", layout.x + PADDING, layout.inventoryLabelY, UiTheme.secondary, false)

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
        if (ContainerOverlays.hitsVanillaButton(screen, click.x, click.y)) {
            target.dismiss(screen)
            return
        }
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
