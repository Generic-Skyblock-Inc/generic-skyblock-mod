package dev.gsm.features.general.configimport.sources

import dev.gsm.core.config.HudAnchor
import dev.gsm.core.feature.FeatureRegistry
import dev.gsm.features.chat.ChatRule
import dev.gsm.features.chat.ChatRuleCodec
import dev.gsm.features.chat.RuleAction
import dev.gsm.features.chat.RuleMatch
import dev.gsm.features.general.configimport.CHAT_TOOL_SECTIONS
import dev.gsm.features.general.configimport.ConfigSource
import dev.gsm.features.general.configimport.ConversionContext
import dev.gsm.features.general.configimport.Convert
import dev.gsm.features.general.configimport.Converters
import dev.gsm.features.general.configimport.HexOrder
import dev.gsm.features.general.configimport.HudHelper
import dev.gsm.features.general.configimport.PortableData
import dev.gsm.features.general.configimport.PortableHotkey
import dev.gsm.features.general.configimport.PortableInventoryButton
import dev.gsm.features.general.configimport.PortableShortcut
import dev.gsm.features.general.configimport.PortableWaypoint
import dev.gsm.features.general.configimport.PortableWaypointGroup
import dev.gsm.features.general.configimport.Reading
import dev.gsm.features.general.configimport.Refusal
import dev.gsm.features.general.configimport.Rule
import dev.gsm.features.general.configimport.RuleMerge
import dev.gsm.features.general.configimport.SKIP
import dev.gsm.features.general.configimport.SourceFile
import dev.gsm.features.general.configimport.SourceId
import dev.gsm.features.general.configimport.SourceValues
import dev.gsm.features.general.configimport.argb
import dev.gsm.features.general.configimport.asList
import dev.gsm.features.general.configimport.asMap
import dev.gsm.features.general.configimport.exactInt
import dev.gsm.features.general.configimport.fileName
import dev.gsm.features.general.configimport.finiteNumber
import dev.gsm.features.general.configimport.gsmSetting
import dev.gsm.features.general.configimport.int32
import dev.gsm.features.general.configimport.jsRound
import dev.gsm.features.general.configimport.keyName
import dev.gsm.features.general.configimport.mouseName
import dev.gsm.features.general.configimport.pathEndsWith
import dev.gsm.features.general.configimport.resolveIslandMode
import dev.gsm.features.hud.StatusBarKind
import dev.gsm.features.hud.StatusBars
import dev.gsm.features.hud.VanillaBar
import dev.gsm.features.inventory.ButtonAnchor
import dev.gsm.features.inventory.InventoryButtonsLogic
import dev.gsm.features.render.NoRenderParticles
import dev.gsm.util.stripFormatting
import java.util.Base64
import java.util.Locale
import java.util.regex.PatternSyntaxException
import kotlin.math.abs

internal object BlackAddonsSource : ConfigSource {
    override val id = SourceId.BLACKADDONS

    private const val EXTRAS_ADDON = "blackaddons-extras"
    private const val CHEAT_ADDON = "blackaddons-cheat"
    private const val CHEAT_FEATURES = "Cheat Features"
    private const val ADDON_FEATURES = "Other Addon Features"
    private const val CHAT_FILTERS = "Chat Filter Patterns"
    private const val MENTION_WORDS = "Mention Keywords"
    private const val CHAT_ACTIONS = "Chat Actions"
    private const val SHORTCUTS = "Shortcuts"
    private const val WAYPOINTS = "Waypoints"
    private const val WAYPOINT_TRIGGERS = "Waypoint Triggers"
    private const val LOCATION_ACTIONS = "Location Actions"
    private const val BUTTONS = "Inventory Buttons"
    private const val ACTION_PROFILE = "Action Profile "
    private const val ACTION_PROFILE_IN_USE = "Action Profile in Use"
    private const val DEFAULT_PROFILE = "default"

    private const val MAX_ENTRIES = 2000
    private const val MAX_NAME_LENGTH = 120
    private const val MAX_SHOWN_NAME_LENGTH = 32
    private const val MAX_SHOWN_NAMES = 5
    private const val MAX_PATTERN_LENGTH = 256
    private const val MAX_SKULL_LENGTH = 4096
    private const val MAX_WIDTH = 256.0
    private const val MAP_WIDTH = 128.0
    private const val GSM_MAP_WIDTH = 136.0
    private const val MAP_ROOM_WIDTH = 16.0
    private const val FULL_SCALE_HEIGHT = 540.0
    private const val DEFAULT_POPUP_SECONDS = 3.5
    private const val AREA_RADIUS = 2.0
    private const val OPAQUE = 0xFF000000.toInt()

    private val alwaysActive = setOf("Actions", "BlackaddonsChat", "Connection", "Notifications", "Scaling", "UiTheme", "FontSettings")
    private val switchedByPart = setOf("ScreenQol", "EntityQol")
    private val alwaysOnInGsm = setOf(
        "DungeonMap/Class-Based Borders", "DungeonMap/Limit Room Name Size", "DungeonMap/Hide Unknown Checkmark", "DungeonMap/Antialias Rooms",
        "DungeonMap/Debug Logging", "DungeonMap/Collect Unknown Room Data", "DungeonMap/Collect Unknown Room Snapshots",
        "DoorUtils/Only Next Door Has Key Color", "SimonSays/Show While Pattern Plays", "LeapMenu/Show Head", "LeapMenu/Tint Dead Players",
        "InventoryButtons/Hover Tooltip", "InventoryButtons/Skyblock Only",
    )

    private class HudSpot(
        val owner: String, val anchorX: String, val anchorY: String, val x: Double, val y: Double, val scale: Double = 1.0,
    )

    private val hudSpots = mapOf(
        "Dungeon Map" to HudSpot("DungeonMap", "LEFT", "MIDDLE", 70.0, -70.0, 1.331),
        "Performance HUD" to HudSpot("PerformanceHud", "LEFT", "TOP", 5.0, 5.0),
        "Skill Display" to HudSpot("SkillDisplay", "CENTER", "BOTTOM", 6.5, -83.0),
        "Health Bar" to HudSpot("StatBars", "CENTER", "BOTTOM", -49.5, -34.5),
        "Health Numbers" to HudSpot("StatBars", "CENTER", "BOTTOM", -65.0, -42.5),
        "Mana Bar" to HudSpot("StatBars", "CENTER", "BOTTOM", 53.5, -34.5),
        "Defence" to HudSpot("StatBars", "CENTER", "BOTTOM", -118.0, -2.0),
        "Vitality Bar" to HudSpot("StatBars", "CENTER", "BOTTOM", 137.0, -3.0),
        "Effective HP" to HudSpot("StatBars", "CENTER", "BOTTOM", -118.0, -15.0),
    )
    private val hudColumns = listOf("LEFT", "CENTER", "RIGHT")
    private val hudRows = listOf("TOP", "MIDDLE", "BOTTOM")

    private val knownFeatures by lazy { rules.mapTo(HashSet()) { it.from.substringBefore('/') } }

    private fun entries(value: Any?): List<Map<String, Any?>> = asList(value).orEmpty().take(MAX_ENTRIES).mapNotNull(::asMap)

    private fun isSettings(path: String, root: Map<String, Any?>): Boolean {
        val features = asList(root["features"])
        val huds = asList(root["huds"])
        if (fileName(path) == "blackaddons.json") return features != null || huds != null
        return huds != null && entries(features).any { it["id"] in knownFeatures && asMap(it["settings"]) != null }
    }

    private val actionFile = Regex("(?:^|/)blackaddons/actions/[^/]+\\.json$", RegexOption.IGNORE_CASE)
    private val actionLists = listOf("chatActions", "locationActions", "chatGroups", "shortcutGroups", "locationGroups")

    private fun isActionProfile(path: String, root: Map<String, Any?>): Boolean {
        if (root["id"] !is String || root["name"] !is String) return false
        return actionFile.containsMatchIn(path.replace('\\', '/')) || actionLists.any { asList(root[it]) != null } ||
            entries(root["shortcuts"]).any { asList(it["actions"]) != null }
    }

    private fun isButtons(path: String, profiles: List<Map<String, Any?>>): Boolean = profiles.any { profile ->
        asList(profile["buttons"]) != null &&
            (fileName(path) == "inventory_buttons.json" || entries(profile["buttons"]).any { "runs" in it && "scope" in it })
    }

    override fun read(file: SourceFile, registry: FeatureRegistry): Reading? {
        val root = asMap(file.json) ?: return null
        val profiles = asList(root["profiles"])
        return when {
            isSettings(file.path, root) -> Reading(settings(root))
            profiles != null && root["activeProfileId"] is String && pathEndsWith(file.path, "actions/profiles.json") ->
                Reading(mapOf(ACTION_PROFILE_IN_USE to ACTION_PROFILE + root["activeProfileId"]))
            profiles != null && isButtons(file.path, entries(profiles)) -> Reading(mapOf(BUTTONS to activeButtons(root)))
            isActionProfile(file.path, root) -> Reading(mapOf(CHAT_ACTIONS to root["name"], ACTION_PROFILE + root["id"] to root))
            else -> null
        }
    }

    private fun settings(root: Map<String, Any?>): Map<String, Any?> {
        val values = LinkedHashMap<String, Any?>()
        val addonFeatures = LinkedHashMap<String, MutableList<String>>()
        for (entry in entries(root["features"])) {
            val feature = (entry["id"] as? String)?.takeIf { it.isNotBlank() && it.length <= MAX_NAME_LENGTH } ?: continue
            if (!isOwn(entry)) {
                val section = if (entry["addon"] == CHEAT_ADDON) CHEAT_FEATURES else ADDON_FEATURES
                if (entry["enabled"] == true) addonFeatures.getOrPut(section) { mutableListOf() } += feature
                continue
            }
            if (feature !in alwaysActive) values[feature] = entry["enabled"] == true
            for ((name, value) in asMap(entry["settings"]).orEmpty().entries.take(MAX_ENTRIES)) {
                if (name.length <= MAX_NAME_LENGTH) values["$feature/$name"] = value
            }
        }
        for (hud in entries(root["huds"])) {
            val name = hud["name"] as? String ?: continue
            val spot = hudSpots[name] ?: continue
            if (isOwn(hud)) values[positionKey(spot, name)] = hud
        }
        return values + addonFeatures
    }

    private fun isOwn(entry: Map<String, Any?>) = entry["addon"] == null || entry["addon"] == EXTRAS_ADDON

    private fun activeButtons(root: Map<String, Any?>): List<Map<String, Any?>> {
        val profiles = entries(root["profiles"])
        val active = profiles.firstOrNull { it["id"] == root["activeProfile"] } ?: profiles.firstOrNull()
        return entries(active?.get("buttons"))
    }

    private fun isOn(src: SourceValues, path: String, fallback: Boolean = false): Boolean = src[path] as? Boolean ?: fallback

    private fun ifFeatureOn(feature: String): Convert = { v, src, _ -> if (v is Boolean) v && src[feature] == true else SKIP }

    private fun feature(from: String, vararg targets: String): List<Rule> = targets.map { Rule(from, it) }

    private fun section(from: String, feature: String, vararg settings: String): List<Rule> =
        listOf(Rule(from, feature, Converters.ifTrue(true))) + settings.map { Rule(from, "$feature.$it") }

    private fun part(feature: String, name: String, target: String, vararg settings: String): List<Rule> {
        val read = ifFeatureOn(feature)
        return listOf(Rule("$feature/$name", target, Converters.whenOn(read, true))) + settings.map { Rule("$feature/$name", "$target.$it", read) }
    }

    private fun whileOn(from: String, to: String, value: (SourceValues) -> Any?): Rule =
        Rule(from, to, { v, src, _ -> if (v == true) value(src) else SKIP })

    private fun settled(from: String, to: String, value: (SourceValues) -> Boolean): Rule = whileOn(from, to, value).copy(merge = RuleMerge.COMBINE)

    private fun explicit(from: String, to: String, value: (SourceValues) -> Boolean): Rule = whileOn(from, to, value).copy(carriesOff = true)

    private val color: Convert = { v, src, context ->
        val plain = asMap(v)?.get("color") ?: v
        if (plain is String) Converters.hexColor(HexOrder.RGBA)(plain, src, context) else int32(plain) ?: SKIP
    }
    private val opaque: Convert = { v, src, context -> (color(v, src, context) as? Int)?.let { it or OPAQUE } ?: SKIP }

    private fun colorWhen(shown: (SourceValues) -> Boolean): Convert = { v, src, context -> if (shown(src)) color(v, src, context) else SKIP }

    private fun boundKey(v: Any?): String? {
        val binding = asMap(v)
        val key = if (binding == null) v else binding["key"]
        val code = exactInt(key) ?: (key as? String)?.toIntOrNull()
        val name = when {
            binding?.get("type") == "MOUSE" && code != null -> mouseName(code)
            code != null -> keyName(code)
            else -> (key as? String)?.lowercase(Locale.ROOT)
        }
        return name?.takeIf { it.startsWith("key.") && it != "key.keyboard.unknown" }
    }

    private val key: Convert = { v, _, _ -> boundKey(v) ?: SKIP }

    private fun positionKey(spot: HudSpot, name: String) = "${spot.owner}/$name Position"

    private fun position(name: String, to: String, size: Double = 1.0, shown: (SourceValues) -> Boolean = { true }): Rule {
        val spot = hudSpots.getValue(name)
        return Rule(positionKey(spot, name), to, { v, src, context ->
            if (shown(src)) moved(asMap(v).orEmpty(), spot, hudFactor(src, context), size) else SKIP
        })
    }

    private fun moved(hud: Map<String, Any?>, spot: HudSpot, factor: Double, size: Double): Any {
        val anchorX = hud["anchorX"] ?: "LEFT"
        val anchorY = hud["anchorY"] ?: "TOP"
        val column = hudColumns.indexOf(anchorX)
        val row = hudRows.indexOf(anchorY)
        val x = finiteNumber(hud["offsetX"] ?: hud["x"])
        val y = finiteNumber(hud["offsetY"] ?: hud["y"])
        if (column < 0 || row < 0 || x == null || y == null) return SKIP
        val scale = ((finiteNumber(hud["scaleX"]) ?: 1.0) + (finiteNumber(hud["scaleY"]) ?: 1.0)) / 2.0
        val untouched = anchorX == spot.anchorX && anchorY == spot.anchorY && same(x, spot.x) && same(y, spot.y) && same(scale, spot.scale)
        if (untouched) return SKIP
        return HudHelper.at(x * factor, y * factor, scale * factor * size, HudAnchor.entries[row * hudColumns.size + column])
    }

    private fun same(a: Double, b: Double) = abs(a - b) < 0.01

    private fun hudFactor(src: SourceValues, context: ConversionContext): Double {
        val chosen = (finiteNumber(src["Scaling/HUD Scale"]) ?: 1.0).coerceIn(0.5, 2.0)
        val automatic = if (isOn(src, "Scaling/Auto Scale", true)) (context.screen.height / FULL_SCALE_HEIGHT).coerceIn(0.5, 2.0) else 1.0
        return chosen * automatic
    }

    private fun footerItems(src: SourceValues): List<String> = buildList {
        for (item in listOf("Score", "Secrets", "Crypts", "Deaths")) if (isOn(src, "DungeonMap/Show $item", true)) add(item)
        if ((src["DungeonMap/Bonus Style"] ?: "Custom Icons") != "Off") add("Bonuses")
    }

    private val mapBackground: Convert = { v, src, context ->
        val base = color(v, src, context) as? Int
        if (base == null) {
            SKIP
        } else {
            fun share(name: String) = ((finiteNumber(src["DungeonMap/$name"]) ?: 0.0) / 100.0).coerceIn(0.0, 1.0)
            val darkness = share("Background Darkness")
            val under = (base ushr 24) / 255.0 * (1.0 - darkness)
            val alpha = darkness + under
            fun channel(shift: Int) = if (alpha == 0.0) 0.0 else (base ushr shift and 0xFF) * under / alpha
            argb(alpha * (1.0 - share("Background Transparency")) * 255.0, channel(16), channel(8), channel(0))
        }
    }

    private fun usesClassColors(src: SourceValues) =
        src["DungeonMap"] == true && (isOn(src, "DungeonMap/Class-Based Borders") || isOn(src, "DungeonMap/Class-Based Names"))

    private val roomTexts = mapOf("Secrets" to "secrets", "Room Name" to "name", "Room Name + Secrets" to "name and secrets")

    private fun dungeonMapRules(): List<Rule> = buildList {
        fun map(name: String, setting: String, convert: Convert? = null) = add(Rule("DungeonMap/$name", "dungeon_map.$setting", convert))
        addAll(feature("DungeonMap", "dungeon_map"))
        map("Hide In Boss", "hide_in_boss")
        map("Boss Peek Keybind", "boss_peek_key", key)
        map("Player Names", "player_names", Converters.map(mapOf("Off" to "never", "Holding Leap" to "holding leap", "Always" to "always")))
        map("Text Scale", "room_text_scale", Converters.num)
        map("Checkmark Scale", "checkmark_scale", Converters.num)
        map("Player Head Scale", "marker_scale", Converters.num)
        map("Player Name Scale", "name_scale", Converters.num)
        map("Checkmark Style", "show_checkmarks", Converters.map(mapOf("Checkmarks" to true)))
        add(explicit("DungeonMap", "dungeon_map.show_room_labels") { it["DungeonMap/Checkmark Style"] != "Checkmarks" })
        map("Checkmark Style", "room_text", Converters.map(roomTexts))
        map("Center Checkmark", "center_checkmarks", { v, src, _ -> if (src["DungeonMap/Checkmark Style"] == "Checkmarks") v else SKIP })
        map("Corner Radius", "room_radius", Converters.num)
        map("Door Width", "door_width", Converters.scale(1.0 / MAP_ROOM_WIDTH))
        map("Background", "background_color", mapBackground)
        map("Border Color", "border_color", color)
        add(Rule("DungeonMap", "dungeon_map.show_border", { v, src, context ->
            val border = color(src["DungeonMap/Border Color"], src, context) as? Int
            if (v == true && border != null) border ushr 24 > 0 else SKIP
        }, carriesOff = true))
        map("Border Width", "border_width", Converters.num)
        map("Class-Based Names", "class_colored_names")
        map("Marker Color", "self_color", colorWhen { isOn(it, "DungeonMap/Custom Marker") })
        for ((room, target) in listOf(
            "Unopened" to "unexplored", "Blood" to "blood", "Fairy" to "fairy", "Miniboss" to "yellow", "Puzzle" to "puzzle",
            "Trap" to "trap", "Normal" to "normal", "Entrance" to "entrance",
        )) map("$room Room", "${target}_color", color)
        for (door in listOf("Unopened", "Blood", "Wither", "Normal", "Entrance")) {
            map("$door Door", "${door.lowercase(Locale.ROOT)}_door_color", color)
        }
        add(explicit("DungeonMap", "dungeon_map.show_score_footer") { isOn(it, "DungeonMap/Extra Info", true) && footerItems(it).isNotEmpty() })
        add(whileOn("DungeonMap/Extra Info", "dungeon_map.footer_items") { footerItems(it).ifEmpty { SKIP } })
        map("Show Needed Secrets", "footer_secrets", Converters.ifTrue("Found / Needed"))
        add(Rule("DungeonMap/Show Needed Secrets", "dungeon_score.needed_style", Converters.ifTrue("Total")))
        add(Rule("DungeonMap/Assume Mimic Bonus", "dungeon_score.assume_mimic"))
        add(Rule("DungeonMap/Assume Prince Bonus", "dungeon_score.assume_prince"))
        for (name in listOf("Archer", "Berserk", "Healer", "Mage", "Tank")) {
            add(Rule("DungeonMap/$name", "dungeon_class_colors.${name.lowercase(Locale.ROOT)}_color", colorWhen(::usesClassColors)))
        }
        add(position("Dungeon Map", "dungeon_map.map_hud", size = MAP_WIDTH / GSM_MAP_WIDTH))
    }

    private fun leapKey(mode: String): Convert = { v, src, _ ->
        if ((src["LeapMenu/Keybind Mode"] ?: "Corners") == mode) boundKey(v).orEmpty() else ""
    }

    private val leapSorting = mapOf("A-Z Class" to "class", "A-Z Name" to "alphabetical", "Custom" to "custom", "None" to "menu order")

    private fun leapRules(): List<Rule> = buildList {
        fun leap(name: String, setting: String, convert: Convert? = null) = add(Rule("LeapMenu/$name", "spirit_leap.$setting", convert))
        addAll(feature("LeapMenu", "spirit_leap"))
        leap("Sorting", "sort", { v, _, _ -> leapSorting[v] ?: if (v == "Odin") Refusal("gsm has no odin sorting") else SKIP })
        leap("Custom Order", "custom_order", { v, _, _ -> texts(v).joinToString(", ").ifEmpty { SKIP } })
        add(explicit("LeapMenu", "spirit_leap.show_room_name") { isOn(it, "LeapMenu/Show Location", true) })
        leap("Scale", "menu_scale", Converters.num)
        leap("Show Last Door Opener", "door_opener")
        for ((index, corner) in listOf("Top Left", "Top Right", "Bottom Left", "Bottom Right").withIndex()) {
            leap(corner, "slot_${index + 1}", leapKey("Corners"))
        }
        for (name in listOf("Archer", "Berserk", "Healer", "Mage", "Tank")) leap(name, "class_${name.lowercase(Locale.ROOT)}", leapKey("Class"))
        leap("Map Leap", "map_leap")
        add(explicit("LeapMenu", "spirit_leap.party_chat") {
            isOn(it, "LeapMenu/Leap Announce") && (it["LeapMenu/Leap Message"] as? String)?.isBlank() != true
        })
        leap("Leap Message", "party_message", Converters.text)
        leap("Hide Players", "hide_after_leap")
        leap("Hide Time", "hide_seconds", Converters.num)
    }

    private val doorFill = mapOf("Outline" to false, "Fill" to true, "Filled Outline" to true)

    private fun boxesDoors(src: SourceValues) = src["DoorUtils"] == true && isOn(src, "DoorUtils/Box Doors", true)

    private fun simonAlert(vararg names: String): Convert = { v, src, _ ->
        val alerts = src["SimonSays"] == true && isOn(src, "SimonSays/Alerts Enabled", true)
        if (v is Boolean) alerts && names.any { isOn(src, "SimonSays/$it", true) } else SKIP
    }

    private val simonSize: Convert = { _, src, _ ->
        ((finiteNumber(src["SimonSays/Highlight Width"]) ?: 1.0) + (finiteNumber(src["SimonSays/Highlight Height"]) ?: 1.0)) / 2.0
    }

    private fun dungeonHelperRules(): List<Rule> = buildList {
        add(whileOn("DoorUtils", "dungeon_highlights") { if (boxesDoors(it)) true else SKIP })
        add(Rule("DoorUtils", "dungeon_highlights.highlights[Wither and Blood Doors]", { _, src, _ -> boxesDoors(src) }))
        add(whileOn("DoorUtils", "dungeon_highlights.filled") { src ->
            doorFill[src["DoorUtils/Door Box Mode"]].takeIf { boxesDoors(src) } ?: SKIP
        }.copy(carriesOff = true))
        add(Rule("DoorUtils/No Key Color", "dungeon_highlights.locked_door_color", opaque))
        add(Rule("DoorUtils/Has Key Color", "dungeon_highlights.openable_door_color", opaque))
        addAll(section("KeyTimer", "dungeon_highlights", "key_countdown"))
        add(Rule("KeyTimer", "dungeon_highlights.highlights[Dropped Keys]", Converters.ifTrue(true)))
        addAll(section("SimonSays", "device_solvers", "solvers[Simon Says]"))
        add(Rule("SimonSays/Block Wrong Clicks", "device_solvers.simon_block_wrong", ifFeatureOn("SimonSays")))
        add(Rule("SimonSays/First Color", "device_solvers.next_color", color))
        add(Rule("SimonSays/Second Color", "device_solvers.second_color", color))
        add(Rule("SimonSays/Other Color", "device_solvers.later_color", color))
        add(Rule("SimonSays/Highlight Width", "device_solvers.simon_size", simonSize))
        add(Rule("SimonSays/SS Break Alert", "device_solvers.simon_break_party", simonAlert("SS Break Alert")))
        add(Rule("SimonSays/Alerts Enabled", "device_solvers.simon_break_alert", simonAlert("Show Title", "Alert Sound")))
        add(Rule("SimonSays/Print SS Time In Chat", "device_solvers.simon_time", simonAlert("Print SS Time In Chat")))
    }

    private fun text(entry: Any?): String? = (entry as? String ?: asMap(entry)?.get("value") as? String)?.trim()?.ifEmpty { null }

    private fun texts(list: Any?): List<String> = asList(list).orEmpty().take(MAX_ENTRIES).mapNotNull(::text)

    private fun unlessRunning(feature: String, value: (Any?, SourceValues) -> Any?): Convert = { v, src, context ->
        if (context.registry[feature]?.enabled == true) SKIP else value(v, src)
    }

    private fun chatRules(): List<Rule> = buildList {
        addAll(CHAT_TOOL_SECTIONS.rules("ChatCopy", listOf("copy_ctrl_click")))
        addAll(CHAT_TOOL_SECTIONS.rules("ChatHistory", emptyList()))
        add(Rule("ChatHistory/History Length", "chat_tools.history_lines", Converters.num))
        add(Rule("ChatHistory/Keep On Disconnect", "chat_tools.keep_on_disconnect", { v, src, _ ->
            if (v is Boolean) src["ChatHistory"] == true && (v || isOn(src, "ChatHistory/Keep On Restart")) else SKIP
        }))
        add(Rule("ChatHistory/Save Sent Messages", "chat_tools.keep_sent_messages", ifFeatureOn("ChatHistory")))
        addAll(part("ChatHistory", "Keep On Restart", "chat_logs", "restore_on_launch"))
        addAll(CHAT_TOOL_SECTIONS.rules("SmoothChat", emptyList()))
        add(Rule("SmoothChat/Fade In Messages", "chat_tools.fade_in", ifFeatureOn("SmoothChat")))
        add(Rule("SmoothChat/Fade Time", "chat_tools.fade_time", Converters.num))
        add(Rule("SmoothChat/Smooth Scrolling", "chat_tools.smooth_scroll", ifFeatureOn("SmoothChat")))

        addAll(section("ChatMentions", "chat_ruleset", "mentions"))
        add(settled("ChatMentions", "chat_ruleset.own_name") { isOn(it, "ChatMentions/Your Name", true) })
        add(Rule("ChatMentions/Keywords", "chat_ruleset.words", { v, _, _ -> texts(v).filter { ',' !in it }.joinToString(", ").ifEmpty { SKIP } }))
        add(Rule("ChatMentions/Highlight Color", "chat_ruleset.highlight_color", opaque))
        add(Rule("ChatMentions/Highlight Word Only", "chat_ruleset.highlight_style", Converters.ifTrue("Word", "Whole Line")))
        add(Rule("ChatMentions/Play Sound", "chat_ruleset.sound", ifFeatureOn("ChatMentions")))

        add(Rule("ChatVisualFilters", "chat_ruleset", { v, src, context -> if (v == true && carriesAllFilters(src, context)) true else SKIP }))
        for (from in listOf("ChatVisualFilters/Patterns", CHAT_ACTIONS)) {
            val found = if (from == CHAT_ACTIONS) ::chatAlerts else ::chatFilters
            add(Rule(from, "chat_ruleset", { _, src, _ -> if (found(src).kept.isNotEmpty()) true else SKIP }))
            add(Rule(from, "chat_ruleset.rules", { _, src, context -> mergedRules(src, context).rules?.let(ChatRuleCodec::encode) ?: SKIP }))
        }

        addAll(section("CompactChat", "chat_filter", "compact_duplicates", "stack_duplicates"))
        add(Rule("CompactChat/Consecutive Only", "chat_filter.consecutive_only", ifFeatureOn("CompactChat")))
        for (list in listOf("hide", "built_in")) {
            add(Rule("CompactChat", "chat_filter.$list", unlessRunning("chat_filter") { v, _ -> if (v == true) emptyList<String>() else SKIP }))
        }

        addAll(feature("ChatNameMenu", "chat_name_menu", "chat_name_menu.right_click"))
        addAll(feature("ChatTabs", "chat_tabs"))
        add(Rule("ChatTabs/Route Messages", "chat_tabs.route_messages"))
        add(explicit("ChatTabs", "chat_tabs.all_ignores_other_tabs") { isOn(it, "ChatTabs/All Tab Ignores Channels", true) })
        add(Rule("ChatTabs/Follow Chat Channel", "chat_tabs.follow_chat_channel"))
        addAll(section("QuickJoin", "shortcuts", "instance_commands"))
    }

    private fun filtersParticles(src: SourceValues) = src["ParticleHider"] == true && isOn(src, "ParticleHider/Filter by Type")

    private fun renderRules(): List<Rule> = buildList {
        addAll(part("ScreenQol", "Remove Fire Overlay", "no_render", "overlays[Fire]"))
        addAll(part("ScreenQol", "Hide Status Effects", "no_render", "overlays[Status Effect Icons]", "menus[Effects in Inventory]"))
        addAll(part("ScreenQol", "Disable Night Vision", "no_render", "overlays[Night Vision]"))
        addAll(part("ScreenQol", "Disable Tutorial Toasts", "no_render", "menus[Tutorial and Recipe Toasts]"))
        addAll(part("ScreenQol", "Disable Unsecure Chat Toast", "no_render", "menus[Insecure Chat Toast]"))
        addAll(part("ScreenQol", "Confirm Disconnect", "leave_confirm", "confirm_disconnect"))
        addAll(part("EntityQol", "Hide Entity Fire", "no_render", "world[Fire on Entities]"))
        addAll(part("EntityQol", "Hide Armor", "no_render", "players[Own Armor]", "players[Other Players Armor]"))
        addAll(part("EntityQol", "Hide Stuck Arrows and Stingers", "no_render", "players[Stuck Arrows and Stingers]"))
        add(whileOn("ParticleHider", "no_render") { if (filtersParticles(it)) true else SKIP })
        add(Rule("ParticleHider/Hidden Particle Types", "no_render.particle_types", { v, src, context ->
            val ids = texts(v).map { it.lowercase(Locale.ROOT).removePrefix("minecraft:") }.filterTo(HashSet(), particleId::matches)
            if (ids.isEmpty() || !filtersParticles(src)) SKIP else NoRenderParticles.format(NoRenderParticles.parse(context.text("no_render.particle_types")) + ids)
        }))
        addAll(feature("Fullbright", "fullbright"))
    }

    private val particleId = Regex("[a-z0-9_:./-]{1,64}")

    private fun showsBars(src: SourceValues) = isOn(src, "StatBars/Health Bar", true) || isOn(src, "StatBars/Mana Bar", true)

    private fun stat(src: SourceValues, name: String, fallback: Boolean = true) = isOn(src, "StatBars/$name", fallback)

    private fun shownBars(src: SourceValues): List<String> = buildList {
        val bars = showsBars(src)
        val health = stat(src, "Health Numbers")
        val mana = stat(src, "Mana Numbers")
        val defense = stat(src, "Defence Text")
        if (bars) {
            if (health || stat(src, "Health Bar")) add("Health")
            if (mana || stat(src, "Mana Bar")) add("Mana")
            if (defense) add("Defense")
        } else if (health || mana || defense) {
            add("Stats Text")
        }
        if (stat(src, "Vitality Bar", false) || bars && stat(src, "Vitality Numbers")) add("Vitality")
        if (stat(src, "Effective HP", false)) add("Effective Health")
    }

    private fun showsNumbers(src: SourceValues) = listOf("Health" to true, "Mana" to true, "Vitality" to false).any { (name, shown) ->
        stat(src, "$name Bar", shown) && stat(src, "$name Numbers")
    }

    private fun hiddenVanillaParts(src: SourceValues): List<String> = buildList {
        for (bar in listOf("Hearts", "Hunger", "Armor")) if (stat(src, "Hide Vanilla $bar")) add(bar)
        if (stat(src, "Hide Action Bar Stats")) add("Action Bar Stats")
    }

    private fun hudRules(): List<Rule> = buildList {
        addAll(feature("StatBars", "status_bars"))
        for (bar in StatusBarKind.entries.map(StatusBarKind::label) + StatusBars.STATS_TEXT + StatusBars.EFFECTIVE_HEALTH) {
            add(settled("StatBars", "status_bars.bars[$bar]") { bar in shownBars(it) })
        }
        for (part in VanillaBar.entries.map(VanillaBar::label) + StatusBars.ACTION_BAR_STATS) {
            add(settled("StatBars", "status_bars.hide[$part]") { part in hiddenVanillaParts(it) })
        }
        add(settled("StatBars", "status_bars.numbers", ::showsNumbers))
        add(Rule("StatBars/Bar Width", "status_bars.width", Converters.num))
        for ((name, target) in listOf(
            "Health" to "health", "Mana" to "mana", "Defence" to "defense", "Vitality" to "vitality", "Overflow" to "overflow_mana",
        )) add(Rule("StatBars/$name Color", "status_bars.${target}_color", color))
        for ((name, target) in listOf(
            "Health Bar" to "health", "Mana Bar" to "mana", "Defence" to "defense", "Vitality Bar" to "vitality", "Effective HP" to "effective_health",
        )) add(position(name, "status_bars.$target"))
        add(position("Health Numbers", "status_bars.stats") { !showsBars(it) })

        addAll(feature("SkillDisplay", "skill_progress"))
        add(Rule("SkillDisplay", "skill_progress.show_hud", Converters.ifTrue(true)))
        add(Rule("SkillDisplay/Skill Icon", "skill_progress.show_icon"))
        add(Rule("SkillDisplay/Color", "skill_progress.skill_color", color))
        add(Rule("SkillDisplay/Hide From Action Bar", "skill_progress.hide_action_bar_xp"))
        add(Rule("SkillDisplay/Fade Time", "skill_progress.hide_after", Converters.num))
        add(position("Skill Display", "skill_progress.hud"))

        addAll(feature("PerformanceHud", "system_info_hud"))
        for (line in listOf("fps", "ping", "tps")) add(Rule("PerformanceHud", "system_info_hud.show_$line", Converters.ifTrue(true)))
        for (line in listOf("coords", "facing")) add(settled("PerformanceHud", "system_info_hud.show_$line") { false })
        add(position("Performance HUD", "system_info_hud.system_hud"))

        add(Rule("Notifications/Duration", "popup_alerts.duration_sec", { v, _, _ ->
            finiteNumber(v)?.takeIf { it > 0.0 && it != 1.0 }?.let { it * DEFAULT_POPUP_SECONDS } ?: SKIP
        }))
    }

    private fun inventoryRules(): List<Rule> = buildList {
        add(Rule("InventoryButtons", "inventory_buttons", { v, src, _ -> if (v == true && inventoryButtons(src).leftOut.isNotEmpty()) SKIP else v }))
        add(Rule("InventoryButtons/Edit Key", "inventory_buttons.edit_key", key))
        add(Rule(BUTTONS, "inventory_buttons.only_inventory", unlessRunning("inventory_buttons") { v, src ->
            val global = entries(v).filter { it["scope"] != "TITLE" }
            src["InventoryButtons"] != false && global.isNotEmpty() && global.none { it["scope"] == "ALL_CONTAINERS" }
        }))
        add(whileOn("StorageOverlay", "storage_overlay") { if (isOn(it, "StorageOverlay/Storage Browser", true)) true else SKIP })
        add(Rule("StorageOverlay/Pages Per Row", "storage_overlay.columns", Converters.num))
    }

    override val rules: List<Rule> =
        dungeonMapRules() + leapRules() + dungeonHelperRules() + chatRules() + renderRules() + hudRules() + inventoryRules()

    private class Carried<T>(val kept: List<T>, val leftOut: Map<String, List<String>>)

    private class Carrying<T> {
        private val kept = mutableListOf<T>()
        private val leftOut = LinkedHashMap<String, MutableList<String>>()

        fun keep(item: T) {
            kept += item
        }

        fun leaveOut(reason: String, name: String) {
            leftOut.getOrPut(reason) { mutableListOf() } += name
        }

        fun done() = Carried(kept, leftOut)
    }

    private const val TOO_LONG = "they are longer than $MAX_PATTERN_LENGTH characters"
    private const val BROKEN_REGEX = "their regex is broken"
    private const val NO_ROOM = "gsm keeps ${ChatRuleCodec.MAX_RULES} chat rules"
    private const val RUNS_ON_CHAT = "they run steps on their own when a message shows"
    private const val ONLY_IN_AREAS = "they only work in some areas"
    private const val NO_TITLE = "gsm alerts need a title without captured text"
    private const val MANY_STEPS = "they run more than one command, wait or click"
    private const val SENDS_TEXT = "they send chat text instead of a command"
    private const val WORDS_INSIDE = "gsm only adds typed words at the end of a command"
    private const val NEEDS_ARGUMENTS = "their key would run a command that needs typed arguments"
    private const val BUTTON_ACTION = "they run an action instead of one command"
    private const val RUNS_ON_MOVE = "gsm does nothing on its own when you get there"
    private const val NO_ISLAND = "they are not tied to an island"
    private const val UNKNOWN_ISLAND = "gsm does not know their island"
    private const val ONLY_IN_PHASES = "they only show in some dungeon phases"
    private const val HAS_COMMA = "gsm splits words at commas"
    private const val NO_CHEATS = "gsm has no cheats or automation"
    private const val OTHER_ADDON = "gsm only reads blackaddons and its extras"

    private val matchModes = mapOf("Starts With" to RuleMatch.STARTS_WITH, "Exact" to RuleMatch.EXACT, "Regex" to RuleMatch.REGEX)

    private fun problem(rule: ChatRule): String? {
        if (rule.match.length > MAX_PATTERN_LENGTH) return TOO_LONG
        if (rule.mode != RuleMatch.REGEX) return null
        return try {
            Regex(rule.match)
            null
        } catch (_: PatternSyntaxException) {
            BROKEN_REGEX
        }
    }

    private fun chatFilters(src: SourceValues): Carried<ChatRule> {
        val carrying = Carrying<ChatRule>()
        val patterns = if (src["ChatVisualFilters"] == true) asList(src["ChatVisualFilters/Patterns"]).orEmpty().take(MAX_ENTRIES) else emptyList()
        for (entry in patterns) {
            val options = asMap(entry).orEmpty()
            val pattern = (entry as? String ?: options["value"] as? String)?.takeIf(String::isNotBlank) ?: continue
            val rule = ChatRule(pattern, matchModes[options["match"]] ?: RuleMatch.CONTAINS, options["case"] == "Match Case")
            val problem = problem(rule)
            if (problem == null) carrying.keep(rule) else carrying.leaveOut(problem, pattern)
        }
        return carrying.done()
    }

    private fun carriesAllFilters(src: SourceValues, context: ConversionContext): Boolean {
        val filters = chatFilters(src)
        return filters.kept.isNotEmpty() && filters.leftOut.isEmpty() && mergedRules(src, context).working.containsAll(filters.kept)
    }

    private fun chatAlerts(src: SourceValues): Carried<ChatRule> {
        val carrying = Carrying<ChatRule>()
        val profile = actionProfile(src)
        val groups = groups(profile["chatGroups"])
        for (action in entries(profile["chatActions"])) {
            val pattern = (action["pattern"] as? String)?.takeIf(String::isNotBlank) ?: continue
            if (!runs(action, groups)) continue
            val title = (action["title"] as? String)?.trim().orEmpty()
            val rule = ChatRule(
                pattern, if (action["isRegex"] == true) RuleMatch.REGEX else RuleMatch.CONTAINS, action["isRegex"] == true,
                RuleAction.ALERT, title, (action["soundId"] as? String).orEmpty().isNotBlank(),
            )
            val problem = when {
                steps(action).isNotEmpty() -> RUNS_ON_CHAT
                groups[action["groupId"]]?.let(::isLimited) == true -> ONLY_IN_AREAS
                title.isEmpty() || capture.containsMatchIn(title) -> NO_TITLE
                else -> problem(rule)
            }
            if (problem == null) carrying.keep(rule) else carrying.leaveOut(problem, nameOf(action, pattern))
        }
        return carrying.done()
    }

    private val capture = Regex("\\{\\w+}")

    private class MergedRules(val rules: List<ChatRule>?, val working: Set<ChatRule>, val noRoom: List<ChatRule>)

    private fun mergedRules(src: SourceValues, context: ConversionContext): MergedRules {
        val stored = (gsmSetting(context.registry, "chat_ruleset.rules")?.value as? String)?.let(ChatRuleCodec::decode).orEmpty()
        val owned = stored.mapTo(HashSet()) { it.copy(enabled = true) }
        val carried = (chatFilters(src).kept + chatAlerts(src).kept).filterTo(LinkedHashSet()) { it !in owned }
        val current = ChatRuleCodec.decode(context.text("chat_ruleset.rules"))
        val seen = current.mapTo(HashSet()) { it.copy(enabled = true) }
        val merged = current + carried.filter(seen::add)
        val room = maxOf(ChatRuleCodec.MAX_RULES, current.size)
        val kept = merged.take(room)
        return MergedRules(kept.takeIf { it.any(carried::contains) }, kept.filterTo(HashSet(), ChatRule::enabled), merged.drop(room))
    }

    private fun actionProfile(src: SourceValues): Map<String, Any?> {
        val profiles = src.keys.filter { it.startsWith(ACTION_PROFILE) && it != ACTION_PROFILE_IN_USE }
        val active = src[ACTION_PROFILE_IN_USE]
        val used = profiles.find { it == active } ?: profiles.singleOrNull() ?: profiles.find { it == ACTION_PROFILE + DEFAULT_PROFILE }
        return used?.let { asMap(src[it]) }.orEmpty()
    }

    private fun groups(list: Any?): Map<Any?, Map<String, Any?>> = entries(list).filter { it["id"] is String }.associateBy { it["id"] }

    private fun runs(action: Map<String, Any?>, groups: Map<Any?, Map<String, Any?>>): Boolean =
        action["enabled"] != false && groups[action["groupId"]]?.get("enabled") != false

    private val phaseFilters = listOf("inDungeonFilter", "floorFilter", "inBossFilter", "phaseFilter")

    private fun isLimited(group: Map<String, Any?>) = !asList(group["areaFilters"]).isNullOrEmpty() || hasPhases(group)

    private fun hasPhases(group: Map<String, Any?>) = phaseFilters.any { group[it] != null }

    private fun steps(action: Map<String, Any?>): List<Map<String, Any?>> = entries(action["actions"]).filter { it["enabled"] != false }

    private fun nameOf(entry: Map<String, Any?>, fallback: String): String = (entry["name"] as? String)?.takeIf(String::isNotBlank) ?: fallback

    private val argument = Regex("\\{(args|\\d{1,3})}")
    private val lastArguments = Regex("(?:\\s+\\{(?:args|\\d{1,3})})+$")

    private class ShortcutCommand(val text: String, val needsWords: Boolean)

    private fun onlyCommand(shortcut: Map<String, Any?>): Any {
        val step = steps(shortcut).singleOrNull() ?: return Refusal(MANY_STEPS)
        if (step["type"] != "SEND_MESSAGE" || (finiteNumber(step["delaySeconds"]) ?: 0.0) != 0.0) return Refusal(MANY_STEPS)
        val message = (step["message"] as? String)?.trim().orEmpty()
        if (!message.startsWith("/")) return Refusal(SENDS_TEXT)
        val command = lastArguments.replace(message.removePrefix("/"), "")
        val words = argument.findAll(message).map { it.groupValues[1] }.toList()
        val inOrder = words == listOf("args") || words == words.indices.map(Int::toString)
        if (!inOrder || argument.containsMatchIn(command)) return Refusal(WORDS_INSIDE)
        return ShortcutCommand(command, needsWords = words.any { it != "args" })
    }

    private fun shortcutKey(shortcut: Map<String, Any?>): String? =
        boundKey(shortcut["key"] ?: mapOf("type" to shortcut["keyType"], "key" to shortcut["keyCode"]))

    private fun shortcuts(src: SourceValues): Carried<Any> {
        val carrying = Carrying<Any>()
        val profile = actionProfile(src)
        val groups = groups(profile["shortcutGroups"])
        for (shortcut in entries(profile["shortcuts"])) {
            val alias = (shortcut["alias"] as? String)?.trim().orEmpty()
            val key = shortcutKey(shortcut)
            if (!runs(shortcut, groups) || steps(shortcut).isEmpty() || alias.isEmpty() && key == null) continue
            val name = nameOf(shortcut, alias.ifEmpty { "unnamed" })
            val command = if (groups[shortcut["groupId"]]?.let(::isLimited) == true) Refusal(ONLY_IN_AREAS) else onlyCommand(shortcut)
            if (command is Refusal) {
                carrying.leaveOut(command.reason, name)
                continue
            }
            command as ShortcutCommand
            if (alias.isNotEmpty()) carrying.keep(PortableShortcut(alias, command.text))
            if (key != null) {
                if (command.needsWords) carrying.leaveOut(NEEDS_ARGUMENTS, name) else carrying.keep(PortableHotkey(key, command.text))
            }
        }
        return carrying.done()
    }

    private fun waypointGroups(src: SourceValues): Carried<PortableWaypointGroup> {
        val carrying = Carrying<PortableWaypointGroup>()
        val profile = actionProfile(src)
        val groups = groups(profile["waypointGroups"])
        for ((groupId, points) in runningWaypoints(profile).filter(::isShown).groupBy { it["groupId"] }) {
            val group = groups[groupId].orEmpty()
            val areas = asList(group["areaFilters"]).orEmpty().filterIsInstance<String>()
            val islands = areas.mapNotNull(::resolveIslandMode).distinct()
            val problem = when {
                hasPhases(group) -> ONLY_IN_PHASES
                areas.isEmpty() -> NO_ISLAND
                islands.isEmpty() -> UNKNOWN_ISLAND
                else -> null
            }
            if (problem != null) {
                points.forEach { carrying.leaveOut(problem, nameOf(it, "unnamed")) }
                continue
            }
            for (island in islands) carrying.keep(PortableWaypointGroup(nameOf(group, ""), island, waypoints = points.mapNotNull(::waypoint)))
        }
        return carrying.done()
    }

    private fun runningWaypoints(profile: Map<String, Any?>): List<Map<String, Any?>> {
        val groups = groups(profile["waypointGroups"])
        return entries(profile["waypoints"]).filter { runs(it, groups) }
    }

    private fun hasTrigger(point: Map<String, Any?>) = entries(point["actions"]).any { trigger ->
        val shows = listOf("title", "soundId").any { !(trigger[it] as? String).isNullOrBlank() }
        trigger["enabled"] != false && (shows || steps(trigger).isNotEmpty())
    }

    private fun isShown(point: Map<String, Any?>) = point["showShape"] != false || point["showText"] != false || point["showBeacon"] == true

    private fun waypoint(point: Map<String, Any?>): PortableWaypoint? {
        val (x, y, z) = listOf("x", "y", "z").map { finiteNumber(point[it] ?: 0.0) ?: return null }
        val radius = finiteNumber(point["radius"])?.takeIf { it >= AREA_RADIUS && point["showShape"] != false }
        return PortableWaypoint(
            x, y, z, point["name"] as? String,
            color = int32(point["colorRgb"])?.toLong(), showLabel = point["showText"] != false, radius = radius ?: 0.0,
        )
    }

    private val textureHash = Regex("[0-9a-f]{40,64}")

    private fun buttonIcon(raw: Any?): String? {
        val icon = (raw as? String)?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_SKULL_LENGTH } ?: return null
        if (!icon.startsWith("skull:", ignoreCase = true)) return icon.substringBefore('[')
        val skin = icon.substringAfter(':')
        if (textureHash.matches(skin)) return skin
        val textures = try {
            Base64.getDecoder().decode(skin).decodeToString()
        } catch (_: IllegalArgumentException) {
            return null
        }
        return textureHash.find(textures.substringAfter("/texture/", ""))?.value
    }

    private fun buttonCommand(button: Map<String, Any?>, shortcuts: Lazy<Map<Any?, Map<String, Any?>>>): Any {
        if (button["runs"] != "SHORTCUT") return (button["command"] as? String).orEmpty()
        val command = shortcuts.value[button["shortcutId"]]?.let(::onlyCommand)
        return (command as? ShortcutCommand)?.takeUnless { it.needsWords }?.text ?: Refusal(BUTTON_ACTION)
    }

    private fun inventoryButtons(src: SourceValues): Carried<PortableInventoryButton> {
        val carrying = Carrying<PortableInventoryButton>()
        if (src["InventoryButtons"] == false) return carrying.done()
        val shortcuts = lazy {
            val profile = actionProfile(src)
            val limits = groups(profile["shortcutGroups"])
            groups(profile["shortcuts"]).filterValues { runs(it, limits) && limits[it["groupId"]]?.let(::isLimited) != true }
        }
        for (button in entries(src[BUTTONS])) {
            val menu = if (button["scope"] == "TITLE") (button["titleFilter"] as? String)?.trim().orEmpty() else ""
            if (button["scope"] == "TITLE" && menu.isEmpty()) continue
            val label = (button["label"] as? String).orEmpty()
            val command = buttonCommand(button, shortcuts)
            if (command is Refusal) {
                carrying.leaveOut(command.reason, label.ifBlank { "unnamed" })
                continue
            }
            if ((command as String).isBlank()) continue
            val width = side(button["width"])
            val height = side(button["height"])
            val size = minOf(width, height).coerceIn(InventoryButtonsLogic.MIN_SIZE.toDouble(), InventoryButtonsLogic.MAX_SIZE.toDouble())
            val x = finiteNumber(button["x"] ?: 0.0) ?: continue
            val y = finiteNumber(button["y"] ?: 0.0) ?: continue
            val anchor = ButtonAnchor.entries.first { it.right == (button["anchorRight"] == true) && it.bottom == (button["anchorBottom"] == true) }
            carrying.keep(PortableInventoryButton(
                x + (width - size) / 2.0, y + (height - size) / 2.0, anchor, buttonIcon(button["icon"]), command,
                size = jsRound(size).toInt(), label = label, menu = menu,
            ))
        }
        return carrying.done()
    }

    private fun side(raw: Any?): Double = (finiteNumber(raw) ?: InventoryButtonsLogic.SIZE.toDouble()).coerceIn(1.0, MAX_WIDTH)

    override fun portable(values: SourceValues, context: ConversionContext): PortableData {
        val shortcuts = shortcuts(values).kept
        return PortableData(
            shortcuts = shortcuts.filterIsInstance<PortableShortcut>(),
            hotkeys = shortcuts.filterIsInstance<PortableHotkey>(),
            waypointGroups = waypointGroups(values).kept,
            inventoryButtons = inventoryButtons(values).kept,
        )
    }

    override fun leftOut(values: SourceValues, context: ConversionContext): List<Pair<String, String>> {
        val keywords = if (values["ChatMentions"] == true) texts(values["ChatMentions/Keywords"]).filter { ',' in it } else emptyList()
        val profile = actionProfile(values)
        val locationGroups = groups(profile["locationGroups"])
        val locations = entries(profile["locationActions"]).filter { runs(it, locationGroups) }.map { nameOf(it, "unnamed") }
        return listOf(
            CHEAT_FEATURES to mapOf(NO_CHEATS to texts(values[CHEAT_FEATURES])),
            ADDON_FEATURES to mapOf(OTHER_ADDON to texts(values[ADDON_FEATURES])),
            MENTION_WORDS to mapOf(HAS_COMMA to keywords),
            CHAT_FILTERS to chatFilters(values).leftOut,
            CHAT_FILTERS to mapOf(NO_ROOM to mergedRules(values, context).noRoom.map { it.match }),
            CHAT_ACTIONS to chatAlerts(values).leftOut,
            SHORTCUTS to shortcuts(values).leftOut,
            WAYPOINTS to waypointGroups(values).leftOut,
            WAYPOINT_TRIGGERS to mapOf(RUNS_ON_MOVE to runningWaypoints(profile).filter(::hasTrigger).map { nameOf(it, "unnamed") }),
            LOCATION_ACTIONS to mapOf(RUNS_ON_MOVE to locations),
            BUTTONS to inventoryButtons(values).leftOut,
        ).flatMap { (section, reasons) ->
            reasons.filterValues { it.isNotEmpty() }.map { (reason, names) -> section to "${listed(names)} left out, $reason" }
        }
    }

    private fun listed(names: List<String>): String {
        val shown = names.take(MAX_SHOWN_NAMES).map { name ->
            stripFormatting(name).filterNot(Char::isISOControl).trim().take(MAX_SHOWN_NAME_LENGTH).ifEmpty { "unnamed" }
        }
        val more = names.size - shown.size
        return shown.joinToString(", ") + if (more > 0) " and $more more" else ""
    }

    override fun ignoresUnmapped(path: String): Boolean = path in alwaysOnInGsm || path.substringBefore('/') in alwaysActive

    override fun staysOnInOldMod(path: String): Boolean = (path.substringBefore('/') in switchedByPart) != ('/' in path)
}
