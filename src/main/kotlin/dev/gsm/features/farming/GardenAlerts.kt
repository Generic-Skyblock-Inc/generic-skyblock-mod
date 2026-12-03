package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.event.ScoreboardUpdateEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.farming.GardenSuiteLogic.JacobContest
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager

@GsmFeature
internal object GardenAlerts : Feature(
    "garden_alerts", "Garden Alerts", "full visitor queue, jacob contest and empty composter alerts",
    Category.FARMING, setOf(SkyBlockIsland.GARDEN), defaultEnabled = true,
) {
    private val visitorFullAlert = toggle("visitor_full_alert", "Full Visitor Queue Alert", true)
    private val jacobAlerts = toggle("jacob_alerts", "Jacob Contest Alert", true)
    private val composterAlerts = toggle("composter_alerts", "Composter Empty Alert", true)

    private var lastVisitorCount: Int? = null
    private var composterWasEmpty: Boolean? = null
    private var sidebarSeen = false
    private var contest: JacobContest? = null

    init {
        listen<TabListUpdateEvent>(GsmMod.events) { observeTab(it.lines) }
        listen<ScoreboardUpdateEvent>(GsmMod.events) { observeSidebar(it.lines) }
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
        state.visitors?.let { count ->
            val previous = lastVisitorCount
            val capacity = GardenSuiteLogic.VISITOR_CAPACITY
            if (visitorFullAlert.value && previous != null && previous < capacity && count >= capacity) {
                PopupManager.toast("Visitor Arrived", "Visitor queue is full ($count/$capacity)")
            }
            lastVisitorCount = count
        }
        state.composter?.let {
            val shortage = it.shortage
            if (composterAlerts.value && shortage != null && composterWasEmpty == false) {
                PopupManager.toast("Composter Empty", shortage, HudText.RED)
            }
            if (shortage != null || it.status != null || it.timeLeft != null || it.fuel != null || it.organicMatter != null) {
                composterWasEmpty = shortage != null
            }
        }
    }

    private fun observeSidebar(lines: List<String>) {
        val previous = contest
        val current = GardenSuiteLogic.jacobContest(lines)
        contest = current
        if (jacobAlerts.value && sidebarSeen && previous == null && current != null) {
            PopupManager.banner("Jacob's Contest Started", current.crop.displayName)
        }
        sidebarSeen = true
    }

    private fun clear() {
        lastVisitorCount = null
        composterWasEmpty = null
        sidebarSeen = false
        contest = null
    }
}
