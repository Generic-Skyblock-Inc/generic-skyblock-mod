package dev.gsm.features.general

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.features.render.ContainerSearch
import dev.gsm.util.chestSlots
import dev.gsm.util.stripFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.component.DataComponents
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items

@GsmFeature
internal object WardrobeKeybinds : Feature(
    "wardrobe_keybinds", "Wardrobe Keybinds", "equip armor, equipment and loadouts with keys", Category.GENERAL,
    defaultEnabled = true,
) {
    private val equipKeys = WardrobeLogic.defaultEquipKeys.mapIndexed { index, key ->
        val digit = index + 1
        keybind("equip_$digit", "Equip Slot $digit", key)
    }
    private val previousPage = keybind("previous_page", "Previous Page", WardrobeLogic.DEFAULT_PREVIOUS_KEY)
    private val nextPage = keybind("next_page", "Next Page", WardrobeLogic.DEFAULT_NEXT_KEY)
    private val preventUnequip = toggle("prevent_unequip", "Don't Unequip with Keys")
    init {
        listen<KeyPressEvent>(GsmMod.events, priority = 25) { event ->
            val client = Minecraft.getInstance()
            val screen = client.gui.screen() as? AbstractContainerScreen<*> ?: return@listen
            if (screen.menu !is ChestMenu) return@listen
            val menu = WardrobeLogic.menu(screen.title.string) ?: return@listen
            val slotNumber = WardrobeLogic.claimSlot(
                event, ContainerSearch.screenTakesText(), screen.title.string,
                equipKeys.map { it.value }, previousPage.value, nextPage.value,
            ) { direction ->
                screen.chestSlots().firstOrNull {
                    it.isActive && it.item.`is`(Items.ARROW) &&
                        PageButtons.matches(buttonName(it.item), direction)
                }?.index
            } ?: return@listen
            val player = client.player ?: return@listen
            val gameMode = client.gameMode ?: return@listen
            if (screen.menu !== player.containerMenu || !screen.menu.carried.isEmpty) return@listen
            val slot = screen.menu.slots.getOrNull(slotNumber) ?: return@listen
            if (!slot.isActive || !slot.hasItem() || slot.container === player.inventory) return@listen
            if (slotNumber in menu.equipSlots) {
                if (menu == WardrobeMenu.LOADOUTS && loadoutState(slot.item) != WardrobeSlotState.READY) return@listen
                if (menu != WardrobeMenu.LOADOUTS && !CustomWardrobeLogic.clickable(CustomWardrobeLogic.state(screen, slotNumber))) return@listen
                if (preventUnequip.value && WardrobeLogic.isEquippedButton(buttonName(slot.item))) return@listen
            } else if (menu != WardrobeMenu.LOADOUTS && !CustomWardrobeLogic.isPageButton(screen, slotNumber)) return@listen
            gameMode.handleContainerInput(screen.menu.containerId, slotNumber, 0, ContainerInput.PICKUP, player)
        }
    }

    private fun buttonName(stack: ItemStack): String = stripFormatting(stack.hoverName.string).trim()

    private fun loadoutState(stack: ItemStack): WardrobeSlotState? =
        WardrobeLogic.loadoutState(stack.get(DataComponents.LORE)?.lines()?.map { it.string }.orEmpty())
}

private val wardrobeSetSlots = (36..44).toList()

internal enum class WardrobeMenu(val title: String, val equipSlots: List<Int>) {
    ARMOR("Armor Sets", wardrobeSetSlots),
    EQUIPMENT("Equipment Sets", wardrobeSetSlots),
    LOADOUTS("Loadouts", (1..4).flatMap { row -> (5..7).map { column -> row * 9 + column } }),
}

internal object WardrobeLogic {
    internal const val DEFAULT_PREVIOUS_KEY = "key.keyboard.left"
    internal const val DEFAULT_NEXT_KEY = "key.keyboard.right"
    internal val defaultEquipKeys = ((1..9).map(Int::toString) + listOf("0", "minus", "equal")).map { "key.keyboard.$it" }
    internal const val PREVIOUS_PAGE_SLOT = 45
    internal const val NEXT_PAGE_SLOT = 53
    private val pagePrefix = Regex("""^\(\d+/\d+\) """)
    private val equippedButton = Regex("""^Slot \d+: Equipped$""")

    fun menu(title: String): WardrobeMenu? {
        val name = stripFormatting(title).trim().replaceFirst(pagePrefix, "")
        return WardrobeMenu.entries.firstOrNull { it.title == name }
    }

    fun matchesTitle(title: String): Boolean = when (menu(title)) {
        WardrobeMenu.ARMOR, WardrobeMenu.EQUIPMENT -> true
        else -> false
    }

    fun claimSlot(
        event: KeyPressEvent,
        typing: Boolean,
        title: String,
        equipKeys: List<String> = defaultEquipKeys,
        previousKey: String = DEFAULT_PREVIOUS_KEY,
        nextKey: String = DEFAULT_NEXT_KEY,
        loadoutPageSlot: (PageDirection) -> Int? = { null },
    ): Int? {
        if (event.consumed || typing) return null
        val input = InputConstants.getKey(event.key)
        if (input == InputConstants.UNKNOWN) return null
        return resolveSlotForKey(title, input.name, equipKeys, previousKey, nextKey, loadoutPageSlot)?.also { event.consume() }
    }

    fun isEquippedButton(name: String): Boolean = equippedButton.matches(stripFormatting(name).trim())

    fun loadoutState(lore: List<String>): WardrobeSlotState? {
        val actions = lore.map { stripFormatting(it).trim().trimEnd('!') }
        if ("Right-click to edit" !in actions) return null
        return if ("Left-click to equip" in actions) WardrobeSlotState.READY else WardrobeSlotState.EQUIPPED
    }

    fun resolveSlotForKey(
        title: String,
        key: String,
        equipKeys: List<String> = defaultEquipKeys,
        previousKey: String = DEFAULT_PREVIOUS_KEY,
        nextKey: String = DEFAULT_NEXT_KEY,
        loadoutPageSlot: (PageDirection) -> Int? = { null },
    ): Int? {
        if (key.isEmpty()) return null
        val menu = menu(title) ?: return null
        menu.equipSlots.getOrNull(equipKeys.indexOf(key))?.let { return it }
        return when {
            key == previousKey -> if (menu == WardrobeMenu.LOADOUTS) loadoutPageSlot(PageDirection.BACKWARD) else PREVIOUS_PAGE_SLOT
            key == nextKey -> if (menu == WardrobeMenu.LOADOUTS) loadoutPageSlot(PageDirection.FORWARD) else NEXT_PAGE_SLOT
            else -> null
        }
    }
}
