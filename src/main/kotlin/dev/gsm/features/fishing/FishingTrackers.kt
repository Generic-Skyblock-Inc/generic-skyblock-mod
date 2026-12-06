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
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ActiveClock
import dev.gsm.util.ClientFeedback
import dev.gsm.util.nowMs
import dev.gsm.util.perHour
import net.minecraft.client.Minecraft
import net.minecraft.world.entity.decoration.ArmorStand
import java.text.NumberFormat
import java.util.Locale

@GsmFeature
internal object FishingTrackers : Feature(
    "fishing_trackers", "Catches Since", "catches since rare sea creatures and drops", Category.FISHING,
) {
    private val shown = dropdown("shown", "Tracker", listOf(AUTO, *FishingArea.entries.map { it.label }.toTypedArray(), TREASURE, MAGMA_CORE), AUTO)
    private val view = dropdown("view", "Treasure and Magma Core", listOf(SESSION, TOTAL), SESSION)
    private val catchMessages = toggle("catch_messages", "Catch Messages", true)
    private val display = hud("tracker", "Fishing Tracker", HudBounds(x = 8f, y = 66f), listOf(
        "Titanoboa: 12 since last, avg 340", "Titanoboa Shed: 5, 223 Titanoboa since last",
    ))

    private val numbers = NumberFormat.getIntegerInstance(Locale.US)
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
        action("reset_shown", "Reset Shown Tracker", ::resetShown)
        listen<FishingCatch>(GsmMod.events, handler = ::caught)
        listen<ChatMessageEvent>(GsmMod.events) { event -> if (!event.actionbar) chat(event.plain) }
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        GsmMod.events.subscribe<WorldChangeEvent> { leaveWorld() }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            leaveWorld()
            selectProfile(null)
        }
        HudManager.registerLineHud(this, display, preview = ::previewLines) { lines(nowMs()) }
    }

    override fun onDisable() {
        leaveWorld()
        cocoonedCount = 0
        lastRareName = null
        lastRareSince = 0
    }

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
        FishingArea.of(island)?.let { area ->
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
        val area = FishingArea.of(GsmMod.skyBlock.island) ?: return
        val note = AreaTracking.dropped(area, data.areas.getOrPut(area.name) { AreaCounts() }, item, System.currentTimeMillis()) ?: return
        announce(note)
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
                "${b2b}${note.name} took ${numbers.format(note.took)} ${plural(note.took, "catch", "catches")}$since"
            }
            is TrackerNote.Drop -> {
                val since = note.previousAt?.let { " (${formatAgo(now - it)})" }.orEmpty()
                "${note.item} #${note.count} took ${numbers.format(note.took)} ${note.source}$since"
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
        add(HudText.text(area.label, HudText.AQUA))
        for (creature in area.creatures) {
            val counter = counts.creatures[creature.name] ?: CatchCounter()
            add(creatureLine(creature.name, counter.since, counter.average, counter.lastAt?.let { now - it }))
        }
        for (drop in area.drops) {
            val counter = counts.drops[drop.item] ?: DropCounter()
            add(dropLine(drop.item, counter.count, counter.since, drop.source, counter.lastAt?.let { now - it }))
        }
        if (cocoonedCount > 0) add(HudText.line("Cocooned", numbers.format(cocoonedCount), HudText.WARN))
    }

    private fun creatureLine(name: String, since: Int, average: Int?, agoMs: Long?): HudLine = HudLine(
        HudText.line(name, numbers.format(since), HudText.AQUA).spans +
            HudSpan(" since last, avg ${average?.let(numbers::format) ?: "-"}${lastSuffix(agoMs)}", HudText.MUTED),
    )

    private fun dropLine(item: String, count: Int, since: Int, source: String, agoMs: Long?): HudLine = HudLine(
        HudText.line(item, numbers.format(count), if (count > 0) HudText.GOOD else HudText.MUTED).spans +
            HudSpan(", ${numbers.format(since)} $source since last${lastSuffix(agoMs)}", HudText.MUTED),
    )

    private fun lastSuffix(agoMs: Long?): String = agoMs?.let { ", ${formatAgo(it)} ago" }.orEmpty()

    private fun treasureLines(counts: TreasureCounts, dye: DropCounter, now: Long): List<HudLine> {
        val total = counts.total
        fun tierLine(label: String, amount: Int, color: Int): HudLine {
            val line = HudText.line(label, numbers.format(amount), color)
            if (total == 0) return line
            return HudLine(line.spans + HudSpan(" (${String.format(Locale.US, "%.1f", amount * 100.0 / total)}%)", HudText.MUTED))
        }
        val rngMeter = counts.rngMeterPercent
        return buildList {
            add(HudText.text("treasure ${view.value}", HudText.AQUA))
            add(tierLine("good", counts.good, GOOD_CATCH_COLOR))
            add(tierLine("great", counts.great, GREAT_CATCH_COLOR))
            add(tierLine("outstanding", counts.outstanding, OUTSTANDING_CATCH_COLOR))
            add(tierLine("musical", counts.musical, HudText.AQUA))
            add(HudText.line("total", numbers.format(total)))
            add(HudText.line("Treasure Dye", numbers.format(dye.count), if (dye.count > 0) HudText.GOOD else HudText.MUTED))
            val last = dye.lastAt?.let { formatAgo(now - it) + " ago" } ?: "-"
            add(HudText.text("  last $last, ${numbers.format(dye.since)} treasures ago", HudText.MUTED))
            val meterColor = if (rngMeter >= FULL_RNG_METER_PERCENT) HudText.GOOD else HudText.WARN
            add(HudText.line("rng meter", "${String.format(Locale.US, "%.2f", rngMeter)}%", meterColor))
        }
    }

    private fun magmaLines(counts: MagmaCoreCounts): List<HudLine> {
        val elapsed = counts.elapsedMs
        fun rateLine(label: String, amount: Int, color: Int): HudLine {
            val line = HudText.line(label, numbers.format(amount), color)
            val rate = perHour(amount, elapsed) ?: return line
            return HudLine(line.spans + HudSpan(" (${numbers.format(rate)}/h)", HudText.MUTED))
        }
        val header = HudText.text("magma core ${view.value}", HudText.AQUA)
        return listOf(
            if (magmaClock.running) header else HudLine(header.spans + HudSpan(" (paused)", HudText.WARN)),
            rateLine("sea creatures", counts.creatures, HudText.VALUE),
            rateLine("magma cores", counts.cores, HudText.GOOD),
            HudText.line("time", formatAgo(elapsed)),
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
