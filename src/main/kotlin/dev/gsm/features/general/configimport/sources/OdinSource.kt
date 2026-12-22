package dev.gsm.features.general.configimport.sources

import dev.gsm.core.feature.FeatureRegistry
import dev.gsm.features.general.configimport.ConfigSource
import dev.gsm.features.general.configimport.ConversionContext
import dev.gsm.features.general.configimport.Convert
import dev.gsm.features.general.configimport.Converters
import dev.gsm.features.general.configimport.HudBox
import dev.gsm.features.general.configimport.HudHelper
import dev.gsm.features.general.configimport.PortableData
import dev.gsm.features.general.configimport.PortableHotkey
import dev.gsm.features.general.configimport.Reading
import dev.gsm.features.general.configimport.Rule
import dev.gsm.features.general.configimport.RuleMerge
import dev.gsm.features.general.configimport.SKIP
import dev.gsm.features.general.configimport.STATUS_BAR_SECTIONS
import dev.gsm.features.general.configimport.SourceFile
import dev.gsm.features.general.configimport.SourceId
import dev.gsm.features.general.configimport.SourceValues
import dev.gsm.features.general.configimport.argb
import dev.gsm.features.general.configimport.asList
import dev.gsm.features.general.configimport.asMap
import dev.gsm.features.general.configimport.finiteNumber
import dev.gsm.features.general.configimport.jsRound
import dev.gsm.features.general.configimport.pick
import dev.gsm.features.general.configimport.round2
import java.util.Locale
import kotlin.math.abs

internal object OdinSource : ConfigSource {
    override val id = SourceId.ODIN

    private data class Entry(
        val settings: List<String>,
        val to: String,
        val convert: Convert? = null,
        val carriesOff: Boolean = false,
    )

    private fun entry(setting: String, to: String, convert: Convert? = null) = Entry(listOf(setting), to, convert)
    private fun entry(settings: List<String>, to: String, convert: Convert? = null) = Entry(settings, to, convert)

    private fun module(names: List<String>, features: List<String>, settings: List<Entry> = emptyList()): List<Rule> {
        val out = mutableListOf<Rule>()
        for (name in names) {
            for (f in features) out += Rule(name, f)
            for ((aliases, to, convert, carriesOff) in settings) {
                val whenPaths = if ('.' in to) emptyList() else listOf(name)
                for (alias in aliases) out += Rule("$name/$alias", to, convert, whenPaths, carriesOff = carriesOff)
            }
        }
        return out
    }

    private fun module(name: String, feature: String, settings: List<Entry> = emptyList()) =
        module(listOf(name), listOf(feature), settings)

    private fun module(name: String, features: List<String>, settings: List<Entry> = emptyList()) =
        module(listOf(name), features, settings)

    private val odinColorPattern = Regex("^#?([0-9a-f]{2})([0-9a-f]{2})([0-9a-f]{2})([0-9a-f]{2})?$", RegexOption.IGNORE_CASE)

    private val odinColor: Convert = { v, _, _ ->
        val str = v as? String
        val m = str?.let { odinColorPattern.matchEntire(it) }
        if (m == null) {
            SKIP
        } else {
            val a = if (m.groupValues[4].isNotEmpty()) m.groupValues[4].toInt(16) else 255
            argb(a, m.groupValues[1].toInt(16), m.groupValues[2].toInt(16), m.groupValues[3].toInt(16))
        }
    }

    private val drawsColor: Convert = { v, src, context ->
        val argbColor = odinColor(v, src, context)
        if (argbColor is Int) argbColor ushr 24 != 0 else SKIP
    }

    private fun solverColor(solver: String, odinDefault: Int): Convert = { v, src, context ->
        val picked = odinColor(v, src, context)
        val solverOff = src["puzzle solvers/${solver.lowercase(Locale.ROOT)}"] == false
        if (solverOff || (picked is Int && (picked and 0xFFFFFF) == odinDefault)) SKIP else picked
    }

    private val nonAlnum = Regex("[^a-z0-9]+")
    private val mimicPartyMessages = listOf("mimic/send mimic message", "mimic/toggle mimic message", "mimic/send prince message")
    private val announcesKills: Convert = { v, src, _ ->
        if (v is Boolean) mimicPartyMessages.any { src[it] == true } else SKIP
    }

    private const val MELODY_START_SWITCH = "melody message/send melody message"
    private val melodyStartSettings = listOf(MELODY_START_SWITCH, "melody message/melody message")
    private val announcesMelodyStart: Convert = { v, src, _ ->
        if (v is Boolean) v && src[MELODY_START_SWITCH] != false && melodyStartSettings.any(src::containsKey) else SKIP
    }

    private fun plain(name: String): String = name.lowercase(Locale.ROOT).replace(nonAlnum, "")

    private fun choice(table: Map<String, Any?>): Convert {
        val byName = table.entries.associate { (name, value) -> plain(name) to value }
        return { v, _, _ ->
            if (v is String) {
                val key = plain(v)
                if (key in byName) byName[key] else SKIP
            } else {
                SKIP
            }
        }
    }

    private val filledStyle = choice(mapOf("Filled" to true, "Filled Outline" to true, "Outline" to false))

    private fun whileOn(vararg switches: String): Convert = { v, src, _ ->
        if (v is Boolean) v && switches.all { src[it.lowercase(Locale.ROOT)] == true } else SKIP
    }

    private fun whileAnyOn(module: String, vararg settings: String): Convert = { v, src, _ ->
        val owner = module.lowercase(Locale.ROOT)
        if (v is Boolean) src[owner] == true && settings.any { src["$owner/${it.lowercase(Locale.ROOT)}"] == true } else SKIP
    }

    private fun hudEnabled(src: SourceValues, hud: String): Boolean =
        asMap(src[hud.lowercase(Locale.ROOT)])?.get("enabled") != false

    private fun whileShown(vararg huds: String): Convert = { v, src, _ ->
        if (v is Boolean) v && huds.any { hudEnabled(src, it) } else SKIP
    }

    private val neededSecrets = choice(mapOf("Minimum" to "Remaining", "Remaining" to "Total"))
    private val neededSecretsStyle: Convert = { v, src, context ->
        if (src["map info/include remaining"] == true) SKIP else neededSecrets(v, src, context)
    }
    private val neededSecretsShown: Convert = { _, src, _ ->
        if (src["map info"] == true && hudEnabled(src, "Map Info/Full Hud")) true else SKIP
    }

    private val solvedWithoutMelody = listOf("Correct Panes", "Change Colors", "Click in Order", "Starts With", "Select All")
    private val orbPickupSounds = setOf("entity.experience_orb.pickup", "minecraft:entity.experience_orb.pickup")
    private val partyCommandOn = whileOn("Chat Commands", "Chat Commands/Party Commands")
    private val melodyProgressOn = whileOn("Melody Message/Melody Progress")

    private val labelEraSelectors = listOf(
        "performance hud/direction", "wither dragons/timer style", "leap menu/sorting", "terminal solver/render type", "terminal solver/mode",
    )

    private fun savedByLabelEra(src: SourceValues): Boolean = labelEraSelectors.any { path ->
        val value = src[path]
        value is String && value != value.uppercase(Locale.ROOT)
    }

    private const val UNMOVED_PIXELS = 10.0
    private const val UNMOVED_FRACTION = 0.01

    private fun near(a: Double, b: Double): Boolean = abs(a - b) < 1e-4
    private fun unmoved(x: Double, y: Double, scale: Double): Boolean =
        jsRound(x) == UNMOVED_PIXELS && jsRound(y) == UNMOVED_PIXELS && (scale == 1.0 || scale == 2.0)

    private val odinHud: Convert = { v, src, context ->
        val obj = asMap(v)
        if (obj == null) {
            SKIP
        } else {
            val rawScale = finiteNumber(obj["scale"])
            val scale = if (rawScale != null && rawScale > 0.0) rawScale else 1.0
            val relX = finiteNumber(obj["relX"])
            val relY = finiteNumber(obj["relY"])
            if (relX != null && relY != null) {
                if (near(relX, UNMOVED_FRACTION) && near(relY, UNMOVED_FRACTION) && scale == 1.0) {
                    SKIP
                } else {
                    val screen = context.screen
                    val rawW = finiteNumber(obj["width"])
                    val rawH = finiteNumber(obj["height"])
                    val width = if (rawW != null && rawW > 0.0) rawW * scale else 0.0
                    val height = if (rawH != null && rawH > 0.0) rawH * scale else 0.0
                    val left = relX * maxOf(0.0, screen.width - width)
                    val top = relY * maxOf(0.0, screen.height - height)
                    if (unmoved(left, top, scale)) SKIP else HudHelper.fromBox(HudBox(left, top, width, height), scale, screen)
                }
            } else {
                val x = finiteNumber(obj["x"])
                val y = finiteNumber(obj["y"])
                if (x == null || y == null || unmoved(x, y, scale)) {
                    SKIP
                } else if (obj["scaled"] != true && savedByLabelEra(src)) {
                    val guiScale = context.guiScale
                    HudHelper.at(x / guiScale, y / guiScale, scale / guiScale)
                } else {
                    HudHelper.at(x, y, scale)
                }
            }
        }
    }

    private val odinHudEnabled: Convert = { v, _, _ ->
        val enabled = asMap(v)?.get("enabled")
        if (enabled is Boolean) enabled else SKIP
    }

    private val color = odinColor
    private val key = Converters.key

    private fun timesDefault(odinDefault: Double): Convert = { v, _, _ ->
        finiteNumber(v)?.let { round2(it / odinDefault) } ?: SKIP
    }

    private val soundId: Convert = { v, _, _ ->
        if (v !is String || v.trim().isEmpty()) {
            SKIP
        } else {
            val trimmed = v.trim()
            if (':' in trimmed) trimmed else "minecraft:$trimmed"
        }
    }

    private fun loadoutKeysOnly(src: SourceValues): Boolean =
        src["loadout keybinds"] == true && src["wardrobe keybinds"] != true

    private fun wardrobeKey(loadoutSetting: String): Convert = { v, src, context ->
        val chosen = if (loadoutKeysOnly(src)) src["loadout keybinds/${loadoutSetting.lowercase(Locale.ROOT)}"] ?: v else v
        key(chosen, src, context)
    }

    private fun leapKeyMode(src: SourceValues): String = plain((src["leap menu/mode"] ?: "").toString())
    private val leapCornerKey: Convert = { v, src, context -> if (leapKeyMode(src) == "class") "" else key(v, src, context) }
    private val leapClassKey: Convert = { v, src, context -> if (leapKeyMode(src) == "corners") SKIP else key(v, src, context) }

    private fun splitsShown(hidden: String): Convert = { v, src, _ ->
        if (v !is Boolean) {
            SKIP
        } else {
            val location = src["splits/location"] ?: src["splits/split location"]
            v && plain((location ?: "").toString()) != plain(hidden)
        }
    }

    private val dungeonSplitsShown = splitsShown("Kuudra Only")

    private fun whenSplitsSent(value: Any?): Convert = { _, src, context ->
        if (src["splits/send splits"] != false && dungeonSplitsShown(src["splits"], src, context) == true) value else SKIP
    }

    private fun hud(
        modules: List<String>, names: List<String>, to: String, toggle: String? = null, carriesOff: Boolean = false,
    ): List<Rule> {
        val out = mutableListOf<Rule>()
        for (owner in modules) {
            for (name in names) {
                out += Rule("$owner/$name", to, odinHud)
                if (toggle != null) out += Rule("$owner/$name", toggle, odinHudEnabled, listOf(owner), carriesOff = carriesOff)
            }
        }
        return out
    }

    private fun hud(owner: String, name: String, to: String, toggle: String? = null, carriesOff: Boolean = false) =
        hud(listOf(owner), listOf(name), to, toggle, carriesOff)

    private fun hud(owner: String, names: List<String>, to: String, toggle: String? = null, carriesOff: Boolean = false) =
        hud(listOf(owner), names, to, toggle, carriesOff)

    private val rawRules: List<Rule> = buildList {
        addAll(module("Puzzle Solvers", "dungeon_puzzles", listOf(
            entry("Water Board Solver", "dungeon_puzzles.solvers[Water Board]"),
            entry("Optimized Solutions", "dungeon_puzzles.water_optimized"),
            entry(listOf("Water Tracer", "Show Tracer"), "dungeon_puzzles.lines[Next Lever]"),
            entry("Tracer Color First", "dungeon_puzzles.do_now_color", solverColor("Water Board Solver", 0x55FF55)),
            entry("Tracer Color Second", "dungeon_puzzles.do_next_color", solverColor("Water Board Solver", 0xFFAA00)),
            entry("TP Maze Solver", "dungeon_puzzles.solvers[Teleport Maze]"),
            entry("Color for one", "dungeon_puzzles.do_now_color", solverColor("TP Maze Solver", 0x55FF55)),
            entry("Color for multiple", "dungeon_puzzles.do_next_color", solverColor("TP Maze Solver", 0xFFAA00)),
            entry("Color for visited", "dungeon_puzzles.tp_maze_visited_color", color),
            entry("Maze Tracer", "dungeon_puzzles.lines[Best Pad]"),
            entry("Tracer Color", "dungeon_puzzles.do_now_color", solverColor("TP Maze Solver", 0x55FFFF)),
            entry("Ice Fill Solver", "dungeon_puzzles.solvers[Ice Fill]"),
            entry("Ice Fill Color", "dungeon_puzzles.do_now_color", solverColor("Ice Fill Solver", 0xFF55FF)),
            entry("Use Optimized Patterns", "dungeon_puzzles.ice_fill_optimized"),
            entry("Blaze Solver", "dungeon_puzzles.solvers[Blaze]"),
            entry("Blaze Solver Next Line", "dungeon_puzzles.lines[Second Blaze]"),
            entry(listOf("Blaze Solver Line", "Blaze Solver Lines"), "dungeon_puzzles.blaze_count", Converters.num),
            entry("First Color", "dungeon_puzzles.do_now_color", solverColor("Blaze Solver", 0x55FF55)),
            entry("Second Color", "dungeon_puzzles.do_next_color", solverColor("Blaze Solver", 0xFFAA00)),
            entry("Other Color", "dungeon_puzzles.other_color", color),
            entry("Send Complete", "dungeon_puzzles.blaze_done_party"),
            entry("Creeper Beams Solver", "dungeon_puzzles.solvers[Creeper Beams]"),
            entry("Beams Style", "dungeon_puzzles.filled_boxes", filledStyle),
            entry("Beams Tracer", "dungeon_puzzles.lines[Next Lantern]"),
            entry("Weirdos Solver", "dungeon_puzzles.solvers[Three Weirdos]"),
            entry("Weirdos Correct Color", "dungeon_puzzles.do_now_color", solverColor("Weirdos Solver", 0x55FF55)),
            entry("Quiz Solver", "dungeon_puzzles.solvers[Quiz]"),
            entry("Quiz Color", "dungeon_puzzles.do_now_color", solverColor("Quiz Solver", 0x55FF55)),
            entry("Boulder Solver", "dungeon_puzzles.solvers[Boulder]"),
            entry("Show All Boulder Clicks", "dungeon_puzzles.boulder_all"),
            entry("Boulder Style", "dungeon_puzzles.filled_boxes", filledStyle),
            entry("Boulder Color", "dungeon_puzzles.do_now_color", solverColor("Boulder Solver", 0x55FF55)),
        )))
        add(Rule("Puzzle Solvers/Puzzle Timers", "puzzle_timers", whenPaths = listOf("Puzzle Solvers")))
        add(Rule("Puzzle Solvers/Puzzle Timers", "puzzle_timers.puzzle_times"))
        add(Rule("Puzzle Solvers/Draft prompt", "puzzle_timers", whenPaths = listOf("Puzzle Solvers")))
        add(Rule("Puzzle Solvers/Draft prompt", "puzzle_timers.draft_prompt"))
        addAll(module("Puzzle HUD", listOf("puzzle_timers", "puzzle_timers.show_hud"), listOf(entry("Show Player Names", "puzzle_timers.show_players"))))

        addAll(module("Simon Says", listOf("device_solvers", "device_solvers.solvers[Simon Says]"), listOf(
            entry("First Color", "device_solvers.next_color", color),
            entry("Second Color", "device_solvers.second_color", color),
            entry("Third Color", "device_solvers.later_color", color),
            entry("Announce Progress", "device_solvers.simon_announce"),
            entry("Block Wrong Clicks", "device_solvers.simon_block_wrong"),
        )))
        addAll(module("Arrow Align", listOf("device_solvers", "device_solvers.solvers[Arrow Align]")))
        addAll(module("Arrows Device", listOf("device_solvers", "device_solvers.solvers[Arrows Device]"), listOf(
            entry("Marked Position", "device_solvers.arrows_marked_color", color),
            entry("Target Position", "device_solvers.arrows_target_color", color),
            entry("Device complete alert", "device_solvers.arrows_complete_alert"),
            entry("Show Aim Positions", "device_solvers.arrows_aims"),
            entry("First Aim Position", "device_solvers.next_color", color),
            entry("Second Aim Position", "device_solvers.second_color", color),
            entry("Third Aim Position", "device_solvers.later_color", color),
        )))
        addAll(module("Terminal Solver", "terminal_solvers", listOf(
            entry(listOf("Render type", "Mode"), "terminal_solvers.custom_gui", choice(mapOf("Odin" to false, "Normal" to false, "Custom GUI" to true))),
            entry(listOf("Term Size", "Custom Term Size"), "terminal_solvers.custom_gui_size", Converters.num),
            entry("Client Prediction", "terminal_solvers.ping_queue"),
            entry("Show Numbers", "terminal_solvers.order_numbers"),
            entry("Panes", "terminal_solvers.solution_color", color),
            entry("Stop Melody Solver", "terminal_solvers.solved_terminals", Converters.ifTrue(solvedWithoutMelody)),
        )))
        for ((setting, target) in listOf("Click Sounds" to "click_sound", "Complete Sounds" to "complete_sound")) {
            add(Rule("Terminal Sounds", "terminal_solvers.$target", whileOn("Terminal Solver", "Terminal Sounds/$setting")))
            add(Rule("Terminal Sounds/$setting", "terminal_solvers.$target", whileOn("Terminal Sounds", "Terminal Solver")))
        }
        addAll(module("Terminal Times", listOf("terminal_times"), listOf(
            entry("Terminal Times", "terminal_times.solve_times", whileOn("Terminal Times")),
            entry("Terminal Splits", "terminal_times.section_splits", whileOn("Terminal Times")),
            entry("Terminal Splits", "terminal_times.terminal_timestamps", whileOn("Terminal Times")),
        )))
        addAll(module("Terminal Titles", listOf("terminal_progress", "terminal_progress.custom_titles"), listOf(
            entry("Self Only", "terminal_progress.own_titles_only"),
            entry("Custom Title", "terminal_progress.title_format", Converters.text),
        )))
        add(Rule("Terminal Titles/Replace Terminal", "terminal_progress.replaced_kinds", pick(listOf(
            "terminal titles/replace terminal" to "terminal",
            "terminal titles/replace lever" to "lever",
            "terminal titles/replace device" to "device",
        ))))
        addAll(module(listOf("Terminals Status", "Inactive Waypoints"), listOf("terminal_progress", "terminal_progress.inactive_waypoints"), listOf(
            entry(listOf("Waypoint color", "Color"), "terminal_progress.waypoint_color", color),
            entry("Hide Default", "terminal_progress.hide_hypixel_labels"),
            entry("Show", "terminal_progress.waypoint_kinds", choice(mapOf(
                "All" to listOf("terminals", "device", "levers"),
                "Terms & Levers" to listOf("terminals", "levers"),
                "TermsAndLevers" to listOf("terminals", "levers"),
                "Terminals" to listOf("terminals"),
                "Devices" to listOf("device"),
                "Levers" to listOf("levers"),
            ))),
        )))
        add(Rule("Inactive Waypoints/Show Terminals", "terminal_progress.waypoint_kinds", pick(listOf(
            "inactive waypoints/show terminals" to "terminals",
            "inactive waypoints/show devices" to "device",
            "inactive waypoints/show levers" to "levers",
        ))))
        addAll(module("Melody Message", emptyList(), listOf(
            entry("Melody Progress", "terminal_times.melody_progress", whileOn("Melody Message")),
            entry("Melody Message", "terminal_times.melody_message", Converters.text),
        )))
        add(Rule("Melody Message", "terminal_times.melody_announce", announcesMelodyStart))
        add(Rule("Melody Message", "terminal_times.melody_progress", melodyProgressOn))
        add(Rule("Melody Message", "terminal_times", Converters.whenOn(announcesMelodyStart, true)))
        add(Rule("Melody Message", "terminal_times", Converters.whenOn(melodyProgressOn, true)))

        addAll(module("Wither Dragons", "m7_dragons", listOf(
            entry("Dragon Timer", "m7_dragons.spawn_timer_3d"),
            entry("Dragon Boxes", "m7_dragons.statue_waypoints"),
            entry(listOf("Target Tracer", "Dragon Tracer"), "m7_dragons.priority_tracer"),
            entry("Dragon Title", "m7_dragons.spawn_alert"),
            entry("Send Dragon Time Alive", "m7_dragons.kill_times"),
            entry("Send Ice Sprayed", "m7_dragons.ice_spray_alerts"),
            entry("Dragon Health", "m7_dragons.dragon_health"),
            entry("Purple Solo Debuff", "m7_dragons.solo_debuff", choice(mapOf("Tank" to "Tank", "Healer" to "Healer"))),
        )))
        addAll(module("King Relic", "king_relics", listOf(
            entry("Relic Time", "king_relics.relic_spawn_timer"),
            entry("Relic Beacon", "king_relics.cauldron_waypoints"),
        )))
        addAll(module("Livid Solver", listOf("floor_boss_solvers", "floor_boss_solvers.livid_highlight"), listOf(
            entry("Highlight Color", "floor_boss_solvers.livid_color", color),
        )))
        addAll(module("Spirit Bear", listOf("floor_boss_solvers", "floor_boss_solvers.spirit_bear_timer")))
        addAll(module("Terracotta Timer", listOf("floor_boss_solvers", "floor_boss_solvers.terracotta_timers")))
        addAll(module("Tick Timers", listOf("floor_boss_solvers"), listOf(
            entry("Display in Ticks", "floor_boss_solvers.timer_format", Converters.ifTrue("ticks", "seconds and ticks")),
        )))
        add(Rule("Tick Timers", "floor_boss_solvers.goldor_timers", whileShown("Tick Timers/Goldor Hud")))
        add(Rule("Tick Timers", "floor_boss_solvers.storm_timers", whileShown("Tick Timers/Storm Tick Hud", "Tick Timers/Storm PY Hud")))
        add(Rule("Tick Timers", "floor_boss_solvers.storm_pad_timer", whileShown("Tick Timers/Storm Pad Hud", "Tick Timers/Storm Lightning Hud")))
        add(Rule("Tick Timers", "floor_boss_solvers.necron_timer"))

        addAll(module("Blessing Display", "blessings_hud", listOf(
            entry("Power Color", "blessings_hud.power_color", color),
            entry("Time Color", "blessings_hud.time_color", color),
            entry("Stone Color", "blessings_hud.stone_color", color),
            entry("Life Color", "blessings_hud.life_color", color),
            entry("Wisdom Color", "blessings_hud.wisdom_color", color),
        )))
        add(Rule("Blessing Display", "blessings_hud.shown", { _, src, _ ->
            listOf("Power", "Wisdom", "Life", "Stone", "Time").filter { b ->
                src["blessing display/${b.lowercase(Locale.ROOT)} blessing"] == true
            }
        }))
        addAll(module("Blood Camp", "blood_camp", listOf(
            entry(listOf("Move alert", "Kill Title"), "blood_camp.watcher_alert"),
            entry("Blood Camp Assist", "blood_camp.blood_landing"),
            entry("Position Color", "blood_camp.blood_landing_color", color),
        )))
        add(Rule("Blood Camp/Move HUD", "blood_camp.watcher_timer", { v, src, _ ->
            val enabled = asMap(v)?.get("enabled")
            if (enabled is Boolean) enabled && src["blood camp/move prediction"] != false else SKIP
        }))
        add(Rule("Breaker Display", "item_cooldowns", Converters.ifTrue(true)))
        add(Rule("Breaker Display", "item_cooldowns.breaker_charges"))
        addAll(module("Croesus", "chest_profit", listOf(
            entry("Highlight State", "chest_profit.croesus_run_states"),
            entry("Highlight Profitable", "chest_profit.croesus_profit"),
            entry("Include Essence", "chest_profit.count_essence"),
        )))
        addAll(module("Door Highlight", listOf("dungeon_highlights", "dungeon_highlights.highlights[Wither and Blood Doors]", "dungeon_highlights.highlights[Dropped Keys]"), listOf(
            entry("Door Highlight Color", "dungeon_highlights.locked_door_color", color),
            entry("Openable Door Color", "dungeon_highlights.openable_door_color", color),
            entry("Announce Key Spawn", "dungeon_highlights.key_toast"),
            entry("Wither Color", "dungeon_highlights.key_color", color),
            entry("Blood Color", "dungeon_highlights.blood_key_color", color),
        )))
        addAll(module("Key Highlight", listOf("dungeon_highlights", "dungeon_highlights.highlights[Dropped Keys]"), listOf(
            entry("Announce Key Spawn", "dungeon_highlights.key_toast"),
            entry("Wither Color", "dungeon_highlights.key_color", color),
            entry("Blood Color", "dungeon_highlights.blood_key_color", color),
        )))
        addAll(module("Dungeon Queue", emptyList(), listOf(
            entry("Auto Requeue", "auto_requeue"),
            entry("Requeue Delay", "auto_requeue.delay_sec", Converters.num),
            entry("Disable on leave/kick", "auto_requeue.abort_on_leave"),
        )))
        add(Rule("Dungeon Queue", "dungeon_timer_huds.requeue_cooldown", { v, src, context ->
            val shown = odinHudEnabled(src["dungeon queue/warp cooldown"], src, context) == true
            if (v == true && shown && src["dungeon queue/announce kick"] != true) true else SKIP
        }))
        add(Rule("Dungeon Queue/Warp Cooldown", "dungeon_timer_huds", Converters.whenOn(odinHudEnabled, true), listOf("Dungeon Queue")))
        add(Rule("Spring Boots", "dungeon_timer_huds", Converters.whenOn(whileShown("Spring Boots/Spring Boots"), true)))
        add(Rule("Spring Boots", "dungeon_timer_huds.spring_boots", whileShown("Spring Boots/Spring Boots")))
        addAll(module("Highlight", listOf("dungeon_highlights"), listOf(
            entry("Highlight Starred Mobs", "dungeon_highlights.highlights[Starred Mobs and Fels]"),
            entry("Highlight color", "dungeon_highlights.starred_color", color),
            entry("Render Style", "dungeon_highlights.filled", filledStyle).copy(carriesOff = true),
            entry("Hide non-starred names", "dungeon_cleanup.hide_non_star_nametags"),
            entry("Teammate Class Glow", "dungeon_teammates.class_boxes"),
        )))
        add(Rule("Highlight/Hide non-starred names", "dungeon_cleanup", whenPaths = listOf("Highlight")))
        add(Rule("Highlight/Teammate Class Glow", "dungeon_teammates", whenPaths = listOf("Highlight")))
        addAll(module("Invincibility Timer", "invincibility_hud", listOf(
            entry("Invincibility Alert", "invincibility_hud.proc_alert"),
            entry("Announce Invincibility", "invincibility_hud.announce_proc_in_party"),
            entry("Only In Dungeons", "invincibility_hud.dungeons_only"),
            entry("Show In Boss", "invincibility_hud.boss_only"),
            entry("Show", "invincibility_hud.hide_when_idle", choice(mapOf("Always" to false, "Any" to true, "When Active" to true, "On Cooldown" to true)))
                .copy(carriesOff = true),
        )))
        add(Rule("Invincibility Timer", "invincibility_hud.shown_items", { _, src, _ ->
            listOf("show bonzo mask" to "bonzo mask", "show spirit mask" to "spirit mask", "show phoenix pet" to "phoenix pet")
                .filter { (k, _) -> src["invincibility timer/$k"] != false }
                .map { it.second }
        }))
        addAll(module("Leap Menu", "spirit_leap", listOf(
            entry("Leap Announce", "spirit_leap.party_chat"),
            entry("Sorting", "spirit_leap.sort", choice(mapOf(
                "Odin" to "class", "Odin Sorting" to "class",
                "Class" to "class", "A-Z Class" to "class",
                "Name" to "alphabetical", "A-Z Name" to "alphabetical",
                "Custom" to "custom", "Custom sorting" to "custom",
                "None" to "menu order", "No Sorting" to "menu order",
            ))),
            entry("Top Left", "spirit_leap.slot_1", leapCornerKey),
            entry("Top Right", "spirit_leap.slot_2", leapCornerKey),
            entry("Bottom Left", "spirit_leap.slot_3", leapCornerKey),
            entry("Bottom Right", "spirit_leap.slot_4", leapCornerKey),
            entry("Archer", "spirit_leap.class_archer", leapClassKey),
            entry("Berserker", "spirit_leap.class_berserk", leapClassKey),
            entry("Healer", "spirit_leap.class_healer", leapClassKey),
            entry("Mage", "spirit_leap.class_mage", leapClassKey),
            entry("Tank", "spirit_leap.class_tank", leapClassKey),
            entry("Render Scale", "spirit_leap.menu_scale", Converters.num),
        )))
        add(Rule("Leap Menu", "spirit_leap.map_leap", Converters.ifTrue(false), merge = RuleMerge.COMBINE))
        addAll(module("Mage Beam", "mage_beam", listOf(
            entry("Duration", "mage_beam.duration_ms", Converters.scale(50.0)),
            entry("Color", "mage_beam.beam_color", color),
            entry("Hide Particles", "mage_beam.cancel_beam"),
        )))
        addAll(module("Map Info", "dungeon_score", listOf(
            entry(listOf("300 Score Alert", "300 Score Title"), "dungeon_score.alert_s_plus"),
            entry(listOf("300 Score Alert", "Print Score Time"), "dungeon_score.alert_time"),
            entry("Disable in boss", "dungeon_score.hide_in_boss"),
            entry("Remaining Secrets", "dungeon_score.needed_style", neededSecretsStyle),
            entry("Remaining Secrets", "dungeon_score.show_needed", neededSecretsShown),
        )))
        add(Rule("Map Info", "dungeon_score.alert_s", Converters.ifTrue(false), merge = RuleMerge.COMBINE))
        addAll(module("Mimic", "mimic_detector", listOf(
            entry(listOf("Send Mimic Message", "Toggle Mimic Message"), "mimic_detector.party_chat"),
            entry("Send Prince Message", "mimic_detector.party_chat", announcesKills),
            entry("Mimic Message", "mimic_detector.mimic_text", Converters.text),
            entry("Prince Message", "mimic_detector.prince_text", Converters.text),
            entry("Send Bat Message", "mimic_detector.bat_alerts"),
            entry("Mark Trapped Chests", "mimic_detector.trapped_chests"),
        )))
        addAll(module("Better Party Finder", emptyList(), listOf(
            entry("Stats display", "party_finder", Converters.ifTrue(true)),
            entry("Stats display", "party_finder.join_stats", whileOn("Better Party Finder")),
        )))
        addAll(module("Room Clear", listOf("room_info", "room_info.room_cleared_alert")))
        add(Rule("Map Info/Room Secrets", "room_info", Converters.whenOn(odinHudEnabled, true), listOf("Map Info")))
        add(Rule("Secrets Counter", "run_summary", Converters.ifTrue(true)))
        add(Rule("Secrets Counter", "run_summary.player_secrets", Converters.ifTrue(true)))
        add(Rule("Secrets Counter", "run_summary.parts", Converters.ifTrue(listOf("Secrets per Player")), merge = RuleMerge.COMBINE))
        addAll(module("Secret Clicked", "secret_clicks", listOf(
            entry("Secret Boxes", "secret_clicks.secret_boxes"),
            entry(listOf("Box color", "Color"), "secret_clicks.secret_box_color", color),
            entry("Locked Color", "secret_clicks.locked_box_color", color),
            entry("Time To Stay", "secret_clicks.secret_box_seconds", Converters.num),
            entry("Secret Chime", "secret_clicks.secret_chime"),
            entry("Chime Sound Pitch", "secret_clicks.secret_pitch", { v, src, context ->
                if (src["secret clicked/chime sound"] in orbPickupSounds) Converters.num(v, src, context) else SKIP
            }),
            entry("Close Chest On Input", "secret_clicks.any_key_closes_chest"),
        )))
        addAll(module("Dungeon Waypoints", "dungeon_waypoints", listOf(
            entry("Filled", "dungeon_waypoints.filled"),
            entry("None Color", "dungeon_waypoints.none_color", color),
            entry("Normal Color", "dungeon_waypoints.normal_color", color),
            entry("Secret Color", "dungeon_waypoints.secret_color", color),
            entry("Etherwarp Color", "dungeon_waypoints.etherwarp_color", color),
            entry("Cycle Waypoint", "dungeon_waypoints.cycle_key", key),
            entry("Waypoint Type", "dungeon_waypoints.type", choice(mapOf("None" to "None", "Normal" to "Normal", "Secret" to "Secret", "Etherwarp" to "Etherwarp"))),
            entry("Title Scale", "dungeon_waypoints.label_scale", Converters.num),
            entry("Render Title", "dungeon_waypoints.labels"),
        )))
        addAll(module("Dungeon Map", "dungeon_map", listOf(
            entry("Disable in Boss", "dungeon_map.hide_in_boss"),
            entry("Room Text", "dungeon_map.room_text", choice(mapOf("Both" to "name and secrets", "Room Name" to "name", "Room Secrets" to "secrets"))),
            entry("Text Scaling", "dungeon_map.room_text_scale", timesDefault(0.45)),
            entry("Player Names Scaling", "dungeon_map.name_scale", timesDefault(0.75)),
            entry("Player Head Scale", "dungeon_map.marker_scale", Converters.num),
            entry("Background Color", "dungeon_map.background_color", color),
            entry("Background Outline", "dungeon_map.border_color", color),
            entry("Background Outline", "dungeon_map.show_border", drawsColor).copy(carriesOff = true),
            entry("Normal Room", "dungeon_map.normal_color", color),
            entry("Puzzle Room", "dungeon_map.puzzle_color", color),
            entry("Trap Room", "dungeon_map.trap_color", color),
            entry("Blood Room", "dungeon_map.blood_color", color),
            entry("Entrance Room", "dungeon_map.entrance_color", color),
            entry("Fairy Room", "dungeon_map.fairy_color", color),
            entry("Champion Room", "dungeon_map.yellow_color", color),
            entry("Unknown Room", "dungeon_map.unexplored_color", color),
            entry("Normal Door", "dungeon_map.normal_door_color", color),
            entry("Wither Door", "dungeon_map.wither_door_color", color),
            entry("Blood Door", "dungeon_map.blood_door_color", color),
            entry("Unknown Door", "dungeon_map.unopened_door_color", color),
        )))
        add(Rule("Splits", "run_timer", dungeonSplitsShown))
        add(Rule("Splits", "run_timer.lines", Converters.whenOn(dungeonSplitsShown, listOf("Splits")), merge = RuleMerge.COMBINE))
        add(Rule("Splits", "kuudra_splits", splitsShown("Dungeons Only")))
        for (from in listOf("Splits", "Splits/Send Splits")) {
            add(Rule(from, "run_summary", whenSplitsSent(true)))
            add(Rule(from, "run_summary.parts", whenSplitsSent(listOf("Run Time")), merge = RuleMerge.COMBINE))
        }
        addAll(module("Ragnarock", "ragnarock", listOf(
            entry("Cast alert", "item_cooldowns.ragnarock_timer", whileOn("Ragnarock")),
            entry("Cancel alert", "ragnarock.ragnarock_cancel_alert"),
            entry("Strength gained", "ragnarock.ragnarock_popup"),
        )))

        addAll(module("Kuudra Info", emptyList(), listOf(
            entry("Highlight Kuudra", "kuudra_hitbox"),
            entry("Kuudra Color", "kuudra_hitbox.kuudra_color", color),
        )))
        addAll(module("Fresh Tools", listOf("kuudra_splits", "kuudra_splits.fresh_timer"), listOf(
            entry("Notify Fresh", "kuudra_splits.announce_fresh", whileOn("Fresh Tools")),
        )))
        addAll(module("Pearl Waypoints", "kuudra_pearls", listOf(
            entry("Preset Waypoints", "kuudra_pearls.pearl_waypoints", whileOn("Pearl Waypoints")),
            entry("Dynamic Waypoints", "kuudra_pearls.dynamic_pearls"),
            entry("Hide Far Waypoints", "kuudra_pearls.hide_far_pearls"),
        )))
        addAll(module("Pre-Spot Alert", emptyList(), listOf(
            entry("Show Crate Priority", "kuudra_pearls"),
            entry("Show Crate Priority", "kuudra_pearls.crate_priority", whileOn("Pre-Spot Alert")),
        )))
        addAll(module("Supply Helper", listOf("kuudra_waypoints"), listOf(
            entry(
                listOf("Supplies Waypoints", "Supply Drop Waypoints"),
                "kuudra_waypoints.supply_waypoints",
                whileAnyOn("Supply Helper", "Supplies Waypoints", "Supply Drop Waypoints"),
            ),
            entry("Supply Waypoint Color", "kuudra_waypoints.supply_color", color),
            entry("Send Supply Time", "kuudra_splits"),
            entry("Send Supply Time", "kuudra_splits.supply_times", whileOn("Supply Helper")),
        )))
        addAll(module("Build Helper", emptyList(), listOf(
            entry("Unfinished Waypoints", "kuudra_waypoints"),
            entry("Unfinished Waypoints", "kuudra_waypoints.build_piles", whileOn("Build Helper")),
        )))
        addAll(module("Vesuvius", listOf("kuudra_profit", "kuudra_profit.vesuvius_solver"), listOf(
            entry("Kuudra Pet Bonus", "kuudra_profit.kuudra_pet_bonus", Converters.num),
            entry("Lava Leech Bonus", "kuudra_profit.lava_leech_bonus", Converters.num),
        )))
        addAll(module("Kuudra Tracker", "kuudra_tracker"))

        addAll(module("Etherwarp", "teleport_overlay", listOf(
            entry("Show Guess", "teleport_overlay.transmission", Converters.ifTrue(SKIP, "none")),
            entry(listOf("Success Color", "Color"), "teleport_overlay.color", color),
            entry("Fail Color", "teleport_overlay.fail_color", color),
            entry(listOf("Box Style", "Render Style"), "teleport_overlay.box_style", choice(mapOf("Filled" to "Filled", "Outline" to "Outline", "Filled Outline" to "Both"))),
            entry("Show when failed", "teleport_overlay.hide_invalid", Converters.not),
            entry("Full Block", "teleport_overlay.use_block_shape", Converters.not),
            entry("Custom Sounds", "teleport_overlay.custom_sound"),
            entry("Etherwarp Sound", "teleport_overlay.sound_id", soundId),
            entry("Etherwarp Sound Pitch", "teleport_overlay.sound_pitch", Converters.num),
            entry("Etherwarp Sound Volume", "teleport_overlay.sound_volume", Converters.num),
        )))
        addAll(module("Gyro Wand", listOf("gyrokinetic_wand", "gyrokinetic_wand.gyro_preview"), listOf(
            entry("Color", "gyrokinetic_wand.gyro_ready_color", color),
            entry("Show Cooldown", "item_cooldowns.gyro_timer", whileOn("Gyro Wand")),
            entry("Cooldown Color", "gyrokinetic_wand.gyro_cooldown_color", color),
        )))
        addAll(module("Performance HUD", "system_info_hud", listOf(
            entry("Show FPS", "system_info_hud.show_fps"),
            entry("Show TPS", "system_info_hud.show_tps"),
            entry("Show Ping", "system_info_hud.show_ping"),
        )))
        for (row in listOf("show_coords", "show_facing")) {
            add(Rule("Performance HUD", "system_info_hud.$row", Converters.ifTrue(false), merge = RuleMerge.COMBINE))
        }
        addAll(module("Render Optimizer", "no_render", listOf(
            entry("Hide Falling Blocks", "no_render.world[Falling Blocks]"),
            entry("Hide Lightning", "no_render.world[Lightning]"),
            entry("Hide Experience Orbs", "no_render.world[Exp Orbs]"),
            entry(listOf("Hide Death Animation", "Hide Dying Mobs"), "no_render.world[Dying Mobs]"),
            entry("Hide Explosion Particles", "no_render.particles[Explosions]"),
            entry("Hide Fire Overlay", "no_render.overlays[Fire]"),
        )))
        addAll(module("Temporary Waypoints", "waypoints", listOf(
            entry(listOf("From Party Chat", "From All Chat"), "waypoints.read_chat", whileAnyOn("Temporary Waypoints", "From Party Chat", "From All Chat")),
        )))
        add(Rule("Temporary Waypoints/From Party Chat", "waypoints.chat_channels", pick(listOf(
            "temporary waypoints/from party chat" to "Party",
            "temporary waypoints/from all chat" to "All Chat",
        ))))
        add(Rule("Waypoints", "waypoints", { v, src, _ ->
            if (v is Boolean && src.containsKey("waypoints/from party chat")) v else SKIP
        }))
        add(Rule("Waypoints/From Party Chat", "waypoints.read_chat"))
        add(Rule("Camera", "client_tweaks", Converters.ifTrue(true)))
        add(Rule("Camera", "client_tweaks.camera", merge = RuleMerge.COMBINE))
        add(Rule("Camera", "client_tweaks.skip_front_camera"))
        addAll(module("Click GUI", emptyList(), listOf(entry("Color", "gsm_settings.accent_color", color))))

        for ((setting, target) in listOf("Coords (coords)" to "coordinates", "Ping" to "ping", "FPS" to "fps", "DT" to "downtime")) {
            add(Rule("Chat Commands/$setting", "party_commands", Converters.whenOn(partyCommandOn, true)))
            add(Rule("Chat Commands/$setting", "party_commands.$target", partyCommandOn))
        }
        add(Rule("Command Keybinds", "command_hotkeys", Converters.ifTrue(true)))
        addAll(module("No Cursor Reset", listOf("input_tweaks", "input_tweaks.save_cursor"), listOf(
            entry("Unhook Timeout", "input_tweaks.cursor_window", Converters.num),
        )))
        addAll(module(listOf("Wardrobe Keybinds", "Loadout Keybinds"), listOf("wardrobe_keybinds")))
        addAll(module("Wardrobe Keybinds", emptyList(), buildList {
            add(entry("Next Page", "wardrobe_keybinds.next_page", wardrobeKey("Next Page")))
            add(entry("Previous Page", "wardrobe_keybinds.previous_page", wardrobeKey("Previous Page")))
            add(entry("Disable Unequip", "wardrobe_keybinds.prevent_unequip"))
            for (slot in 1..9) add(entry("Wardrobe $slot", "wardrobe_keybinds.equip_$slot", wardrobeKey("Loadout $slot")))
        }))
        addAll(module("Loadout Keybinds", emptyList(), (10..12).map { slot -> entry("Loadout $slot", "wardrobe_keybinds.equip_$slot", key) }))
        addAll(module("Quiver Display", "quiver_hud"))
        addAll(module("Slot Binds", "slot_binding", listOf(
            entry("Bind set key", "slot_binding.bind_key", key),
            entry(listOf("Bind Color", "Line Color"), "slot_binding.bound_color", color),
        )))
        addAll(STATUS_BAR_SECTIONS.rules("Player Display", listOf("bars[Stats Text]", "hide[Action Bar Stats]")))
        add(Rule("Player Display/Hide Food", "status_bars.hide[Hunger]", Converters.ifTrue(true), listOf("Player Display"), RuleMerge.COMBINE))

        addAll(hud("Dungeon Map", "Dungeon Map", "dungeon_map.map_hud"))
        addAll(hud("Map Info", "Full Hud", "dungeon_score.position", "dungeon_score.show_hud"))
        addAll(hud("Map Info", "Room Secrets", "room_info.room_info_hud", "room_info.room_info"))
        addAll(hud("Puzzle HUD", listOf("Puzzle HUD", "Puzzle HUD Position"), "puzzle_timers.puzzle_hud"))
        addAll(hud("Puzzle Solvers", "Quiz Timer Hud", "dungeon_puzzles.quiz_timer_hud", "dungeon_puzzles.quiz_timer", carriesOff = true))
        addAll(hud("Splits", "Splits Display HUD", "run_timer.hud"))
        addAll(hud("Splits", "Splits Display HUD", "kuudra_splits.splits_position", "kuudra_splits.show_hud", carriesOff = true))
        addAll(hud("Blessing Display", "Blessing Display", "blessings_hud.hud"))
        addAll(hud("Blood Camp", "Move HUD", "blood_camp.watcher_hud"))
        addAll(hud("Breaker Display", "Breaker Display", "item_cooldowns.hud"))
        addAll(hud("Invincibility Timer", "Invincibility Timer", "invincibility_hud.hud", "invincibility_hud.show_hud", carriesOff = true))
        addAll(hud("Quiver Display", "Quiver HUD", "quiver_hud.hud"))
        addAll(hud("King Relic", "Relic Hud", "king_relics.relic_hud"))
        addAll(hud("Wither Dragons", "Dragon Timer HUD", "m7_dragons.dragon_hud", "m7_dragons.show_hud", carriesOff = true))
        addAll(hud("Spring Boots", "Spring Boots", "dungeon_timer_huds.spring_hud", "dungeon_timer_huds.spring_boots"))
        addAll(hud("Dungeon Queue", "Warp Cooldown", "dungeon_timer_huds.requeue_hud", "dungeon_timer_huds.requeue_cooldown"))
        addAll(hud("Dungeon Waypoints", "Editor HUD", "dungeon_waypoints.edit_hud"))
        addAll(hud("Performance HUD", "Performance HUD", "system_info_hud.system_hud"))
        addAll(hud("Player Display", "EHP HUD", "status_bars.effective_health"))
        add(Rule("Player Display/EHP HUD", "status_bars.bars[Effective Health]", odinHudEnabled, listOf("Player Display"), RuleMerge.COMBINE))
        addAll(hud("Melody Message", "Progress GUI", "terminal_times.melody_hud", "terminal_times.show_melody_hud"))
        addAll(hud(
            listOf("Terminals Status", "Inactive Waypoints"), listOf("Term Info"),
            "terminal_progress.terminal_progress", "terminal_progress.show_hud", carriesOff = true,
        ))
        addAll(hud("Tick Timers", "Fire Freeze Hud", "professor_helper.fire_freeze_hud", "professor_helper"))
    }

    override val rules: List<Rule> = rawRules.map { rule ->
        rule.copy(
            from = rule.from.lowercase(Locale.ROOT),
            whenPaths = rule.whenPaths.map { it.lowercase(Locale.ROOT) },
        )
    }

    private val commandKeybinds = listOf(
        "pets" to "pets", "storage" to "storage", "wardrobe" to "wardrobe", "armor wardrobe" to "armor",
        "equipment" to "equipment", "equip wardrobe" to "equipment", "loadouts" to "loadout", "stats" to "stats",
        "dungeon hub" to "warp dungeon_hub", "potion bag" to "potionbag",
    )

    override fun portable(values: SourceValues, context: ConversionContext): PortableData {
        if (values["command keybinds"] != true) return PortableData()
        val hotkeys = mutableListOf<PortableHotkey>()
        for ((setting, command) in commandKeybinds) {
            val bound = key(values["command keybinds/$setting"], values, context)
            if (bound is String && bound != "key.keyboard.unknown") hotkeys += PortableHotkey(bound, command)
        }
        return PortableData(hotkeys = hotkeys)
    }

    private fun flatten(modules: List<Map<String, Any?>>): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        for (m in modules) {
            val rawName = m["name"] as? String ?: continue
            val name = rawName.lowercase(Locale.ROOT)
            out[name] = m["enabled"] == true
            val settings = asMap(m["settings"]).orEmpty()
            for ((k, v) in settings) out["$name/${k.lowercase(Locale.ROOT)}"] = v
        }
        return out
    }

    override fun read(file: SourceFile, registry: FeatureRegistry): Reading? {
        val list = asList(file.json) ?: return null
        if (list.isEmpty()) return null
        val modules = mutableListOf<Map<String, Any?>>()
        for (item in list) {
            val obj = asMap(item) ?: return null
            if ("name" !in obj || "enabled" !in obj) return null
            modules += obj
        }
        return Reading(flatten(modules))
    }
}
