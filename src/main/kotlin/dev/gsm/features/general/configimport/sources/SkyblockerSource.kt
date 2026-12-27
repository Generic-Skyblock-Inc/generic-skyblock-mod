package dev.gsm.features.general.configimport.sources

import dev.gsm.core.config.HudAnchor
import dev.gsm.core.feature.FeatureRegistry
import dev.gsm.features.chat.ChatRule
import dev.gsm.features.chat.RuleAction
import dev.gsm.features.chat.RuleMatch
import dev.gsm.features.general.configimport.ConfigSource
import dev.gsm.features.general.configimport.ConversionContext
import dev.gsm.features.general.configimport.Convert
import dev.gsm.features.general.configimport.Converters
import dev.gsm.features.general.configimport.HexOrder
import dev.gsm.features.general.configimport.HudHelper
import dev.gsm.features.general.configimport.PEST_SECTIONS
import dev.gsm.features.general.configimport.PLOT_SECTIONS
import dev.gsm.features.general.configimport.PortableData
import dev.gsm.features.general.configimport.PortableHotkey
import dev.gsm.features.general.configimport.PortableInventoryButton
import dev.gsm.features.general.configimport.PortableShortcut
import dev.gsm.features.general.configimport.PortableWaypoint
import dev.gsm.features.general.configimport.PortableWaypointGroup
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
import dev.gsm.features.general.configimport.defaultWith
import dev.gsm.features.general.configimport.exactInt
import dev.gsm.features.general.configimport.fileName
import dev.gsm.features.general.configimport.finiteNumber
import dev.gsm.features.general.configimport.flattenObject
import dev.gsm.features.general.configimport.isObject
import dev.gsm.features.general.configimport.pathEndsWith
import dev.gsm.features.general.configimport.pick
import dev.gsm.features.general.configimport.versionText
import dev.gsm.features.inventory.QuickNavMigration
import dev.gsm.features.render.TeleportKind
import dev.gsm.features.render.WaypointGroup
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import java.util.Locale

internal object SkyblockerSource : ConfigSource {
    override val id = SourceId.SKYBLOCKER

    private val color = Converters.intColor
    private val filtered: Convert = { v, _, _ ->
        when {
            v == "PASS" -> false
            v is String -> true
            else -> SKIP
        }
    }
    private val notOff: Convert = { v, _, _ ->
        when {
            v == "OFF" -> false
            v is String -> true
            else -> SKIP
        }
    }

    private fun positionFromFields(yPath: String, scalePath: String, sizeRatio: Double = 1.0): Convert = { x, src, _ ->
        val fx = finiteNumber(x)
        val fy = finiteNumber(src[yPath])
        if (fx == null || fy == null) {
            SKIP
        } else {
            val scale = finiteNumber(src[scalePath]) ?: 1.0
            HudHelper.at(fx, fy, scale * sizeRatio)
        }
    }

    private fun r(from: String, to: String, convert: Convert? = null, whenPaths: List<String> = emptyList()) =
        Rule(from, to, convert, whenPaths)

    private fun joined(from: String, to: String, convert: Convert? = null): Rule = Rule(from, to, convert, merge = RuleMerge.COMBINE)

    private fun section(from: String, feature: String, switch: String): List<Rule> =
        listOf(r(from, feature, Converters.ifTrue(true)), joined(from, "$feature.$switch"))

    private fun runSplits(from: String, read: Convert = Converters.bool): List<Rule> = listOf(
        joined(from, "run_timer.lines", Converters.whenOn(read, listOf("Splits"))),
        r(from, "run_summary", Converters.whenOn(read, true)),
        joined(from, "run_summary.parts", Converters.whenOn(read, listOf("Run Time"))),
    )

    private fun switches(src: SourceValues, paths: List<String>): List<Boolean> =
        paths.mapNotNull { src[it] as? Boolean }

    private const val KEY_SHORTCUTS = "general.shortcuts.enableKeyBindingShortcuts"

    private fun allOn(vararg paths: String): Convert = { _, src, _ ->
        val found = switches(src, paths.toList())
        if (found.size == paths.size) found.all { it } else SKIP
    }

    private fun anyOn(vararg paths: String): Convert = { _, src, _ ->
        val found = switches(src, paths.toList())
        if (found.isNotEmpty()) found.any { it } else SKIP
    }

    private fun unlessOff(path: String): Convert = { v, src, _ ->
        if (v is Boolean) v && src[path] != false else SKIP
    }

    private fun whenAllAgree(vararg paths: String): Convert = { _, src, _ ->
        val found = switches(src, paths.toList())
        if (found.size == paths.size && found.all { it == found[0] }) found[0] else SKIP
    }

    private fun replacing(placeholder: String, value: String): Convert = { v, _, _ ->
        if (v is String) v.replace(placeholder, value) else SKIP
    }

    private val killMessages = arrayOf("dungeons.mimicMessage.sendMimicMessage", "dungeons.princeMessage.sendPrinceMessage")
    private val lividHighlights = arrayOf("dungeons.livid.enableLividColorGlow", "dungeons.livid.enableLividColorBoundingBox")
    private val starredMobHighlights = arrayOf("dungeons.starredMobGlow", "dungeons.starredMobBoundingBoxes")
    private val scoreMessages = arrayOf("dungeons.dungeonScore.enableDungeonScore270Message", "dungeons.dungeonScore.enableDungeonScore300Message")
    private val scoreSounds = arrayOf("dungeons.dungeonScore.enableDungeonScore270Sound", "dungeons.dungeonScore.enableDungeonScore300Sound")
    private fun scoreAlert(score: Int): List<Rule> {
        val parts = listOf("Title", "Message", "Sound").map { "dungeons.dungeonScore.enableDungeonScore$score$it" }.toTypedArray()
        return parts.map { r(it, if (score == 300) "dungeon_score.alert_s_plus" else "dungeon_score.alert_s", anyOn(*parts)) }
    }
    private val voidgloomHelpers = arrayOf(
        "slayers.endermanSlayer.enableYangGlyphsNotification",
        "slayers.endermanSlayer.highlightBeacons",
        "slayers.endermanSlayer.highlightNukekubiHeads",
    )
    private const val SLOT_TEXT_MODE = "uiAndVisuals.slotText.slotTextMode"
    private fun shownSlotText(vararg ids: String): Convert = { mode, src, _ ->
        val shown = ids.map { src["uiAndVisuals.slotText.textEnabled.$it"] != false }
        if (mode == "DISABLED") SKIP else shown.any { it }
    }
    private fun slotText(to: String, vararg ids: String): Rule = r(SLOT_TEXT_MODE, to, shownSlotText(*ids)).copy(carriesOff = true)
    private val quickQuantitySlots = (1..3).map { "uiAndVisuals.bazaarQuickQuantities.slot${it}Quantity" }
    private val quickQuantities: Convert = { _, src, _ ->
        val amounts = quickQuantitySlots.map { exactInt(src[it]) }
        if (amounts.all { it != null && it > 0 }) amounts.joinToString(", ") else SKIP
    }
    private const val FULL_FLAME_HEIGHT = 100.0
    private val loweredFlames: Convert = { height, _, _ ->
        finiteNumber(height)?.let { it < FULL_FLAME_HEIGHT } ?: SKIP
    }
    private val storageColumns: Convert = { perRow, _, _ ->
        finiteNumber(perRow)?.takeIf { it > 0.0 } ?: SKIP
    }
    private const val FANCY_AUCTION_HOUSE = "uiAndVisuals.fancyAuctionHouse.enabled"
    private const val SECRET_WAYPOINTS = "dungeons.secretWaypoints.enableSecretWaypoints"
    private val alwaysShownWaypointTypes = listOf("Secret", "Etherwarp", "Move", "Look", "Block", "None")
    private val customWaypointTypes = listOf(
        "dungeons.secretWaypoints.enableAotvWaypoints" to "AOTV",
        "dungeons.secretWaypoints.enablePearlWaypoints" to "Pearl",
        "dungeons.secretWaypoints.enableSuperboomWaypoints" to "Superboom",
        "dungeons.secretWaypoints.enableStonkWaypoints" to "Stonk",
        "dungeons.secretWaypoints.enableEntranceWaypoints" to "Entrance",
        "dungeons.secretWaypoints.enablePrinceWaypoints" to "Prince",
        "dungeons.secretWaypoints.enableDefaultWaypoints" to "Normal",
    )
    private val shownWaypointTypes: Convert = { _, src, _ ->
        alwaysShownWaypointTypes + customWaypointTypes.filter { (p, _) -> src.containsKey(p) && src[p] == true }.map { it.second }
    }
    private fun eventReminder(event: String) = "eventNotifications.events.$event.enabled"
    private val darkAuctionReminder = eventReminder("Dark Auction")
    private val jacobContestReminder = eventReminder("Jacob's Farming Contest")
    private val otherEventReminders = listOf(
        "New Year Celebration" to "New Year Celebration",
        "Spooky Festival" to "Spooky Festival",
        "Season of Jerry" to "Season of Jerry",
        "Traveling Zoo" to "Traveling Zoo",
        "Cult of the Fallen Star" to "Cult of the Fallen Star",
        "Bonus Fishing Festival" to "Fishing Festival",
        "Bonus Mining Fiesta" to "Mining Fiesta",
        "Election Booth Opens" to "Election Booth Opens",
        "Mayor Election" to "Election Booth Opens",
        "Election Over!" to "Election Over",
        "Harvest Feast Begins" to "Harvest Feast",
        "Harvest Feast" to "Harvest Feast",
        "Hoppity's Hunt Begins" to "Hoppity's Hunt",
        "Hoppity's Hunt" to "Hoppity's Hunt",
        "Jerry's Workshop Opens" to "Jerry's Workshop",
        "Jerry's Workshop" to "Jerry's Workshop",
        "Mayor Jerry" to "Mayor Jerry",
        "Year of the Pig Begins" to "Year of the Pig",
    ).map { (event, option) -> eventReminder(event) to option }
    private val rareDropEffects = listOf(
        "general.specialEffects.rareDropEffects",
        "general.specialEffects.rareDungeonDropEffects",
        "general.specialEffects.rareDyeDropEffects",
        "general.specialEffects.trophyDropEffects",
    )
    private val reminderOn: Convert = { v, src, _ ->
        if (v is Boolean) v && src["eventNotifications.criterion"] != "NONE" else SKIP
    }

    private const val SKYBLOCKER_MAP_PIXELS = 128.0
    private const val MILLIS_PER_TICK = 50.0
    private const val GSM_MAP_PIXELS = 136.0
    private const val SKYBLOCKER_CRYSTALS_MAP_PIXELS = 62.0
    private const val GSM_CRYSTALS_MAP_PIXELS = 64.0

    private val renamedPaths = listOf(
        "foraging.galatea" to "foraging.moongladeMarsh",
        "hunting.huntingMobs" to "hunting.moongladeMobs",
        "mining.enablePickobulusHelper" to "mining.pickobulusHelper.enablePickobulusHelper",
        "farming.garden.pestHighlighter" to "farming.pestHighlighter.enabled",
        "farming.garden.vinylHighlighter" to "farming.pestHighlighter.vinylHighlighter",
        "farming.garden.enableStereoHarmonyHelperForContest" to "farming.pestHighlighter.enableStereoHarmonyHelperForContest",
        "farming.garden.lockMouseGroundOnly" to "farming.mouseLock.lockMouseGroundOnly",
        "farming.garden.gardenPlotsWidget" to "farming.plotsWidget.enabled",
        "farming.visitorHelper.visitorHelper" to "farming.visitorHelper.enabled",
        "farming.visitorHelper.visitorHelperGardenOnly" to "farming.visitorHelper.showInGardenOnly",
    )

    private fun withCurrentPaths(values: Map<String, Any?>): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>(values.size)
        for ((path, value) in values) {
            val renamed = renamedPaths.firstOrNull { (before, _) -> path == before || path.startsWith("$before.") }
            val current = if (renamed != null) renamed.second + path.substring(renamed.first.length) else path
            if (renamed == null || current !in values) out[current] = value
        }
        return out
    }

    private data class Point(val h: Double, val v: Double)
    private data class WidgetPlacement(
        val location: String,
        val anchoredTo: String?,
        val from: Point,
        val own: Point,
        val x: Double,
        val y: Double,
        val scale: Double,
        val options: Map<String, Any?>,
    )
    private data class InitialPlacement(val from: Point, val own: Point, val x: Double, val y: Double)
    private data class HudWidget(
        val id: String,
        val hud: String?,
        val locations: List<String>? = null,
        val initial: InitialPlacement? = null,
        val sizeRatio: ((SourceValues) -> Double)? = null,
        val shownAs: List<String>? = null,
        val enables: List<String> = emptyList(),
        val options: Map<String, List<String>> = emptyMap(),
    )

    private val topLeft = Point(0.0, 0.0)
    private val newWidgetPlacement = InitialPlacement(topLeft, topLeft, 5.0, 5.0)
    private val horizontal = mapOf("LEFT" to 0.0, "CENTER" to 0.5, "RIGHT" to 1.0)
    private val vertical = mapOf("TOP" to 0.0, "CENTER" to 0.5, "BOTTOM" to 1.0)
    private val foragingIslands = listOf("foraging_2", "foraging_3")

    private val crystalsMapRatio: (SourceValues) -> Double = { src ->
        val scaling = finiteNumber(src["mining.crystalsHud.mapScaling"])
        (if (scaling != null && scaling > 0.0) scaling else 1.0) * SKYBLOCKER_CRYSTALS_MAP_PIXELS / GSM_CRYSTALS_MAP_PIXELS
    }

    private val hudWidgets = listOf(
        HudWidget("hud_slayer", "slayer.slayer", listOf("combat_1", "combat_3", "crimson_isle", "foraging_1", "hub", "rift")),
        HudWidget(
            "hud_end", "zealots_and_nodes.end_hud", listOf("combat_3"),
            shownAs = listOf("zealots_and_nodes"),
            options = mapOf(
                "zealot_kills" to listOf("zealots_and_nodes.zealot_counter"),
                "protector_location" to listOf("zealots_and_nodes.protector_tracker"),
            ),
        ),
        HudWidget(
            "hud_crystals", "crystal_hollows.crystals_map", listOf("crystal_hollows"),
            initial = InitialPlacement(Point(1.0, 0.0), Point(1.0, 0.0), -5.0, -5.0),
            sizeRatio = crystalsMapRatio,
            enables = listOf("crystal_hollows"),
        ),
        HudWidget(
            "hud_fishing", "barn_timer.timer",
            options = mapOf(
                "creature_counter" to listOf("barn_timer"),
                "fishing_timer" to listOf("bobber_timer", "bobber_timer.bobber_timer"),
            ),
        ),
        HudWidget("hud_lasso", "lasso_timer.lasso_hud", foragingIslands, shownAs = listOf("lasso_timer")),
        HudWidget(
            "hud_treeprogress", "tree_progress.tree_progress_hud", foragingIslands,
            shownAs = listOf("tree_progress.tree_progress"),
            enables = listOf("tree_progress"),
        ),
        HudWidget(
            "sweep_details", "tree_progress.sweep_details_hud",
            foragingIslands + listOf("foraging_1", "garden", "hub"),
            shownAs = listOf("tree_progress.sweep_details"),
            enables = listOf("tree_progress"),
        ),
        HudWidget("powder_mining_tracker", "powder_session.powder_hud", listOf("crystal_hollows"), shownAs = listOf("powder_session")),
        HudWidget(
            "dungeon_splits", "run_timer.hud", listOf("dungeon"),
            initial = InitialPlacement(Point(0.0, 0.5), Point(0.0, 0.5), 5.0, 0.0),
            shownAs = listOf("run_timer"),
        ),
        HudWidget("terminal_hud", "terminal_progress.terminal_progress", listOf("dungeon")),
        HudWidget("item_pickup", "item_pickup_log.hud", shownAs = listOf("item_pickup_log")),
        HudWidget(
            "commissions", "commission_waypoints.commissions", listOf("crystal_hollows", "mineshaft", "mining_3"),
            initial = InitialPlacement(Point(0.0, 1.0), topLeft, 5.0, 5.0),
            shownAs = listOf("commission_waypoints", "commission_waypoints.show_commissions"),
        ),
        HudWidget("composter", null, listOf("garden"), shownAs = emptyList()),
        HudWidget("dungeon_buffs", "blessings_hud.hud", listOf("dungeon"), shownAs = listOf("blessings_hud")),
        HudWidget("active_effects", "effect_timers.hud", shownAs = listOf("effect_timers")),
        HudWidget(
            "dungeon_deaths", "dungeon_teammates.death_hud", listOf("dungeon"),
            shownAs = listOf("dungeon_teammates.death_counter"),
            enables = listOf("dungeon_teammates"),
        ),
        HudWidget("pet", "pet_hud.hud", enables = listOf("pet_hud")),
        HudWidget("forges", "forge.forge_hud", enables = listOf("forge")),
        HudWidget("crop_milestones", "crop_milestones.crop_milestone", listOf("garden"), enables = listOf("crop_milestones")),
        HudWidget("dungeon_puzzles", "puzzle_timers.puzzle_hud", listOf("dungeon"), enables = listOf("puzzle_timers")),
    )

    private val legacyWidgetIds = mapOf(
        "sweepDetails" to "sweep_details",
        "Lasso HUD" to "hud_lasso",
        "Dungeon Splits" to "dungeon_splits",
        "Item Pickup" to "item_pickup",
    )
    private val legacyHudLayerIds = setOf("sweep_details", "powder_mining_tracker", "dungeon_splits", "item_pickup")

    private fun currentWidgetId(id: String) = legacyWidgetIds[id] ?: id

    private fun pointOf(value: Any?): Point? {
        val obj = asMap(value) ?: return null
        val h = horizontal[obj["h"]?.toString()] ?: return null
        val v = vertical[obj["v"]?.toString()] ?: return null
        return Point(h, v)
    }

    private fun placementOf(location: String, rule: Map<String, Any?>, options: Map<String, Any?>): WidgetPlacement? {
        val from = pointOf(rule["parent_anchor"]) ?: return null
        val own = pointOf(rule["this_anchor"]) ?: return null
        val rx = finiteNumber(rule["relative_x"]) ?: return null
        val ry = finiteNumber(rule["relative_y"]) ?: return null
        val parent = rule["parent"] as? String
        val anchoredTo = if (parent != null && parent != "screen") currentWidgetId(parent) else null
        val rawScale = finiteNumber(options["scale"])
        val scale = if (rawScale != null && rawScale > 0.0) rawScale else 1.0
        return WidgetPlacement(location, anchoredTo, from, own, rx, ry, scale, options)
    }

    private fun currentHudLayer(location: String, screen: Any?): Map<String, WidgetPlacement?> {
        val layer = LinkedHashMap<String, WidgetPlacement?>()
        val hud = asMap(asMap(screen)?.get("hud"))
        val widgets = asMap(hud?.get("widgets")) ?: return layer
        for ((id, rawWidget) in widgets) {
            val widget = asMap(rawWidget)
            val cfg = widget?.let { asMap(it["config"]) }
            val pos = widget?.let { asMap(it["position"]) }
            layer[id] = if (cfg != null && pos != null) placementOf(location, pos, cfg) else null
        }
        return layer
    }

    private fun legacyHudLayer(location: String, widgets: Any?): Map<String, WidgetPlacement?> {
        val layer = LinkedHashMap<String, WidgetPlacement?>()
        val map = asMap(widgets) ?: return layer
        for ((legacyId, rawRule) in map) {
            val rule = asMap(rawRule) ?: continue
            val id = currentWidgetId(legacyId)
            val onHud = rule["layer"] == "HUD" ||
                (rule["layer"] != "MAIN_TAB" && rule["layer"] != "SECONDARY_TAB" && ("hud" in id || id in legacyHudLayerIds))
            if (onHud) layer[id] = placementOf(location, rule, emptyMap())
        }
        return layer
    }

    private fun inOwnLocations(widget: HudWidget, placed: List<WidgetPlacement>): List<WidgetPlacement> =
        if (widget.locations == null) placed else placed.filter { it.location in widget.locations }

    private fun readHudWidgets(json: Any?, path: String): Map<String, Any?>? {
        val obj = asMap(json) ?: return null
        val current = isObject(obj["configs"])
        val screens = asMap(if (current) obj["configs"] else obj["positions"]) ?: return null

        val placements = LinkedHashMap<String, MutableList<WidgetPlacement>>()
        for ((location, screen) in screens) {
            val layer = if (current) currentHudLayer(location, screen) else legacyHudLayer(location, screen)
            for ((id, placement) in layer) {
                if (placement == null) continue
                val anchoredTo = placement.anchoredTo?.takeIf { it in layer }
                placements.getOrPut(id) { mutableListOf() }.add(placement.copy(anchoredTo = anchoredTo))
            }
        }

        val values = LinkedHashMap<String, Any?>()
        for ((id, placed) in placements) values["hudWidgets.$id"] = placed
        if (!current) return values

        for (id in placements.keys) {
            if (hudWidgets.none { it.id == id }) values["hudWidgets.$id.shown"] = true
        }
        for (widget in hudWidgets) {
            val shownIn = inOwnLocations(widget, placements[widget.id].orEmpty())
            if (widget.shownAs != null || widget.enables.isNotEmpty()) values["hudWidgets.${widget.id}.shown"] = shownIn.isNotEmpty()
            for (option in widget.options.keys) {
                values["hudWidgets.${widget.id}.$option"] = shownIn.any { it.options[option] != false }
            }
        }
        return values
    }

    private fun isInitial(p: WidgetPlacement, initial: InitialPlacement): Boolean =
        p.from == initial.from && p.own == initial.own && p.x == initial.x && p.y == initial.y

    private data class PlacementGroupKey(val from: Point, val own: Point, val x: Double, val y: Double, val scale: Double)

    private fun mostUsedPlacement(placed: List<WidgetPlacement>): WidgetPlacement? {
        val groups = LinkedHashMap<PlacementGroupKey, MutableList<WidgetPlacement>>()
        for (p in placed) {
            groups.getOrPut(PlacementGroupKey(p.from, p.own, p.x, p.y, p.scale)) { mutableListOf() }.add(p)
        }
        return groups.values
            .sortedWith(compareByDescending<List<WidgetPlacement>> { it.size }.thenBy { group -> group.minOf { it.location } })
            .firstOrNull()
            ?.firstOrNull()
    }

    private val anchorRows = listOf("TOP", "CENTER", "BOTTOM")
    private val anchorCols = listOf("LEFT", "CENTER", "RIGHT")
    private fun anchorAt(point: Point): HudAnchor {
        val raw = "${anchorRows[(point.v * 2).toInt()]}_${anchorCols[(point.h * 2).toInt()]}"
        return HudAnchor.valueOf(if (raw == "CENTER_CENTER") "CENTER" else raw)
    }

    private fun widgetPosition(widget: HudWidget): Convert = { placed, src, context ->
        val list = asList(placed)?.filterIsInstance<WidgetPlacement>()
        if (list == null) {
            SKIP
        } else {
            val moved = inOwnLocations(widget, list).filter { p ->
                p.anchoredTo == null && !isInitial(p, newWidgetPlacement) && (widget.initial == null || !isInitial(p, widget.initial))
            }
            val chosen = mostUsedPlacement(moved)
            if (chosen == null) {
                SKIP
            } else {
                val percent = finiteNumber(src["uiAndVisuals.tabHud.tabHudScale"])
                val hudScale = if (percent != null && percent > 0.0) percent / 100.0 else 1.0
                val acrossX = chosen.from.h - chosen.own.h
                val acrossY = chosen.from.v - chosen.own.v
                HudHelper.at(
                    chosen.x * hudScale + (if (acrossX == 0.0) 0.0 else acrossX * context.screen.width),
                    chosen.y * hudScale + (if (acrossY == 0.0) 0.0 else acrossY * context.screen.height),
                    hudScale * chosen.scale * (widget.sizeRatio?.invoke(src) ?: 1.0),
                    anchorAt(chosen.own),
                )
            }
        }
    }

    private val hudWidgetRules: List<Rule> = hudWidgets.flatMap { widget ->
        buildList {
            if (widget.hud != null) add(r("hudWidgets.${widget.id}", widget.hud, widgetPosition(widget)))
            for (to in widget.shownAs.orEmpty()) add(r("hudWidgets.${widget.id}.shown", to))
            for (to in widget.enables) add(r("hudWidgets.${widget.id}.shown", to, Converters.ifTrue(true)))
            for ((option, targets) in widget.options) {
                for (to in targets) add(r("hudWidgets.${widget.id}.$option", to))
            }
        }
    }

    private fun shownByMainConfig(widget: String, flag: String = "shown"): Convert = { shown, src, _ ->
        if (src.containsKey("hudWidgets.$widget.$flag") || shown !is Boolean) SKIP else shown
    }

    private const val QUICK_NAV = "quickNav.enableQuickNav"
    private const val QUICK_NAV_BUTTONS = 14
    private val itemIdPattern = Regex("^[a-z0-9_.:-]+$")

    private fun quickNavCommands(values: SourceValues): Map<Int, String> = (1..QUICK_NAV_BUTTONS).mapNotNull { number ->
        val command = (values["quickNav.button$number.clickEvent"] as? String)?.trim().orEmpty()
        if (values["quickNav.button$number.render"] == false || command.isEmpty()) null else number to command
    }.toMap()

    private fun quickNavButtons(values: SourceValues): List<PortableInventoryButton> {
        val commands = quickNavCommands(values)
        val row = (1..QUICK_NAV_BUTTONS).map { number ->
            val icon = (values["quickNav.button$number.itemData.item"] as? String).orEmpty().trim().lowercase(Locale.ROOT).replace("minecraft:", "")
            val command = commands[number].orEmpty()
            JsonPrimitive(if (command.startsWith("/") && command.length > 1 && itemIdPattern.matches(icon)) "$icon $command" else "")
        }
        if (values[QUICK_NAV] != true) return emptyList()
        return QuickNavMigration.buttons(JsonArray(row)).map { button ->
            PortableInventoryButton(button.x.toDouble(), button.y.toDouble(), button.anchor, button.icon, button.command, button.size)
        }
    }

    private data class ChatFilter(val pattern: String, val replacement: String, val whole: ChatRule)
    private data class ChatAlert(val pattern: String, val regex: Boolean, val title: String, val sound: Boolean, val whole: ChatRule)
    private data class ChatRuleSlots(val filters: List<ChatFilter>, val alerts: List<ChatAlert>)

    private const val GSM_CHAT_RULE_SLOTS = 3
    private val regexSpecial = Regex("[\\\\^$.|?*+()\\[\\]{}]")
    private val groupReference = Regex("[\$\\\\]")

    private fun appliesEverywhere(locations: Any?): Boolean =
        locations == "" || (locations is List<*> && locations.all { it == "unknown" })

    private fun chatRuleSlots(rules: Any?): ChatRuleSlots {
        val filters = mutableListOf<ChatFilter>()
        val alerts = mutableListOf<ChatAlert>()
        val list = asList(rules) ?: return ChatRuleSlots(filters, alerts)
        for (raw in list) {
            val rule = asMap(raw) ?: continue
            if (rule["enabled"] != true || rule["includeFormatting"] == true || !appliesEverywhere(rule["locations"])) continue
            val filter = rule["filter"] as? String ?: continue
            if (filter.trim().isEmpty()) continue
            val ignoreCase = rule["ignoreCase"] == true
            val isRegex = rule["regex"] == true
            val partial = rule["partialMatch"] == true
            val body = if (isRegex) {
                if (ignoreCase) filter.lowercase(Locale.ROOT) else filter
            } else {
                filter.replace(regexSpecial) { "\\${it.value}" }
            }
            val bounded = if (partial) body else "^(?:$body)$"
            val pattern = (if (ignoreCase) "(?i)" else "") + bounded
            val whole = ChatRule(
                match = if (isRegex) bounded else filter,
                mode = if (isRegex) RuleMatch.REGEX else if (partial) RuleMatch.CONTAINS else RuleMatch.EXACT,
                matchCase = !ignoreCase,
            )
            fun usable(text: Any?): String? =
                (text as? String)?.takeIf { it.trim().isNotEmpty() && !groupReference.containsMatchIn(it) }

            if (rule["hideOriginalMessage"] == true) {
                filters += ChatFilter(pattern, "", whole)
            } else {
                usable(rule["chatMessage"])?.let { filters += ChatFilter(pattern, it, whole.copy(action = RuleAction.REPLACE, text = it.trim())) }
            }

            val announced = asMap(rule["announcementMessage"])?.get("message")
            val usableTitle = usable(announced) ?: continue
            val plain = !isRegex && partial && ignoreCase && filter == filter.trim()
            val sound = rule["customSound"] != null
            alerts += ChatAlert(
                if (plain) filter else pattern, !plain, usableTitle, sound,
                whole.copy(action = RuleAction.ALERT, text = usableTitle.trim(), sound = sound),
            )
        }
        return ChatRuleSlots(filters, alerts)
    }

    private val chatRuleRules: List<Rule> = buildList {
        val anySlots: Convert = { rules, _, _ ->
            val slots = chatRuleSlots(rules)
            if (slots.filters.size + slots.alerts.size > 0) true else SKIP
        }
        add(r("chatRules", "chat_ruleset", anySlots))
        add(joined("chatRules", "chat_ruleset.notifications", anySlots))
        add(joined("chatRules", "chat_ruleset.message_rules", anySlots))
        for (i in 0 until GSM_CHAT_RULE_SLOTS) {
            val slot = i + 1
            add(r("chatRules", "chat_ruleset.rule_${slot}_pattern", { rules, _, _ -> chatRuleSlots(rules).filters.getOrNull(i)?.pattern ?: SKIP }))
            add(r("chatRules", "chat_ruleset.rule_${slot}_replacement", { rules, _, _ -> chatRuleSlots(rules).filters.getOrNull(i)?.replacement ?: SKIP }))
            add(r("chatRules", "chat_ruleset.notify_${slot}_pattern", { rules, _, _ -> chatRuleSlots(rules).alerts.getOrNull(i)?.pattern ?: SKIP }))
            add(r("chatRules", "chat_ruleset.notify_${slot}_regex", { rules, _, _ -> chatRuleSlots(rules).alerts.getOrNull(i)?.regex ?: SKIP }))
            add(r("chatRules", "chat_ruleset.notify_${slot}_title", { rules, _, _ -> chatRuleSlots(rules).alerts.getOrNull(i)?.title ?: SKIP }))
            add(r("chatRules", "chat_ruleset.notify_${slot}_sound", { rules, _, _ -> chatRuleSlots(rules).alerts.getOrNull(i)?.sound ?: SKIP }))
        }
        add(r("chatRules", "chat_ruleset.rules", { rules, _, context -> joinedChatRules(context, gsmChatRules(rules)) }))
    }

    private fun gsmChatRules(rules: Any?): List<ChatRule> {
        val slots = chatRuleSlots(rules)
        return slots.filters.map(ChatFilter::whole) + slots.alerts.map(ChatAlert::whole)
    }

    private val standaloneSwitches: List<Pair<String, List<String>>> = listOf(
        "floor_boss_solvers" to listOf("dungeons.theProfessor.floor3GuardianHealthDisplay", *lividHighlights, "dungeons.livid.enableLividColorTitle"),
        "terminal_progress" to listOf("dungeons.goldor.enableGoldorWaypoints"),
        "mimic_detector" to listOf("dungeons.batMessage.sendBatMessage"),
        "dungeon_highlights" to listOf("dungeons.doorHighlight.enableDoorHighlight", *starredMobHighlights, "dungeons.highlightDoorKeys"),
        "dungeon_score" to listOf(
            "dungeons.dungeonScore.enableDungeonScore270Title", "dungeons.dungeonScore.enableDungeonScore300Title", *scoreMessages, *scoreSounds,
        ),
        "chest_profit" to listOf("dungeons.dungeonChestProfit.croesusProfit", "dungeons.croesusHelper"),
        "dungeon_item_helpers" to listOf("dungeons.salvageHelper", "dungeons.sellableItemsHighlighter", "general.itemTooltip.dungeonQuality"),
        "dungeon_teammates" to listOf("dungeons.classBasedPlayerGlow"),
        "item_value_tooltip" to listOf("general.itemTooltip.enableObtainedDate"),
        "museum_overlay" to listOf("general.itemTooltip.enableMuseumInfo"),
        "container_preview" to listOf("uiAndVisuals.compactorDeletorPreview"),
        "reminders" to listOf("helpers.enableNewYearCakesHelper"),
        "mayor" to listOf("helpers.jerry.enableJerryTimer"),
        "carnival" to listOf("helpers.carnival.zombieShootoutHelper"),
        "century_raffle" to listOf("helpers.centuryRaffle.enableRaffleTaskHighlight"),
        "barn_timer" to listOf("helpers.fishing.seaCreatureCapNotification"),
        "kuudra_waypoints" to listOf("crimsonIsle.kuudra.supplyWaypoints", "crimsonIsle.kuudra.ballistaBuildWaypoints"),
        "kuudra_pearls" to listOf("crimsonIsle.kuudra.safeSpotWaypoints", "crimsonIsle.kuudra.pearlWaypoints"),
        "kuudra_alerts" to listOf("crimsonIsle.kuudra.noArrowPoisonWarning", "crimsonIsle.kuudra.dangerWarning"),
        "dojo_helpers" to listOf(
            "enableForceHelper", "enableStaminaHelper", "enableMasteryHelper", "enableDisciplineHelper", "enableSwiftnessHelper",
            "enableControlHelper", "enableTenacityHelper",
        ).map { "crimsonIsle.dojo.$it" },
        "pickaxe_ability" to listOf("mining.enableDrillFuel", "mining.pickobulusHelper.enablePickobulusHelper"),
        "dwarven_solvers" to listOf("mining.dwarvenMines.solveFetchur", "mining.dwarvenMines.solvePuzzler"),
        "commission_waypoints" to listOf("mining.commissionHighlight"),
        "crystal_hollows" to listOf("mining.crystalsWaypoints.findInChat", "mining.crystalsWaypoints.wishingCompassSolver"),
        "cold" to listOf("mining.glacite.coldOverlay"),
        "tree_progress" to listOf("foraging.enableTreeFelledNotification", "foraging.sweepOverlay.enableSweepOverlay"),
        "galatea" to listOf(
            "foraging.moongladeMarsh.solveForestTemplePuzzle", "foraging.moongladeMarsh.enableLushlilacHighlighter",
            "foraging.moongladeMarsh.enableSeaLumiesHighlighter", "foraging.moongladeMarsh.enableTunerSolver",
            "hunting.moongladeMobs.silencePhantoms",
        ),
        "torrhus_canyon" to listOf(
            "solveDesertTemplePuzzles", "enableRubyVeilshroomHighlighter", "enableHoneyhiveHighlighter",
        ).map { "foraging.torrhusCanyon.$it" },
        "hunting_menus" to listOf("hunting.huntingBox.enabled"),
        "shard_mob_highlights" to listOf(
            "hunting.moongladeMobs.highlightHideonleaf", "hunting.moongladeMobs.highlightShellwise", "hunting.moongladeMobs.highlightCoralot",
            "hunting.moongladeMobs.highlightInvisibug", "hunting.torrhusMobs.highlightHideonsun", "hunting.torrhusMobs.highlightBlueJay",
        ),
        "trapper_helpers" to listOf("otherLocations.barn.enableCallTrevorMessage"),
        "colosseum" to listOf("otherLocations.rift.blobbercystGlow"),
        "zealots_and_nodes" to listOf("otherLocations.end.waypoint"),
        "slayer" to listOf(
            "slayers.miniBossSpawnAlert", "slayers.endermanSlayer.lazerTimer", "slayers.blazeSlayer.attunementHighlights",
            "slayers.vampireSlayer.enableHolyIceIndicator", "slayers.vampireSlayer.enableSteakStakeIndicator",
        ),
        "slayer_cleanup" to listOf("slayers.wolfSlayer.hideSvenPupNametag"),
    )
    private val standaloneSwitchRules: List<Rule> = standaloneSwitches.flatMap { (feature, paths) ->
        paths.map { from -> r(from, feature, Converters.ifTrue(true)) }
    }

    private val statusBarRules: List<Rule> = listOf(
        "health" to "Health", "intelligence" to "Mana", "defense" to "Defense",
        "experience" to "Experience", "speed" to "Speed", "air" to "Air",
    ).map { (bar, entry) -> joined("statusBars.$bar.enabled", "status_bars.bars[$entry]") }

    private val statusBarNames = listOf("health", "intelligence", "defense", "experience", "speed", "air", "vitality")
    private val barHexColor = Converters.hexColor(HexOrder.RGBA)
    private fun barColor(index: Int): Convert = { colors, src, context -> barHexColor(asList(colors)?.getOrNull(index), src, context) }
    private val hidesEveryBarText: Convert = { _, src, _ ->
        val shown = statusBarNames.filter { src["statusBars.$it.enabled"] == true }
        if (shown.isNotEmpty() && shown.all { src["statusBars.$it.text_position"] == "OFF" }) false else SKIP
    }

    private val statusBarLookRules: List<Rule> = buildList {
        add(joined("statusBars.vitality.enabled", "status_bars.bars[Vitality]"))
        for ((bar, setting) in listOf(
            "health" to "health_color", "intelligence" to "mana_color", "defense" to "defense_color", "vitality" to "vitality_color",
        )) add(r("statusBars.$bar.colors", "status_bars.$setting", barColor(0)))
        add(r("statusBars.intelligence.colors", "status_bars.overflow_mana_color", barColor(1)))
        for (bar in statusBarNames) add(joined("statusBars.$bar.text_position", "status_bars.numbers", hidesEveryBarText))
    }

    private const val DEFAULT_LEAP_SCALE = 1.2

    private val cryptsPlaceholder = Regex("\\[crypts]", RegexOption.IGNORE_CASE)

    override val rules: List<Rule> = buildList {
        add(r("dungeons.dungeonMap.enableMap", "dungeon_map"))
        add(r("dungeons.dungeonMap.fancyMap", "dungeon_map.player_heads"))
        add(r("dungeons.dungeonMap.showRoomLabels", "dungeon_map.show_room_labels"))
        add(r("dungeons.dungeonMap.roomLabelType", "dungeon_map.room_text", Converters.map(mapOf(
            "ROOM_NAME_AND_SECRETS_FOUND" to "name and secrets", "ROOM_NAME" to "name", "SECRETS_FOUND" to "secrets",
        ))))
        add(r("dungeons.dungeonMap.hideCheckmarks", "dungeon_map.show_checkmarks", { hidden, src, _ ->
            if (hidden is Boolean) src["dungeons.dungeonMap.showRoomLabels"] == false || !hidden else SKIP
        }).copy(carriesOff = true))
        add(r("dungeons.dungeonMap.showOutline", "dungeon_map.show_border"))

        add(r("dungeons.leapOverlay.enableLeapOverlay", "spirit_leap"))
        add(r("dungeons.leapOverlay.enableLeapOverlay", "spirit_leap.vanilla_menu", Converters.not))
        add(r("dungeons.leapOverlay.enableLeapMessage", "spirit_leap.party_chat"))
        add(r("dungeons.leapOverlay.leapMessage", "spirit_leap.party_message", replacing("[name]", "{name}")))
        add(r("dungeons.leapOverlay.showMap", "spirit_leap.map_leap"))
        add(r("dungeons.leapOverlay.scale", "spirit_leap.menu_scale", Converters.scale(1.0 / DEFAULT_LEAP_SCALE)))

        add(r("dungeons.puzzleSolvers.solveTicTacToe", "dungeon_puzzles.solvers[Tic Tac Toe]"))
        add(r("dungeons.puzzleSolvers.solveThreeWeirdos", "dungeon_puzzles.solvers[Three Weirdos]"))
        add(r("dungeons.puzzleSolvers.creeperSolver", "dungeon_puzzles.solvers[Creeper Beams]"))
        add(r("dungeons.puzzleSolvers.waterboardOneFlow", "dungeon_puzzles.solvers[Water Board]"))
        add(r("dungeons.puzzleSolvers.previewWaterPath", "dungeon_puzzles.lines[Water Path]"))
        add(r("dungeons.puzzleSolvers.previewLeverEffects", "dungeon_puzzles.lines[Water Preview]"))
        add(r("dungeons.puzzleSolvers.blazeSolver", "dungeon_puzzles.solvers[Blaze]"))
        add(r("dungeons.puzzleSolvers.solveBoulder", "dungeon_puzzles.solvers[Boulder]"))
        add(r("dungeons.puzzleSolvers.solveIceFill", "dungeon_puzzles.solvers[Ice Fill]"))
        add(r("dungeons.puzzleSolvers.solveSilverfish", "dungeon_puzzles.solvers[Ice Path]"))
        add(r("dungeons.puzzleSolvers.solveTrivia", "dungeon_puzzles.solvers[Quiz]"))
        add(r("dungeons.puzzleSolvers.solveTeleportMaze", "dungeon_puzzles.solvers[Teleport Maze]"))
        for (k in listOf("solveTicTacToe", "solveThreeWeirdos", "creeperSolver", "waterboardOneFlow", "blazeSolver", "solveBoulder", "solveIceFill", "solveSilverfish", "solveTrivia", "solveTeleportMaze")) {
            add(r("dungeons.puzzleSolvers.$k", "dungeon_puzzles"))
        }

        add(r("dungeons.theProfessor.fireFreezeStaffTimer", "professor_helper"))
        add(r("dungeons.theProfessor.fireFreezeStaffTimer", "professor_helper.fire_freeze_alert"))
        add(r("dungeons.theProfessor.floor3GuardianHealthDisplay", "floor_boss_solvers.guardian_health"))

        for (from in lividHighlights) add(r(from, "floor_boss_solvers.livid_highlight", anyOn(*lividHighlights)))
        add(r("dungeons.livid.enableLividColorTitle", "floor_boss_solvers.livid_title"))
        add(r("dungeons.livid.customColor", "floor_boss_solvers.livid_color", color, listOf("dungeons.livid.enableSolidColor")))

        for (k in listOf("solveColor", "solveSameColor", "solveOrder", "solveStartsWith")) add(r("dungeons.terminals.$k", "terminal_solvers"))
        add(r("dungeons.terminals.solveColor", "terminal_solvers.solved_terminals", pick(listOf(
            "dungeons.terminals.solveColor" to "Correct Panes",
            "dungeons.terminals.solveSameColor" to "Change Colors",
            "dungeons.terminals.solveOrder" to "Click in Order",
            "dungeons.terminals.solveStartsWith" to "Starts With",
            "dungeons.terminals.solveColor" to "Select All",
        ))))
        add(r("dungeons.terminals.blockIncorrectClicks", "terminal_solvers.block_wrong"))

        add(r("dungeons.devices.solveSimonSays", "device_solvers.solvers[Simon Says]"))
        add(r("dungeons.devices.solveLightsOn", "device_solvers.solvers[Lights On]"))
        add(r("dungeons.devices.solveArrowAlign", "device_solvers.solvers[Arrow Align]"))
        add(r("dungeons.devices.solveTargetPractice", "device_solvers.solvers[Arrows Device]"))
        for (k in listOf("solveSimonSays", "solveLightsOn", "solveArrowAlign", "solveTargetPractice")) add(r("dungeons.devices.$k", "device_solvers"))

        add(r("dungeons.terminalHud.enableTerminalHud", "terminal_progress"))
        add(r("dungeons.goldor.enableGoldorWaypoints", "terminal_progress.inactive_waypoints"))

        add(r("dungeons.secretWaypoints.enableSecretWaypoints", "secret_waypoints"))
        add(r("dungeons.secretWaypoints.showSecretText", "secret_waypoints.labels"))
        add(r("dungeons.secretWaypoints.enableChestWaypoints", "secret_waypoints.secrets[Chests]"))
        add(r("dungeons.secretWaypoints.enableItemWaypoints", "secret_waypoints.secrets[Items]"))
        add(r("dungeons.secretWaypoints.enableBatWaypoints", "secret_waypoints.secrets[Bats]"))
        add(r("dungeons.secretWaypoints.enableWitherWaypoints", "secret_waypoints.secrets[Wither Essence]"))
        add(r("dungeons.secretWaypoints.enableRedstoneKeyWaypoints", "secret_waypoints.secrets[Redstone Keys]"))
        add(r("dungeons.secretWaypoints.enableLeverWaypoints", "secret_waypoints.secrets[Levers]"))
        add(r("dungeons.secretWaypoints.enableFairySoulWaypoints", "secret_waypoints.secrets[Fairy Souls]"))
        add(r("dungeons.secretWaypoints.adaptiveBoxSize", "secret_waypoints.adaptive_box_size"))
        add(r("dungeons.secretWaypoints.waypointType", "secret_waypoints.filled", Converters.map(mapOf(
            "WAYPOINT" to true, "HIGHLIGHT" to true, "OUTLINED_WAYPOINT" to true, "OUTLINED_HIGHLIGHT" to true, "OUTLINE" to false,
        ))).copy(carriesOff = true))
        for ((from, _) in customWaypointTypes) {
            add(r(from, "dungeon_waypoints", Converters.ifTrue(true), listOf(SECRET_WAYPOINTS)))
            add(r(from, "dungeon_waypoints.shown_types", shownWaypointTypes))
        }

        add(r("dungeons.rareRoomAlert.enabled", "room_info"))
        add(r("dungeons.rareRoomAlert.enabled", "room_info.rare_room_alert"))
        add(r("dungeons.mimicMessage.sendMimicMessage", "mimic_detector"))
        add(r("dungeons.mimicMessage.sendMimicMessage", "mimic_detector.party_chat"))
        add(r("dungeons.princeMessage.sendPrinceMessage", "mimic_detector"))
        add(r("dungeons.princeMessage.sendPrinceMessage", "mimic_detector.party_chat", anyOn(*killMessages)))
        add(r("dungeons.batMessage.sendBatMessage", "mimic_detector.bat_alerts"))
        add(r("dungeons.doorHighlight.enableDoorHighlight", "dungeon_highlights.highlights[Wither and Blood Doors]"))

        add(r("dungeons.dungeonScore.enableScoreHUD", "dungeon_score"))
        addAll(scoreAlert(270))
        for (from in scoreMessages) add(r(from, "dungeon_score.party_chat", anyOn(*scoreMessages)))
        add(r("dungeons.dungeonScore.dungeonScore270Message", "dungeon_score.message_s", replacing("[score]", "270")))
        addAll(scoreAlert(300))
        add(r("dungeons.dungeonScore.dungeonScore300Message", "dungeon_score.message_s_plus", replacing("[score]", "300")))
        for (from in scoreSounds) add(r(from, "dungeon_score.alert_sound", anyOn(*scoreSounds)))
        add(r("dungeons.dungeonScore.enableDungeonCryptsMessage", "crypt_reminder"))
        add(r("dungeons.dungeonScore.enableDungeonCryptsMessage", "crypt_reminder.crypt_party_chat"))
        add(r("dungeons.dungeonScore.dungeonCryptsMessage", "crypt_reminder.crypt_message", { v, _, _ ->
            if (v is String) v.replace(cryptsPlaceholder, "{crypts}") else SKIP
        }))

        add(r("dungeons.dungeonChestProfit.enableProfitCalculator", "chest_profit"))
        add(r("dungeons.dungeonChestProfit.enableProfitCalculator", "chest_profit.reward_chest_profit"))
        add(r("dungeons.dungeonChestProfit.croesusProfit", "chest_profit.croesus_profit"))
        add(r("dungeons.dungeonChestProfit.includeEssence", "chest_profit.count_essence"))
        add(r("dungeons.croesusHelper", "chest_profit.croesus_run_states"))

        add(r("dungeons.salvageHelper", "dungeon_item_helpers.salvage_highlight"))
        add(r("dungeons.sellableItemsHighlighter", "dungeon_item_helpers.sellable_highlight"))
        add(r("dungeons.bloodCampHelper", "blood_camp"))
        add(r("dungeons.playerSecretsTracker", "run_summary", Converters.ifTrue(true)))
        add(r("dungeons.playerSecretsTracker", "run_summary.player_secrets", Converters.ifTrue(true)))
        add(joined("dungeons.playerSecretsTracker", "run_summary.parts", Converters.ifTrue(listOf("Secrets per Player"))))
        add(r("dungeons.classBasedPlayerGlow", "dungeon_teammates.class_boxes"))
        for (from in starredMobHighlights) add(r(from, "dungeon_highlights.highlights[Starred Mobs and Fels]", anyOn(*starredMobHighlights)))
        add(r("dungeons.highlightDoorKeys", "dungeon_highlights.highlights[Dropped Keys]"))
        add(r("dungeons.fancyPartyFinder", "party_finder"))
        add(r("dungeons.dungeonSplits", "run_timer", shownByMainConfig("dungeon_splits")))
        addAll(runSplits("dungeons.dungeonSplits", shownByMainConfig("dungeon_splits")))
        addAll(runSplits("hudWidgets.dungeon_splits.shown"))
        add(r("hudWidgets.composter.shown", "garden_info_hud", Converters.ifTrue(true)))
        add(joined(
            "hudWidgets.composter.shown", "garden_info_hud.lines",
            defaultWith("garden_info_hud.lines", listOf("Composter", "Composter Levels")),
        ))

        add(r("chat.hideAbility", "chat_filter.hide", pick(listOf(
            "chat.hideAbility" to "Ability cooldowns",
            "chat.hideAutopet" to "Autopet",
            "chat.hideCombo" to "Kill combos",
            "chat.hideHeal" to "heals",
            "chat.hideImplosion" to "ability hit counts",
            "chat.hideMoltenWave" to "ability hit counts",
            "chat.hideSpiritSceptre" to "ability hit counts",
            "chat.hideTeleportPad" to "teleport pads",
            "chat.hideToggleSkyMall" to "sky mall, lottery and beekeeper",
            "chat.hideToggleLottery" to "sky mall, lottery and beekeeper",
            "chat.hideToggleBeekeeper" to "sky mall, lottery and beekeeper",
            "chat.hideShowOff" to "show off",
            "chat.hideDeath" to "deaths",
            "chat.hideAOTE" to "blocks in the way",
        )) { it != "PASS" && it is String }))
        for (k in listOf(
            "hideAbility", "hideAds", "hideAutopet", "hideCombo", "hideHeal", "hideImplosion", "hideTeleportPad", "hideShowOff",
            "hideDeath", "hideAOTE", "hideMoltenWave", "hideSpiritSceptre", "hideToggleSkyMall", "hideToggleLottery", "hideToggleBeekeeper",
        )) {
            add(r("chat.$k", "chat_filter", filtered))
        }
        add(r("chat.hideAds", "chat_filter.built_in", { v, _, _ ->
            when {
                v == "PASS" -> emptyList<String>()
                v is String -> listOf("Trade ads", "Lowballing")
                else -> SKIP
            }
        }))
        add(r("chat.hideAds", "chat_filter.built_in_hub_only", { v, _, _ ->
            if (v is String && v != "PASS") false else SKIP
        }))

        add(r("general.quiverWarning.enableQuiverWarning", "quiver_hud"))
        add(r("general.quiverWarning.enableQuiverWarning", "quiver_hud.low_arrows_alert"))
        add(r("general.quiverWarning.enableQuiverWarning", "quiver_hud.no_arrows_alert"))
        add(r("general.itemList.enableItemList", "item_list"))
        add(r("general.itemTooltip.enableNPCPrice", "item_value_tooltip.npc_sell_price"))
        add(r("general.itemTooltip.enableMotesPrice", "item_value_tooltip.motes_price"))
        add(r("general.itemTooltip.enableAvgBIN", "item_value_tooltip.avg_bin"))
        add(r("general.itemTooltip.enableLowestBIN", "item_value_tooltip.lowest_bin"))
        add(r("general.itemTooltip.enableBazaarPrice", "item_value_tooltip.bazaar"))
        add(r("general.itemTooltip.enableObtainedDate", "item_value_tooltip.obtained_date"))
        add(r("general.itemTooltip.enableEstimatedItemValue", "item_value_tooltip.estimated_value"))
        add(r("general.itemTooltip.enableCraftingCost", "item_value_tooltip.craft_cost", notOff))
        add(r("general.itemTooltip.enableCraftingCost", "item_value_tooltip", Converters.whenOn(notOff, true)))
        for (k in listOf("enableNPCPrice", "enableMotesPrice", "enableAvgBIN", "enableLowestBIN", "enableBazaarPrice", "enableEstimatedItemValue")) {
            add(r("general.itemTooltip.$k", "item_value_tooltip"))
        }
        add(r("general.itemTooltip.enableGeorgePrice", "pet_extras"))
        add(r("general.itemTooltip.enableGeorgePrice", "pet_extras.george_price"))
        add(r("general.itemTooltip.enableStackingEnchantProgress", "tooltip_info"))
        add(r("general.itemTooltip.enableStackingEnchantProgress", "tooltip_info.stacking_enchant_progress"))
        add(r("general.itemTooltip.enableEvolvingItemProgress", "tooltip_info"))
        add(r("general.itemTooltip.enableEvolvingItemProgress", "tooltip_info.evolving_item_progress"))
        add(r("general.itemTooltip.enableExoticTooltip", "tooltip_info"))
        add(r("general.itemTooltip.enableExoticTooltip", "tooltip_info.exotic_tooltip"))
        add(r("general.itemTooltip.dungeonQuality", "dungeon_item_helpers.quality_tooltip"))
        add(r("general.itemTooltip.enableMuseumInfo", "museum_overlay.donated_tooltip"))
        add(r("general.shortcuts.enableCommandShortcuts", "command_aliases", allOn("general.shortcuts.enableShortcuts", "general.shortcuts.enableCommandShortcuts")))
        add(r(KEY_SHORTCUTS, "command_hotkeys", allOn("general.shortcuts.enableShortcuts", KEY_SHORTCUTS)))
        add(r("general.itemInfoDisplay.itemRarityBackgrounds", "item_rarity"))
        add(r("general.itemInfoDisplay.itemBackgroundOpacity", "item_rarity.opacity", Converters.num))
        add(r("general.wikiLookup.enableWikiLookup", "wiki_lookup"))
        for (from in rareDropEffects) add(r(from, "rare_drop_popup", Converters.ifTrue(true)))
        add(r("general.specialEffects.displayItemName", "rare_drop_popup.item_animation_name"))

        add(r("uiAndVisuals.compactorDeletorPreview", "container_preview.compactors"))
        add(r("uiAndVisuals.fancyCraftingTable", "fancy_crafting_table"))
        add(r("uiAndVisuals.hideStatusEffectOverlay", "no_render"))
        add(r("uiAndVisuals.hideStatusEffectOverlay", "no_render.overlays[Status Effect Icons]"))
        add(r("uiAndVisuals.hideEmptyTooltips", "no_render"))
        add(r("uiAndVisuals.hideEmptyTooltips", "no_render.menus[Blank Tooltips]"))
        add(r("crimsonIsle.extendNetherFog", "no_render"))
        add(r("crimsonIsle.extendNetherFog", "no_render.overlays[Nether Fog Darkening]"))
        add(r("uiAndVisuals.flameOverlay.flameHeight", "no_render", Converters.whenOn(loweredFlames, true)))
        add(r("uiAndVisuals.flameOverlay.flameHeight", "no_render.overlays[Lower Fire]", loweredFlames))
        add(r("uiAndVisuals.chestValue.enableChestValue", "chest_value"))
        add(r("uiAndVisuals.itemCooldown.enableItemCooldowns", "item_cooldowns"))
        add(r("uiAndVisuals.museumOverlay", "museum_overlay"))
        add(r("uiAndVisuals.storageOverlay.enabled", "storage_overlay"))
        add(r("uiAndVisuals.storageOverlay.storagesPerRow", "storage_overlay.columns", storageColumns))
        add(r("uiAndVisuals.inventorySearch.enabled", "container_search", notOff))
        add(r("uiAndVisuals.inventorySearch.ctrlK", "container_search.focus_key", Converters.ifTrue("key.keyboard.k", "key.keyboard.f")))
        add(r("uiAndVisuals.tabHud.tabHudEnabled", "tab_hud", { shown, src, _ ->
            if (shown is Boolean) shown && src["uiAndVisuals.tabHud.showVanillaTabByDefault"] != true else SKIP
        }))
        add(r("uiAndVisuals.tabHud.tabHudEnabled", "tab_hud.visibility", Converters.ifTrue("While holding Tab")))
        add(r("uiAndVisuals.fancyAuctionHouse.enabled", "fancy_auction_house"))
        add(r("uiAndVisuals.fancyAuctionHouse.highlightCheapBIN", "market_overlay", whenPaths = listOf(FANCY_AUCTION_HOUSE)))
        add(r("uiAndVisuals.fancyAuctionHouse.highlightCheapBIN", "market_overlay.highlight_ah_deals", whenPaths = listOf(FANCY_AUCTION_HOUSE)))
        add(r("uiAndVisuals.bars.enableBars", "status_bars"))
        add(r("uiAndVisuals.waypoints.enableWaypoints", "waypoints"))
        add(r("uiAndVisuals.waypoints.enableChatWaypoints", "waypoints.read_chat"))
        add(r("uiAndVisuals.waypoints.waypointType", "waypoints.beacon", Converters.map(mapOf(
            "WAYPOINT" to true, "OUTLINED_WAYPOINT" to true, "HIGHLIGHT" to false, "OUTLINED_HIGHLIGHT" to false, "OUTLINE" to false,
        ))))
        add(r("uiAndVisuals.waypoints.waypointActivationRadius", "waypoints.route_reach", Converters.num))
        add(r("uiAndVisuals.teleportOverlay.enableTeleportOverlays", "teleport_overlay"))
        add(r("uiAndVisuals.teleportOverlay.teleportOverlayColor", "teleport_overlay.color", color))
        add(r("uiAndVisuals.teleportOverlay.enableWitherImpact", "teleport_overlay.wither_impact"))
        add(r("uiAndVisuals.teleportOverlay.enableSinrecallTransmission", "teleport_overlay.sinseeker_scythe"))
        add(r("uiAndVisuals.teleportOverlay.enableEtherTransmission", "teleport_overlay.transmission", { _, src, _ ->
            val ether = src["uiAndVisuals.teleportOverlay.enableEtherTransmission"] == true
            val instant = src["uiAndVisuals.teleportOverlay.enableInstantTransmission"] == true
            when {
                instant -> "etherwarp and instant transmission"
                ether -> "etherwarp"
                else -> "none"
            }
        }))
        add(r("uiAndVisuals.teleportOverlay.highlightType", "teleport_overlay.box_style", Converters.map(mapOf(
            "HIGHLIGHT" to "Filled", "OUTLINE" to "Outline", "OUTLINED_HIGHLIGHT" to "Both",
        ))))
        for (k in listOf("enableWeirdTransmission", "enableInstantTransmission", "enableEtherTransmission", "enableSinrecallTransmission", "enableWitherImpact")) {
            add(r("uiAndVisuals.smoothAOTE.$k", "client_tweaks", Converters.ifTrue(true)))
            add(joined("uiAndVisuals.smoothAOTE.$k", "client_tweaks.smooth_teleport"))
        }
        add(r("uiAndVisuals.smoothAOTE.predictive", "client_tweaks.predict_teleports"))
        add(r("uiAndVisuals.smoothAOTE.maximumAddedLag", "client_tweaks.max_extra_lag", Converters.num))
        for ((k, kind) in listOf(
            "enableWeirdTransmission" to TeleportKind.WEIRD_TRANSMISSION, "enableInstantTransmission" to TeleportKind.INSTANT_TRANSMISSION,
            "enableEtherTransmission" to TeleportKind.ETHER_TRANSMISSION, "enableSinrecallTransmission" to TeleportKind.SINRECALL_TRANSMISSION,
            "enableWitherImpact" to TeleportKind.WITHER_IMPACT,
        )) add(joined("uiAndVisuals.smoothAOTE.$k", "client_tweaks.predicted_teleports[${kind.label}]"))
        add(r("uiAndVisuals.searchOverlay.enableBazaar", "search_overlay"))
        add(r("uiAndVisuals.searchOverlay.enableAuctionHouse", "search_overlay"))
        add(r("uiAndVisuals.searchOverlay.enableBazaar", "search_overlay.bazaar"))
        add(r("uiAndVisuals.searchOverlay.enableAuctionHouse", "search_overlay.auction_house"))
        add(r("uiAndVisuals.searchOverlay.maxSuggestions", "search_overlay.suggestions", Converters.num))
        add(r("uiAndVisuals.bazaarQuickQuantities.enabled", "bazaar_quick_quantities"))
        add(r("uiAndVisuals.bazaarQuickQuantities.closeSignOnUse", "bazaar_quick_quantities.close_sign_on_use"))
        add(r("uiAndVisuals.bazaarQuickQuantities.slot1Quantity", "bazaar_quick_quantities.amounts", quickQuantities))
        add(r("uiAndVisuals.inputCalculator.enabled", "input_calculator"))
        add(r("uiAndVisuals.inputCalculator.requiresEquals", "input_calculator.require_equals"))
        add(r("uiAndVisuals.inputCalculator.closeSignsWithEnter", "input_calculator.close_with_enter"))
        add(r("uiAndVisuals.compactDamage.enabled", "compact_damage"))
        add(r("uiAndVisuals.compactDamage.maxPrecision", "compact_damage.precision", Converters.num))
        add(r("uiAndVisuals.healthBars.enabled", "mob_health_bars"))
        add(r("uiAndVisuals.healthBars.hideFullHealth", "mob_health_bars.skip_full_health"))
        add(r("uiAndVisuals.healthBars.removeHealthFromName", "mob_health_bars.keep_numbers", { _, src, _ ->
            val removed = switches(src, listOf("uiAndVisuals.healthBars.removeHealthFromName", "uiAndVisuals.healthBars.removeMaxHealthFromName"))
            if (removed.isNotEmpty()) !removed.all { it } else SKIP
        }))
        add(r("uiAndVisuals.itemPickup.enabled", "item_pickup_log", shownByMainConfig("item_pickup")))
        add(r(SLOT_TEXT_MODE, "item_badges", Converters.map(mapOf("ENABLED" to true, "DISABLED" to false))))
        add(slotText("item_badges.pet_level", "pet_level"))
        add(slotText("item_badges.book_tier", "enchantment_level"))
        add(slotText("item_badges.book_initials", "enchantment_abbreviation"))
        add(slotText("item_badges.minion_and_cake", "minion_level", "potion_level", "new_year_cake_year"))
        add(slotText("item_badges.menu_level", "skill_level", "collection"))
        add(r(SLOT_TEXT_MODE, "hotm_helper", Converters.whenOn(shownSlotText("hotm_perk_level"), true)))
        add(slotText("hotm_helper.show_levels", "hotm_perk_level"))
        add(r(SLOT_TEXT_MODE, "hotf", Converters.whenOn(shownSlotText("hotf_perk_level"), true)))
        add(slotText("hotf.hotf_levels", "hotf_perk_level"))
        add(r("uiAndVisuals.gyroOverlay.gyroOverlayMode", "gyrokinetic_wand", Converters.whenOn(notOff, true)))
        add(r("uiAndVisuals.gyroOverlay.gyroOverlayMode", "gyrokinetic_wand.gyro_preview", notOff))
        add(r("uiAndVisuals.gyroOverlay.gyroOverlayColor", "gyrokinetic_wand.gyro_ready_color", color))

        add(r("helpers.enableNewYearCakesHelper", "reminders.new_year_cake_helper"))
        add(r("helpers.enableBitsTooltip", "bits_shop_value"))
        add(r("helpers.enableWardrobeHelper", "wardrobe_keybinds"))
        add(r("helpers.enableAnvilHelper", "anvil_helper"))
        addAll(section("helpers.enableCopyUnderbidPrice", "auction_helpers", "auto_copy_underbid"))
        add(r("helpers.mythologicalRitual.enableMythologicalRitualHelper", "diana"))
        for (k in listOf("enableChronomatronSolver", "enableSuperpairsSolver", "enableUltrasequencerSolver")) {
            add(r("helpers.experiments.$k", "experiment_solvers"))
        }
        add(r("helpers.experiments.blockIncorrectClicks", "experiment_solvers.block_wrong"))
        add(r("helpers.experiments.enableSuperpairsSolver", "experiment_solvers.superpairs_items"))
        add(r("helpers.experiments.enableSuperpairsSolver", "experiment_solvers.superpairs_highlights"))
        add(r("helpers.enableAccessoriesHelperWidget", "accessory_helper", allOn("helpers.enableAccessoriesHelperWidget", "general.itemTooltip.enableAccessoriesHelper")))
        add(r("helpers.enableDateCalculator", "tooltip_info"))
        add(r("helpers.enableDateCalculator", "tooltip_info.countdown_ends"))
        add(r("helpers.jerry.enableJerryTimer", "mayor.hidden_jerry_timer"))
        add(r("helpers.fishing.enableFishingHelper", "bobber_timer"))
        add(r("helpers.fishing.enableFishingHelper", "bobber_timer.bite_title"))
        add(r("helpers.fishing.enableFishingTimer", "bobber_timer", shownByMainConfig("hud_fishing", "fishing_timer")))
        add(r("helpers.fishing.enableFishingTimer", "bobber_timer.bobber_timer", shownByMainConfig("hud_fishing", "fishing_timer")))
        add(r("helpers.fishing.hideOtherPlayersRods", "fishing_cleanup"))
        add(r("helpers.fishing.seaCreatureTimerNotification", "barn_timer"))
        add(r("helpers.fishing.seaCreatureCapNotification", "barn_timer.personal_cap_alert"))
        add(r("helpers.fairySouls.enableFairySoulsHelper", "fairy_souls"))
        add(r("helpers.fairySouls.highlightFoundSouls", "fairy_souls.show_found"))
        add(r("helpers.chocolateFactory.enableChocolateFactoryHelper", "chocolate_factory"))
        add(r("helpers.chocolateFactory.enableTimeTowerReminder", "chocolate_factory.time_tower_reminder"))
        add(r("helpers.chocolateFactory.straySound", "chocolate_factory.stray_rabbit_sound"))
        add(r("helpers.chocolateFactory.enableEggFinder", "hoppitys_hunt"))
        add(r("helpers.carnival.zombieShootoutHelper", "carnival.shootout_highlight"))
        add(r("helpers.bazaar.enableOrderTracker", "bazaar_order_tracker"))
        add(r("helpers.bazaar.enableBazaarHelper", "market_overlay"))
        add(r("helpers.bazaar.enableBazaarHelper", "market_overlay.highlight_orders"))
        add(r("helpers.bazaar.enableBazaarMax", "bazaar_quick_quantities"))
        add(r("helpers.bazaar.enableBazaarMax", "bazaar_quick_quantities.bazaar_max"))
        add(r("helpers.bazaar.enableReorderHelper", "bazaar_quick_quantities"))
        add(r("helpers.bazaar.enableReorderHelper", "bazaar_quick_quantities.reorder_helper"))
        add(r(darkAuctionReminder, "skyblock_events", reminderOn))
        add(r(darkAuctionReminder, "skyblock_events.dark_auction_alert"))
        for ((from, _) in otherEventReminders) {
            add(r(from, "skyblock_events", reminderOn))
            add(r(from, "skyblock_events.other_event_alerts", pick(otherEventReminders)))
        }
        add(r("eventNotifications.reminderSound", "skyblock_events.alert_sound", { v, _, _ -> if (v is String) v != "NONE" else SKIP }))
        add(r(jacobContestReminder, "garden_alerts", Converters.whenOn(reminderOn, true)))
        add(r(jacobContestReminder, "garden_alerts.jacob_countdown_alert", reminderOn))
        addAll(section("helpers.greatSpookEvent.enableMathTeacherHelper", "spooky_festival", "math_solver"))
        add(r("helpers.centuryRaffle.enableRaffleTaskHighlight", "century_raffle.raffle_tasks"))

        add(r("crimsonIsle.kuudra.supplyWaypoints", "kuudra_waypoints.supply_waypoints"))
        add(r("crimsonIsle.kuudra.ballistaBuildWaypoints", "kuudra_waypoints.build_piles"))
        add(r("crimsonIsle.kuudra.safeSpotWaypoints", "kuudra_pearls.safe_spots"))
        add(r("crimsonIsle.kuudra.pearlWaypoints", "kuudra_pearls.pearl_waypoints"))
        add(r("crimsonIsle.kuudra.noArrowPoisonWarning", "kuudra_alerts.arrow_poison_warning"))
        add(r("crimsonIsle.kuudra.arrowPoisonThreshold", "kuudra_alerts.arrow_poison_minimum", Converters.num))
        add(r("crimsonIsle.kuudra.dangerWarning", "kuudra_alerts.danger_warning"))
        add(r("crimsonIsle.kuudra.kuudraGlow", "kuudra_hitbox"))
        add(r("crimsonIsle.dojo.enableForceHelper", "dojo_helpers.force_helper"))
        add(r("crimsonIsle.dojo.enableStaminaHelper", "dojo_helpers.stamina_helper"))
        add(r("crimsonIsle.dojo.enableMasteryHelper", "dojo_helpers.mastery_helper"))
        add(r("crimsonIsle.dojo.enableDisciplineHelper", "dojo_helpers.discipline_helper"))
        add(r("crimsonIsle.dojo.enableSwiftnessHelper", "dojo_helpers.swiftness_helper"))
        add(r("crimsonIsle.dojo.enableControlHelper", "dojo_helpers.control_helper"))
        add(r("crimsonIsle.dojo.enableTenacityHelper", "dojo_helpers.tenacity_helper"))

        add(r("mining.enableDrillFuel", "pickaxe_ability.fuel_bar"))
        add(r("mining.pickobulusHelper.enablePickobulusHelper", "pickaxe_ability.pickobulus_preview"))
        add(r("mining.dwarvenMines.solveFetchur", "dwarven_solvers.fetchur_solver"))
        add(r("mining.dwarvenMines.solvePuzzler", "dwarven_solvers.puzzler_solver"))
        add(r("mining.crystalHollows.metalDetectorHelper", "metal_detector"))
        add(r("mining.crystalHollows.chestHighlighter", "powder_chests"))
        add(r("mining.crystalHollows.chestHighlightColor", "powder_chests.color", Converters.opaqueColor))
        add(r("mining.crystalHollows.enablePowderTracker", "powder_session", shownByMainConfig("powder_mining_tracker")))
        add(r("mining.commissionHighlight", "commission_waypoints.highlight_done"))
        add(r("mining.crystalsHud.enabled", "crystal_hollows", Converters.whenOn(shownByMainConfig("hud_crystals"), true)))
        add(r("mining.crystalsWaypoints.enabled", "crystal_hollows"))
        add(r("mining.crystalsWaypoints.enabled", "crystal_hollows.mark_areas"))
        add(r("mining.crystalsWaypoints.findInChat", "crystal_hollows.read_chat"))
        add(r("mining.crystalsWaypoints.wishingCompassSolver", "crystal_hollows.wishing_compass"))
        add(r("mining.commissionWaypoints.mode", "commission_waypoints", notOff))
        add(r("mining.commissionWaypoints.mode", "commission_waypoints.dwarven", Converters.map(mapOf("OFF" to false, "DWARVEN" to true, "GLACITE" to false, "BOTH" to true))).copy(carriesOff = true))
        add(r("mining.commissionWaypoints.mode", "commission_waypoints.glacite", Converters.map(mapOf("OFF" to false, "DWARVEN" to false, "GLACITE" to true, "BOTH" to true))).copy(carriesOff = true))
        add(r("mining.commissionWaypoints.showBaseCamp", "commission_waypoints.base_camp"))
        add(r("mining.commissionWaypoints.showEmissary", "commission_waypoints.emissaries"))
        add(r("mining.commissionWaypoints.hideEmissaryOnPigeon", "commission_waypoints.hide_emissaries_with_pigeon"))
        add(r("mining.glacite.coldOverlay", "cold.cold_overlay"))
        add(r("mining.glacite.fossilSolver", "fossil_solver"))
        add(r("mining.glacite.enableCorpseFinder", "mineshaft"))
        add(r("mining.glacite.enableCorpseFinder", "mineshaft.corpse_waypoints"))
        add(r("mining.glacite.enableCorpseFinder", "mineshaft.corpse_chat"))
        add(r("mining.glacite.enableCorpseProfitTracker", "mineshaft", Converters.ifTrue(true)))

        addAll(PEST_SECTIONS.rules("farming.pestHighlighter.enabled", listOf("show[Highlight Pests]")))
        add(joined(
            "farming.pestHighlighter.enabled", "pests.show[Stereo Harmony Helper]",
            unlessOff("farming.pestHighlighter.enableStereoHarmonyHelperForContest"),
        ))
        add(r("farming.pestHighlighter.vinylHighlighter", "pests.highlight_colors[Vinyl]"))
        add(r("farming.pestHighlighter.contestHighlighter", "pests.highlight_colors[Contest Crop]"))
        add(joined(
            "farming.pestHighlighter.enableStereoHarmonyHelperForContest", "pests.show[Stereo Harmony Helper]",
            allOn("farming.pestHighlighter.enabled", "farming.pestHighlighter.enableStereoHarmonyHelperForContest"),
        ))
        add(r("farming.mouseLock.lockMouseGroundOnly", "farming_mouse_lock.ground_only"))
        addAll(PLOT_SECTIONS.rules("farming.plotsWidget.enabled", listOf("parts[Plot Map]")))
        addAll(section("farming.visitorHelper.enabled", "visitors", "show_shopping_list"))
        add(r("farming.visitorHelper.showInGardenOnly", "visitors.outside_garden", Converters.not))
        add(r("farming.greenhouse.enabled", "greenhouse_helper"))
        add(r("farming.greenhouse.showMutationSlot", "greenhouse_helper.mutation_spots"))
        add(r("foraging.enableTreeFelledNotification", "tree_progress.tree_felled_alert"))
        add(r("foraging.moongladeMarsh.solveForestTemplePuzzle", "galatea.forest_temple_solver"))
        add(r("foraging.moongladeMarsh.enableLushlilacHighlighter", "galatea.lushlilac_highlight"))
        add(r("foraging.moongladeMarsh.enableSeaLumiesHighlighter", "galatea.sea_lumies_highlight"))
        add(r("foraging.moongladeMarsh.seaLumiesMinimumCount", "galatea.sea_lumies_minimum", Converters.num))
        add(r("foraging.moongladeMarsh.enableTunerSolver", "galatea.tuner_solver"))
        add(r("foraging.moongladeMarsh.enableTreeBreakProgress", "tree_progress", Converters.whenOn(shownByMainConfig("hud_treeprogress"), true)))
        add(r("foraging.moongladeMarsh.enableTreeBreakProgress", "tree_progress.tree_progress", shownByMainConfig("hud_treeprogress")))
        add(r("foraging.moongladeMarsh.enableSweepDetailsWidget", "tree_progress", Converters.whenOn(shownByMainConfig("sweep_details"), true)))
        add(r("foraging.moongladeMarsh.enableSweepDetailsWidget", "tree_progress.sweep_details", shownByMainConfig("sweep_details")))
        add(r("foraging.torrhusCanyon.solveDesertTemplePuzzles", "torrhus_canyon.desert_temple_solver"))
        add(r("foraging.torrhusCanyon.enableRubyVeilshroomHighlighter", "torrhus_canyon.ruby_veilshroom_highlight"))
        add(r("foraging.torrhusCanyon.enableHoneyhiveHighlighter", "torrhus_canyon.honeyhive_highlight"))
        add(r("foraging.sweepOverlay.enableSweepOverlay", "tree_progress.sweep_overlay"))
        add(r("foraging.sweepOverlay.sweepOverlayColor", "tree_progress.sweep_overlay_color", Converters.opaqueColor))
        add(r("hunting.huntingBox.enabled", "hunting_menus.hunting_box_helper"))
        add(r("hunting.lassoHud.enabled", "lasso_timer", shownByMainConfig("hud_lasso")))
        add(r("hunting.moongladeMobs.silencePhantoms", "galatea.silence_phantoms"))
        add(r("hunting.moongladeMobs.highlightHideonleaf", "shard_mob_highlights.mobs[Hideonleaf]"))
        add(r("hunting.moongladeMobs.highlightShellwise", "shard_mob_highlights.mobs[Shellwise]"))
        add(r("hunting.moongladeMobs.highlightCoralot", "shard_mob_highlights.mobs[Coralot]"))
        add(r("hunting.moongladeMobs.highlightInvisibug", "shard_mob_highlights.mobs[Invisibug]"))
        add(r("hunting.torrhusMobs.highlightHideonsun", "shard_mob_highlights.mobs[Hideonsun]"))
        add(r("hunting.torrhusMobs.highlightBlueJay", "shard_mob_highlights.mobs[Blue Jay]"))
        addAll(section("hunting.floorDrops.highlightFloorDrops", "shard_labels", "floor_drop_labels"))

        add(r("otherLocations.barn.enablePeltAnimalHighlighter", "trapper_helpers"))
        add(r("otherLocations.barn.enablePeltAnimalHighlighter", "trapper_helpers.highlight_animal"))
        add(r("otherLocations.barn.enableCallTrevorMessage", "trapper_helpers.call_trevor"))
        for (k in listOf("solveHungryHiker", "solveTreasureHunter")) add(r("otherLocations.barn.$k", "island_helpers"))
        add(r("otherLocations.barn.solveHungryHiker", "island_helpers.hungry_hiker"))
        add(r("otherLocations.barn.solveTreasureHunter", "island_helpers.treasure_hunter"))
        add(r("otherLocations.rift.mirrorverseWaypoints", "mirrorverse"))
        add(r("otherLocations.rift.mirrorverseWaypoints", "mirrorverse.mirrorverse_waypoints"))
        add(r("otherLocations.rift.blobbercystGlow", "colosseum.blobbercyst"))
        add(r("otherLocations.rift.enigmaSoulWaypoints", "enigma_souls"))
        add(r("otherLocations.rift.highlightFoundEnigmaSouls", "enigma_souls.show_found"))
        add(r("otherLocations.end.enableEnderNodeHelper", "zealots_and_nodes"))
        add(r("otherLocations.end.enableEnderNodeHelper", "zealots_and_nodes.ender_nodes"))
        add(r("otherLocations.end.waypoint", "zealots_and_nodes.protector_waypoint"))
        add(joined("otherLocations.end.waypoint", "zealots_and_nodes.protector_tracker", Converters.ifTrue(true)))
        add(r("otherLocations.end.hudEnabled", "zealots_and_nodes", shownByMainConfig("hud_end")))
        add(r("otherLocations.end.zealotKillsEnabled", "zealots_and_nodes.zealot_counter", shownByMainConfig("hud_end", "zealot_kills")))
        add(r("otherLocations.end.protectorLocationEnabled", "zealots_and_nodes.protector_tracker", shownByMainConfig("hud_end", "protector_location")))
        add(r("otherLocations.end.muteEndermanSounds", "slayer_cleanup"))
        add(r("otherLocations.end.muteEndermanSounds", "slayer_cleanup.muted[Enderman]"))
        add(r("otherLocations.spidersDen.relics.enableRelicsHelper", "spiders_den"))
        add(r("otherLocations.spidersDen.relics.highlightFoundRelics", "spiders_den.show_found_relics"))

        addAll(section("slayers.enableHud", "slayer", "quest_tracker"))
        add(r(
            "slayers.bossSpawnAlert", "slayer.alerts[Spawn and Kill]",
            Converters.whenOn(allOn("slayers.enableHud", "slayers.bossSpawnAlert"), true),
        ))
        add(r("slayers.slainTime", "slayer.chat_messages[Kill Time]", unlessOff("slayers.enableHud")))
        add(r("slayers.highlightUnclaimedRewards", "slayer.quest_alerts[Unclaimed Rewards]", unlessOff("slayers.enableHud")))
        add(r("slayers.callMaddox.sendMessageOnFail", "slayer.chat_messages[Maddox on Fail]", unlessOff("slayers.enableHud")))
        add(r("slayers.callMaddox.sendMessageOnKill", "slayer.chat_messages[Maddox After Kill]", unlessOff("slayers.enableHud")))
        add(r("slayers.hideSlayerMinibossSpawn", "slayer_cleanup.hidden[Miniboss Spawn Messages]", filtered))
        add(r("slayers.blazeSlayer.hideHellionShield", "slayer_cleanup.hidden[Attunement and Hellion Chat]", filtered))
        add(r("slayers.blazeSlayer.muteBlazeSounds", "slayer_cleanup.muted[Blaze]"))
        add(r("slayers.wolfSlayer.muteWolfSounds", "slayer_cleanup.muted[Wolf]"))
        add(r("slayers.wolfSlayer.hideSvenPupNametag", "slayer_cleanup.hidden[Sven Pup Nametags]"))
        add(r("slayers.spiderSlayer.muteSpiderSounds", "slayer_cleanup.muted[Spider]"))
        for (k in listOf("hideSlayerMinibossSpawn", "blazeSlayer.hideHellionShield")) add(r("slayers.$k", "slayer_cleanup", filtered))
        for (k in listOf("blazeSlayer.muteBlazeSounds", "wolfSlayer.muteWolfSounds", "spiderSlayer.muteSpiderSounds")) add(r("slayers.$k", "slayer_cleanup"))
        for (k in listOf("highlightBosses", "highlightMinis")) add(r("slayers.$k", "slayer", Converters.whenOn(notOff, true)))
        add(r("slayers.highlightBosses", "slayer.highlights[Boss]", notOff))
        add(r("slayers.highlightMinis", "slayer.highlights[Minibosses]", notOff))
        add(r("slayers.highlightColor", "slayer.boss_color", color))
        add(r("slayers.highlightColor", "slayer.miniboss_color", color))
        add(r("slayers.miniBossSpawnAlert", "slayer.alerts[Miniboss]"))
        add(r("slayers.endermanSlayer.lazerTimer", "slayer.voidgloom[Lazer Timer]"))
        for (from in voidgloomHelpers) {
            add(r(from, "slayer", Converters.whenOn(whenAllAgree(*voidgloomHelpers), true)))
            add(r(from, "slayer.voidgloom[Beacons and Nukekubi]", whenAllAgree(*voidgloomHelpers)))
        }
        add(r("slayers.blazeSlayer.attunementHighlights", "slayer.inferno[Attunement Highlights]"))
        for (k in listOf("enableHolyIceIndicator", "enableSteakStakeIndicator")) {
            add(r("slayers.vampireSlayer.$k", "slayer.helpers[Riftstalker]", Converters.ifTrue(true)))
        }
        add(r("slayers.vampireSlayer.enableHolyIceIndicator", "slayer.riftstalker[Holy Ice]"))
        add(r("slayers.vampireSlayer.holyIceIndicatorTickDelay", "slayer.holy_ice_delay", Converters.scale(MILLIS_PER_TICK)))
        for (k in listOf("enableEffigyWaypoints", "enableManiaIndicator", "enableHealingMelonIndicator")) add(r("slayers.vampireSlayer.$k", "stillgore_chateau"))
        add(r("slayers.vampireSlayer.enableEffigyWaypoints", "stillgore_chateau.effigy_waypoints"))
        add(r("slayers.vampireSlayer.enableManiaIndicator", "stillgore_chateau.mania_floor"))
        add(r("slayers.vampireSlayer.enableHealingMelonIndicator", "stillgore_chateau.healing_alert"))
        add(r("slayers.vampireSlayer.healingMelonHealthThreshold", "stillgore_chateau.healing_threshold", Converters.num))
        addAll(standaloneSwitchRules)

        add(r("dungeons.dungeonMap.mapX", "dungeon_map.map_hud", positionFromFields("dungeons.dungeonMap.mapY", "dungeons.dungeonMap.mapScaling", SKYBLOCKER_MAP_PIXELS / GSM_MAP_PIXELS)))
        add(r("dungeons.dungeonScore.scoreX", "dungeon_score.position", positionFromFields("dungeons.dungeonScore.scoreY", "dungeons.dungeonScore.scoreScaling")))
        addAll(hudWidgetRules)
        add(r(QUICK_NAV, "inventory_buttons", Converters.ifTrue(true)))
        addAll(chatRuleRules)
        addAll(statusBarRules)
        addAll(statusBarLookRules)
    }

    private val skyblockerFolderFiles = listOf("waypoints.json", "chat_rules.json")
    private fun inSkyblockerFolder(path: String): Boolean = skyblockerFolderFiles.any { pathEndsWith(path, "skyblocker/$it") }

    private fun readShortcuts(json: Any?, path: String): Map<String, Any?>? {
        val obj = asMap(json) ?: return null
        if (!isObject(obj["commands"]) || !isObject(obj["commandArgs"])) return null
        return linkedMapOf(
            "shortcuts.commands" to obj["commands"],
            "shortcuts.commandArgs" to obj["commandArgs"],
            "shortcuts.keyBindings" to (asMap(obj["keyBindings"]) ?: emptyMap<String, Any?>()),
        )
    }

    private fun isStoredWaypoint(v: Any?): Boolean {
        val obj = asMap(v) ?: return false
        val pos = asList(obj["pos"]) ?: return false
        return pos.size == 3 && pos.all { finiteNumber(it) != null } && obj["colorComponents"] is List<*>
    }

    private fun isStoredGroup(v: Any?): Boolean {
        val obj = asMap(v) ?: return false
        val waypoints = asList(obj["waypoints"]) ?: return false
        return obj["name"] is String && obj["island"] is String && waypoints.all(::isStoredWaypoint)
    }

    private fun readWaypoints(json: Any?, path: String): Map<String, Any?>? {
        val list = asList(json) ?: return null
        if (!list.all(::isStoredGroup)) return null
        if (list.isEmpty() && !inSkyblockerFolder(path)) return null
        return mapOf("waypointGroups" to list)
    }

    private fun isStoredChatRule(v: Any?): Boolean {
        val obj = asMap(v) ?: return false
        return obj["filter"] is String && obj["enabled"] is Boolean && "partialMatch" in obj
    }

    private fun readChatRules(json: Any?, path: String): Map<String, Any?>? {
        val obj = asMap(json) ?: return null
        val rulesList = asList(obj["rules"]) ?: return null
        if (!rulesList.all(::isStoredChatRule)) return null
        if (rulesList.isEmpty() && !inSkyblockerFolder(path)) return null
        return mapOf("chatRules" to rulesList)
    }

    private fun readStatusBars(json: Any?, path: String): Map<String, Any?>? {
        val obj = asMap(json) ?: return null
        val bars = obj.entries.filter { (_, bar) ->
            val map = asMap(bar)
            map != null && "icon_position" in map && "text_position" in map
        }
        if (bars.isEmpty()) return null
        return buildMap {
            for ((name, bar) in bars) for (key in listOf("enabled", "colors", "text_position")) put("statusBars.$name.$key", asMap(bar)!![key])
        }
    }

    private val otherFiles: Map<String, (Any?, String) -> Map<String, Any?>?> = mapOf(
        "hud_widgets.json" to ::readHudWidgets,
        "shortcuts.json" to ::readShortcuts,
        "waypoints.json" to ::readWaypoints,
        "chat_rules.json" to ::readChatRules,
        "status_bars.json" to ::readStatusBars,
    )

    private fun isCommand(text: Any?): Boolean = text is String && text.startsWith("/") && text.trim().length > 1
    private val singleKeyPattern = Regex("^key\\.(keyboard|mouse)\\.[a-z0-9.]+$")

    private fun storedShortcuts(commands: Any?): List<PortableShortcut> {
        val obj = asMap(commands) ?: return emptyList()
        return obj.entries.mapNotNull { (alias, command) ->
            if (isCommand(alias) && isCommand(command)) PortableShortcut(alias, command as String) else null
        }
    }

    private fun storedHotkeys(keyBindings: Any?): List<PortableHotkey> {
        val obj = asMap(keyBindings) ?: return emptyList()
        return obj.entries.mapNotNull { (key, command) ->
            if (singleKeyPattern.matches(key) && key != "key.keyboard.unknown" && isCommand(command)) {
                PortableHotkey(key, command as String)
            } else {
                null
            }
        }
    }

    private fun plainText(component: Any?): String = when (component) {
        is String -> component
        is List<*> -> component.joinToString("", transform = ::plainText)
        is Map<*, *> -> {
            val map = asMap(component)!!
            val text = map["text"] as? String ?: ""
            text + plainText(map["extra"] ?: emptyList<Any?>())
        }
        else -> ""
    }

    private const val COLOR_CHANNEL_MAX = 255.0
    private fun waypointColor(components: Any?): Long? {
        val list = asList(components) ?: return null
        if (list.size != 3) return null
        val r = finiteNumber(list[0]) ?: return null
        val g = finiteNumber(list[1]) ?: return null
        val b = finiteNumber(list[2]) ?: return null
        return argb(COLOR_CHANNEL_MAX, r * COLOR_CHANNEL_MAX, g * COLOR_CHANNEL_MAX, b * COLOR_CHANNEL_MAX).toLong()
    }

    private fun storedWaypointGroups(groups: Any?): List<PortableWaypointGroup> {
        val list = asList(groups) ?: return emptyList()
        return list.mapNotNull { rawGroup ->
            if (!isStoredGroup(rawGroup)) return@mapNotNull null
            val group = asMap(rawGroup)!!
            val points = asList(group["waypoints"]).orEmpty().filter(::isStoredWaypoint).mapNotNull(::asMap)
            val shown = points.filter { it["shouldRender"] != false }
            val kept = if (shown.isNotEmpty() && points.size > WaypointGroup.MAX_WAYPOINTS) shown else points
            if (kept.isEmpty()) return@mapNotNull null
            val groupColor = shown.ifEmpty { points }.map { waypointColor(it["colorComponents"]) }.distinct().singleOrNull()
            PortableWaypointGroup(
                name = group["name"].toString(),
                island = group["island"] as String,
                color = groupColor,
                ordered = group["ordered"] == true,
                enabled = shown.isNotEmpty(),
                waypoints = kept.map { point ->
                    val pos = asList(point["pos"])!!
                    val name = plainText(point["name"]).trim().ifEmpty { null }
                    PortableWaypoint(
                        x = finiteNumber(pos[0])!!,
                        y = finiteNumber(pos[1])!!,
                        z = finiteNumber(pos[2])!!,
                        name = name,
                        color = waypointColor(point["colorComponents"])?.takeIf { it != groupColor },
                        enabled = shown.isEmpty() || point["shouldRender"] != false,
                    )
                },
            )
        }
    }

    override fun read(file: SourceFile, registry: FeatureRegistry): Reading? {
        val obj = asMap(file.json)
        if (obj != null && ("uiAndVisuals" in obj || ("helpers" in obj && "quickNav" in obj))) {
            return Reading(withCurrentPaths(flattenObject(obj)), versionText(obj["version"]))
        }
        val values = otherFiles[fileName(file.path)]?.invoke(file.json, file.path) ?: return null
        return Reading(values)
    }

    override fun portable(values: SourceValues, context: ConversionContext): PortableData = PortableData(
        shortcuts = storedShortcuts(values["shortcuts.commands"]),
        hotkeys = storedHotkeys(values["shortcuts.keyBindings"]),
        waypointGroups = storedWaypointGroups(values["waypointGroups"]),
        inventoryButtons = quickNavButtons(values),
    )

    override fun leftOut(values: SourceValues, context: ConversionContext): List<Pair<String, String>> {
        val bindings = asMap(values["shortcuts.keyBindings"]).orEmpty()
        val used = bindings.count { (key, command) -> key != "key.keyboard.unknown" && isCommand(command) }
        return listOfNotNull(
            entriesLeftOut(KEY_SHORTCUTS, "shortcuts.keyBindings", used, storedHotkeys(bindings).size, "gsm hotkeys use one key")
                .takeIf { values["general.shortcuts.enableShortcuts"] == true && values[KEY_SHORTCUTS] == true },
            chatRulesLeftOut("chatRules", context, gsmChatRules(values["chatRules"])),
            entriesLeftOut(QUICK_NAV, QUICK_NAV, quickNavCommands(values).size, quickNavButtons(values).size, "gsm buttons run a command")
                .takeIf { values[QUICK_NAV] == true },
        )
    }
}
