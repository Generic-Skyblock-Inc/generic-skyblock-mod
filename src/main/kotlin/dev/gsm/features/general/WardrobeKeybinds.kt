package dev.gsm.features.general

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.features.render.ContainerSearch
import dev.gsm.util.stripFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.inventory.ContainerInput

internal object WardrobeKeybinds : Feature(
    "wardrobe_keybinds", "Wardrobe Keybinds", "equip sets and turn pages with keybinds", Category.GENERAL,
    defaultEnabled = true,
) {
    private val equipKeys = WardrobeLogic.defaultEquipKeys.mapIndexed { index, key ->
        val digit = index + 1
        keybind("equip_$digit", "Equip slot $digit", key)
    }
    private val previousPage = keybind("previous_page", "Previous page", WardrobeLogic.DEFAULT_PREVIOUS_KEY)
    private val nextPage = keybind("next_page", "Next page", WardrobeLogic.DEFAULT_NEXT_KEY)
    private val closeAfterEquip = toggle("close_after_equip", "Close after equip")
    private val preventUnequip = toggle("prevent_unequip", "dont unequip with keys")

    init {
        listen<KeyPressEvent>(GsmMod.events, priority = 25) { event ->
            val client = Minecraft.getInstance()
            val screen = client.gui.screen() as? AbstractContainerScreen<*> ?: return@listen
            val slotNumber = WardrobeLogic.claimSlot(
                event, ContainerSearch.capturesInput(), screen.title.string,
                equipKeys.map { it.value }, previousPage.value, nextPage.value,
            ) ?: return@listen
            val player = client.player ?: return@listen
            val gameMode = client.gameMode ?: return@listen
            val menu = screen.menu
            if (menu !== player.containerMenu || !menu.carried.isEmpty) return@listen
            val slot = menu.slots.getOrNull(slotNumber) ?: return@listen
            if (!slot.isActive || !slot.hasItem() || slot.container === player.inventory) return@listen
            if (preventUnequip.value && WardrobeLogic.isEquippedButton(slot.item.hoverName.string)) return@listen
            gameMode.handleContainerInput(menu.containerId, slotNumber, 0, ContainerInput.PICKUP, player)
            if (closeAfterEquip.value && WardrobeLogic.shouldCloseAfterEquip(slotNumber, SlotLock.wasLastClickBlocked())) {
                client.schedule { if (client.gui.screen() === screen) screen.onClose() }
            }
        }
    }
}

internal object WardrobeLogic {
    internal const val DEFAULT_PREVIOUS_KEY = "key.keyboard.left"
    internal const val DEFAULT_NEXT_KEY = "key.keyboard.right"
    internal val equipSlots = 36..44
    internal val defaultEquipKeys = (1..9).map { "key.keyboard.$it" }
    internal const val PREVIOUS_PAGE_SLOT = 45
    internal const val NEXT_PAGE_SLOT = 53
    private val titlePattern = Regex("""^(?:\(\d+/\d+\) )?(Armor Sets|Equipment Sets)$""")
    private val equippedButton = Regex("""^Slot \d+: Equipped$""")

    fun matchesTitle(title: String): Boolean = titlePattern.matches(title)

    fun claimSlot(
        event: KeyPressEvent,
        searchCapturing: Boolean,
        title: String,
        equipKeys: List<String> = defaultEquipKeys,
        previousKey: String = DEFAULT_PREVIOUS_KEY,
        nextKey: String = DEFAULT_NEXT_KEY,
    ): Int? {
        if (event.consumed || searchCapturing) return null
        val input = InputConstants.getKey(event.key)
        if (input == InputConstants.UNKNOWN) return null
        return resolveSlotForKey(title, input.name, equipKeys, previousKey, nextKey)?.also { event.consume() }
    }

    fun isEquippedButton(name: String): Boolean = equippedButton.matches(stripFormatting(name).trim())

    fun shouldCloseAfterEquip(slot: Int, clickBlocked: Boolean): Boolean = !clickBlocked && slot in equipSlots

    fun resolveSlotForKey(
        title: String,
        key: String,
        equipKeys: List<String> = defaultEquipKeys,
        previousKey: String = DEFAULT_PREVIOUS_KEY,
        nextKey: String = DEFAULT_NEXT_KEY,
    ): Int? {
        if (key.isEmpty() || !matchesTitle(title)) return null
        val equipSlot = equipSlots.first + equipKeys.indexOf(key)
        return when {
            equipSlot in equipSlots -> equipSlot
            key == previousKey -> PREVIOUS_PAGE_SLOT
            key == nextKey -> NEXT_PAGE_SLOT
            else -> null
        }
    }
}
