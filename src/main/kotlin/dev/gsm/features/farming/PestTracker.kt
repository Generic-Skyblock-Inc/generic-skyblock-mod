package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ScoreboardUpdateEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs
import net.minecraft.sounds.SoundEvents

internal object PestTracker : Feature(
    "pest_tracker", "Pest Tracker", "shows pests and active sprays", Category.FARMING, setOf(SkyBlockIsland.GARDEN),
) {
    private val alert = toggle("spawn_alert", "Spawn alert", true)
    private val display = hud("pests", "Pests and sprays", HudBounds(x = 8f, y = 148f, anchor = HudAnchor.TOP_LEFT),
        listOf("Pests: 4", "Plots: 6, 7", "Plot 7 spray: Plant Matter 22:40"))
    private val sprays = GardenSprays()
    private var currentPlot: GardenParsers.PlotPests? = null
    private var alive: Int? = null
    private var plots = emptyList<String>()
    private var lastSidebar: Int? = null
    private var lastTab = GardenParsers.Pests(null, null)

    internal val infestedPlots: List<String> get() = plots

    internal fun activeSprays(now: Long): Map<String, GardenSprays.Spray> = sprays.active(now)

    init {
        listen<TabListUpdateEvent>(GsmMod.events) { updateTab(it.lines) }
        listen<ScoreboardUpdateEvent>(GsmMod.events) { updateSidebar(it.lines) }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            val spawn = GardenParsers.spawn(event.plain)
            val offline = GardenParsers.offlineSpawns(event.plain)
            if (spawn != null || offline != null) {
                val affected = offline?.plots ?: listOf(requireNotNull(spawn).plot)
                val count = offline?.count ?: requireNotNull(spawn).count
                if (lastSidebar == null && lastTab.alive == null) {
                    alive = ((alive ?: 0).toLong() + count).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                }
                plots = (plots + affected).distinct()
                if (alert.value) {
                    val title = if (count == 1) "Pest spawned" else "$count pests spawned"
                    ClientFeedback.sendTitle(title, affected.joinToString())
                    ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
                }
            }
            GardenParsers.spray(event.plain)?.let { sprays.applied(it, nowMs()) }
            if (GardenParsers.clearsSprays(event.plain)) sprays.cleared()
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clearPests() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { sprays.reset() }
        HudManager.registerTextHud(this, display) {
            val now = nowMs()
            buildList {
                add("Pests: ${alive ?: "—"}")
                (currentPlot ?: lastTab.plot)?.let { plot ->
                    val count = plot.count ?: lastTab.plot?.takeIf { it.name == plot.name }?.count
                    if (count != null) add("Plot ${plot.name} pests: $count")
                }
                if (plots.isNotEmpty()) add("Plots: ${plots.joinToString()}")
                for ((plot, spray) in sprays.active(now)) {
                    val timeLeft = formatDuration(spray.expires - now + 999)
                    add("Plot $plot spray: ${spray.bait} $timeLeft")
                }
            }
        }
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.island != SkyBlockIsland.GARDEN) return
        updateSidebar(GsmMod.skyBlock.scoreboardLines)
        updateTab(GsmMod.skyBlock.tabLines)
    }

    override fun onDisable() {
        clearPests()
        sprays.reset()
    }

    private fun updateTab(lines: List<String>) {
        val pests = GardenParsers.pests(lines)
        if (pests.alive != lastTab.alive) pests.alive?.let { alive = it }
        if (pests.plots != lastTab.plots) pests.plots?.let { plots = it }
        lastTab = pests
        val plot = (currentPlot ?: pests.plot)?.name
        if (plot != null) GardenParsers.sprayStatus(lines)?.let { sprays.observe(plot, it, nowMs()) }
        if (alive == 0) plots = emptyList()
    }

    private fun updateSidebar(lines: List<String>) {
        currentPlot = GardenParsers.currentPlot(lines)
        val count = GardenParsers.sidebarPests(lines) ?: return
        if (count == lastSidebar) return
        lastSidebar = count
        alive = count
        if (count == 0) plots = emptyList()
    }

    private fun clearPests() {
        currentPlot = null
        alive = null
        plots = emptyList()
        lastSidebar = null
        lastTab = GardenParsers.Pests(null, null)
    }
}

internal class GardenSprays {
    data class Spray(val bait: String, val expires: Long)

    private val sprays = linkedMapOf<String, Spray>()
    private val lastTab = mutableMapOf<String, GardenParsers.SprayStatus>()
    private val clearedTab = mutableMapOf<String, GardenParsers.SprayStatus>()

    fun applied(spray: GardenParsers.Spray, now: Long) {
        clearedTab.remove(spray.plot)
        sprays[spray.plot] = Spray(spray.bait, now + spray.durationMillis)
    }

    fun observe(plot: String, status: GardenParsers.SprayStatus, now: Long) {
        val previous = lastTab.put(plot, status)
        when (status) {
            GardenParsers.SprayStatus.None -> {
                clearedTab.remove(plot)
                sprays.remove(plot)
            }
            is GardenParsers.SprayStatus.Active -> {
                val cleared = clearedTab[plot] as? GardenParsers.SprayStatus.Active
                if (cleared != null && status.bait == cleared.bait && status.remaining <= cleared.remaining) return
                clearedTab.remove(plot)
                if (status != previous) sprays[plot] = Spray(status.bait, now + status.remaining)
            }
        }
    }

    fun active(now: Long): Map<String, Spray> {
        sprays.entries.removeAll { it.value.expires <= now }
        return sprays
    }

    fun cleared() {
        clearedTab.putAll(lastTab)
        sprays.clear()
    }

    fun reset() {
        sprays.clear()
        lastTab.clear()
        clearedTab.clear()
    }
}
