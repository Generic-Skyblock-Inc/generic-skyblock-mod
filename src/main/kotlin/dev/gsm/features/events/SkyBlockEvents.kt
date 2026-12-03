package dev.gsm.features.events

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.features.fishing.FishingCatch
import dev.gsm.features.fishing.SeaCreatureAlerts
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatDuration
import net.minecraft.client.Minecraft
import net.minecraft.sounds.SoundEvents

@GsmFeature
internal object SkyBlockEvents : Feature(
    "skyblock_events", "SkyBlock Events & Timers", "event times and rare catch alerts", Category.EVENTS,
    defaultEnabled = false,
) {
    private val eventsHud = group("Display") {
        hud("events_hud", "SkyBlock Events", HudBounds(x = -8f, y = 132f, anchor = HudAnchor.TOP_RIGHT),
            listOf("Year 1, Early Spring 1, 00:00", "Dark Auction: 01:45", "Jacob's Farming Contest: 21:45"))
    }
    private val darkAuctionAlert = group("Event Alerts") { toggle("dark_auction_alert", "Dark Auction Popup", true) }
    private val jacobCountdownAlert = group("Event Alerts") { toggle("jacob_countdown_alert", "Farming Contest Popup") }
    private val otherEventAlerts = group("Event Alerts") {
        multiSelect("other_event_alerts", "Other Event Popups", SkyBlockEventAlerts.otherEvents.map { it.displayName })
    }
    private val alertLeadMinutes = group("Event Alerts") { slider("alert_lead_minutes", "Popup Lead Time (min)", 2.0, 1.0..30.0) }
    private val alertSound = group("Event Alerts") { toggle("alert_sound", "Popup Sound") }
    private val hudEvents = group("Display") {
        multiSelect("hud_events", "Events Shown", SkyBlockCalendar.Event.entries.map { it.displayName },
            SkyBlockCalendar.Event.entries.map { it.displayName }.toSet())
    }
    private val shareRareScCoords = group("Party Chat") {
        toggle("share_rare_sc_coords", "Share Rare Catch Coordinates").describedAs("sends your coordinates in party chat")
    }

    private val notified = mutableMapOf<SkyBlockCalendar.Event, Long>()

    init {
        listen<ClientTickEvent>(GsmMod.events) {
            if (!GsmMod.skyBlock.inSkyBlock) return@listen
            val now = System.currentTimeMillis()
            val events = SkyBlockEventAlerts.alerted(darkAuctionAlert.value, jacobCountdownAlert.value, otherEventAlerts.value)
            for (event in events) notifyUpcoming(event, now)
        }
        listen<FishingCatch>(GsmMod.events, handler = ::onFishingCatch)
        HudManager.registerTextHud(this, eventsHud, ::hudLines)
    }

    private fun onFishingCatch(catch: FishingCatch) {
        if (!GsmMod.skyBlock.inSkyBlock) return
        val alert = RareFishingAlert.forCatch(catch, SeaCreatureAlerts.wantsAlert(catch.creature),
            SeaCreatureAlerts.alertsFor(catch), shareRareScCoords.value) ?: return
        val position = Minecraft.getInstance().player?.blockPosition()
        val creature = catch.creature
        if (alert.popup) {
            val coords = position?.let { ClientFeedback.formatCoords(it.x, it.y, it.z) }.orEmpty()
            PopupManager.banner(creature, coords, tag = "rare_fishing_$creature")
        }
        if (alert.share && position != null) {
            ClientFeedback.sendPartyChat(ClientFeedback.formatCoords(position.x, position.y, position.z, "$creature!"))
        }
    }

    private fun notifyUpcoming(event: SkyBlockCalendar.Event, now: Long) {
        val occurrence = SkyBlockCalendar.next(event, now)
        val timeLeft = occurrence.startsInMs(now)
        val alreadyNotified = notified[event]?.let { it >= occurrence.startsAtMs } == true
        if (timeLeft !in 1..SkyBlockEventAlerts.leadMs(alertLeadMinutes.value) || alreadyNotified) return
        notified[event] = occurrence.startsAtMs
        val sound = if (alertSound.value) SoundEvents.NOTE_BLOCK_PLING.value() else null
        PopupManager.toast(event.displayName, "starts in ${countdown(timeLeft)}", sound = sound, tag = "skyblock_event_${event.name}")
    }

    private fun hudLines(): List<String> {
        if (!GsmMod.skyBlock.inSkyBlock) return emptyList()
        val now = System.currentTimeMillis()
        if (now < SkyBlockCalendar.EPOCH_MS) return emptyList()
        val date = SkyBlockCalendar.dateAt(now)
        val time = "${date.hour.toString().padStart(2, '0')}:${date.minute.toString().padStart(2, '0')}"
        return buildList {
            add("Year ${date.year}, ${date.month.displayName} ${date.day}, $time")
            for (occurrence in SkyBlockCalendar.upcoming(now).filter { it.event.displayName in hudEvents.value }) {
                val value = if (occurrence.active(now)) "Active, ${countdown(requireNotNull(occurrence.endsAtMs) - now)}"
                else countdown(occurrence.startsInMs(now))
                add("${occurrence.event.displayName}: $value")
            }
        }
    }

    private fun countdown(millis: Long): String {
        val rounded = (millis + 999) / 1_000 * 1_000
        val hours = rounded / 3_600_000
        return if (hours == 0L) formatDuration(rounded) else "${hours}h ${formatDuration(rounded % 3_600_000)}"
    }
}

internal object SkyBlockEventAlerts {
    val otherEvents = SkyBlockCalendar.Event.entries - setOf(SkyBlockCalendar.Event.DARK_AUCTION, SkyBlockCalendar.Event.JACOBS_CONTEST)

    fun alerted(darkAuction: Boolean, jacobsContest: Boolean, others: Set<String>): List<SkyBlockCalendar.Event> = buildList {
        if (darkAuction) add(SkyBlockCalendar.Event.DARK_AUCTION)
        if (jacobsContest) add(SkyBlockCalendar.Event.JACOBS_CONTEST)
        otherEvents.filterTo(this) { it.displayName in others }
    }

    fun leadMs(minutes: Double): Long = (minutes * 60_000).toLong()
}

internal data class RareFishingAlert(val popup: Boolean, val share: Boolean) {
    companion object {
        fun forCatch(catch: FishingCatch, creatureWanted: Boolean, fishingWillAlert: Boolean, shareCoordinates: Boolean): RareFishingAlert? {
            if (!catch.rare || !creatureWanted || (fishingWillAlert && !shareCoordinates)) return null
            return RareFishingAlert(popup = !fishingWillAlert, share = shareCoordinates)
        }
    }
}
