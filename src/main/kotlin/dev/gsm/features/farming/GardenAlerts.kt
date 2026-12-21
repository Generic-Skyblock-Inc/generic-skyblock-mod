package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ScoreboardUpdateEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.events.SkyBlockCalendar
import dev.gsm.features.events.UpcomingEventWatch
import dev.gsm.features.farming.GardenSuiteLogic.JacobContest
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager

@GsmFeature
internal object GardenAlerts : Feature(
    "garden_alerts", "Garden Alerts", "full visitor queue, jacob contest and composter alerts",
    Category.FARMING, setOf(SkyBlockIsland.GARDEN), defaultEnabled = true,
) {
    private val visitorFullAlert = toggle("visitor_full_alert", "Full Visitor Queue Alert", true)
    private val contestStartedAlert = group("Contest") { toggle("jacob_alerts", "Contest Started Alert", true) }
    private val contestSoonPopup = group("Contest") { toggle("jacob_countdown_alert", "Contest Starting Soon Popup") }
    private val contestLeadMinutes = group("Contest") {
        slider("alert_lead_minutes", "Minutes Before", 2.0, 1.0..30.0) { contestSoonPopup.value }
    }
    private val contestPopupSound = group("Contest") { toggle("alert_sound", "Popup Sound") { contestSoonPopup.value } }
    private val composterEmptyAlert = group("Composter") { toggle("composter_alerts", "Composter Empty Alert", true) }
    private val composterLowAlert = group("Composter") { toggle("low_alert", "Low Composter Alert") }
    private val lowOrganicMatter = group("Composter") {
        slider("low_organic_matter", "Organic Matter Below (k)", 20.0, 1.0..300.0) { composterLowAlert.value }
    }
    private val lowFuel = group("Composter") {
        slider("low_fuel", "Fuel Below (k)", 20.0, 1.0..300.0) { composterLowAlert.value }
    }

    private var lastVisitorCount: Int? = null
    private val composterEmpty = ComposterEmptyWatch()
    private val composterLow = ComposterLowWatch()
    private var sidebarSeen = false
    private var contest: JacobContest? = null
    private val contestStartingSoon = UpcomingEventWatch()

    init {
        listen<TabListUpdateEvent>(GsmMod.events) { observeTab(it.lines) }
        listen<ScoreboardUpdateEvent>(GsmMod.events) { observeSidebar(it.lines) }
        GsmMod.events.subscribe<ClientTickEvent>(islandScope = emptySet(), enabledCheck = { enabled && contestSoonPopup.value }) {
            if (!GsmMod.skyBlock.inSkyBlock) return@subscribe
            contestStartingSoon.popupIfDue(
                SkyBlockCalendar.Event.JACOBS_CONTEST, System.currentTimeMillis(),
                contestLeadMinutes.value, contestPopupSound.value,
            )
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.island == SkyBlockIsland.GARDEN) {
            observeTab(GsmMod.skyBlock.tabLines)
            observeSidebar(GsmMod.skyBlock.scoreboardLines)
        }
    }

    override fun onDisable() = clear()

    private fun observeTab(lines: List<String>) {
        val state = GardenSuiteLogic.tab(lines)
        state.visitors?.let(::observeVisitors)
        state.composter?.let(::observeComposter)
    }

    private fun observeVisitors(count: Int) {
        val previous = lastVisitorCount
        val capacity = GardenSuiteLogic.VISITOR_CAPACITY
        if (visitorFullAlert.value && previous != null && previous < capacity && count >= capacity) {
            PopupManager.toast("Visitor Arrived", "Visitor queue is full ($count/$capacity)")
        }
        lastVisitorCount = count
    }

    private fun observeComposter(composter: GardenSuiteLogic.Composter) {
        val shortage = composterEmpty.update(composter)
        if (composterEmptyAlert.value && shortage != null) {
            PopupManager.toast("Composter Empty", shortage, HudText.RED)
        }
        val levels = mapOf(
            ComposterLowWatch.Resource.ORGANIC_MATTER to ComposterLogic.amount(composter.organicMatter),
            ComposterLowWatch.Resource.FUEL to ComposterLogic.amount(composter.fuel),
        )
        val limits = mapOf(
            ComposterLowWatch.Resource.ORGANIC_MATTER to lowOrganicMatter.value * 1_000,
            ComposterLowWatch.Resource.FUEL to lowFuel.value * 1_000,
        )
        val low = composterLow.update(levels, limits)
        if (composterLowAlert.value && low.isNotEmpty()) {
            PopupManager.toast("composter low", low.joinToString(" and ") { it.label }, HudText.YELLOW)
        }
    }

    private fun observeSidebar(lines: List<String>) {
        val previous = contest
        val current = GardenSuiteLogic.jacobContest(lines)
        contest = current
        if (contestStartedAlert.value && sidebarSeen && previous == null && current != null) {
            PopupManager.banner("Jacob's Contest Started", current.crop.displayName)
        }
        sidebarSeen = true
    }

    private fun clear() {
        lastVisitorCount = null
        composterEmpty.clear()
        composterLow.clear()
        sidebarSeen = false
        contest = null
    }
}
