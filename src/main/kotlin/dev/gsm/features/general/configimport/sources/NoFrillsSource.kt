package dev.gsm.features.general.configimport.sources

import dev.gsm.core.config.HudAnchor
import dev.gsm.core.feature.FeatureRegistry
import dev.gsm.core.repo.SkullTextures
import dev.gsm.features.chat.ChatRule
import dev.gsm.features.chat.RuleAction
import dev.gsm.features.chat.RuleMatch
import dev.gsm.features.general.configimport.CHAT_TOOL_SECTIONS
import dev.gsm.features.general.configimport.ConfigSource
import dev.gsm.features.general.configimport.ConversionContext
import dev.gsm.features.general.configimport.Convert
import dev.gsm.features.general.configimport.Converters
import dev.gsm.features.general.configimport.HudHelper
import dev.gsm.features.general.configimport.ImportScreenSize
import dev.gsm.features.general.configimport.PEST_SECTIONS
import dev.gsm.features.general.configimport.PLOT_SECTIONS
import dev.gsm.features.general.configimport.PortableData
import dev.gsm.features.general.configimport.PortableHotkey
import dev.gsm.features.general.configimport.PortableInventoryButton
import dev.gsm.features.general.configimport.PortableShortcut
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
import dev.gsm.features.general.configimport.exactInt
import dev.gsm.features.general.configimport.finiteNumber
import dev.gsm.features.general.configimport.int32
import dev.gsm.features.general.configimport.jsRound
import dev.gsm.features.general.configimport.keyName
import dev.gsm.features.general.configimport.mouseName
import dev.gsm.features.general.configimport.pathEndsWith
import dev.gsm.features.inventory.ButtonAnchor
import dev.gsm.features.inventory.InventoryButtonsLogic
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.truncate

internal object NoFrillsSource : ConfigSource {
    override val id = SourceId.NOFRILLS

    private val fallbacks = LinkedHashMap<String, Any>()

    private fun known(path: String, fallback: Any?): String {
        if (fallback != null) fallbacks[path] = fallback
        return path
    }

    private fun isOn(src: SourceValues, key: String) = src[key] == true
    private fun featureKey(path: String) = path.substringBefore('.')

    private fun core(key: String, vararg targets: String): List<Rule> = targets.map { Rule(key, it) }

    private fun part(key: String, feature: String, vararg settings: String): List<Rule> =
        listOf(Rule(key, feature, Converters.ifTrue(true))) + settings.map { Rule(key, "$feature.$it") }

    private fun joined(from: String, to: String, convert: Convert? = null): Rule = Rule(from, to, convert, merge = RuleMerge.COMBINE)

    private fun neverHad(key: String, feature: String, vararg settings: String): List<Rule> =
        settings.map { joined(key, "$feature.$it", Converters.ifTrue(false)) }

    private fun questPart(key: String, vararg settings: String): List<Rule> =
        part(key, "slayer", *settings) + joined(key, "slayer.quest_tracker", Converters.ifTrue(true))

    private fun clientTweak(key: String, switch: String, vararg settings: String): List<Rule> =
        part(key, "client_tweaks", *settings) + joined(key, "client_tweaks.$switch")

    private fun bossPart(key: String, boss: String, vararg settings: String): List<Rule> =
        part(key, "slayer", *settings) + Rule(key, "slayer.$boss", Converters.ifTrue(true))

    private fun flag(key: String, name: String, fallback: Boolean, to: String): Rule =
        Rule(known("$key.$name", fallback), to, { v, src, _ -> isOn(src, key) && v == true })

    private fun flagOn(key: String, name: String, fallback: Boolean, feature: String, setting: String): List<Rule> {
        val from = known("$key.$name", fallback)
        return listOf(
            Rule(from, feature, { v, src, _ -> if (isOn(src, key) && v == true) true else SKIP }),
            flag(key, name, fallback, "$feature.$setting"),
        )
    }

    private fun value(key: String, name: String, fallback: Any?, to: String, convert: Convert? = null): Rule =
        Rule(known("$key.$name", fallback), to, convert)

    private fun anyOn(keys: List<String>, to: String): List<Rule> =
        keys.map { key -> Rule(key, to, { _, src, _ -> keys.any { isOn(src, it) } }) }

    private fun visibleArgb(v: Any?): Any {
        val c = int32(v) ?: return SKIP
        return if (c ushr 24 == 0) c or 0xFF000000.toInt() else c
    }

    private val argbColor: Convert = { v, _, _ -> visibleArgb(v) }

    private const val UNBOUND = "key.keyboard.unknown"

    private fun keyOf(v: Any?): String? = when {
        exactInt(v) != null -> {
            val n = exactInt(v)!!
            if (n in 0..7) mouseName(n) else keyName(n)
        }
        v is String -> v.lowercase(Locale.ROOT)
        else -> null
    }

    private val boundKey: Convert = { v, _, _ ->
        val name = keyOf(v)
        if (name == null || name == UNBOUND) SKIP else name
    }

    private fun color(key: String, name: String, fallback: Long?, to: String) = value(key, name, fallback?.toInt(), to, argbColor)
    private fun bind(key: String, name: String, to: String) = value(key, name, null, to, boundKey)

    private val partyCmdRegex = Regex("^/(?:pc|p chat|party chat)\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val partyText: Convert = { v, _, _ ->
        val match = (v as? String)?.let { partyCmdRegex.matchEntire(it) }
        match?.groupValues?.get(1)?.trim() ?: SKIP
    }

    private val filledStyle = Converters.map(mapOf("Filled" to true, "Both" to true, "Outline" to false))

    private fun styledColor(
        key: String,
        style: String,
        styleFallback: String,
        outline: String,
        outlineFallback: Long,
        fill: String,
        fillFallback: Long,
        to: String,
    ): List<Rule> {
        known("$key.$style", styleFallback)
        fun pickColor(wantsFill: Boolean): Convert = { v, src, _ ->
            val filled = src["$key.$style"] == "Filled"
            if (wantsFill == filled) visibleArgb(v) else SKIP
        }
        return listOf(
            Rule(known("$key.$outline", outlineFallback.toInt()), to, pickColor(false)),
            Rule(known("$key.$fill", fillFallback.toInt()), to, pickColor(true)),
        )
    }

    private fun elementShown(src: SourceValues, key: String): Boolean = isOn(src, key) && src["$key.added"] == true

    private fun shown(key: String, to: String): Rule {
        known("$key.added", false)
        return Rule(key, to, { _, src, _ -> elementShown(src, key) })
    }

    private fun shownOnly(key: String, to: String): Rule {
        known("$key.added", false)
        return Rule(key, to, { _, src, _ -> if (elementShown(src, key)) true else SKIP })
    }

    private fun anyShown(keys: List<String>, to: String): List<Rule> {
        for (key in keys) known("$key.added", false)
        return keys.map { key -> Rule(key, to, { _, src, _ -> keys.any { elementShown(src, it) } }) }
    }

    private data class Placement(val x: Double, val y: Double, val scale: Double)

    private const val ELEMENT_START_X = 0.5
    private const val ELEMENT_START_Y = 0.5
    private const val ELEMENT_START_SCALE = 1.0

    private fun placement(src: SourceValues, key: String): Placement? {
        val x = finiteNumber(src["$key.x"]) ?: return null
        val y = finiteNumber(src["$key.y"]) ?: return null
        val stored = finiteNumber(src["$key.scale"])
        val scale = if (stored != null && stored > 0.0) stored else ELEMENT_START_SCALE
        if (x == ELEMENT_START_X && y == ELEMENT_START_Y && scale == ELEMENT_START_SCALE) return null
        return Placement(x, y, scale)
    }

    private fun aligned(at: Placement, align: Any?, screen: ImportScreenSize): Any = when (align) {
        "Center" -> HudHelper.at((at.x - 0.5) * screen.width, at.y * screen.height, at.scale, HudAnchor.TOP_CENTER)
        "Right" -> HudHelper.at((at.x - 1.0) * screen.width, at.y * screen.height, at.scale, HudAnchor.TOP_RIGHT)
        else -> HudHelper.fromFraction(at.x, at.y, at.scale, screen)
    }

    private fun position(keys: List<String>, to: String): List<Rule> {
        for (key in keys) {
            known("$key.added", false)
            known("$key.x", ELEMENT_START_X)
            known("$key.y", ELEMENT_START_Y)
            known("$key.scale", ELEMENT_START_SCALE)
        }
        fun moved(src: SourceValues): String? =
            (keys.filter { elementShown(src, it) } + keys.filter { !elementShown(src, it) }).firstOrNull { placement(src, it) != null }
        return keys.map { key ->
            Rule("$key.x", to, { _, src, context ->
                if (moved(src) != key) {
                    SKIP
                } else {
                    val at = placement(src, key)
                    if (at != null) aligned(at, src["$key.align"], context.screen) else SKIP
                }
            })
        }
    }

    private fun element(key: String, feature: String, to: String): List<Rule> =
        listOf(shown(key, feature)) + position(listOf(key), to)

    private fun list(v: Any?, name: String): List<Any?> = asMap(v)?.let { asList(it[name]) }.orEmpty()

    private fun unfiltered(entry: Map<String, Any?>): Boolean {
        fun empty(items: Any?, legacy: Any?): Boolean =
            (items !is List<*> || items.isEmpty()) && (legacy !is String || legacy.trim().isEmpty())
        return empty(entry["classFilterList"], entry["classFilter"]) && empty(entry["islandFilterList"], entry["islandFilter"])
    }

    private fun commandOf(v: Any?): String? {
        val text = (v as? String)?.trim() ?: return null
        if (!text.startsWith('/')) return null
        val command = text.trimStart('/').trim()
        return command.ifEmpty { null }
    }

    private data class StoredChatRule(val pattern: String, val hides: Boolean, val title: String, val sound: Boolean, val whole: ChatRule) {
        val alerts: Boolean get() = title.isNotEmpty() || sound
    }

    private val regexSpecial = Regex("[.*+?^${'$'}()|\\[\\]\\\\]")
    private fun escapeRegex(text: String): String = text.replace(regexSpecial) { "\\${it.value}" }

    private fun chatPattern(rule: Map<String, Any?>): String? {
        val match = rule["match"] as? String ?: return null
        if (match.isEmpty()) return null
        val flags = if (rule["caseSensitive"] == true) "" else "(?iu)"
        val literal = escapeRegex(match)
        val padding = if (rule["noWhitespace"] == true) "\\s*" else ""
        return when (rule["matchType"]) {
            "Contains" -> "$flags$literal"
            "StartsWith" -> "$flags^$padding$literal"
            "EndsWith" -> "$flags$literal$padding$"
            "Regex" -> "$flags^(?:$match)$"
            else -> "$flags^$padding$literal$padding$"
        }
    }

    private fun wholeChatRule(rule: Map<String, Any?>, pattern: String): ChatRule {
        val mode = when (rule["matchType"]) {
            "Contains" -> RuleMatch.CONTAINS
            "StartsWith" -> RuleMatch.STARTS_WITH
            "EndsWith", "Regex" -> return ChatRule(pattern, RuleMatch.REGEX, matchCase = true)
            else -> RuleMatch.EXACT
        }
        return ChatRule(rule["match"] as String, mode, matchCase = rule["caseSensitive"] == true)
    }

    private fun chatRules(data: Any?): List<StoredChatRule> {
        val out = mutableListOf<StoredChatRule>()
        for (raw in list(data, "rules")) {
            val rule = asMap(raw) ?: continue
            if (rule["enabled"] == false || !unfiltered(rule)) continue
            val pattern = chatPattern(rule) ?: continue
            val title = (rule["title"] as? String)?.replace('§', '&').orEmpty()
            val sound = (rule["sound"] as? String)?.trim()?.isNotEmpty() == true
            out += StoredChatRule(pattern, rule["cancel"] == true, title, sound, wholeChatRule(rule, pattern))
        }
        return out
    }

    private fun chatRuleSlots(): List<Rule> {
        val from = "chatRules.data"
        fun hidden(v: Any?, slot: Int) = chatRules(v).filter { it.hides }.getOrNull(slot - 1)
        fun alerting(v: Any?, slot: Int) = chatRules(v).filter { it.alerts }.getOrNull(slot - 1)
        return (1..3).flatMap { slot ->
            listOf(
                Rule(from, "chat_ruleset.rule_${slot}_pattern", { v, _, _ -> hidden(v, slot)?.pattern ?: SKIP }),
                Rule(from, "chat_ruleset.rule_${slot}_replacement", { v, _, _ -> if (hidden(v, slot) != null) "" else SKIP }),
                Rule(from, "chat_ruleset.notify_${slot}_pattern", { v, _, _ -> alerting(v, slot)?.pattern ?: SKIP }),
                Rule(from, "chat_ruleset.notify_${slot}_regex", { v, _, _ -> if (alerting(v, slot) != null) true else SKIP }),
                Rule(from, "chat_ruleset.notify_${slot}_title", { v, _, _ -> alerting(v, slot)?.title ?: SKIP }),
                Rule(from, "chat_ruleset.notify_${slot}_sound", { v, _, _ -> alerting(v, slot)?.sound ?: SKIP }),
            )
        } + Rule(from, "chat_ruleset.rules", { v, src, context ->
            joinedChatRules(context, gsmChatRules(v).map { it.copy(enabled = isOn(src, "chatRules")) })
        })
    }

    private fun gsmChatRules(data: Any?): List<ChatRule> {
        val rules = chatRules(data)
        val alerting = rules.filter { it.alerts }.map { it.whole.copy(action = RuleAction.ALERT, text = it.title.trim(), sound = it.sound) }
        return rules.filter { it.hides }.map { it.whole } + alerting
    }

    private val hidesNightVision: Convert = { v, src, _ ->
        if (isOn(src, "fullbright") && src["fullbright.mode"] != "Potion" && v == true) true else SKIP
    }

    private fun announcesSimon(src: SourceValues): Boolean =
        isOn(src, "deviceSolvers") && listOf("simonSays", "simonProgressSend").all { src["deviceSolvers.$it"] == true }

    private fun whileOn(key: String, convert: Convert): Convert = { v, src, context ->
        if (isOn(src, key)) convert(v, src, context) else SKIP
    }

    private val invalidSoundChars = Regex("[,=*]")
    private val blockedSounds: Convert = { v, _, _ ->
        val ids = list(v, "custom")
            .filterIsInstance<String>()
            .map(String::trim)
            .filter { it.isNotEmpty() && !invalidSoundChars.containsMatchIn(it) }
        if (ids.isNotEmpty()) ids.joinToString(", ") else SKIP
    }

    private fun wardrobeSlots(): List<Rule> {
        known("wardrobeKeybinds.style", "Simple")
        return (1..9).flatMap { slot ->
            listOf(
                Rule("wardrobeKeybinds.style", "wardrobe_keybinds.equip_$slot", { v, _, _ ->
                    if (v == "Simple") "key.keyboard.$slot" else SKIP
                }),
                Rule(known("wardrobeKeybinds.custom$slot", UNBOUND), "wardrobe_keybinds.equip_$slot", { v, src, _ ->
                    if (src["wardrobeKeybinds.style"] == "Custom") keyOf(v) ?: SKIP else SKIP
                }),
            )
        }
    }

    private fun chatWaypointChannel(src: SourceValues): String? = when {
        src["chatWaypoints.partyEnabled"] == true -> "party"
        src["chatWaypoints.allEnabled"] == true -> "all"
        else -> null
    }

    private val chatWaypointChannelsTable = listOf("partyEnabled" to "Party", "allEnabled" to "All Chat")

    private fun chatWaypointChannels(): List<Rule> {
        val channels: Convert = { _, src, _ ->
            chatWaypointChannelsTable.filter { (toggle, _) -> src["chatWaypoints.$toggle"] == true }.map { it.second }.ifEmpty { SKIP }
        }
        return chatWaypointChannelsTable.map { (toggle, _) -> Rule("chatWaypoints.$toggle", "waypoints.chat_channels", channels) }
    }

    private fun chatWaypointSetting(
        name: String,
        partyFallback: Any?,
        allFallback: Any?,
        to: String,
        convert: Convert,
    ): List<Rule> = listOf("party" to partyFallback, "all" to allFallback).map { (channel, fallback) ->
        Rule(known("chatWaypoints.$channel$name", fallback), to, { v, src, context ->
            if (chatWaypointChannel(src) == channel) convert(v, src, context) else SKIP
        })
    }

    private val dianaWarpsTable = listOf(
        Triple("hubToggle", true, "hub"),
        Triple("castleToggle", false, "castle"),
        Triple("wizardToggle", true, "wizard"),
        Triple("cryptToggle", false, "crypt"),
        Triple("stonksToggle", true, "stonks"),
        Triple("daToggle", false, "da"),
        Triple("museumToggle", true, "museum"),
    )

    private fun dianaWarps(): List<Rule> {
        for ((toggle, fallback, _) in dianaWarpsTable) known("dianaSolver.$toggle", fallback)
        val owned: Convert = { _, src, _ ->
            dianaWarpsTable.filter { (toggle, _, _) -> src["dianaSolver.$toggle"] == true }.map { it.third }
        }
        return dianaWarpsTable.map { (toggle, _, _) -> Rule("dianaSolver.$toggle", "diana.warps", owned) }
    }

    private val terminalsTable = listOf(
        "panes" to "Correct Panes",
        "colors" to "Change Colors",
        "inOrder" to "Click in Order",
        "startsWith" to "Starts With",
        "select" to "Select All",
    )

    private fun solvedTerminals(): List<Rule> {
        for ((toggle, _) in terminalsTable) known("terminalSolvers.$toggle", false)
        val solved: Convert = { _, src, _ ->
            terminalsTable.filter { (toggle, _) -> src["terminalSolvers.$toggle"] == true }.map { it.second }
        }
        return terminalsTable.map { (toggle, _) -> Rule("terminalSolvers.$toggle", "terminal_solvers.solved_terminals", solved) }
    }

    private const val VANILLA_SWING_TICKS = 6.0

    private val swingSpeed: Convert = { v, _, _ ->
        val ticks = finiteNumber(v)
        if (ticks != null && ticks > 0.0) VANILLA_SWING_TICKS / ticks else SKIP
    }

    private val experiments = listOf("chronomatron", "ultrasequencer", "superpairs")
    private val clickOrderExperiments = listOf("chronomatron", "ultrasequencer")

    private fun experimentSolver(): List<Rule> {
        for (experiment in experiments) known("experimentSolver.$experiment", false)
        fun solves(src: SourceValues, solved: List<String>) =
            isOn(src, "experimentSolver") && solved.any { src["experimentSolver.$it"] == true }
        return listOf(
            Rule("experimentSolver", "experiment_solvers", { _, src, _ -> solves(src, experiments) }),
            Rule("experimentSolver", "experiment_solvers.block_wrong", { _, src, _ -> solves(src, clickOrderExperiments) }),
        )
    }

    private fun melodyProgressText(percent: String): Convert = { v, src, context ->
        (partyText(v, src, context) as? String)?.replace("{percent}", percent) ?: SKIP
    }

    private fun scoreAlert(title: String, send: String, to: String): Rule =
        value("scoreCalculator", title, false, to) { _, src, _ ->
            isOn(src, "scoreCalculator") && listOf(title, send).any { src["scoreCalculator.$it"] == true }
        }

    private fun scoreMessage(send: String, message: String, fallback: String, to: String): Rule =
        value("scoreCalculator", message, fallback, to) { v, src, context ->
            if (isOn(src, "scoreCalculator") && src["scoreCalculator.$send"] == true) partyText(v, src, context) else SKIP
        }

    private val classColors = listOf(
        Triple("healer", 0xFFFFAA00, "healer_color"),
        Triple("mage", 0xFF1793C4, "mage_color"),
        Triple("bers", 0xFFE7413C, "berserk_color"),
        Triple("arch", 0xFF4A14B7, "archer_color"),
        Triple("tank", 0xFF00AA00, "tank_color"),
    )

    private val chimes = listOf("itemsToggle", "chestToggle", "essenceToggle", "batToggle", "leverToggle")

    private fun secretChime(): List<Rule> {
        for (chime in chimes) known("secretChime.$chime", false)
        fun chimesOn(src: SourceValues) = isOn(src, "secretChime") && chimes.any { src["secretChime.$it"] == true }
        return listOf(
            Rule("secretChime", "secret_clicks", { _, src, _ -> if (chimesOn(src)) true else SKIP }),
            Rule("secretChime", "secret_clicks.secret_chime", { _, src, _ -> chimesOn(src) }),
        )
    }

    private val invincibilityTimersTable = listOf(
        "bonzoMaskTimerElement" to "bonzo mask",
        "spiritMaskTimerElement" to "spirit mask",
        "phoenixPetTimerElement" to "phoenix pet",
    )

    private fun invincibilityTimers(): List<Rule> {
        val keys = invincibilityTimersTable.map { it.first }
        val items: Convert = { _, src, _ ->
            invincibilityTimersTable.filter { (key, _) -> elementShown(src, key) }.map { it.second }
        }
        return keys.map { shown(it, "invincibility_hud") } +
            keys.map { Rule(it, "invincibility_hud.shown_items", items) } +
            position(keys, "invincibility_hud.hud")
    }

    private val systemElements = listOf("fpsElement", "pingElement", "dayElement", "clockElement")
    private val lagElements = listOf("tpsElement", "lagMeterElement")
    private val slayerElements = listOf("slayerHealthElement", "slayerTimerElement")
    private val goldorElements = listOf("goldorTickTimerElement", "terminalStartTimerElement")
    private val bossTimerElements = goldorElements + listOf("padTimerElement", "spiritBearTimerElement")

    override val rules: List<Rule> = buildList {
        addAll(core("slotBinding", "slot_binding"))
        add(bind("slotBinding", "keybind", "slot_binding.bind_key"))
        add(color("slotBinding", "boundColor", 0xFF00FFFF, "slot_binding.bound_color"))
        add(value("hotbarSwap", "override", 8.0, "slot_binding.last_column_slot") { v, _, _ ->
            val slot = finiteNumber(v)
            if (slot != null && slot in 1.0..8.0) slot else SKIP
        })

        addAll(core("slotLocking", "slot_lock"))
        add(bind("slotLocking", "keybind", "slot_lock.lock_key"))
        add(color("slotLocking", "color", 0x54FFFF55, "slot_lock.lock_color"))
        add(value("slotLocking", "overlay", true, "slot_lock.lock_style", Converters.ifTrue("tint")))

        addAll(core("priceTooltips", "item_value_tooltip"))
        add(flag("priceTooltips", "auction", false, "item_value_tooltip.lowest_bin"))
        add(flag("priceTooltips", "bazaar", false, "item_value_tooltip.bazaar"))
        add(flag("priceTooltips", "npc", false, "item_value_tooltip.npc_sell_price"))
        add(flag("priceTooltips", "craftCost", false, "item_value_tooltip.craft_cost"))
        add(flag("priceTooltips", "mote", false, "item_value_tooltip.motes_price"))
        add(flag("priceTooltips", "pricePaid", false, "price_paid"))

        add(flag("infoTooltips", "createdDate", false, "item_value_tooltip.obtained_date"))
        add(flag("infoTooltips", "dungeonQuality", false, "dungeon_item_helpers.quality_tooltip"))
        addAll(flagOn("infoTooltips", "hexColor", false, "tooltip_info", "dye_hex"))
        addAll(flagOn("infoTooltips", "skyblockId", false, "item_data_copy", "id_in_tooltip"))
        addAll(flagOn("infoTooltips", "museumDonated", false, "museum_overlay", "donated_tooltip"))

        addAll(core("wardrobeKeybinds", "wardrobe_keybinds"))
        add(flag("wardrobeKeybinds", "noUnequip", false, "wardrobe_keybinds.prevent_unequip"))
        addAll(wardrobeSlots())

        addAll(core("chatWaypoints", "waypoints"))
        add(value("chatWaypoints", "partyEnabled", false, "waypoints.read_chat") { _, src, _ -> chatWaypointChannel(src) != null })
        add(value("chatWaypoints", "allEnabled", false, "waypoints.read_chat") { _, src, _ -> chatWaypointChannel(src) != null })
        addAll(chatWaypointChannels())
        addAll(chatWaypointSetting("Duration", 120.0, 60.0, "waypoints.chat_lifetime", Converters.num))
        addAll(chatWaypointSetting("ClearOnArrive", false, false, "waypoints.remove_on_arrival", Converters.bool))
        addAll(chatWaypointSetting("Color", 0xAA5555FF.toInt(), 0xAA55FFFF.toInt(), "waypoints.color", argbColor))

        addAll(core("etherwarpOverlay", "teleport_overlay"))
        add(value("etherwarpOverlay", "highlightStyle", "Filled", "teleport_overlay.box_style", Converters.map(mapOf("Filled" to "Filled", "Outline" to "Outline", "Both" to "Both"))))
        addAll(styledColor("etherwarpOverlay", "highlightStyle", "Filled", "outlineCorrect", 0xFF00FF00, "fillCorrect", 0x7F00FF00, "teleport_overlay.color"))
        addAll(styledColor("etherwarpOverlay", "highlightStyle", "Filled", "outlineWrong", 0xFFFF0000, "fillWrong", 0x7FFF0000, "teleport_overlay.fail_color"))
        add(value("etherwarpOverlay", "fillCorrect", null, "teleport_overlay.fill_alpha") { v, _, _ ->
            finiteNumber(v)?.let { ((it.toLong().toInt() ushr 24) / 255.0) * 100.0 } ?: SKIP
        })
        add(flag("etherwarpOverlay", "doSound", false, "teleport_overlay.custom_sound"))
        add(value("etherwarpOverlay", "sound", "minecraft:block.note_block.pling", "teleport_overlay.sound_id", Converters.text))
        add(value("etherwarpOverlay", "volume", 1.0, "teleport_overlay.sound_volume", Converters.num))
        add(value("etherwarpOverlay", "pitch", 1.0, "teleport_overlay.sound_pitch", Converters.num))

        addAll(core("fullbright", "fullbright"))
        add(value("fullbright", "mode", "Ambient", "fullbright.mode", Converters.text))

        addAll(core("noRender", "no_render"))
        add(flag("noRender", "explosions", false, "no_render.particles[Explosions]"))
        add(flag("noRender", "emptyTooltips", false, "no_render.menus[Blank Tooltips]"))
        add(flag("noRender", "fireOverlay", false, "no_render.overlays[Fire]"))
        add(flag("noRender", "effectDisplay", false, "no_render.overlays[Status Effect Icons]"))
        add(flag("noRender", "effectDisplay", false, "no_render.menus[Effects in Inventory]"))
        add(flag("noRender", "recipeBook", false, "no_render.menus[Recipe Book Button]"))
        add(flag("noRender", "selectedItemName", false, "no_render.overlays[Held Item Name]"))
        add(flag("noRender", "deadEntities", false, "no_render.world[Dying Mobs]"))
        add(flag("noRender", "lightning", false, "no_render.world[Lightning]"))
        add(flag("noRender", "fallingBlocks", false, "no_render.world[Falling Blocks]"))
        add(flag("noRender", "entityFire", false, "no_render.world[Fire on Entities]"))
        add(flag("noRender", "nausea", false, "no_render.overlays[Nausea and Portal Wobble]"))
        add(flag("noRender", "expOrbs", false, "no_render.world[Exp Orbs]"))
        add(flag("noRender", "stuckArrows", false, "no_render.players[Stuck Arrows and Stingers]"))
        add(value("noRender", "breakParticles", false, "no_render.particle_types", whileOn("noRender", hidesBlockParticles)))
        addAll(STATUS_BAR_SECTIONS.rules(known("noRender.foodBar", false), listOf("hide[Hunger]"), whileOn("noRender", Converters.ifTrue(true))))
        add(value("fullbright", "noEffect", false, "no_render", hidesNightVision))
        add(value("fullbright", "noEffect", false, "no_render.overlays[Night Vision]", hidesNightVision))
        addAll(part("instantFog", "no_render", "overlays[Water Fog Fade]"))

        addAll(core("partyCommands", "party_commands"))
        addAll(neverHad("partyCommands", "party_commands", "ping", "help"))
        add(value("partyCommands", "prefixes", "! ?", "party_commands.prefix") { v, _, _ ->
            val str = (v as? String)?.trim()
            if (str.isNullOrEmpty()) SKIP else str.split(Regex("\\s+")).firstOrNull()?.takeIf(String::isNotEmpty) ?: SKIP
        })
        add(flag("partyCommands", "dt", false, "party_commands.downtime"))
        add(value("partyCommands", "coords", "Disabled", "party_commands.coordinates") { v, src, _ ->
            isOn(src, "partyCommands") && v == "Automatic"
        })

        addAll(core("viewmodel", "viewmodel"))
        add(flag("viewmodel", "noHaste", false, "viewmodel.ignore_haste"))
        add(value("viewmodel", "speed", 0.0, "viewmodel.swing_speed", swingSpeed))
        add(value("viewmodel", "offsetX", 0.0, "viewmodel.offset_x", Converters.num))
        add(value("viewmodel", "offsetY", 0.0, "viewmodel.offset_y", Converters.num))
        add(value("viewmodel", "offsetZ", 0.0, "viewmodel.offset_z", Converters.num))
        add(value("viewmodel", "rotX", 0.0, "viewmodel.rotate_x", Converters.num))
        add(value("viewmodel", "rotY", 0.0, "viewmodel.rotate_y", Converters.num))
        add(value("viewmodel", "rotZ", 0.0, "viewmodel.rotate_z", Converters.num))
        add(value("viewmodel", "swingX", 1.0, "viewmodel.swing_x", Converters.num))
        add(value("viewmodel", "swingY", 1.0, "viewmodel.swing_y", Converters.num))
        add(value("viewmodel", "swingZ", 1.0, "viewmodel.swing_z", Converters.num))
        add(flag("viewmodel", "applyToHand", false, "viewmodel.apply_to_fist"))
        val viewmodelScaleY = known("viewmodel.scaleY", 1.0)
        val viewmodelScaleZ = known("viewmodel.scaleZ", 1.0)
        add(value("viewmodel", "scaleX", 1.0, "viewmodel.scale") { v, src, _ ->
            val sx = finiteNumber(v)
            val sy = finiteNumber(src[viewmodelScaleY])
            val sz = finiteNumber(src[viewmodelScaleZ])
            if (sx != null && sx == sy && sx == sz) sx else SKIP
        })
        addAll(part("instantSneak", "viewmodel", "fast_crouch"))

        addAll(core("customKeybinds", "command_hotkeys"))
        addAll(core("commandShortcuts", "command_aliases"))
        addAll(core("inventoryButtons", "inventory_buttons"))
        add(bind("inventoryButtons", "addButtonKey", "inventory_buttons.edit_key"))
        add(value("inventoryButtons", "data", null, "inventory_buttons.only_inventory") { v, _, _ ->
            val buttons = list(v, "buttons").mapNotNull(::asMap)
            if (buttons.isNotEmpty()) buttons.all { it["inventoryOnly"] == true } else SKIP
        })

        add(Rule("chatRules", "chat_ruleset", Converters.ifTrue(true)))
        add(joined("chatRules", "chat_ruleset.notifications"))
        add(joined("chatRules", "chat_ruleset.message_rules"))
        addAll(chatRuleSlots())

        addAll(CHAT_TOOL_SECTIONS.rules("chatTweaks", emptyList()))
        add(bind("chatTweaks", "copyKey", "chat_tools.copy_key"))
        add(flag("chatTweaks", "keepHistory", false, "chat_tools.keep_on_disconnect"))
        val chatExtraLines = known("chatTweaks.extraLines", false)
        add(value("chatTweaks", "lines", 1000.0, "chat_tools.history_lines") { v, src, _ ->
            val n = finiteNumber(v)
            if (isOn(src, "chatTweaks") && src[chatExtraLines] == true && n != null) n else SKIP
        })

        addAll(core("itemProtection", "item_protection"))
        add(bind("itemProtection", "uuidKey", "item_protection.protect_key"))
        add(flag("itemProtection", "protectStarred", false, "item_protection.protect_starred"))
        add(flag("itemProtection", "protectRarityUpgraded", false, "item_protection.protect_recombobulated"))
        val protectValue = known("itemProtection.protectValue", false)
        add(value("itemProtection", "protectValueMin", 5_000_000.0, "item_protection.value_threshold_millions") { v, src, _ ->
            val n = finiteNumber(v)
            if (n == null) {
                SKIP
            } else if (isOn(src, "itemProtection") && src[protectValue] == true) {
                n / 1_000_000.0
            } else {
                0.0
            }
        })
        addAll(part("noGhostPlace", "item_protection", "no_ghost_place"))
        addAll(part("noAbilityPlace", "item_protection", "no_ghost_place"))
        addAll(part("noSkullPlace", "item_protection", "block_skyblock_skulls"))

        addAll(core("skillTracker", "skill_progress"))
        add(shownOnly("skillTrackerElement", "skill_progress"))
        addAll(position(listOf("skillTrackerElement"), "skill_progress.hud"))

        addAll(clientTweak("noLoadingScreen", "skip_loading_screens", "skip_world_loading"))
        addAll(clientTweak("noFrontPerspective", "camera", "skip_front_camera"))
        addAll(part("middleClickFix", "input_tweaks", "middle_click_fix"))
        addAll(part("hotbarScrollLock", "input_tweaks", "no_hotbar_wrap"))
        addAll(part("noCursorReset", "input_tweaks", "save_cursor"))
        add(value("noCursorReset", "clearTicks", 200.0, "input_tweaks.cursor_window") { v, _, _ ->
            val n = finiteNumber(v)
            if (n != null) (if (n > 0.0) n * 50.0 else 3000.0) else SKIP
        })
        val tooltipScaleMode = known("tooltipScale.mode", "Dynamic")
        add(Rule("tooltipScale", "input_tweaks", { v, src, _ ->
            if (v == true && src[tooltipScaleMode] == "Custom") true else SKIP
        }))
        add(value("tooltipScale", "scale", 1.0, "input_tweaks.tooltip_scale") { v, src, _ ->
            val n = finiteNumber(v)
            if (isOn(src, "tooltipScale") && src[tooltipScaleMode] == "Custom" && n != null) n else SKIP
        })

        addAll(clientTweak("unfocusedTweaks", "unfocused"))
        add(flag("unfocusedTweaks", "muteSounds", false, "client_tweaks.mute_audio"))
        add(flag("unfocusedTweaks", "limitFps", false, "client_tweaks.limit_fps"))
        add(value("unfocusedTweaks", "fpsLimit", 20.0, "client_tweaks.fps_limit") { v, _, _ ->
            val n = finiteNumber(v)
            if (n != null && n > 0.0) n else SKIP
        })

        add(value("recipeLookup", "bind", null, "item_list.recipe_key") { v, src, context ->
            if (isOn(src, "recipeLookup")) boundKey(v, src, context) else SKIP
        })

        addAll(core("autoRequeue", "auto_requeue"))
        add(value("autoRequeue", "delay", 100.0, "auto_requeue.delay_sec", Converters.scale(1.0 / 20.0)))

        addAll(core("soundBlocker", "sound_blocker"))
        add(value("soundBlocker", "data", null, "sound_blocker.sounds", blockedSounds))
        addAll(flagOn("soundBlocker", "angryEnderman", false, "slayer_cleanup", "muted[Enderman]"))
        addAll(flagOn("soundBlocker", "reindrakeGifts", false, "fishing_cleanup", "mute_reindrake_gifts"))
        add(flag("soundBlocker", "composter", false, "composter_menu.mute_composter_sounds"))
        addAll(part("muteEnderman", "slayer_cleanup", "muted[Enderman]"))
        addAll(part("muteDrake", "fishing_cleanup", "mute_reindrake_gifts"))

        addAll(experimentSolver())
        add(flag("experimentSolver", "superpairs", false, "experiment_solvers.superpairs_items"))
        add(flag("experimentSolver", "superpairs", false, "experiment_solvers.superpairs_highlights"))
        addAll(part("calendarDate", "tooltip_info", "countdown_ends"))
        addAll(part("dianaSolver", "diana", "burrows[Spade Guess]", "burrows[Burrow Waypoints]"))
        add(color("dianaSolver", "guessColor", 0xAAFFFFFF, "diana.guess_color"))
        add(color("dianaSolver", "treasureColor", 0xAAFFAA00, "diana.treasure_color"))
        add(color("dianaSolver", "enemyColor", 0xAAFF5555, "diana.mob_color"))
        add(color("dianaSolver", "startColor", 0xAA55FF55, "diana.start_color"))
        add(bind("dianaSolver", "warpKey", "diana.warp_key"))
        addAll(dianaWarps())
        addAll(part("hoppitySolver", "hoppitys_hunt", "egg_locator"))
        addAll(part("beaconTuningSolver", "galatea", "tuner_solver"))
        addAll(core("anvilHelper", "anvil_helper", "anvil_helper.highlight_matches"))
        addAll(part("activePetHighlight", "pet_extras", "active_highlight"))

        addAll(core("rareAnnounce", "sea_creature_alert"))
        add(flag("rareAnnounce", "title", false, "sea_creature_alert.rare"))
        add(flag("rareAnnounce", "sound", false, "sea_creature_alert.sound"))
        addAll(neverHad("rareAnnounce", "sea_creature_alert", "double_hook", "highlight_rare", "kill_time", "show_health_hud"))
        addAll(part("rareGlow", "sea_creature_alert", "highlight_rare"))
        addAll(neverHad("rareGlow", "sea_creature_alert", "rare", "double_hook", "kill_time", "show_health_hud"))
        addAll(part("radarSolver", "fishing_spots", "radar_guess"))

        addAll(part("invisibugHighlight", "shard_mob_highlights", "mobs[Invisibug]"))
        addAll(part("cinderbatHighlight", "shard_mob_highlights", "mobs[Cinderbat]"))
        addAll(part("fusionKeybinds", "hunting_menus"))
        add(bind("fusionKeybinds", "repeat", "hunting_menus.repeat_fusion_key"))
        add(bind("fusionKeybinds", "confirm", "hunting_menus.confirm_fusion_key"))
        addAll(part("lassoAlert", "lasso_timer", "lasso_reel_alert"))
        addAll(part("shardTracker", "hunting_tracker", "shard_tracker"))
        add(shownOnly("shardTrackerElement", "hunting_tracker"))
        addAll(position(listOf("shardTrackerElement"), "hunting_tracker.shard_hud"))

        addAll(core("deviceSolvers", "device_solvers"))
        add(flag("deviceSolvers", "simonSays", false, "device_solvers.solvers[Simon Says]"))
        add(flag("deviceSolvers", "simonBlockWrong", false, "device_solvers.simon_block_wrong"))
        add(value("deviceSolvers", "simonProgressSend", false, "device_solvers.simon_announce") { _, src, _ -> announcesSimon(src) })
        add(value("deviceSolvers", "simonResetMsg", "/pc Simon Says Reset", "device_solvers.simon_break_party") { v, src, context ->
            announcesSimon(src) && partyText(v, src, context) is String
        })
        add(color("deviceSolvers", "simonFirstFill", 0x7F55FF55, "device_solvers.next_color"))
        add(color("deviceSolvers", "simonSecondFill", 0x7FFFAA00, "device_solvers.second_color"))
        add(color("deviceSolvers", "simonThirdFill", 0x7FFF5555, "device_solvers.later_color"))
        add(flag("deviceSolvers", "arrowAlign", false, "device_solvers.solvers[Arrow Align]"))
        add(flag("deviceSolvers", "sharpshooter", false, "device_solvers.solvers[Arrows Device]"))
        add(flag("deviceSolvers", "sharpDoneAlert", false, "device_solvers.arrows_complete_alert"))
        add(color("deviceSolvers", "sharpTargetColor", 0xFF55FF55, "device_solvers.arrows_target_color"))
        add(color("deviceSolvers", "sharpHitColor", 0xFFFF5555, "device_solvers.arrows_marked_color"))

        addAll(part("starredMobHighlight", "dungeon_highlights", "highlights[Starred Mobs and Fels]"))
        add(value("starredMobHighlight", "style", "Outline", "dungeon_highlights.filled") { v, src, context ->
            if (isOn(src, "starredMobHighlight")) filledStyle(v, src, context) else SKIP
        })
        addAll(styledColor("starredMobHighlight", "style", "Outline", "color", 0xFF00FFFF, "fillColor", 0x7F00FFFF, "dungeon_highlights.starred_color"))
        addAll(part("minibossHighlight", "dungeon_highlights", "highlights[Minibosses]"))
        addAll(styledColor("minibossHighlight", "style", "Outline", "color", 0xFFFFFF00, "fillColor", 0x7FFFFF00, "dungeon_highlights.miniboss_color"))
        addAll(part("secretBatHighlight", "dungeon_highlights", "highlights[Secret Bats]"))
        addAll(styledColor("secretBatHighlight", "style", "Outline", "color", 0xFF55FF55, "fillColor", 0x7F55FF55, "dungeon_highlights.bat_color"))
        addAll(part("witherKeyHighlight", "dungeon_highlights", "highlights[Dropped Keys]"))
        add(color("witherKeyHighlight", "color", null, "dungeon_highlights.key_color"))
        addAll(part("dungeonKeyAlert", "dungeon_boss", "key_alerts"))

        addAll(core("leapOverlay", "spirit_leap"))
        add(bind("leapOverlay", "firstKey", "spirit_leap.slot_1"))
        add(bind("leapOverlay", "secondKey", "spirit_leap.slot_2"))
        add(bind("leapOverlay", "thirdKey", "spirit_leap.slot_3"))
        add(bind("leapOverlay", "fourthKey", "spirit_leap.slot_4"))
        addAll(part("leapMessage", "spirit_leap", "party_chat"))
        add(Rule("leapMessage", "spirit_leap.vanilla_menu", { v, src, _ -> if (v == true && !isOn(src, "leapOverlay")) true else SKIP }))
        add(value("leapMessage", "message", "/pc Leaped to {name}!", "spirit_leap.party_message", partyText))

        addAll(core("terminalSolvers", "terminal_solvers", "terminal_solvers.block_wrong"))
        addAll(solvedTerminals())
        add(color("terminalSolvers", "panesColor", 0xFF5CA0BF, "terminal_solvers.solution_color"))
        add(flag("terminalSolvers", "inOrderDrawNumbers", false, "terminal_solvers.order_numbers"))
        add(flag("terminalSolvers", "soundOnClick", false, "terminal_solvers.click_sound"))
        addAll(part("melodyMessage", "terminal_times", "melody_announce"))
        add(value("melodyMessage", "msg", "/pc Melody Terminal start!", "terminal_times.melody_message", partyText))
        add(flag("melodyMessage", "progress", false, "terminal_times.melody_progress"))
        add(value("melodyMessage", "progressMsg", "/pc Melody {percent}", "terminal_times.melody_33_message", melodyProgressText("33%")))
        add(value("melodyMessage", "progressMsg", "/pc Melody {percent}", "terminal_times.melody_67_message", melodyProgressText("67%")))

        addAll(core("witherDragons", "m7_dragons"))
        add(flag("witherDragons", "alert", false, "m7_dragons.spawn_alert"))
        add(flag("witherDragons", "tracers", false, "m7_dragons.priority_tracer"))
        add(flag("witherDragons", "timer", false, "m7_dragons.spawn_timer_3d"))
        add(flag("witherDragons", "health", false, "m7_dragons.dragon_health"))
        add(flag("witherDragons", "trackIceSpray", false, "m7_dragons.ice_spray_alerts"))
        add(flag("witherDragons", "trackArrowHits", false, "m7_dragons.arrow_hits"))
        add(value("witherDragons", "stackType", "Disabled", "m7_dragons.statue_waypoints") { v, src, _ ->
            isOn(src, "witherDragons") && (v == "Simple" || v == "Advanced")
        })
        addAll(part("relicHighlight", "king_relics", "cauldron_waypoints"))

        addAll(part("spiritBowHighlight", "floor_boss_solvers", "spirit_bow_box"))
        addAll(part("terracottaTimer", "floor_boss_solvers", "terracotta_timers"))
        addAll(part("spiritBearTimer", "floor_boss_solvers", "spirit_bear_timer"))
        addAll(part("lividSolver", "floor_boss_solvers"))
        add(flag("lividSolver", "highlight", true, "floor_boss_solvers.livid_highlight"))
        add(flag("lividSolver", "title", true, "floor_boss_solvers.livid_title"))
        addAll(styledColor("lividSolver", "style", "Outline", "color", 0xFF00FF00, "fillColor", 0x7F00FF00, "floor_boss_solvers.livid_color"))

        addAll(core("mimicMessage", "mimic_detector", "mimic_detector.party_chat"))
        add(value("mimicMessage", "msg", "/pc Mimic Killed!", "mimic_detector.mimic_text", partyText))
        for (from in listOf(known("bonusScoreMessage.sendPrince", false), "princeMessage")) {
            val announces: Convert = { v, src, _ -> if (v == true && isOn(src, featureKey(from))) true else SKIP }
            add(Rule(from, "mimic_detector", announces))
            add(Rule(from, "mimic_detector.party_chat", announces))
        }
        add(value("bonusScoreMessage", "msgPrince", "/pc Prince Killed!", "mimic_detector.prince_text", partyText))
        add(value("princeMessage", "msg", "/pc Prince Killed!", "mimic_detector.prince_text", partyText))
        add(flag("bonusScoreMessage", "sendBat", false, "mimic_detector.bat_alerts"))
        add(value("bonusScoreMessage", "msgBat", "/pc Bat Killed!", "mimic_detector.bat_text", partyText))

        addAll(secretChime())
        addAll(part("quickClose", "secret_clicks", "any_key_closes_chest"))
        addAll(part("dungeonChestValue", "chest_profit", "reward_chest_profit"))
        addAll(part("croesusSolver", "chest_profit", "croesus_profit", "croesus_run_states"))
        addAll(part("dupeClassAlert", "dungeon_teammates", "dupe_class_alert"))
        addAll(part("classNametags", "dungeon_teammates", "class_name_tags", "class_prefix"))

        addAll(core("scoreCalculator", "dungeon_score"))
        add(scoreAlert("showTitle270", "sendMsg270", "dungeon_score.alert_s"))
        add(scoreAlert("showTitle300", "sendMsg300", "dungeon_score.alert_s_plus"))
        for (name in listOf("sendMsg270", "sendMsg300")) {
            add(Rule(known("scoreCalculator.$name", false), "dungeon_score.party_chat", { _, src, _ ->
                isOn(src, "scoreCalculator") && (src["scoreCalculator.sendMsg270"] == true || src["scoreCalculator.sendMsg300"] == true)
            }))
        }
        add(scoreMessage("sendMsg270", "msg270", "/pc 270", "dungeon_score.message_s"))
        add(scoreMessage("sendMsg300", "msg300", "/pc 300", "dungeon_score.message_s_plus"))
        add(shownOnly("dungeonScoreElement", "dungeon_score"))
        addAll(position(listOf("dungeonScoreElement"), "dungeon_score.position"))

        for ((name, fallback, to) in classColors) {
            add(color("classColors", name, fallback, "dungeon_class_colors.$to").copy(whenPaths = listOf("classColors")))
        }

        addAll(part("freshTimer", "kuudra_splits", "fresh_timer"))
        add(flag("freshTimer", "send", false, "kuudra_splits.announce_fresh"))
        add(shownOnly("freshToolsTimerElement", "kuudra_splits"))
        add(shownOnly("freshToolsTimerElement", "kuudra_splits.fresh_timer"))
        addAll(core("kuudraHitbox", "kuudra_hitbox"))
        add(color("kuudraHitbox", "color", 0xFFFFFF00, "kuudra_hitbox.kuudra_color"))
        addAll(core("kuudraWaypoints", "kuudra_waypoints"))
        add(color("kuudraWaypoints", "supplyColor", null, "kuudra_waypoints.supply_color"))
        add(color("kuudraWaypoints", "buildColor", null, "kuudra_waypoints.pile_color"))
        addAll(part("buildPileHighlight", "kuudra_waypoints", "build_piles"))
        add(color("buildPileHighlight", "color", 0x7FFF0000, "kuudra_waypoints.pile_color"))
        for (key in listOf("supplyHighlight", "dropOffHighlight")) add(Rule(key, "kuudra_waypoints", Converters.ifTrue(true)))
        addAll(anyOn(listOf("supplyHighlight", "dropOffHighlight"), "kuudra_waypoints.supply_waypoints"))
        add(color("supplyHighlight", "color", 0xAA00FFFF, "kuudra_waypoints.supply_color"))
        addAll(part("cratePriority", "kuudra_pearls", "crate_priority"))
        addAll(part("kuudraChestValue", "kuudra_profit", "reward_chest_profit"))
        add(value("kuudraChestValue", "petBonus", 0.0, "kuudra_profit.kuudra_pet_bonus", Converters.num))
        addAll(part("vesuviusSolver", "kuudra_profit", "vesuvius_solver"))

        addAll(bossPart("bossHighlight", "helpers[Inferno]", "highlights[Boss]", "inferno[Attunement Highlights]"))
        add(color("bossHighlight", "outlineColor", 0xFF00FFFF, "slayer.boss_color"))
        addAll(part("slayerMinibossHighlight", "slayer", "highlights[Minibosses]"))
        add(color("slayerMinibossHighlight", "outlineColor", 0xFF00FFFF, "slayer.miniboss_color"))
        addAll(part("slayerMinibossAlert", "slayer", "alerts[Miniboss]"))
        for (key in slayerElements) add(shownOnly(key, "slayer"))
        addAll(position(slayerElements, "slayer.boss_hud"))
        addAll(bossPart("pillarAlert", "helpers[Inferno]", "inferno[Attunements and Pillars]"))
        addAll(part("noAttunementSpam", "slayer_cleanup", "hidden[Attunement and Hellion Chat]"))
        addAll(part("noSlayerBossParticles", "slayer_cleanup", "hidden[Particles During Your Boss]"))
        addAll(questPart("killTimer", "chat_messages[Kill Time]"))
        addAll(questPart("spawnTimer", "chat_messages[Spawn Time]"))
        addAll(part("spawnAlert", "slayer"))
        add(Rule("spawnAlert", "slayer.alerts[Spawn and Kill]", Converters.ifTrue(true)))
        addAll(questPart("cocoonAlert", "quest_alerts[Cocoon]"))
        add(shownOnly("slayerCocoonTimerElement", "slayer"))
        add(shownOnly("slayerCocoonTimerElement", "slayer.quest_tracker").copy(merge = RuleMerge.COMBINE))
        add(shown("slayerCocoonTimerElement", "slayer.quest_alerts[Cocoon]"))
        addAll(bossPart("eggHitsDisplay", "helpers[Tarantula]", "tarantula[Egg Sac Hits]"))
        addAll(bossPart("beaconTracer", "helpers[Voidgloom]", "voidgloom[Beacons and Nukekubi]"))
        add(color("beaconTracer", "color", 0xFF00FFFF, "slayer.beacon_color"))
        addAll(bossPart("iceAlert", "helpers[Riftstalker]", "riftstalker[Holy Ice]"))
        addAll(bossPart("chaliceHighlight", "helpers[Riftstalker]"))
        addAll(bossPart("stakeAlert", "helpers[Riftstalker]"))

        addAll(part("abilityAlert", "pickaxe_ability", "ready_alert"))
        add(shownOnly("pickaxeAbilityTimerElement", "pickaxe_ability"))
        add(shown("pickaxeAbilityTimerElement", "pickaxe_ability.cooldown_hud"))
        add(joined("pickaxeAbilityTimerElement", "pickaxe_ability.ready_alert") { _, src, _ -> if (elementShown(src, "pickaxeAbilityTimerElement")) false else SKIP })
        addAll(position(listOf("pickaxeAbilityTimerElement"), "pickaxe_ability.cooldown"))
        addAll(part("corpseHighlight", "mineshaft", "corpse_waypoints"))
        addAll(core("scathaMining", "scatha"))
        add(flag("scathaMining", "alert", false, "scatha.spawn_alert"))
        add(flag("scathaMining", "cooldown", false, "scatha.cooldown_alert"))
        addAll(part("endNodeHighlight", "zealots_and_nodes", "ender_nodes"))
        addAll(styledColor("endNodeHighlight", "style", "Filled", "outlineColor", 0xFF00FF00, "color", 0xFF00FF00, "zealots_and_nodes.node_color"))
        addAll(part("gemstoneDesyncFix", "mining_qol", "gemstone_desync_fix"))
        addAll(part("breakResetFix", "mining_qol", "break_reset_fix"))
        addAll(part("commissionHighlight", "commission_waypoints", "highlight_done"))

        addAll(core("mouseLock", "farming_mouse_lock"))
        add(bind("mouseLock", "keybind", "farming_mouse_lock.lock_key"))
        addAll(PLOT_SECTIONS.rules(known("plotBorders.current", false), listOf("parts[Plot Border]"), { v, src, _ -> isOn(src, "plotBorders") && v == true }))
        add(color("plotBorders", "currentColor", 0xFF55FF55, "plots.border_color"))
        addAll(PEST_SECTIONS.rules("plotBorders", listOf("show[Infested Plot Waypoints]")))
        add(joined("plotBorders", "pests.show[Vacuum Trail Waypoint]", { v, src, _ -> v == true && src["vacuumSolver"] != false }))
        add(flag("plotBorders", "infested", false, "pests.show[Infested Plot Borders]").copy(merge = RuleMerge.COMBINE))
        add(color("plotBorders", "infestedColor", 0xFFFF5555, "pests.infested_color"))
        addAll(PEST_SECTIONS.rules("vacuumSolver", listOf("show[Vacuum Trail Waypoint]", "show[Infested Plot Waypoints]")))
        addAll(part("wateringHelper", "greenhouse_helper"))
        addAll(neverHad("wateringHelper", "greenhouse_helper", "mutation_spots", "growth_reminder", "dna_solver", "phantomleaf_solver"))
        add(flag("wateringHelper", "betterVisibility", true, "greenhouse_helper.water_labels"))
        add(flag("wateringHelper", "hideParticles", false, "greenhouse_helper.hide_watering_particles"))
        addAll(part("phantomleafSolver", "greenhouse_helper", "phantomleaf_solver"))

        for (key in systemElements) add(shown(key, "system_info_hud"))
        add(shown("fpsElement", "system_info_hud.show_fps"))
        add(shown("pingElement", "system_info_hud.show_ping"))
        add(shown("dayElement", "system_info_hud.show_day"))
        add(shown("clockElement", "system_info_hud.show_clock"))
        add(value("clockElement", "format24", false, "system_info_hud.clock_format", Converters.ifTrue("24 hour", "12 hour")))
        addAll(position(systemElements, "system_info_hud.system_hud"))

        for (key in lagElements) add(shown(key, "system_info_hud"))
        addAll(anyShown(lagElements, "system_info_hud.show_server_tps"))

        addAll(element("armorElement", "armor_hud", "armor_hud.hud"))
        addAll(element("inventoryElement", "inventory_hud", "inventory_hud.hud"))
        add(value("inventoryElement", "hideMode", "Disabled", "inventory_hud.hide_in_menus", Converters.map(mapOf("Disabled" to false, "Inventory" to true, "Any" to true))))
        add(value("inventoryElement", "hideInF3", false, "inventory_hud.hide_f3", Converters.bool))
        addAll(element("quiverElement", "quiver_hud", "quiver_hud.hud"))
        add(value("quiverElement", "onlyBow", true, "quiver_hud.only_with_bow", Converters.bool))
        addAll(element("petDisplayElement", "pet_hud", "pet_hud.hud"))
        addAll(element("dungeonMapElement", "dungeon_map", "dungeon_map.map_hud"))
        add(value("dungeonMapElement", "playerNameDisplayMode", "Disabled", "dungeon_map.player_names", Converters.map(mapOf("Always" to "always", "LeapOnly" to "holding leap", "Disabled" to "never"))))
        addAll(element("seaCreaturesElement", "barn_timer", "barn_timer.timer"))
        addAll(element("bobberElement", "bobber_timer", "bobber_timer.bobber_hud"))
        add(value("bobberElement", "timer", false, "bobber_timer.bobber_timer") { _, src, _ -> elementShown(src, "bobberElement") })
        addAll(element("fishingBagElement", "fishing_bait", "fishing_bait.bait_hud"))
        add(shown("fishingBagElement", "fishing_bait.bait_display"))
        add(shownOnly("bobbinTimeElement", "fishing_extras"))
        addAll(position(listOf("bobbinTimeElement"), "fishing_extras.bobbin_hud"))

        addAll(element("powerElement", "blessings_hud", "blessings_hud.hud"))
        add(Rule("powerElement", "blessings_hud.shown", { _, src, _ -> if (elementShown(src, "powerElement")) listOf("Power") else SKIP }))
        addAll(invincibilityTimers())

        for (key in bossTimerElements) add(shownOnly(key, "floor_boss_solvers"))
        addAll(anyShown(goldorElements, "floor_boss_solvers.goldor_timers"))
        add(shown("padTimerElement", "floor_boss_solvers.storm_pad_timer"))
        add(shown("spiritBearTimerElement", "floor_boss_solvers.spirit_bear_timer"))
        addAll(position(bossTimerElements, "floor_boss_solvers.boss_timer_hud"))
    }

    private val featureKeyPattern = Regex("^[a-z][A-Za-z0-9]*$")
    private const val DETECTION_MINIMUM = 3
    private val hudFrameSetting = Regex("\\.(added|shadow|hideInTablist|hideInF3|useBackground)$")

    private val ruleFeatureKeys = rules.mapTo(HashSet()) { featureKey(it.from) }

    private fun flatten(features: List<Pair<String, Map<String, Any?>>>): Map<String, Any?> {
        val values = LinkedHashMap<String, Any?>()
        for ((key, settings) in features) {
            values[key] = settings["enabled"] == true
            for ((name, setting) in settings) {
                if (name != "enabled") values["$key.$name"] = setting
            }
        }
        for ((path, fallback) in fallbacks) {
            if (featureKey(path) in values && path !in values) values[path] = fallback
        }
        return values
    }

    private fun shortcuts(data: Any?): List<PortableShortcut> {
        val out = mutableListOf<PortableShortcut>()
        for (raw in list(data, "shortcuts")) {
            val entry = asMap(raw) ?: continue
            val rawAlias = entry["shortcut"] as? String ?: continue
            val alias = rawAlias.trim().trimStart('/').trim()
            val command = commandOf(entry["message"]) ?: continue
            if (alias.isNotEmpty()) out += PortableShortcut(alias, command)
        }
        return out
    }

    private val modifierFree = setOf("Any", "None")

    private fun hotkeys(data: Any?): List<PortableHotkey> {
        val out = mutableListOf<PortableHotkey>()
        for (raw in list(data, "binds")) {
            val entry = asMap(raw) ?: continue
            if (entry["enabled"] == false || !unfiltered(entry)) continue
            val modifier = entry["modifier"]
            if (modifier is String && modifier !in modifierFree) continue
            val key = keyOf(entry["key"]) ?: continue
            val command = commandOf(entry["command"]) ?: continue
            if (key != UNBOUND) out += PortableHotkey(key, command)
        }
        return out
    }

    private fun usedEntries(data: Any?, name: String, command: String): List<Map<String, Any?>> =
        list(data, name).mapNotNull(::asMap).filter { it["enabled"] != false && (it[command] as? String)?.isNotBlank() == true }

    private const val INVENTORY_FRAME_W = 176.0
    private const val INVENTORY_FRAME_H = 166.0
    private const val SOURCE_BUTTON_SIZE = 20.0
    private const val BUTTON_SIZE = 18.0

    private data class Box(val left: Double, val top: Double, val width: Double, val height: Double)

    private fun overlaps(a: Box, b: Box): Boolean =
        a.left < b.left + b.width && a.left + a.width > b.left && a.top < b.top + b.height && a.top + a.height > b.top

    private fun skullHash(button: Map<String, Any?>): String? {
        val profile = asMap(asMap(button["stack"])?.get("components"))?.get("minecraft:profile")
        val stored = asList(asMap(profile)?.get("properties")).orEmpty().mapNotNull(::asMap).firstOrNull { it["name"] == "textures" }
        val textures = button["textures"] ?: stored?.get("value")
        return (textures as? String)?.let(SkullTextures::textureHash)
    }

    private fun inventoryButton(raw: Map<String, Any?>, command: String, screen: ImportScreenSize): PortableInventoryButton? {
        val rx = finiteNumber(raw["x"]) ?: return null
        val ry = finiteNumber(raw["y"]) ?: return null
        val rawScaleX = finiteNumber(raw["scaleX"])
        val rawScaleY = finiteNumber(raw["scaleY"])
        val scaleX = if (rawScaleX != null && rawScaleX > 0.0) rawScaleX else 1.0
        val scaleY = if (rawScaleY != null && rawScaleY > 0.0) rawScaleY else 1.0
        val frame = Box(
            left = truncate((screen.width - INVENTORY_FRAME_W) / 2.0),
            top = truncate((screen.height - INVENTORY_FRAME_H) / 2.0),
            width = INVENTORY_FRAME_W,
            height = INVENTORY_FRAME_H,
        )
        val width = truncate(SOURCE_BUTTON_SIZE * scaleX)
        val height = truncate(SOURCE_BUTTON_SIZE * scaleY)
        val left = truncate(rx * screen.width)
        var top = ry * screen.height
        if (raw["snapPosition"] != false && overlaps(Box(left, truncate(top), width, height), frame)) {
            val above = floor(frame.top - SOURCE_BUTTON_SIZE * scaleX) - 1.0
            val below = frame.top + frame.height
            top = if (abs(top - above) <= abs(top - below)) above else below
        }
        val size = if (scaleX == scaleY) {
            jsRound(BUTTON_SIZE * scaleX).coerceIn(InventoryButtonsLogic.MIN_SIZE.toDouble(), InventoryButtonsLogic.MAX_SIZE.toDouble())
        } else {
            BUTTON_SIZE
        }
        val box = Box(
            left = left + jsRound((width - size) / 2.0),
            top = truncate(top) + jsRound((height - size) / 2.0),
            width = size,
            height = size,
        )
        if (overlaps(box, frame)) return null
        val right = box.left + size / 2.0 > frame.left + frame.width / 2.0
        val bottom = box.top + size / 2.0 > frame.top + frame.height / 2.0
        val item = raw["model"] ?: asMap(raw["stack"])?.get("id")
        val icon = skullHash(raw) ?: (item as? String)?.trim()?.takeIf(String::isNotEmpty)?.lowercase(Locale.ROOT)
        val anchor = when {
            bottom && right -> ButtonAnchor.BOTTOM_RIGHT
            bottom -> ButtonAnchor.BOTTOM_LEFT
            right -> ButtonAnchor.TOP_RIGHT
            else -> ButtonAnchor.TOP_LEFT
        }
        return PortableInventoryButton(
            x = box.left - (if (right) frame.left + frame.width else frame.left),
            y = box.top - (if (bottom) frame.top + frame.height else frame.top),
            anchor = anchor,
            icon = icon,
            command = command,
            size = size.toInt(),
        )
    }

    private fun inventoryButtons(data: Any?, context: ConversionContext): List<PortableInventoryButton> {
        val out = mutableListOf<PortableInventoryButton>()
        for (raw in list(data, "buttons")) {
            val entry = asMap(raw) ?: continue
            val command = commandOf(entry["command"]) ?: continue
            inventoryButton(entry, command, context.screen)?.let(out::add)
        }
        return out
    }

    override fun read(file: SourceFile, registry: FeatureRegistry): Reading? {
        val json = asMap(file.json) ?: return null
        val features = mutableListOf<Pair<String, Map<String, Any?>>>()
        for ((k, v) in json) {
            val map = asMap(v) ?: return null
            features += k to map
        }
        if (!pathEndsWith(file.path, "nofrills/configuration.json")) {
            if (!features.all { (key, _) -> featureKeyPattern.matches(key) }) return null
            val ownCount = features.count { (key, _) -> key in ruleFeatureKeys && registry[key] == null }
            if (ownCount < DETECTION_MINIMUM) return null
        }
        return Reading(flatten(features))
    }

    override fun portable(values: SourceValues, context: ConversionContext): PortableData = PortableData(
        shortcuts = shortcuts(values["commandShortcuts.data"]),
        hotkeys = hotkeys(values["customKeybinds.data"]),
        inventoryButtons = inventoryButtons(values["inventoryButtons.data"], context),
    )

    override fun leftOut(values: SourceValues, context: ConversionContext): List<Pair<String, String>> {
        val moved = portable(values, context)
        val aliases = usedEntries(values["commandShortcuts.data"], "shortcuts", "message").count { (it["shortcut"] as? String)?.isNotBlank() == true }
        val binds = usedEntries(values["customKeybinds.data"], "binds", "command").count { keyOf(it["key"]) != UNBOUND }
        val buttons = usedEntries(values["inventoryButtons.data"], "buttons", "command").size
        return listOfNotNull(
            entriesLeftOut("commandShortcuts", "commandShortcuts.data", aliases, moved.shortcuts.size, "gsm shortcuts only run commands")
                .takeIf { isOn(values, "commandShortcuts") },
            entriesLeftOut("customKeybinds", "customKeybinds.data", binds, moved.hotkeys.size, "gsm hotkeys are one key that runs a command everywhere")
                .takeIf { isOn(values, "customKeybinds") },
            entriesLeftOut("inventoryButtons", "inventoryButtons", buttons, moved.inventoryButtons.size, "gsm buttons run a command and stay outside the inventory")
                .takeIf { isOn(values, "inventoryButtons") },
            chatRulesLeftOut("chatRules", context, gsmChatRules(values["chatRules.data"])).takeIf { isOn(values, "chatRules") },
        )
    }

    override fun ignoresUnmapped(path: String): Boolean = hudFrameSetting.containsMatchIn(path) || path.endsWith("Vanilla")
}
