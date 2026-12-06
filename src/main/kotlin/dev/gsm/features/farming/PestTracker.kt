package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.HudRenderEvent
import dev.gsm.core.event.ScoreboardUpdateEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import net.minecraft.client.Minecraft
import net.minecraft.sounds.SoundEvents

@GsmFeature
internal object PestTracker : Feature(
    "pest_tracker", "Pest Tracker", "shows pests and active sprays", Category.FARMING, setOf(SkyBlockIsland.GARDEN),
) {
    private val alert = toggle("spawn_alert", "Spawn Alert", true)
    private val pestWarning = toggle("pest_warning", "High Pest Warning", true).describedAs("alerts when 4 or more pests are alive")
    private val showBaitType = toggle("show_bait_type", "Show Spray Bait Targets", true)
    private val cooldownAlert = toggle("cooldown_alert", "Pest Cooldown Alert")
    private val sprayExpiredAlert = toggle("spray_expired_alert", "Spray Expired Alert")
    private val cropFeverAlert = toggle("crop_fever_alert", "Crop Fever Alert", true)
    private val coinRainOverlay = toggle("coin_rain_overlay", "Coin Rain Overlay", true)
    private val display = hud("pests", "Pests and Sprays", HudBounds(x = 8f, y = 96f),
        listOf("Pests: 4", "Plots: 6, 7", "Plot 7 spray: Plant Matter 22:40"))
    private val sprays = GardenSprays()
    private var currentPlot: GardenParsers.PlotPests? = null
    private var alive: Int? = null
    private var warnedHighPests = false
    private var cropFeverUntil: Long? = null
    private var coinRainUntil: Long? = null
    private var plots = emptyList<String>()
    private var lastSidebar: Int? = null
    private var lastTab = GardenParsers.Pests(null, null)
    private var tabCooldown: GardenParsers.PestCooldown? = null
    private var cooldown: GardenParsers.PestCooldown? = null
    private var cooldownEnds: Long? = null
    private var repellentEnds: Long? = null
    private var repellentTier: String? = null
    private var ticks = 0

    internal val infestedPlots: List<String> get() = plots

    internal fun activeSprays(now: Long): Map<String, GardenSprays.Spray> = sprays.active(now)

    init {
        listen<TabListUpdateEvent>(GsmMod.events) { updateTab(it.lines) }
        listen<ScoreboardUpdateEvent>(GsmMod.events) { updateSidebar(it.lines) }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            val now = nowMs()
            val clean = stripFormatting(event.plain).trim()
            if (PestExtrasLogic.isCropFeverStart(clean)) {
                cropFeverUntil = now + PestExtrasLogic.CROP_FEVER_MS
                if (cropFeverAlert.value) {
                    ClientFeedback.sendTitle("crop fever", "active for 60s")
                    ClientFeedback.playSound(SoundEvents.PLAYER_LEVELUP)
                }
            } else if (PestExtrasLogic.isCropFeverEnd(clean)) {
                cropFeverUntil = null
                if (cropFeverAlert.value) ClientFeedback.sendClientMessage("crop fever ended")
            }
            if (PestExtrasLogic.isCoinRainStart(clean)) {
                coinRainUntil = now + PestExtrasLogic.COIN_RAIN_MS
            }
            val spawn = GardenParsers.spawn(event.plain)
            val offline = GardenParsers.offlineSpawns(event.plain)
            if (spawn != null || offline != null) {
                val affected = offline?.plots ?: listOf(requireNotNull(spawn).plot)
                val count = offline?.count ?: requireNotNull(spawn).count
                if (lastSidebar == null && lastTab.alive == null) {
                    alive = ((alive ?: 0).toLong() + count).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                    checkHighPestWarning()
                }
                plots = (plots + affected).distinct()
                if (alert.value) {
                    val title = if (count == 1) "pest spawned" else "$count pests spawned"
                    ClientFeedback.sendTitle(title, affected.joinToString())
                    ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
                }
            }
            GardenParsers.spray(event.plain)?.let { sprays.applied(it, now) }
            if (GardenParsers.clearsSprays(event.plain)) sprays.cleared()
        }
        listen<ClientTickEvent>(GsmMod.events) {
            val now = nowMs()
            if (cooldownEnds?.let { it <= now } == true) updateCooldown(GardenParsers.PestCooldown.Ready)
            if (cropFeverUntil?.let { it <= now } == true) cropFeverUntil = null
            if (coinRainUntil?.let { it <= now } == true) coinRainUntil = null
            if (++ticks % SPRAY_CHECK_TICKS == 0) expireSprays()
        }
        listen<HudRenderEvent>(GsmMod.events) { event ->
            if (!coinRainOverlay.value) return@listen
            val ends = coinRainUntil ?: return@listen
            val left = ends - nowMs()
            if (left <= 0L) return@listen
            val font = Minecraft.getInstance().font
            val text = "coin rain ${formatDuration(left + 999)}"
            val w = font.width(text) + 12
            val x = (event.graphics.guiWidth() - w) / 2
            val y = 26
            RoundedBoxes.outlined(event.graphics, x, y, x + w, y + font.lineHeight + 8, 0xD8171C20.toInt(), HudText.COINS)
            event.graphics.text(font, text, x + 6, y + 4, HudText.COINS, true)
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clearPests() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { sprays.reset() }
        HudManager.registerLineHud(this, display, preview = ::previewLines, lines = ::lines)
    }

    private fun lines(): List<HudLine> {
        val now = nowMs()
        return buildList {
            alive?.let { add(pestsLine("pests", it)) }
            (currentPlot ?: lastTab.plot)?.let { plot ->
                val count = plot.count ?: lastTab.plot?.takeIf { it.name == plot.name }?.count
                if (count != null) add(pestsLine("Plot ${plot.name} pests", count))
            }
            if (plots.isNotEmpty()) add(plotsLine(plots.joinToString()))
            for ((plot, spray) in sprays.active(now)) {
                val targets = if (showBaitType.value) PestExtrasLogic.baitTargets(spray.bait)?.let { " ($it)" }.orEmpty() else ""
                add(sprayLine(plot, spray.bait + targets, formatDuration(spray.expires - now + 999)))
            }
            cropFeverUntil?.takeIf { it > now }?.let { ends ->
                add(HudText.line("Crop Fever", formatDuration(ends - now + 999), HudText.COINS))
            }
            when (cooldown) {
                GardenParsers.PestCooldown.Ready -> add(HudText.line("cooldown", "ready", HudText.GOOD))
                GardenParsers.PestCooldown.MaxPests -> add(HudText.line("cooldown", "max pests", HudText.BAD))
                is GardenParsers.PestCooldown.Waiting -> cooldownEnds?.let {
                    add(HudText.line("cooldown", formatDuration((it - now).coerceAtLeast(0) + 999), HudText.WARN))
                }
                null -> Unit
            }
            val repellent = repellentEnds?.takeIf { it > now }
            if (repellent != null) add(timedLine("Repellent", repellentTier.toString(), formatDuration(repellent - now + 999)))
        }
    }

    private fun previewLines(): List<HudLine> = listOf(
        pestsLine("pests", 4),
        plotsLine("6, 7"),
        sprayLine("7", "Plant Matter", "22:40"),
    )

    private fun pestsLine(label: String, count: Int): HudLine =
        HudText.line(label, count.toString(), if (count > 0) HudText.BAD else HudText.GOOD)

    private fun plotsLine(plots: String): HudLine = HudText.line("Plots", plots, HudText.BAD)

    private fun sprayLine(plot: String, bait: String, timeLeft: String): HudLine = timedLine("Plot $plot spray", bait, timeLeft)

    private fun timedLine(label: String, name: String, timeLeft: String): HudLine = HudLine(listOf(
        HudSpan("$label: ", HudText.LABEL),
        HudSpan("$name ", HudText.GOOD),
        HudSpan(timeLeft, HudText.AQUA),
    ))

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
        if (pests.alive != lastTab.alive) pests.alive?.let {
            alive = it
            checkHighPestWarning()
        }
        if (pests.plots != lastTab.plots) pests.plots?.let { plots = it }
        lastTab = pests
        val plot = (pests.plot ?: currentPlot)?.name
        if (plot != null) GardenParsers.sprayStatus(lines)?.let { sprays.observe(plot, it, nowMs()) }
        if (alive == 0) plots = emptyList()
        val reportedCooldown = GardenParsers.pestCooldown(lines)
        if (reportedCooldown != null && reportedCooldown != tabCooldown) {
            tabCooldown = reportedCooldown
            updateCooldown(reportedCooldown)
        }
        if (GardenParsers.hasNoRepellent(lines)) {
            repellentTier = null
            repellentEnds = null
        } else GardenParsers.repellent(lines)?.let {
            repellentTier = it.tier
            repellentEnds = nowMs() + it.remaining
        }
    }

    private fun updateCooldown(current: GardenParsers.PestCooldown) {
        val previous = cooldown
        cooldown = current
        cooldownEnds = (current as? GardenParsers.PestCooldown.Waiting)?.let { nowMs() + it.remaining }
        if (cooldownAlert.value && previous is GardenParsers.PestCooldown.Waiting && current == GardenParsers.PestCooldown.Ready) {
            ClientFeedback.sendTitle("pests can spawn")
            ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_PLING.value())
        }
    }

    private fun expireSprays() {
        val expired = sprays.expire(nowMs())
        if (!sprayExpiredAlert.value || expired.isEmpty()) return
        PopupManager.toast("spray expired", expired.joinToString { "plot $it" })
    }

    private fun updateSidebar(lines: List<String>) {
        currentPlot = GardenParsers.currentPlot(lines)
        val count = GardenParsers.sidebarPests(lines)
        if (count == lastSidebar) return
        lastSidebar = count
        alive = count ?: lastTab.alive ?: alive
        checkHighPestWarning()
        if (alive == 0) plots = emptyList()
    }

    private fun checkHighPestWarning() {
        val current = alive ?: 0
        if (current < PestExtrasLogic.HIGH_PEST_THRESHOLD) {
            warnedHighPests = false
            return
        }
        if (pestWarning.value && !warnedHighPests) {
            warnedHighPests = true
            ClientFeedback.sendTitle("$current pests alive", "farming fortune reduced")
            ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_BASS.value())
        }
    }

    private fun clearPests() {
        currentPlot = null
        alive = null
        warnedHighPests = false
        cropFeverUntil = null
        coinRainUntil = null
        plots = emptyList()
        lastSidebar = null
        lastTab = GardenParsers.Pests(null, null)
        tabCooldown = null
        cooldown = null
        cooldownEnds = null
        repellentEnds = null
        repellentTier = null
        ticks = 0
    }

    private const val SPRAY_CHECK_TICKS = 20
}

internal class GardenSprays {
    data class Spray(val bait: String, val expires: Long)

    private val sprays = linkedMapOf<String, Spray>()
    private val expiredByTab = mutableListOf<String>()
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
                val removed = sprays.remove(plot)
                if (removed != null && removed.expires - now <= TAB_EXPIRY_SLACK_MILLIS) expiredByTab += plot
            }
            is GardenParsers.SprayStatus.Active -> {
                val cleared = clearedTab[plot] as? GardenParsers.SprayStatus.Active
                if (cleared != null && status.bait == cleared.bait && status.remaining <= cleared.remaining) return
                clearedTab.remove(plot)
                if (status != previous) sprays[plot] = Spray(status.bait, now + status.remaining)
            }
        }
    }

    fun active(now: Long): Map<String, Spray> = sprays.filterValues { it.expires > now }

    fun expire(now: Long): List<String> {
        val due = sprays.filterValues { it.expires <= now }.keys
        sprays.keys.removeAll(due)
        return (expiredByTab + due).distinct().also { expiredByTab.clear() }
    }

    fun cleared() {
        clearedTab.putAll(lastTab)
        sprays.clear()
        expiredByTab.clear()
    }

    fun reset() {
        sprays.clear()
        expiredByTab.clear()
        lastTab.clear()
        clearedTab.clear()
    }

    private companion object {
        const val TAB_EXPIRY_SLACK_MILLIS = 60_000L
    }
}

internal object PestExtrasLogic {
    const val HIGH_PEST_THRESHOLD = 4
    const val CROP_FEVER_MS = 60_000L
    const val COIN_RAIN_MS = 60_000L

    private val baitMap = mapOf(
        "plant matter" to "Fly, Locust, Mosquito",
        "dung" to "Beetle, Earthworm",
        "honey jar" to "Cricket, Moth",
        "cheese" to "Rat",
        "tasty cheese" to "Rat",
        "compost" to "Mite, Slug",
    )

    fun baitTargets(bait: String): String? = baitMap[bait.trim().lowercase()]

    fun isCropFeverStart(clean: String): Boolean =
        clean.contains("Crop Fever", ignoreCase = true) && (clean.contains("caught", ignoreCase = true) || clean.contains("activated", ignoreCase = true))

    fun isCropFeverEnd(clean: String): Boolean =
        clean.contains("Crop Fever", ignoreCase = true) && (clean.contains("worn off", ignoreCase = true) || clean.contains("ended", ignoreCase = true))

    fun isCoinRainStart(clean: String): Boolean =
        clean.contains("COIN RAIN!", ignoreCase = true) || clean.contains("Coin Rain activated", ignoreCase = true)
}
