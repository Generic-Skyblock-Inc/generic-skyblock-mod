package dev.gsm.features.general.configimport.sources

import dev.gsm.core.config.ColorSetting
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.SliderSetting
import dev.gsm.core.feature.FeatureRegistry
import dev.gsm.features.general.configimport.ConfigSource
import dev.gsm.features.general.configimport.ConversionContext
import dev.gsm.features.general.configimport.Convert
import dev.gsm.features.general.configimport.Converters
import dev.gsm.features.general.configimport.HudHelper
import dev.gsm.features.general.configimport.PortableData
import dev.gsm.features.general.configimport.PortableShortcut
import dev.gsm.features.general.configimport.Reading
import dev.gsm.features.general.configimport.Rule
import dev.gsm.features.general.configimport.RuleMerge
import dev.gsm.features.general.configimport.SKIP
import dev.gsm.features.general.configimport.STATUS_BAR_SECTIONS
import dev.gsm.features.general.configimport.SYSTEM_INFO_SECTIONS
import dev.gsm.features.general.configimport.SectionSwitches
import dev.gsm.features.general.configimport.SourceFile
import dev.gsm.features.general.configimport.SourceId
import dev.gsm.features.general.configimport.SourceValues
import dev.gsm.features.general.configimport.UploadedFile
import dev.gsm.features.general.configimport.argb
import dev.gsm.features.general.configimport.asList
import dev.gsm.features.general.configimport.asMap
import dev.gsm.features.general.configimport.exactInt
import dev.gsm.features.general.configimport.fileName
import dev.gsm.features.general.configimport.finiteNumber
import dev.gsm.features.general.configimport.gsmSetting
import dev.gsm.features.general.configimport.int32
import dev.gsm.features.general.configimport.keyName
import dev.gsm.features.general.configimport.mouseName
import dev.gsm.features.general.configimport.ownerSwitchPaths
import dev.gsm.features.general.configimport.parseLenient
import dev.gsm.features.general.configimport.round2
import dev.gsm.features.general.configimport.wholeNumber
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

internal object NoammSource : ConfigSource {
    override val id = SourceId.NOAMM

    private const val DORMANT = "off:"
    private const val ALWAYS_ON_IN_GSM = "class colors"
    private const val HUD = "hud/"
    private const val SHORTCUT = "shortcut/"
    private const val SHORTCUT_FILE = "commandshortcuts.json"
    private const val SOUND_FILE = "noammaddons_sounds.json"
    private const val DEFAULT_PROFILE = "default"
    private const val SOUND_VOLUMES = "sound manager/volumes"

    private fun lower(text: String) = text.lowercase(Locale.ROOT)
    private fun settingPath(module: String, setting: String) = lower("$module/$setting")

    private fun settingOf(src: SourceValues, module: String, setting: String): Any? {
        val path = settingPath(module, setting)
        return if (src.containsKey(path)) src[path] else src[DORMANT + path]
    }

    private data class ModuleEntry(val name: String, val enabled: Boolean, val settings: List<Pair<String, Any?>>)

    private fun settingsOf(raw: Any?): List<Pair<String, Any?>>? {
        val obj = asMap(raw)
        if (obj != null) return obj.entries.map { it.key to it.value }
        val list = asList(raw) ?: return null
        val settings = mutableListOf<Pair<String, Any?>>()
        for (item in list) {
            val map = asMap(item) ?: return null
            val first = map.entries.firstOrNull()
            if (first != null) settings += first.key to first.value
        }
        return settings
    }

    private data class ConfigFile(val modules: List<ModuleEntry>, val hudElements: Any?)

    private fun configOf(json: Any?): ConfigFile? {
        val obj = asMap(json) ?: return null
        val config = asList(obj["config"]) ?: return null
        if (config.isEmpty()) return null
        val modules = mutableListOf<ModuleEntry>()
        for (raw in config) {
            val entry = asMap(raw) ?: return null
            val name = entry["name"] as? String ?: return null
            val enabled = entry["enabled"] as? Boolean ?: return null
            val settings = settingsOf(entry["configSettings"]) ?: return null
            modules += ModuleEntry(name, enabled, settings)
        }
        return ConfigFile(modules, obj["hud"])
    }

    private fun isChecklist(value: Any?): Boolean {
        val map = asMap(value) ?: return false
        return map.isNotEmpty() && map.values.all { it is Boolean }
    }

    private fun configValues(config: ConfigFile): Map<String, Any?> {
        val values = LinkedHashMap<String, Any?>()
        for (module in config.modules) {
            val name = lower(module.name)
            values[name] = module.enabled
            val prefix = if (module.enabled) "" else DORMANT
            for ((key, value) in module.settings) {
                val path = "$prefix$name/${lower(key)}"
                if (isChecklist(value)) {
                    for ((label, on) in asMap(value)!!) values["$path/${lower(label)}"] = on
                } else {
                    values[path] = value
                }
            }
        }
        val hudList = asList(config.hudElements)
        if (hudList != null) {
            for (element in hudList) {
                val map = asMap(element) ?: continue
                val name = map["name"] as? String ?: continue
                values[HUD + lower(name)] = map
            }
        }
        return values
    }

    private fun shortcutValues(file: SourceFile): Map<String, Any?>? {
        if (fileName(file.path) != SHORTCUT_FILE) return null
        val obj = asMap(file.json) ?: return null
        if (!obj.values.all { it is String }) return null
        return obj.entries.associate { (name, command) -> (SHORTCUT + name) to command }
    }

    private fun soundVolumeValues(file: SourceFile): Map<String, Any?>? {
        if (fileName(file.path) != SOUND_FILE) return null
        val volumes = asMap(file.json) ?: return null
        if (!volumes.values.all { finiteNumber(it) != null }) return null
        return mapOf(SOUND_VOLUMES to volumes)
    }

    override fun read(file: SourceFile, registry: FeatureRegistry): Reading? {
        val shortcuts = shortcutValues(file)
        if (shortcuts != null) return Reading(shortcuts)
        val soundVolumes = soundVolumeValues(file)
        if (soundVolumes != null) return Reading(soundVolumes)
        val config = configOf(file.json) ?: return null
        return Reading(configValues(config))
    }

    private data class Entry(
        val settings: List<String>,
        val to: String,
        val convert: Convert? = null,
        val carriesOff: Boolean = false,
    )
    private enum class Scope { OWN, SHARED }

    private fun entry(setting: String, to: String, convert: Convert? = null) = Entry(listOf(setting), to, convert)
    private fun entry(settings: List<String>, to: String, convert: Convert? = null) = Entry(settings, to, convert)

    private val offWithModule: Convert = { v, _, _ -> if (v == false) false else SKIP }

    private fun joined(from: String, to: String, convert: Convert? = null, whenPaths: List<String> = emptyList()): Rule =
        Rule(from, to, convert, whenPaths, RuleMerge.COMBINE)

    private fun offWhileDormant(convert: Convert?): Convert = { v, src, context ->
        val value = if (convert != null) convert(v, src, context) else v
        if (value is Boolean) false else value
    }

    private fun module(
        names: List<String>,
        targets: List<String>,
        entries: List<Entry> = emptyList(),
        scope: Scope = Scope.OWN,
    ): List<Rule> {
        val out = mutableListOf<Rule>()
        for (name in names) {
            for (to in targets) out += Rule(name, to)
            val fedFeatures = HashSet<String>()
            for ((settings, to, convert, carriesOff) in entries) {
                for (setting in settings) {
                    val from = "$name/$setting"
                    if ('.' in to) {
                        out += Rule(from, to, convert, carriesOff = carriesOff)
                        out += Rule(DORMANT + from, to, if (scope == Scope.SHARED) offWhileDormant(convert) else convert)
                        continue
                    }
                    if (fedFeatures.add(to)) {
                        out += Rule(name, to, offWithModule)
                    }
                    out += Rule(from, to, convert, listOf(name))
                }
            }
        }
        return out
    }

    private fun module(name: String, target: String, entries: List<Entry> = emptyList(), scope: Scope = Scope.OWN) =
        module(listOf(name), listOf(target), entries, scope)

    private fun module(name: String, targets: List<String>, entries: List<Entry> = emptyList(), scope: Scope = Scope.OWN) =
        module(listOf(name), targets, entries, scope)

    private fun module(names: List<String>, target: String, entries: List<Entry> = emptyList(), scope: Scope = Scope.OWN) =
        module(names, listOf(target), entries, scope)

    private fun turnsOn(from: String, to: String): Rule = Rule(from, to, Converters.ifTrue(true))

    private fun whileAnyOn(module: String, settings: List<String>): Convert = { v, src, _ ->
        if (v == true && settings.any { settingOf(src, module, it) == true }) true else SKIP
    }

    private fun replacedWhile(module: String, settings: List<String>, to: String): Rule =
        Rule(module, to, whileAnyOn(module, settings))

    private val sdlKeyRuns = listOf(
        Triple(4, 29, 65),
        Triple(30, 38, 49),
        Triple(58, 69, 290),
        Triple(104, 115, 302),
        Triple(89, 97, 321),
    )

    private val sdlKeys = mapOf(
        39 to 48, 44 to 32, 52 to 39, 54 to 44, 45 to 45, 55 to 46, 56 to 47, 51 to 59, 46 to 61, 47 to 91, 49 to 92, 48 to 93, 53 to 96,
        41 to 256, 40 to 257, 43 to 258, 42 to 259, 73 to 260, 76 to 261, 79 to 262, 80 to 263, 81 to 264, 82 to 265, 75 to 266, 78 to 267,
        74 to 268, 77 to 269, 57 to 280, 71 to 281, 83 to 282, 70 to 283, 72 to 284, 98 to 320, 99 to 330, 84 to 331, 85 to 332, 86 to 333,
        87 to 334, 88 to 335, 103 to 336, 225 to 340, 224 to 341, 226 to 342, 227 to 343, 229 to 344, 228 to 345, 230 to 346, 231 to 347, 118 to 348,
    )

    private fun glfwKeyFromSdl(scancode: Int): Int? {
        for ((firstSdl, lastSdl, firstGlfw) in sdlKeyRuns) {
            if (scancode in firstSdl..lastSdl) return firstGlfw + scancode - firstSdl
        }
        return sdlKeys[scancode]
    }

    private fun glfwButtonFromSdl(button: Int): Int? = when {
        button == 1 -> 0
        button == 2 -> 2
        button == 3 -> 1
        button in 4..8 -> button - 1
        else -> null
    }

    private val noammKey: Convert = { v, _, _ ->
        val obj = asMap(v)
        val rawNum = obj?.let { wholeNumber(it["key"]) }
        if (obj == null || rawNum == null) {
            SKIP
        } else {
            val sdl = obj["inputSystem"] == "SDL"
            if (if (sdl) rawNum == 0.0 else rawNum < 0.0) {
                ""
            } else {
                val rawKey = exactInt(rawNum)
                if (rawKey == null) {
                    SKIP
                } else if (obj["isMouse"] == true) {
                    val button = if (sdl) glfwButtonFromSdl(rawKey) else rawKey
                    button?.let(::mouseName) ?: SKIP
                } else {
                    val key = if (sdl) glfwKeyFromSdl(rawKey) else rawKey
                    if (key == null || key == 0) SKIP else keyName(key) ?: SKIP
                }
            }
        }
    }

    private val codeColors = mapOf(
        "0" to 0x000000, "1" to 0x0000aa, "2" to 0x00aa00, "3" to 0x00aaaa, "4" to 0xaa0000, "5" to 0xaa00aa, "6" to 0xffaa00, "7" to 0xaaaaaa,
        "8" to 0x555555, "9" to 0x5555ff, "a" to 0x55ff55, "b" to 0x55ffff, "c" to 0xff5555, "d" to 0xff55ff, "e" to 0xffff55, "f" to 0xffffff,
    )

    private val codeColor: Convert = { v, _, _ ->
        val rgb = (v as? String)?.let { codeColors[lower(it)] }
        if (rgb == null) SKIP else (0xFF000000.toInt() or rgb)
    }

    private val color = Converters.intColor
    private fun alphaOf(argbColor: Int) = (argbColor ushr 24) and 0xFF
    private fun alphaShare(scale: Double): Convert = { v, _, _ ->
        int32(v)?.let { (alphaOf(it) / 255.0) * scale } ?: SKIP
    }

    private fun tintFor(to: String): Convert = { v, _, context ->
        val picked = int32(v)
        if (picked == null) {
            SKIP
        } else {
            val fallback = (gsmSetting(context.registry, to) as? ColorSetting)?.defaultValue
            val alpha = if (fallback != null) alphaOf(fallback) else 0xFF
            (alpha shl 24) or (picked and 0xFFFFFF)
        }
    }

    private fun tinted(setting: String, to: String) = Entry(listOf(setting), to, tintFor(to))
    private fun tinted(settings: List<String>, to: String) = Entry(settings, to, tintFor(to))

    private const val FILL_ONLY = 1

    private fun drawnColor(module: String, to: String): Entry {
        val tint = tintFor(to)
        return entry("Mode", to) { v, src, context ->
            val targetSetting = if (exactInt(v) == FILL_ONLY) "Fill Color" else "Outline Color"
            tint(settingOf(src, module, targetSetting), src, context)
        }
    }

    private fun fillOnlyColor(module: String, setting: String, to: String): Entry {
        val tint = tintFor(to)
        return entry(setting, to) { v, src, context ->
            if (exactInt(settingOf(src, module, "Mode")) == FILL_ONLY) tint(v, src, context) else SKIP
        }
    }

    private fun eitherOn(module: String, other: String): Convert = { v, src, _ ->
        if (v is Boolean) v || settingOf(src, module, other) == true else SKIP
    }

    private fun bothOn(module: String, other: String): Convert = { v, src, _ ->
        if (v is Boolean) v && settingOf(src, module, other) == true else SKIP
    }

    private val drawsColor: Convert = { v, _, _ -> int32(v)?.let { alphaOf(it) != 0 } ?: SKIP }

    private val actionBarStats = listOf("Health", "Defense", "Mana")

    private val hiddenWhileShownAsHud: Convert = { v, src, _ ->
        if (v == true && actionBarStats.any { settingOf(src, "Player HUD", "Elements/$it") == true }) true else SKIP
    }

    private val hiddenSkillXpWhileShownAsHud: Convert = { v, src, _ ->
        if (v == true && settingOf(src, "Player HUD", "Elements/Skill XP") == true) true else SKIP
    }

    private fun onlyWhen(module: String, setting: String, expected: Any, convert: Convert): Convert = { v, src, context ->
        if (settingOf(src, module, setting) == expected) convert(v, src, context) else SKIP
    }

    private fun onUnless(module: String, blocker: String, blocked: Any): Convert = { v, src, _ ->
        if (v is Boolean) {
            val actual = settingOf(src, module, blocker)
            val matches = when (blocked) {
                is Int -> exactInt(actual) == blocked
                else -> actual == blocked
            }
            v && !matches
        } else {
            SKIP
        }
    }

    private fun whenSplitsPrinted(value: Any?): Convert = { _, src, _ ->
        if (src[lower("Run Splits")] == true && settingOf(src, "Run Splits", "Print Splits") != false) value else SKIP
    }

    private fun checked(module: String, table: List<Pair<String, String>>): Convert = { _, src, _ ->
        val known = table.filter { (setting, _) -> settingOf(src, module, setting) is Boolean }
        if (known.isEmpty()) SKIP else known.filter { (setting, _) -> settingOf(src, module, setting) == true }.map { it.second }
    }

    private val colorCodeRegex = Regex("[&§][0-9a-fk-or]", RegexOption.IGNORE_CASE)
    private val plainText: Convert = { v, _, _ ->
        if (v is String) v.replace(colorCodeRegex, "").trim() else SKIP
    }

    private fun scoreChatText(titleSwitch: String, chatSwitch: String): Convert = { v, src, context ->
        val chatOnly = settingOf(src, "Score Calculator", titleSwitch) != true && settingOf(src, "Score Calculator", chatSwitch) == true
        if (chatOnly) plainText(v, src, context) else SKIP
    }

    private const val ORB_PICKUP_SOUND = "minecraft:entity.experience_orb.pickup"

    private val batKillAnnounced: Convert = { v, src, _ ->
        val gsmAnnouncesWith = listOf("Send Mimic Message", "Send Prince Message")
        if (v is Boolean) v && gsmAnnouncesWith.any { settingOf(src, "Score Calculator", it) == true } else SKIP
    }

    private val bossBarHealthShown: Convert = { v, src, _ ->
        val gsmBosses = listOf("Thorn", "F7 Withers")
        if (v is Boolean) v && gsmBosses.any { settingOf(src, "Bossbar Health", it) != false } else SKIP
    }

    private const val FULL_VOLUME_PERCENT = 100
    private const val MAX_VOLUME_PERCENT = 200
    private val soundRuleSyntax = Regex("[,=*]")

    private val soundRules: Convert = { v, _, _ ->
        val rules = asMap(v).orEmpty().entries.mapNotNull { (rawId, multiplier) ->
            val id = rawId.trim()
            val percent = finiteNumber(multiplier)?.let { (it * 100.0).roundToInt().coerceIn(0, MAX_VOLUME_PERCENT) }
            when {
                percent == null || percent == FULL_VOLUME_PERCENT || id.isEmpty() || soundRuleSyntax.containsMatchIn(id) -> null
                percent == 0 -> id
                else -> "$id=$percent"
            }
        }
        if (rules.isEmpty()) SKIP else rules.joinToString(", ")
    }

    private fun slotKey(module: String): Convert = { v, src, context ->
        if (settingOf(src, module, "Use Hotbar Binds") == true) SKIP else noammKey(v, src, context)
    }

    private const val WARDROBE_SLOTS = 9
    private const val LOADOUT_SLOTS = 12

    private fun loadoutKey(slot: Int): Convert {
        val key = slotKey("Loadout Keybinds")
        return { v, src, context ->
            val wardrobeOwnsSlot = slot <= WARDROBE_SLOTS &&
                (src[lower("Wardrobe Keybinds")] == true || src[lower("Loadout Keybinds")] != true)
            if (wardrobeOwnsSlot) SKIP else key(v, src, context)
        }
    }

    private const val TICK_MS = 50.0
    private const val PERCENT = 0.01
    private const val LEAP_SCALE_PERCENT = 0.02
    private val mapFooterItems = listOf("Score", "Secrets", "Crypts", "Deaths", "Bonuses")
    private const val DEFAULT_CHECKMARKS = 0

    private val centerCheckmarks: Convert = { v, src, _ ->
        val style = settingOf(src, "Dungeon Map", "Checkmark Style")
        if (v is Boolean && (style == null || exactInt(style) == DEFAULT_CHECKMARKS)) v else SKIP
    }

    private fun solverSwitch(position: Int) = "Enabled" + " ".repeat(position)

    private fun solverColor(solver: Int, noammDefault: Int): Convert = { v, src, context ->
        val picked = color(v, src, context)
        val solverOff = settingOf(src, "Puzzle Solvers", solverSwitch(solver)) == false
        if (solverOff || (picked is Int && (picked and 0xFFFFFF) == noammDefault)) SKIP else picked
    }

    private enum class LeapKeys { OFF, CORNERS, CLASS }
    private const val CLASS_KEYS = 1

    private fun leapKeys(src: SourceValues): LeapKeys {
        if (settingOf(src, "Leap Menu", "Leap Keybinds") != true) return LeapKeys.OFF
        return if (exactInt(settingOf(src, "Leap Menu", "Mode")) == CLASS_KEYS) LeapKeys.CLASS else LeapKeys.CORNERS
    }

    private fun leapKey(keys: LeapKeys): Convert = { v, src, context ->
        if (leapKeys(src) == keys) noammKey(v, src, context) else ""
    }

    private val customLeapOrder: Convert = { v, _, _ ->
        val order = asList(v).orEmpty().filterIsInstance<String>()
        if (order.isEmpty()) SKIP else order.joinToString(", ")
    }

    private fun melodyProgress(thirds: String, percent: String): Convert = { v, src, _ ->
        if (v is String) "$v ${if (exactInt(settingOf(src, "Melody Alert", "Progress Mode")) == 0) thirds else percent}" else SKIP
    }

    private const val REAL_TIME = 6
    private val timeOverridden = onUnless("Time Changer", "Time", REAL_TIME)
    private const val SCOREBOARD_SHADE = 15.0
    private val terminalTimeSections = SectionSwitches(
        "terminal_times", "solve_times", "section_splits", "terminal_timestamps", "show_splits_hud", "show_melody_hud",
    )
    private val infoLines = listOf("FPS Display", "Ping Display", "CPS Display", "Clock Display", "TPS Display")

    private val baseRules: List<Rule> = buildList {
        addAll(module("Puzzle Solvers", "dungeon_puzzles", listOf(
            entry(solverSwitch(0), "dungeon_puzzles.solvers[Blaze]"),
            entry("Blaze Done Message", "dungeon_puzzles.blaze_done_party"),
            entry("Blazes to Highlight", "dungeon_puzzles.blaze_count", Converters.num),
            entry("First Blaze", "dungeon_puzzles.do_now_color", solverColor(0, 0x00FF00)),
            entry("Second Blaze", "dungeon_puzzles.do_next_color", solverColor(0, 0xFFFF00)),
            entry("Other Blazes", "dungeon_puzzles.other_color", color),
            entry(solverSwitch(1), "dungeon_puzzles.solvers[Boulder]"),
            entry("Show All Moves", "dungeon_puzzles.boulder_all"),
            entry("Boulder Click color", "dungeon_puzzles.do_now_color", solverColor(1, 0xFF0000)),
            entry(solverSwitch(2), "dungeon_puzzles.solvers[Creeper Beams]"),
            entry("Render Lines", "dungeon_puzzles.lines[Beam Pairs]"),
            entry(solverSwitch(3), "dungeon_puzzles.solvers[Quiz]"),
            entry("Answer Color", "dungeon_puzzles.do_now_color", solverColor(3, 0x00FFFF)),
            entry("Quiz Timer", "dungeon_puzzles.quiz_timer"),
            entry("Block Wrong Clicks", "dungeon_puzzles.block_wrong[Quiz]"),
            entry(solverSwitch(4), "dungeon_puzzles.solvers[Teleport Maze]"),
            entry("Tracer", "dungeon_puzzles.lines[Best Pad]"),
            entry("Correct Pad Color", "dungeon_puzzles.do_now_color", solverColor(4, 0x00FF00)),
            entry("Wrong Pad Color", "dungeon_puzzles.tp_maze_visited_color", color),
            entry(solverSwitch(5), "dungeon_puzzles.solvers[Three Weirdos]"),
            entry("Correct Chest Color", "dungeon_puzzles.do_now_color", solverColor(5, 0x00FF00)),
            entry(solverSwitch(6), "dungeon_puzzles.solvers[Tic Tac Toe]"),
            entry("Prevent Miss Click", "dungeon_puzzles.block_wrong[Tic Tac Toe]"),
            entry("Highlight Color", "dungeon_puzzles.do_now_color", solverColor(6, 0x00FF00)),
            entry(solverSwitch(7), "dungeon_puzzles.solvers[Water Board]"),
            entry("Water Board Click Color", "dungeon_puzzles.do_now_color", solverColor(7, 0x00FF00)),
            entry("Next Click Color", "dungeon_puzzles.do_next_color", solverColor(7, 0xFFFF00)),
            entry(solverSwitch(8), "dungeon_puzzles.solvers[Ice Fill]"),
            entry("Ice Fill Line Color", "dungeon_puzzles.do_now_color", solverColor(8, 0x00FF00)),
            entry(solverSwitch(9), "dungeon_puzzles.solvers[Ice Path]"),
        )))
        addAll(module("Architect Draft", emptyList(), listOf(entry("Announce Draft", "puzzle_timers.draft_announce")), Scope.SHARED))
        add(turnsOn("Architect Draft/Announce Draft", "puzzle_timers"))

        addAll(module("Livid Solver", listOf("floor_boss_solvers", "floor_boss_solvers.livid_highlight"), listOf(
            entry("Hide Wrong", "floor_boss_solvers.hide_wrong_livids"),
            tinted("Highlight Color", "floor_boss_solvers.livid_color"),
            entry("Ice Spray Timer", "floor_boss_solvers.livid_ice_spray"),
            entry("Invulnerability Timer", "floor_boss_solvers.livid_ice_spray"),
        ), Scope.SHARED))
        addAll(module("Tick Timers", emptyList(), listOf(
            entry(listOf("Goldor Death Ticks", "Storm Pad Timer", "Storm PY Timer"), "floor_boss_solvers"),
            entry("Goldor Death Ticks", "floor_boss_solvers.goldor_timers"),
            entry("Storm Pad Timer", "floor_boss_solvers.storm_pad_timer"),
            entry("Storm PY Timer", "floor_boss_solvers.storm_timers"),
            entry("Format", "floor_boss_solvers.timer_format", Converters.index(listOf("seconds", "ticks"))),
        ), Scope.SHARED))
        addAll(module("F4 Features", emptyList(), listOf(
            entry("Spirit Bear HUD", "floor_boss_solvers"),
            entry("Spirit Bear HUD", "floor_boss_solvers.spirit_bear_timer"),
            entry("Spirit Bear HUD", "floor_boss_solvers.spirit_bear_kills"),
            entry("ESP Spirit Bow", "floor_boss_solvers"),
            entry("ESP Spirit Bow", "floor_boss_solvers.spirit_bow_box"),
        ), Scope.SHARED))
        addAll(module("Terracotta Timer", listOf("floor_boss_solvers", "floor_boss_solvers.terracotta_timers")))
        addAll(module("Maxors Crystals", emptyList(), listOf(
            entry(listOf("Spawn Timer", "Place Alert", "Place Timer"), "floor_boss_solvers"),
            entry("Spawn Timer", "floor_boss_solvers.maxor_timers"),
            entry("Place Alert", "floor_boss_solvers.maxor_crystal_alert", eitherOn("Maxors Crystals", "Place Timer")),
        ), Scope.SHARED))
        add(replacedWhile("Maxors Crystals", listOf("Spawn Timer", "Place Alert", "Place Timer"), "floor_boss_solvers"))
        addAll(module("Wither ESP", listOf("floor_boss_solvers", "floor_boss_solvers.wither_highlight"), listOf(
            tinted("Highlight Color", "floor_boss_solvers.wither_color"),
        ), Scope.SHARED))
        add(Rule("Bossbar Health", "dungeon_boss.boss_bar_health", bossBarHealthShown))

        addAll(module(listOf("Blood Room", "Blood Camp"), "blood_camp", listOf(
            entry("Blood Camp Helper", "blood_camp.blood_landing"),
            tinted("Box Color", "blood_camp.blood_landing_color"),
            entry("Move Timer", "blood_camp.watcher_timer"),
            entry("Kill Title", "blood_camp.watcher_alert"),
        )))
        addAll(module("Chest Profit", "chest_profit", listOf(
            entry("HUD Display", "chest_profit.reward_chest_profit"),
            entry("Includes Essence", "chest_profit.count_essence"),
            entry("Croesus Chests Profit", "chest_profit.croesus_profit"),
            entry("Highlight Croesus Chests", "chest_profit.croesus_run_states"),
        )))
        addAll(module("Score Calculator", emptyList(), listOf(
            entry(listOf("HUD Element", "270 score Title", "300 score Title", "270 score message", "300 score message"), "dungeon_score"),
            entry("HUD Element", "dungeon_score.show_hud"),
            entry("Hide in Boss", "dungeon_score.hide_in_boss"),
            entry("270 score Title", "dungeon_score.alert_s", eitherOn("Score Calculator", "270 score message")),
            entry("Title Message", "dungeon_score.message_s", plainText),
            entry("Message", "dungeon_score.message_s", scoreChatText("270 score Title", "270 score message")),
            entry("300 score Title", "dungeon_score.alert_s_plus", eitherOn("Score Calculator", "300 score message")),
            entry("Title Message ", "dungeon_score.message_s_plus", plainText),
            entry("Message ", "dungeon_score.message_s_plus", scoreChatText("300 score Title", "300 score message")),
            entry("270 score message", "dungeon_score.party_chat", eitherOn("Score Calculator", "300 score message")),
            entry(listOf("Send Mimic Message", "Send Prince Message"), "mimic_detector"),
            entry("Send Mimic Message", "mimic_detector.party_chat", eitherOn("Score Calculator", "Send Prince Message")),
            entry("Send Bat Message", "mimic_detector.bat_alerts", batKillAnnounced),
        )))
        add(replacedWhile(
            "Score Calculator",
            listOf("HUD Element", "270 score Title", "300 score Title", "270 score message", "300 score message"),
            "dungeon_score.alert_time",
        ))
        addAll(module("Secrets", emptyList(), listOf(
            entry(listOf("Highlight Clicked Secret", "Secret Sound"), "secret_clicks"),
            entry("Highlight Clicked Secret", "secret_clicks.secret_boxes"),
            entry("Highlight Time", "secret_clicks.secret_box_seconds", Converters.num),
            tinted("Highlight Color", "secret_clicks.secret_box_color"),
            entry("Secret Sound", "secret_clicks.secret_chime"),
            entry("Pitch", "secret_clicks.secret_pitch", onlyWhen("Secrets", "Sound", ORB_PICKUP_SOUND, Converters.num)),
            entry("Secret HUD", "room_info"),
            entry("Secret HUD", "room_info.room_info"),
        ), Scope.SHARED))
        addAll(module("Room Alerts", emptyList(), listOf(
            entry(listOf("Cleared", "Secrets Done"), "room_info"),
            entry("Cleared", "room_info.room_cleared_alert"),
            entry("Secrets Done", "room_info.room_secrets_alert"),
        ), Scope.SHARED))
        add(replacedWhile("Room Alerts", listOf("Cleared", "Secrets Done"), "room_info"))
        addAll(module("Dungeon Waypoints", "dungeon_waypoints", listOf(
            entry("Secret Waypoints", "secret_waypoints"),
            entry("Mode", "secret_waypoints.filled", Converters.index(listOf(true, false, true))).copy(carriesOff = true),
            entry("Line Width", "secret_waypoints.line_width", Converters.num),
            entry("Chest Waypoints", "secret_waypoints.secrets[Chests]"),
            entry("Item Waypoints", "secret_waypoints.secrets[Items]"),
            entry("Bat Waypoints", "secret_waypoints.secrets[Bats]"),
            entry("Essence Waypoints", "secret_waypoints.secrets[Wither Essence]"),
            entry("Redstone Key Waypoints", "secret_waypoints.secrets[Redstone Keys]"),
            entry("Lever Waypoints", "secret_waypoints.secrets[Levers]"),
            entry("Chest Color", "secret_waypoints.chest_color", color),
            entry("Item Color", "secret_waypoints.item_color", color),
            entry("Bat Color", "secret_waypoints.bat_color", color),
            entry(listOf("Essance Color", "Essence Color"), "secret_waypoints.essence_color", color),
            entry("Redstone Key Color", "secret_waypoints.redstone_key_color", color),
            entry("Lever Color", "secret_waypoints.lever_color", color),
        )))

        add(Rule("Dungeon Map", "dungeon_map", onUnless("Dungeon Map", "Map Enabled", false)))
        addAll(module("Dungeon Map", emptyList(), listOf(
            entry("Hide In Boss", "dungeon_map.hide_in_boss"),
            entry("Show Extra Info Under Map", "dungeon_map.show_score_footer"),
            entry("Show Extra Info Under Map", "dungeon_map.footer_items", Converters.ifTrue(mapFooterItems)),
            entry("Show Player Names", "dungeon_map.player_names", Converters.index(listOf("never", "holding leap", "always"))),
            entry("Player Names Class Base", "dungeon_map.class_colored_names"),
            entry("Vanilla Head Marker", "dungeon_map.player_heads", Converters.not),
            entry("Map Text Scale", "dungeon_map.room_text_scale", Converters.num),
            entry("Map Checkmark Scale", "dungeon_map.checkmark_scale", Converters.num),
            entry("Player Heads Scale", "dungeon_map.marker_scale", Converters.num),
            entry("Checkmark Style", "dungeon_map.show_checkmarks", Converters.index(listOf(true, false, false, false, false))),
            entry("Checkmark Style", "dungeon_map.show_room_labels", Converters.index(listOf(false, true, true, true, true))).copy(carriesOff = true),
            entry("Checkmark Style", "dungeon_map.room_text", Converters.index(listOf(SKIP, "secrets", "name", "name and secrets", "secrets"))),
            entry("Center Checkmark", "dungeon_map.center_checkmarks", centerCheckmarks),
            entry("Map Background Color", "dungeon_map.background_color", color),
            entry("Map Border Color", "dungeon_map.border_color", color),
            entry("Map Border Color", "dungeon_map.show_border", drawsColor).copy(carriesOff = true),
            entry("Border Thickness", "dungeon_map.border_width", Converters.num),
            entry("Blood Room", "dungeon_map.blood_color", color),
            entry("Entrance Room", "dungeon_map.entrance_color", color),
            entry("Fairy Room", "dungeon_map.fairy_color", color),
            entry("Miniboss Room", "dungeon_map.yellow_color", color),
            entry("Normal Room", "dungeon_map.normal_color", color),
            entry("Puzzle Room", "dungeon_map.puzzle_color", color),
            entry("Trap Room", "dungeon_map.trap_color", color),
            entry("Unopened Room", "dungeon_map.unexplored_color", color),
            entry("Blood Door", "dungeon_map.blood_door_color", color),
            entry("Entrance Door", "dungeon_map.entrance_door_color", color),
            entry("Normal Door", "dungeon_map.normal_door_color", color),
            entry("Wither Door", "dungeon_map.wither_door_color", color),
            entry("Unopened Door", "dungeon_map.unopened_door_color", color),
        )))
        addAll(module("Dungeon Map", emptyList(), listOf(
            entry("Box Wither Doors", "dungeon_highlights"),
            entry("Box Wither Doors", "dungeon_highlights.highlights[Wither and Blood Doors]"),
            tinted(listOf("No Key Color", "No Key Color "), "dungeon_highlights.locked_door_color"),
            tinted(listOf("Has Key Color", "Has Key Color "), "dungeon_highlights.openable_door_color"),
        ), Scope.SHARED))
        addAll(module("Dungeon Map", emptyList(), listOf(
            entry("Mimic ESP", "mimic_detector"),
            entry("Mimic ESP", "mimic_detector.trapped_chests"),
            tinted("Mimic ESP Color", "mimic_detector.trapped_color"),
        ), Scope.SHARED))
        addAll(module("Star Mob ESP", listOf("dungeon_highlights", "dungeon_highlights.highlights[Starred Mobs and Fels]"), listOf(
            entry("Highlight Bats", "dungeon_highlights.highlights[Secret Bats]"),
            tinted("Star Mob Color", "dungeon_highlights.starred_color"),
            tinted("Bat Color", "dungeon_highlights.bat_color"),
        ), Scope.SHARED))
        addAll(module("Door Keys", emptyList(), listOf(
            entry(listOf("Wither Key", "Blood Key"), "dungeon_highlights"),
            entry("Wither Key", "dungeon_highlights.highlights[Dropped Keys]", eitherOn("Door Keys", "Blood Key")),
            tinted("Wither Key Color", "dungeon_highlights.key_color"),
            tinted("Blood Key Color", "dungeon_highlights.blood_key_color"),
        ), Scope.SHARED))
        add(replacedWhile("Door Keys", listOf("Wither Key", "Blood Key"), "dungeon_highlights"))
        addAll(module("Door ESP", emptyList(), listOf(
            entry("Blood rush doors", "dungeon_highlights"),
            entry("Blood rush doors", "dungeon_highlights.highlights[Wither and Blood Doors]"),
            tinted("No Key Color ", "dungeon_highlights.locked_door_color"),
            tinted("Has Key Color ", "dungeon_highlights.openable_door_color"),
        ), Scope.SHARED))
        addAll(module("Teammate ESP", emptyList(), listOf(
            entry(listOf("Highlight Teammates", "Show Teammate Name"), "dungeon_teammates"),
            entry("Highlight Teammates", "dungeon_teammates.class_boxes"),
            entry("Show Teammate Name", "dungeon_teammates.class_name_tags"),
            entry("Show Teammate Name", "dungeon_teammates.class_prefix"),
        )))
        add(replacedWhile("Teammate ESP", listOf("Highlight Teammates", "Show Teammate Name"), "dungeon_teammates"))

        addAll(module("Wither Dragons", "m7_dragons", listOf(
            entry("Dragon Timer ", "m7_dragons.spawn_timer_3d"),
            entry("Dragon Tracer", "m7_dragons.priority_tracer"),
            entry("Tracer Width", "m7_dragons.tracer_width", Converters.num),
            entry("Dragon Health", "m7_dragons.dragon_health"),
            entry("Send Dragon Time Alive", "m7_dragons.kill_times"),
            entry("Send Ice Sprayed", "m7_dragons.ice_spray_alerts"),
            entry("Send Arrows Hit", "m7_dragons.arrow_hits"),
        )))
        addAll(module("M7 Relics", "king_relics", listOf(
            entry("Box Relics", "king_relics.cauldron_waypoints"),
            entry("Spawn Timer", "king_relics.relic_spawn_timer"),
            entry("Place Timer", "king_relics.relic_pbs"),
        )))
        addAll(module("Simon Says", listOf("device_solvers", "device_solvers.solvers[Simon Says]"), listOf(
            entry("Block Wrong Clicks", "device_solvers.simon_block_wrong"),
            tinted("First Color", "device_solvers.next_color"),
            tinted("Second Color", "device_solvers.second_color"),
            tinted("Other Color", "device_solvers.later_color"),
            entry("Show Title", "device_solvers.simon_break_alert", bothOn("Simon Says", "Alerts Enabled")),
            entry("SS Break Alert", "device_solvers.simon_break_party", bothOn("Simon Says", "Alerts Enabled")),
        ), Scope.SHARED))
        add(turnsOn("Simon Says", "device_solvers.simon_time"))
        addAll(module("Arrow Align", listOf("device_solvers", "device_solvers.solvers[Arrow Align]")))
        addAll(module("I4 Helper", listOf("device_solvers", "device_solvers.solvers[Arrows Device]"), listOf(
            tinted("Target Color", "device_solvers.arrows_target_color"),
            tinted(listOf("Complate Color", "Complete Color"), "device_solvers.arrows_marked_color"),
        ), Scope.SHARED))
        addAll(module("Terminal Solver", listOf("terminal_solvers", "terminal_solvers.custom_gui"), listOf(
            tinted(listOf("Generic Solution", "Solution Color"), "terminal_solvers.solution_color"),
            entry(listOf("Numbers: Show Numbers", "Show Numbers"), "terminal_solvers.order_numbers"),
            entry("Terminal Sounds", "terminal_solvers.click_sound"),
            entry("Terminal Sounds", "terminal_solvers.complete_sound"),
        )))
        add(Rule("Terminal Solver", "terminal_solvers.solved_terminals", checked("Terminal Solver", listOf(
            "Red-Green" to "Correct Panes", "Rubix" to "Change Colors", "Numbers" to "Click in Order",
            "Start-With" to "Starts With", "Colors" to "Select All", "Melody" to "Melody",
        ))))
        addAll(terminalTimeSections.rules("Terminal Solver/Terminal Times", listOf("solve_times")))
        addAll(module("Terminal Titles", listOf("terminal_progress", "terminal_progress.custom_titles")))
        addAll(module("F7 Titles", emptyList(), listOf(
            entry("Terminal Titles", "terminal_progress"),
            entry("Terminal Titles", "terminal_progress.custom_titles"),
        ), Scope.SHARED))
        addAll(module("Terminal ESP", listOf("terminal_progress", "terminal_progress.inactive_waypoints"), listOf(
            drawnColor("Terminal ESP", "terminal_progress.waypoint_color"),
        ), Scope.SHARED))
        add(Rule("Terminal ESP", "terminal_progress.waypoint_kinds", Converters.ifTrue(listOf("terminals"))))
        addAll(module("Gate Highlight", listOf("terminal_progress", "terminal_progress.gate_highlight"), listOf(
            drawnColor("Gate Highlight", "terminal_progress.gate_color"),
        ), Scope.SHARED))
        addAll(module("Melody Alert", listOf("terminal_times.melody_announce", "terminal_times.melody_progress"), listOf(
            entry("Melody Message", "terminal_times.melody_message", Converters.text),
            entry("Melody Message", "terminal_times.melody_33_message", melodyProgress("1/3", "33%")),
            entry("Melody Message", "terminal_times.melody_67_message", melodyProgress("2/3", "66%")),
        )))
        addAll(terminalTimeSections.rules("Melody Alert", emptyList()))
        addAll(terminalTimeSections.rules("Melody Display", listOf("show_melody_hud")))

        addAll(module("Auto Requeue", "auto_requeue", listOf(entry("Delay", "auto_requeue.delay_sec", Converters.num))))
        addAll(module("Ragnarock", "ragnarock", listOf(
            entry("Alert Cancelled", "ragnarock.ragnarock_cancel_alert"),
            entry("Strength Gained", "ragnarock.ragnarock_popup"),
        )))
        addAll(module("Leap Menu", "spirit_leap", listOf(
            entry("Leap Menu", "spirit_leap.vanilla_menu", Converters.not),
            entry("Announce Leap", "spirit_leap.party_chat"),
            entry("Leap Message", "spirit_leap.party_message", Converters.text),
            entry("Show Last Door Opener", "spirit_leap.door_opener"),
            entry("Leap Order", "spirit_leap.sort", Converters.index(listOf("class", "alphabetical", "class", "custom", "menu order"))),
            entry("Custom Leap Order", "spirit_leap.custom_order", customLeapOrder),
            entry("Map Leap", "spirit_leap.map_leap"),
            entry("Render Mode", "spirit_leap.map_leap", Converters.index(listOf(false, true, false))),
            entry("Slot 1", "spirit_leap.slot_1", leapKey(LeapKeys.CORNERS)),
            entry("Slot 2", "spirit_leap.slot_2", leapKey(LeapKeys.CORNERS)),
            entry("Slot 3", "spirit_leap.slot_3", leapKey(LeapKeys.CORNERS)),
            entry("Slot 4", "spirit_leap.slot_4", leapKey(LeapKeys.CORNERS)),
            entry("Archer", "spirit_leap.class_archer", leapKey(LeapKeys.CLASS)),
            entry("Berserk", "spirit_leap.class_berserk", leapKey(LeapKeys.CLASS)),
            entry("Healer", "spirit_leap.class_healer", leapKey(LeapKeys.CLASS)),
            entry("Mage", "spirit_leap.class_mage", leapKey(LeapKeys.CLASS)),
            entry("Tank", "spirit_leap.class_tank", leapKey(LeapKeys.CLASS)),
            entry("Menu Scale", "spirit_leap.menu_scale", Converters.scale(LEAP_SCALE_PERCENT)),
            entry("Hide Time", "spirit_leap.hide_seconds", Converters.num),
        )))
        addAll(module("Leap Menu", emptyList(), listOf(entry("Hide Players", "spirit_leap.hide_after_leap")), Scope.SHARED))
        addAll(module("Mask Timers", "invincibility_hud", listOf(
            entry("Dungeons Only", "invincibility_hud.dungeons_only"),
            entry("Proc Notification", "invincibility_hud.proc_alert"),
            entry("Proc Message", "invincibility_hud.announce_proc_in_party"),
            entry("Always Show", "invincibility_hud.hide_when_idle", Converters.not).copy(carriesOff = true),
            entry("Ready Notification", "invincibility_hud.ready_alert"),
        )))
        add(Rule("Spring Boots", "dungeon_timer_huds", Converters.whenOn(onUnless("Spring Boots", "Show in HUD", false), true)))
        add(Rule("Spring Boots", "dungeon_timer_huds.spring_boots", onUnless("Spring Boots", "Show in HUD", false)))
        add(turnsOn("Warp Cooldown", "dungeon_timer_huds"))
        addAll(module("Warp Cooldown", "dungeon_timer_huds.requeue_cooldown"))
        addAll(module("Mage Beam", "mage_beam", listOf(
            tinted("Primary Color", "mage_beam.beam_color"),
            entry("Line Width", "mage_beam.line_width", Converters.num),
            entry("Duration", "mage_beam.duration_ms", Converters.scale(TICK_MS)),
            entry("Fade", "mage_beam.fade"),
            entry("Hide Sheep", "mage_beam.hide_sheep"),
        )))
        add(turnsOn("Mage Beam", "mage_beam.cancel_beam"))
        addAll(module("Tac Timer", listOf("tactical_insertion", "item_cooldowns.tac_timer"), listOf(
            entry("Start Waypoint", "tactical_insertion.tac_start_box"),
            drawnColor("Tac Timer", "tactical_insertion.tac_box_color"),
        )))
        addAll(module("Salvage Overlay", listOf("dungeon_item_helpers", "dungeon_item_helpers.salvage_highlight"), listOf(
            tinted(listOf("Hightlight Color", "Highlight Color"), "dungeon_item_helpers.highlight_color"),
        ), Scope.SHARED))
        addAll(module("Party Finder", "party_finder", listOf(entry("Join Stats", "party_finder.join_stats"))))
        addAll(module("Blessing Display", "blessings_hud", listOf(
            entry("Power Color", "blessings_hud.power_color", color),
            entry("Time Color", "blessings_hud.time_color", color),
            entry("Wisdom Color", "blessings_hud.wisdom_color", color),
            entry("Red Color", "blessings_hud.life_color", color),
            entry("Stone Color", "blessings_hud.stone_color", color),
        )))
        add(Rule("Blessing Display", "blessings_hud.shown", checked("Blessing Display", listOf(
            "Power Blessing" to "Power", "Time Blessing" to "Time", "Wisdom Blessing" to "Wisdom",
            "Life Blessing" to "Life", "Stone Blessing" to "Stone",
        ))))
        add(Rule("Run Splits", "run_timer"))
        add(Rule("Run Splits", "run_timer.lines", Converters.ifTrue(listOf("Splits")), merge = RuleMerge.COMBINE))
        add(joined("Run Splits/Show Time Lost", "run_timer.lines", Converters.ifTrue(listOf("Lag"))))
        for (from in listOf("Run Splits", "Run Splits/Print Splits")) {
            add(Rule(from, "run_summary", whenSplitsPrinted(true)))
            add(Rule(from, "run_summary.parts", whenSplitsPrinted(listOf("Run Time")), merge = RuleMerge.COMBINE))
        }

        addAll(module("Class Colors", emptyList(), listOf(
            entry("Archer Code", "dungeon_class_colors.archer_color", codeColor),
            entry("Berserk Code", "dungeon_class_colors.berserk_color", codeColor),
            entry("Healer Code", "dungeon_class_colors.healer_color", codeColor),
            entry("Mage Code", "dungeon_class_colors.mage_color", codeColor),
            entry("Tank Code", "dungeon_class_colors.tank_color", codeColor),
            entry("arch", "dungeon_class_colors.archer_color", color),
            entry("bers", "dungeon_class_colors.berserk_color", color),
            entry("heal", "dungeon_class_colors.healer_color", color),
            entry("mage", "dungeon_class_colors.mage_color", color),
            entry("tank", "dungeon_class_colors.tank_color", color),
        )))
        addAll(module("Click Gui", emptyList(), listOf(entry("Accent Color", "gsm_settings.accent_color", color))))
        addAll(module("Chat", emptyList(), listOf(entry("Ctrl Click to Copy", "chat_tools"))))
        add(joined("Chat/Ctrl Click to Copy", "chat_tools.copy_ctrl_click"))
        add(joined(DORMANT + "Chat/Ctrl Click to Copy", "chat_tools.copy_ctrl_click"))
        addAll(module("Enchant Colors", "enchant_colors", listOf(
            entry("Levels as Numbers", "enchant_colors.arabic_levels"),
            entry("Bold Max Level", "enchant_colors.bold_perfect"),
            tinted("Max Level Color", "enchant_colors.perfect_color"),
            tinted("High Level Color", "enchant_colors.great_color"),
            tinted("Normal Level Color", "enchant_colors.good_color"),
            tinted("Bad Level Color", "enchant_colors.poor_color"),
        )))
        addAll(module("Gyro Helper", "gyrokinetic_wand", listOf(
            entry("Draw Sucking Range", "gyrokinetic_wand.gyro_preview"),
            entry("Ring Color", "gyrokinetic_wand.gyro_ready_color", color),
        )))
        addAll(module("Party Helper", emptyList(), listOf(
            entry("Party Commands", "party_commands"),
            entry("Enabled Commands/!dt", "party_commands.downtime"),
            entry("Enabled Commands/!ping", "party_commands.ping"),
            entry("Enabled Commands/!fps", "party_commands.fps"),
            entry("Enabled Commands/!coords", "party_commands.coordinates"),
        )))
        addAll(module("Protect Item", "item_protection", listOf(
            entry("Protect Key", "item_protection.protect_key", noammKey),
            entry("Protect Starred", "item_protection.protect_starred"),
            entry("Protect Recombobulated", "item_protection.protect_recombobulated"),
        ), Scope.SHARED))
        addAll(module("No Item Place", listOf("item_protection", "item_protection.block_skyblock_skulls")))
        addAll(module("Slot Binding", "slot_binding", listOf(
            entry("Binding key", "slot_binding.bind_key", noammKey),
            tinted("Border Color", "slot_binding.bound_color"),
        )))
        addAll(module("Wardrobe Keybinds", "wardrobe_keybinds", buildList {
            add(entry("Prevent Unequip", "wardrobe_keybinds.prevent_unequip"))
            for (slot in 1..WARDROBE_SLOTS) add(entry("Wardrobe Slot $slot", "wardrobe_keybinds.equip_$slot", slotKey("Wardrobe Keybinds")))
        }))
        addAll(module("Loadout Keybinds", "wardrobe_keybinds", (1..LOADOUT_SLOTS).map { slot ->
            entry("Loadout Slot $slot", "wardrobe_keybinds.equip_$slot", loadoutKey(slot))
        }))
        addAll(module("Storage Overlay", "storage_overlay", listOf(
            entry("Columns", "storage_overlay.columns", Converters.num),
            entry("Retain Scroll", "storage_overlay.keep_scroll"),
        )))
        addAll(module("Command Shortcuts", "command_aliases"))
        addAll(module("Warp Shortcuts", "shortcuts.warp_commands"))
        addAll(module("Sound Manager", "sound_blocker"))
        add(Rule(SOUND_VOLUMES, "sound_blocker.sounds", soundRules))
        addAll(module("Trevor Helper", emptyList(), listOf(
            entry(listOf("Cooldown Timer", "Animal ESP"), "trapper_helpers"),
            entry("Animal ESP", "trapper_helpers.highlight_animal"),
            entry("Animal ESP", "trapper_helpers.rarity_colors", Converters.ifTrue(true)),
        ), Scope.SHARED))

        addAll(module("Etherwarp Overlay", "teleport_overlay"))
        addAll(module("Etherwarp", emptyList(), listOf(entry("Etherwarp Overlay", "teleport_overlay"))))
        for (name in listOf("Etherwarp Overlay", "Etherwarp")) {
            addAll(module(name, emptyList(), listOf(
                entry("Mode", "teleport_overlay.box_style", Converters.index(listOf("Outline", "Filled", "Both"))),
                entry("Line Width", "teleport_overlay.line_width", Converters.num),
                entry("Show Fail", "teleport_overlay.hide_invalid", Converters.not),
                entry("Full Block", "teleport_overlay.use_block_shape", Converters.not),
                entry("Fill Color", "teleport_overlay.fill_alpha", alphaShare(100.0)),
                tinted("Outline Color", "teleport_overlay.color"),
                fillOnlyColor(name, "Fill Color", "teleport_overlay.color"),
                tinted("Invalid Outline Color ", "teleport_overlay.fail_color"),
                fillOnlyColor(name, "Invalid Fill Color ", "teleport_overlay.fail_color"),
            )))
        }
        addAll(module("Etherwarp Sound", "teleport_overlay.custom_sound"))
        addAll(module("Etherwarp", emptyList(), listOf(
            entry("Etherwarp Sound", "teleport_overlay.custom_sound", onUnless("Etherwarp", "Etherwarp Overlay", false)),
        ), Scope.SHARED))
        for (name in listOf("Etherwarp Sound", "Etherwarp")) {
            addAll(module(name, emptyList(), listOf(
                entry("Sound", "teleport_overlay.sound_id", Converters.text),
                entry("Volume", "teleport_overlay.sound_volume", Converters.num),
                entry("Pitch", "teleport_overlay.sound_pitch", Converters.num),
            )))
        }

        add(turnsOn("Arrow Fix", "client_tweaks"))
        add(joined("Arrow Fix", "client_tweaks.arrow_fix"))
        addAll(module("Block Overlay", "block_overlay", listOf(
            entry("Mode", "block_overlay.style", Converters.index(listOf("outline", "filled", "both"))),
            entry("Fill Color", "block_overlay.fill_color", color),
            tinted("Outline Color", "block_overlay.stroke_color"),
            entry("Line Width", "block_overlay.line_width", Converters.num),
        )))
        addAll(module("Box3D", "glow_boxes", listOf(
            entry("Mode", "glow_boxes.fill", Converters.index(listOf(false, true, true))),
            entry("Line Width", "glow_boxes.line_width", Converters.num),
            entry("Fill Opacity", "glow_boxes.fill_opacity", Converters.scale(PERCENT)),
        )))
        addAll(module("Camera", emptyList(), listOf(
            entry("Full Bright", "fullbright"),
            entry("Disable Front Camera", "client_tweaks.skip_front_camera"),
            entry("Camera Distance", "client_tweaks.third_person_distance", onlyWhen("Camera", "Custom Camera Distance", true, Converters.num)),
            entry(
                listOf("Hide Fire Overlay", "Hide Water Overlay", "Hide Block Overlay", "Disable Blindness", "Disable Nausea"),
                "no_render",
            ),
            entry("Hide Fire Overlay", "no_render.overlays[Fire]"),
            entry("Hide Water Overlay", "no_render.overlays[Underwater]"),
            entry("Hide Block Overlay", "no_render.overlays[In Wall]"),
            entry("Disable Blindness", "no_render.overlays[Blindness]"),
            entry("Disable Blindness", "no_render.overlays[Darkness]"),
            entry("Disable Nausea", "no_render.overlays[Nausea and Portal Wobble]"),
        ), Scope.SHARED))
        add(joined("Camera", "client_tweaks.camera", offWithModule))
        for (cameraTweak in listOf("Camera/Disable Front Camera", "Camera/Custom Camera Distance")) {
            add(Rule(cameraTweak, "client_tweaks", Converters.ifTrue(true), listOf("Camera")))
            add(joined(cameraTweak, "client_tweaks.camera", whenPaths = listOf("Camera")))
        }
        addAll(module("Render Optimizer", emptyList(), listOf(
            entry(listOf("Hide Falling Blocks", "Hide Lightning Bolts", "Hide Dead Mobs", "Hide XP Orbs", "Hide Fire On Entities"), "no_render"),
            entry("Hide Falling Blocks", "no_render.world[Falling Blocks]"),
            entry("Hide Lightning Bolts", "no_render.world[Lightning]"),
            entry("Hide Dead Mobs", "no_render.world[Dying Mobs]"),
            entry("Hide XP Orbs", "no_render.world[Exp Orbs]"),
            entry("Hide Fire On Entities", "no_render.world[Fire on Entities]"),
            entry("Hide Non Star Mob's Nametag", "dungeon_cleanup.hide_non_star_nametags"),
        ), Scope.SHARED))
        add(turnsOn("Render Optimizer/Hide Non Star Mob's Nametag", "dungeon_cleanup"))
        addAll(module("Hide Recipe Book", listOf("no_render", "no_render.menus[Recipe Book Button]")))
        addAll(module("Tweaks", emptyList(), listOf(
            entry(listOf("Hide Recipe Book", "Hide Hotbar Tooltips"), "no_render"),
            entry("Hide Recipe Book", "no_render.menus[Recipe Book Button]"),
            entry("Hide Hotbar Tooltips", "no_render.overlays[Held Item Name]"),
        ), Scope.SHARED))
        addAll(module("Inventory Search", "container_search", listOf(
            entry("Search Lore", "container_search.search_lore"),
            tinted("Highlight Color", "container_search.match_color"),
        )))
        add(Rule("Time Changer", "client_tweaks", Converters.whenOn(timeOverridden, true)))
        add(joined("Time Changer", "client_tweaks.time_override", timeOverridden))
        addAll(module("Time Changer", emptyList(), listOf(
            entry("Time", "client_tweaks.preset", Converters.index(listOf("day", "noon", "sunset", "night", "midnight", "dawn", SKIP, "custom"))),
            entry("Custom Time", "client_tweaks.custom_ticks", Converters.num),
        )))
        addAll(module("Scrollable Tooltip", listOf("input_tweaks", "input_tweaks.scroll_tooltips"), listOf(
            entry("Tooltip Scale", "input_tweaks.tooltip_scale", Converters.scale(PERCENT)),
        ), Scope.SHARED))
        addAll(module("No Cursor Reset", listOf("input_tweaks", "input_tweaks.save_cursor")))
        addAll(module("Item Tooltip", emptyList(), listOf(
            entry("Scrollable Tooltips", "input_tweaks"),
            entry("Scrollable Tooltips", "input_tweaks.scroll_tooltips"),
            entry("Tooltip Scale", "input_tweaks.tooltip_scale", Converters.scale(PERCENT)),
            entry("Item Prices", "item_value_tooltip"),
            entry("NPC Sell Price", "item_value_tooltip.npc_sell_price"),
            entry("Item Quality", "dungeon_item_helpers.quality_tooltip"),
        ), Scope.SHARED))
        add(replacedWhile("Item Tooltip", listOf("Scrollable Tooltips"), "input_tweaks"))
        add(replacedWhile("Item Tooltip", listOf("Item Prices"), "item_value_tooltip"))
        add(replacedWhile("Item Tooltip", listOf("Item Quality"), "dungeon_item_helpers.quality_tooltip"))
        addAll(module("Item Overlays", emptyList(), listOf(
            entry("Cake Numbers", "item_badges.minion_and_cake", Converters.ifTrue(true)),
            entry("Enchanted Book Abbreviation", "item_badges.book_initials"),
            entry("Enchanted Book Level", "item_badges.book_tier"),
        ), Scope.SHARED))
        add(replacedWhile("Item Overlays", listOf("Cake Numbers", "Enchanted Book Abbreviation", "Enchanted Book Level"), "item_badges"))
        addAll(module("Item Rarity", "item_rarity", listOf(
            entry("Draw on Hotbar", "item_rarity.hotbar"),
            entry("Rarity Opacity", "item_rarity.opacity", Converters.scale(PERCENT)),
            entry("Rarity Style", "item_rarity.border", Converters.index(listOf(false, true, true, false))),
        )))
        addAll(module("Item Rarity", emptyList(), listOf(entry("Show Item Quality", "dungeon_item_helpers.quality_tooltip")), Scope.SHARED))
        addAll(module("Animations", "viewmodel", listOf(
            entry("Item Scale", "viewmodel.scale", { v, _, _ -> finiteNumber(v)?.let { round2(1.0 + it) } ?: SKIP }),
            entry("X", "viewmodel.offset_x", Converters.num),
            entry("Y", "viewmodel.offset_y", Converters.num),
            entry("Z", "viewmodel.offset_z", Converters.num),
            entry("Rotation X", "viewmodel.rotate_x", Converters.num),
            entry("Rotation Y", "viewmodel.rotate_y", Converters.num),
            entry("Rotation Z", "viewmodel.rotate_z", Converters.num),
            entry("swingX", "viewmodel.swing_x", Converters.num),
            entry("swingY", "viewmodel.swing_y", Converters.num),
            entry("swingZ", "viewmodel.swing_z", Converters.num),
            entry("Swing Speed", "viewmodel.swing_speed", { v, _, _ -> finiteNumber(v)?.let { round2(exp(it)) } ?: SKIP }),
            entry("Ignore Haste", "viewmodel.ignore_haste"),
            entry("Disable hand movement", "viewmodel.no_hand_sway"),
        )))
        addAll(module("Lava To Water", "lava_replacement", listOf(
            entry("Color Tint", "lava_replacement.tint"),
            entry("Tint Color", "lava_replacement.tint_color", color),
            entry("Hide fog", "lava_replacement.hide_lava_fog"),
        )))
        add(Rule("Lava To Water", "lava_replacement.islands", Converters.ifTrue(listOf("crimson isle", "kuudra", "dungeons"))))
        add(Rule("Damage Splash", "compact_damage", onUnless("Damage Splash", "Hide Damage Nametag", true)))

        addAll(module("Freeze Display", listOf("system_info_hud", "system_info_hud.show_server_tps")))
        addAll(module("Tps Display", listOf("system_info_hud", "system_info_hud.show_server_tps")))
        addAll(module("Fps Display", listOf("system_info_hud", "system_info_hud.show_fps")))
        addAll(module("Clock Display", listOf("system_info_hud", "system_info_hud.show_clock")))
        addAll(module("Cps Display", listOf("system_info_hud", "system_info_hud.show_cps")))
        addAll(module("Info Display", emptyList(), listOf(
            entry(infoLines, "system_info_hud"),
            entry("FPS Display", "system_info_hud.show_fps"),
            entry("Ping Display", "system_info_hud.show_ping"),
            entry("CPS Display", "system_info_hud.show_cps"),
            entry("Clock Display", "system_info_hud.show_clock"),
            entry("12 Hour Clock", "system_info_hud.clock_format", Converters.ifTrue("12 hour", "24 hour")),
            entry("TPS Display", "system_info_hud.show_server_tps"),
        ), Scope.SHARED))
        for (display in listOf("Freeze Display", "Tps Display", "Fps Display", "Clock Display", "Cps Display")) {
            addAll(SYSTEM_INFO_SECTIONS.rules(display, emptyList()))
        }
        addAll(SYSTEM_INFO_SECTIONS.rules("Info Display", emptyList(), whileAnyOn("Info Display", infoLines)))
        addAll(module("Pet Display", emptyList(), listOf(
            entry("Pet Display", "pet_hud"),
            entry("Display Options/Pet Level", "pet_hud.show_level"),
        )))
        addAll(module("Pet Display", emptyList(), listOf(entry("Highlight Active pet", "pet_extras.active_highlight")), Scope.SHARED))
        for (stat in actionBarStats) {
            addAll(STATUS_BAR_SECTIONS.rules("Player HUD/Elements/$stat", listOf("bars[Stats Text]")).map { it.copy(whenPaths = listOf("Player HUD")) })
        }
        for (stat in actionBarStats) {
            add(joined("Player HUD/Hide from Actionbar/$stat", "status_bars.hide[Action Bar Stats]", hiddenWhileShownAsHud, listOf("Player HUD")))
        }
        for ((option, shown) in listOf("Elements/Effective HP" to emptyList(), "Hide Food bar" to listOf("hide[Hunger]"))) {
            addAll(STATUS_BAR_SECTIONS.rules("Player HUD/$option", shown, Converters.ifTrue(true)).map { it.copy(whenPaths = listOf("Player HUD")) })
        }
        add(joined("Player HUD/Elements/Effective HP", "status_bars.bars[Effective Health]", Converters.ifTrue(true), listOf("Player HUD")))
        add(Rule("Player HUD/Elements/Skill XP", "skill_progress", Converters.ifTrue(true), listOf("Player HUD")))
        add(Rule("Player HUD/Hide from Actionbar/Skill XP", "skill_progress.hide_action_bar_xp", hiddenSkillXpWhileShownAsHud, listOf("Player HUD")))
        add(turnsOn("Arrow Poison", "quiver_hud"))
        addAll(module("Arrow Poison", "quiver_hud.arrow_poison"))
        addAll(module("Scoreboard", "custom_scoreboard", listOf(
            entry("Background Opacity", "custom_scoreboard.background", { v, _, _ -> finiteNumber(v)?.let { it > 0.0 } ?: SKIP }),
            entry("Background Opacity", "custom_scoreboard.background_color", { v, _, _ ->
                finiteNumber(v)?.let { argb(it * PERCENT * 255.0, SCOREBOARD_SHADE, SCOREBOARD_SHADE, SCOREBOARD_SHADE) } ?: SKIP
            }),
        )))
    }

    private data class Spot(val x: Double, val y: Double, val scale: Double)
    private enum class HudShape { CORNER, CENTERED, SCOREBOARD }

    private const val REFERENCE_WIDTH = 960.0
    private const val REFERENCE_HEIGHT = 540.0
    private val untouchedSpots = listOf(Spot(0.0, 0.0, 1.0), Spot(20.0, 20.0, 1.0))
    private const val SCOREBOARD_GAP = 5.0
    private const val SEARCH_BAR_RAISE = 41.0
    private const val NOAMM_MAP_SIDE = 128.0

    private fun spotOf(value: Any?): Spot? {
        val obj = asMap(value) ?: return null
        val x = finiteNumber(obj["x"]) ?: return null
        val y = finiteNumber(obj["y"]) ?: return null
        val rawScale = finiteNumber(obj["scale"])
        val scale = if (rawScale != null && rawScale > 0.0) rawScale else 1.0
        return Spot(x, y, scale)
    }

    private fun sameSpot(a: Spot, b: Spot): Boolean =
        abs(a.x - b.x) < 0.01 && abs(a.y - b.y) < 0.01 && abs(a.scale - b.scale) < 0.01

    private fun placed(
        shape: HudShape,
        untouched: List<Spot> = emptyList(),
        sizeRatio: (FeatureRegistry) -> Double = { 1.0 },
    ): Convert {
        val defaults = untouchedSpots + untouched
        return { value, _, context ->
            val spot = spotOf(value)
            if (spot == null || defaults.any { sameSpot(spot, it) }) {
                SKIP
            } else {
                val screen = context.screen
                val unit = minOf(screen.width / REFERENCE_WIDTH, screen.height / REFERENCE_HEIGHT)
                val scale = spot.scale * unit * sizeRatio(context.registry)
                when (shape) {
                    HudShape.CENTERED -> HudHelper.at(spot.x * unit - screen.width / 2.0, spot.y * unit, scale, HudAnchor.TOP_CENTER)
                    HudShape.SCOREBOARD -> {
                        val rightEdge = (spot.x - SCOREBOARD_GAP * spot.scale) * unit
                        HudHelper.at(rightEdge - screen.width, spot.y * unit - screen.height / 2.0, scale, HudAnchor.CENTER_RIGHT)
                    }
                    HudShape.CORNER -> HudHelper.at(spot.x * unit, spot.y * unit, scale)
                }
            }
        }
    }

    private fun position(
        names: List<String>,
        to: String,
        shape: HudShape = HudShape.CORNER,
        untouched: List<Spot> = emptyList(),
        sizeRatio: (FeatureRegistry) -> Double = { 1.0 },
    ): List<Rule> = names.map { name -> Rule(HUD + name, to, placed(shape, untouched, sizeRatio)) }

    private fun position(
        name: String,
        to: String,
        shape: HudShape = HudShape.CORNER,
        untouched: List<Spot> = emptyList(),
        sizeRatio: (FeatureRegistry) -> Double = { 1.0 },
    ) = position(listOf(name), to, shape, untouched, sizeRatio)

    private val mapSizeRatio: (FeatureRegistry) -> Double = { registry ->
        val gsmMapSide = (gsmSetting(registry, "dungeon_map.map_size") as? SliderSetting)?.defaultValue
        if (gsmMapSide != null && gsmMapSide > 0.0) NOAMM_MAP_SIDE / gsmMapSide else 1.0
    }

    private val screenMiddle = REFERENCE_WIDTH / 2.0

    private val hudRules: List<Rule> = buildList {
        addAll(position("Dungeon Map", "dungeon_map.map_hud", HudShape.CORNER, emptyList(), mapSizeRatio))
        addAll(position("ScoreCalculator", "dungeon_score.position"))
        addAll(position("Secret Hud", "room_info.room_info_hud"))
        addAll(position("Quiz Timer", "dungeon_puzzles.quiz_timer_hud", HudShape.CENTERED, listOf(Spot(20.0, 20.0, 3.0))))
        addAll(position("Tick Timers", "floor_boss_solvers.boss_timer_hud", HudShape.CENTERED))
        addAll(position("BloodCamp-MoveTimer", "blood_camp.watcher_hud", HudShape.CENTERED))
        addAll(position("Dragon Spawn Timer", "m7_dragons.dragon_hud", HudShape.CENTERED, listOf(Spot(screenMiddle, REFERENCE_HEIGHT * 0.4, 3.0))))
        addAll(position("Relic Spawn Timer", "king_relics.relic_hud", HudShape.CENTERED))
        addAll(position("Melody Display", "terminal_times.melody_hud", HudShape.CENTERED))
        addAll(position("Mask Timers", "invincibility_hud.hud"))
        addAll(position("Spring Boots Display", "dungeon_timer_huds.spring_hud"))
        addAll(position("Spring Boots HUD", "dungeon_timer_huds.spring_hud", HudShape.CENTERED))
        addAll(position("WarpCooldown", "dungeon_timer_huds.requeue_hud"))
        addAll(position("BlessingDisplay", "blessings_hud.hud"))
        addAll(position("Run Splits", "run_timer.hud"))
        addAll(position("Inventory Search", "container_search.bar", HudShape.CENTERED, listOf(Spot(screenMiddle, REFERENCE_HEIGHT - SEARCH_BAR_RAISE, 1.0))))
        addAll(position("ClockDisplay", "system_info_hud.system_hud"))
        addAll(position("CPS Display", "system_info_hud.system_hud", HudShape.CENTERED))
        addAll(position(listOf("PingDisplay", "FpsDisplay"), "system_info_hud.system_hud"))
        addAll(position(listOf("PetDisplay", "Pet Display"), "pet_hud.hud"))
        addAll(position("Arrow Poison", "quiver_hud.poison_hud"))
        addAll(position("Player HUD Effective HP", "status_bars.effective_health"))
        addAll(position("Player HUD Skill XP", "skill_progress.hud", HudShape.CENTERED))
        addAll(position("Scoreboard", "custom_scoreboard.hud", HudShape.SCOREBOARD, listOf(Spot(200.0, 200.0, 1.0))))
        addAll(position("Trevor Helper - Cooldown timer", "trapper_helpers.trapper_hud"))
    }

    private val hudOwners: Map<String, List<String>> = mapOf(
        "Dungeon Map" to listOf("Dungeon Map"),
        "ScoreCalculator" to listOf("Score Calculator"),
        "Secret Hud" to listOf("Secrets"),
        "Quiz Timer" to listOf("Puzzle Solvers"),
        "Tick Timers" to listOf("Tick Timers"),
        "BloodCamp-MoveTimer" to listOf("Blood Camp", "Blood Room"),
        "Dragon Spawn Timer" to listOf("Wither Dragons"),
        "Relic Spawn Timer" to listOf("M7 Relics"),
        "Melody Display" to listOf("Melody Display"),
        "Mask Timers" to listOf("Mask Timers"),
        "Spring Boots Display" to listOf("Spring Boots"),
        "Spring Boots HUD" to listOf("Spring Boots"),
        "WarpCooldown" to listOf("Warp Cooldown"),
        "BlessingDisplay" to listOf("Blessing Display"),
        "Run Splits" to listOf("Run Splits"),
        "Inventory Search" to listOf("Inventory Search"),
        "ClockDisplay" to listOf("Clock Display", "Info Display", "Info Display/Clock Display"),
        "CPS Display" to listOf("Cps Display", "Info Display", "Info Display/CPS Display"),
        "PingDisplay" to listOf("Info Display", "Info Display/Ping Display"),
        "FpsDisplay" to listOf("Fps Display", "Info Display", "Info Display/FPS Display"),
        "PetDisplay" to listOf("Pet Display"),
        "Pet Display" to listOf("Pet Display"),
        "Arrow Poison" to listOf("Arrow Poison"),
        "Player HUD Effective HP" to listOf("Player HUD"),
        "Player HUD Skill XP" to listOf("Player HUD"),
        "Scoreboard" to listOf("Scoreboard"),
        "Trevor Helper - Cooldown timer" to listOf("Trevor Helper"),
    ).entries.associate { (hud, owners) -> lower(HUD + hud) to owners.map(::lower) }

    override fun ownerSwitches(path: String): List<String> = hudOwners[path] ?: ownerSwitchPaths(path.removePrefix(DORMANT))

    override val rules: List<Rule> = (baseRules + hudRules).map { rule ->
        rule.copy(from = lower(rule.from), whenPaths = rule.whenPaths.map(::lower))
    }

    override fun portable(values: SourceValues, context: ConversionContext): PortableData {
        val shortcuts = mutableListOf<PortableShortcut>()
        for ((path, command) in values.entries) {
            if (path.startsWith(SHORTCUT) && command is String) {
                shortcuts += PortableShortcut(path.substring(SHORTCUT.length), command)
            }
        }
        return PortableData(shortcuts = shortcuts)
    }

    override fun staysOnInOldMod(path: String): Boolean = path.startsWith(DORMANT)

    private data class Profile(val folder: String, val name: String, val file: UploadedFile)

    private val profilePath = Regex("^((?:.*/)?noammaddons/)configs/([^/]+)\\.json$", RegexOption.IGNORE_CASE)

    private fun selectedProfileName(pointerText: String): String? = try {
        parseLenient(pointerText) as? String
    } catch (_: Exception) {
        null
    }

    override fun filesNotInUse(files: List<UploadedFile>): Set<String> {
        val byPath = files.associateBy { it.path.lowercase(Locale.ROOT) }
        val profilesByFolder = files
            .mapNotNull { file -> profilePath.find(file.path)?.let { Profile(it.groupValues[1], it.groupValues[2], file) } }
            .groupBy { it.folder.lowercase(Locale.ROOT) }
        val unused = LinkedHashSet<String>()
        for ((folder, profiles) in profilesByFolder) {
            val defaultProfile = byPath["${folder}config.json"]
            val selectedName = byPath["${folder}currentconfig.json"]?.let { selectedProfileName(it.text) }
            val loaded = profiles.firstOrNull { selectedName != DEFAULT_PROFILE && it.name == selectedName }?.file ?: defaultProfile
            for (candidate in profiles.map { it.file } + listOfNotNull(defaultProfile)) {
                if (candidate !== loaded) unused += candidate.path
            }
        }
        return unused
    }

    override fun ignoresUnmapped(path: String): Boolean =
        path.startsWith(DORMANT) || path.startsWith("comp test/") || path == ALWAYS_ON_IN_GSM
}
