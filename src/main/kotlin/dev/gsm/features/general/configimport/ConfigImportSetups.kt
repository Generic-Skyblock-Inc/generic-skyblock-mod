package dev.gsm.features.general.configimport

import dev.gsm.command.ShortcutRegistry
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.general.Hotkey
import dev.gsm.features.general.HotkeyCodec
import dev.gsm.features.general.HotkeyFile
import dev.gsm.features.settings.PortableSetup
import dev.gsm.features.inventory.ButtonAnchor
import dev.gsm.features.inventory.InventoryButton
import dev.gsm.features.inventory.InventoryButtonFile
import dev.gsm.features.inventory.InventoryButtonsLogic
import dev.gsm.features.render.IslandModes
import dev.gsm.features.render.SavedWaypoint
import dev.gsm.features.render.WaypointGroup
import dev.gsm.features.render.WaypointGroupFile
import dev.gsm.features.render.WaypointParser
import dev.gsm.util.JsonFiles.prettyJson
import dev.gsm.util.stripFormatting
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import net.minecraft.SharedConstants
import java.util.Locale
import kotlin.math.floor

internal data class PortableShortcut(val alias: String, val command: String)
internal data class PortableHotkey(val key: String, val command: String)
internal data class PortableWaypoint(
    val x: Double,
    val y: Double,
    val z: Double,
    val name: String? = null,
    val color: Long? = null,
    val enabled: Boolean = true,
    val showLabel: Boolean = true,
    val radius: Double = 0.0,
)

internal data class PortableWaypointGroup(
    val name: String,
    val island: String,
    val color: Long? = null,
    val ordered: Boolean = false,
    val enabled: Boolean = true,
    val waypoints: List<PortableWaypoint>,
)

internal data class PortableInventoryButton(
    val x: Double,
    val y: Double,
    val anchor: ButtonAnchor = ButtonAnchor.TOP_LEFT,
    val icon: String? = null,
    val command: String,
    val size: Int = InventoryButtonsLogic.SIZE,
    val label: String = "",
    val menu: String = "",
)

internal data class PortableData(
    val shortcuts: List<PortableShortcut> = emptyList(),
    val hotkeys: List<PortableHotkey> = emptyList(),
    val waypointGroups: List<PortableWaypointGroup> = emptyList(),
    val inventoryButtons: List<PortableInventoryButton> = emptyList(),
)

internal data class SetupSummary(val section: PortableSetup, val kept: Int, val dropped: Int)

internal data class BuiltSetups(
    val shortcuts: Map<String, String> = emptyMap(),
    val hotkeys: List<Hotkey> = emptyList(),
    val inventoryButtons: List<InventoryButton> = emptyList(),
    val waypointGroups: List<WaypointGroup> = emptyList(),
    val summary: List<SetupSummary> = emptyList(),
) {
    val sections: Map<PortableSetup, JsonElement>
        get() = buildMap {
            if (shortcuts.isNotEmpty()) {
                put(PortableSetup.SHORTCUTS, JsonObject(shortcuts.mapValues { JsonPrimitive(it.value) }))
            }
            if (hotkeys.isNotEmpty()) {
                put(PortableSetup.HOTKEYS, prettyJson.encodeToJsonElement(HotkeyFile(hotkeys)))
            }
            if (inventoryButtons.isNotEmpty()) {
                put(PortableSetup.INVENTORY_BUTTONS, prettyJson.encodeToJsonElement(InventoryButtonFile(inventoryButtons)))
            }
            if (waypointGroups.isNotEmpty()) {
                put(PortableSetup.WAYPOINT_GROUPS, prettyJson.encodeToJsonElement(WaypointGroupFile(waypointGroups)))
            }
        }
}

internal fun mergePortable(a: PortableData, b: PortableData): PortableData = PortableData(
    shortcuts = a.shortcuts + b.shortcuts,
    hotkeys = a.hotkeys + b.hotkeys,
    waypointGroups = a.waypointGroups + b.waypointGroups,
    inventoryButtons = a.inventoryButtons + b.inventoryButtons,
)

private val GSM_LINE_BREAKS = setOf('\n', '\u000B', '\u000C', '\r', '\u0085', '\u2028', '\u2029')
private const val MAX_SENT_BUTTON_COMMAND_LENGTH = 255
private const val MAX_BUTTON_OFFSET = 4096
private val VANILLA_ITEM_ID = Regex("^(?:minecraft:)?[a-z0-9_]+$")

private val KEYBOARD_KEYS: List<String> = buildList {
    for (c in '0'..'9') add(c.toString())
    for (c in 'a'..'z') add(c.toString())
    for (n in 1..24) add("f$n")
    for (n in 0..9) add("keypad.$n")
    addAll(listOf(
        "keypad.add", "keypad.decimal", "keypad.enter", "keypad.equal", "keypad.multiply", "keypad.divide", "keypad.subtract",
        "num.lock", "down", "left", "right", "up",
        "apostrophe", "backslash", "comma", "equal", "grave.accent", "left.bracket", "minus", "period", "right.bracket", "semicolon", "slash",
        "space", "tab",
        "left.alt", "left.control", "left.shift", "left.win", "right.alt", "right.control", "right.shift", "right.win",
        "enter", "escape", "backspace", "delete", "end", "home", "insert", "page.down", "page.up",
        "caps.lock", "pause", "scroll.lock", "menu", "print.screen", "world.1", "world.2",
    ))
}

private val MOUSE_BUTTONS = listOf("left", "right", "middle", "4", "5", "6", "7", "8")

private val BINDABLE_KEYS: Set<String> = buildSet {
    for (key in KEYBOARD_KEYS) add(currentKeyName("key.keyboard.$key"))
    for (button in MOUSE_BUTTONS) add("key.mouse.$button")
}

private fun withoutLoneSurrogates(text: String): String {
    val out = StringBuilder(text.length)
    var i = 0
    while (i < text.length) {
        val c = text[i]
        when {
            c.isHighSurrogate() -> {
                if (i + 1 < text.length && text[i + 1].isLowSurrogate()) {
                    out.append(c).append(text[i + 1])
                    i += 2
                } else {
                    i++
                }
            }
            c.isLowSurrogate() -> i++
            else -> {
                out.append(c)
                i++
            }
        }
    }
    return out.toString()
}

private fun takeClean(text: String, length: Int): String =
    withoutLoneSurrogates(if (text.length <= length) text else text.substring(0, length))

private fun cleanCommand(raw: String): String? {
    val clean = ShortcutRegistry.sanitizeCommand(withoutLoneSurrogates(raw)) ?: return null
    return clean.takeIf { it.length <= SharedConstants.MAX_USER_INPUT_COMMAND_LENGTH }
}

private fun cleanAliasName(raw: String): String? {
    val typed = raw.trim()
    val stripped = if (typed.startsWith('/')) typed.substring(1).trim() else typed
    if (ShortcutRegistry.problem(stripped, "ok") != null) return null
    return ShortcutRegistry.normalizeName(stripped)
}

private fun cleanShortcuts(shortcuts: List<PortableShortcut>): Map<String, String> {
    val aliases = LinkedHashMap<String, String>()
    for (shortcut in shortcuts) {
        val name = cleanAliasName(shortcut.alias) ?: continue
        val command = cleanCommand(shortcut.command) ?: continue
        aliases.putIfAbsent(name, command)
    }
    return aliases
}

private fun bindableKey(raw: String): String? {
    val name = currentKeyName(raw.trim().lowercase(Locale.ROOT))
    return name.takeIf { it in BINDABLE_KEYS }
}

private fun cleanHotkeys(hotkeys: List<PortableHotkey>): List<Hotkey> {
    val saved = mutableListOf<Hotkey>()
    val seen = HashSet<Pair<String, String>>()
    for (hotkey in hotkeys) {
        val key = bindableKey(hotkey.key) ?: continue
        val command = cleanCommand(hotkey.command) ?: continue
        val cleaned = HotkeyCodec.clean(key, command, emptySet())?.takeIf { it.key.isNotEmpty() } ?: Hotkey(key, command, emptySet())
        val identity = cleaned.key to cleaned.command
        if (seen.add(identity)) saved += cleaned
    }
    return saved
}

private fun isSentByGsm(command: String): Boolean {
    if (command.any { it in GSM_LINE_BREAKS }) return false
    val outgoing = stripFormatting(command).filterNot { it == '§' || it.isISOControl() }.trim()
    val sent = outgoing.trimStart { it == '/' || it.isWhitespace() }
    return sent.isNotEmpty() && sent.length <= MAX_SENT_BUTTON_COMMAND_LENGTH
}

private fun cleanButtonCommand(raw: String): String? {
    val cleaned = withoutLoneSurrogates(raw).filterNot(Char::isISOControl).trim().trimStart { it == '/' || it.isWhitespace() }
    return cleaned.takeIf { it.length <= InventoryButtonsLogic.MAX_COMMAND_LENGTH && isSentByGsm(it) }
}

private fun cleanButtonIcon(raw: String?): String {
    if (raw == null) return InventoryButtonsLogic.DEFAULT_ICON
    val icon = InventoryButtonsLogic.cleanIcon(raw)
    return if (VANILLA_ITEM_ID.matches(icon)) icon else InventoryButtonsLogic.DEFAULT_ICON
}

private fun cleanButtonOffset(raw: Double): Int? {
    if (!raw.isFinite()) return null
    return jsRound(raw).toLong().coerceIn(-MAX_BUTTON_OFFSET.toLong(), MAX_BUTTON_OFFSET.toLong()).toInt()
}

private fun cleanInventoryButtons(buttons: List<PortableInventoryButton>): List<InventoryButton> {
    val saved = mutableListOf<InventoryButton>()
    val seen = HashSet<InventoryButton>()
    for (button in buttons) {
        if (saved.size == InventoryButtonsLogic.MAX_BUTTONS) break
        val x = cleanButtonOffset(button.x) ?: continue
        val y = cleanButtonOffset(button.y) ?: continue
        val command = cleanButtonCommand(button.command) ?: continue
        val size = button.size.coerceIn(InventoryButtonsLogic.MIN_SIZE, InventoryButtonsLogic.MAX_SIZE)
        val label = InventoryButtonsLogic.cleanLabel(withoutLoneSurrogates(button.label))
        val menu = InventoryButtonsLogic.cleanMenu(withoutLoneSurrogates(button.menu))
        val clean = InventoryButton(x, y, button.anchor, cleanButtonIcon(button.icon), command, size, label, menu)
        if (seen.add(clean)) saved += clean
    }
    return saved
}

private val OTHER_MOD_ISLAND_NAMES = mapOf(
    "instanced" to "kuudra",
    "PRIVATE_ISLAND_GUEST" to "dynamic",
    "Home" to "dynamic",
    "THE_FARMING_ISLAND" to "farming_1",
    "FarmingIsland" to "farming_1",
    "Park" to "foraging_1",
    "GOLD_MINES" to "mining_1",
    "SPIDER_DEN" to "combat_1",
    "End" to "combat_3",
    "WINTER_ISLAND" to "winter",
    "JerryWorkshop" to "winter",
    "KUUDRA_ARENA" to "kuudra",
    "KuudraHollow" to "kuudra",
)

private val NOT_LETTER_OR_DIGIT = Regex("[^\\p{L}\\p{N}]+")

private fun islandKey(name: String): String =
    stripFormatting(name).lowercase(Locale.ROOT).replace(NOT_LETTER_OR_DIGIT, "")

private val ISLAND_MODES: Map<String, String> = buildMap {
    fun add(name: String, mode: String) {
        val key = islandKey(name)
        val existing = get(key)
        check(existing == null || existing == mode) { "island name $name means both $existing and $mode" }
        put(key, mode)
    }
    for (island in SkyBlockIsland.entries) {
        val mode = IslandModes.mode(island) ?: continue
        add(mode, mode)
        add(island.name, mode)
        for (alias in island.names) add(alias, mode)
    }
    for ((name, mode) in OTHER_MOD_ISLAND_NAMES) add(name, mode)
}

internal fun resolveIslandMode(island: String): String? = ISLAND_MODES[islandKey(island)]

private const val OPAQUE_ALPHA = 0xFF000000.toInt()
private const val UNNAMED_GROUP = "imported"
private const val MIN_COLOR = -0x80000000L
private const val MAX_COLOR = 0xFFFFFFFFL

private fun cleanWaypointLabel(raw: String): String? {
    val label = takeClean(stripFormatting(withoutLoneSurrogates(raw)).filterNot(Char::isISOControl).trim(), 48)
    return label.ifEmpty { null }
}

private fun cleanWaypointGroupName(raw: String): String? {
    val label = cleanWaypointLabel(raw) ?: return null
    val name = takeClean(label, WaypointGroup.MAX_NAME_LENGTH).trim()
    return name.ifEmpty { null }
}

private fun blockCoordinate(raw: Double, limit: Int): Int? {
    if (!raw.isFinite()) return null
    val block = floor(raw)
    return if (block >= -limit.toDouble() && block <= limit.toDouble()) block.toInt() else null
}

private fun cleanWaypoint(point: PortableWaypoint): SavedWaypoint? {
    val x = blockCoordinate(point.x, WaypointParser.MAX_XZ) ?: return null
    val y = blockCoordinate(point.y, WaypointParser.MAX_Y) ?: return null
    val z = blockCoordinate(point.z, WaypointParser.MAX_XZ) ?: return null
    val name = point.name?.let(::cleanWaypointLabel)
    val radius = point.radius.takeIf(Double::isFinite)?.coerceIn(0.0, SavedWaypoint.MAX_RADIUS.toDouble()) ?: 0.0
    return SavedWaypoint(x, y, z, name, point.enabled, point.color?.let(::cleanGroupColor), point.showLabel, jsRound(radius).toInt())
}

private fun cleanGroupColor(raw: Long?): Int {
    if (raw == null || raw !in MIN_COLOR..MAX_COLOR) return WaypointGroup.DEFAULT_COLOR
    return raw.toInt() or OPAQUE_ALPHA
}

private fun cleanWaypointGroup(group: PortableWaypointGroup): WaypointGroup? {
    val island = resolveIslandMode(group.island) ?: return null
    val waypoints = mutableListOf<SavedWaypoint>()
    for (point in group.waypoints) {
        if (waypoints.size == WaypointGroup.MAX_WAYPOINTS) break
        cleanWaypoint(point)?.let(waypoints::add)
    }
    if (waypoints.isEmpty()) return null
    val name = cleanWaypointGroupName(group.name) ?: UNNAMED_GROUP
    return WaypointGroup(
        name = name,
        island = island,
        enabled = group.enabled,
        color = cleanGroupColor(group.color),
        waypoints = waypoints,
        ordered = group.ordered,
    )
}

private fun cleanWaypointGroups(groups: List<PortableWaypointGroup>): List<WaypointGroup> {
    val saved = mutableListOf<WaypointGroup>()
    val seen = HashSet<WaypointGroup>()
    val takenNames = HashSet<Pair<String, String>>()
    fun nameKey(island: String, name: String) = island to name.trim().lowercase(Locale.ROOT)
    for (group in groups) {
        val clean = cleanWaypointGroup(group) ?: continue
        if (!seen.add(clean)) continue
        var name = clean.name
        var copy = 2
        while (nameKey(clean.island, name) in takenNames) {
            name = "${clean.name} $copy"
            copy++
        }
        takenNames.add(nameKey(clean.island, name))
        saved += clean.copy(name = name)
    }
    return saved
}

internal fun buildSetups(data: PortableData): BuiltSetups {
    val summary = mutableListOf<SetupSummary>()
    fun count(section: PortableSetup, offered: Int, kept: Int) {
        if (offered > 0) summary += SetupSummary(section, kept, offered - kept)
    }

    val aliases = cleanShortcuts(data.shortcuts)
    count(PortableSetup.SHORTCUTS, data.shortcuts.size, aliases.size)

    val hotkeys = cleanHotkeys(data.hotkeys)
    count(PortableSetup.HOTKEYS, data.hotkeys.size, hotkeys.size)

    val buttons = cleanInventoryButtons(data.inventoryButtons)
    count(PortableSetup.INVENTORY_BUTTONS, data.inventoryButtons.size, buttons.size)

    val groups = cleanWaypointGroups(data.waypointGroups)
    count(PortableSetup.WAYPOINT_GROUPS, data.waypointGroups.size, groups.size)

    return BuiltSetups(aliases, hotkeys, buttons, groups, summary)
}
