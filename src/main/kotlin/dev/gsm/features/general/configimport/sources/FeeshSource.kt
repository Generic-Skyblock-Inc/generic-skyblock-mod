package dev.gsm.features.general.configimport.sources

import dev.gsm.core.config.HudAnchor
import dev.gsm.core.feature.FeatureRegistry
import dev.gsm.features.general.configimport.ConfigSource
import dev.gsm.features.general.configimport.Convert
import dev.gsm.features.general.configimport.Converters
import dev.gsm.features.general.configimport.FISHING_TRACKER_SECTIONS
import dev.gsm.features.general.configimport.HudHelper
import dev.gsm.features.general.configimport.Reading
import dev.gsm.features.general.configimport.Rule
import dev.gsm.features.general.configimport.RuleMerge
import dev.gsm.features.general.configimport.SKIP
import dev.gsm.features.general.configimport.SourceFile
import dev.gsm.features.general.configimport.SourceId
import dev.gsm.features.general.configimport.SourceValues
import dev.gsm.features.general.configimport.asList
import dev.gsm.features.general.configimport.asMap
import dev.gsm.features.general.configimport.fileName
import dev.gsm.features.general.configimport.finiteNumber
import dev.gsm.features.general.configimport.flattenObject
import dev.gsm.features.general.configimport.int32
import dev.gsm.features.general.configimport.isObject
import dev.gsm.features.general.configimport.pathEndsWith
import java.util.Locale

internal object FeeshSource : ConfigSource {
    override val id = SourceId.FEESH

    private const val ALERTS = "Alerts."
    private const val CHAT = "Chat."
    private const val OVERLAYS = "Overlays."
    private const val ITEMS = "Items."
    private const val WORLD = "World Rendering."
    private const val GENERAL = "General."
    private const val OVERLAY_POSITION = "overlay."
    private const val DATA = "data."
    private const val CATCH_SOUNDS = "sounds.catch"
    private const val RARE_CREATURE_ALERT = "${ALERTS}alertOnRareSeaCreatures"
    private const val ALERTED_CREATURES = "${ALERTS}alertOnSeaCreaturesList"
    private const val RARE_CREATURE_SHARE = "${CHAT}shareRareSeaCreatures"
    private const val SOUND_MODE = "${GENERAL}soundMode"
    private const val CUSTOM_SOUND_MODE = "MEME"
    private const val VANQUISHER = "VANQUISHER"
    private const val BUNDLED_SOUND_PREFIX = "feesh_"
    private const val SOUND_RULE_BREAKERS = ",=/\\:"
    private const val BARN_DESPAWN_WARNING_SECONDS = 60.0
    private const val LAVA_WORLDS = "${WORLD}lavaReplacementWorlds"
    private const val CRIMSON_ISLE_LAVA = "CRIMSON_ISLE"
    private const val DEFAULT_OVERLAY_X = 10.0
    private const val DEFAULT_OVERLAY_Y = 10.0
    private const val DEFAULT_OVERLAY_SCALE = 1.0

    private enum class Alignment { LEFT, CENTER, RIGHT }

    private fun r(from: String, to: String, convert: Convert? = null, whenPaths: List<String> = emptyList()) =
        Rule(from, to, convert, whenPaths)

    private fun both(from: String, feature: String, setting: String): List<Rule> =
        listOf(r(from, feature), r(from, "$feature.$setting"))

    private fun sharedSwitch(from: String, feature: String, setting: String): List<Rule> =
        listOf(r(from, feature), Rule(from, "$feature.$setting", merge = RuleMerge.COMBINE))

    private fun neverHad(from: String, feature: String, vararg settings: String): List<Rule> =
        settings.map { Rule(from, "$feature.$it", Converters.ifTrue(false), merge = RuleMerge.COMBINE) }

    private fun turnsOn(from: String, feature: String): Rule = r(from, feature, Converters.ifTrue(true))

    private fun turnsOnWith(from: String, feature: String, setting: String, convert: Convert? = null): List<Rule> =
        listOf(turnsOn(from, feature), r(from, "$feature.$setting", convert))

    private fun selected(v: Any?): List<String> = asList(v)?.filterIsInstance<String>().orEmpty()

    private val gsmCreatureNames = mapOf(
        "JUMPIN_JACK" to "Jumpin' Jack",
        "HUB_GUARDIAN" to "Guardian Defender",
        "OUTPOST_PROTECTOR" to "Deep Sea Protector",
    )

    private fun enumWords(name: String): String = name.lowercase(Locale.ROOT).replace('_', ' ')

    private fun fishingCreatures(v: Any?): List<String> =
        selected(v).filter { it != VANQUISHER }.map { gsmCreatureNames[it] ?: enumWords(it) }

    private val creatureNames: Convert = { v, _, _ ->
        if (v is List<*>) fishingCreatures(v) else SKIP
    }

    private fun vanquisherListed(switch: String): Convert = { v, src, _ ->
        if (v is List<*>) VANQUISHER in selected(v) && src[switch] == true else SKIP
    }

    private fun alertedCreatures(src: SourceValues): Set<String> =
        if (src[RARE_CREATURE_ALERT] == true) fishingCreatures(src[ALERTED_CREATURES]).mapTo(HashSet()) { it.lowercase(Locale.ROOT) } else emptySet()

    private fun soundListCreature(key: String): String {
        val feeshName = key.uppercase(Locale.ROOT).replace("'", "").replace(' ', '_')
        return (gsmCreatureNames[feeshName] ?: enumWords(feeshName)).lowercase(Locale.ROOT)
    }

    private fun isCustomSoundFile(source: String): Boolean =
        source.lowercase(Locale.ROOT).endsWith(".ogg") && !source.startsWith(BUNDLED_SOUND_PREFIX) && source.none { it in SOUND_RULE_BREAKERS }

    private fun customCatchSounds(v: Any?, src: SourceValues): List<String> {
        if (src[SOUND_MODE] != CUSTOM_SOUND_MODE) return emptyList()
        val alerted = alertedCreatures(src)
        return asMap(v).orEmpty().mapNotNull { (key, sound) ->
            val creature = soundListCreature(key)
            val source = (sound as? String ?: asMap(sound)?.get("source") as? String)?.trim()
            if (source != null && creature in alerted && isCustomSoundFile(source)) "$creature=$source" else null
        }
    }

    private val hasCustomCatchSounds: Convert = { v, src, _ ->
        if (customCatchSounds(v, src).isNotEmpty()) true else SKIP
    }

    private val customCatchSoundRules: Convert = { v, src, _ ->
        customCatchSounds(v, src).takeIf { it.isNotEmpty() }?.joinToString(", ") ?: SKIP
    }

    private val enumNames: Convert = { v, _, _ ->
        if (v is List<*>) selected(v).map(::enumWords) else SKIP
    }

    private val joinedNames: Convert = { v, _, _ ->
        when (v) {
            is String -> v
            is List<*> -> selected(v).map(String::trim).filter(String::isNotEmpty).joinToString(",")
            else -> SKIP
        }
    }

    private val hiddenTrophyRarities: Convert = { v, src, _ ->
        if (v is Boolean) {
            if (v) selected(src["${CHAT}hideTrophyCatchRarities"]).map(::enumWords) else emptyList<String>()
        } else {
            SKIP
        }
    }

    private val backgroundOpacity: Convert = { v, _, _ ->
        int32(v)?.let { (it ushr 24) / 255.0 } ?: SKIP
    }

    private val countsBobbers: Convert = { v, src, _ ->
        if (v is Boolean) v && "BOBBING_TIME" in selected(src["${OVERLAYS}nearbyEntitiesCounterTypes"]) else SKIP
    }

    private fun replacesCrimsonLava(src: SourceValues): Boolean =
        !src.containsKey(LAVA_WORLDS) || CRIMSON_ISLE_LAVA in selected(src[LAVA_WORLDS])

    private val lavaReplaced: Convert = { v, src, _ ->
        if (v is Boolean) v && replacesCrimsonLava(src) else SKIP
    }

    private val lavaIslands: Convert = { v, _, _ ->
        if (CRIMSON_ISLE_LAVA in selected(v)) listOf("crimson isle") else SKIP
    }

    private val viewMode = Converters.map(mapOf("SESSION" to "session", "TOTAL" to "total"))

    private fun readAlignment(v: Any?): Alignment = when ((v as? String)?.uppercase(Locale.ROOT)) {
        "CENTER" -> Alignment.CENTER
        "RIGHT" -> Alignment.RIGHT
        else -> Alignment.LEFT
    }

    private fun overlayPosition(fixedAlignment: Alignment? = null): Convert = { v, _, context ->
        val obj = asMap(v)
        val x = obj?.let { finiteNumber(it["x"]) }
        val y = obj?.let { finiteNumber(it["y"]) }
        if (obj == null || x == null || y == null) {
            SKIP
        } else {
            val rawScale = finiteNumber(obj["scale"])
            val scale = if (rawScale != null && rawScale > 0.0) rawScale else DEFAULT_OVERLAY_SCALE
            if (x == DEFAULT_OVERLAY_X && y == DEFAULT_OVERLAY_Y && scale == DEFAULT_OVERLAY_SCALE) {
                SKIP
            } else {
                when (fixedAlignment ?: readAlignment(obj["alignment"])) {
                    Alignment.CENTER -> HudHelper.at(x - context.screen.width / 2.0, y, scale, HudAnchor.TOP_CENTER)
                    Alignment.RIGHT -> HudHelper.at(x - context.screen.width, y, scale, HudAnchor.TOP_RIGHT)
                    Alignment.LEFT -> HudHelper.at(x, y, scale)
                }
            }
        }
    }

    private fun position(
        overlay: String,
        to: String,
        fixedAlignment: Alignment? = null,
        whenPaths: List<String> = emptyList(),
    ): Rule = r("$OVERLAY_POSITION$overlay", to, overlayPosition(fixedAlignment), whenPaths)

    private val bobberCounterPosition: Convert = { v, src, context ->
        if (countsBobbers(src["${OVERLAYS}nearbyEntitiesCounterOverlay"], src, context) == true) {
            overlayPosition()(v, src, context)
        } else {
            SKIP
        }
    }

    private val weatherOverlays = listOf("${OVERLAYS}weatherTimerOverlay", "${OVERLAYS}rainTimerOverlay")
    private val weatherOverlayShown: Convert = { v, src, _ ->
        if (v is Boolean) weatherOverlays.any { src[it] == true } else SKIP
    }

    private val areaTrackers = listOf(
        "magmaCoreFishingTracker" to "magmaCoreFishingTrackerOverlay",
        "treasureFishingTracker" to "treasureFishingTrackerOverlay",
        "torrhusCanyonTracker" to "torrhusCanyonTrackerOverlay",
        "lotusAtollTracker" to "lotusAtollTrackerOverlay",
        "galateaWaterTracker" to "galateaWaterTrackerOverlay",
        "jerryWorkshopTracker" to "jerryWorkshopTrackerOverlay",
        "waterHotspotsTracker" to "waterHotspotsTrackerOverlay",
        "crimsonIsleTracker" to "crimsonIsleTrackerOverlay",
        "bayouTracker" to "bayouTrackerOverlay",
    )

    private val fishingAlerts = listOf(
        "alertOnNessieDestination" to "world[Nessie Destination]",
        "alertOnSaltExpired" to "gear[Salt Expired]",
        "alertOnPetLevelUp" to "pets[Pet Maxed]",
        "showPetLevelUpPrice" to "pets[Maxed Pet Price]",
        "alertOnDayNight" to "world[Day and Night Start]",
        "alertOnFishingBagDisabled" to "gear[Bait Sack Disabled]",
        "alertOnAnyReindrake" to "world[Any Reindrake]",
        "alertOnPlayerDeath" to "world[Player Death While Fishing]",
        "alertOnNonFishingArmor" to "gear[No Fishing Armor]",
        "alertOnChumBucketAutoPickup" to "gear[Chum Bucket Picked Up]",
        "alertOnThunderBottleCharged" to "gear[Bottle Charged]",
        "alertOnOutOfAir" to "world[Out of Air]",
        "alertOnConsumableExpiresSoon" to "gear[Consumable Expiring Soon]",
    )

    private val slotTexts = listOf(
        "trashBooksHighlighter" to "trash_books",
        "katWrongPetsHighlighter" to "kat_wrong_pets",
        "showThunderBottleProgress" to "bottle_charge",
        "showMobyDuckProgress" to "moby_duck",
        "showRodPartsSlotText" to "rod_parts",
    )

    private val cleanups = listOf(
        "hideOtherPlayersFishingHooks" to "hide_others_bobbers",
        "hidePlayersNearBobber" to "hide_nearby_players",
        "hideTadgangNametags" to "hide_tadgang_nametags",
        "muteJadeDragon" to "mute_jade_dragon",
        "muteReindrakeGifts" to "mute_reindrake_gifts",
    )

    override val rules: List<Rule> = buildList {
        addAll(both(RARE_CREATURE_ALERT, "sea_creature_alert", "rare"))
        addAll(neverHad(RARE_CREATURE_ALERT, "sea_creature_alert", "highlight_rare", "kill_time"))
        add(r(ALERTED_CREATURES, "sea_creature_alert.creatures", creatureNames))
        add(r(SOUND_MODE, "sea_creature_alert.sound", Converters.map(mapOf("OFF" to false, "NORMAL" to true, CUSTOM_SOUND_MODE to true))))
        add(r(RARE_CREATURE_SHARE, "sea_creature_alert.share_rare_sc_coords", whenPaths = listOf(RARE_CREATURE_ALERT)))
        add(r("${CHAT}compactSeaCreaturesMessages", "sea_creature_alert.catch_chat", Converters.ifTrue("short")))
        addAll(both("${OVERLAYS}seaCreaturesHpOverlay", "sea_creature_alert", "show_health_hud"))
        addAll(neverHad("${OVERLAYS}seaCreaturesHpOverlay", "sea_creature_alert", "highlight_rare", "kill_time"))
        add(r("${OVERLAYS}seaCreaturesHpOverlayMaxCount", "sea_creature_alert.health_rows", Converters.num))
        add(position("seaCreaturesHpTracker", "sea_creature_alert.own_health"))
        add(r(CATCH_SOUNDS, "sea_creature_alert.custom_sounds", hasCustomCatchSounds))
        add(r(CATCH_SOUNDS, "sea_creature_alert.custom_sound_rules", customCatchSoundRules))

        add(r(ALERTED_CREATURES, "vanquisher_alert", Converters.whenOn(vanquisherListed(RARE_CREATURE_ALERT), true)))
        add(r("${CHAT}shareSeaCreaturesList", "vanquisher_alert.share_vanquisher_coords", vanquisherListed(RARE_CREATURE_SHARE)))

        add(turnsOn("${ALERTS}alertOnRareDrops", "rare_drop_popup"))

        for ((setting, alert) in fishingAlerts) addAll(both("$ALERTS$setting", "fishing_alerts", alert))
        add(r("${ALERTS}alertOnDayNightOnlyWhenFishing", "fishing_alerts.day_night_fishing_only"))
        addAll(turnsOnWith("${ALERTS}alertOnSpiritMaskUsed", "invincibility_hud", "proc_alert"))
        addAll(turnsOnWith("${ALERTS}alertOnSpiritMaskBack", "invincibility_hud", "ready_alert"))

        addAll(turnsOnWith("${ALERTS}alertOnTrophyFishDiscovered", "trophy_fish_tracker", "discovery_alert"))
        addAll(turnsOnWith("${ALERTS}alertOnTrophyFrogDiscovered", "trophy_fish_tracker", "frog_discovery_alert"))
        addAll(turnsOnWith("${CHAT}shareTrophyFishDiscovered", "trophy_fish_tracker", "share_fish_discovery"))
        addAll(turnsOnWith("${CHAT}shareTrophyFrogDiscovered", "trophy_fish_tracker", "share_frog_discovery"))
        addAll(turnsOnWith("${CHAT}hideTrophyFishCatches", "trophy_fish_tracker", "hide_repeats", hiddenTrophyRarities))

        addAll(both("${ALERTS}alertOnGoldenFishSpawn", "golden_fish", "golden_fish_spawn_alert"))

        addAll(sharedSwitch("${ALERTS}alertOnHotspotSeen", "fishing_spots", "hotspot_found"))
        addAll(sharedSwitch("${CHAT}messageOnHotspotFound", "fishing_spots", "hotspot_found"))
        addAll(both("${ALERTS}alertOnHotspotGone", "fishing_spots", "hotspot_gone"))
        addAll(both("${ALERTS}alertOnWormholeGone", "fishing_spots", "wormhole_gone"))

        addAll(both("${OVERLAYS}barnFishingTimerOverlay", "barn_timer", "show_hud"))
        addAll(both("${ALERTS}alertOnSeaCreaturesPersonalCap", "barn_timer", "personal_cap_alert"))
        addAll(both("${ALERTS}alertOnSeaCreaturesCountThreshold", "barn_timer", "global_cap_alert"))
        add(r("${ALERTS}seaCreaturesCountThreshold_Hub", "barn_timer.threshold_hub", Converters.num))
        add(r("${ALERTS}seaCreaturesCountThreshold_CrimsonIsle", "barn_timer.threshold_crimson_isle", Converters.num))
        add(r("${ALERTS}seaCreaturesCountThreshold_CrystalHollows", "barn_timer.threshold_crystal_hollows", Converters.num))
        add(r("${ALERTS}seaCreaturesCountThreshold_Galatea", "barn_timer.threshold_galatea", Converters.num))
        add(r("${ALERTS}seaCreaturesCountThreshold_Default", "barn_timer.threshold_other", Converters.num))
        add(r("${ALERTS}alertOnSeaCreaturesTimerThreshold", "barn_timer"))
        add(r("${ALERTS}alertOnSeaCreaturesTimerThreshold", "barn_timer.warning_seconds", Converters.ifTrue(BARN_DESPAWN_WARNING_SECONDS, 0.0)))
        add(position("barnFishingTimer", "barn_timer.timer"))

        addAll(both("${OVERLAYS}deployablesTimerOverlay", "deployables", "show_hud"))
        addAll(both("${ALERTS}alertOnDeployableExpiresSoon", "deployables", "expiry_alert"))
        add(position("deployablesTimer", "deployables.hud"))

        for (overlay in weatherOverlays) {
            add(r(overlay, "weather_alert"))
            add(r(overlay, "weather_alert.show_hud", weatherOverlayShown))
            addAll(neverHad(overlay, "weather_alert", "alert_start"))
        }
        addAll(both("${ALERTS}alertOnWeatherStartingSoon", "weather_alert", "alert_soon"))
        addAll(neverHad("${ALERTS}alertOnWeatherStartingSoon", "weather_alert", "alert_start"))
        add(r("${ALERTS}alertOnWeatherEventTypes", "weather_alert.events", enumNames))
        add(position("weatherTimer", "weather_alert.hud"))

        addAll(both("${OVERLAYS}fishingFestivalTrackerOverlay", "fishing_festival", "show_hud"))
        addAll(both("${ALERTS}alertOnFishingFestivalEnded", "fishing_festival", "festival_summary"))
        addAll(FISHING_TRACKER_SECTIONS.rules("${ALERTS}trackPersonalBestFishingFestival", listOf("parts[Personal Bests]")))
        add(position("fishingFestivalTracker", "fishing_festival.festival_hud"))

        addAll(both("${OVERLAYS}baitTrackerOverlay", "fishing_bait", "bait_display"))
        addAll(both("${ALERTS}alertOnBaitChanged", "fishing_bait", "bait_change_warning"))
        add(position("baitTracker", "fishing_bait.bait_hud"))

        addAll(FISHING_TRACKER_SECTIONS.rules("${OVERLAYS}seaCreaturesTrackerOverlay", listOf("parts[Sea Creatures]")))
        add(r("${OVERLAYS}showSeaCreaturesPercentage", "fishing_tracker.show_share"))
        add(r("${OVERLAYS}seaCreaturesTrackerShowTop", "fishing_tracker.max_rows", Converters.num))
        add(position("seaCreaturesTracker", "fishing_tracker.sea_creature_hud"))

        add(r("${OVERLAYS}fishingProfitTrackerOverlay", "fishing_profit"))
        add(r("${OVERLAYS}shouldShowCostsInFishingProfitTracker", "fishing_profit.show_costs"))
        add(r("${OVERLAYS}shouldShowNetProfitInFishingProfitTracker", "fishing_profit.show_net_profit"))
        add(r("${OVERLAYS}shouldShowCatchesInFishingProfitTracker", "fishing_profit.show_catches"))
        add(position("fishingProfitTracker", "fishing_profit.profit"))

        add(r("${OVERLAYS}fishingHookTimerOverlay", "bobber_timer"))
        add(position("fishingHookTimer", "bobber_timer.bobber_hud", Alignment.CENTER))

        addAll(FISHING_TRACKER_SECTIONS.rules("${OVERLAYS}efficiencyTrackerOverlay", listOf("parts[Efficiency]")))
        add(position("efficiencyTracker", "fishing_tracker.efficiency_hud"))

        add(r("${OVERLAYS}nearbyEntitiesCounterOverlay", "fishing_extras", countsBobbers))
        add(r("${OVERLAY_POSITION}nearbyEntitiesCounter", "fishing_extras.bobbin_hud", bobberCounterPosition))

        add(r("${OVERLAYS}archfiendDiceProfitTrackerOverlay", "archfiend_dice"))
        add(r("${DATA}archfiendDiceProfit.viewMode", "archfiend_dice.view", viewMode))
        add(position("archfiendDiceProfitTracker", "archfiend_dice.tracker"))

        for ((_, toggle) in areaTrackers) addAll(FISHING_TRACKER_SECTIONS.rules("$OVERLAYS$toggle", listOf("parts[Catches Since]")))
        for ((overlay, toggle) in areaTrackers) add(position(overlay, "fishing_tracker.tracker", null, listOf("$OVERLAYS$toggle")))
        add(r("${DATA}magmaCoreFishing.viewMode", "fishing_tracker.view", viewMode, listOf("${OVERLAYS}magmaCoreFishingTrackerOverlay")))
        add(r("${DATA}treasureFishing.viewMode", "fishing_tracker.view", viewMode, listOf("${OVERLAYS}treasureFishingTrackerOverlay")))

        add(r("${OVERLAYS}overlaysBackgroundColor1", "gsm_settings.hud_opacity", backgroundOpacity, listOf("${OVERLAYS}overlaysBackground")))

        for ((setting, label) in slotTexts) addAll(both("$ITEMS$setting", "fishing_items", label))
        add(r("${ITEMS}trashBooksHighlighterNames", "fishing_items.trash_book_names", joinedNames))
        addAll(turnsOnWith("${ITEMS}showAutoRecombFlag", "item_badges", "recomb_indicator", Converters.ifTrue(true)))
        addAll(turnsOnWith("${ITEMS}showExpertiseKillsTooltip", "tooltip_info", "stacking_enchant_progress", Converters.ifTrue(true)))

        add(r("${WORLD}replaceLavaWithWater", "lava_replacement", lavaReplaced))
        add(r(LAVA_WORLDS, "lava_replacement.islands", lavaIslands))
        add(r("${WORLD}tintReplacedLava", "lava_replacement.tint"))
        add(r("${WORLD}lavaTintColor", "lava_replacement.tint_color", Converters.opaqueColor))

        for ((setting, cleanup) in cleanups) addAll(both("$WORLD$setting", "fishing_cleanup", cleanup))
    }

    private val configAnchors = listOf(
        "Alerts" to "alertOnRareSeaCreatures",
        "Overlays" to "seaCreaturesTrackerOverlay",
        "Chat" to "shareRareSeaCreatures",
        "World Rendering" to "hideOtherPlayersFishingHooks",
    )

    private fun configCatchSounds(json: Map<String, Any?>): Map<String, Any?> {
        val sounds = asMap(asMap(json["Alerts"])?.get("customSeaCreatureAlertSounds")).orEmpty()
        return if (sounds.isEmpty()) emptyMap() else mapOf(CATCH_SOUNDS to sounds)
    }

    private fun isFeeshConfig(path: String, json: Map<String, Any?>): Boolean {
        if ("rconfig:version" !in json) return false
        if (pathEndsWith(path, "feesh/config.jsonc")) return true
        return configAnchors.any { (category, setting) ->
            val section = asMap(json[category])
            section != null && setting in section
        }
    }

    private val overlayKeys = setOf(
        "seaCreaturesTracker", "fishingProfitTracker", "nearbyEntitiesCounter", "barnFishingTimer", "deployablesTimer", "consumablesTimer",
        "seaCreaturesHpTracker", "fishingHookTimer", "baitTracker", "efficiencyTracker", "weatherTimer", "fishingFestivalTracker",
        "jerryWorkshopTracker", "bayouTracker", "waterHotspotsTracker", "crimsonIsleTracker", "galateaWaterTracker", "torrhusCanyonTracker",
        "lotusAtollTracker", "treasureFishingTracker", "magmaCoreFishingTracker", "archfiendDiceProfitTracker",
    )

    private fun hasCoords(v: Any?): Boolean {
        val obj = asMap(v) ?: return false
        return finiteNumber(obj["x"]) != null && finiteNumber(obj["y"]) != null
    }

    private fun isOverlayCoordsFile(path: String, json: Map<String, Any?>): Boolean {
        if (!json.values.all(::hasCoords)) return false
        if (fileName(path) == "overlaycoordsdata.json") return true
        return json.isNotEmpty() && json.keys.all { it in overlayKeys }
    }

    private fun overlayValues(json: Map<String, Any?>): Map<String, Any?> =
        json.entries.associate { (overlay, coords) -> "$OVERLAY_POSITION$overlay" to coords }

    private val viewModeTrackers = listOf("treasureFishing", "magmaCoreFishing", "archfiendDiceProfit")

    private fun isTrackerData(json: Map<String, Any?>): Boolean =
        "isWelcomeMessageShown" in json && "lastChangelogShown" in json && isObject(json["seaCreatures"])

    private fun trackerDataValues(json: Map<String, Any?>): Map<String, Any?> = buildMap {
        for (tracker in viewModeTrackers) {
            val data = asMap(json[tracker]) ?: continue
            val mode = data["viewMode"] as? String ?: continue
            put("$DATA$tracker.viewMode", mode)
        }
    }

    private const val CATCH_SOUND_LIST = "usercatchsounds.json"

    private val soundLists = setOf(CATCH_SOUND_LIST, "userdropsounds.json")

    private fun isSoundList(path: String, json: Map<String, Any?>): Boolean {
        if (fileName(path) !in soundLists) return false
        return json.values.all { sound -> asMap(sound)?.get("source") is String }
    }

    private fun soundListValues(path: String, json: Map<String, Any?>): Map<String, Any?> =
        if (fileName(path) == CATCH_SOUND_LIST) mapOf(CATCH_SOUNDS to json) else emptyMap()

    override fun read(file: SourceFile, registry: FeatureRegistry): Reading? {
        val json = asMap(file.json) ?: return null
        if (isFeeshConfig(file.path, json)) return Reading(flattenObject(json) + configCatchSounds(json))
        if (isTrackerData(json)) return Reading(trackerDataValues(json))
        if (isSoundList(file.path, json)) return Reading(soundListValues(file.path, json))
        if (isOverlayCoordsFile(file.path, json)) return Reading(overlayValues(json))
        return null
    }

    override fun ignoresUnmapped(path: String): Boolean = path.endsWith("CustomStyle")
}
