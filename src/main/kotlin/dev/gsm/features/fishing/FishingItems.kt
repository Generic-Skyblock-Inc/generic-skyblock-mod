package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.HudRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemData
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.util.drawFittedSlotBadge
import dev.gsm.util.highlightSlot
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items

@GsmFeature
internal object FishingItems : Feature("fishing_items", "Fishing Slot Text", "fishing item labels and highlights", Category.FISHING) {
    private val bottleCharge = group("Slot Text") { toggle("bottle_charge", "Bottle Charge", true) }
    private val mobyDuck = group("Slot Text") { toggle("moby_duck", "Moby-Duck Progress", true) }
    private val rodParts = group("Slot Text") { toggle("rod_parts", "Rod Parts", true) }
    private val trashBooks = group("Highlights") { toggle("trash_books", "Trash Enchanted Books") }
    private val trashBookNames = group("Highlights") {
        text("trash_book_names", "Trash Book Names", "Corruption I") { trashBooks.value }
            .describedAs("comma separated, like Corruption I,Frail VI")
    }
    private val katWrongPets = group("Highlights") {
        toggle("kat_wrong_pets", "Wrong Pets at Kat", true).describedAs("epic megalodon")
    }

    init {
        listen<ContainerRenderEvent>(GsmMod.events) { event ->
            for (slot in event.screen.menu.slots) {
                if (!slot.isActive || !slot.hasItem()) continue
                drawSlotText(event.graphics, slotScreenX(event.screen, slot), slotScreenY(event.screen, slot), slot.item)
            }
        }
        listen<ContainerRenderEvent.BeforeSlots>(GsmMod.events, handler = ::highlight)
        listen<HudRenderEvent>(GsmMod.events) { event -> drawHotbar(event.graphics) }
    }

    private fun highlight(event: ContainerRenderEvent.BeforeSlots) {
        val trash = if (trashBooks.value) FishingItemFlags.trashBookNames(trashBookNames.value) else emptySet()
        val katMenu = katWrongPets.value && event.screen.title.string.trim() == FishingItemFlags.KAT_MENU
        val wrongKatPet = katMenu && event.screen.menu.slots.firstOrNull {
            it.container !is Inventory && it.containerSlot == FishingItemFlags.KAT_PET_SLOT
        }?.let { FishingItemFlags.isWrongKatPet(SkyBlockItemUtil.metadata(it.item).marketId) } == true
        if (trash.isEmpty() && !wrongKatPet) return
        for (slot in event.screen.menu.slots) {
            if (!slot.isActive || !slot.hasItem()) continue
            val katSlot = wrongKatPet && slot.container !is Inventory &&
                (slot.containerSlot == FishingItemFlags.KAT_PET_SLOT || slot.containerSlot == FishingItemFlags.KAT_CONFIRM_SLOT)
            val metadata = SkyBlockItemUtil.metadata(slot.item)
            if (katSlot || FishingItemFlags.isTrashBook(metadata.displayName, metadata.lore, trash)) {
                event.highlightSlot(slot, HIGHLIGHT_COLOR, fillAlpha = HIGHLIGHT_ALPHA)
            }
        }
    }

    private fun drawHotbar(graphics: GuiGraphicsExtractor) {
        val player = Minecraft.getInstance().player ?: return
        val center = graphics.guiWidth() / 2
        val y = graphics.guiHeight() - HOTBAR_BOTTOM_OFFSET
        for (index in 0 until HOTBAR_SLOTS) {
            val stack = player.inventory.getItem(index)
            if (!stack.isEmpty) drawSlotText(graphics, center - HOTBAR_HALF_WIDTH + index * HOTBAR_SLOT_STEP + 2, y, stack)
        }
    }

    private fun drawSlotText(graphics: GuiGraphicsExtractor, x: Int, y: Int, stack: ItemStack) {
        if (stack.`is`(Items.FISHING_ROD)) {
            if (rodParts.value) drawRodParts(graphics, x, y, stack)
            return
        }
        val name = stack.hoverName.string
        val percent = when {
            bottleCharge.value && FishingSlotText.isBottle(name) ->
                customNumber(stack, FishingSlotText.CHARGE_KEY)?.let { FishingSlotText.bottlePercent(name, it) }
            mobyDuck.value && FishingSlotText.isMobyDuck(name) ->
                customNumber(stack, FishingSlotText.MOBY_DUCK_KEY)?.let(FishingSlotText::mobyDuckPercent)
            else -> null
        } ?: return
        drawFittedSlotBadge(graphics, x, y, "$percent%", PROGRESS_COLOR, PERCENT_SCALE)
    }

    private fun drawRodParts(graphics: GuiGraphicsExtractor, x: Int, y: Int, stack: ItemStack) {
        val lore = stack.get(DataComponents.LORE)?.lines() ?: return
        lore.asSequence().mapNotNull { line -> FishingSlotText.rodPartName(line.string)?.let { line to it } }
            .take(MAX_ROD_PARTS)
            .forEachIndexed { index, (line, part) ->
                drawFittedSlotBadge(graphics, x, y + index * ROD_PART_LINE_HEIGHT, FishingSlotText.abbreviate(part), partColor(line, part),
                    ROD_PART_SCALE)
            }
    }

    private fun partColor(line: Component, part: String): Int {
        val color = line.toFlatList().firstOrNull { part in it.string }?.style?.color ?: return WHITE
        return color.value or OPAQUE
    }

    private fun customNumber(stack: ItemStack, key: String): Double? =
        SkyBlockItemData.tag(stack)?.getDouble(key)?.orElse(null)

    private const val HOTBAR_SLOTS = 9
    private const val HOTBAR_HALF_WIDTH = 90
    private const val HOTBAR_SLOT_STEP = 20
    private const val HOTBAR_BOTTOM_OFFSET = 19
    private const val PERCENT_SCALE = 0.6f
    private const val ROD_PART_SCALE = 0.5f
    private const val ROD_PART_LINE_HEIGHT = 5
    private const val MAX_ROD_PARTS = 3
    private const val PROGRESS_COLOR = 0xFF54FCFC.toInt()
    private const val HIGHLIGHT_COLOR = 0xFFFF0000.toInt()
    private const val HIGHLIGHT_ALPHA = 0x80
    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val OPAQUE = 0xFF000000.toInt()
}
