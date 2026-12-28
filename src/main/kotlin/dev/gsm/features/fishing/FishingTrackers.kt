package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudItems
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.skija.settingOptionLabel
import dev.gsm.util.ActiveClock
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatInteger
import dev.gsm.util.nowMs
import dev.gsm.util.perHour
import net.minecraft.client.Minecraft
import net.minecraft.world.entity.decoration.ArmorStand
import java.util.Locale
import kotlin.math.roundToInt

internal enum class FishingTrackerPart(val label: String) {
    CATCHES_SINCE("Catches Since"),
    SEA_CREATURES("Sea Creatures"),
    EFFICIENCY("Efficiency"),
    PERSONAL_BESTS("Personal Bests"),
}

@GsmFeature
internal object FishingTrackers : Feature(
    "fishing_tracker", "Fishing Tracker", "catches since, sea creatures, efficiency and personal bests", Category.FISHING,
) {
    private val parts = group("Trackers") {
        multiSelect(
            "parts", "Show", FishingTrackerPart.entries.map { it.label }, FishingTrackerPart.entries.mapTo(mutableSetOf()) { it.label },
        ).describedAs("see personal bests with /gsm fishingpb")
    }
    private val shown = group("Trackers") {
        dropdown(
            "shown", "Catches Since Tracker", listOf(AUTO, *FishingArea.entries.map { it.label }.toTypedArray(), TREASURE, MAGMA_CORE), AUTO,
        ) { shows(FishingTrackerPart.CATCHES_SINCE) }
    }
    private val view = group("Trackers") {
        dropdown("view", "Treasure and Magma Core", listOf(SESSION, TOTAL), SESSION) { shows(FishingTrackerPart.CATCHES_SINCE) }
    }
    private val catchMessages = group("Trackers") {
        toggle("catch_messages", "Catch Messages", true) { shows(FishingTrackerPart.CATCHES_SINCE) }
    }
    private val display = group("HUDs") {
        hud("tracker", "Catches Since", HudBounds(x = 8f, y = 66f), listOf(
            "Titanoboa: 12 since last, avg 340", "Titanoboa Shed: 5, 223 Titanoboa since last",
        ), option = parts to FishingTrackerPart.CATCHES_SINCE.label)
    }
    private val seaCreatureHud = group("HUDs") {
        hud("sea_creature_hud", "Sea Creatures", HudBounds(x = 8f, y = 8f), listOf(
            "Sea Walker: 12 (40%)", "Night Squid: 9 (30%)", "Sea Guardian: 9 (30%)", "Total: 30",
        ), option = parts to FishingTrackerPart.SEA_CREATURES.label)
    }
    private val efficiencyHud = group("HUDs") {
        hud("efficiency_hud", "Fishing Efficiency", HudBounds(x = 8f, y = 124f), listOf(
            "Catches: 500/h (1,000)", "Sea creatures: 600/h (1,200)", "Double hook: 12.5%", "Time: 2h 0m",
        ), option = parts to FishingTrackerPart.EFFICIENCY.label)
    }
    private val countDoubleHooks = group("Display") {
        toggle("count_double_hooks", "Count Double Hooks Twice", true) { shows(FishingTrackerPart.SEA_CREATURES) }
    }
    private val showShare = group("Display") {
        toggle("show_share", "Show Percentages", true) { shows(FishingTrackerPart.SEA_CREATURES) }
    }
    private val maxRows = group("Display") {
        slider("max_rows", "Rows Shown", 10.0, 1.0..40.0) { shows(FishingTrackerPart.SEA_CREATURES) }
    }

    private val sessionTreasure = TreasureCounts()
    private val sessionMagma = MagmaCoreCounts()
    private val magmaClock = ActiveClock(PAUSE_AFTER_MS)
    private var totalMagmaSampled = 0L
    private var unsavedMagma = false
    private var sessionProfile: FishingProfileData? = null
    private var fishedAt: Long? = null
    private var hotspotAt: Long? = null
    private var cocoonedCount = 0
    private var lastRareName: String? = null
    private var lastRareSince: Int = 0
    private var ticks = 0
    private val shownParts = ShownParts(FishingTrackerPart.entries, ::stop)

    internal fun partyStatReply(kind: String): String? {
        val data = sessionProfile
        return when (kind.lowercase()) {
            "since" -> {
                val area = (current() as? TrackerChoice.Area)?.area ?: return "no active fishing area"
                val counts = data?.areas?.get(area.name) ?: return "no catches recorded for ${area.label}"
                val summary = area.creatures.take(3).joinToString(", ") { c ->
                    val since = counts.creatures[c.name]?.since ?: 0
                    "${c.name}: $since"
                }
                "catches since (${area.label}): $summary"
            }
            "streak" -> lastRareName?.let { "$it: $lastRareSince catches" } ?: "no rare catch streak yet"
            "sc" -> "cocooned: $cocoonedCount"
            "drop" -> {
                val area = (current() as? TrackerChoice.Area)?.area ?: return "no active drop tracker"
                val counts = data?.areas?.get(area.name) ?: return "no drops recorded"
                val summary = area.drops.joinToString(", ") { d ->
                    val c = counts.drops[d.item]
                    "${d.item}: ${c?.count ?: 0} (${c?.since ?: 0} since)"
                }
                summary.ifEmpty { "no tracked drops for ${area.label}" }
            }
            else -> null
        }
    }

    init {
        group("Trackers") {
            action("reset_shown", "Reset Shown Tracker", { shows(FishingTrackerPart.CATCHES_SINCE) }, ::resetShown)
            action("reset_sea_creatures", "Reset Sea Creatures", { shows(FishingTrackerPart.SEA_CREATURES) }, SeaCreatureTracker::reset)
            action("reset_efficiency", "Reset Efficiency", { shows(FishingTrackerPart.EFFICIENCY) }, FishingEfficiency::reset)
        }
        listen<FishingCatch>(GsmMod.events) { catch ->
            if (shows(FishingTrackerPart.CATCHES_SINCE)) caught(catch)
            if (shows(FishingTrackerPart.SEA_CREATURES)) SeaCreatureTracker.record(catch.creature, if (countDoubleHooks.value) catch.quantity else 1)
            if (shows(FishingTrackerPart.EFFICIENCY)) FishingEfficiency.caught(catch)
            if (shows(FishingTrackerPart.PERSONAL_BESTS)) FishingPersonalBests.caught(catch)
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            if (shows(FishingTrackerPart.CATCHES_SINCE)) chat(event.plain)
            if (shows(FishingTrackerPart.PERSONAL_BESTS)) FishingPersonalBests.chat(event.plain)
        }
        listen<ClientTickEvent>(GsmMod.events) { event ->
            shownParts.update(::shows)
            if (shows(FishingTrackerPart.CATCHES_SINCE)) tick(event.client)
            if (shows(FishingTrackerPart.EFFICIENCY)) FishingEfficiency.tick(event.client)
            if (shows(FishingTrackerPart.PERSONAL_BESTS)) FishingPersonalBests.tick(event.client)
        }
        GsmMod.events.subscribe<WorldChangeEvent> {
            if (shows(FishingTrackerPart.CATCHES_SINCE)) leaveWorld()
            if (shows(FishingTrackerPart.EFFICIENCY)) FishingEfficiency.leaveWorld()
            if (shows(FishingTrackerPart.PERSONAL_BESTS)) FishingPersonalBests.clear()
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            shownParts.stopAll()
            selectProfile(null)
        }
        HudManager.registerLineHud(this, display, preview = ::previewLines) { lines(nowMs()) }
        HudManager.registerLineHud(this, seaCreatureHud, preview = { SeaCreatureTracker.previewLines(showShare.value) }) {
            SeaCreatureTracker.lines(maxRows.value.roundToInt(), showShare.value)
        }
        HudManager.registerLineHud(this, efficiencyHud, "Fishing Efficiency", preview = FishingEfficiency::previewLines, lines = FishingEfficiency::lines)
    }

    override fun onDisable() = shownParts.stopAll()

    private fun stop(part: FishingTrackerPart) {
        when (part) {
            FishingTrackerPart.CATCHES_SINCE -> {
                leaveWorld()
                cocoonedCount = 0
                lastRareName = null
                lastRareSince = 0
            }
            FishingTrackerPart.SEA_CREATURES -> SeaCreatureTracker.reset()
            FishingTrackerPart.EFFICIENCY -> FishingEfficiency.resetSession()
            FishingTrackerPart.PERSONAL_BESTS -> FishingPersonalBests.clear()
        }
    }

    internal fun tracksPersonalBests(): Boolean = enabled && shows(FishingTrackerPart.PERSONAL_BESTS)

    private fun shows(part: FishingTrackerPart): Boolean = part.label in parts.value

    private fun profile(): FishingProfileData? =
        FishingProfiles.current()?.also(::selectProfile)

    private fun selectProfile(data: FishingProfileData?) {
        if (data === sessionProfile) return
        saveMagmaElapsed()
        sessionProfile = data
        hotspotAt = null
        cocoonedCount = 0
        lastRareName = null
        lastRareSince = 0
        sessionTreasure.reset()
        sessionMagma.reset()
        magmaClock.reset()
        totalMagmaSampled = 0
    }

    private fun leaveWorld() {
        magmaClock.tick(nowMs())
        saveMagmaElapsed()
        magmaClock.pause()
        fishedAt = null
        hotspotAt = null
    }

    private fun caught(catch: FishingCatch) {
        val data = profile() ?: return
        val island = GsmMod.skyBlock.island
        for (area in FishingArea.on(island)) {
            val counts = data.areas.getOrPut(area.name) { AreaCounts() }
            val context = CatchContext(inHotspot = hotspotAt?.let { catch.time - it in 0..HOTSPOT_MEMORY_MS } == true, GsmMod.skyBlock.area)
            AreaTracking.caught(area, counts, catch.creature, catch.quantity, context, System.currentTimeMillis()).forEach { note ->
                if (note is TrackerNote.Creature) {
                    lastRareName = note.name
                    lastRareSince = note.took
                }
                announce(note)
            }
        }
        if (island == SkyBlockIsland.CRYSTAL_HOLLOWS && catch.creature in FishingTrackerParsers.magmaFieldsCreatures) {
            magmaClock.activity(catch.time)
            sessionMagma.creatures += catch.quantity
            data.magmaCore.creatures += catch.quantity
        }
        FishingProfiles.save()
    }

    private fun chat(plain: String) {
        val clean = cleanFishingText(plain)
        if (':' !in clean && clean.contains("cocooned", ignoreCase = true) && FishingSessionState.isFishing()) {
            cocoonedCount++
        }
        FishingTrackerParsers.treasureTier(plain)?.let { tier ->
            val data = profile() ?: return
            sessionTreasure.record(tier)
            data.treasure.record(tier)
            data.treasureDye.sourceCaught(1)
            FishingProfiles.save()
            return
        }
        val player = Minecraft.getInstance().player ?: return
        if (FishingTrackerParsers.ownDye(plain, player.gameProfile.name()) == FishingTrackerParsers.TREASURE_DYE) {
            val data = profile() ?: return
            val previous = data.treasureDye.lastAt
            val took = data.treasureDye.dropped(System.currentTimeMillis())
            announce(TrackerNote.Drop(FishingTrackerParsers.TREASURE_DYE, "treasure", took, data.treasureDye.count, previous))
            FishingProfiles.save()
            return
        }
        val item = FishingTrackerParsers.rareDropItem(plain) ?: return
        val data = profile() ?: return
        if (item == FishingTrackerParsers.MAGMA_CORE && GsmMod.skyBlock.island == SkyBlockIsland.CRYSTAL_HOLLOWS) {
            sessionMagma.cores++
            data.magmaCore.cores++
            FishingProfiles.save()
            return
        }
        val notes = FishingArea.on(GsmMod.skyBlock.island).mapNotNull { area ->
            AreaTracking.dropped(area, data.areas.getOrPut(area.name) { AreaCounts() }, item, System.currentTimeMillis())
        }
        if (notes.isEmpty()) return
        notes.forEach(::announce)
        FishingProfiles.save()
    }

    private fun tick(client: Minecraft) {
        val player = client.player ?: return
        val level = client.level ?: return
        val now = nowMs()
        val hook = player.fishing
        if (OwnBobber.inLiquid(hook)) fishedAt = now
        val wasRunning = magmaClock.running
        magmaClock.tick(now)
        if (wasRunning && !magmaClock.running) saveMagmaElapsed()
        if (++ticks % SCAN_TICKS != 0) return
        if (fishedAt != null) profile()
        syncMagmaElapsed()
        if (hook == null || !GsmMod.skyBlock.inSkyBlock || !OwnBobber.inLiquid(hook)) return
        val inHotspot = level.getEntitiesOfClass(ArmorStand::class.java, hook.boundingBox.inflate(HOTSPOT_RANGE)) {
            it.isAlive && it.hasCustomName() && FishingSpotsLogic.isHotspotName(it.customName?.string.orEmpty())
        }.isNotEmpty()
        hotspotAt = now.takeIf { inHotspot }
    }

    private fun syncMagmaElapsed() {
        val added = magmaClock.elapsed - totalMagmaSampled
        totalMagmaSampled = magmaClock.elapsed
        if (added <= 0) return
        sessionMagma.elapsedMs += added
        sessionProfile?.let {
            it.magmaCore.elapsedMs += added
            unsavedMagma = true
        }
    }

    private fun saveMagmaElapsed() {
        syncMagmaElapsed()
        if (!unsavedMagma) return
        unsavedMagma = !FishingProfiles.saveLoaded()
    }

    private fun announce(note: TrackerNote) {
        if (!catchMessages.value) return
        val now = System.currentTimeMillis()
        val message = when (note) {
            is TrackerNote.Creature -> {
                val since = note.previousAt?.let { " (${formatAgo(now - it)})" }.orEmpty()
                val b2b = if (note.took == 1) "b2b " else ""
                "${b2b}${note.name} took ${formatInteger(note.took)} ${plural(note.took, "catch", "catches")}$since"
            }
            is TrackerNote.Drop -> {
                val since = note.previousAt?.let { " (${formatAgo(now - it)})" }.orEmpty()
                "${note.item} #${note.count} took ${formatInteger(note.took)} ${note.source}$since"
            }
        }
        ClientFeedback.sendClientMessage(message)
    }

    private fun current(): TrackerChoice {
        val choice = shown.value
        if (choice == TREASURE) return TrackerChoice.Treasure
        if (choice == MAGMA_CORE) return TrackerChoice.MagmaCore
        FishingArea.entries.firstOrNull { it.label == choice }?.let { return TrackerChoice.Area(it) }
        val island = GsmMod.skyBlock.island
        if (island == SkyBlockIsland.CRYSTAL_HOLLOWS) return TrackerChoice.MagmaCore
        return FishingArea.of(island)?.let(TrackerChoice::Area) ?: TrackerChoice.Treasure
    }

    private fun lines(now: Long): List<HudLine> {
        if (!GsmMod.skyBlock.inSkyBlock || fishedAt?.let { now - it <= VISIBLE_AFTER_FISHING_MS } != true) return emptyList()
        val data = sessionProfile ?: return emptyList()
        val wall = System.currentTimeMillis()
        return when (val choice = current()) {
            is TrackerChoice.Area -> areaLines(choice.area, data.areas[choice.area.name] ?: AreaCounts(), wall)
            TrackerChoice.Treasure -> treasureLines(if (view.value == TOTAL) data.treasure else sessionTreasure, data.treasureDye, wall)
            TrackerChoice.MagmaCore -> magmaLines(if (view.value == TOTAL) data.magmaCore else sessionMagma)
        }
    }

    private fun previewLines(): List<HudLine> = listOf(
        creatureLine("Titanoboa", 12, 340, null),
        dropLine("Titanoboa Shed", 5, 223, "Titanoboa", null),
    )

    private fun areaLines(area: FishingArea, counts: AreaCounts, now: Long): List<HudLine> = buildList {
        add(HudText.text(settingOptionLabel(area.label), HudText.AQUA))
        for (creature in area.creatures) {
            val counter = counts.creatures[creature.name] ?: CatchCounter()
            add(creatureLine(creature.name, counter.since, counter.average, counter.lastAt?.let { now - it }))
        }
        for (drop in area.drops) {
            val counter = counts.drops[drop.item] ?: DropCounter()
            add(dropLine(drop.item, counter.count, counter.since, drop.source, counter.lastAt?.let { now - it }))
        }
        if (cocoonedCount > 0) add(HudText.line("Cocooned", formatInteger(cocoonedCount), HudText.WARN))
    }

    private fun creatureLine(name: String, since: Int, average: Int?, agoMs: Long?): HudLine =
        HudItems.line(name, formatInteger(since), HudText.AQUA, id = HudItems.seaCreatureId(name)) +
            HudSpan(" since last, avg ${average?.let(::formatInteger) ?: "-"}${lastSuffix(agoMs)}", HudText.MUTED)

    private fun dropLine(item: String, count: Int, since: Int, source: String, agoMs: Long?): HudLine =
        HudItems.line(item, formatInteger(count), if (count > 0) HudText.GOOD else HudText.MUTED) +
            HudSpan(", ${formatInteger(since)} $source since last${lastSuffix(agoMs)}", HudText.MUTED)

    private fun lastSuffix(agoMs: Long?): String = agoMs?.let { ", ${formatAgo(it)} ago" }.orEmpty()

    private fun treasureLines(counts: TreasureCounts, dye: DropCounter, now: Long): List<HudLine> {
        val total = counts.total
        fun tierLine(label: String, amount: Int, color: Int): HudLine {
            val line = HudText.line(label, formatInteger(amount), color)
            if (total == 0) return line
            return HudLine(line.spans + HudSpan(" (${String.format(Locale.US, "%.1f", amount * 100.0 / total)}%)", HudText.MUTED))
        }
        val rngMeter = counts.rngMeterPercent
        return buildList {
            add(HudText.text("Treasure ${view.value}", HudText.AQUA))
            add(tierLine("Good", counts.good, GOOD_CATCH_COLOR))
            add(tierLine("Great", counts.great, GREAT_CATCH_COLOR))
            add(tierLine("Outstanding", counts.outstanding, OUTSTANDING_CATCH_COLOR))
            add(tierLine("Musical", counts.musical, HudText.AQUA))
            add(HudText.line("Total", formatInteger(total)))
            add(HudItems.line("Treasure Dye", formatInteger(dye.count), if (dye.count > 0) HudText.GOOD else HudText.MUTED))
            val last = dye.lastAt?.let { formatAgo(now - it) + " ago" } ?: "-"
            add(HudText.text("  last $last, ${formatInteger(dye.since)} treasures ago", HudText.MUTED))
            val meterColor = if (rngMeter >= FULL_RNG_METER_PERCENT) HudText.GOOD else HudText.WARN
            add(HudText.line("RNG Meter", "${String.format(Locale.US, "%.2f", rngMeter)}%", meterColor))
        }
    }

    private fun magmaLines(counts: MagmaCoreCounts): List<HudLine> {
        val elapsed = counts.elapsedMs
        fun rateLine(label: String, amount: Int, color: Int): HudLine {
            val line = HudText.line(label, formatInteger(amount), color)
            val rate = perHour(amount, elapsed) ?: return line
            return HudLine(line.spans + HudSpan(" (${formatInteger(rate)}/h)", HudText.MUTED))
        }
        val header = HudText.text("Magma Core ${view.value}", HudText.AQUA)
        return listOf(
            if (magmaClock.running) header else HudLine(header.spans + HudSpan(" (paused)", HudText.WARN)),
            rateLine("Sea creatures", counts.creatures, HudText.VALUE),
            rateLine("Magma Cores", counts.cores, HudText.GOOD),
            HudText.line("Time", formatAgo(elapsed)),
        )
    }

    private fun resetShown() {
        val data = profile()
        saveMagmaElapsed()
        when (val choice = current()) {
            is TrackerChoice.Area -> data?.areas?.remove(choice.area.name)
            TrackerChoice.Treasure -> {
                sessionTreasure.reset()
                if (view.value == TOTAL && data != null) {
                    data.treasure.reset()
                    data.treasureDye.reset()
                }
            }
            TrackerChoice.MagmaCore -> {
                sessionMagma.reset()
                magmaClock.reset()
                totalMagmaSampled = 0
                if (view.value == TOTAL) data?.magmaCore?.reset()
            }
        }
        FishingProfiles.save()
    }

    private fun plural(amount: Int, one: String, many: String) = if (amount == 1) one else many

    private sealed interface TrackerChoice {
        data class Area(val area: FishingArea) : TrackerChoice
        data object Treasure : TrackerChoice
        data object MagmaCore : TrackerChoice
    }

    private const val AUTO = "auto"
    private const val GOOD_CATCH_COLOR = 0xFFFFAA00.toInt()
    private const val GREAT_CATCH_COLOR = 0xFFAA00AA.toInt()
    private const val OUTSTANDING_CATCH_COLOR = 0xFFFF55FF.toInt()
    private const val FULL_RNG_METER_PERCENT = 100.0
    private const val TREASURE = "treasure"
    private const val MAGMA_CORE = "magma core"
    private const val SESSION = "session"
    private const val TOTAL = "total"
    private const val SCAN_TICKS = 10
    private const val HOTSPOT_RANGE = 4.0
    private const val HOTSPOT_MEMORY_MS = 15_000L
    private const val PAUSE_AFTER_MS = 60_000L
    private const val VISIBLE_AFTER_FISHING_MS = 300_000L
}
