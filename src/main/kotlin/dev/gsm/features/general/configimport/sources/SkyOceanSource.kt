package dev.gsm.features.general.configimport.sources

import dev.gsm.core.config.ChoiceSetting
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.feature.FeatureRegistry
import dev.gsm.features.general.configimport.ConfigSource
import dev.gsm.features.general.configimport.ConversionContext
import dev.gsm.features.general.configimport.Convert
import dev.gsm.features.general.configimport.Converters
import dev.gsm.features.general.configimport.FISHING_EXTRA_SECTIONS
import dev.gsm.features.general.configimport.HudHelper
import dev.gsm.features.general.configimport.PEST_SECTIONS
import dev.gsm.features.general.configimport.PortableData
import dev.gsm.features.general.configimport.PortableHotkey
import dev.gsm.features.general.configimport.PortableInventoryButton
import dev.gsm.features.general.configimport.Reading
import dev.gsm.features.general.configimport.Rule
import dev.gsm.features.general.configimport.RuleMerge
import dev.gsm.features.general.configimport.SACK_SECTIONS
import dev.gsm.features.general.configimport.SKIP
import dev.gsm.features.general.configimport.SourceFile
import dev.gsm.features.general.configimport.SourceId
import dev.gsm.features.general.configimport.SourceValues
import dev.gsm.features.general.configimport.asList
import dev.gsm.features.general.configimport.asMap
import dev.gsm.features.general.configimport.fileName
import dev.gsm.features.general.configimport.finiteNumber
import dev.gsm.features.general.configimport.flattenObject
import dev.gsm.features.general.configimport.gsmSetting
import dev.gsm.features.general.configimport.isObject
import dev.gsm.features.general.configimport.ownerSwitchPaths
import dev.gsm.features.general.configimport.versionText
import dev.gsm.features.inventory.ButtonAnchor
import java.util.Locale

internal object SkyOceanSource : ConfigSource {
    override val id = SourceId.SKYOCEAN

    private fun r(from: String, to: String, convert: Convert? = null, whenPaths: List<String> = emptyList()) =
        Rule(from, to, convert, whenPaths)

    private fun turnsOn(from: String, to: String, convert: Convert = Converters.bool, whenPaths: List<String> = emptyList()): Rule =
        r(from, to, { v, src, context -> if (convert(v, src, context) == true) true else SKIP }, whenPaths)

    private fun turnsOnFishingSpots(from: String, convert: Convert = Converters.bool): List<Rule> = listOf(
        turnsOn(from, "fishing_spots", convert),
        Rule(from, "fishing_spots.hotspot_found", Converters.whenOn(convert, false), merge = RuleMerge.COMBINE),
    )

    private fun readAll(paths: List<String>, src: SourceValues): List<Any?> = paths.map { src[it] }

    private fun anyOn(paths: List<String>): Convert = { _, src, _ -> readAll(paths, src).any { it == true } }

    private fun onWith(path: String): Convert = { v, src, _ -> v == true && src[path] == true }

    private val commaList: Convert = { v, _, _ ->
        val list = asList(v)
        if (list != null && list.all { it is String }) list.joinToString(", ") else SKIP
    }

    private fun lacks(entry: String): Convert = { v, _, _ ->
        val list = asList(v)
        if (list != null) entry !in list else SKIP
    }

    private val fullyTransparent: Convert = { v, _, _ -> if (finiteNumber(v) == 0.0) true else SKIP }

    private val hotspotShapes = listOf("fishing.hotspot.circleSurface", "fishing.hotspot.circleOutline", "fishing.hotspot.circleColumn")
    private val wormholeShapes = listOf("fishing.wormhole.circleSurface", "fishing.wormhole.circleOutline", "fishing.wormhole.circleColumn")
    private val hotmTooltipLines = listOf("mining.hotmTotalProgress", "mining.hotmDisplayShiftCost", "mining.hotmDisplayTotalLeft")
    private val hotfTooltipLines = listOf("foraging.hotfTotalProgress", "foraging.hotfDisplayShiftCost")
    private val craftHelperHideCompleted = listOf("misc.crafthelper.hideCompleted", "misc.crafthelper.rawFormatterHideCompleted")
    private const val SHAFT_ANNOUNCEMENT = "mining.mineshaft.shaftAnnouncement"
    private const val RARITY_OUTLINES = "inventory.enabled"
    private val rarityOutlineOptions = listOf(
        "sampleAmount", "sampleDistance", "alphaCutoff", "outlineAlpha", "baseRarityGlint", "kernelType", "common", "uncommon", "rare",
        "epic", "legendary", "mythic", "divine", "ultimate", "special", "verySpecial", "admin",
    ).mapTo(HashSet()) { "inventory.$it" }

    private val hotspotParticlesHidden: Convert = { v, src, _ ->
        readAll(hotspotShapes, src).any { it == true } && v == true
    }

    private val sharesShaftWithParty: Convert = { v, src, _ ->
        if (v is String) src[SHAFT_ANNOUNCEMENT] == true && v.equals("PARTY", ignoreCase = true) else SKIP
    }

    private val everyShaftTitle: Convert = { v, _, context ->
        if (v == true) {
            (gsmSetting(context.registry, "mineshaft.title_types") as? ChoiceSetting<*>)?.options ?: SKIP
        } else {
            SKIP
        }
    }

    private enum class OverlayAlignment { START, CENTER, END }

    private val overlayPositionKeys = setOf("x", "y", "scale", "alignment")

    private fun isOverlayPosition(v: Map<String, Any?>): Boolean =
        finiteNumber(v["x"]) != null && finiteNumber(v["y"]) != null && v.keys.all { it in overlayPositionKeys }

    private fun overlayAlignment(v: Any?): OverlayAlignment = when ((v as? String)?.uppercase(Locale.ROOT)) {
        "CENTER" -> OverlayAlignment.CENTER
        "END" -> OverlayAlignment.END
        else -> OverlayAlignment.START
    }

    private fun overlayPosition(unmovedX: Double, unmovedY: Double): Convert = { v, _, context ->
        val obj = asMap(v)
        val x = obj?.let { finiteNumber(it["x"]) }
        val y = obj?.let { finiteNumber(it["y"]) }
        if (obj == null || x == null || y == null) {
            SKIP
        } else {
            val rawScale = finiteNumber(obj["scale"])
            val scale = if (rawScale != null && rawScale > 0.0) rawScale else 1.0
            val alignment = overlayAlignment(obj["alignment"])
            if (x == unmovedX && y == unmovedY && scale == 1.0 && alignment == OverlayAlignment.START) {
                SKIP
            } else {
                val fromRight = x < 0.0
                val top = if (y < 0.0) context.screen.height + y else y
                when (alignment) {
                    OverlayAlignment.START -> HudHelper.at(if (fromRight) context.screen.width + x else x, top, scale, HudAnchor.TOP_LEFT)
                    OverlayAlignment.CENTER -> HudHelper.at(
                        if (fromRight) context.screen.width / 2.0 + x else x - context.screen.width / 2.0,
                        top,
                        scale,
                        HudAnchor.TOP_CENTER,
                    )
                    OverlayAlignment.END -> HudHelper.at(if (fromRight) x else x - context.screen.width, top, scale, HudAnchor.TOP_RIGHT)
                }
            }
        }
    }

    override val rules: List<Rule> = buildList {
        addAll(SACK_SECTIONS.rules("chat.enableSackNotification", listOf("chat_items")))
        add(r("chat.sackNotificationItems", "sacks.items", commaList, listOf("chat.enableSackNotification")))

        add(r("slayer.enableBlazeHighlight", "slayer.inferno[Attunement Highlights]"))
        add(turnsOn("slayer.enableBlazeHighlight", "slayer"))
        add(r("slayer.highlightOwnBoss", "slayer.highlights[Boss]"))
        add(turnsOn("slayer.highlightOwnBoss", "slayer"))
        add(r("slayer.highlightMini", "slayer.highlights[Minibosses]"))
        add(turnsOn("slayer.highlightMini", "slayer"))
        add(r("slayer.highlightBigBoys", "slayer.highlights[Big Boys]", { _, src, _ -> src["slayer.highlightMini"] == true }))

        add(r("fishing.enableTrophyNumbers", "trophy_fish_tracker.compact_chat"))
        add(turnsOn("fishing.enableTrophyNumbers", "trophy_fish_tracker"))
        add(r("fishing.lavaReplacement", "lava_replacement"))
        addAll(FISHING_EXTRA_SECTIONS.rules("fishing.fixBobber", listOf("extras[Lava Bobber Fix]")))
        add(r("fishing.bobberTime", "bobber_timer"))
        add(r("fishing.bobberTime", "bobber_timer.bobber_timer", Converters.ifTrue(true)))
        add(r("fishing.hideOtherBobbers", "fishing_cleanup.hide_others_bobbers"))
        add(turnsOn("fishing.hideOtherBobbers", "fishing_cleanup"))
        add(r("fishing.hotspot.warning", "fishing_spots.hotspot_gone"))
        addAll(turnsOnFishingSpots("fishing.hotspot.warning"))
        for (shape in hotspotShapes) {
            add(r(shape, "fishing_spots.hotspot_circle", anyOn(hotspotShapes)))
            addAll(turnsOnFishingSpots(shape, anyOn(hotspotShapes)))
        }
        add(r("fishing.hotspot.hideParticles", "fishing_spots.hide_spot_particles", hotspotParticlesHidden))
        add(r("fishing.wormhole.warning", "fishing_spots.wormhole_gone"))
        add(turnsOn("fishing.wormhole.warning", "fishing_spots.wormhole_finder").copy(merge = RuleMerge.COMBINE))
        addAll(turnsOnFishingSpots("fishing.wormhole.warning"))
        for (shape in wormholeShapes) {
            add(r(shape, "fishing_spots.wormhole_finder", anyOn(wormholeShapes)))
            addAll(turnsOnFishingSpots(shape, anyOn(wormholeShapes)))
        }

        add(r("foraging.hotfStackSize", "hotf.hotf_levels"))
        add(turnsOn("foraging.hotfStackSize", "hotf"))
        for (line in hotfTooltipLines) {
            add(r(line, "hotf.tooltip_details", anyOn(hotfTooltipLines)))
            add(turnsOn(line, "hotf", anyOn(hotfTooltipLines)))
        }
        add(r("foraging.hotfReminder", "hotf.hotf_reminder"))
        add(turnsOn("foraging.hotfReminder", "hotf"))
        add(turnsOn("foraging.reminderTitle", "hotf.hotf_reminder", onWith("foraging.hotfReminder")))
        add(r("foraging.galatea.muteThePhantoms", "galatea.silence_phantoms"))
        add(turnsOn("foraging.galatea.muteThePhantoms", "galatea"))

        addAll(PEST_SECTIONS.rules("garden.pestWarning", listOf("alerts[High Pest Count]")))
        add(r("garden.deskPestHighlight", "garden_menus.desk_pest_highlight"))
        add(turnsOn("garden.deskPestHighlight", "garden_menus"))

        add(r("inventory.inventoryButtons", "inventory_buttons"))
        add(r("inventory.enabled", "item_rarity"))

        add(r("lore_modifiers.dungeonQuality", "dungeon_item_helpers.quality_tooltip"))
        add(turnsOn("lore_modifiers.dungeonQuality", "dungeon_item_helpers"))
        add(r("lore_modifiers.enableStoragePreview", "container_preview"))
        add(r("lore_modifiers.enableStoragePreview", "container_preview.storage_pages", Converters.ifTrue(true)))
        add(r("lore_modifiers.museumDonation", "museum_overlay.donated_tooltip"))
        add(turnsOn("lore_modifiers.museumDonation", "museum_overlay"))
        add(r("lore_modifiers.dyeHex", "tooltip_info.dye_hex"))
        add(turnsOn("lore_modifiers.dyeHex", "tooltip_info"))

        add(r("mining.modifyCommissions", "commission_waypoints.highlight_done"))
        add(r("mining.modifyCommissions", "commission_waypoints.highlight_progress"))
        add(turnsOn("mining.modifyCommissions", "commission_waypoints"))
        add(r("mining.chAreaWalls", "crystal_hollows.area_walls"))
        add(turnsOn("mining.chAreaWalls", "crystal_hollows"))
        add(r("mining.puzzlerSolver", "dwarven_solvers.puzzler_solver"))
        add(turnsOn("mining.puzzlerSolver", "dwarven_solvers"))
        add(r("mining.fetchurHelper", "dwarven_solvers.fetchur_solver"))
        add(turnsOn("mining.fetchurHelper", "dwarven_solvers"))
        add(r("mining.forgeReminder", "forge.forge_ready_alerts"))
        add(turnsOn("mining.forgeReminder", "forge"))
        add(r("mining.forgeReminderDelay", "forge.reminder_delay", Converters.num))
        add(r("mining.forgeReminderAction", "forge.reminder_action", Converters.map(mapOf(
            "WARP" to "Warp to Forge", "CALL_FRED" to "Call Fred", "BOTH" to "Both",
        ))))
        add(r("mining.forgeReminderBusy", "forge.skip_when_busy"))
        add(r("mining.hotmStackSize", "hotm_helper.show_levels"))
        add(turnsOn("mining.hotmStackSize", "hotm_helper"))
        for (line in hotmTooltipLines) {
            add(r(line, "hotm_helper.powder_tooltip", anyOn(hotmTooltipLines)))
            add(turnsOn(line, "hotm_helper", anyOn(hotmTooltipLines)))
        }
        add(r("mining.hotmReminder", "hotm_helper.upgrade_reminder"))
        add(turnsOn("mining.hotmReminder", "hotm_helper"))
        add(turnsOn("mining.reminderTitle", "hotm_helper.upgrade_reminder", onWith("mining.hotmReminder")))
        add(r("mining.metalDetectorSolver", "metal_detector"))
        add(r("mining.showTitleOnFind", "metal_detector.found_alert"))
        add(turnsOn("mining.playDingOnFind", "metal_detector.found_alert", onWith("mining.showTitleOnFind")))
        add(r("mining.scatha.wormAnnouncer", "scatha"))
        add(r("mining.scatha.wormAnnouncer", "scatha.spawn_alert"))
        add(r("mining.scatha.wormCooldown", "scatha"))
        add(r("mining.scatha.wormCooldown", "scatha.cooldown_alert"))
        add(r("mining.scatha.replacePetMessage", "scatha"))
        add(r("mining.scatha.replacePetMessage", "scatha.replace_pet_message"))
        add(r("mining.scatha.petDropTitle", "scatha"))
        add(r("mining.scatha.petDropTitle", "scatha.pet_drop_alert"))
        add(r(SHAFT_ANNOUNCEMENT, "mineshaft.announce_type"))
        add(turnsOn(SHAFT_ANNOUNCEMENT, "mineshaft"))
        add(r("mining.mineshaft.shaftAnnounceType", "mineshaft.share_shaft", sharesShaftWithParty))
        add(r("mining.mineshaft.showTitle", "mineshaft.title_types", everyShaftTitle, listOf(SHAFT_ANNOUNCEMENT)))
        add(r("mining.mineshaft.corpseWaypoint", "mineshaft.corpse_waypoints"))
        add(turnsOn("mining.mineshaft.corpseWaypoint", "mineshaft"))
        add(r("mining.mineshaft.keyAnnouncement", "mineshaft.missing_keys_alert"))
        add(turnsOn("mining.mineshaft.keyAnnouncement", "mineshaft"))

        add(r("hotkeys.enabled", "command_hotkeys"))

        for (path in listOf("environmental.hideLightning", "misc.hideLightning")) {
            add(r(path, "no_render.world[Lightning]"))
            add(turnsOn(path, "no_render"))
        }
        add(r("misc.hideEntityFire", "no_render.world[Fire on Entities]"))
        add(turnsOn("misc.hideEntityFire", "no_render"))
        add(r("misc.hideImplosions", "no_render.particles[Explosions]"))
        add(turnsOn("misc.hideImplosions", "no_render"))
        add(r("misc.transparentArmorSelf", "no_render.players[Own Armor]", fullyTransparent))
        add(turnsOn("misc.transparentArmorSelf", "no_render", fullyTransparent))
        add(r("misc.transparentArmorOthers", "no_render.players[Other Players Armor]", fullyTransparent))
        add(turnsOn("misc.transparentArmorOthers", "no_render", fullyTransparent))
        add(r("misc.previousServer", "previous_servers.warn_rejoin"))
        add(turnsOn("misc.previousServer", "previous_servers"))
        add(r("misc.previousServerTime", "previous_servers.warn_window", Converters.scale(1.0 / 60.0)))
        add(r("misc.anvilHelper", "anvil_helper.highlight_matches"))
        add(turnsOn("misc.anvilHelper", "anvil_helper"))
        add(r("misc.itemStarStacksize", "item_badges.stars"))
        add(turnsOn("misc.itemStarStacksize", "item_badges"))
        add(r("misc.showHiddenPetCandy", "pet_extras.candy_count"))
        add(turnsOn("misc.showHiddenPetCandy", "pet_extras"))

        add(r("misc.crafthelper.enabled", "craft_helper"))
        add(turnsOn("misc.crafthelper.enableOverlay", "craft_helper"))
        add(r("misc.crafthelper.quickSet", "craft_helper.quick_set"))
        for (path in craftHelperHideCompleted) {
            add(r(path, "craft_helper.hide_completed", anyOn(craftHelperHideCompleted)))
        }
        add(r("misc.crafthelper.disallowedSources", "craft_helper.count_sacks", lacks("SACKS")))
        add(r("misc.crafthelper.disallowedSources", "craft_helper.count_storage", lacks("STORAGE")))

        add(r("overlays.craftHelper", "craft_helper.hud", overlayPosition(5.0, 200.0)))
    }

    private const val HOTKEYS = "data/hotkeys"
    private const val STORAGE_VERSION = "@skyocean:version"
    private const val STORAGE_DATA = "@skyocean:data"

    private fun cleanCommand(raw: Any?): String? {
        val str = raw as? String ?: return null
        return str.trim().trimStart('/').trim().ifEmpty { null }
    }

    private fun namedKey(raw: Any?): String? {
        val str = raw as? String ?: return null
        val name = str.lowercase(Locale.ROOT)
        if (name == "key.keyboard.unknown") return null
        return name.takeIf { it.startsWith("key.keyboard.") || it.startsWith("key.mouse.") }
    }

    private fun plainHotkey(entry: Any?): PortableHotkey? {
        val obj = asMap(entry) ?: return null
        if (obj["enabled"] == false) return null
        val keybind = asMap(obj["keybind"]) ?: return null
        val keys = asList(keybind["keys"]) ?: return null
        if (keys.size != 1) return null
        val settings = asMap(keybind["settings"])
        if (settings != null && settings["context"] == "GUI") return null
        val condition = asMap(obj["condition"]) ?: return null
        if (condition["type"] != "always") return null
        val action = asMap(obj["action"]) ?: return null
        if (action["type"] != "command") return null
        val key = namedKey(keys[0]) ?: return null
        val command = cleanCommand(action["command"]) ?: return null
        return PortableHotkey(key, command)
    }

    private fun storedHotkeys(path: String, data: Any?): List<Any?>? {
        if (data is List<*>) return if (fileName(path) == "hotkeys.json") data else null
        return asMap(data)?.let { asList(it["hotkeys"]) }
    }

    private const val BUTTON_ROW_LENGTH = 7
    private const val BUTTON_ROWS = 2
    private const val BUTTON_TAB_PITCH = 25.0
    private const val BUTTON_TAB_INSET = 4.0
    private const val BUTTON_TOP_ROW_Y = -20.0
    private const val BUTTON_BOTTOM_ROW_Y = 2.0

    private fun inventoryButtons(values: SourceValues): List<PortableInventoryButton> {
        val buttons = mutableListOf<PortableInventoryButton>()
        for (index in 0 until BUTTON_ROW_LENGTH * BUTTON_ROWS) {
            val slot = "buttons.button$index"
            val command = cleanCommand(values["$slot.command"]) ?: continue
            if (values["$slot.disabled"] == true) continue
            val bottom = index >= BUTTON_ROW_LENGTH
            buttons += PortableInventoryButton(
                x = BUTTON_TAB_INSET + BUTTON_TAB_PITCH * (index % BUTTON_ROW_LENGTH),
                y = if (bottom) BUTTON_BOTTOM_ROW_Y else BUTTON_TOP_ROW_Y,
                anchor = if (bottom) ButtonAnchor.BOTTOM_LEFT else ButtonAnchor.TOP_LEFT,
                icon = values["$slot.item"] as? String,
                command = command,
            )
        }
        return buttons
    }

    override fun portable(values: SourceValues, context: ConversionContext): PortableData {
        val stored = asList(values[HOTKEYS]).orEmpty()
        return PortableData(
            hotkeys = stored.mapNotNull(::plainHotkey),
            inventoryButtons = if (values["inventory.inventoryButtons"] == true) inventoryButtons(values) else emptyList(),
        )
    }

    private fun isUsedHotkey(entry: Any?): Boolean {
        val hotkey = asMap(entry) ?: return false
        return hotkey["enabled"] != false && !asList(asMap(hotkey["keybind"])?.get("keys")).isNullOrEmpty()
    }

    override fun leftOut(values: SourceValues, context: ConversionContext): List<Pair<String, String>> {
        if (values["hotkeys.enabled"] != true) return emptyList()
        val stored = asList(values[HOTKEYS]).orEmpty()
        val kept = stored.count { plainHotkey(it) != null }
        return listOfNotNull(entriesLeftOut("hotkeys.enabled", HOTKEYS, stored.count(::isUsedHotkey), kept, "gsm hotkeys are one key that runs a command everywhere"))
    }

    private fun isConfig(json: Map<String, Any?>): Boolean {
        if ("rconfig:version" !in json) return false
        val misc = asMap(json["misc"])
        val mining = asMap(json["mining"])
        val overlays = asMap(json["overlays"])
        val marks = listOf(
            json["prefixGradient"] is String,
            json["modifyIndicator"] is String,
            isObject(json["lore_modifiers"]),
            misc != null && isObject(misc["crafthelper"]),
            mining != null && isObject(mining["scatha"]),
            overlays != null && isObject(overlays["craftHelper"]),
        )
        return marks.count { it } >= 2
    }

    private fun readStorage(path: String, json: Map<String, Any?>): Reading {
        val values = LinkedHashMap<String, Any?>()
        storedHotkeys(path, json[STORAGE_DATA])?.let { values[HOTKEYS] = it }
        return Reading(values)
    }

    override fun read(file: SourceFile, registry: FeatureRegistry): Reading? {
        val json = asMap(file.json) ?: return null
        if (STORAGE_VERSION in json && STORAGE_DATA in json) return readStorage(file.path, json)
        if (!isConfig(json)) return null
        return Reading(flattenObject(json, ::isOverlayPosition), versionText(json["rconfig:version"]))
    }

    override fun ignoresUnmapped(path: String): Boolean = path.startsWith("buttons.")

    override fun ownerSwitches(path: String): List<String> {
        val owners = ownerSwitchPaths(path)
        return if (path in rarityOutlineOptions) owners else owners - RARITY_OUTLINES
    }
}
