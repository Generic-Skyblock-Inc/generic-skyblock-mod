package dev.gsm.features.hud

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.inventory.ItemRarity
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudRect
import dev.gsm.ui.hud.HudSize
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.util.ColorUtil
import dev.gsm.util.InputUtil
import dev.gsm.util.drawFittedSlotBadge
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items

@GsmFeature
internal object InventoryHud : Feature(
    "inventory_hud", "Inventory HUD", "shows your inventory on screen", Category.HUD,
) {
    private val display = group("HUD") { hud("hud", "Inventory", HudBounds(x = 8f, y = -8f, anchor = HudAnchor.BOTTOM_LEFT)) }
    private val showHotbar = group("Sections") { toggle("show_hotbar", "Include Hotbar") }
    private val showArmor = group("Sections") { toggle("show_armor", "Show Armor and Offhand", true) }
    private val showArrows = group("Sections") { toggle("show_arrows", "Show Arrow Count", true) }
    private val showFreeSlots = group("Sections") { toggle("show_free_slots", "Show Free Slots") }
    private val animateNewItems = group("Style") {
        toggle("animate_new_items", "Animate New Items", true).describedAs("items pop when they land in your inventory")
    }
    private val vertical = group("Style") { toggle("vertical", "Vertical Layout") }
    private val mini = group("Style") { toggle("mini", "Compact Slots") }
    private val slotNumbers = group("Style") { toggle("slot_numbers", "Slot Numbers") }
    private val showRarity = group("Style") { toggle("show_rarity", "Item Rarity Tint", true) }
    private val backgroundAlpha = group("Style") { slider("background_alpha", "Background Opacity", 0.55, 0.0..0.95) }
    private val showBorder = group("Style") { toggle("show_border", "Border", true) }
    private val hideInMenus = group("Visibility") { toggle("hide_in_menus", "Hide in Inventories and Chests", true) }
    private val hideInF3 = group("Visibility") { toggle("hide_f3", "Hide When F3 Is Open") }
    private val toggleKey = group("Visibility") { keybind("toggle_key", "Toggle Visibility Key") }

    private var visible = true
    private val pops = InventoryPops(InventoryHudLayout.TRACKED_SLOTS)

    private val previewMain by lazy {
        List(27) { index ->
            when (index) {
                0 -> ItemStack(Items.NETHERITE_SWORD)
                1 -> ItemStack(Items.BOW)
                2 -> ItemStack(Items.DIAMOND_PICKAXE)
                3 -> ItemStack(Items.ENDER_PEARL, 16)
                4 -> ItemStack(Items.GOLDEN_APPLE, 32)
                9 -> ItemStack(Items.ARROW, 64)
                10 -> ItemStack(Items.ENCHANTED_BOOK)
                else -> ItemStack.EMPTY
            }
        }
    }
    private val previewHotbar by lazy {
        List(9) { index ->
            when (index) {
                0 -> ItemStack(Items.IRON_SWORD)
                1 -> ItemStack(Items.FISHING_ROD)
                8 -> ItemStack(Items.NETHER_STAR)
                else -> ItemStack.EMPTY
            }
        }
    }
    private val previewArmor by lazy {
        listOf(
            ItemStack(Items.NETHERITE_HELMET),
            ItemStack(Items.NETHERITE_CHESTPLATE),
            ItemStack(Items.NETHERITE_LEGGINGS),
            ItemStack(Items.NETHERITE_BOOTS),
        )
    }
    private val previewOffhand by lazy { ItemStack(Items.SHIELD) }
    private val previewArrowIcon by lazy { ItemStack(Items.ARROW) }
    private val freeSlotsIcon by lazy { ItemStack(Items.CHEST) }

    init {
        listen<KeyPressEvent>(GsmMod.events) { event ->
            if (event.consumed || Minecraft.getInstance().gui.screen() != null) return@listen
            if (toggleKey.value.isNotEmpty() && InputUtil.matchesKey(toggleKey.value, event.key)) {
                visible = !visible
                event.consume()
            }
        }
        listen<ClientTickEvent>(GsmMod.events) { event ->
            val inventory = event.client.player?.inventory
            if (inventory == null) pops.reset()
            else pops.observe(IntArray(InventoryHudLayout.TRACKED_SLOTS) { inventory.getItem(it).count }, nowMs())
        }
        HudManager.registerCustomHud(this, display, everyFrame = true, renderer = ::prepare)
    }

    override fun onEnable() {
        visible = true
    }

    override fun onDisable() {
        pops.reset()
    }

    internal fun drawLivePreview(graphics: GuiGraphicsExtractor, boxX: Float, boxY: Float, boxW: Float, boxH: Float) {
        val layout = InventoryHudLayout.compute(
            includeHotbar = showHotbar.value,
            includeArmor = showArmor.value,
            includeArrows = showArrows.value,
            includeFreeSlots = showFreeSlots.value,
            vertical = vertical.value,
            compact = mini.value,
        )
        val pad = 6f
        val availW = (boxW - pad * 2f).coerceAtLeast(1f)
        val availH = (boxH - pad * 2f).coerceAtLeast(1f)
        val scale = minOf(availW / layout.width, availH / layout.height, 1.5f).coerceAtLeast(0.25f)
        val drawW = layout.width * scale
        val drawH = layout.height * scale
        val drawX = boxX + (boxW - drawW) / 2f
        val drawY = boxY + (boxH - drawH) / 2f
        val player = Minecraft.getInstance().player
        val hasItems = player != null && (
            (0 until InventoryHudLayout.TRACKED_SLOTS).any { !player.inventory.getItem(it).isEmpty } ||
                !player.offhandItem.isEmpty ||
                listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET).any { !player.getItemBySlot(it).isEmpty }
        )
        draw(graphics, HudRect(drawX, drawY, drawW, drawH), scale, dimmed = false, layout = layout, preview = !hasItems)
    }

    private fun prepare(preview: Boolean): HudContent? {
        if (!preview && !visible) return null
        val client = Minecraft.getInstance()
        val player = client.player
        if (!preview && player == null) return null
        if (!preview && hideInMenus.value && client.gui.screen() is AbstractContainerScreen<*>) return null
        if (!preview && hideInF3.value && client.debugEntries.isOverlayVisible) return null

        val layout = InventoryHudLayout.compute(
            includeHotbar = showHotbar.value,
            includeArmor = showArmor.value,
            includeArrows = showArrows.value,
            includeFreeSlots = showFreeSlots.value,
            vertical = vertical.value,
            compact = mini.value,
        )
        return HudContent(emptyList(), customSize = HudSize(layout.width.toFloat(), layout.height.toFloat())) { graphics, rect, scale, dimmed ->
            draw(graphics, rect, scale, dimmed, layout, preview)
        }
    }

    private fun draw(
        graphics: GuiGraphicsExtractor,
        rect: HudRect,
        scale: Float,
        dimmed: Boolean,
        layout: InventoryHudLayout.Layout,
        preview: Boolean,
    ) {
        val client = Minecraft.getInstance()
        val font = client.font
        val player = client.player
        val mainSlots = if (preview || player == null) previewMain else List(27) { player.inventory.getItem(it + 9) }
        val hotbarSlots = if (!layout.includeHotbar) emptyList() else {
            if (preview || player == null) previewHotbar else List(9) { player.inventory.getItem(it) }
        }
        val armorSlots = if (!layout.includeArmor) emptyList() else {
            if (preview || player == null) previewArmor else listOf(
                player.getItemBySlot(EquipmentSlot.HEAD),
                player.getItemBySlot(EquipmentSlot.CHEST),
                player.getItemBySlot(EquipmentSlot.LEGS),
                player.getItemBySlot(EquipmentSlot.FEET),
            )
        }
        val offhand = if (!layout.includeArmor) ItemStack.EMPTY else {
            if (preview || player == null) previewOffhand else player.offhandItem
        }
        val arrowCount = if (!layout.includeArrows) 0 else {
            if (preview || player == null) 128 else countArrows(player.inventory)
        }
        val freeSlots = if (layout.freeSlotsCell == null) 0 else {
            if (preview || player == null) PREVIEW_FREE_SLOTS else countFreeSlots(player.inventory)
        }
        val now = nowMs()
        fun pop(slot: Int): Float = if (preview || !animateNewItems.value) 1f else pops.scale(slot, now)

        val dimFactor = if (dimmed) 0.45f else 1f
        val bgAlpha = (backgroundAlpha.value * 255.0 * dimFactor).toInt().coerceIn(0, 255)
        val slotAlpha = (0x55 * dimFactor).toInt().coerceIn(0, 255)
        val borderAlpha = (0x55 * dimFactor).toInt().coerceIn(0, 255)
        val bgColor = ColorUtil.withAlpha(0x101318, bgAlpha)
        val slotBg = ColorUtil.withAlpha(0x1C222B, slotAlpha)
        val borderColor = if (showBorder.value) ColorUtil.withAlpha(0xFFFFFF, borderAlpha) else 0

        val pose = graphics.pose()
        pose.pushMatrix()
        try {
            pose.translate(rect.x, rect.y)
            pose.scale(scale, scale)
            if (bgAlpha > 0 || borderColor != 0) {
                RoundedBoxes.outlined(graphics, 0, 0, layout.width, layout.height, bgColor, borderColor)
            }
            for ((index, cell) in layout.mainCells.withIndex()) {
                val number = if (slotNumbers.value) (index + 1).toString() else null
                drawCell(graphics, font, cell, mainSlots[index], slotBg, number, pop(index + InventoryHudLayout.HOTBAR_SLOTS))
            }
            for ((index, cell) in layout.hotbarCells.withIndex()) {
                drawCell(graphics, font, cell, hotbarSlots[index], slotBg, if (slotNumbers.value) "H${index + 1}" else null, pop(index))
            }
            for ((index, cell) in layout.armorCells.withIndex()) {
                drawCell(graphics, font, cell, armorSlots[index], slotBg, null, 1f)
            }
            layout.offhandCell?.let { cell ->
                drawCell(graphics, font, cell, offhand, slotBg, null, 1f)
            }
            layout.freeSlotsCell?.let { cell ->
                graphics.fill(cell.x, cell.y, cell.x + InventoryHudLayout.SLOT_SIZE, cell.y + InventoryHudLayout.SLOT_SIZE, slotBg)
                graphics.item(freeSlotsIcon, cell.x, cell.y)
                graphics.itemDecorations(font, freeSlotsIcon, cell.x, cell.y, if (freeSlots == 0) "§c0" else freeSlots.toString())
            }
            layout.arrowCell?.let { cell ->
                graphics.fill(cell.x, cell.y, cell.x + InventoryHudLayout.SLOT_SIZE, cell.y + InventoryHudLayout.SLOT_SIZE, slotBg)
                graphics.item(previewArrowIcon, cell.x, cell.y)
                graphics.itemDecorations(font, previewArrowIcon, cell.x, cell.y, arrowCount.toString())
            }
        } finally {
            pose.popMatrix()
        }
    }

    private fun drawCell(
        graphics: GuiGraphicsExtractor,
        font: net.minecraft.client.gui.Font,
        cell: InventoryHudLayout.Cell,
        stack: ItemStack,
        slotBg: Int,
        number: String?,
        popScale: Float,
    ) {
        graphics.fill(cell.x, cell.y, cell.x + InventoryHudLayout.SLOT_SIZE, cell.y + InventoryHudLayout.SLOT_SIZE, slotBg)
        if (!stack.isEmpty) {
            if (showRarity.value) {
                ItemRarity.tintFor(SkyBlockItemUtil.metadata(stack))?.let { color ->
                    graphics.fill(cell.x, cell.y, cell.x + InventoryHudLayout.SLOT_SIZE, cell.y + InventoryHudLayout.SLOT_SIZE,
                        ColorUtil.withAlpha(color, 0x45))
                }
            }
            if (popScale == 1f) graphics.item(stack, cell.x, cell.y) else drawPoppedItem(graphics, stack, cell, popScale)
            graphics.itemDecorations(font, stack, cell.x, cell.y)
        }
        if (number != null) {
            drawFittedSlotBadge(graphics, cell.x, cell.y, number, 0xCCFFFFFF.toInt(), scale = 0.55f, topLeft = true)
        }
    }

    private fun drawPoppedItem(graphics: GuiGraphicsExtractor, stack: ItemStack, cell: InventoryHudLayout.Cell, popScale: Float) {
        val center = InventoryHudLayout.SLOT_SIZE / 2f
        val pose = graphics.pose()
        pose.pushMatrix()
        try {
            pose.translate(cell.x + center, cell.y + center)
            pose.scale(popScale, popScale)
            pose.translate(-center, -center)
            graphics.item(stack, 0, 0)
        } finally {
            pose.popMatrix()
        }
    }

    private fun countFreeSlots(inventory: net.minecraft.world.entity.player.Inventory): Int =
        (0 until InventoryHudLayout.TRACKED_SLOTS).count { inventory.getItem(it).isEmpty }

    private fun countArrows(inventory: net.minecraft.world.entity.player.Inventory): Int {
        val quiverArrows = QuiverHud.cachedArrowCount()
        var total = quiverArrows
        for (slot in 0 until inventory.containerSize) {
            val stack = inventory.getItem(slot)
            if (stack.isEmpty) continue
            if (quiverArrows > 0 && QuiverHud.isQuiverStack(stack)) continue
            if (stack.`is`(Items.ARROW) || stack.`is`(Items.SPECTRAL_ARROW) || stack.`is`(Items.TIPPED_ARROW)) {
                total += stack.count
            }
        }
        return total
    }

    private const val PREVIEW_FREE_SLOTS = 20
}

internal class InventoryPops(slots: Int) {
    private var seenCounts: IntArray? = null
    private val poppedAt = LongArray(slots) { NEVER }

    fun observe(counts: IntArray, now: Long) {
        val seen = seenCounts
        if (seen != null && seen.size == counts.size) {
            for (slot in counts.indices) {
                if (counts[slot] > seen[slot]) poppedAt[slot] = now
            }
        }
        seenCounts = counts
    }

    fun scale(slot: Int, now: Long): Float {
        val elapsed = now - poppedAt[slot]
        if (poppedAt[slot] == NEVER || elapsed !in 0 until POP_MS) return 1f
        return 1f + POP_EXTRA_SCALE * (1f - elapsed / POP_MS.toFloat())
    }

    fun reset() {
        seenCounts = null
        poppedAt.fill(NEVER)
    }

    private companion object {
        const val NEVER = Long.MIN_VALUE
        const val POP_MS = 250L
        const val POP_EXTRA_SCALE = 0.5f
    }
}

internal object InventoryHudLayout {
    const val SLOT_SIZE = 16
    const val HOTBAR_SLOTS = 9
    const val TRACKED_SLOTS = 36
    private const val PADDING = 4
    private const val NORMAL_STEP = 18
    private const val COMPACT_STEP = 16
    private const val SECTION_GAP = 4

    data class Cell(val x: Int, val y: Int)

    data class Layout(
        val width: Int,
        val height: Int,
        val includeHotbar: Boolean,
        val includeArmor: Boolean,
        val includeArrows: Boolean,
        val mainCells: List<Cell>,
        val hotbarCells: List<Cell>,
        val armorCells: List<Cell>,
        val offhandCell: Cell?,
        val arrowCell: Cell?,
        val freeSlotsCell: Cell?,
    )

    fun compute(
        includeHotbar: Boolean,
        includeArmor: Boolean,
        includeArrows: Boolean,
        includeFreeSlots: Boolean,
        vertical: Boolean,
        compact: Boolean,
    ): Layout {
        val step = if (compact) COMPACT_STEP else NORMAL_STEP
        val gap = step - SLOT_SIZE
        val mainCols = if (vertical) 3 else 9
        val mainRows = if (vertical) 9 else 3
        val mainCells = List(27) { index ->
            val row = index / 9
            val col = index % 9
            val gx = if (vertical) row else col
            val gy = if (vertical) col else row
            Cell(PADDING + gx * step, PADDING + gy * step)
        }
        val mainWidth = mainCols * step - gap
        val mainHeight = mainRows * step - gap

        val hotbarCells = if (!includeHotbar) emptyList() else List(9) { index ->
            if (vertical) Cell(PADDING + mainWidth + SECTION_GAP, PADDING + index * step)
            else Cell(PADDING + index * step, PADDING + mainHeight + SECTION_GAP)
        }
        val gridWidth = mainWidth + if (includeHotbar && vertical) SECTION_GAP + SLOT_SIZE else 0
        val gridHeight = mainHeight + if (includeHotbar && !vertical) SECTION_GAP + SLOT_SIZE else 0

        val sideCount = (if (includeArmor) 5 else 0) + (if (includeArrows) 1 else 0) + (if (includeFreeSlots) 1 else 0)
        val armorCells = mutableListOf<Cell>()
        var offhandCell: Cell? = null
        var arrowCell: Cell? = null
        var freeSlotsCell: Cell? = null
        var width = PADDING * 2 + gridWidth
        var height = PADDING * 2 + gridHeight

        if (sideCount > 0) {
            if (vertical) {
                val sideY = PADDING + gridHeight + SECTION_GAP
                var col = 0
                if (includeArmor) {
                    repeat(4) { armorCells += Cell(PADDING + (col++) * step, sideY) }
                    offhandCell = Cell(PADDING + (col++) * step, sideY)
                }
                if (includeArrows) arrowCell = Cell(PADDING + (col++) * step, sideY)
                if (includeFreeSlots) freeSlotsCell = Cell(PADDING + col * step, sideY)
                val sideWidth = sideCount * step - gap
                width = maxOf(width, PADDING * 2 + sideWidth)
                height = PADDING * 2 + gridHeight + SECTION_GAP + SLOT_SIZE
            } else {
                val sideX = PADDING + gridWidth + SECTION_GAP
                var row = 0
                var col = 0
                fun nextSideCell(): Cell {
                    val cell = Cell(sideX + col * step, PADDING + row * step)
                    row++
                    if (row >= mainRows) {
                        row = 0
                        col++
                    }
                    return cell
                }
                if (includeArmor) {
                    repeat(4) { armorCells += nextSideCell() }
                    offhandCell = nextSideCell()
                }
                if (includeArrows) arrowCell = nextSideCell()
                if (includeFreeSlots) freeSlotsCell = nextSideCell()
                val sideCols = (sideCount + mainRows - 1) / mainRows
                val sideWidth = sideCols * step - gap
                width = PADDING * 2 + gridWidth + SECTION_GAP + sideWidth
                height = maxOf(height, PADDING * 2 + minOf(sideCount, mainRows) * step - gap)
            }
        }

        return Layout(
            width, height, includeHotbar, includeArmor, includeArrows, mainCells, hotbarCells, armorCells, offhandCell, arrowCell,
            freeSlotsCell,
        )
    }
}
