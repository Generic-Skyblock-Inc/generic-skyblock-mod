package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.command.ShortcutRegistry
import dev.gsm.core.config.ChoiceSetting
import dev.gsm.core.config.KeybindSetting
import dev.gsm.core.config.Setting
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.util.ClientFeedback
import dev.gsm.util.InputUtil
import net.minecraft.client.Minecraft
import net.minecraft.client.input.KeyEvent

internal object Shortcuts : Feature(
    "shortcuts", "Shortcuts & Commands", "quick commands and keybinds", Category.GENERAL, defaultEnabled = true,
) {
    private val instanceCommands = toggle("instance_commands", "Instance commands", true)
    private val warpCommands = toggle("warp_commands", "Warp commands", true)
    private val partyShortcuts = toggle("party_shortcuts", "Party shortcuts", true)
    private val menuShortcuts = toggle("menu_shortcuts", "Menu shortcuts", true)
    private val disabledDefaults = multiSelect("disabled_defaults", "turned off defaults", ShortcutRegistry.builtIns.keys.toList())
        .describedAs("ticked ones dont run")

    private val keyWardrobe = group("Quick Keybinds") { keybind("key_wardrobe", "Wardrobe") }
    private val keyPets = group("Quick Keybinds") { keybind("key_pets", "Pets") }
    private val keyStorage = group("Quick Keybinds") { keybind("key_storage", "Storage") }
    private val keyEnderchest = group("Quick Keybinds") { keybind("key_enderchest", "Ender Chest") }
    private val keyBazaar = group("Quick Keybinds") { keybind("key_bazaar", "Bazaar") }
    private val keyAuctionHouse = group("Quick Keybinds") { keybind("key_auction_house", "Auction House") }
    private val keySendCoords = group("Quick Keybinds") { keybind("key_send_coords", "Send coordinates") }
    private val keyEquipment = group("Quick Keybinds") { keybind("key_equipment", "open equipment") }
    private val keyLoadouts = group("Quick Keybinds") { keybind("key_loadouts", "open loadouts") }

    private val customCommands = (1..CUSTOM_KEYS).map(::customShortcut)

    private val quickCommands = listOf(
        keyWardrobe to "wardrobe", keyPets to "pets", keyStorage to "storage",
        keyEnderchest to "enderchest", keyBazaar to "bz", keyAuctionHouse to "ah",
        keyEquipment to "eq", keyLoadouts to "loadout",
    )

    init {
        listen<KeyPressEvent>(GsmMod.events) { event ->
            val client = Minecraft.getInstance()
            if (client.gui.screen() != null) return@listen
            if (InputUtil.matchesKey(keySendCoords.value, event.key)) {
                sendCoordinates(client)
                return@listen
            }
            val command = quickCommands.firstOrNull { InputUtil.matchesKey(it.first.value, event.key) }?.second
                ?: customCommands.firstOrNull { it.matches(event.key, GsmMod.skyBlock.island) }?.command?.value
                ?: return@listen
            if (client.connection == null) {
                ClientFeedback.sendClientMessage("couldnt run shortcut")
                return@listen
            }
            ClientFeedback.sendServerCommand(command)
        }
    }

    private fun customShortcut(number: Int) = group("Custom Keybinds") {
        group("key $number") {
            CustomShortcut(
                keybind("custom_key_$number", "key"),
                text("custom_cmd_$number", "command"),
                multiSelect("custom_islands_$number", "only on", ShortcutIslands.options).describedAs("none means everywhere"),
            )
        }
    }

    private class CustomShortcut(
        val key: KeybindSetting,
        val command: Setting<String>,
        val islands: ChoiceSetting<Set<String>>,
    ) {
        fun matches(event: KeyEvent, island: SkyBlockIsland): Boolean =
            command.value.isNotBlank() && InputUtil.matchesKey(key.value, event) && ShortcutIslands.allows(islands.value, island)
    }

    fun allows(name: String): Boolean {
        val shortcut = ShortcutRegistry.builtIns[name] ?: return false
        return allows(shortcut.group) && isDefaultOn(name)
    }

    fun isDefaultOn(name: String): Boolean = name !in disabledDefaults.value

    fun setDefaultOn(name: String, on: Boolean) {
        disabledDefaults.value = if (on) disabledDefaults.value - name else disabledDefaults.value + name
    }

    fun allows(group: ShortcutRegistry.Group): Boolean = enabled && isGroupOn(group)

    fun isGroupOn(group: ShortcutRegistry.Group): Boolean = groupToggle(group).value

    fun setGroupOn(group: ShortcutRegistry.Group, on: Boolean) {
        groupToggle(group).value = on
    }

    private fun groupToggle(group: ShortcutRegistry.Group): Setting<Boolean> = when (group) {
        ShortcutRegistry.Group.INSTANCE -> instanceCommands
        ShortcutRegistry.Group.WARP -> warpCommands
        ShortcutRegistry.Group.PARTY -> partyShortcuts
        ShortcutRegistry.Group.MENU -> menuShortcuts
    }

    private const val CUSTOM_KEYS = 3

    fun sendCoordinates(client: Minecraft): Boolean {
        val position = client.player?.blockPosition() ?: return false
        val message = ClientFeedback.formatCoords(position.x, position.y, position.z)
        if (GsmMod.skyBlock.onHypixel) ClientFeedback.sendPartyChat(message)
        else ClientFeedback.sendClientMessage(message)
        return true
    }
}

internal object ShortcutIslands {
    val options = SkyBlockIsland.entries.filter { it != SkyBlockIsland.UNKNOWN }.map(SkyBlockIsland::displayName)

    fun allows(selected: Set<String>, island: SkyBlockIsland): Boolean = selected.isEmpty() || island.displayName in selected
}
