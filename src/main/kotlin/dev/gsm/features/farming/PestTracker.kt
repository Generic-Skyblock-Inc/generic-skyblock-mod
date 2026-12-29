package dev.gsm.features.farming

import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.sounds.SoundEvents

internal class PestAlerts(
    val spawn: () -> Boolean,
    val highPests: () -> Boolean,
    val cooldown: () -> Boolean,
    val sprayExpired: () -> Boolean,
    val cropFever: () -> Boolean,
    val trapFull: () -> Boolean,
    val trapNoBait: () -> Boolean,
)

internal class PestTracker(private val alerts: PestAlerts) {
    private val sprays = GardenSprays()
    private val traps = PestTrapWatch()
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

    val infestedPlots: List<String> get() = plots

    fun activeSprays(now: Long): Map<String, GardenSprays.Spray> = sprays.active(now)

    fun observeChat(plain: String) {
        val now = nowMs()
        val clean = stripFormatting(plain).trim()
        if (PestExtrasLogic.isCropFeverStart(clean)) {
            cropFeverUntil = now + PestExtrasLogic.CROP_FEVER_MS
            if (alerts.cropFever()) {
                PopupManager.banner("Crop Fever", "active for 60s", sound = SoundEvents.PLAYER_LEVELUP)
            }
        } else if (PestExtrasLogic.isCropFeverEnd(clean)) {
            cropFeverUntil = null
            if (alerts.cropFever()) ClientFeedback.sendClientMessage("crop fever ended")
        }
        if (PestExtrasLogic.isCoinRainStart(clean)) {
            coinRainUntil = now + PestExtrasLogic.COIN_RAIN_MS
        }
        val spawn = GardenParsers.spawn(plain)
        val offline = GardenParsers.offlineSpawns(plain)
        if (spawn != null || offline != null) {
            val affected = offline?.plots ?: listOf(requireNotNull(spawn).plot)
            val count = offline?.count ?: requireNotNull(spawn).count
            if (lastSidebar == null && lastTab.alive == null) {
                alive = ((alive ?: 0).toLong() + count).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                checkHighPestWarning()
            }
            plots = (plots + affected).distinct()
            if (alerts.spawn()) {
                val title = if (count == 1) "Pest Spawned" else "$count Pests Spawned"
                PopupManager.banner(title, affected.joinToString(), sound = SoundEvents.EXPERIENCE_ORB_PICKUP)
                affected.firstOrNull()?.let { plot ->
                    val label = if (PlotsWidgetLogic.normalize(plot) == PlotsWidgetLogic.BARN) "The Barn" else "Plot $plot"
                    ClientFeedback.sendClickable("[Warp to $label]", "/${PlotsWidgetLogic.teleportCommand(plot)}")
                }
            }
        }
        GardenParsers.spray(plain)?.let { sprays.applied(it, now) }
        if (GardenParsers.clearsSprays(plain)) sprays.cleared()
    }

    fun tick() {
        val now = nowMs()
        if (cooldownEnds?.let { it <= now } == true) updateCooldown(GardenParsers.PestCooldown.Ready)
        if (cropFeverUntil?.let { it <= now } == true) cropFeverUntil = null
        if (coinRainUntil?.let { it <= now } == true) coinRainUntil = null
        if (++ticks % SPRAY_CHECK_TICKS == 0) expireSprays()
    }

    fun renderCoinRain(graphics: GuiGraphicsExtractor) {
        val ends = coinRainUntil ?: return
        val left = ends - nowMs()
        if (left <= 0L) return
        val font = Minecraft.getInstance().font
        val text = "coin rain ${formatDuration(left + 999)}"
        val w = font.width(text) + 12
        val x = (graphics.guiWidth() - w) / 2
        val y = 26
        RoundedBoxes.outlined(graphics, x, y, x + w, y + font.lineHeight + 8, 0xD8171C20.toInt(), HudText.COINS)
        graphics.text(font, text, x + 6, y + 4, HudText.COINS, true)
    }

    fun lines(showBaitTargets: Boolean): List<HudLine> {
        val now = nowMs()
        return buildList {
            alive?.let { add(pestsLine(it, cooldown == GardenParsers.PestCooldown.MaxPests)) }
            (currentPlot ?: lastTab.plot)?.let { plot ->
                val count = plot.count ?: lastTab.plot?.takeIf { it.name == plot.name }?.count
                if (count != null && count > 0) add(HudText.line("This plot", count.toString(), HudText.BAD))
            }
            if (plots.isNotEmpty()) add(plotsLine(plots.joinToString()))
            for ((plot, spray) in sprays.active(now)) {
                val targets = if (showBaitTargets) PestExtrasLogic.baitTargets(spray.bait)?.let { " ($it)" }.orEmpty() else ""
                add(sprayLine(plot, spray.bait + targets, formatDuration(spray.expires - now + 999)))
            }
            cropFeverUntil?.takeIf { it > now }?.let { ends ->
                add(HudText.line("Crop Fever", formatDuration(ends - now + 999), HudText.COINS))
            }
            when (cooldown) {
                GardenParsers.PestCooldown.Ready -> add(HudText.line(COOLDOWN_LABEL, "Ready", HudText.GOOD))
                GardenParsers.PestCooldown.MaxPests -> Unit
                is GardenParsers.PestCooldown.Waiting -> cooldownEnds?.let {
                    add(HudText.line(COOLDOWN_LABEL, formatDuration((it - now).coerceAtLeast(0) + 999), HudText.WARN))
                }
                null -> Unit
            }
            val repellent = repellentEnds?.takeIf { it > now }
            if (repellent != null) add(timedLine("Repellent", repellentTier.toString(), formatDuration(repellent - now + 999)))
        }
    }

    fun previewLines(): List<HudLine> = listOf(
        pestsLine(4, full = false),
        plotsLine("6, 7"),
        sprayLine("7", "Plant Matter", "22:40"),
    )

    fun observeTab(lines: List<String>) {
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
        traps.newlyFull(lines)?.let { if (alerts.trapFull()) trapToast("Pest trap full", it) }
        traps.newlyWithoutBait(lines)?.let { if (alerts.trapNoBait()) trapToast("Pest trap has no bait", it) }
    }

    fun observeSidebar(lines: List<String>) {
        currentPlot = GardenParsers.currentPlot(lines)
        val count = GardenParsers.sidebarPests(lines)
        if (count == lastSidebar) return
        lastSidebar = count
        alive = count ?: lastTab.alive ?: alive
        checkHighPestWarning()
        if (alive == 0) plots = emptyList()
    }

    fun clearPests() {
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

    fun resetSession() {
        sprays.reset()
        traps.reset()
    }

    private fun trapToast(title: String, numbers: Set<Int>) =
        PopupManager.toast(title, numbers.joinToString { "#$it" }, sound = SoundEvents.NOTE_BLOCK_PLING.value(), tag = title)

    private fun pestsLine(count: Int, full: Boolean): HudLine =
        HudText.line("Pests", if (full) "$count (max)" else count.toString(), if (count > 0) HudText.BAD else HudText.GOOD)

    private fun plotsLine(plots: String): HudLine = HudText.line("Infested plots", plots, HudText.BAD)

    private fun sprayLine(plot: String, bait: String, timeLeft: String): HudLine = timedLine("Plot $plot spray", bait, timeLeft)

    private fun timedLine(label: String, name: String, timeLeft: String): HudLine = HudLine(listOf(
        HudSpan("$label: ", HudText.LABEL),
        HudSpan("$name ", HudText.GOOD),
        HudSpan(timeLeft, HudText.AQUA),
    ))

    private fun updateCooldown(current: GardenParsers.PestCooldown) {
        val previous = cooldown
        cooldown = current
        cooldownEnds = (current as? GardenParsers.PestCooldown.Waiting)?.let { nowMs() + it.remaining }
        if (alerts.cooldown() && previous is GardenParsers.PestCooldown.Waiting && current == GardenParsers.PestCooldown.Ready) {
            PopupManager.banner("Pests Can Spawn", sound = SoundEvents.NOTE_BLOCK_PLING.value())
        }
    }

    private fun expireSprays() {
        val expired = sprays.expire(nowMs())
        if (!alerts.sprayExpired() || expired.isEmpty()) return
        PopupManager.toast("Spray expired", expired.joinToString { "plot $it" })
    }

    private fun checkHighPestWarning() {
        val current = alive ?: 0
        if (current < PestExtrasLogic.HIGH_PEST_THRESHOLD) {
            warnedHighPests = false
            return
        }
        if (alerts.highPests() && !warnedHighPests) {
            warnedHighPests = true
            PopupManager.banner("$current Pests Alive", "farming fortune reduced", HudText.WARN, sound = SoundEvents.NOTE_BLOCK_BASS.value())
        }
    }

    private companion object {
        const val SPRAY_CHECK_TICKS = 20
        const val COOLDOWN_LABEL = "Spawn cooldown"
    }
}

internal class PestTrapWatch {
    private var full = emptySet<Int>()
    private var noBait = emptySet<Int>()

    fun newlyFull(lines: List<String>): Set<Int>? = GardenParsers.fullTraps(lines)?.let { current ->
        current.takeIf { (it - full).isNotEmpty() }.also { full = current }
    }

    fun newlyWithoutBait(lines: List<String>): Set<Int>? = GardenParsers.noBaitTraps(lines)?.let { current ->
        current.takeIf { (it - noBait).isNotEmpty() }.also { noBait = current }
    }

    fun reset() {
        full = emptySet()
        noBait = emptySet()
    }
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
        "plant matter" to "Locust, Slug",
        "dung" to "Beetle, Fly",
        "honey jar" to "Cricket, Moth",
        "cheese" to "Mite, Rat",
        "tasty cheese" to "Mite, Rat",
        "compost" to "Earthworm, Mosquito",
        "jelly" to "Praying Mantis, Firefly, Dragonfly",
        "moondew" to "Lunar Moth",
    )

    fun baitTargets(bait: String): String? = baitMap[bait.trim().lowercase()]

    fun isCropFeverStart(clean: String): Boolean =
        clean.contains("Crop Fever", ignoreCase = true) && (clean.contains("caught", ignoreCase = true) || clean.contains("activated", ignoreCase = true))

    fun isCropFeverEnd(clean: String): Boolean =
        clean == "GONE! Your CROP FEVER has been cured!" ||
            clean.contains("Crop Fever", ignoreCase = true) && (clean.contains("worn off", ignoreCase = true) || clean.contains("ended", ignoreCase = true))

    fun isCoinRainStart(clean: String): Boolean =
        clean.contains("COIN RAIN!", ignoreCase = true) || clean.contains("Coin Rain activated", ignoreCase = true)
}
