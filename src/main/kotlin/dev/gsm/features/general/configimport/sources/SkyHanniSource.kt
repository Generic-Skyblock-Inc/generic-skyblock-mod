package dev.gsm.features.general.configimport.sources

import dev.gsm.core.config.HudAnchor
import dev.gsm.core.feature.FeatureRegistry
import dev.gsm.features.general.configimport.ConfigSource
import dev.gsm.features.general.configimport.Convert
import dev.gsm.features.general.configimport.Converters
import dev.gsm.features.general.configimport.FISHING_EXTRA_SECTIONS
import dev.gsm.features.general.configimport.FISHING_TRACKER_SECTIONS
import dev.gsm.features.general.configimport.HudHelper
import dev.gsm.features.general.configimport.HudValue
import dev.gsm.features.general.configimport.PEST_SECTIONS
import dev.gsm.features.general.configimport.PLOT_SECTIONS
import dev.gsm.features.general.configimport.Reading
import dev.gsm.features.general.configimport.Refusal
import dev.gsm.features.general.configimport.Rule
import dev.gsm.features.general.configimport.RuleMerge
import dev.gsm.features.general.configimport.SACK_SECTIONS
import dev.gsm.features.general.configimport.SKIP
import dev.gsm.features.general.configimport.SYSTEM_INFO_SECTIONS
import dev.gsm.features.general.configimport.SourceFile
import dev.gsm.features.general.configimport.SourceId
import dev.gsm.features.general.configimport.argb
import dev.gsm.features.general.configimport.asList
import dev.gsm.features.general.configimport.asMap
import dev.gsm.features.general.configimport.currentKeyName
import dev.gsm.features.general.configimport.defaultWith
import dev.gsm.features.general.configimport.exactInt
import dev.gsm.features.general.configimport.fileName
import dev.gsm.features.general.configimport.finiteNumber
import dev.gsm.features.general.configimport.flattenObject
import dev.gsm.features.general.configimport.isObject
import dev.gsm.features.general.configimport.keyName
import dev.gsm.features.general.configimport.mouseName
import dev.gsm.features.general.configimport.parseJsNumber
import dev.gsm.features.general.configimport.pick
import dev.gsm.features.general.configimport.versionText
import dev.gsm.features.general.configimport.wholeNumber
import kotlin.math.abs

internal object SkyHanniSource : ConfigSource {
    override val id = SourceId.SKYHANNI

    private val skyhanniColor: Convert = { v, _, _ ->
        val str = v as? String
        if (str == null) {
            SKIP
        } else {
            val parts = str.split(":").map { parseJsNumber(it, emptyAsZero = true) }
            if (parts.size != 5 || parts.any { it == null || !it.isFinite() }) {
                SKIP
            } else {
                argb(parts[1]!!, parts[2]!!, parts[3]!!, parts[4]!!)
            }
        }
    }

    private val skyhanniHud: Convert = { v, src, _ ->
        val obj = asMap(v)
        val x = obj?.let { finiteNumber(it["x"]) }
        val y = obj?.let { finiteNumber(it["y"]) }
        if (obj == null || x == null || y == null) {
            SKIP
        } else {
            val rawOwn = finiteNumber(obj["scale"])
            val own = if (rawOwn != null && rawOwn > 0.0) rawOwn else 1.0
            val global = finiteNumber(src["gui.globalScale"]) ?: 1.0
            val scale = if (obj["ignoreCustomScale"] == true) 1.0 else (own * global).coerceIn(0.1, 10.0)
            val anchor = when {
                y < 0.0 && x < 0.0 -> HudAnchor.BOTTOM_RIGHT
                y < 0.0 -> HudAnchor.BOTTOM_LEFT
                x < 0.0 -> HudAnchor.TOP_RIGHT
                else -> HudAnchor.TOP_LEFT
            }
            HudHelper.at(x, y, scale, anchor)
        }
    }

    private val color = skyhanniColor

    private const val UNBOUND_KEY_CODE = -1
    private const val LAST_MOUSE_BUTTON_CODE = 5
    private const val UNBOUND_KEY_NAME = "key.keyboard.unknown"
    private const val LAST_KEY_CODE = 348
    private const val MOUSE_BUTTONS = 8
    private val unknownKeyCode = Refusal("gsm has no name for this key code, bind it again in gsm")
    private val keyNames = ((0..LAST_KEY_CODE).mapNotNull(::keyName) + (0 until MOUSE_BUTTONS).mapNotNull(::mouseName))
        .mapTo(HashSet(), ::currentKeyName)

    private fun isKeyName(name: String): Boolean = currentKeyName(name) in keyNames

    private val skyhanniKey: Convert = { v, _, _ ->
        val raw = wholeNumber(v)
        when {
            v == UNBOUND_KEY_NAME -> ""
            v is String -> if (isKeyName(v)) v else unknownKeyCode
            raw == null -> SKIP
            raw == UNBOUND_KEY_CODE.toDouble() -> ""
            raw < UNBOUND_KEY_CODE.toDouble() -> unknownKeyCode
            else -> {
                val code = exactInt(raw)
                val name = when {
                    code == null -> null
                    code <= LAST_MOUSE_BUTTON_CODE -> mouseName(code)
                    else -> keyName(code)
                }
                name ?: unknownKeyCode
            }
        }
    }

    private val minecraftColors = mapOf(
        "BLACK" to 0x000000, "DARK_BLUE" to 0x0000aa, "DARK_GREEN" to 0x00aa00, "DARK_AQUA" to 0x00aaaa, "DARK_RED" to 0xaa0000,
        "DARK_PURPLE" to 0xaa00aa, "GOLD" to 0xffaa00, "GRAY" to 0xaaaaaa, "DARK_GRAY" to 0x555555, "BLUE" to 0x5555ff, "GREEN" to 0x55ff55,
        "AQUA" to 0x55ffff, "RED" to 0xff5555, "LIGHT_PURPLE" to 0xff55ff, "YELLOW" to 0xffff55, "WHITE" to 0xffffff,
    )

    private val namedColor: Convert = { v, _, _ ->
        val rgb = (v as? String)?.let { minecraftColors[it] }
        if (rgb == null) SKIP else argb(255, (rgb shr 16) and 255, (rgb shr 8) and 255, rgb and 255)
    }

    private fun anyOn(paths: List<String>): Convert = { _, src, _ -> paths.any { src[it] == true } }
    private fun whileOn(vararg switches: String): Convert = { v, src, _ ->
        if (v is Boolean) v && switches.all { src[it] == true } else SKIP
    }
    private fun whileAnyOn(switches: List<String>): Convert = { v, src, _ ->
        if (v is Boolean) v && switches.any { src[it] == true } else SKIP
    }
    private fun oneOf(vararg names: String): Convert = { v, _, _ -> if (v is String) v in names else SKIP }
    private fun noneOf(vararg names: String): Convert = { v, _, _ -> if (v is String) v !in names else SKIP }
    private fun listsEntry(entry: String, vararg switches: String): Convert = { v, src, _ ->
        val list = asList(v)
        if (list != null) entry in list && switches.all { src[it] == true } else SKIP
    }
    private val bound: Convert = { v, _, _ ->
        if (v is String) {
            if (isKeyName(v)) v != UNBOUND_KEY_NAME else SKIP
        } else {
            finiteNumber(v)?.let { it != UNBOUND_KEY_CODE.toDouble() } ?: SKIP
        }
    }
    private val negative: Convert = { v, _, _ -> finiteNumber(v)?.let { -abs(it) } ?: SKIP }
    private val ampersandColors: Convert = { v, _, _ -> if (v is String) v.replace("&&", "&") else SKIP }
    private fun listsAny(entries: Collection<String>): Convert = { v, _, _ -> asList(v)?.any { it in entries } ?: SKIP }
    private fun entriesAs(table: Map<String, String>): Convert = { v, _, _ ->
        asList(v)?.mapNotNull { entry -> (entry as? String)?.let { table[it] } }?.distinct() ?: SKIP
    }
    private val percentOfFactor: Convert = { v, _, _ -> finiteNumber(v)?.takeIf { it > 0.0 }?.let { 100.0 / it } ?: SKIP }

    private const val BLOCK_BREAK_PARTICLES = "misc.particleHiders.blockBreakParticle.hide"
    private val hidesBlockParticlesEverywhere: Convert = { v, src, _ ->
        if (v == true && src["misc.particleHiders.blockBreakParticle.onlyInGarden"] != true) true else SKIP
    }

    private const val DUNGEON_MESSAGES = "chat.dungeonFilteredMessageTypes"
    private val dungeonMessages = mapOf(
        "PREPARE" to "prep and start", "START" to "prep and start", "AMBIENCE" to "ambience", "PICKUP" to "pickups",
        "REMINDER" to "key reminders", "BUFF" to "blessings and buffs", "NOT_POSSIBLE" to "cant do that", "DAMAGE" to "damage taken",
        "ABILITY" to "abilities", "PUZZLE" to "puzzle chatter", "END" to "essence rewards",
    )

    private const val TAB_WIDGETS_ON = "gui.tabWidget.enabled"
    private const val TAB_WIDGETS = "gui.tabWidget.display"
    private val tabWidgets = mapOf(
        "PROFILE" to "Profile", "PLAYER_LIST" to "Players", "PET" to "Pet", "STATS" to "Stats", "COLLECTION" to "Collection",
    )
    private val showsOnlyPortedTabWidgets: Convert = { v, src, _ ->
        val shown = asList(src[TAB_WIDGETS])
        if (v is Boolean) v && !shown.isNullOrEmpty() && shown.all { it in tabWidgets.keys } else SKIP
    }

    private val dianaWarps = listOf("hub", "castle", "wizard", "crypt", "stonks", "da", "taylor", "museum")
    private val warpsNotIgnored: Convert = { v, _, _ ->
        asList(v)?.let { ignored -> dianaWarps.filter { it.uppercase() !in ignored } } ?: SKIP
    }

    private const val LEAP_OVERLAY = "dungeon.spiritLeapOverlay.enabled"
    private const val LEAP_KEYS = "dungeon.spiritLeapOverlay.spiritLeapKeybindConfig"
    private val leapKey: Convert = { v, src, context ->
        if (src[LEAP_OVERLAY] != true) {
            SKIP
        } else if (src["$LEAP_KEYS.enableKeybind"] == true) {
            skyhanniKey(v, src, context)
        } else {
            ""
        }
    }

    private const val WARDROBE_KEYS = "inventory.customWardrobe.keybinds"
    private const val LOADOUT_KEYS = "inventory.customLoadout.keybinds"
    private val wardrobeKeysOn = listOf("inventory.customWardrobe.enabled", "$WARDROBE_KEYS.slotKeybindsToggle")
    private val loadoutKeysOn = listOf("$LOADOUT_KEYS.slotKeybindsToggle")
    private val loadoutKeyUnlessWardrobe: Convert = { v, src, context ->
        if (wardrobeKeysOn.all { src[it] == true }) SKIP else skyhanniKey(v, src, context)
    }

    private val mouseReducerPaths = listOf("garden.mouseSensitivityReducer", "garden.sensitivityReducer")
    private fun mouseKey(locks: Boolean): Convert = { v, src, context ->
        val lockMouse = mouseReducerPaths.any { src["$it.lockMouse"] == true }
        if (lockMouse == locks) skyhanniKey(v, src, context) else SKIP
    }

    private val voidgloomHelpers = listOf(
        "slayer.endermen.beacon.highlightBeacon", "slayer.endermen.beacon.showWarning", "slayer.endermen.highlightNukekebi",
    )
    private val corpseWaypoints = listOf(
        "mining.glaciteMineshaft.corpseLocator.enabled", "mining.glaciteMineshaft.waypointsConfig.types.foundCorpse",
    )
    private val corpseSharing = listOf(
        "mining.glaciteMineshaft.corpseLocator.autoSendLocation", "mining.glaciteMineshaft.waypointsConfig.autoShareCorpses",
    )
    private val wyldWoods = listOf(
        "rift.area.wyldWoods.shyWarning", "rift.area.wyldWoods.larvas.highlight", "rift.area.wyldWoods.odonata.highlight",
    )
    private val colosseum = listOf(
        "rift.area.colosseum.highlightBlobbercysts", "rift.area.colosseum.killZoneWarning", "rift.area.colosseum.tentacleWaypoints",
    )
    private val gardenMenus = listOf(
        "garden.skyMart.copperPrice", "garden.skyMart.brassPrice", "garden.anitaShop.medalProfitEnabled",
        "garden.jacobContest.ffForContest", "garden.jacobContest.timesNeeded.enabled", "garden.jacobContest.zorroCapeProtection",
    )
    private val skyMartPrices = listOf("garden.skyMart.copperPrice", "garden.skyMart.brassPrice")
    private val contestTargets = listOf("garden.jacobContest.ffForContest", "garden.jacobContest.timesNeeded.enabled")
    private val mirrorverseParkour = listOf(
        "rift.area.mirrorverse.lavaMazeConfig.enabled", "rift.area.mirrorverse.tubulatorConfig.enabled",
        "rift.area.mirrorverse.upsideDownParkour.enabled",
    )
    private const val EXPERIMENT_ADDONS = "inventory.experimentationTable.addons.enabled"
    private val greenhouse = listOf("garden.greenhouse.showDisplay", "garden.greenhouse.phantomleafSolver", "garden.dnaAnalyzerSolver.enabled")
    private val pestTracker = listOf("garden.pests.pestFinder.showDisplay", "garden.pests.spray.displayEnabled")
    private val pestTrackerSections = listOf("show[Pests HUD]", "alerts[High Pest Count]", "alerts[Crop Fever]", "alerts[Coin Rain Overlay]")
    private const val PEST_PLOT_BORDERS = "garden.pests.pestFinder.showPlotInWorld"
    private const val PEST_VACUUM_GUESS = "garden.pests.pestWaypoint.enabled"
    private const val VISITOR_STATS = "garden.visitors.dropsStatistics.enabled"
    private val composterSwitches = listOf("garden.composters.displayEnabled", "garden.composters.overlay")
    private const val PEST_TRAP_WARNINGS = "garden.pests.pestTrap.warningConfig.enabledWarnings"
    private const val VISITOR_HIGHLIGHT = "garden.visitors.highlightStatus"
    private val visitorColors = oneOf("COLOR", "BOTH")
    private const val MILESTONE_TEXT = "garden.cropMilestones.text"
    private const val BPS_TRACKER_TEXT = "garden.gardenBpsTracker.uptimeDisplayText"
    private val blocksPerSecondShown: Convert = { _, src, _ ->
        src["garden.cropMilestones.progress"] == true && asList(src[MILESTONE_TEXT])?.contains("BLOCKS_PER_SECOND") == true ||
            src["garden.gardenBpsTracker.showDisplay"] == true && asList(src[BPS_TRACKER_TEXT])?.contains("BPS") == true
    }
    private val speedLine = listOf("garden.optimalSpeeds.showOnHUD", "garden.optimalSpeeds.warning")
    private const val CUSTOM_SPEED = "garden.optimalSpeeds.customSpeed"
    private const val MAX_FARMING_SPEED = 500
    private val cropSpeeds = listOf(
        Triple("wheat", 93, listOf("wheat")), Triple("carrot", 93, listOf("carrot")), Triple("potato", 93, listOf("potato")),
        Triple("netherWart", 93, listOf("nether wart")), Triple("pumpkin", 155, listOf("pumpkin")), Triple("melon", 155, listOf("melon")),
        Triple("cocoaBeans", 155, listOf("cocoa beans")), Triple("sugarCane", 328, listOf("sugar cane")),
        Triple("sunMoonFlower", 328, listOf("sunflower", "moonflower")), Triple("wildRose", 328, listOf("wild rose")),
        Triple("cactus", 464, listOf("cactus")), Triple("mushroom", 233, listOf("mushroom")),
    )
    private val customSpeeds: Convert = { _, src, _ ->
        val changed = cropSpeeds.flatMap { (field, default, names) ->
            val speed = finiteNumber(src["$CUSTOM_SPEED.$field"])?.toInt()?.takeIf { it in 1..MAX_FARMING_SPEED && it != default }
            if (speed == null) emptyList() else names.map { "$it $speed" }
        }
        if (changed.isEmpty()) SKIP else changed.joinToString(", ")
    }
    private val dianaMobsTable = listOf(
        "minosInquisitor" to "Minos Inquisitor", "sphinx" to "Sphinx", "kingMinos" to "King Minos", "manticore" to "Manticore",
    )
    private fun dianaMobs(toggles: String) = dianaMobsTable.map { (mob, name) -> "event.diana.rareMobsSharing.$toggles.$mob" to name }
    private val auctionHelpers = listOf("inventory.auctions.auctionOutbid", "inventory.auctions.autoCopyUnderbidPrice")
    private val enchantTiers = listOf(
        "perfect" to "perfect_color", "great" to "great_color", "good" to "good_color", "poor" to "poor_color", "ultimate" to "ultimate_color",
    )
    private const val SCOREBOARD = "gui.customScoreboard"
    private const val LEGACY_SCOREBOARD_FILE = "legacy-custom-scoreboard.json"
    private val numberStyles = mapOf(
        "TEXT_COLOR_NUMBER" to "label first",
        "COLOR_TEXT_NUMBER" to "colored label",
        "COLOR_NUMBER_TEXT" to "number first",
        "COLOR_NUMBER_RESET_TEXT" to "number first, white label",
    )
    private val alignments = mapOf("LEFT" to "left", "CENTER" to "center", "RIGHT" to "right")
    private val scoreboardLines = entriesAs(mapOf(
        "TITLE" to "Title", "LOBBY_CODE" to "Lobby", "DATE" to "Date", "TIME" to "Time", "ISLAND" to "Island",
        "LOCATION" to "Location", "PROFILE" to "Profile", "PURSE" to "Purse", "BANK" to "Bank", "BITS" to "Bits",
        "GEMS" to "Gems", "COPPER" to "Copper", "MOTES" to "Motes", "NORTH_STARS" to "North stars", "SOWDUST" to "Sowdust",
        "SOULFLOW" to "Soulflow", "SKYBLOCK_XP" to "Skyblock level", "POWER" to "Maxwell power", "TUNING" to "Maxwell tunings",
        "QUIVER" to "Quiver", "HEAT" to "Heat", "COLD" to "Cold", "POWDER" to "Powder", "OBJECTIVE" to "Objective",
        "SLAYER" to "Slayer quest", "MAYOR" to "Mayor", "PARTY" to "Party", "EVENTS" to "Events", "FOOTER" to "Footer",
    ))
    private val scoreboardOrder: Convert = { v, src, context -> asList(scoreboardLines(v, src, context))?.joinToString(", ") ?: SKIP }
    private val partyLinesWithYou: Convert = { v, _, _ -> finiteNumber(v)?.let { it + 1.0 } ?: SKIP }

    private const val SCOREBOARD_ALIGNMENT = "$SCOREBOARD.display.alignment"
    private fun aligned(alignment: Any?, margin: Double, near: String, far: String, saved: Double): Pair<Double, String> = when (alignment) {
        near -> margin to near
        "CENTER" -> 0.0 to "CENTER"
        far -> -margin to far
        else -> saved to if (saved < 0.0) far else near
    }
    private val scoreboardHud: Convert = { v, src, context ->
        val saved = skyhanniHud(v, src, context)
        if (saved is HudValue) {
            val margin = finiteNumber(src["$SCOREBOARD_ALIGNMENT.margin"]) ?: 0.0
            val (x, column) = aligned(src["$SCOREBOARD_ALIGNMENT.horizontalAlignment"], margin, "LEFT", "RIGHT", saved.x)
            val (y, row) = aligned(src["$SCOREBOARD_ALIGNMENT.verticalAlignment"], margin, "TOP", "BOTTOM", saved.y)
            HudHelper.at(x, y, saved.scale, if (row == column) HudAnchor.CENTER else HudAnchor.valueOf("${row}_$column"))
        } else {
            SKIP
        }
    }
    private val huntingMobs = listOf("birries", "hideonleaf", "hideonsun", "invisibug")
    private val slayerTracker = listOf(
        "slayer.slayerBossWarning.enabled", "slayer.timeToKillMessage", "slayer.slayerTimeMessages.timeToKill",
        "slayer.questWarningTitle", "slayer.questWarning", "slayer.cocoonTitle", "slayer.remainingKills", "slayer.slayerRemainingKills.display",
    )
    private val evolvingItemTimes = listOf("inventory.evolvingItems.timeHeldInLore", "inventory.evolvingItems.timeLeftInLore")
    private const val STACKING_ENCHANT_PROGRESS = "inventory.enchantParsing.stackingEnchantProgress"
    private val leveledMenuItems = listOf("SKILL_LEVEL", "COLLECTION_LEVEL")
    private const val CHAT_WAYPOINTS = "misc.patcherCoordsWaypoint"
    private val ownVampireBoss = listOf("slayer.vampire.ownBoss", "slayer.vampire.boss")

    private fun r(from: String, to: String, convert: Convert? = null, whenPaths: List<String> = emptyList()) =
        Rule(from, to, convert, whenPaths)

    private fun either(froms: List<String>, to: String, convert: Convert? = null, whenPaths: List<String> = emptyList()): List<Rule> =
        froms.map { r(it, to, convert, whenPaths) }

    private fun any(froms: List<String>, to: String): List<Rule> = either(froms, to, anyOn(froms))

    private fun both(from: String, feature: String, setting: String): List<Rule> =
        listOf(r(from, feature), r(from, "$feature.$setting"))

    private fun joined(from: String, to: String, convert: Convert? = null): Rule = Rule(from, to, convert, merge = RuleMerge.COMBINE)

    private fun section(from: String, feature: String, switch: String): List<Rule> =
        listOf(r(from, feature, Converters.ifTrue(true)), joined(from, "$feature.$switch"))

    private fun gardenLines(from: String, lines: List<String>, read: Convert = Converters.bool): List<Rule> = listOf(
        r(from, "garden_info_hud", Converters.whenOn(read, true)),
        joined(from, "garden_info_hud.lines", defaultWith("garden_info_hud.lines", lines, read)),
    )

    private fun gardenLine(froms: List<String>, line: String, shown: Convert = anyOn(froms)): List<Rule> = froms.flatMap { from ->
        listOf(r(from, "garden_info_hud", Converters.whenOn(shown, true)), r(from, "garden_info_hud.lines[$line]", shown))
    }

    private val hudDefaults: Map<String, Triple<Double, Double, Double>> = mapOf(
        "gui.customScoreboard.position" to Triple(10.0, 80.0, 1.0),
        "gui.mayorOverlay.position" to Triple(10.0, 10.0, 1.0),
        "skillProgress.displayPosition" to Triple(384.0, -105.0, 1.0),
        "misc.pets.display.general.position" to Triple(200.0, 200.0, 1.0),
        "misc.nonGodPotEffect.position" to Triple(10.0, 10.0, 1.0),
        "misc.trevorTheTrapper.position" to Triple(10.0, 80.0, 1.0),
        "inventory.itemPickupLog.position" to Triple(-256.0, 140.0, 1.0),
        "dungeon.showMileStonesDisplayPos" to Triple(10.0, 10.0, 1.0),
        "dungeon.deathCounterPos" to Triple(10.0, 10.0, 1.0),
        "dungeon.creationCooldown.position" to Triple(383.0, 93.0, 1.0),
        "garden.visitors.shoppingList.position" to Triple(180.0, 170.0, 1.0),
        "garden.visitors.dropsStatistics.pos" to Triple(5.0, 20.0, 1.0),
        "garden.cropMilestones.progressDisplayPos" to Triple(-400.0, -200.0, 1.0),
        "garden.cropMilestones.next.displayPos" to Triple(-200.0, -200.0, 1.0),
        "garden.rareCropTracker.position" to Triple(16.0, -232.0, 1.0),
        "garden.pests.pestProfitTracker.position" to Triple(20.0, 20.0, 1.0),
        "garden.pests.pestFinder.position" to Triple(-350.0, 200.0, 1.3),
        "garden.yawPitchDisplay.pos" to Triple(445.0, 225.0, 1.0),
        "garden.greenhouse.position" to Triple(180.0, 40.0, 1.0),
        "crimsonIsle.reputationHelper.position" to Triple(10.0, 10.0, 1.0),
        "crimsonIsle.minibossTimerPosition" to Triple(20.0, 50.0, 1.0),
        "combat.stackDisplayConfig.position" to Triple(480.0, -210.0, 1.9),
        "combat.quiverConfig.quiverDisplay.quiverDisplayPos" to Triple(260.0, -15.0, 1.0),
        "combat.deployable.position" to Triple(-160.0, -70.0, 1.0),
        "combat.endIsland.dragon.displayPosition" to Triple(120.0, 40.0, 1.0),
        "slayer.itemProfitTracker.pos" to Triple(20.0, 20.0, 1.0),
        "rift.timer.timerPosition" to Triple(10.0, 10.0, 1.0),
        "rift.area.mirrorverse.danceRoomHelper.position" to Triple(442.0, 239.0, 1.0),
        "fishing.trophyFishing.display.position" to Triple(144.0, 139.0, 1.0),
        "fishing.trophyFishing.goldenFishTimer.position" to Triple(50.0, 80.0, 1.0),
        "fishing.barnTimer.pos" to Triple(10.0, 10.0, 1.0),
        "fishing.bobberTimer.pos" to Triple(10.0, 10.0, 1.0),
        "fishing.fishingBaitDisplay.position" to Triple(260.0, -15.0, 1.0),
        "fishing.fishingProfitTracker.position" to Triple(20.0, 20.0, 1.0),
        "fishing.totemOfCorruption.position" to Triple(50.0, 20.0, 1.0),
        "fishing.seaCreatureTracker.position" to Triple(20.0, 20.0, 1.0),
        "fishing.sharkFishCounterPos" to Triple(10.0, 10.0, 1.0),
        "mining.miningEvent.position" to Triple(200.0, 60.0, 1.0),
        "mining.hotm.skyMallPosition" to Triple(100.0, 100.0, 1.0),
        "mining.powderTracker.position" to Triple(-274.0, 0.0, 1.0),
        "mining.crystalNucleusTracker.position" to Triple(20.0, 20.0, 1.0),
        "mining.fossilExcavator.profitTracker.position" to Triple(-380.0, 150.0, 1.0),
        "mining.glaciteMineshaft.corpseTracker.position" to Triple(-274.0, 0.0, 1.0),
        "mining.flowstateHelper.position" to Triple(-110.0, 9.0, 1.0),
        "mining.gemstoneMoneyPerHour.position" to Triple(189.0, 52.0, 1.0),
        "foraging.trees.progress.position" to Triple(30.0, -130.0, 1.0),
        "foraging.tracker.position" to Triple(-300.0, 300.0, 1.0),
        "hunting.safari.checklist.position" to Triple(80.0, 100.0, 1.0),
        "hunting.shardTracker.position" to Triple(80.0, 180.0, 1.0),
        "hunting.lassoDisplayPosition" to Triple(380.0, 210.0, 1.0),
        "event.bingo.bingoCard.bingoCardPos" to Triple(10.0, 10.0, 1.0),
        "event.diana.dianaProfitTracker.position" to Triple(20.0, 20.0, 1.0),
        "event.winter.frozenTreasureTracker.position" to Triple(10.0, 80.0, 1.0),
        "event.spook.positionTimer" to Triple(20.0, 20.0, 1.0),
        "event.hoppityEggs.unclaimedEggs.position" to Triple(200.0, 120.0, 1.0),
    )

    private fun hud(from: String, to: String, defaultsOf: String = from, read: Convert = skyhanniHud): Rule {
        val def = hudDefaults[defaultsOf]
        return Rule(from, to, if (def != null) HudHelper.unlessAt(def.first, def.second, def.third, read) else read)
    }

    override val rules: List<Rule> = buildList {
        add(r("dungeon.cleanEnd.enabled", "dungeon_cleanup"))
        add(r("dungeon.cleanEnd.enabled", "dungeon_cleanup.clean_end"))
        for (k in listOf("hideSuperboomTNT", "hideBlessing", "hideReviveStone", "hidePremiumFlesh", "hideJournalEntry", "hideHealerOrbs")) {
            add(r("dungeon.objectHider.$k", "dungeon_cleanup"))
        }
        add(r("dungeon.objectHider.hideSuperboomTNT", "dungeon_cleanup.hidden_clutter", pick(listOf(
            "dungeon.objectHider.hideReviveStone" to "revive stones",
            "dungeon.objectHider.hideBlessing" to "blessings",
            "dungeon.objectHider.hideHealerOrbs" to "healer orbs",
            "dungeon.objectHider.hideSuperboomTNT" to "superboom tnt",
            "dungeon.objectHider.hidePremiumFlesh" to "premium flesh",
            "dungeon.objectHider.hideJournalEntry" to "journal entries",
        ))))
        add(r(DUNGEON_MESSAGES, "dungeon_cleanup", listsAny(dungeonMessages.keys)))
        add(r(DUNGEON_MESSAGES, "dungeon_cleanup.hidden_messages", entriesAs(dungeonMessages)))
        add(r("dungeon.secretChime.enabled", "secret_clicks.secret_chime"))
        add(r("dungeon.clickedBlocks.enabled", "secret_clicks.secret_boxes"))
        add(r("dungeon.clickedBlocks.chestColor", "secret_clicks.secret_box_color", color))
        add(r("dungeon.clickedBlocks.lockedChestColor", "secret_clicks.locked_box_color", color))
        add(r("dungeon.secretChime.soundPitch", "secret_clicks.secret_pitch", Converters.num))
        add(r("dungeon.showMilestonesDisplay", "run_timer", Converters.ifTrue(true)))
        add(joined("dungeon.showMilestonesDisplay", "run_timer.lines", Converters.ifTrue(listOf("Class Milestone"))))
        add(r("dungeon.deathCounterDisplay", "dungeon_teammates.death_counter"))
        add(r("dungeon.deathCounterDisplay", "dungeon_teammates"))
        add(r("dungeon.architectNotifier", "puzzle_timers.draft_prompt"))
        add(r("dungeon.architectNotifier", "puzzle_timers"))
        add(r("dungeon.objectHighlighter.starred.highlight", "dungeon_highlights.highlights[Starred Mobs and Fels]"))
        add(r("dungeon.objectHighlighter.starred.color", "dungeon_highlights.starred_color", color))
        add(r("dungeon.partyFinder.markIneligibleGroups", "party_finder.highlight_joinable"))
        add(r("dungeon.partyFinder.markMissingClass", "party_finder.highlight_missing_classes"))
        add(r("dungeon.partyFinder.floorAsStackSize", "party_finder.show_slot_badges"))
        add(r("dungeon.lividFinder.enabled", "floor_boss_solvers.livid_highlight"))
        add(r("dungeon.lividFinder.hideWrong", "floor_boss_solvers.hide_wrong_livids"))
        add(r("dungeon.chest.croesusOverlay", "chest_profit.croesus_summary"))
        add(r("dungeon.croesusUnopenedChestTracker", "chest_profit.croesus_run_states"))
        add(r("dungeon.terminalWaypoints", "terminal_progress.inactive_waypoints"))
        add(r("dungeon.creationCooldown.enabled", "dungeon_timer_huds.requeue_cooldown"))
        add(r("dungeon.creationCooldown.enabled", "dungeon_timer_huds"))
        add(r("dungeon.lowHealthAlert.enabled", "dungeon_teammates.low_health_alert"))
        add(r("dungeon.lowHealthAlert.enabled", "dungeon_teammates"))
        add(r(LEAP_OVERLAY, "spirit_leap"))
        for (slot in 1..4) add(r("$LEAP_KEYS.keybindOption$slot", "spirit_leap.slot_$slot", leapKey))
        add(r("dungeon.springBootsNotification", "dungeon_timer_huds.spring_boots"))
        add(r("dungeon.springBootsNotification", "dungeon_timer_huds"))
        add(r("dungeon.bloodCampTimer", "blood_camp"))
        add(r("dungeon.bloodCampTimer", "blood_camp.watcher_timer"))
        add(r("combat.instanceChestProfit.enabled", "chest_profit"))
        add(r("combat.instanceChestProfit.enabled", "chest_profit.reward_chest_profit"))
        add(r("combat.instanceChestProfit.croesusAllChestsOverlay", "chest_profit.croesus_profit"))

        add(r("chat.filterType.empty", "chat_filter"))
        add(r("chat.filterType.empty", "chat_filter.hide", pick(listOf(
            "chat.filterType.empty" to "Empty lines",
            "chat.filterType.killCombo" to "Kill combos",
            "chat.filterType.watchDog" to "Watchdog",
            "chat.filterType.teleportPads" to "teleport pads",
            "chat.filterType.warping" to "warping",
            "chat.filterType.welcome" to "profile and welcome",
            "chat.filterType.profileJoin" to "profile and welcome",
            "chat.filterType.guildEventExp" to "guild exp",
            "chat.filterType.stashMessages.hideAddedMessages" to "stash",
            "chat.hideSkyMall" to "sky mall, lottery and beekeeper",
            "chat.hideLottery" to "sky mall, lottery and beekeeper",
            "chat.hideSacksChange" to "sack changes",
            "misc.pets.hideAutopet" to "Autopet",
        ))))
        for (k in listOf("killCombo", "teleportPads", "warping", "welcome", "profileJoin", "guildEventExp")) {
            add(r("chat.filterType.$k", "chat_filter"))
        }
        add(r("chat.filterType.friendJoinLeft", "chat_filter.hide_join_leave_spam"))
        add(r("chat.filterType.friendJoinLeft", "chat_filter"))
        add(r("chat.filterType.watchDog", "chat_filter"))
        add(r("chat.hideSacksChange", "chat_filter"))
        add(r("misc.pets.hideAutopet", "chat_filter"))
        add(r("chat.playerMessage.enable", "player_chat_format"))
        add(r("chat.playerMessage.useLevelColorForName", "player_chat_format.level_color_name"))
        add(r("chat.playerMessage.playerRankHider", "player_chat_format.ranks", Converters.ifTrue("hide")))
        add(r("chat.copyChat", "chat_tools"))
        add(r("chat.peekChat", "chat_tools", bound))
        add(joined("chat.copyChat", "chat_tools.copy_right_click"))
        add(r("chat.peekChat", "chat_tools.peek_key", skyhanniKey))
        add(r("chat.skyBlockXPInChat", "skill_progress.skyblock_xp_chat"))

        add(r("combat.quiverConfig.quiverDisplay.enabled", "quiver_hud"))
        add(r("combat.quiverConfig.lowQuiverNotification", "quiver_hud.low_arrows_alert"))
        add(r("combat.quiverConfig.quiverDisplay.whenToShow", "quiver_hud.only_with_bow", oneOf("ONLY_BOW_HAND")))
        add(r("combat.stackDisplayConfig.enabled", "crimson_armor_stacks"))
        add(r("combat.bestiary.enabled", "bestiary_tracker"))
        add(r("combat.deployable.enabled", "deployables"))
        add(r("combat.flare.enabled", "deployables"))
        add(r("combat.flare.expireSound", "deployables.expiry_alert"))
        add(r("combat.endIsland.dragon.display", "dragon_fight"))
        add(r("combat.endIsland.dragon.display", "dragon_fight.dragon_info"))
        add(r("combat.endIsland.dragon.chat", "dragon_fight.dragon_weight_chat"))
        add(r("combat.endIsland.dragon.superiorNotify", "dragon_fight.superior_alert"))
        add(r("combat.endIsland.dragon.dragonProfitTracker.enabled", "dragon_fight"))
        add(r("combat.endIsland.dragon.dragonProfitTracker.enabled", "dragon_fight.dragon_profit"))
        add(r("combat.mobs.specialZealotHighlighter", "zealots_and_nodes"))
        add(r("combat.mobs.specialZealotHighlighter", "zealots_and_nodes.special_zealots"))
        add(r("slayer.slayerBossWarning.enabled", "slayer.quest_alerts[Boss Soon]"))
        add(r("slayer.slayerBossWarning.percent", "slayer.boss_soon_percent", Converters.num))
        addAll(either(listOf("slayer.timeToKillMessage", "slayer.slayerTimeMessages.timeToKill"), "slayer.chat_messages[Kill Time]"))
        add(r("slayer.questWarningTitle", "slayer.quest_alerts[Quest Warning]"))
        add(r("slayer.questWarning", "slayer.quest_alerts[Quest Warning]"))
        add(r("slayer.cocoonTitle", "slayer.quest_alerts[Cocoon]"))
        for (from in slayerTracker) addAll(section(from, "slayer", "quest_tracker"))
        add(r("slayer.blazes.hellion.hideDaggerWarning", "slayer_cleanup.hidden[Attunement and Hellion Chat]"))
        add(r("slayer.endermen.hideParticles", "slayer_cleanup.hidden[Particles During Your Boss]"))
        add(r("slayer.blazes.hellion.hideDaggerWarning", "slayer_cleanup"))
        add(r("slayer.endermen.hideParticles", "slayer_cleanup"))
        add(r("slayer.slayerMinibossHighlight", "slayer.highlights[Minibosses]"))
        add(r("slayer.itemProfitTracker.enabled", "slayer_profit"))
        add(r("slayer.itemsOnGround.enabled", "slayer_profit.ground_labels"))
        add(r("slayer.itemsOnGround.minimumPrice", "slayer_profit.minimum_value", Converters.num))
        addAll(any(voidgloomHelpers, "slayer.voidgloom[Beacons and Nukekubi]"))
        add(r("slayer.endermen.beacon.beaconColor", "slayer.beacon_color", color))
        add(r("combat.damageIndicator.enderSlayer.laserPhaseTimer", "slayer.voidgloom[Lazer Timer]", whileOn("combat.damageIndicator.enabled")))
        addAll(any(listOf("slayer.blazes.hellion.daggers", "slayer.blazes.firePillarDisplay"), "slayer.inferno[Attunements and Pillars]"))
        add(r("slayer.blazes.firePitsWarning", "slayer.inferno[Fire Pits]"))
        add(r("slayer.blazes.hellion.markRightHellionShield", "slayer.inferno[Dagger Hint]", whileOn("slayer.blazes.hellion.daggers")))
        add(r("slayer.blazes.hellion.coloredMobs", "slayer.inferno[Attunement Highlights]"))
        addAll(either(ownVampireBoss.map { "$it.twinClawsTitle" }, "slayer.riftstalker[Holy Ice]"))
        add(r("slayer.vampire.twinclawsDelay", "slayer.holy_ice_delay", Converters.num))
        add(r("slayer.vampire.killerSpring.highlight", "slayer.riftstalker[Killer Springs]"))

        add(r("fishing.trophyFishing.chatMessages.enabled", "trophy_fish_tracker.compact_chat"))
        add(r("fishing.trophyFishing.totalFishCaught", "trophy_fish_tracker.tooltip_counts"))
        add(r("fishing.trophyFishing.display.enabled", "trophy_fish_tracker.profile_counts", Converters.ifTrue(true)))
        for (alert in listOf("goldAlert", "diamondAlert")) {
            add(r("fishing.trophyFishing.chatMessages.$alert", "trophy_fish_tracker", Converters.ifTrue(true)))
        }
        add(r("fishing.trophyFishing.chatMessages.goldAlert", "trophy_fish_tracker.rarity_alerts", pick(listOf(
            "fishing.trophyFishing.chatMessages.goldAlert" to "gold",
            "fishing.trophyFishing.chatMessages.diamondAlert" to "diamond",
        ))))
        add(r("fishing.trophyFishing.chatMessages.duplicateHider", "trophy_fish_tracker.hide_repeats", pick(listOf(
            "fishing.trophyFishing.chatMessages.bronzeHider" to "bronze",
            "fishing.trophyFishing.chatMessages.silverHider" to "silver",
        )), listOf("fishing.trophyFishing.chatMessages.duplicateHider")))
        add(r("fishing.trophyFishing.geyserOptions.drawBox", "geyser"))
        add(r("fishing.trophyFishing.geyserOptions.hideParticles", "geyser"))
        add(r("fishing.trophyFishing.geyserOptions.drawBox", "geyser.geyser_box"))
        add(r("fishing.trophyFishing.geyserOptions.boxColor", "geyser.geyser_color", color))
        add(r("fishing.trophyFishing.geyserOptions.onlyWithRod", "geyser.geyser_only_fishing"))
        add(r("fishing.trophyFishing.geyserOptions.hideParticles", "geyser.hide_geyser_particles"))
        addAll(FISHING_EXTRA_SECTIONS.rules("fishing.trophyFishing.sulphurSkitterBox.enabled", listOf("extras[Sulphur Skitter]")))
        add(r("fishing.trophyFishing.sulphurSkitterBox.boxColor", "fishing_extras.skitter_color", color))
        add(r("fishing.trophyFishing.goldenFishTimer.enabled", "golden_fish"))
        add(r("fishing.trophyFishing.goldenFishTimer.enabled", "golden_fish.golden_fish_timer"))
        add(r("fishing.trophyFishing.goldenFishTimer.highlight", "golden_fish.golden_fish_highlight"))
        add(r("fishing.trophyFishing.goldenFishTimer.throwRodWarning", "golden_fish.throw_warning"))
        add(r("fishing.trophyFishing.goldenFishTimer.throwRodWarningTime", "golden_fish.throw_warning_seconds", Converters.num))
        add(r("fishing.wormholeFinder.enabled", "fishing_spots"))
        add(r("fishing.wormholeFinder.enabled", "fishing_spots.wormhole_finder"))
        add(r("fishing.wormholeFinder.departureAlert", "fishing_spots.wormhole_gone"))
        add(r("fishing.guessHotspotRadar", "fishing_spots"))
        add(r("fishing.guessHotspotRadar", "fishing_spots.radar_guess"))
        addAll(FISHING_EXTRA_SECTIONS.rules("fishing.thunderSpark.highlight", listOf("extras[Thunder Sparks]")))
        add(r("fishing.thunderSpark.color", "fishing_extras.spark_color", color))
        add(r("fishing.barnTimer.enabled", "barn_timer"))
        add(r("fishing.barnTimer.warnPersonalCap", "barn_timer.personal_cap_alert"))
        add(r("fishing.barnTimer.warnGlobalCap", "barn_timer.global_cap_alert"))
        add(r("fishing.bobberTimer.enabled", "bobber_timer"))
        add(r("fishing.bobberTimer.startOnLiquidTouch", "bobber_timer.start_on_liquid"))
        add(r("fishing.chumBucketHider.enabled", "fishing_cleanup"))
        add(r("fishing.chumBucketHider.enabled", "fishing_cleanup.hide_chum_buckets"))
        add(r("fishing.muteBanshee", "fishing_cleanup.mute_banshee"))
        add(r("fishing.muteBanshee", "fishing_cleanup"))
        addAll(FISHING_EXTRA_SECTIONS.rules("fishing.fishedItemName.enabled", listOf("extras[Fished Item Names]")))
        add(r("fishing.fishedItemName.showBaits", "fishing_extras.show_baits"))
        add(r("fishing.fishingBaitDisplay.enabled", "fishing_bait"))
        add(r("fishing.fishingBaitDisplay.enabled", "fishing_bait.bait_display"))
        add(r("fishing.fishingBaitWarnings.noBaitWarning", "fishing_bait.no_bait_warning"))
        add(r("fishing.fishingBaitWarnings.baitChangeWarning", "fishing_bait.bait_change_warning"))
        add(r("fishing.rareCatches.alertOwnCatches", "sea_creature_alert"))
        add(r("fishing.rareCatches.alertOwnCatches", "sea_creature_alert.rare"))
        add(r("fishing.rareCatches.alertOtherCatches", "sea_creature_alert.others_rare"))
        add(r("fishing.rareCatches.announceRareInParty", "sea_creature_alert.party_chat"))
        add(r("fishing.rareCatches.playSound", "sea_creature_alert.sound"))
        add(r("fishing.lootshareRange", "lootshare_range"))
        add(r("fishing.healthDisplay.limit", "sea_creature_alert.health_rows", Converters.num))
        add(r("fishing.seaCreatureKillTimer", "sea_creature_alert.kill_time"))
        add(r("fishing.shortenFishingMessage", "sea_creature_alert.catch_chat", Converters.ifTrue("short")))
        add(r("fishing.fishingProfitTracker.enabled", "fishing_profit"))
        addAll(FISHING_TRACKER_SECTIONS.rules("fishing.seaCreatureTracker.enabled", listOf("parts[Sea Creatures]")))
        add(r("fishing.seaCreatureTracker.showPercentage", "fishing_tracker.show_share"))
        add(r("fishing.seaCreatureTracker.countDouble", "fishing_tracker.count_double_hooks"))
        add(r("fishing.totemOfCorruption.showOverlay", "totem_of_corruption"))
        add(r("fishing.totemOfCorruption.outlineType", "totem_of_corruption", noneOf("NONE")))
        add(r("fishing.totemOfCorruption.showOverlay", "totem_of_corruption.totem_overlay"))
        add(r("fishing.totemOfCorruption.ownTotemOnly", "totem_of_corruption.totem_own_only"))
        add(r("fishing.totemOfCorruption.distanceThreshold", "totem_of_corruption.totem_max_distance", Converters.num))
        add(r("fishing.totemOfCorruption.outlineType", "totem_of_corruption.totem_range", noneOf("NONE")))
        add(r("fishing.totemOfCorruption.color", "totem_of_corruption.totem_color", color))
        add(r("fishing.totemOfCorruption.warnWhenAboutToExpire", "totem_of_corruption.totem_warning_seconds", Converters.num))
        add(r("fishing.totemOfCorruption.hideParticles", "totem_of_corruption.totem_hide_particles"))
        add(r("fishing.lavaReplacement.enabled", "lava_replacement"))
        add(r("fishing.sharkFishCounter", "fishing_festival"))

        add(r("mining.miningEvent.enabled", "mining_events"))
        add(r("mining.powderTracker.enabled", "powder_session"))
        add(r("mining.powderChestTimer.enabled", "powder_chests"))
        add(r("mining.powderChestTimer.drawTimerOnChest", "powder_chests.chest_timer"))
        add(r("mining.powderChestTimer.staticColor", "powder_chests.color", color, listOf("mining.powderChestTimer.useStaticColor")))
        add(r("mining.muteHighHeat", "mining_qol.mute_high_heat"))
        add(r("mining.darkMonolith.highlight.enabled", "dark_monolith.dark_monolith"))
        add(r("mining.darkMonolith.title.enabled", "dark_monolith.dark_monolith_title"))
        add(r("mining.crystalHollowsAreaWalls.enabled", "crystal_hollows.area_walls"))
        add(r("mining.crystalHollowsAreaWalls.enabled", "crystal_hollows"))
        addAll(both("mining.crystalHighlighter.enabled", "crystal_hollows", "nucleus_barriers"))
        add(r("mining.crystalNucleusTracker.enabled", "crystal_nucleus.nucleus_profit"))
        add(r("mining.crystalNucleusTracker.professorUsage", "crystal_nucleus.professor_payment", Converters.map(mapOf(
            "ROBOT_PARTS" to "Robot parts", "PRECURSOR_APPARATUS" to "Precursor apparatus",
        ))))
        add(r("mining.metalDetector.metalDetectorSolver", "metal_detector"))
        add(r("mining.metalDetector.showTimeTaken", "metal_detector.time_taken"))
        add(r("mining.metalDetector.muteMetalDetectorSound", "metal_detector.mute_detector"))
        add(r("mining.coldOverlay.enabled", "cold"))
        add(r("mining.coldOverlay.enabled", "cold.cold_overlay"))
        add(r("mining.coldOverlay.coldThreshold", "cold.cold_overlay_start", Converters.num))
        add(r("mining.coldOverlay.maxAlpha", "cold.cold_overlay_opacity", Converters.num))
        add(r("mining.notifications.notifications", "cold", listsEntry("COLD", "mining.notifications.enabled")))
        add(r("mining.notifications.notifications", "cold.cold_alert", listsEntry("COLD", "mining.notifications.enabled")))
        add(r("mining.notifications.coldThreshold", "cold.cold_threshold", negative))
        add(r("mining.fossilExcavator.solver.enabled", "fossil_solver"))
        add(r("mining.fossilExcavator.solver.showPercentage", "fossil_solver.show_chances"))
        add(r("mining.fossilExcavator.tooltipHider.hideDirt", "fossil_solver.hide_dirt_tooltips"))
        add(r("mining.glaciteMineshaft.corpseTracker.enabled", "mineshaft"))
        add(r("mining.glaciteMineshaft.mineshaftDetectionConfig.mineshaftDetection", "mineshaft"))
        add(r("mining.glaciteMineshaft.mineshaftDetectionConfig.mineshaftDetection", "mineshaft.announce_type"))
        addAll(either(corpseWaypoints, "mineshaft"))
        addAll(either(corpseWaypoints, "mineshaft.corpse_waypoints"))
        addAll(either(corpseSharing, "mineshaft.corpse_chat"))
        add(r("mining.notifications.notifications", "mineshaft.mineshaft_alert", listsEntry("MINESHAFT_SPAWN", "mining.notifications.enabled")))
        add(r("mining.mineshaftPityDisplay.enabled", "mineshaft.pity_counter"))
        add(r("mining.tunnelMaps.enable", "tunnel_maps"))
        add(r("mining.tunnelMaps.pathColor", "tunnel_maps.path_color", color))
        add(r("mining.tunnelMaps.dynamicPathColor", "tunnel_maps.gemstone_colors"))
        add(r("mining.tunnelMaps.pathWidth", "tunnel_maps.path_width", Converters.num))
        add(r("mining.tunnelMaps.nextSpotHotkey", "tunnel_maps.next_spot", skyhanniKey))
        add(r("mining.flowstateHelper.enabled", "flowstate_helper"))
        add(r("mining.gemstoneMoneyPerHour.enabled", "gemstone_tracker"))
        add(r("mining.gemstoneMoneyPerHour.gemstoneType", "gemstone_tracker.sell_as", Converters.text))
        add(r("mining.highlightCommissionMobs", "commission_waypoints.highlight_mobs"))
        add(r("mining.highlightCommissionMobs", "commission_waypoints"))
        add(r("mining.highlightPrecisionMiningParticles", "pickaxe_ability.precision_mining"))
        add(r("mining.highlightPrecisionMiningParticles", "pickaxe_ability"))
        add(r("mining.hotm.highlightEnabledPerks", "hotm_helper"))
        add(r("mining.hotm.highlightEnabledPerks", "hotm_helper.highlight_perks"))
        add(r("mining.hotm.levelStackSize", "hotm_helper.show_levels"))

        add(r("crimsonIsle.ashfang.gravityOrbs.enabled", "ashfang.ashfang_gravity_orbs"))
        add(r("crimsonIsle.ashfang.blazingSouls.enabled", "ashfang.ashfang_blazing_souls"))
        add(r("crimsonIsle.ashfang.freezeCooldown", "ashfang.ashfang_freeze"))
        add(r("crimsonIsle.ashfang.nextResetCooldown", "ashfang.ashfang_reset"))
        add(r("crimsonIsle.reputationHelper.enabled", "crimson_reputation.reputation_helper"))
        add(r("crimsonIsle.reputationHelper.hideComplete", "crimson_reputation.hide_ready_quests"))
        add(r("crimsonIsle.matriarchHelper.highlight", "matriarch", whileOn("crimsonIsle.matriarchHelper.enabled")))
        add(r("crimsonIsle.matriarchHelper.highlightColor", "matriarch.pearl_color", color))
        addAll(any(listOf("crimsonIsle.pabloHelper", "crimsonIsle.sirihHelper", "crimsonIsle.avoriusHelper"), "crimson_reputation.npc_sack_hints"))
        add(r("crimsonIsle.reputationHelper.rescueMission.hostagePath", "rescue_mission"))
        add(r("crimsonIsle.reputationHelper.rescueMission.variant", "rescue_mission.rescue_variant", Converters.map(mapOf("ONE" to "1", "TWO" to "2"))))
        add(r("crimsonIsle.volcanoExplosivity", "crimson_bosses.volcano_explosivity"))
        add(r("crimsonIsle.minibossRespawnTimer", "crimson_bosses", Converters.ifTrue(true)))
        add(r("crimsonIsle.vanquisherShare.enabled", "vanquisher_alert.share_vanquisher_coords"))
        add(r("crimsonIsle.showDojoRankDisplay", "dojo_helpers.rank_display"))

        for (k in listOf("timer.enabled", "motesOrbs.enabled", "cruxTalisman.enabled", "punchcard.gui", "motes.motesPerSession", "area.mountaintop.ubikReminder")) {
            add(r("rift.$k", "rift_info"))
        }
        add(r("rift.motes.motesPerSession", "rift_info.motes_display"))
        add(r("rift.area.mountaintop.ubikReminder", "rift_info.ubik_reminder"))
        add(r("rift.timer.enabled", "rift_info.rift_timer"))
        add(r("rift.timer.maxTime", "rift_info.rift_timer_max"))
        add(r("rift.motesOrbs.enabled", "rift_info.motes_orbs"))
        add(r("rift.cruxTalisman.enabled", "rift_info.crux_display"))
        add(r("rift.punchcard.gui", "rift_info.punchcard"))
        add(r("rift.enigmaSoulWaypoints.enabled", "enigma_souls"))
        add(r("rift.enigmaSoulWaypoints.color", "enigma_souls.missing_color", color))
        add(r("rift.area.westVillage.verminTracker.enabled", "west_village.vermin_counter"))
        add(r("rift.area.westVillage.gunthersRace.enabled", "west_village.gunther_race"))
        add(r("rift.area.westVillage.hacking.solver", "west_village.kloon_hacking"))
        add(r("rift.area.westVillage.hacking.waypoints", "west_village.kloon_waypoints"))
        for (k in listOf("verminTracker.enabled", "gunthersRace.enabled", "hacking.solver", "hacking.waypoints")) {
            add(r("rift.area.westVillage.$k", "west_village"))
        }
        for (from in wyldWoods) add(r(from, "wyld_woods"))
        add(r("rift.area.wyldWoods.shyWarning", "wyld_woods.shy_warning"))
        add(r("rift.area.wyldWoods.larvas.highlight", "wyld_woods.larva_highlight"))
        add(r("rift.area.wyldWoods.odonata.highlight", "wyld_woods.odonata_highlight"))
        add(r("rift.area.dreadfarm.wiltedBerberis.enabled", "dreadfarm"))
        add(r("rift.area.dreadfarm.wiltedBerberis.enabled", "dreadfarm.wilted_berberis"))
        add(r("rift.area.dreadfarm.agaricusCap", "dreadfarm"))
        add(r("rift.area.dreadfarm.agaricusCap", "dreadfarm.agaricus_cap"))
        addAll(both("rift.area.dreadfarm.voltCrux.voltRange", "dreadfarm", "volt_lightning"))
        addAll(both("rift.area.dreadfarm.voltCrux.voltMoodMeter", "dreadfarm", "volt_mood"))
        add(r("rift.area.mirrorverse.craftingRoom.enabled", "mirrorverse"))
        add(r("rift.area.mirrorverse.craftingRoom.enabled", "mirrorverse.crafting_room"))
        add(r("rift.area.mirrorverse.danceRoomHelper.enabled", "mirrorverse"))
        add(r("rift.area.mirrorverse.danceRoomHelper.enabled", "mirrorverse.dance_room"))
        for (from in mirrorverseParkour) add(r(from, "mirrorverse"))
        addAll(any(mirrorverseParkour, "mirrorverse.mirrorverse_waypoints"))
        add(r("rift.area.livingCave.livingMetal.enabled", "living_cave"))
        add(r("rift.area.livingCave.livingMetal.enabled", "living_cave.living_metal"))
        add(r("rift.area.livingCave.livingMetalSuitProgress.enabled", "living_cave.living_metal_suit"))
        add(r("rift.area.stillgoreChateau.bloodEffigies.enabled", "stillgore_chateau"))
        add(r("rift.area.stillgoreChateau.bloodEffigies.enabled", "stillgore_chateau.effigy_waypoints"))
        add(r("rift.area.stillgoreChateau.highlightSplatterHearts", "stillgore_chateau"))
        add(r("rift.area.stillgoreChateau.highlightSplatterHearts", "stillgore_chateau.splatter_hearts"))
        add(r("rift.area.mountaintop.sunGecko.enabled", "mountaintop"))
        add(r("rift.area.mountaintop.sunGecko.enabled", "mountaintop.sun_gecko"))
        add(r("rift.area.mountaintop.timite.evolutionTimer", "mountaintop.timite_timer"))
        for (from in colosseum) add(r(from, "colosseum"))
        add(r("rift.area.colosseum.highlightBlobbercysts", "colosseum.blobbercyst"))
        add(r("rift.area.colosseum.killZoneWarning", "colosseum.kill_zone"))
        add(r("rift.area.colosseum.tentacleWaypoints", "colosseum.tentacle_hits"))

        addAll(section("garden.visitors.shoppingList.enabled", "visitors", "show_shopping_list"))
        add(r("garden.visitors.shoppingList.showPrice", "visitors.show_prices"))
        addAll(any(listOf("garden.visitors.shoppingList.inBazaarAlley", "garden.visitors.shoppingList.inFarmingAreas"), "visitors.outside_garden"))
        addAll(section(VISITOR_STATS, "visitors", "show_stats"))
        add(r("garden.visitors.compactRewardChat", "visitors.compact_chat"))
        add(r("garden.visitors.hideChat", "visitors.hide_dialogue"))
        addAll(section("garden.visitors.inventory.showPrice", "visitors", "show_offer_profit"))
        addAll(any(listOf("garden.visitors.rewardWarning.notifyInChat", "garden.visitors.rewardWarning.showOverName"), "visitors.rare_reward_warning"))
        add(r(VISITOR_HIGHLIGHT, "visitors", Converters.whenOn(visitorColors, true)))
        add(joined(VISITOR_HIGHLIGHT, "visitors.highlight", visitorColors))
        add(r("garden.visitors.timer.sixthVisitorWarning", "garden_alerts.visitor_full_alert", whileOn("garden.visitors.timer.enabled")))
        addAll(gardenLines("garden.visitors.timer.enabled", listOf("Visitors", "Next Visitor")))
        for (from in composterSwitches) {
            add(r(from, "composter_menu"))
            addAll(gardenLines(from, listOf("Composter", "Composter Levels")))
        }
        add(r("garden.composters.overlay", "composter_menu.overlay"))
        add(r("garden.composters.warnAlmostEmpty", "garden_alerts.composter_alerts"))
        add(r("garden.composters.notifyLow.enabled", "garden_alerts.low_alert"))
        add(r("garden.composters.notifyLow.organicMatter", "garden_alerts.low_organic_matter", Converters.scale(0.001)))
        add(r("garden.composters.notifyLow.fuel", "garden_alerts.low_fuel", Converters.scale(0.001)))
        addAll(gardenLines("garden.jacobContest.nextContest.display", listOf("Jacob Contest")))
        add(r("garden.jacobContest.nextContest.warn", "garden_alerts.jacob_countdown_alert"))
        add(r("garden.jacobContest.nextContest.warnTime", "garden_alerts.alert_lead_minutes", Converters.scale(1.0 / 60.0)))
        addAll(either(listOf("garden.armorDropTracker.enabled", "garden.rareCropTracker.enabled"), "rare_crops"))
        addAll(either(listOf("garden.armorDropTracker.hideChat", "garden.rareCropTracker.hideChat"), "rare_crops.hide_rare_crop_chat"))
        add(r("garden.jacobContest.contestSummary.enabled", "jacob_contest_summary"))
        add(r("garden.jacobContest.contestSummary.enabled", "jacob_contest_summary.chat_summary"))
        for (from in gardenMenus) add(r(from, "garden_menus"))
        addAll(either(skyMartPrices, "garden_menus.skymart_prices"))
        add(r("garden.anitaShop.medalProfitEnabled", "garden_menus.anita_prices"))
        addAll(any(contestTargets, "garden_menus.contest_targets"))
        addAll(both("garden.jacobContest.personalBests.increaseFF", "jacob_contest_summary", "personal_best"))
        add(r("garden.jacobContest.zorroCapeProtection", "garden_menus.zorro_protection"))
        addAll(gardenLines("garden.moneyPerHours.display", listOf("Money per Crop")))
        add(r("garden.moneyPerHours.showOnlyBest", "garden_info_hud.rows", Converters.num))
        add(r("garden.cropMilestones.next.showOnlyBest", "crop_milestones.best_crop_count", Converters.num))
        addAll(gardenLines("garden.farmingFortunes.display", listOf("Farming Fortune", "Crop Fortune")))
        addAll(gardenLines(
            "garden.eliteFarmersLeaderboards.display", listOf("Farming Weight"), listsEntry("WEIGHT", "garden.eliteFarmersLeaderboards.enabled"),
        ))
        addAll(gardenLines("garden.gardenLevels.display", listOf("Garden Level")))
        add(r("garden.cropMilestones.progress", "crop_milestones"))
        addAll(gardenLine(listOf(MILESTONE_TEXT, BPS_TRACKER_TEXT), "Blocks per Second", blocksPerSecondShown))
        addAll(gardenLine(speedLine, "Farming Speed"))
        add(r("garden.optimalSpeeds.warning", "garden_info_hud.speed_warning"))
        addAll(either(cropSpeeds.map { "$CUSTOM_SPEED.${it.first}" }, "garden_info_hud.custom_speeds", customSpeeds))
        for (from in pestTracker) addAll(PEST_SECTIONS.rules(from, pestTrackerSections))
        add(joined("garden.pests.pestSpawn.showTitle", "pests.alerts[Pest Spawn]", whileAnyOn(pestTracker)))
        add(r("garden.pests.spray.expiryNotification", "pests.alerts[Spray Expired]", whileAnyOn(pestTracker)))
        addAll(PLOT_SECTIONS.rules(PEST_PLOT_BORDERS, listOf("parts[Plot Border]")))
        addAll(PEST_SECTIONS.rules(PEST_PLOT_BORDERS, listOf("show[Infested Plot Borders]", "show[Infested Plot Waypoints]")))
        addAll(PLOT_SECTIONS.rules(PEST_VACUUM_GUESS, listOf("parts[Plot Border]")))
        addAll(PEST_SECTIONS.rules(PEST_VACUUM_GUESS, listOf("show[Vacuum Trail Waypoint]", "show[Infested Plot Waypoints]")))
        add(r("garden.pests.pestTimer.cooldownOverWarning", "pests.alerts[Pest Cooldown]", whileAnyOn(pestTracker)))
        add(r(PEST_TRAP_WARNINGS, "pests.alerts[Pest Trap Full]", listsEntry("TRAP_FULL")))
        add(r(PEST_TRAP_WARNINGS, "pests.alerts[Pest Trap No Bait]", listsEntry("NO_BAIT")))
        addAll(PEST_SECTIONS.rules("garden.pests.pestProfitTracker.enabled", emptyList()))
        add(r("garden.pests.pestProfitTracker.enabled", "pests.show[Profit Tracker]"))
        add(r("garden.pests.pestProfitTracker.hideChat", "pests.hide_chat"))
        add(r("garden.yawPitchDisplay.enabled", "yaw_and_pitch"))
        add(r("garden.cropStartLocation.enabled", "crop_start_location"))
        add(r("garden.cropStartLocation.mode", "crop_start_location.mode", Converters.map(mapOf("START" to "start", "LAST_FARMED" to "last farmed", "BOTH" to "both"))))
        for (from in greenhouse) add(r(from, "greenhouse_helper"))
        add(r("garden.greenhouse.phantomleafSolver", "greenhouse_helper.phantomleaf_solver"))
        add(r("garden.dnaAnalyzerSolver.enabled", "greenhouse_helper.dna_solver"))
        for (path in mouseReducerPaths) {
            add(r("$path.keybind", "farming_mouse_lock", bound))
            add(r("$path.autoEnable", "farming_mouse_lock"))
            add(r("$path.autoEnable", "farming_mouse_lock.auto_reduce"))
            add(r("$path.keybind", "farming_mouse_lock.reduce_key", mouseKey(false)))
            add(r("$path.keybind", "farming_mouse_lock.lock_key", mouseKey(true)))
            add(r("$path.reducingPercent", "farming_mouse_lock.reduced_percent", Converters.num))
            add(r("$path.onGround", "farming_mouse_lock.ground_only"))
        }
        addAll(both("garden.sensitivityReducer.enabled", "farming_mouse_lock", "auto_reduce"))
        add(r("garden.sensitivityReducer.reducingFactor", "farming_mouse_lock.reduced_percent", percentOfFactor))

        add(r("event.bingo.bingoCard.enabled", "bingo_card"))
        add(r("event.bingo.bingoCard.bingoSplashGuide", "bingo_card.goal_tips"))
        add(r("event.diana.warnOnChainComp", "diana.burrows[Use Spade Reminder]"))
        add(r("event.diana.highlightRareMobs", "diana.rare_mobs[Highlight]"))
        add(r("event.diana.color", "diana.inquisitor_color", color))
        add(r("event.diana.guess", "diana.burrows[Spade Guess]"))
        add(r("event.diana.guessFromArrow", "diana.burrows[Arrow Guess]"))
        add(r("event.diana.burrowsNearbyDetection", "diana.burrows[Burrow Waypoints]"))
        add(r("event.diana.keyBindWarp", "diana.warp_key", skyhanniKey))
        add(r("event.diana.clearOnWorldChange", "diana.clear_on_world_change"))
        add(r("event.diana.muteBuggedSpade", "diana.hide[Spade Sounds]"))
        add(r("event.diana.dianaProfitTracker.enabled", "diana.tracker_lines[Loot]"))
        add(r("event.diana.mythologicalMobtracker.showPercentage", "diana.tracker_lines[Rare Mob Percentages]"))
        add(r("event.diana.rareMobsSharing.shareMobToggles.minosInquisitor", "diana.shared_mob_types", pick(dianaMobs("shareMobToggles"))))
        add(r("event.diana.rareMobsSharing.receiveMobToggles.minosInquisitor", "diana.received_mob_types", pick(dianaMobs("receiveMobToggles"))))
        add(r("event.diana.petWarning", "diana.alerts[Griffin Pet Warning]"))
        for (burrow in listOf("start", "mob", "treasure")) {
            add(r("event.diana.burrowCustomization.${burrow}BurrowColor", "diana.${burrow}_color", color))
        }
        add(r("event.diana.ignoredWarpsList", "diana.warps", warpsNotIgnored))
        add(r("event.diana.rareMobsSharing.enabled", "diana.rare_mobs[Share Coordinates]"))
        add(r("event.winter.frozenTreasureTracker.enabled", "winter_island.frozen_treasure"))
        add(r("event.winter.jyrreTimer.enabled", "winter_island.jyrre_timer"))
        add(r("event.winter.newYearCakeReminder", "reminders.new_year_cake_reminder"))
        add(r("inventory.cakeTracker.enabled", "reminders.new_year_cake_helper"))
        add(r("event.anniversaryCelebration400.highlightDailyTasks", "century_raffle.raffle_tasks"))
        add(r("event.hoppityEggs.hoppityCallWarning.enabled", "hoppitys_hunt.call_warning"))
        add(r("event.hoppityEggs.eventSummary.enabled", "hoppitys_hunt.event_summary"))
        add(r("event.hoppityEggs.waypoints.enabled", "hoppitys_hunt.egg_locator"))
        add(r("event.hoppityEggs.chat.compact", "hoppitys_hunt.compact_chat"))
        add(r("event.spooky.spookyChests.enabled", "spooky_festival.spooky_chest_alert"))
        add(r("event.spooky.spookyChests.playSound", "spooky_festival.spooky_chest_sound"))
        add(joined("event.spook.primalFearSolver.math", "spooky_festival.math_solver"))
        add(r("event.spook.primalFearTimer", "spooky_festival.primal_fear_alert"))
        add(r("event.carnival.zombieShootout.enabled", "carnival.shootout_highlight"))
        add(r("event.carnival.zombieShootout.zombieTimer", "carnival.shootout_timers"))
        add(r("event.carnival.zombieShootout.highestOnly", "carnival.shootout_highest_only"))
        add(r("event.carnival.fruitDigging.enabled", "carnival.fruit_solver"))
        add(r("inventory.chocolateFactory.enabled", "chocolate_factory"))
        add(r("inventory.chocolateFactory.statsDisplay", "chocolate_factory.show_stats"))
        add(r("inventory.chocolateFactory.highlightUpgrades", "chocolate_factory.factory_best_upgrade"))
        add(r("inventory.chocolateFactory.barnCapacityThreshold", "chocolate_factory.barn_warning_space", Converters.num))
        add(r("inventory.chocolateFactory.timeTowerReminder", "chocolate_factory.time_tower_reminder"))
        add(r("inventory.chocolateFactory.chocolateShopPrice.enabled", "chocolate_factory.shop_price"))
        add(r("inventory.chocolateFactory.chocolateUpgradeWarnings.upgradeWarning", "chocolate_factory.upgrade_ready_alert"))
        add(r("inventory.chocolateFactory.rabbitWarning.rabbitWarningLevel", "chocolate_factory.stray_rabbit_alert", noneOf("NONE")))
        addAll(section("gui.mayorOverlay.enabled", "mayor", "show_hud"))
        add(r("gui.mayorOverlay.showPerks", "mayor.show_perks"))

        add(r("inventory.customWardrobe.enabled", "custom_wardrobe"))
        for (slot in 1..9) {
            add(r("$WARDROBE_KEYS.slot$slot", "wardrobe_keybinds.equip_$slot", skyhanniKey, wardrobeKeysOn))
            add(r("$LOADOUT_KEYS.slot$slot", "wardrobe_keybinds.equip_$slot", loadoutKeyUnlessWardrobe, loadoutKeysOn))
        }
        for (slot in 10..12) add(r("$LOADOUT_KEYS.slot$slot", "wardrobe_keybinds.equip_$slot", skyhanniKey, loadoutKeysOn))
        add(r("inventory.itemPickupLog.enabled", "item_pickup_log"))
        add(r("inventory.itemPickupLog.expireAfter", "item_pickup_log.display_seconds", Converters.num))
        addAll(SACK_SECTIONS.rules("inventory.sackDisplay.enabled", listOf("display")))
        add(r("inventory.sackDisplay.showPrice", "sacks.show_value"))
        add(r("inventory.chestValueConfig.enabled", "chest_value"))
        add(r("inventory.chestValueConfig.enableInDungeons", "chest_value.in_dungeons"))
        add(r("inventory.chestValueConfig.itemToShow", "chest_value.top_items", Converters.num))
        add(r("inventory.chestValueConfig.hideBelow", "chest_value.minimum_value", Converters.num))
        addAll(section("inventory.estimatedItemValues.enabled", "item_value_tooltip", "estimated_value"))
        add(r("inventory.pageScrolling.enable", "input_tweaks"))
        add(r("inventory.pageScrolling.enable", "input_tweaks.page_scroll"))
        add(r("inventory.pageScrolling.invertScroll", "input_tweaks.invert_page_scroll"))
        for (from in auctionHelpers) add(r(from, "auction_helpers"))
        add(r("inventory.auctions.auctionOutbid", "auction_helpers.outbid_alert"))
        add(joined("inventory.auctions.autoCopyUnderbidPrice", "auction_helpers.auto_copy_underbid"))
        add(r("inventory.auctions.copyUnderbidKeybind", "auction_helpers.copy_underbid_key", skyhanniKey))
        add(r("inventory.anvilCombineHelper", "anvil_helper"))
        add(r("inventory.anvilCombineHelper", "anvil_helper.highlight_matches"))
        add(r("inventory.itemAbilities.itemAbilityCooldown", "item_cooldowns"))
        add(r("inventory.enchantParsing.colorParsing", "enchant_colors"))
        add(r("inventory.enchantParsing.boldPerfectEnchant", "enchant_colors.bold_perfect"))
        for ((tier, setting) in enchantTiers) add(r("inventory.enchantParsing.${tier}EnchantColor", "enchant_colors.$setting", namedColor))
        add(r(EXPERIMENT_ADDONS, "experiment_solvers"))
        add(r("inventory.experimentationTable.addons.highlightNextClick", "experiment_solvers", whenPaths = listOf(EXPERIMENT_ADDONS)))
        add(r("inventory.experimentationTable.addons.preventMisclicks", "experiment_solvers.block_wrong", whileOn("inventory.experimentationTable.addons.enabled")))
        add(r("inventory.experimentationTable.superpairs.clickedItemsVisible.enabled", "experiment_solvers"))
        add(r("inventory.experimentationTable.superpairs.clickedItemsVisible.enabled", "experiment_solvers.superpairs_items"))
        add(r("inventory.experimentationTable.superpairs.highlightPairs", "experiment_solvers.superpairs_highlights"))
        addAll(both("inventory.personalCompactor.enabled", "container_preview", "compactors"))
        add(r(STACKING_ENCHANT_PROGRESS, "tooltip_info", Converters.ifTrue(true), listOf("inventory.enchantParsing.colorParsing")))
        add(r(STACKING_ENCHANT_PROGRESS, "tooltip_info.stacking_enchant_progress", whileOn("inventory.enchantParsing.colorParsing")))
        for (from in evolvingItemTimes) add(r(from, "tooltip_info", Converters.ifTrue(true)))
        addAll(any(evolvingItemTimes, "tooltip_info.evolving_item_progress"))
        add(r("inventory.itemNumberAsStackSize", "item_badges.menu_level", Converters.whenOn(listsAny(leveledMenuItems), true)))
        add(r(TAB_WIDGETS_ON, "tab_hud", showsOnlyPortedTabWidgets))
        add(r(TAB_WIDGETS, "tab_hud.widgets", entriesAs(tabWidgets), listOf(TAB_WIDGETS_ON)))
        add(r("gui.customScoreboard.enabled", "custom_scoreboard"))
        add(r("$SCOREBOARD.scoreboardEntries", "custom_scoreboard.entries", scoreboardLines))
        add(r("$SCOREBOARD.scoreboardEntries", "custom_scoreboard.order", scoreboardOrder))
        add(r("gui.customScoreboard.display.mayor.showMayorPerks", "custom_scoreboard.mayor_details[Perks]"))
        add(r("gui.customScoreboard.display.mayor.showTimeTillNextMayor", "custom_scoreboard.mayor_details[Timer]"))
        add(r("gui.customScoreboard.display.maxwell.showMagicalPower", "custom_scoreboard.magical_power"))
        add(r("gui.customScoreboard.display.showProfileName", "custom_scoreboard.profile_name"))
        add(r("gui.customScoreboard.background.enabled", "custom_scoreboard.background"))
        add(r("gui.customScoreboard.background.outline.enabled", "custom_scoreboard.outline"))
        add(r("$SCOREBOARD.background.color", "custom_scoreboard.background_color", color))
        add(r("$SCOREBOARD.background.outline.colorTop", "custom_scoreboard.outline_color", color))
        add(r("$SCOREBOARD.display.hideVanillaScoreboard", "custom_scoreboard.hide_vanilla"))
        add(r("$SCOREBOARD.display.numberFormat", "custom_scoreboard.number_format", Converters.text))
        add(r("$SCOREBOARD.display.numberDisplayFormat", "custom_scoreboard.number_display", Converters.map(numberStyles)))
        add(r("$SCOREBOARD.display.textAlignment", "custom_scoreboard.line_align", Converters.map(alignments)))
        add(r("$SCOREBOARD.display.arrow.arrowAmountDisplay", "custom_scoreboard.arrow_percent", oneOf("PERCENTAGE")))
        add(r("$SCOREBOARD.display.mayor.showExtraMayor", "custom_scoreboard.mayor_details[Minister]"))
        add(r("$SCOREBOARD.display.party.showPartyEverywhere", "custom_scoreboard.party_everywhere"))
        add(r("$SCOREBOARD.display.party.maxPartyList", "custom_scoreboard.party_limit", partyLinesWithYou))
        add(r("$SCOREBOARD.display.titleAndFooter.alignTitle", "custom_scoreboard.title_align", Converters.map(alignments)))
        add(r("$SCOREBOARD.display.titleAndFooter.customTitle", "custom_scoreboard.custom_title", ampersandColors, listOf("$SCOREBOARD.display.titleAndFooter.useCustomTitle")))
        add(r("gui.timeFormat24h", "custom_scoreboard.time_24h"))
        addAll(SYSTEM_INFO_SECTIONS.rules("gui.tpsDisplay", listOf("show_server_tps")))

        addAll(either(listOf("misc.pets.display", "misc.pets.display.general.enabled"), "pet_hud"))
        add(r("misc.pets.highlightInMenu.enabled", "pet_extras.active_highlight"))
        add(r("misc.pets.petExperienceToolTip.petDisplay", "pet_extras.exp_progress"))
        add(r("misc.petCandy.showCandy", "pet_extras.candy_count"))
        add(r("misc.lastServers.enabled", "previous_servers"))
        add(r("misc.lastServers.warnTime", "previous_servers.warn_window", Converters.scale(1.0 / 60.0)))
        add(r("misc.hideArmor.mode", "no_render", noneOf("OFF")))
        add(r("misc.hideArmor.mode", "no_render.players[Own Armor]", oneOf("OWN", "ALL")))
        add(r("misc.hideArmor.mode", "no_render.players[Other Players Armor]", oneOf("OTHERS", "ALL")))
        addAll(either(listOf("misc.commands.tabComplete.warps", "misc.commands.tabComplete.gfsSack"), "command_completions"))
        add(r("misc.hidePiggyScoreboard", "custom_scoreboard.prefix_piggy", Converters.ifTrue("Purse")))
        add(r("misc.navigation.pathfinding.startFromEye", "navigation.start_from_eye"))
        add(r("misc.pets.display.text.equippedPet.nameLevel", "pet_hud.show_level"))
        add(r("inventory.middleClickFix", "input_tweaks"))
        add(r("inventory.middleClickFix", "input_tweaks.middle_click_fix"))
        addAll(both("inventory.auctions.highlightAuctions", "market_overlay", "highlight_orders"))
        add(r("misc.partyCommands.pingCommand", "party_commands"))
        add(r("misc.partyCommands.pingCommand", "party_commands.ping"))
        add(r("misc.lastServers.enabled", "previous_servers.warn_rejoin"))
        add(r("misc.trevorTheTrapper.solver", "trapper_helpers"))
        add(r("misc.trevorTheTrapper.solver", "trapper_helpers.highlight_animal"))
        add(r("misc.trevorTheTrapper.mobDiedMessage", "trapper_helpers.animal_died_alert"))
        add(r("misc.trevorTheTrapper.readyTitle", "trapper_helpers.ready_alert"))
        add(r("misc.trevorTheTrapper.dataTracker", "trapper_helpers.pelt_tracker"))
        add(r("misc.minions.hopperProfitDisplay", "minion_helper"))
        addAll(both("misc.hideExplosions", "no_render", "particles[Explosions]"))
        addAll(both("misc.hideFireOverlay", "no_render", "overlays[Fire]"))
        addAll(both("misc.hideExpBottles", "no_render", "world[Exp Orbs]"))
        addAll(both("misc.particleHiders.hideFireBlockParticles", "no_render", "particles[Flame and Smoke]"))
        add(r(BLOCK_BREAK_PARTICLES, "no_render", hidesBlockParticlesEverywhere))
        add(r(BLOCK_BREAK_PARTICLES, "no_render.particle_types", { v, src, context ->
            if (hidesBlockParticlesEverywhere(v, src, context) == true) hidesBlockParticles(v, src, context) else SKIP
        }))
        add(r("misc.nonGodPotEffect.displayEnabled", "effect_timers"))
        add(r("misc.commands.betterWiki.enabled", "wiki_lookup"))
        add(r("misc.commands.betterWiki.wikiKeybind", "wiki_lookup.key", skyhanniKey))
        addAll(both("$CHAT_WAYPOINTS.enabled", "waypoints", "read_chat"))
        add(r("$CHAT_WAYPOINTS.color", "waypoints.color", color))
        add(r("$CHAT_WAYPOINTS.duration", "waypoints.chat_lifetime", Converters.num))

        add(r("skillProgress.enabled", "skill_progress"))
        add(r("skillProgress.skillETADisplayConfig.enabled", "skill_progress", Converters.ifTrue(true)))
        add(r("skillProgress.skillETADisplayConfig.enabled", "skill_progress.show_eta"))
        add(r("skillProgress.useIcon", "skill_progress.show_icon", whenPaths = listOf("skillProgress.enabled")))
        add(r("skillProgress.hideInActionBar", "skill_progress.hide_action_bar_xp", whenPaths = listOf("skillProgress.enabled")))
        add(r("hunting.lassoDisplay", "lasso_timer"))
        add(r("hunting.shardTracker.enabled", "hunting_tracker.shard_tracker"))
        add(r("hunting.safari.checklist.enabled", "hunting_tracker.safari_checklist"))
        add(r("hunting.fusionKeybinds.repeatFusionKeybind", "hunting_menus.repeat_fusion_key", skyhanniKey))
        add(r("hunting.fusionKeybinds.confirmFusionKeybind", "hunting_menus.confirm_fusion_key", skyhanniKey))
        add(r("inventory.attributeShards.huntingBoxValue", "hunting_menus.hunting_box_value"))
        for (mob in huntingMobs) {
            add(r("hunting.mobHighlight.$mob.enabled", "shard_mob_highlights.mobs[${mob.replaceFirstChar { it.uppercase() }}]"))
        }
        add(r("foraging.tracker.enabled", "foraging_tracker"))
        add(r("foraging.tracker.onlyHoldingAxe", "foraging_tracker.only_holding_axe"))
        add(r("foraging.trees.progress.enabled", "tree_progress.tree_progress"))
        add(r("foraging.trees.progress.onlyHoldingAxe", "tree_progress.tree_progress_axe_only"))
        add(r("foraging.trees.muteBreaking", "tree_progress.mute_tree_breaking"))
        add(r("foraging.mutePhantoms", "galatea.silence_phantoms"))
        add(r("foraging.muteFusionMachine", "galatea.mute_fusion_machine"))
        addAll(either(listOf("foraging.moongladeBeacon.enabled", "foraging.foragingBeacon.enabled"), "galatea.tuner_solver"))
        add(r("foraging.hotf.levelStackSize", "hotf.hotf_levels"))
        add(r("foraging.hotf.whispersFor10Levels", "hotf.tooltip_details"))
        add(r("foraging.honeyhiveReminder.enabled", "torrhus_canyon.honeyhive_reminder"))
        add(r("foraging.honeyhiveReminder.queenBeeNotification", "torrhus_canyon.queen_bee_alert"))

        add(hud("gui.customScoreboard.position", "custom_scoreboard.hud", read = scoreboardHud))
        add(hud("gui.mayorOverlay.position", "mayor.mayor_hud"))
        add(hud("skillProgress.displayPosition", "skill_progress.hud"))
        add(hud("misc.pets.displayPos", "pet_hud.hud", "misc.pets.display.general.position"))
        add(hud("misc.pets.display.general.position", "pet_hud.hud"))
        add(hud("misc.nonGodPotEffect.position", "effect_timers.hud"))
        add(hud("misc.trevorTheTrapper.position", "trapper_helpers.trapper_hud"))
        add(hud("inventory.itemPickupLog.position", "item_pickup_log.hud"))
        add(hud("dungeon.showMileStonesDisplayPos", "run_timer.hud").copy(whenPaths = listOf("dungeon.showMilestonesDisplay")))
        add(hud("dungeon.deathCounterPos", "dungeon_teammates.death_hud"))
        add(hud("dungeon.creationCooldown.position", "dungeon_timer_huds.requeue_hud"))
        add(hud("garden.visitors.shoppingList.position", "visitors.shopping_list"))
        add(hud("garden.visitors.dropsStatistics.pos", "visitors.visitor_stats"))
        add(hud("garden.cropMilestones.progressDisplayPos", "crop_milestones.crop_milestone"))
        add(hud("garden.cropMilestones.next.displayPos", "crop_milestones.best_crops"))
        add(hud("garden.rareCropTracker.position", "rare_crops.rare_crops"))
        add(hud("garden.pests.pestProfitTracker.position", "pests.pest_profit"))
        add(hud("garden.pests.pestFinder.position", "pests.pests"))
        add(hud("garden.yawPitchDisplay.pos", "yaw_and_pitch.yaw_pitch"))
        add(hud("garden.greenhouse.position", "greenhouse_helper.growth_stage"))
        add(hud("crimsonIsle.reputationHelper.position", "crimson_reputation.reputation_hud"))
        add(hud("crimsonIsle.minibossTimerPosition", "crimson_bosses.boss_hud"))
        add(hud("combat.stackDisplayConfig.position", "crimson_armor_stacks.crimson_stacks_hud"))
        add(hud("combat.quiverConfig.quiverDisplay.quiverDisplayPos", "quiver_hud.hud"))
        add(hud("combat.deployable.position", "deployables.hud"))
        add(hud("combat.endIsland.dragon.displayPosition", "dragon_fight.dragon_hud"))
        add(hud("slayer.itemProfitTracker.pos", "slayer_profit.profit"))
        add(hud("rift.timer.timerPosition", "rift_info.rift_hud"))
        add(hud("rift.area.mirrorverse.danceRoomHelper.position", "mirrorverse.dance_hud"))
        add(hud("fishing.trophyFishing.display.position", "trophy_fish_tracker.tracker"))
        add(hud("fishing.trophyFishing.goldenFishTimer.position", "golden_fish.golden_fish_hud"))
        add(hud("fishing.barnTimer.pos", "barn_timer.timer"))
        add(hud("fishing.bobberTimer.pos", "bobber_timer.bobber_hud"))
        add(hud("fishing.fishingBaitDisplay.position", "fishing_bait.bait_hud"))
        add(hud("fishing.fishingProfitTracker.position", "fishing_profit.profit"))
        add(hud("fishing.totemOfCorruption.position", "totem_of_corruption.totem_hud"))
        add(hud("fishing.seaCreatureTracker.position", "fishing_tracker.sea_creature_hud"))
        add(hud("fishing.sharkFishCounterPos", "fishing_festival.festival_hud"))
        add(hud("mining.miningEvent.position", "mining_events.mining_events"))
        add(hud("mining.hotm.skyMallPosition", "mining_events.sky_mall_hud"))
        add(hud("mining.powderTracker.position", "powder_session.powder_hud"))
        add(hud("mining.crystalNucleusTracker.position", "crystal_nucleus.nucleus_hud"))
        add(hud("mining.fossilExcavator.profitTracker.position", "fossil_solver.excavator_profit"))
        add(hud("mining.glaciteMineshaft.corpseTracker.position", "mineshaft.corpse_profit"))
        add(hud("mining.flowstateHelper.position", "flowstate_helper.flowstate_hud"))
        add(hud("mining.gemstoneMoneyPerHour.position", "gemstone_tracker.gemstone_hud"))
        add(hud("foraging.trees.progress.position", "tree_progress.tree_progress_hud"))
        add(hud("foraging.tracker.position", "foraging_tracker.tracker_hud"))
        add(hud("hunting.safari.checklist.position", "hunting_tracker.safari_hud"))
        add(hud("hunting.shardTracker.position", "hunting_tracker.shard_hud"))
        add(hud("hunting.lassoDisplayPosition", "lasso_timer.lasso_hud"))
        add(hud("event.bingo.bingoCard.bingoCardPos", "bingo_card.card_hud"))
        add(hud("event.diana.dianaProfitTracker.position", "diana.diana_hud"))
        add(hud("event.winter.frozenTreasureTracker.position", "winter_island.winter_hud"))
        add(hud("event.spook.positionTimer", "spooky_festival.spooky_hud"))
        add(hud("event.hoppityEggs.unclaimedEggs.position", "hoppitys_hunt.hoppity_hud"))
    }

    private val storedData = setOf("storage", "dev", "about")
    private val positionKeys = setOf("x", "y", "scale", "centerX", "centerY", "ignoreCustomScale", "center")

    private fun isPosition(v: Map<String, Any?>): Boolean =
        v["x"] is Number && v["y"] is Number && v.keys.all { it in positionKeys }

    override fun read(file: SourceFile, registry: FeatureRegistry): Reading? {
        val json = asMap(file.json) ?: return null
        if (fileName(file.path) == LEGACY_SCOREBOARD_FILE) return Reading(flattenObject(json, ::isPosition, SCOREBOARD), inUse = false)
        if (!isObject(json["dungeon"])) return null
        if (!(isObject(json["garden"]) || isObject(json["inventory"]) || json["lastVersion"] is Number)) return null
        return Reading(flattenObject(json - storedData, ::isPosition), versionText(json["lastVersion"]))
    }
}
