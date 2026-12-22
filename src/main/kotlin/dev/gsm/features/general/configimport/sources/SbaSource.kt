package dev.gsm.features.general.configimport.sources

import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.SliderSetting
import dev.gsm.core.feature.FeatureRegistry
import dev.gsm.features.general.configimport.CHAT_TOOL_SECTIONS
import dev.gsm.features.general.configimport.ConfigSource
import dev.gsm.features.general.configimport.Convert
import dev.gsm.features.general.configimport.Converters
import dev.gsm.features.general.configimport.HudHelper
import dev.gsm.features.general.configimport.Reading
import dev.gsm.features.general.configimport.Rule
import dev.gsm.features.general.configimport.RuleMerge
import dev.gsm.features.general.configimport.SKIP
import dev.gsm.features.general.configimport.STATUS_BAR_SECTIONS
import dev.gsm.features.general.configimport.SourceFile
import dev.gsm.features.general.configimport.SourceId
import dev.gsm.features.general.configimport.SourceValues
import dev.gsm.features.general.configimport.asList
import dev.gsm.features.general.configimport.asMap
import dev.gsm.features.general.configimport.finiteNumber
import dev.gsm.features.general.configimport.gsmSetting
import dev.gsm.features.general.configimport.int32
import dev.gsm.features.general.configimport.isObject
import dev.gsm.features.general.configimport.pathEndsWith
import dev.gsm.features.general.configimport.pick
import dev.gsm.features.hud.VanillaBar
import java.util.Locale
import kotlin.math.abs

internal object SbaSource : ConfigSource {
    override val id = SourceId.SBA

    private enum class SbaAnchor { TOP_LEFT, TOP_MIDDLE, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_MIDDLE, BOTTOM_RIGHT }

    private val anchorWhenNoneStored = SbaAnchor.BOTTOM_MIDDLE

    private data class Placement(
        val anchor: SbaAnchor?,
        val x: Double,
        val y: Double,
        val scale: Double,
        val barStretchX: Double,
        val barStretchY: Double,
        val leftAligned: Boolean,
    )

    private data class Extent(val width: Double? = null, val height: Double? = null)

    private data class Element(
        val extent: (SourceValues) -> Extent,
        val leftAlignable: Boolean = false,
        val stretchesWithBarSizes: Boolean = false,
        val gsmWidthAtScaleOne: ((FeatureRegistry) -> Double?)? = null,
    )

    private data class DefaultSpot(val anchor: SbaAnchor, val x: Double, val y: Double, val scale: Double)

    private val defaultSpots: Map<String, List<DefaultSpot>> = mapOf(
        "HEALTH_BAR" to listOf(DefaultSpot(SbaAnchor.BOTTOM_MIDDLE, -48.0, -44.0, 1.0), DefaultSpot(SbaAnchor.BOTTOM_MIDDLE, -91.0, -41.0, 4.5)),
        "MANA_BAR" to listOf(DefaultSpot(SbaAnchor.BOTTOM_MIDDLE, 49.0, -43.0, 1.0)),
        "VITALITY_BAR" to listOf(DefaultSpot(SbaAnchor.BOTTOM_MIDDLE, 49.0, -37.0, 1.0)),
        "EFFECTIVE_HEALTH_TEXT" to listOf(DefaultSpot(SbaAnchor.BOTTOM_MIDDLE, 114.0, -27.0, 1.0)),
        "SPEED_PERCENTAGE" to listOf(DefaultSpot(SbaAnchor.BOTTOM_MIDDLE, -110.0, -11.0, 1.0)),
        "DARK_AUCTION_TIMER" to listOf(DefaultSpot(SbaAnchor.TOP_RIGHT, -41.0, 29.0, 1.0)),
        "FARM_EVENT_TIMER" to listOf(DefaultSpot(SbaAnchor.TOP_RIGHT, -41.0, 47.5, 1.0)),
        "ITEM_PICKUP_LOG" to listOf(DefaultSpot(SbaAnchor.TOP_LEFT, 84.5, 17.0, 1.0)),
        "SKILL_DISPLAY" to listOf(DefaultSpot(SbaAnchor.BOTTOM_MIDDLE, 0.0, -84.0, 1.0)),
        "DEPLOYABLE_STATUS_DISPLAY" to listOf(DefaultSpot(SbaAnchor.TOP_LEFT, 142.0, 70.479996, 1.0)),
        "ZEALOT_COUNTER" to listOf(DefaultSpot(SbaAnchor.TOP_RIGHT, -71.0, 135.0, 1.0)),
        "ENDSTONE_PROTECTOR_DISPLAY" to listOf(DefaultSpot(SbaAnchor.TOP_RIGHT, -184.0, 11.0, 1.0)),
        "BIRCH_PARK_RAINMAKER_TIMER" to listOf(DefaultSpot(SbaAnchor.TOP_MIDDLE, 0.0, 35.0, 1.0)),
        "DUNGEONS_MAP_DISPLAY" to listOf(DefaultSpot(SbaAnchor.TOP_LEFT, 41.430992, 70.666664, 1.14)),
        "SHOW_DUNGEON_MILESTONE" to listOf(DefaultSpot(SbaAnchor.TOP_MIDDLE, 0.0, 51.5, 1.0)),
        "DUNGEONS_COLLECTED_ESSENCES_DISPLAY" to listOf(DefaultSpot(SbaAnchor.BOTTOM_RIGHT, -93.5, -47.333344, 1.0)),
        "DUNGEON_DEATH_COUNTER" to listOf(DefaultSpot(SbaAnchor.TOP_LEFT, 41.5, 143.0, 1.0)),
        "DUNGEONS_SECRETS_DISPLAY" to listOf(DefaultSpot(SbaAnchor.TOP_LEFT, 41.48, 120.96, 1.0)),
        "REVENANT_SLAYER_TRACKER" to listOf(DefaultSpot(SbaAnchor.TOP_RIGHT, -189.0, 31.0, 1.0)),
        "TARANTULA_SLAYER_TRACKER" to listOf(DefaultSpot(SbaAnchor.TOP_RIGHT, -180.0, 31.0, 1.0)),
        "SVEN_SLAYER_TRACKER" to listOf(DefaultSpot(SbaAnchor.TOP_RIGHT, -172.0, 31.0, 1.0)),
        "VOIDGLOOM_SLAYER_TRACKER" to listOf(DefaultSpot(SbaAnchor.TOP_RIGHT, -216.0, 87.0, 1.0)),
        "INFERNO_SLAYER_TRACKER" to listOf(DefaultSpot(SbaAnchor.TOP_RIGHT, -216.0, 87.0, 1.0)),
        "RIFTSTALKER_SLAYER_TRACKER" to listOf(DefaultSpot(SbaAnchor.TOP_RIGHT, -167.0, 31.0, 1.0)),
        "DRAGON_STATS_TRACKER" to listOf(DefaultSpot(SbaAnchor.TOP_LEFT, 51.0, 70.76433, 1.0)),
        "DRILL_FUEL_BAR" to listOf(
            DefaultSpot(SbaAnchor.BOTTOM_MIDDLE, 49.0, -36.0, 1.0),
            DefaultSpot(SbaAnchor.BOTTOM_MIDDLE, 0.0, -115.5, 1.0),
            DefaultSpot(SbaAnchor.BOTTOM_MIDDLE, 0.0, -111.5, 1.0),
        ),
        "DRILL_FUEL_TEXT" to listOf(
            DefaultSpot(SbaAnchor.BOTTOM_MIDDLE, 49.0, -33.0, 1.0),
            DefaultSpot(SbaAnchor.BOTTOM_MIDDLE, 0.0, -111.5, 1.0),
            DefaultSpot(SbaAnchor.BOTTOM_MIDDLE, 0.0, -107.5, 1.0),
        ),
        "TREVOR_THE_TRAPPER_FEATURES" to listOf(DefaultSpot(SbaAnchor.BOTTOM_MIDDLE, 158.0, -50.0, 1.0)),
        "CRIMSON_ARMOR_ABILITY_STACKS" to listOf(DefaultSpot(SbaAnchor.BOTTOM_MIDDLE, 0.0, -98.5, 1.0)),
        "FIRE_FREEZE_TIMER" to listOf(DefaultSpot(SbaAnchor.TOP_MIDDLE, 0.0, 96.0, 2.0)),
        "PET_DISPLAY" to listOf(DefaultSpot(SbaAnchor.BOTTOM_RIGHT, -108.0, -126.25, 1.0)),
        "REMAINING_BAITS_DISPLAY" to listOf(DefaultSpot(SbaAnchor.BOTTOM_LEFT, 15.5, -164.0, 1.0)),
        "BAIT_LIST" to listOf(DefaultSpot(SbaAnchor.BOTTOM_LEFT, 15.5, -164.0, 1.0)),
    )

    private const val COORDINATE_TOLERANCE = 0.01
    private const val SCALE_TOLERANCE = 0.001

    private fun anchorOf(feature: String, placement: Placement): SbaAnchor =
        placement.anchor ?: defaultSpots[feature]?.firstOrNull()?.anchor ?: anchorWhenNoneStored

    private fun neverMoved(feature: String, anchor: SbaAnchor, placement: Placement): Boolean =
        defaultSpots[feature].orEmpty().any { spot ->
            spot.anchor == anchor &&
                abs(placement.x - spot.x) < COORDINATE_TOLERANCE &&
                abs(placement.y - spot.y) < COORDINATE_TOLERANCE &&
                abs(placement.scale - spot.scale) < SCALE_TOLERANCE
        }

    private fun horizontalOffset(column: String, x: Double, width: Double?, leftAligned: Boolean): Double {
        val half = (width ?: 0.0) / 2.0
        return when (column) {
            "LEFT" -> maxOf(0.0, if (leftAligned) x else x - half)
            "RIGHT" -> x + (if (leftAligned) (width ?: 0.0) else half)
            else -> x + (if (leftAligned) half else 0.0)
        }
    }

    private fun verticalOffset(row: String, y: Double, height: Double?): Double {
        val half = (height ?: 0.0) / 2.0
        return if (row == "TOP") maxOf(0.0, y - half) else y + half
    }

    private fun position(feature: String, element: Element): Convert = { value, source, context ->
        val placement = value as? Placement
        if (placement == null) {
            SKIP
        } else {
            val anchor = anchorOf(feature, placement)
            if (neverMoved(feature, anchor, placement)) {
                SKIP
            } else {
                val extent = element.extent(source)
                val stretchX = if (element.stretchesWithBarSizes) placement.barStretchX else 1.0
                val stretchY = if (element.stretchesWithBarSizes) placement.barStretchY else 1.0
                val width = extent.width?.let { it * placement.scale * stretchX }
                val height = extent.height?.let { it * placement.scale * stretchY }
                val column = when {
                    anchor.name.endsWith("LEFT") -> "LEFT"
                    anchor.name.endsWith("RIGHT") -> "RIGHT"
                    else -> "CENTER"
                }
                val row = if (anchor.name.startsWith("TOP")) "TOP" else "BOTTOM"
                val gsmWidth = element.gsmWidthAtScaleOne?.invoke(context.registry)?.takeIf { it > 0.0 }
                val scale = if (width != null && gsmWidth != null) width / gsmWidth else placement.scale
                HudHelper.at(
                    horizontalOffset(column, placement.x, width, element.leftAlignable && placement.leftAligned),
                    verticalOffset(row, placement.y, height),
                    scale,
                    HudAnchor.valueOf("${row}_$column"),
                )
            }
        }
    }

    private const val TEXT_HEIGHT = 7.0
    private const val ICON_ROW_HEIGHT = 16.0
    private const val ICON_WIDTH = 18.0
    private const val MINUTES_AND_SECONDS_WIDTH = 26.0
    private const val SHORT_COUNTDOWN_WIDTH = 20.0
    private const val THREE_DIGIT_PERCENT_WIDTH = 24.0
    private const val ONE_DIGIT_WIDTH = 6.0
    private const val SECRETS_LABEL_WIDTH = 40.0
    private const val FIRE_FREEZE_LABEL_WIDTH = 96.0
    private const val PICKUP_LOG_LINE_WIDTH = 161.0
    private const val PICKUP_LOG_LINES = 3.0
    private const val SBA_MAP_SIDE = 64.0
    private const val GSM_STATUS_BAR_WIDTH = 89.0

    private fun textElement(extent: Extent) = Element({ extent }, leftAlignable = true)
    private fun textElement(extent: (SourceValues) -> Extent) = Element(extent, leftAlignable = true)

    private val fuelBar = Element({ Extent(71.0, 5.0) }, stretchesWithBarSizes = true)
    private val statusBar = Element({ Extent(71.0, 5.0) }, stretchesWithBarSizes = true, gsmWidthAtScaleOne = { GSM_STATUS_BAR_WIDTH })
    private val iconAndClock = textElement(Extent(ICON_WIDTH + MINUTES_AND_SECONDS_WIDTH, ICON_ROW_HEIGHT))
    private val iconAndText = textElement(Extent(height = ICON_ROW_HEIGHT))
    private fun slayerTracker(textMode: String) = textElement { source -> if (source[textMode] == true) Extent() else Extent(height = 56.0) }
    private val dragonTracker = textElement { source ->
        if (source["DRAGON_STATS_TRACKER.DRAGON_TRACKER_TEXT_MODE"] == true) Extent() else Extent(100.0, 100.0)
    }

    private val pickupLog = Element(extent = { source ->
        if (source["ITEM_PICKUP_LOG.RENDER_ITEM_ON_LOG"] == false) {
            Extent(PICKUP_LOG_LINE_WIDTH, 10.0 * PICKUP_LOG_LINES)
        } else {
            Extent(PICKUP_LOG_LINE_WIDTH + ICON_WIDTH, 15.0 * PICKUP_LOG_LINES)
        }
    })

    private val dungeonMap = Element(
        extent = { Extent(SBA_MAP_SIDE, SBA_MAP_SIDE) },
        gsmWidthAtScaleOne = { registry ->
            (gsmSetting(registry, "dungeon_map.map_size") as? SliderSetting)?.defaultValue?.takeIf { it > 0.0 }
        },
    )

    private val deployable = textElement { source ->
        Extent(height = if (source["DEPLOYABLE_STATUS_DISPLAY.DEPLOYABLE_DISPLAY_STYLE"] == "DETAILED") 36.0 else 27.0)
    }

    private val pet = textElement { source ->
        Extent(height = if (source["PET_DISPLAY.PET_ITEM_STYLE"] == "NONE") 16.0 else 32.0)
    }

    private const val CHROMA_COLOR = -2
    private const val SLAYER_TRACKER_MODE = "Total"

    private val sbaColor: Convert = { v, _, _ ->
        val c = int32(v)
        if (c != null && c != CHROMA_COLOR) c or 0xFF000000.toInt() else SKIP
    }

    private fun readEach(paths: List<String>, source: SourceValues): List<Boolean> = paths.map { source[it] == true }
    private fun allOn(paths: List<String>, source: SourceValues): Boolean = false !in readEach(paths, source)
    private fun anyOn(paths: List<String>): Convert = { _, source, _ -> true in readEach(paths, source) }

    private val actionBarText = listOf("bars[Stats Text]", "hide[Action Bar Stats]")
    private val hiddenVanillaBars = listOf("HIDE_FOOD_ARMOR_BAR", "HIDE_HEALTH_BAR")
    private val overflowManaText: Convert = { v, source, _ -> if (source["MANA_TEXT"] == true && v is Boolean) v else SKIP }
    private fun unlessBarsShown(read: Convert): Convert = { v, source, context ->
        if (true in readEach(listOf("HEALTH_BAR", "MANA_BAR", "VITALITY_BAR"), source)) SKIP else Converters.whenOn(read, false)(v, source, context)
    }

    private val eventTimers = listOf(
        "DARK_AUCTION_TIMER" to "Dark Auction",
        "FARM_EVENT_TIMER" to "Jacob's Farming Contest",
    )
    private val runTimerLines = listOf(
        "SHOW_DUNGEON_MILESTONE" to "Class Milestone",
        "DUNGEONS_COLLECTED_ESSENCES_DISPLAY" to "Essence",
    )
    private val eventsOnHud = pick(eventTimers)
    private val shownEvents: Convert = { value, source, context ->
        val events = asList(eventsOnHud(value, source, context))
        if (events != null && events.isNotEmpty()) events else SKIP
    }

    private fun r(from: String, to: String, convert: Convert? = null, whenPaths: List<String> = emptyList()) =
        Rule(from, to, convert, whenPaths)

    private fun on(from: String, to: String, whenPaths: List<String> = emptyList()) =
        r(from, to, Converters.bool, whenPaths)

    private fun switches(from: String, feature: String, setting: String): List<Rule> =
        listOf(on(from, feature), on(from, "$feature.$setting"))

    private fun joined(rule: Rule): Rule = rule.copy(merge = RuleMerge.COMBINE)

    private fun neverHad(from: String, feature: String, vararg settings: String): List<Rule> =
        settings.map { joined(r(from, "$feature.$it", Converters.ifTrue(false))) }

    private data class HiddenMessages(val option: String, val switch: String, val parents: List<String> = emptyList())

    private val hiddenMessageRules = listOf(
        HiddenMessages("teleport pads", "DISABLE_TELEPORT_PAD_MESSAGES"),
        HiddenMessages("ability hit counts", "SPIRIT_SCEPTRE_DISPLAY.DISABLE_SPIRIT_SCEPTRE_MESSAGES", listOf("SPIRIT_SCEPTRE_DISPLAY")),
    )

    private fun hiddenOptions(source: SourceValues): List<String> =
        hiddenMessageRules.filter { allOn(it.parents + it.switch, source) }.map { it.option }

    private val hiddenMessages: Convert = { _, source, _ ->
        val options = hiddenOptions(source)
        if (options.isNotEmpty()) options else SKIP
    }

    private fun anyOf(paths: List<String>, to: String): List<Rule> = paths.map { r(it, to, anyOn(paths)) }
    private fun hud(feature: String, to: String, element: Element, whenPaths: List<String> = emptyList()): Rule =
        r("$feature.hud", to, position(feature, element), whenPaths)

    private fun hudWhileOn(feature: String, to: String, element: Element): Rule = hud(feature, to, element, listOf(feature))

    private val zealotCounters = listOf("ZEALOT_COUNTER", "SHOW_TOTAL_ZEALOT_COUNT", "SHOW_AVERAGE_ZEALOTS_PER_EYE")
    private val drillFuelDisplays = listOf("DRILL_FUEL_BAR", "DRILL_FUEL_TEXT")
    private val baitDisplays = listOf("BAIT_LIST", "REMAINING_BAITS_DISPLAY")
    private val slayerTrackers = listOf("REVENANT", "TARANTULA", "SVEN", "VOIDGLOOM", "INFERNO", "RIFTSTALKER")
    private val enchantTiers = listOf("PERFECT", "GREAT", "GOOD", "POOR", "ULTIMATE")
    private val dungeonClasses = listOf("HEALER", "MAGE", "BERSERK", "ARCHER", "TANK")
    private const val ENCHANTS = "ENCHANTMENT_LORE_PARSING"
    private const val TEAMMATE_NAMES = "SHOW_DUNGEON_TEAMMATE_NAME_OVERLAY"
    private const val PRICES = "ITEM_PRICES_IN_TOOLTIP"

    override val rules: List<Rule> = buildList {
        add(on("HEALTH_BAR", "status_bars"))
        add(joined(on("HEALTH_BAR", "status_bars.bars[Health]")))
        add(on("MANA_BAR", "status_bars"))
        add(joined(on("MANA_BAR", "status_bars.bars[Mana]")))
        add(on("VITALITY_BAR", "status_bars"))
        add(joined(on("VITALITY_BAR", "status_bars.bars[Vitality]")))
        add(joined(on("SPEED_PERCENTAGE", "status_bars.bars[Speed]")))
        for (path in hiddenVanillaBars) for (bar in VanillaBar.entries) {
            val hiding = when (bar) {
                VanillaBar.HEARTS -> listOf("HIDE_HEALTH_BAR")
                VanillaBar.HUNGER, VanillaBar.ARMOR -> listOf("HIDE_FOOD_ARMOR_BAR")
                VanillaBar.AIR, VanillaBar.EXPERIENCE -> hiddenVanillaBars
            }
            add(joined(r(path, "status_bars.hide[${bar.label}]", anyOn(hiding))))
        }
        for (name in listOf("HEALTH_TEXT", "MANA_TEXT", "DEFENCE_TEXT")) {
            addAll(STATUS_BAR_SECTIONS.rules(name, actionBarText, Converters.bool, unlessBarsShown(Converters.bool)))
        }
        addAll(STATUS_BAR_SECTIONS.rules("OVERFLOW_MANA", actionBarText, overflowManaText, unlessBarsShown(overflowManaText)))
        addAll(STATUS_BAR_SECTIONS.rules("EFFECTIVE_HEALTH_TEXT", emptyList(), others = unlessBarsShown(Converters.bool)))
        add(joined(on("EFFECTIVE_HEALTH_TEXT", "status_bars.bars[Effective Health]")))
        add(r("HEALTH_BAR.color", "status_bars.health_color", sbaColor))
        add(r("MANA_BAR.color", "status_bars.mana_color", sbaColor))
        add(r("VITALITY_BAR.color", "status_bars.vitality_color", sbaColor))
        add(r("OVERFLOW_MANA.color", "status_bars.overflow_mana_color", sbaColor))

        for ((timer, _) in eventTimers) {
            add(on(timer, "skyblock_events"))
            add(r(timer, "skyblock_events.hud_events", shownEvents))
        }
        add(r("BIRCH_PARK_RAINMAKER_TIMER", "weather_alert", Converters.ifTrue(true)))
        add(joined(r("BIRCH_PARK_RAINMAKER_TIMER", "weather_alert.show_hud", Converters.ifTrue(true))))
        addAll(neverHad("BIRCH_PARK_RAINMAKER_TIMER", "weather_alert", "alert_start"))

        add(on("ITEM_PICKUP_LOG", "item_pickup_log"))
        add(on("SKILL_DISPLAY", "skill_progress"))
        add(r("SKILL_DISPLAY", "skill_progress.show_icon", Converters.ifTrue(true)))
        add(on("PET_DISPLAY", "pet_hud"))
        add(on("CRIMSON_ARMOR_ABILITY_STACKS", "crimson_armor_stacks"))
        add(on("DEPLOYABLE_STATUS_DISPLAY", "deployables"))
        add(r("DEPLOYABLE_STATUS_DISPLAY.DEPLOYABLE_DISPLAY_STYLE", "deployables.show_buffs", Converters.map(mapOf("DETAILED" to true, "COMPACT" to false))))
        for (name in drillFuelDisplays) add(on(name, "pickaxe_ability"))
        addAll(anyOf(drillFuelDisplays, "pickaxe_ability.fuel_bar"))
        addAll(anyOf(drillFuelDisplays, "pickaxe_ability.drill_fuel_hud"))
        for (name in drillFuelDisplays) addAll(neverHad(name, "pickaxe_ability", "ready_alert"))
        for (name in baitDisplays) add(on(name, "fishing_bait"))
        addAll(anyOf(baitDisplays, "fishing_bait.bait_display"))
        add(on("TREVOR_THE_TRAPPER_FEATURES", "trapper_helpers"))
        add(on("ENTITY_OUTLINES.TREVOR_HIGHLIGHT_TRACKED_ENTITY", "trapper_helpers.highlight_animal"))
        add(on("TREVOR_THE_TRAPPER_FEATURES.TREVOR_HIGHLIGHT_TRACKED_ENTITY", "trapper_helpers.highlight_animal"))
        add(on("TREVOR_THE_TRAPPER_FEATURES.TREVOR_HIGHLIGHT_TRACKED_ENTITY", "trapper_helpers.rarity_colors"))

        for (name in zealotCounters + "ENDSTONE_PROTECTOR_DISPLAY") {
            add(on(name, "zealots_and_nodes"))
            addAll(neverHad(name, "zealots_and_nodes", "ender_nodes", "special_zealots", "protector_waypoint"))
        }
        addAll(anyOf(zealotCounters, "zealots_and_nodes.zealot_counter"))
        add(on("ENDSTONE_PROTECTOR_DISPLAY", "zealots_and_nodes.protector_tracker"))
        addAll(switches("DRAGON_STATS_TRACKER", "dragon_fight", "dragon_profit"))
        for (boss in slayerTrackers) {
            add(on("${boss}_SLAYER_TRACKER", "slayer_profit"))
            add(r("${boss}_SLAYER_TRACKER", "slayer_profit.mode", Converters.ifTrue(SLAYER_TRACKER_MODE)))
        }
        addAll(switches("HIDE_SVEN_PUP_NAMETAGS", "slayer_cleanup", "hidden[Sven Pup Nametags]"))

        add(on("DUNGEONS_MAP_DISPLAY", "dungeon_map"))
        add(on("DUNGEONS_MAP_DISPLAY.SHOW_PLAYER_HEADS_ON_MAP", "dungeon_map.player_heads").copy(carriesOff = true))
        add(r("DUNGEONS_MAP_DISPLAY.color", "dungeon_map.border_color", sbaColor))
        for ((display, line) in runTimerLines) {
            add(r(display, "run_timer", Converters.ifTrue(true)))
            add(joined(r(display, "run_timer.lines", Converters.ifTrue(listOf(line)))))
        }
        addAll(switches("DUNGEON_DEATH_COUNTER", "dungeon_teammates", "death_counter"))
        addAll(switches(TEAMMATE_NAMES, "dungeon_teammates", "class_name_tags"))
        add(on(TEAMMATE_NAMES, "dungeon_teammates.class_prefix"))
        for (name in dungeonClasses) {
            add(r("$TEAMMATE_NAMES.${name}_COLOR", "dungeon_class_colors.${name.lowercase(Locale.ROOT)}_color", sbaColor, listOf(TEAMMATE_NAMES)))
        }
        addAll(switches("DUNGEONS_SECRETS_DISPLAY", "room_info", "room_info"))
        add(on("FIRE_FREEZE_TIMER", "professor_helper"))
        add(on("FIRE_FREEZE_TIMER.FIRE_FREEZE_SOUND", "professor_helper.fire_freeze_alert"))
        add(on("SHOW_HEALING_CIRCLE_WALL", "healing_circle"))
        add(r("SHOW_HEALING_CIRCLE_WALL.color", "healing_circle.circle_color", sbaColor))
        addAll(anyOf(listOf("SHOW_BASE_STAT_BOOST_PERCENTAGE", "SHOW_ITEM_DUNGEON_FLOOR"), "dungeon_item_helpers.quality_tooltip"))
        addAll(switches("DUNGEON_PROFIT_OVERLAY", "chest_profit", "reward_chest_profit"))
        add(on("DUNGEON_PROFIT_OVERLAY", "chest_profit.croesus_profit"))
        addAll(switches("DUNGEON_PROFIT_OVERLAY", "kuudra_profit", "reward_chest_profit"))

        addAll(switches("FULL_INVENTORY_WARNING", "inventory_alerts", "full_inventory"))
        add(on("FULL_INVENTORY_WARNING.REPEATING_FULL_INVENTORY_WARNING", "inventory_alerts.repeat_full"))
        addAll(switches("MINION_FULL_WARNING", "inventory_alerts", "minion_full"))
        addAll(switches("MINION_STOP_WARNING", "inventory_alerts", "minion_stopped"))
        addAll(switches("SHOW_BACKPACK_PREVIEW", "container_preview", "storage_pages"))
        add(on("SHOW_BACKPACK_PREVIEW.PERSONAL_COMPACTOR_PREVIEW", "container_preview.compactors"))
        addAll(switches("DONT_RESET_CURSOR_INVENTORY", "input_tweaks", "save_cursor"))
        add(on("LOCK_SLOTS", "slot_lock"))
        addAll(switches("SHOW_ITEM_COOLDOWNS", "item_cooldowns", "slot_overlay"))
        addAll(switches("TICKER_CHARGES_DISPLAY", "item_charge_badges", "tickers"))
        addAll(switches("SPIRIT_SCEPTRE_DISPLAY", "item_charge_badges", "sceptre_hits"))
        addAll(switches("SHOW_SWORD_KILLS", "item_charge_badges", "sword_kills"))
        addAll(switches("THUNDER_BOTTLE_DISPLAY", "fishing_items", "bottle_charge"))
        addAll(switches("HIDE_EFFECTS_HUD", "no_render", "overlays[Status Effect Icons]"))
        addAll(switches("DISABLE_EMPTY_GLASS_PANES", "no_render", "menus[Blank Tooltips]"))

        add(on("$ENCHANTS.HIGHLIGHT_ENCHANTMENTS", "enchant_colors", listOf(ENCHANTS)))
        for (tier in enchantTiers) add(r("$ENCHANTS.${tier}_ENCHANT_COLOR", "enchant_colors.${tier.lowercase(Locale.ROOT)}_color", sbaColor))
        add(on("$ENCHANTS.PERFECT_ENCHANT_BOLD", "enchant_colors.bold_perfect"))
        add(on("REPLACE_ROMAN_NUMERALS_WITH_NUMBERS", "enchant_colors.arabic_levels"))
        add(on("$ENCHANTS.SHOW_MISSING_ENCHANTS", "tooltip_info", listOf(ENCHANTS)))
        add(on("$ENCHANTS.SHOW_MISSING_ENCHANTS", "tooltip_info.missing_enchants"))
        addAll(switches("SHOW_STACKING_ENCHANT_PROGRESS", "tooltip_info", "stacking_enchant_progress"))
        addAll(switches("SHOW_SKYBLOCK_ITEM_ID", "item_data_copy", "id_in_tooltip"))
        add(on(PRICES, "item_value_tooltip"))
        add(on("$PRICES.NPC_SELL_PRICES_IN_TOOLTIP", "item_value_tooltip.npc_sell_price"))
        add(on("$PRICES.LOWEST_BIN_PRICES_IN_TOOLTIP", "item_value_tooltip.lowest_bin"))
        add(on("$PRICES.BAZAAR_PRICES_IN_TOOLTIP", "item_value_tooltip.bazaar"))
        add(on("$PRICES.LBIN_AVERAGE_PRICES_IN_TOOLTIP", "item_value_tooltip.avg_bin"))
        add(r("$PRICES.ALWAYS_SHOW_BULK_PRICE", "item_value_tooltip.stack_total", Converters.ifTrue(true)))

        addAll(CHAT_TOOL_SECTIONS.rules("CHAT_MESSAGE_COPYING", listOf("copy_ctrl_click")))
        for (hidden in hiddenMessageRules) {
            add(on(hidden.switch, "chat_filter", hidden.parents))
            add(r(hidden.switch, "chat_filter.hide", hiddenMessages))
        }
        addAll(switches("LEGENDARY_SEA_CREATURE_WARNING", "sea_creature_alert", "rare"))
        addAll(neverHad("LEGENDARY_SEA_CREATURE_WARNING", "sea_creature_alert", "double_hook", "highlight_rare", "kill_time", "show_health_hud"))
        add(on("NO_ARROWS_LEFT_ALERT", "quiver_hud.no_arrows_alert"))
        add(on("OUTBID_ALERT_SOUND", "auction_helpers.outbid_alert"))
        add(on("FETCHUR_TODAY", "dwarven_solvers.fetchur_solver"))
        add(r("WARNING_TIME", "popup_alerts.duration_sec", Converters.num))

        add(hud("HEALTH_BAR", "status_bars.health", statusBar))
        add(hud("MANA_BAR", "status_bars.mana", statusBar))
        add(hud("VITALITY_BAR", "status_bars.vitality", statusBar))
        add(hud("SPEED_PERCENTAGE", "status_bars.speed", textElement(Extent(THREE_DIGIT_PERCENT_WIDTH, TEXT_HEIGHT))))
        add(hud("EFFECTIVE_HEALTH_TEXT", "status_bars.effective_health", textElement(Extent(height = TEXT_HEIGHT))))
        add(hudWhileOn("FARM_EVENT_TIMER", "skyblock_events.events_hud", iconAndClock))
        add(hudWhileOn("DARK_AUCTION_TIMER", "skyblock_events.events_hud", iconAndClock))
        add(hudWhileOn("BIRCH_PARK_RAINMAKER_TIMER", "weather_alert.hud", textElement(Extent(ICON_WIDTH + SHORT_COUNTDOWN_WIDTH, ICON_ROW_HEIGHT))))
        add(hud("ITEM_PICKUP_LOG", "item_pickup_log.hud", pickupLog))
        add(hud("SKILL_DISPLAY", "skill_progress.hud", iconAndText))
        add(hud("PET_DISPLAY", "pet_hud.hud", pet))
        add(hud("CRIMSON_ARMOR_ABILITY_STACKS", "crimson_armor_stacks.crimson_stacks_hud", textElement(Extent(height = TEXT_HEIGHT))))
        add(hud("DEPLOYABLE_STATUS_DISPLAY", "deployables.hud", deployable))
        add(hudWhileOn("DRILL_FUEL_BAR", "pickaxe_ability.drill_fuel", fuelBar))
        add(hudWhileOn("DRILL_FUEL_TEXT", "pickaxe_ability.drill_fuel", textElement(Extent(height = TEXT_HEIGHT))))
        add(hud("BAIT_LIST", "fishing_bait.bait_hud", textElement(Extent())))
        add(hud("REMAINING_BAITS_DISPLAY", "fishing_bait.bait_hud", iconAndText))
        add(hud("TREVOR_THE_TRAPPER_FEATURES", "trapper_helpers.trapper_hud", Element({ Extent(42.0, 9.0) })))
        add(hudWhileOn("ENDSTONE_PROTECTOR_DISPLAY", "zealots_and_nodes.end_hud", iconAndText))
        add(hudWhileOn("ZEALOT_COUNTER", "zealots_and_nodes.end_hud", iconAndText))
        for (boss in slayerTrackers) {
            add(hudWhileOn("${boss}_SLAYER_TRACKER", "slayer_profit.profit", slayerTracker("${boss}_SLAYER_TRACKER.${boss}_TRACKER_TEXT_MODE")))
        }
        add(hud("DRAGON_STATS_TRACKER", "dragon_fight.dragon_hud", dragonTracker))
        add(hud("DUNGEONS_MAP_DISPLAY", "dungeon_map.map_hud", dungeonMap))
        add(hudWhileOn("SHOW_DUNGEON_MILESTONE", "run_timer.hud", textElement(Extent(height = 17.0))))
        add(hudWhileOn("DUNGEONS_COLLECTED_ESSENCES_DISPLAY", "run_timer.hud", textElement(Extent(69.0, 90.0))))
        add(hud("DUNGEON_DEATH_COUNTER", "dungeon_teammates.death_hud", textElement(Extent(ICON_WIDTH + ONE_DIGIT_WIDTH, ICON_ROW_HEIGHT))))
        add(hud("DUNGEONS_SECRETS_DISPLAY", "room_info.room_info_hud", textElement(Extent(ICON_WIDTH + SECRETS_LABEL_WIDTH, 19.0))))
        add(hud("FIRE_FREEZE_TIMER", "professor_helper.fire_freeze_hud", textElement(Extent(ICON_WIDTH + FIRE_FREEZE_LABEL_WIDTH, ICON_ROW_HEIGHT))))
    }

    private const val LEFT_ALIGN_SETTING = "X_ALLIGNMENT"
    private const val MIN_BAR_STRETCH = 0.25
    private const val MAX_BAR_STRETCH = 1.0

    private fun barStretch(v: Any?): Double = finiteNumber(v)?.coerceIn(MIN_BAR_STRETCH, MAX_BAR_STRETCH) ?: 1.0

    private fun placementOf(data: Map<String, Any?>, settings: Map<String, Any?>): Placement? {
        val coords = asList(data["coords"]) ?: return null
        val x = coords.getOrNull(0)?.let(::finiteNumber) ?: return null
        val y = coords.getOrNull(1)?.let(::finiteNumber) ?: return null
        val sizes = asList(data["barSizes"]).orEmpty()
        val anchor = (data["anchorPoint"] as? String)?.let { name -> SbaAnchor.entries.firstOrNull { it.name == name } }
        val rawScale = finiteNumber(data["guiScale"])
        val scale = if (rawScale != null && rawScale > 0.0) rawScale else 1.0
        return Placement(
            anchor = anchor,
            x = x,
            y = y,
            scale = scale,
            barStretchX = barStretch(sizes.getOrNull(0)),
            barStretchY = barStretch(sizes.getOrNull(1)),
            leftAligned = settings[LEFT_ALIGN_SETTING] == true,
        )
    }

    private fun flatten(features: Map<String, Map<String, Any?>>): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        for ((name, data) in features) {
            val settings = asMap(data["settings"]).orEmpty()
            out[name] = data["value"]
            if (data["color"] is Number) out["$name.color"] = data["color"]
            placementOf(data, settings)?.let { out["$name.hud"] = it }
            for ((setting, value) in settings) {
                if (setting != LEFT_ALIGN_SETTING) out["$name.$setting"] = value
            }
        }
        return out
    }

    private val featureNamePattern = Regex("^[A-Z][A-Z0-9_]*$")

    private fun asFeatureMap(features: Any?): Map<String, Map<String, Any?>>? {
        val map = asMap(features) ?: return null
        if (map.isEmpty()) return null
        val result = LinkedHashMap<String, Map<String, Any?>>(map.size)
        for ((name, raw) in map) {
            if (!featureNamePattern.matches(name)) return null
            val data = asMap(raw) ?: return null
            if ("value" !in data) return null
            result[name] = data
        }
        return result
    }

    private val ownMenuSwitches = setOf(
        "EDIT_LOCATIONS", "GENERAL_SETTINGS", "RESET_LOCATION", "RESCALE_FEATURES", "ENABLE_FEATURE_SNAPPING", "SHOW_COLOR_ICONS",
        "SBA_BUTTON_IN_PAUSE_MENU", "NUMBER_SEPARATORS", "FULL_AUTO_UPDATE", "DEVELOPER_MODE", "TURN_ALL_FEATURES_CHROMA",
        "TURN_ALL_TEXTS_CHROMA",
    )

    private val settingsNothingReads = setOf("ENTITY_OUTLINES.OUTLINE_DUNGEON_TEAMMATES", "ENTITY_OUTLINES.ITEM_GLOW")

    private data class DataFile(val name: String, val keys: Map<String, Boolean>)

    private val dataFiles = listOf(
        DataFile("persistentValues.json", mapOf("summoningEyeCount" to false, "slayerTracker" to true, "dragonTracker" to true)),
        DataFile("equipmentCache.json", mapOf("equipmentStorage" to true)),
        DataFile("petCache.json", mapOf("currentPetIdx" to false, "petMap" to true)),
    )

    private fun isDataFile(path: String, json: Map<String, Any?>): Boolean = dataFiles.any { (name, keys) ->
        pathEndsWith(path, name) && keys.entries.all { (key, expectsObject) ->
            if (expectsObject) isObject(json[key]) else json[key] is Number
        }
    }

    override fun read(file: SourceFile, registry: FeatureRegistry): Reading? {
        val json = asMap(file.json) ?: return null
        if (isDataFile(file.path, json)) return Reading(emptyMap())
        if (json["configVersion"] !is Number) return null
        val features = asFeatureMap(json["features"]) ?: return null
        return Reading(flatten(features))
    }

    override fun ignoresUnmapped(path: String): Boolean =
        path.substringBefore('.') in ownMenuSwitches || path in settingsNothingReads
}
