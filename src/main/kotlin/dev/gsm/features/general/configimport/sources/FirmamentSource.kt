package dev.gsm.features.general.configimport.sources

import dev.gsm.core.feature.FeatureRegistry
import dev.gsm.features.general.configimport.CHAT_TOOL_SECTIONS
import dev.gsm.features.general.configimport.ConfigSource
import dev.gsm.features.general.configimport.ConversionContext
import dev.gsm.features.general.configimport.Convert
import dev.gsm.features.general.configimport.Converters
import dev.gsm.features.general.configimport.HudHelper
import dev.gsm.features.general.configimport.PortableData
import dev.gsm.features.general.configimport.PortableHotkey
import dev.gsm.features.general.configimport.PortableInventoryButton
import dev.gsm.features.general.configimport.Reading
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
import dev.gsm.features.general.configimport.finiteNumber
import dev.gsm.features.general.configimport.keyName
import dev.gsm.features.general.configimport.mouseName
import dev.gsm.features.general.configimport.wholeNumber
import dev.gsm.features.inventory.ButtonAnchor
import dev.gsm.features.inventory.InventoryButtonsLogic
import java.util.Locale
import kotlin.math.floor

internal object FirmamentSource : ConfigSource {
    override val id = SourceId.FIRMAMENT

    private val configProperties: Map<String, Set<String>> = mapOf(
        "anniversary" to setOf("shiny-pigs", "pig-hud"),
        "auto-completions" to setOf("warp-complete", "warp-is"),
        "block-zapper-overlay" to setOf("block-zapper-overlay", "color", "undo-key"),
        "bonemerang-overlay" to setOf("bonemerang-overlay", "bonemerang-overlay-hud", "highlight-hit-entities"),
        "carnival" to setOf("bombs-solver", "tutorials"),
        "centuryraffle" to setOf("highlight-cake-players"),
        "chat-links" to setOf("links-enabled", "image-enabled", "allow-all-hosts", "allowed-hosts", "position"),
        "commissions" to setOf("highlight-completed"),
        "composter" to setOf("no-more-noises"),
        "configconfig" to setOf("enable-yacl", "enable-moulconfig", "wide-moulconfig"),
        "copy-chat" to setOf("copy-chat"),
        "custom-skyblock-textures" to setOf(
            "enabled", "skulls-enabled", "cache-forever", "cache-duration", "model-overrides", "armor-overrides", "block-overrides",
            "legacy-minecraft-path-support", "legacy-cit", "recolor-text", "screen-layouts",
        ),
        "developer" to setOf("auto-rebuild"),
        "developer-capes" to setOf("show-cape"),
        "diana" to setOf("ancestral-spade", "ancestral-teleport", "nearby-waypoints"),
        "etherwarp-overlay" to setOf(
            "etherwarp-overlay", "only-show-while-sneaking", "cube", "cube-colour", "cube-colour-fail", "cube-colour-tooclose",
            "cube-colour-toofar", "wireframe", "failure-text",
        ),
        "fairy-souls" to setOf("show"),
        "fixes" to setOf(
            "player-skins", "auto-sprint", "auto-sprint-keybinding", "auto-sprint-underwater", "auto-sprint-hud-toggle", "auto-sprint-hud",
            "peek-chat", "peek-chat-scroll", "hide-mob-effects", "hide-potion-effects-hud", "disable-hurt-cam", "hide-slot-highlights",
            "hide-recipe-book", "hide-off-hand",
        ),
        "hud" to setOf("day-count", "day-count-hud", "fps-count", "fps-count-hud", "ping-count", "ping-count-hud"),
        "inventory-buttons-config" to setOf("hover-text", "only-inv"),
        "item-hotkeys" to setOf("global-trade-interface"),
        "item-rarity-cosmetics" to setOf("background", "background-hotbar"),
        "jade-integration" to setOf("progress", "blocks"),
        "junk-highlighter" to setOf("regex", "highlight"),
        "lore-timers" to setOf("show", "show-creation", "format"),
        "missing-enchantments" to setOf("enabled", "show-missing-enchantments", "show-upgradable-enchantments", "show-conflicting-enchantments"),
        "party-commands" to setOf("enable", "cooldown", "ignore-own"),
        "pets" to setOf("highlight-pet", "pet-overlay", "pet-overlay-hud", "pet-overlay-hud-style"),
        "pickaxe-info" to setOf(
            "ability-cooldown", "disable-in-dungeons", "show-on-tools", "ability-scale", "ability-colour", "ability-cooldown-toast", "fuel-bar",
        ),
        "power-user" to setOf(
            "show-item-id", "copy-item-id", "copy-texture-pack-id", "copy-nbt-data", "copy-lore", "copy-skull-texture", "entity-data",
            "copy-item-stack", "copy-title", "export-item-stack", "export-recipe", "export-npc-location", "highlight-non-overlay",
            "dont-highlight-semicolon-items", "slot-numbers", "copy-animated-skins",
        ),
        "price-data" to setOf("enable-always", "enable-keybind", "stack-size-keybind", "avg-lowest-bin-days", "bz-price-type"),
        "pristine-profit" to setOf("timeout", "position", "fine-gemstones"),
        "quick-commands" to setOf("join", "dh"),
        "repo" to setOf(
            "username", "reponame", "branch", "autoUpdate", "enable-rei", "disable-item-groups", "enable-super-craft",
            "warn-for-missing-item-list-mod", "perfect-renders",
        ),
        "save-cursor-position" to setOf("enable", "tolerance"),
        "slot-locking" to setOf(
            "lock", "lock-uuid", "bind", "lock-bind", "require-quick-move", "bind-render", "bind-only-in-inv", "multi-bind", "hunting-box",
            "drop-in-dungeons", "drop-message", "drop-sound",
        ),
        "storage-overlay" to setOf(
            "always-replace", "outline-active-page", "outline-active-page-colour", "inactive-page-tooltips", "rows", "height", "retain-scroll",
            "scroll-speed", "inverse-scroll", "padding", "margin", "block-item-scrolling", "highlight-search-results",
            "highlight-search-results-colour",
        ),
        "wardrobe-keybinds" to setOf(
            "wardrobe-keybinds", "change-page", "next-page", "previous-page", "slot-1", "slot-2", "slot-3", "slot-4", "slot-5", "slot-6",
            "slot-7", "slot-8", "slot-9", "allow-unequipping",
        ),
        "waypoints" to setOf("temp-waypoint-duration", "show-index", "skip-to-nearest", "reset-order-on-swap"),
    )

    private const val MACROS = "storage.macros.comboActions"
    private const val BUTTONS = "storage.inventory-buttons.buttons"
    private const val LOCK_KEY = "slot-locking.lock"
    private const val LEGACY_BACKUP_FOLDER = "firmament-legacy-config-"
    private const val UNBOUND = ""

    private fun gsmKey(binding: Any?): String? {
        val obj = asMap(binding) ?: return null
        val mods = asMap(obj["modifiers"]) ?: return null
        if (finiteNumber(mods["modifiers"]) != 0.0) return null
        val button = obj["button"]
        if (button == null) return if ("button" in obj) UNBOUND else null
        val buttonObj = asMap(button) ?: return null
        val name = when {
            finiteNumber(buttonObj["keyCode"]) != null -> exactInt(buttonObj["keyCode"])?.let(::keyName)
            finiteNumber(buttonObj["mouse"]) != null -> exactInt(buttonObj["mouse"])?.let(::mouseName)
            else -> null
        }
        return if (name == "key.keyboard.unknown") UNBOUND else name
    }

    private val key: Convert = { v, _, _ -> gsmKey(v) ?: SKIP }

    private val bound: Convert = { v, _, _ ->
        val name = gsmKey(v)
        if (name == null) SKIP else name != UNBOUND
    }

    private val unlessChatToolsOn: Convert = { v, source, context ->
        if (source["copy-chat.copy-chat"] == true || bound(source["fixes.peek-chat"], source, context) == true) SKIP
        else Converters.whenOn(Converters.bool, false)(v, source, context)
    }

    private val onlyWhileShiftHeld: Convert = { v, _, _ ->
        when (gsmKey(v)) {
            UNBOUND -> false
            "key.keyboard.left.shift", "key.keyboard.right.shift" -> true
            else -> SKIP
        }
    }

    private val offWhenUnbound: Convert = { v, _, _ -> if (gsmKey(v) == UNBOUND) false else SKIP }

    private fun trueOnlyWith(switch: String): Convert = { v, src, _ ->
        if (v !is Boolean || (v && src[switch] != true)) SKIP else v
    }

    private val bindKeyApartFromLock: Convert = { v, src, _ ->
        val name = gsmKey(v)
        when {
            name == null -> SKIP
            name != UNBOUND && name == gsmKey(src[LOCK_KEY]) -> SKIP
            else -> name
        }
    }

    private val bindsApartFromLock: Convert = { v, src, context ->
        val name = bindKeyApartFromLock(v, src, context)
        if (name === SKIP) SKIP else name != UNBOUND
    }

    private data class StaticColour(val alpha: Double, val red: Int, val green: Int, val blue: Int)

    private fun channel(level: Float): Int = floor((level * 255f) + 0.5f).toInt()

    private fun hsbToRgb(hue: Float, saturation: Float, brightness: Float): Triple<Int, Int, Int> {
        if (saturation == 0f) {
            val c = channel(brightness)
            return Triple(c, c, c)
        }
        val sector = (hue - floor(hue)) * 6f
        val within = sector - floor(sector)
        val low = brightness * (1f - saturation)
        val falling = brightness * (1f - saturation * within)
        val rising = brightness * (1f - saturation * (1f - within))
        val (red, green, blue) = when (floor(sector).toInt().mod(6)) {
            0 -> Triple(brightness, rising, low)
            1 -> Triple(falling, brightness, low)
            2 -> Triple(low, brightness, rising)
            3 -> Triple(low, falling, brightness)
            4 -> Triple(rising, low, brightness)
            else -> Triple(brightness, low, falling)
        }
        return Triple(channel(red), channel(green), channel(blue))
    }

    private fun staticColour(v: Any?): StaticColour? {
        val obj = asMap(v) ?: return null
        val h = finiteNumber(obj["h"]) ?: return null
        val s = finiteNumber(obj["s"]) ?: return null
        val b = finiteNumber(obj["b"]) ?: return null
        val a = finiteNumber(obj["a"]) ?: return null
        if (finiteNumber(obj["c"]) != 0.0) return null
        val (red, green, blue) = hsbToRgb(h.toFloat(), s.toFloat(), b.toFloat())
        return StaticColour(a, red, green, blue)
    }

    private val colour: Convert = { v, _, _ ->
        val c = staticColour(v)
        if (c != null && c.alpha > 0.0) argb(c.alpha, c.red.toDouble(), c.green.toDouble(), c.blue.toDouble()) else SKIP
    }

    private val opaqueColour: Convert = { v, _, _ ->
        val c = staticColour(v)
        if (c != null) argb(255, c.red, c.green, c.blue) else SKIP
    }

    private val opacityPercent: Convert = { v, _, _ ->
        val c = staticColour(v)
        if (c != null) (c.alpha / 255.0) * 100.0 else SKIP
    }

    private val etherwarpBoxStyle: Convert = { cube, src, _ ->
        val wireframe = src["etherwarp-overlay.wireframe"]
        when {
            cube == true -> if (wireframe == true) "Both" else "Filled"
            cube == false && wireframe == true -> "Outline"
            else -> SKIP
        }
    }

    private val positive: Convert = { v, _, _ -> finiteNumber(v)?.let { it > 0.0 } ?: SKIP }
    private val secondsWhenPositive: Convert = { v, _, _ ->
        val n = finiteNumber(v)
        if (n != null && n > 0.0) n / 1000.0 else SKIP
    }

    private const val COUNTER_INSET_X = 36.0
    private const val COUNTER_INSET_Y = 9.0

    private fun position(insetX: Double = 0.0, insetY: Double = 0.0): Convert =
        HudHelper.unlessAt(0.0, 0.0, 1.0) { v, _, _ ->
            val obj = asMap(v)
            val x = obj?.let { wholeNumber(it["x"]) }
            val y = obj?.let { wholeNumber(it["y"]) }
            if (obj == null || x == null || y == null) {
                SKIP
            } else {
                val rawScale = finiteNumber(obj["scale"])
                val scale = if (rawScale != null && rawScale > 0.0) rawScale else 1.0
                HudHelper.at(x + insetX * scale, y + insetY * scale, scale)
            }
        }

    private fun hotkeysFrom(combos: Any?): List<PortableHotkey> {
        val list = asList(combos) ?: return emptyList()
        val hotkeys = mutableListOf<PortableHotkey>()
        for (item in list) {
            val combo = asMap(item) ?: continue
            val action = asMap(combo["action"]) ?: continue
            if (action["type"] != "command") continue
            val rawCmd = action["command"] as? String ?: continue
            val sequence = asList(combo["keySequence"]) ?: continue
            if (sequence.size != 1) continue
            val name = gsmKey(sequence[0]) ?: continue
            val command = rawCmd.trim().trimStart('/').trim()
            if (name.isNotEmpty() && command.isNotEmpty()) hotkeys += PortableHotkey(name, command)
        }
        return hotkeys
    }

    private val vanillaItemId = Regex("^(minecraft:)?[a-z0-9_]+$")

    private fun vanillaIcon(icon: String): String? {
        val words = icon.trim().split(Regex("\\s+"))
        val spec = if ((words.firstOrNull() == "give" || words.firstOrNull() == "/give") && words.size > 2) words[2] else icon.trim()
        val id = spec.substringBefore('[')
        return id.takeIf { vanillaItemId.matches(it) }
    }

    private const val SKULL_ICON = "skull:"
    private const val GIGANTIC_BUTTON_SIZE = 38
    private val skyBlockItemId = Regex("^[A-Z0-9_]+$")

    private fun buttonIcon(icon: String): String? {
        val typed = icon.trim()
        if (typed.startsWith(SKULL_ICON)) return typed.removePrefix(SKULL_ICON)
        return vanillaIcon(typed) ?: typed.takeIf(skyBlockItemId::matches)
    }

    private fun isButton(v: Any?): Boolean {
        val obj = asMap(v) ?: return false
        return finiteNumber(obj["x"]) != null &&
            finiteNumber(obj["y"]) != null &&
            obj["anchorRight"] is Boolean &&
            obj["anchorBottom"] is Boolean
    }

    private fun buttonsFrom(buttons: Any?): List<PortableInventoryButton> {
        val list = asList(buttons) ?: return emptyList()
        val out = mutableListOf<PortableInventoryButton>()
        for (item in list) {
            if (!isButton(item)) continue
            val button = asMap(item)!!
            val rawIcon = button["icon"] as? String ?: continue
            val rawCommand = button["command"] as? String ?: continue
            if (rawIcon.isBlank()) continue
            val command = rawCommand.trim().trimStart('/').trim()
            if (command.isEmpty()) continue
            val x = finiteNumber(button["x"])!!
            val y = finiteNumber(button["y"])!!
            val right = button["anchorRight"] == true
            val bottom = button["anchorBottom"] == true
            val anchor = when {
                bottom && right -> ButtonAnchor.BOTTOM_RIGHT
                bottom -> ButtonAnchor.BOTTOM_LEFT
                right -> ButtonAnchor.TOP_RIGHT
                else -> ButtonAnchor.TOP_LEFT
            }
            val size = if (button["isGigantic"] == true) GIGANTIC_BUTTON_SIZE else InventoryButtonsLogic.SIZE
            out += PortableInventoryButton(x, y, anchor, buttonIcon(rawIcon), command, size)
        }
        return out
    }

    private val hasHotkeys: Convert = { v, _, _ -> if (hotkeysFrom(v).isNotEmpty()) true else SKIP }
    private val hasButtons: Convert = { v, _, _ -> if (buttonsFrom(v).isNotEmpty()) true else SKIP }

    private fun r(from: String, to: String, convert: Convert? = null, whenPaths: List<String> = emptyList()) =
        Rule(from, to, convert, whenPaths)

    private fun both(from: String, feature: String, setting: String): List<Rule> =
        listOf(r(from, feature), r(from, "$feature.$setting"))

    private fun boundKey(from: String, feature: String, setting: String): List<Rule> =
        listOf(r(from, feature, bound), r(from, "$feature.$setting", key))

    private fun onlyParts(
        from: String, feature: String, kept: List<String>, dropped: List<String>, read: Convert = Converters.bool,
    ): List<Rule> = buildList {
        add(r(from, feature, Converters.whenOn(read, true)))
        for (part in kept) add(r(from, "$feature.$part", read))
        for (part in dropped) add(r(from, "$feature.$part", Converters.whenOn(read, false)))
    }

    private val commissionWaypointParts = listOf("dwarven", "glacite", "emissaries", "base_camp", "highlight_progress")
    private val systemInfoWithoutCounter = listOf("show_tps", "show_coords", "show_facing")

    override val rules: List<Rule> = buildList {
        add(r("copy-chat.copy-chat", "chat_tools"))
        add(Rule("copy-chat.copy-chat", "chat_tools.copy_right_click", merge = RuleMerge.COMBINE))
        addAll(boundKey("fixes.peek-chat", "chat_tools", "peek_key"))
        add(r("fixes.peek-chat-scroll", "chat_tools.peek_scroll"))
        addAll(CHAT_TOOL_SECTIONS.rules("chat-links.image-enabled", listOf("image_preview"), Converters.bool, unlessChatToolsOn))
        add(r("chat-links.allowed-hosts", "chat_tools.image_hosts", Converters.text))
        add(r("auto-completions.warp-complete", "command_completions"))
        add(r("quick-commands.dh", "shortcuts", Converters.ifTrue(true)))
        add(r("quick-commands.dh", "shortcuts.warp_commands", Converters.ifTrue(true)))
        add(r("quick-commands.dh", "shortcuts.disabled_defaults", Converters.ifTrue(SKIP, listOf("dh"))))

        add(r("carnival.bombs-solver", "carnival", Converters.ifTrue(true)))
        add(r("carnival.bombs-solver", "carnival.fruit_solver"))
        addAll(both("diana.ancestral-spade", "diana", "burrows[Spade Guess]"))
        addAll(both("diana.nearby-waypoints", "diana", "burrows[Burrow Waypoints]"))
        add(r("diana.ancestral-teleport", "diana.warp_key", key))
        addAll(onlyParts("composter.no-more-noises", "composter_menu", listOf("mute_composter_sounds"), listOf("overlay")))

        addAll(both("fixes.hide-potion-effects-hud", "no_render", "overlays[Status Effect Icons]"))
        addAll(both("fixes.hide-mob-effects", "no_render", "menus[Effects in Inventory]"))
        addAll(both("fixes.disable-hurt-cam", "no_render", "overlays[Hurt Cam]"))
        addAll(both("fixes.hide-recipe-book", "no_render", "menus[Recipe Book Button]"))

        addAll(both("missing-enchantments.enabled", "tooltip_info", "missing_enchants"))
        add(r("missing-enchantments.show-missing-enchantments", "tooltip_info.missing_on_shift", onlyWhileShiftHeld))
        addAll(both("lore-timers.show", "tooltip_info", "countdown_ends"))
        add(r("lore-timers.show-creation", "item_value_tooltip.obtained_date", trueOnlyWith("price-data.enable-always")))
        add(r("price-data.enable-always", "item_value_tooltip"))
        add(r("price-data.enable-keybind", "item_value_tooltip.only_on_shift", onlyWhileShiftHeld))
        add(r("price-data.stack-size-keybind", "item_value_tooltip.stack_total", offWhenUnbound))
        add(r("price-data.avg-lowest-bin-days", "item_value_tooltip.avg_bin", Converters.map(mapOf(
            "OFF" to false, "ONEDAYAVGLOWESTBIN" to true, "THREEDAYAVGLOWESTBIN" to true, "SEVENDAYAVGLOWESTBIN" to true,
        ))))
        addAll(both("save-cursor-position.enable", "input_tweaks", "save_cursor"))
        add(r("save-cursor-position.tolerance", "input_tweaks.cursor_window", Converters.num))
        add(r("item-rarity-cosmetics.background", "item_rarity"))
        add(r("item-rarity-cosmetics.background-hotbar", "item_rarity.hotbar", trueOnlyWith("item-rarity-cosmetics.background")))
        addAll(onlyParts("item-hotkeys.global-trade-interface", "search_overlay", emptyList(), listOf("auction_house", "bazaar"), bound))
        add(r("item-hotkeys.global-trade-interface", "search_overlay.market_lookup_key", key))

        add(r("wardrobe-keybinds.wardrobe-keybinds", "wardrobe_keybinds"))
        for (slot in 1..9) add(r("wardrobe-keybinds.slot-$slot", "wardrobe_keybinds.equip_$slot", key))
        add(r("wardrobe-keybinds.next-page", "wardrobe_keybinds.next_page", key))
        add(r("wardrobe-keybinds.previous-page", "wardrobe_keybinds.previous_page", key))
        add(r("wardrobe-keybinds.allow-unequipping", "wardrobe_keybinds.prevent_unequip", Converters.not))

        addAll(boundKey(LOCK_KEY, "slot_lock", "lock_key"))
        add(r("slot-locking.bind", "slot_binding", bindsApartFromLock))
        add(r("slot-locking.bind", "slot_binding.bind_key", bindKeyApartFromLock))
        add(r("slot-locking.lock-uuid", "item_protection.protect_key", key))

        add(r("pets.highlight-pet", "pet_extras", Converters.ifTrue(true)))
        add(r("pets.highlight-pet", "pet_extras.active_highlight"))
        add(r("pets.pet-overlay", "pet_hud"))
        add(r("pets.pet-overlay-hud", "pet_hud.hud", position()))

        add(r("inventory-buttons-config.only-inv", "inventory_buttons.only_inventory"))
        add(r(BUTTONS, "inventory_buttons", hasButtons))
        add(r(MACROS, "command_hotkeys", hasHotkeys))

        add(r("storage-overlay.always-replace", "storage_overlay"))
        add(r("storage-overlay.rows", "storage_overlay.columns", Converters.num))
        add(r("storage-overlay.scroll-speed", "storage_overlay.scroll_speed", Converters.num))
        add(r("storage-overlay.inverse-scroll", "storage_overlay.invert_scroll", trueOnlyWith("storage-overlay.always-replace")))
        add(r("storage-overlay.retain-scroll", "storage_overlay.keep_scroll", trueOnlyWith("storage-overlay.always-replace")))

        addAll(onlyParts("commissions.highlight-completed", "commission_waypoints", listOf("highlight_done"), commissionWaypointParts))
        addAll(both("pickaxe-info.ability-cooldown", "pickaxe_ability", "crosshair_cooldown"))
        addAll(both("pickaxe-info.ability-cooldown-toast", "pickaxe_ability", "ready_alert"))
        addAll(both("pickaxe-info.fuel-bar", "pickaxe_ability", "fuel_bar"))
        add(r("pickaxe-info.ability-colour", "pickaxe_ability.crosshair_color", colour))
        add(r("pristine-profit.timeout", "gemstone_tracker", positive))
        add(r("pristine-profit.fine-gemstones", "gemstone_tracker.sell_as", Converters.ifTrue("Fine", "Flawed")))
        add(r("pristine-profit.position", "gemstone_tracker.gemstone_hud", position()))

        addAll(both("fairy-souls.show", "fairy_souls", "show_found"))
        add(r("waypoints.temp-waypoint-duration", "waypoints", positive))
        add(r("waypoints.temp-waypoint-duration", "waypoints.read_chat", positive))
        add(r("waypoints.temp-waypoint-duration", "waypoints.chat_lifetime", secondsWhenPositive))
        add(r("waypoints.show-index", "waypoints.number_points"))

        add(r("etherwarp-overlay.etherwarp-overlay", "teleport_overlay"))
        add(r("etherwarp-overlay.cube", "teleport_overlay.box_style", etherwarpBoxStyle))
        add(r("etherwarp-overlay.cube-colour", "teleport_overlay.color", opaqueColour))
        add(r("etherwarp-overlay.cube-colour", "teleport_overlay.fill_alpha", opacityPercent))
        add(r("etherwarp-overlay.cube-colour-fail", "teleport_overlay.fail_color", opaqueColour))

        for ((counter, line) in listOf("day-count" to "show_day", "ping-count" to "show_ping", "fps-count" to "show_fps")) {
            addAll(both("hud.$counter", "system_info_hud", line))
            for (other in systemInfoWithoutCounter) {
                add(Rule("hud.$counter", "system_info_hud.$other", Converters.whenOn(Converters.bool, false), merge = RuleMerge.COMBINE))
            }
        }
        add(r("hud.day-count-hud", "system_info_hud.system_hud", position(COUNTER_INSET_X, COUNTER_INSET_Y), listOf("hud.day-count")))
        add(r("hud.ping-count-hud", "system_info_hud.system_hud", position(COUNTER_INSET_X, COUNTER_INSET_Y), listOf("hud.ping-count")))
        add(r("hud.fps-count-hud", "system_info_hud.system_hud", position(COUNTER_INSET_X, COUNTER_INSET_Y), listOf("hud.fps-count")))

        add(r("power-user.show-item-id", "item_data_copy"))
        add(r("power-user.show-item-id", "item_data_copy.id_in_tooltip"))
        addAll(boundKey("power-user.copy-item-id", "item_data_copy", "copy_id_key"))
        addAll(boundKey("power-user.copy-lore", "item_data_copy", "copy_lore_key"))
        addAll(boundKey("power-user.copy-nbt-data", "item_data_copy", "copy_data_key"))
        addAll(boundKey("power-user.copy-skull-texture", "item_data_copy", "copy_skull_key"))
    }

    private enum class Folder { CONFIG, STORAGE, LOOSE }
    private data class Place(val folder: Folder, val name: String)

    private fun place(path: String): Place? {
        val parts = path.replace('\\', '/').split('/').filter(String::isNotEmpty)
        val file = parts.lastOrNull() ?: return null
        if (!file.lowercase(Locale.ROOT).endsWith(".json")) return null
        val name = file.substring(0, file.length - ".json".length)
        val dirParts = parts.dropLast(1)
        if (dirParts.any { it.lowercase(Locale.ROOT).startsWith(LEGACY_BACKUP_FOLDER) }) return null
        val root = dirParts.indexOfLast { it.equals("firmament", ignoreCase = true) }
        if (root < 0) return Place(Folder.LOOSE, name)
        val inside = dirParts.subList(root + 1, dirParts.size)
        if (inside.isEmpty()) return Place(Folder.CONFIG, name)
        return if (inside.size == 1 && inside[0] == "storage") Place(Folder.STORAGE, name) else null
    }

    private fun hasOnlyKeys(json: Map<String, Any?>, known: Set<String>): Boolean =
        json.isNotEmpty() && json.keys.all { it in known }

    private fun readStorage(name: String, json: Any?): Reading? {
        val obj = asMap(json) ?: return null
        if (name == "macros" && hasOnlyKeys(obj, setOf("comboActions", "wheels")) && obj.values.all { it is List<*> }) {
            return Reading(mapOf(MACROS to (obj["comboActions"] ?: emptyList<Any?>())))
        }
        if (name == "inventory-buttons" && hasOnlyKeys(obj, setOf("buttons"))) {
            val buttons = asList(obj["buttons"])
            if (buttons != null && buttons.all(::isButton)) return Reading(mapOf(BUTTONS to buttons))
        }
        return null
    }

    private fun readConfig(name: String, json: Map<String, Any?>): Reading {
        val values = LinkedHashMap<String, Any?>(json.size)
        for ((property, value) in json) values["$name.$property"] = value
        return Reading(values)
    }

    private val unconvertibleConfigs = listOf("configconfig.", "developer.", "repo.")
    private val settingsOfSwitchlessFeatures = setOf(
        "fixes.peek-chat-scroll", "inventory-buttons-config.only-inv", "waypoints.show-index",
    )

    override fun read(file: SourceFile, registry: FeatureRegistry): Reading? {
        val spot = place(file.path) ?: return null
        val stored = readStorage(spot.name, file.json)
        if (stored != null || spot.folder == Folder.STORAGE) return stored
        val obj = asMap(file.json) ?: return null
        if (spot.folder == Folder.CONFIG) return readConfig(spot.name, obj)
        val known = configProperties[spot.name] ?: return null
        return if (hasOnlyKeys(obj, known)) readConfig(spot.name, obj) else null
    }

    override fun portable(values: SourceValues, context: ConversionContext): PortableData =
        PortableData(
            hotkeys = hotkeysFrom(values[MACROS]),
            inventoryButtons = buttonsFrom(values[BUTTONS]),
        )

    override fun ignoresUnmapped(path: String): Boolean = unconvertibleConfigs.any { path.startsWith(it) }

    override fun staysOnInOldMod(path: String): Boolean = path in settingsOfSwitchlessFeatures
}
