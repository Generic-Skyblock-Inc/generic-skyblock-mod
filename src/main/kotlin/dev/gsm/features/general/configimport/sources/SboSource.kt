package dev.gsm.features.general.configimport.sources

import dev.gsm.core.feature.FeatureRegistry
import dev.gsm.features.general.configimport.ConfigSource
import dev.gsm.features.general.configimport.Convert
import dev.gsm.features.general.configimport.Converters
import dev.gsm.features.general.configimport.FISHING_EXTRA_SECTIONS
import dev.gsm.features.general.configimport.HudHelper
import dev.gsm.features.general.configimport.Reading
import dev.gsm.features.general.configimport.Rule
import dev.gsm.features.general.configimport.SKIP
import dev.gsm.features.general.configimport.SourceFile
import dev.gsm.features.general.configimport.SourceId
import dev.gsm.features.general.configimport.SourceValues
import dev.gsm.features.general.configimport.asList
import dev.gsm.features.general.configimport.asMap
import dev.gsm.features.general.configimport.finiteNumber
import dev.gsm.features.general.configimport.pathEndsWith
import java.util.Locale

internal object SboSource : ConfigSource {
    override val id = SourceId.SBO

    private const val OVERLAY_POSITION = "overlay."
    private const val VERSION_KEY = "rconfig:version"
    private const val DISABLED_SUBS_KEY = "sbo:disabledSubs"
    private const val SORTED_CATEGORIES_VERSION = 4.0

    private fun r(from: String, to: String, convert: Convert? = null, whenPaths: List<String> = emptyList()) =
        Rule(from, to, convert, whenPaths)

    private fun both(from: String, feature: String, setting: String): List<Rule> =
        listOf(r(from, feature), r(from, "$feature.$setting"))

    private val turnsOn = Converters.ifTrue(true)

    private fun dianaPart(from: String, setting: String): List<Rule> =
        listOf(r(from, "diana", turnsOn), r(from, "diana.$setting"))

    private fun selected(v: Any?): List<String> =
        asList(v)?.filterIsInstance<String>()?.map { it.lowercase(Locale.ROOT) }.orEmpty()

    private val gsmMobNames = mapOf(
        "inq" to "Minos Inquisitor",
        "manticore" to "Manticore",
        "king" to "King Minos",
        "sphinx" to "Sphinx",
    )

    private val mobNames: Convert = { v, _, _ ->
        if (v is List<*>) selected(v).mapNotNull { gsmMobNames[it] } else SKIP
    }

    private val ownedWarps: Convert = { v, _, _ ->
        if (v is List<*>) listOf("hub") + selected(v) else SKIP
    }

    private val gsmHiddenMessages = mapOf(
        "diana" to listOf("Ability cooldowns", "warping", "blocks in the way"),
        "autopet" to listOf("Autopet"),
        "implosion" to listOf("ability hit counts"),
        "sacks" to listOf("sack changes"),
        "kill_combo" to listOf("Kill combos"),
        "warping" to listOf("warping"),
    )

    private val gsmHiddenSpadeMessages = listOf("cooldown" to "Ability cooldowns", "blocks_in_way" to "blocks in the way")

    private fun picks(list: Any?, message: String): Boolean = list !is List<*> || message in selected(list)

    private fun hiddenInGsm(v: Any?, src: SourceValues): List<String> = selected(v).flatMap { group ->
        if (group == "spade") {
            gsmHiddenSpadeMessages.filter { (message, _) -> picks(src["hideSpadeMessages"], message) }.map { it.second }
        } else {
            gsmHiddenMessages[group].orEmpty()
        }
    }

    private val hiddenMessages: Convert = { v, src, _ -> hiddenInGsm(v, src).ifEmpty { SKIP } }

    private val hidesMessages: Convert = { v, src, _ ->
        if (v is List<*>) hiddenInGsm(v, src).isNotEmpty() else SKIP
    }

    private val hidesMobDigs: Convert = { v, src, _ ->
        if ("burrows" in selected(v) && picks(src["hideBurrowMessages"], "mob_dug")) true else SKIP
    }

    private fun trackerShown(mode: Any?): Boolean =
        mode is String && mode.isNotEmpty() && !mode.equals("off", ignoreCase = true)

    private val lootInTracker: Convert = { v, src, _ ->
        when {
            trackerShown(v) -> true
            trackerShown(src["mobTracker"]) -> false
            else -> SKIP
        }
    }

    private val spawnTitleTimes = listOf("rareMobTitleFadeInTime", "rareMobTitleStayTime", "rareMobTitleFadeOutTime")

    private val spawnTitleShown: Convert = { _, src, _ ->
        val ticks = spawnTitleTimes.mapNotNull { finiteNumber(src[it]) }
        if (ticks.isEmpty()) SKIP else src["rareMobSpawnTitle"] != false && ticks.any { it > 0.0 }
    }

    private val spadeTitleShown: Convert = { v, src, _ -> if (v is Boolean) src["spadeTitles"] != false && v else SKIP }

    private data class OverlayDefault(val x: Double, val y: Double, val scale: Double)

    private fun overlayPosition(defaults: OverlayDefault, shown: (SourceValues) -> Boolean = { true }): Convert = { v, src, _ ->
        val obj = asMap(v)
        val x = obj?.let { finiteNumber(it["x"]) }
        val y = obj?.let { finiteNumber(it["y"]) }
        if (obj == null || x == null || y == null || !shown(src)) {
            SKIP
        } else {
            val rawScale = finiteNumber(obj["scale"])
            val scale = if (rawScale != null && rawScale > 0.0) rawScale else 1.0
            if (x == defaults.x && y == defaults.y && scale == defaults.scale) SKIP else HudHelper.at(x, y, scale)
        }
    }

    private val topLeftTen = OverlayDefault(10.0, 10.0, 1.0)
    private val pickupLogDefault = OverlayDefault(5.0, 5.0, 1.0)
    private val loadoutKeysOn = listOf("loadoutKeybinds")
    private val chainEndTitleOn = listOf("showTitleWhenChainEnds")

    override val rules: List<Rule> = buildList {
        addAll(dianaPart("spadeGuess", "burrows[Spade Guess]"))
        addAll(dianaPart("arrowGuess", "burrows[Arrow Guess]"))
        addAll(dianaPart("closeBurrowDetection", "burrows[Burrow Waypoints]"))
        add(r("showBeaconBeam", "diana.burrows[Beacon Line]"))
        add(r("showTitleWhenChainEnds", "diana.burrows[Use Spade Reminder]", spadeTitleShown).copy(carriesOff = true))
        add(r("showTitleWhenFailure", "diana.burrows[Use Spade Reminder]", Converters.whenOn(spadeTitleShown, true), chainEndTitleOn))
        addAll(dianaPart("muteBuggedSpadeSounds", "hide[Spade Sounds]"))
        add(r("StartColor", "diana.start_color", Converters.opaqueColor))
        add(r("MobColor", "diana.mob_color", Converters.opaqueColor))
        add(r("TreasureColor", "diana.treasure_color", Converters.opaqueColor))
        add(r("ClosestGuessColor", "diana.guess_color", Converters.opaqueColor))
        add(r("RareMobColor", "diana.inquisitor_color", Converters.opaqueColor))
        add(r("guessWarpKey", "diana.warp_key", Converters.key))
        add(r("allowedWarps", "diana.warps", ownedWarps))
        addAll(dianaPart("sphinxSolver", "alerts[Sphinx Answer]"))
        addAll(dianaPart("HighlightRareMobs", "rare_mobs[Highlight]"))
        addAll(dianaPart("shareRareMob", "rare_mobs[Share Coordinates]"))
        add(r("ShareMobs", "diana.shared_mob_types", mobNames))
        addAll(dianaPart("receiveRareMob", "rare_mobs[Waypoints from Party]"))
        add(r("ReceiveMobs", "diana.received_mob_types", mobNames))
        add(r("rareMobTitleStayTime", "diana.rare_mobs[Popup]", spawnTitleShown).copy(carriesOff = true))
        add(r("lootTracker", "diana.tracker_lines[Loot]", lootInTracker))
        add(r("${OVERLAY_POSITION}Diana Loot", "diana.diana_hud", overlayPosition(topLeftTen) { trackerShown(it["lootTracker"]) }))
        add(r("${OVERLAY_POSITION}Diana Mobs", "diana.diana_hud", overlayPosition(topLeftTen) { trackerShown(it["mobTracker"]) }))

        add(r("hideMessages", "chat_filter", hidesMessages))
        add(r("hideMessages", "chat_filter.hide", hiddenMessages))
        add(r("hideMessages", "diana.hide[Common Mob Dig Messages]", hidesMobDigs))

        addAll(both("patcherWaypoints", "waypoints", "read_chat"))
        add(r("showBeaconBeam", "waypoints.beacon"))
        add(r("OtherWaypointColor", "waypoints.color", Converters.opaqueColor))

        addAll(FISHING_EXTRA_SECTIONS.rules("bobberOverlay", listOf("extras[Bobbin' Time]")))
        add(r("${OVERLAY_POSITION}bobberOverlay", "fishing_extras.bobbin_hud", overlayPosition(topLeftTen)))
        add(r("pickuplogOverlay", "item_pickup_log"))
        add(r("${OVERLAY_POSITION}pickuplog", "item_pickup_log.hud", overlayPosition(pickupLogDefault)))

        add(r("sendCoordsKey", "shortcuts.key_send_coords", Converters.key))

        add(r("loadoutKeybinds", "wardrobe_keybinds", Converters.ifTrue(true)))
        add(r("loadoutNextPageKey", "wardrobe_keybinds.next_page", Converters.key, loadoutKeysOn))
        add(r("loadoutPreviousPageKey", "wardrobe_keybinds.previous_page", Converters.key, loadoutKeysOn))
        for (slot in 1..12) add(r("loadout$slot", "wardrobe_keybinds.equip_$slot", Converters.key, loadoutKeysOn))
    }

    private val renamedSettings = mapOf(
        "dianaBurrowGuess" to "spadeGuess",
        "dianaBurrowDetect" to "closeBurrowDetection",
        "guessColor" to "ClosestGuessColor",
    )

    private val hideMessageSwitches = linkedMapOf(
        "dianaMessageHider" to "diana",
        "hideAutoPetMSG" to "autopet",
        "hideImplosionMSG" to "implosion",
        "hideSacksMSG" to "sacks",
    )

    private val oldSubSwitches: Map<String, Map<String, List<String>>> = mapOf(
        "Burrows" to mapOf(
            "Burrow Detection" to listOf("spadeGuess", "arrowGuess", "closeBurrowDetection"),
            "Guesses" to listOf("showTitleWhenChainEnds", "showTitleWhenFailure"),
            "Spade" to listOf("muteBuggedSpadeSounds"),
        ),
        "Waypoints" to mapOf(
            "Beacon Beam" to listOf("showBeaconBeam"),
            "Other Waypoints" to listOf("patcherWaypoints"),
        ),
        "Rare Mobs" to mapOf(
            "Sharing" to listOf("shareRareMob", "receiveRareMob"),
            "Highlight" to listOf("HighlightRareMobs"),
            "Sphinx" to listOf("sphinxSolver"),
        ),
        "Trackers" to mapOf(
            "Trackers" to listOf("lootTracker", "mobTracker"),
        ),
        "General" to mapOf(
            "Overlays" to listOf("bobberOverlay", "pickuplogOverlay"),
        ),
        "Keybinds" to mapOf(
            "Diana" to listOf("guessWarpKey", "sendCoordsKey"),
            "Loadouts" to listOf("loadoutKeybinds"),
        ),
    )

    private val subSwitches: Map<String, Map<String, List<String>>> = mapOf(
        "Burrows" to mapOf(
            "Guesses" to listOf("spadeGuess", "arrowGuess", "closeBurrowDetection"),
            "Spade" to listOf("muteBuggedSpadeSounds", "spadeTitles", "showTitleWhenChainEnds", "showTitleWhenFailure"),
            "Waypoints" to listOf("showBeaconBeam"),
        ),
        "Spade" to mapOf(
            "Spade Guess" to listOf("spadeGuess", "muteBuggedSpadeSounds"),
            "Titles" to listOf("spadeTitles", "showTitleWhenChainEnds", "showTitleWhenFailure"),
        ),
        "Rare Mobs" to oldSubSwitches.getValue("Rare Mobs") + ("Spawn Title" to listOf("rareMobSpawnTitle")),
        "Trackers" to oldSubSwitches.getValue("Trackers"),
        "Chat" to mapOf(
            "Chat Waypoints" to listOf("patcherWaypoints"),
        ),
        "Tools" to oldSubSwitches.getValue("General"),
        "Keybinds" to oldSubSwitches.getValue("Keybinds"),
    )

    private fun selectedTitles(v: Any?): List<String> = asList(v)?.filterIsInstance<String>().orEmpty()

    private fun switchOff(values: MutableMap<String, Any?>, setting: String) {
        if (values[setting] is Boolean) values[setting] = false else values.remove(setting)
    }

    private fun readCategory(
        values: MutableMap<String, Any?>, subs: Map<String, Map<String, List<String>>>, category: String, settings: Map<String, Any?>,
    ): List<String> {
        val switchedOff = mutableListOf<String>()
        for ((id, value) in settings) {
            when {
                id == DISABLED_SUBS_KEY -> {
                    for (title in selectedTitles(value)) switchedOff.addAll(subs[category]?.get(title).orEmpty())
                }
                value is Map<*, *> -> switchedOff.addAll(readCategory(values, subs, id, asMap(value)!!))
                else -> values[id] = value
            }
        }
        return switchedOff
    }

    private fun migrate(values: MutableMap<String, Any?>) {
        for ((old, current) in renamedSettings) {
            if (old !in values) continue
            if (current !in values) values[current] = values[old]
            values.remove(old)
        }
        val switches = hideMessageSwitches.keys.filter { it in values }
        if (switches.isNotEmpty() && "hideMessages" !in values) {
            values["hideMessages"] = switches.filter { values[it] == true }.map { hideMessageSwitches.getValue(it) }
        }
        for (id in switches) values.remove(id)
    }

    private fun configValues(json: Map<String, Any?>): Map<String, Any?> {
        val values = LinkedHashMap<String, Any?>()
        val switchedOff = mutableListOf<String>()
        val version = finiteNumber(json[VERSION_KEY]) ?: 0.0
        val subs = if (version < SORTED_CATEGORIES_VERSION) oldSubSwitches else subSwitches
        for ((category, settings) in json) {
            val map = asMap(settings)
            if (map != null) switchedOff.addAll(readCategory(values, subs, category, map))
        }
        migrate(values)
        for (setting in switchedOff) switchOff(values, setting)
        return values
    }

    private val configAnchors = listOf(
        "Burrows" to "spadeGuess",
        "Rare Mobs" to "shareRareMob",
        "Trackers" to "mobTracker",
        "Diana" to "mobTracker",
        "Party Commands" to "dianaPartyCommands",
    )

    private fun isSboConfig(path: String, json: Map<String, Any?>): Boolean {
        if (VERSION_KEY !in json) return false
        if (pathEndsWith(path, "sbo/config.jsonc")) return true
        return configAnchors.any { (category, setting) ->
            val section = asMap(json[category])
            section != null && setting in section
        }
    }

    private val overlayNames = setOf(
        "pickuplog", "bobberOverlay", "legionOverlay", "Diana Mobs", "Diana Loot", "Diana Stats", "Diana Chains", "Diana MagicFind",
        "Diana Crown Of Avarice", "lootshareParty", "mythosMobHp", "noShuriken",
    )

    private fun isOverlayData(path: String, json: Map<String, Any?>): Boolean {
        val overlays = asMap(json["overlays"]) ?: return false
        if (json.size != 1) return false
        if (!overlays.values.all { overlay ->
                val map = asMap(overlay)
                map != null && finiteNumber(map["x"]) != null && finiteNumber(map["y"]) != null
            }
        ) return false
        return pathEndsWith(path, "sbo/overlayData.json") || overlays.keys.any { it in overlayNames }
    }

    private fun overlayValues(overlays: Map<String, Any?>): Map<String, Any?> =
        overlays.entries.associate { (name, overlay) -> "$OVERLAY_POSITION$name" to overlay }

    private val stateFiles = listOf(
        "SboData.json", "sbo_achievements.json", "pastDianaEvents.json", "dianaTrackerTotal.json", "dianaTrackerSession.json",
        "dianaTrackerMayor.json", "dianaStats.json", "partyFinderConfigState.json", "soundSettingsData.json", "sbocustomizer.json",
    )

    private val accountFolder = Regex("(?:^|/)sbo/[0-9a-f]{32}/")
    private val presetFolder = Regex("(?:^|/)sbo/configs/")

    private fun isInFolder(path: String, folder: Regex): Boolean =
        folder.containsMatchIn(path.replace('\\', '/').lowercase(Locale.ROOT))

    private fun isStateFile(path: String, json: Map<String, Any?>): Boolean {
        if ("resetVersion" in json && "mobsSinceInq" in json && "inqsSinceChim" in json) return true
        return isInFolder(path, accountFolder) || stateFiles.any { pathEndsWith(path, "sbo/$it") }
    }

    override fun read(file: SourceFile, registry: FeatureRegistry): Reading? {
        val json = asMap(file.json) ?: return null
        if (isSboConfig(file.path, json)) return Reading(if (isInFolder(file.path, presetFolder)) emptyMap() else configValues(json))
        if (isOverlayData(file.path, json)) return Reading(overlayValues(asMap(json["overlays"])!!))
        if (isStateFile(file.path, json)) return Reading(emptyMap())
        return null
    }
}
