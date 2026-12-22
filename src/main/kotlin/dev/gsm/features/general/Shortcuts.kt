package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.command.ShortcutRegistry
import dev.gsm.core.config.Setting
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.GsmUiBridge
import dev.gsm.util.ClientFeedback
import dev.gsm.util.InputUtil
import net.minecraft.client.Minecraft

@GsmFeature
internal object Shortcuts : Feature(
    "shortcuts", "Default Shortcuts", "default commands like /dh and /f7", Category.GENERAL, defaultEnabled = true,
) {
    private val instanceCommands = group("Defaults") { toggle("instance_commands", "Instance Commands", true, visibleWhen = { false }) }
    private val warpCommands = group("Defaults") { toggle("warp_commands", "Warp Commands", true, visibleWhen = { false }) }
    private val partyShortcuts = group("Defaults") { toggle("party_shortcuts", "Party Shortcuts", true, visibleWhen = { false }) }
    private val menuShortcuts = group("Defaults") { toggle("menu_shortcuts", "Menu Shortcuts", true, visibleWhen = { false }) }
    private val disabledDefaults = group("Defaults") {
        multiSelect("disabled_defaults", "Turned Off Defaults", ShortcutRegistry.builtIns.keys.toList(), visibleWhen = { false })
    }

    private val keySendCoords = group("Keybinds") { keybind("key_send_coords", "Send Coordinates") }

    init {
        group("Actions") {
            action("edit_defaults", "Edit Default Commands") { Minecraft.getInstance().schedule(GsmUiBridge::openAliases) }
        }
        GsmMod.events.subscribe<KeyPressEvent>(priority = -1, enabledCheck = { enabled }) { event ->
            val client = Minecraft.getInstance()
            if (event.consumed || client.gui.screen() != null) return@subscribe
            if (InputUtil.matchesKey(keySendCoords.value, event.key) && sendCoordinates(client)) event.consume()
        }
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

    fun sendCoordinates(client: Minecraft): Boolean {
        val position = client.player?.blockPosition() ?: return false
        val message = ClientFeedback.formatCoords(position.x, position.y, position.z)
        if (GsmMod.skyBlock.onHypixel) ClientFeedback.sendPartyChat(message)
        else ClientFeedback.sendClientMessage(message)
        return true
    }
}

internal object ShortcutIslands {
    const val DUNGEON_BOSS = "Dungeon Boss"

    val options = SkyBlockIsland.entries.filter { it != SkyBlockIsland.UNKNOWN }.flatMap { island ->
        if (island == SkyBlockIsland.CATACOMBS) listOf(island.displayName, DUNGEON_BOSS) else listOf(island.displayName)
    }

    fun allows(selected: Set<String>, island: SkyBlockIsland, inBoss: Boolean = false): Boolean =
        selected.isEmpty() || island.displayName in selected || inBoss && DUNGEON_BOSS in selected
}
