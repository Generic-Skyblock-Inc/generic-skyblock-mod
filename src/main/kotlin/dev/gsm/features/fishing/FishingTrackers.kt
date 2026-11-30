package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.ActiveClock
import dev.gsm.util.ClientFeedback
import dev.gsm.util.nowMs
import dev.gsm.util.perHour
import net.minecraft.client.Minecraft
import net.minecraft.world.entity.decoration.ArmorStand
import java.text.NumberFormat
import java.util.Locale

internal object FishingTrackers : Feature(
    "fishing_trackers", "fishing trackers", "catches since rare sea creatures and drops", Category.FISHING,
) {
    private val shown = dropdown("shown", "tracker", listOf(AUTO, *FishingArea.entries.map { it.label }.toTypedArray(), TREASURE, MAGMA_CORE), AUTO)
    private val view = dropdown("view", "treasure and magma core", listOf(SESSION, TOTAL), SESSION)
    private val catchMessages = toggle("catch_messages", "catch messages", true)
    private val display = hud("tracker", "fishing tracker", HudBounds(x = 8f, y = 280f), listOf(
        "Titanoboa: 12 ago (avg 340)", "last 1h 30m ago", "Titanoboa Shed: 5", "last 223 Titanoboa ago",
    ))

    private val numbers = NumberFormat.getIntegerInstance(Locale.US)
    private val sessionTreasure = TreasureCounts()
    private val sessionMagma = MagmaCoreCounts()
    private val magmaClock = ActiveClock(PAUSE_AFTER_MS)
    private var totalMagmaSampled = 0L
    private var fishedAt: Long? = null
    private var hotspotAt: Long? = null
    private var ticks = 0

    init {
        action("reset_shown", "reset shown tracker", ::resetShown)
        listen<FishingCatch>(GsmMod.events, handler = ::caught)
        listen<ChatMessageEvent>(GsmMod.events) { event -> if (!event.actionbar) chat(event.plain) }
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        GsmMod.events.subscribe<WorldChangeEvent> {
            magmaClock.pause()
            fishedAt = null
            hotspotAt = null
        }
        HudManager.registerTextHud(this, display, "fishing tracker") { lines(nowMs()) }
    }

    override fun onDisable() {
        magmaClock.pause()
    }

    private fun caught(catch: FishingCatch) {
        val data = FishingProfiles.current() ?: return
        val island = GsmMod.skyBlock.island
        FishingArea.of(island)?.let { area ->
            val counts = data.areas.getOrPut(area.name) { AreaCounts() }
            val context = CatchContext(inHotspot = hotspotAt?.let { catch.time - it <= HOTSPOT_MEMORY_MS } == true, GsmMod.skyBlock.area)
            AreaTracking.caught(area, counts, catch.creature, catch.quantity, context, System.currentTimeMillis()).forEach(::announce)
        }
        if (island == SkyBlockIsland.CRYSTAL_HOLLOWS && catch.creature in FishingTrackerParsers.magmaFieldsCreatures) {
            magmaClock.activity(catch.time)
            sessionMagma.creatures += catch.quantity
            data.magmaCore.creatures += catch.quantity
        }
        FishingProfiles.save()
    }

    private fun chat(plain: String) {
        FishingTrackerParsers.treasureTier(plain)?.let { tier ->
            val data = FishingProfiles.current() ?: return
            sessionTreasure.record(tier)
            data.treasure.record(tier)
            data.treasureDye.sourceCaught(1)
            FishingProfiles.save()
            return
        }
        val player = Minecraft.getInstance().player ?: return
        if (FishingTrackerParsers.ownDye(plain, player.gameProfile.name()) == FishingTrackerParsers.TREASURE_DYE) {
            val data = FishingProfiles.current() ?: return
            val previous = data.treasureDye.lastAt
            val took = data.treasureDye.dropped(System.currentTimeMillis())
            announce(TrackerNote.Drop(FishingTrackerParsers.TREASURE_DYE, "treasure", took, data.treasureDye.count, previous))
            FishingProfiles.save()
            return
        }
        val item = FishingTrackerParsers.rareDropItem(plain) ?: return
        val data = FishingProfiles.current() ?: return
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
        magmaClock.tick(now)
        if (++ticks % SCAN_TICKS != 0) return
        syncMagmaElapsed()
        if (hook == null || GsmMod.skyBlock.island != SkyBlockIsland.CRIMSON_ISLE || !OwnBobber.inLiquid(hook)) return
        val inHotspot = level.getEntitiesOfClass(ArmorStand::class.java, hook.boundingBox.inflate(HOTSPOT_RANGE)) {
            it.hasCustomName() && FishingSpotsLogic.isHotspotName(it.customName?.string.orEmpty())
        }.isNotEmpty()
        if (inHotspot) hotspotAt = now
    }

    private fun syncMagmaElapsed() {
        val added = magmaClock.elapsed - totalMagmaSampled
        totalMagmaSampled = magmaClock.elapsed
        if (added <= 0) return
        sessionMagma.elapsedMs += added
        val data = FishingProfiles.current() ?: return
        data.magmaCore.elapsedMs += added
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

    private fun lines(now: Long): List<String> {
        if (!GsmMod.skyBlock.inSkyBlock || fishedAt?.let { now - it <= VISIBLE_AFTER_FISHING_MS } != true) return emptyList()
        val data = FishingProfiles.current() ?: return emptyList()
        val wall = System.currentTimeMillis()
        return when (val choice = current()) {
            is TrackerChoice.Area -> areaLines(choice.area, data.areas[choice.area.name] ?: AreaCounts(), wall)
            TrackerChoice.Treasure -> treasureLines(if (view.value == TOTAL) data.treasure else sessionTreasure, data.treasureDye, wall)
            TrackerChoice.MagmaCore -> magmaLines(if (view.value == TOTAL) data.magmaCore else sessionMagma)
        }
    }

    private fun areaLines(area: FishingArea, counts: AreaCounts, now: Long): List<String> = buildList {
        add(area.label)
        for (creature in area.creatures) {
            val counter = counts.creatures[creature.name] ?: CatchCounter()
            val average = counter.average?.let(numbers::format) ?: "-"
            add("${creature.name}: ${numbers.format(counter.since)} ago (avg $average)")
            add("  last ${counter.lastAt?.let { formatAgo(now - it) + " ago" } ?: "-"}")
        }
        for (drop in area.drops) {
            val counter = counts.drops[drop.item] ?: DropCounter()
            add("${drop.item}: ${numbers.format(counter.count)}")
            add("  last ${counter.lastAt?.let { formatAgo(now - it) + " ago" } ?: "-"}, ${numbers.format(counter.since)} ${drop.source} ago")
        }
    }

    private fun treasureLines(counts: TreasureCounts, dye: DropCounter, now: Long): List<String> {
        val total = counts.total
        fun share(amount: Int) = if (total == 0) "" else " (${String.format(Locale.US, "%.1f", amount * 100.0 / total)}%)"
        return buildList {
            add("treasure ${view.value}")
            add("good: ${numbers.format(counts.good)}${share(counts.good)}")
            add("great: ${numbers.format(counts.great)}${share(counts.great)}")
            add("outstanding: ${numbers.format(counts.outstanding)}${share(counts.outstanding)}")
            add("total: ${numbers.format(total)}")
            add("Treasure Dye: ${numbers.format(dye.count)}")
            add("  last ${dye.lastAt?.let { formatAgo(now - it) + " ago" } ?: "-"}, ${numbers.format(dye.since)} treasures ago")
            add("rng meter: ${String.format(Locale.US, "%.2f", counts.rngMeterPercent)}%")
        }
    }

    private fun magmaLines(counts: MagmaCoreCounts): List<String> {
        val elapsed = counts.elapsedMs
        fun rate(amount: Int) = perHour(amount, elapsed)?.let { " (${numbers.format(it)}/h)" }.orEmpty()
        return listOf(
            "magma core ${view.value}${if (magmaClock.running) "" else " (paused)"}",
            "sea creatures: ${numbers.format(counts.creatures)}${rate(counts.creatures)}",
            "magma cores: ${numbers.format(counts.cores)}${rate(counts.cores)}",
            "time: ${formatAgo(elapsed)}",
        )
    }

    private fun resetShown() {
        val data = FishingProfiles.current()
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
