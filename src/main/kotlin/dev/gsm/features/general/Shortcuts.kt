package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.command.ShortcutRegistry
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.util.ClientFeedback
import dev.gsm.util.InputUtil
import net.minecraft.client.Minecraft

internal object Shortcuts : Feature(
    "shortcuts", "Shortcuts & Commands", "quick commands and keybinds", Category.GENERAL, defaultEnabled = true,
) {
    private val instanceCommands = toggle("instance_commands", "Instance commands", true)
    private val warpCommands = toggle("warp_commands", "Warp commands", true)
    private val partyShortcuts = toggle("party_shortcuts", "Party shortcuts", true)
    private val menuShortcuts = toggle("menu_shortcuts", "Menu shortcuts", true)

    private val keyWardrobe = group("Quick Keybinds") { keybind("key_wardrobe", "Wardrobe") }
    private val keyPets = group("Quick Keybinds") { keybind("key_pets", "Pets") }
    private val keyStorage = group("Quick Keybinds") { keybind("key_storage", "Storage") }
    private val keyEnderchest = group("Quick Keybinds") { keybind("key_enderchest", "Ender Chest") }
    private val keyBazaar = group("Quick Keybinds") { keybind("key_bazaar", "Bazaar") }
    private val keyAuctionHouse = group("Quick Keybinds") { keybind("key_auction_house", "Auction House") }
    private val keySendCoords = group("Quick Keybinds") { keybind("key_send_coords", "Send coordinates") }

    private val customKey1 = group("Custom Keybinds") { keybind("custom_key_1", "Key 1") }
    private val customCmd1 = group("Custom Keybinds") { text("custom_cmd_1", "Command 1") }
    private val customKey2 = group("Custom Keybinds") { keybind("custom_key_2", "Key 2") }
    private val customCmd2 = group("Custom Keybinds") { text("custom_cmd_2", "Command 2") }
    private val customKey3 = group("Custom Keybinds") { keybind("custom_key_3", "Key 3") }
    private val customCmd3 = group("Custom Keybinds") { text("custom_cmd_3", "Command 3") }

    private val quickCommands = listOf(
        keyWardrobe to "wardrobe", keyPets to "pets", keyStorage to "storage",
        keyEnderchest to "enderchest", keyBazaar to "bz", keyAuctionHouse to "ah",
    )
    private val customCommands = listOf(customKey1 to customCmd1, customKey2 to customCmd2, customKey3 to customCmd3)

    init {
        listen<KeyPressEvent>(GsmMod.events) { event ->
            val client = Minecraft.getInstance()
            if (client.gui.screen() != null) return@listen
            if (InputUtil.matchesKey(keySendCoords.value, event.key)) {
                sendCoordinates(client)
                return@listen
            }
            val command = quickCommands.firstOrNull { InputUtil.matchesKey(it.first.value, event.key) }?.second
                ?: customCommands.firstOrNull { it.second.value.isNotBlank() && InputUtil.matchesKey(it.first.value, event.key) }?.second?.value
                ?: return@listen
            if (client.connection == null) {
                ClientFeedback.sendClientMessage("Could not run shortcut")
                return@listen
            }
            ClientFeedback.sendServerCommand(command)
        }
    }

    fun allows(group: ShortcutRegistry.Group): Boolean = enabled && when (group) {
        ShortcutRegistry.Group.INSTANCE -> instanceCommands.value
        ShortcutRegistry.Group.WARP -> warpCommands.value
        ShortcutRegistry.Group.PARTY -> partyShortcuts.value
        ShortcutRegistry.Group.MENU -> menuShortcuts.value
    }

    fun sendCoordinates(client: Minecraft): Boolean {
        val position = client.player?.blockPosition() ?: return false
        val message = ClientFeedback.formatCoords(position.x, position.y, position.z)
        if (GsmMod.skyBlock.onHypixel) ClientFeedback.sendPartyChat(message)
        else ClientFeedback.sendClientMessage(message)
        return true
    }
}
