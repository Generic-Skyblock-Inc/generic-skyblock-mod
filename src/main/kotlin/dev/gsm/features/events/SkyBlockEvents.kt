package dev.gsm.features.events

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.formatDuration
import net.minecraft.sounds.SoundEvents

@GsmFeature
internal object SkyBlockEvents : Feature(
    "skyblock_events", "Event Timers", "event times and popups", Category.EVENTS,
    defaultEnabled = false,
) {
    private val showHud = group("Display") { toggle("show_hud", "Events HUD", true) }
    private val eventsHud = group("Display") {
        hud("events_hud", "SkyBlock Events", HudBounds(x = -8f, y = 132f, anchor = HudAnchor.TOP_RIGHT),
            listOf("Year 1, Early Spring 1, 00:00", "Dark Auction: 01:45", "Jacob's Farming Contest: 21:45"), toggle = showHud)
    }
    private val darkAuctionAlert = group("Event Alerts") { toggle("dark_auction_alert", "Dark Auction Popup", true) }
    private val otherEventAlerts = group("Event Alerts") {
        multiSelect("other_event_alerts", "Other Event Popups", SkyBlockEventAlerts.otherEvents.map { it.displayName })
    }
    private val alertLeadMinutes = group("Event Alerts") { slider("alert_lead_minutes", "Popup Lead Time (min)", 2.0, 1.0..30.0) }
    private val alertSound = group("Event Alerts") {
        toggle("alert_sound", "Popup Sound") { darkAuctionAlert.value || otherEventAlerts.value.isNotEmpty() }
    }
    private val hudEvents = group("Display") {
        multiSelect(
            "hud_events",
            "Events Shown",
            SkyBlockCalendar.Event.entries.map { it.displayName },
            SkyBlockCalendar.Event.entries.filter { it.defaultHud }.map { it.displayName }.toSet(),
            showHud::value,
        )
    }
    private val upcoming = UpcomingEventWatch()

    init {
        listen<ClientTickEvent>(GsmMod.events) {
            if (!GsmMod.skyBlock.inSkyBlock) return@listen
            Mayor.refreshData()
            val now = System.currentTimeMillis()
            val mayor = Mayor.currentSnapshot
            val perkpocalypse = Mayor.currentPerkpocalypse
            for (event in SkyBlockEventAlerts.alerted(darkAuctionAlert.value, otherEventAlerts.value, mayor, perkpocalypse, now)) {
                upcoming.popupIfDue(event, now, alertLeadMinutes.value, alertSound.value)
            }
        }
        HudManager.registerLineHud(this, eventsHud, preview = ::previewLines, lines = ::hudLines)
    }

    private fun hudLines(): List<HudLine> {
        if (!GsmMod.skyBlock.inSkyBlock) return emptyList()
        val now = System.currentTimeMillis()
        if (now < SkyBlockCalendar.EPOCH_MS) return emptyList()
        val date = SkyBlockCalendar.dateAt(now)
        val time = "${date.hour.toString().padStart(2, '0')}:${date.minute.toString().padStart(2, '0')}"
        val mayor = Mayor.currentSnapshot
        val perkpocalypse = Mayor.currentPerkpocalypse
        return buildList {
            add(dateLine("Year ${date.year}, ${date.month.displayName} ${date.day}, $time"))
            for (occurrence in SkyBlockCalendar.upcoming(now).filter {
                it.event.displayName in hudEvents.value && SkyBlockEventAlerts.isAvailable(it.event, mayor, perkpocalypse, now)
            }) {
                add(if (occurrence.active(now)) {
                    activeLine(occurrence.event, requireNotNull(occurrence.endsAtMs) - now)
                } else {
                    upcomingLine(occurrence.event, occurrence.startsInMs(now))
                })
            }
        }
    }

    private fun previewLines(): List<HudLine> = listOf(
        dateLine("Year 1, Early Spring 1, 00:00"),
        upcomingLine(SkyBlockCalendar.Event.DARK_AUCTION, PREVIEW_DARK_AUCTION_MS),
        upcomingLine(SkyBlockCalendar.Event.JACOBS_CONTEST, PREVIEW_CONTEST_MS),
    )

    private fun dateLine(date: String): HudLine = HudText.text(date, HudText.AQUA)

    private fun activeLine(event: SkyBlockCalendar.Event, endsInMs: Long): HudLine =
        HudText.line(event.displayName, "Active, ${SkyBlockEventAlerts.countdown(endsInMs)}", HudText.GOOD)

    private fun upcomingLine(event: SkyBlockCalendar.Event, startsInMs: Long): HudLine {
        val soon = startsInMs <= SkyBlockEventAlerts.leadMs(alertLeadMinutes.value)
        return HudText.line(event.displayName, SkyBlockEventAlerts.countdown(startsInMs), if (soon) HudText.WARN else HudText.AQUA)
    }

    private const val PREVIEW_DARK_AUCTION_MS = 105_000L
    private const val PREVIEW_CONTEST_MS = 1_305_000L
}

internal object SkyBlockEventAlerts {
    val otherEvents = SkyBlockCalendar.Event.entries - setOf(SkyBlockCalendar.Event.DARK_AUCTION, SkyBlockCalendar.Event.JACOBS_CONTEST)

    fun isAvailable(
        event: SkyBlockCalendar.Event,
        snapshot: MayorLogic.Snapshot? = null,
        perkpocalypse: MayorLogic.PerkpocalypsePerk? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (event.requiresJerry) return snapshot?.isJerry == true
        val perk = event.requiredPerk ?: return true
        if (snapshot == null) return false
        val activePerkpocalypse = perkpocalypse?.takeIf { it.expiresAt > nowMs }?.perk
        return snapshot.hasPerk(perk, activePerkpocalypse)
    }

    fun alerted(
        darkAuction: Boolean,
        others: Set<String>,
        snapshot: MayorLogic.Snapshot? = null,
        perkpocalypse: MayorLogic.PerkpocalypsePerk? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): List<SkyBlockCalendar.Event> = buildList {
        if (darkAuction) add(SkyBlockCalendar.Event.DARK_AUCTION)
        otherEvents.filterTo(this) { it.displayName in others && isAvailable(it, snapshot, perkpocalypse, nowMs) }
    }

    fun leadMs(minutes: Double): Long = (minutes * 60_000).toLong()

    fun countdown(millis: Long): String {
        val rounded = (millis + 999) / 1_000 * 1_000
        val hours = rounded / 3_600_000
        return if (hours == 0L) formatDuration(rounded) else "${hours}h ${formatDuration(rounded % 3_600_000)}"
    }
}

internal class UpcomingEventWatch {
    private val notified = mutableMapOf<SkyBlockCalendar.Event, Long>()

    fun popupIfDue(event: SkyBlockCalendar.Event, nowMs: Long, leadMinutes: Double, sound: Boolean) {
        val timeLeft = due(event, nowMs, leadMinutes) ?: return
        PopupManager.toast(
            event.displayName, "starts in ${SkyBlockEventAlerts.countdown(timeLeft)}",
            sound = if (sound) SoundEvents.NOTE_BLOCK_PLING.value() else null, tag = "skyblock_event_${event.name}",
        )
    }

    fun due(event: SkyBlockCalendar.Event, nowMs: Long, leadMinutes: Double): Long? {
        val occurrence = SkyBlockCalendar.next(event, nowMs)
        val timeLeft = occurrence.startsInMs(nowMs)
        val alreadyNotified = notified[event]?.let { it >= occurrence.startsAtMs } == true
        if (timeLeft !in 1..SkyBlockEventAlerts.leadMs(leadMinutes) || alreadyNotified) return null
        notified[event] = occurrence.startsAtMs
        return timeLeft
    }
}
