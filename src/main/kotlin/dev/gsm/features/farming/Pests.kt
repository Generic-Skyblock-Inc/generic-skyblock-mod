package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ChatReceiveCheck
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.HudRenderEvent
import dev.gsm.core.event.ScoreboardUpdateEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudManager
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen

@GsmFeature
internal object Pests : Feature(
    "pests", "Pests", "pest hud, alerts, highlights, plot markers and drop profit", Category.FARMING, setOf(SkyBlockIsland.GARDEN),
) {
    private val showHud = group("HUD") { toggle("pest_hud", "Pests and Sprays HUD", true) }
    private val display = group("HUD") {
        hud("pests", "Pests and Sprays", HudBounds(x = 8f, y = 96f), listOf("Pests: 4", "Plots: 6, 7", "Plot 7 spray: Plant Matter 22:40"),
            visibleWhen = showHud::value)
    }
    private val showBaitType = group("HUD") { toggle("show_bait_type", "Show Spray Bait Targets", true) { showHud.value } }
    private val alerts = group("Alerts") {
        PestAlerts(
            spawn = toggle("spawn_alert", "Spawn Alert", true),
            highPests = toggle("pest_warning", "High Pest Warning", true).describedAs("alerts when 4 or more pests are alive"),
            cooldown = toggle("cooldown_alert", "Pest Cooldown Alert"),
            sprayExpired = toggle("spray_expired_alert", "Spray Expired Alert"),
            cropFever = toggle("crop_fever_alert", "Crop Fever Alert", true),
        )
    }
    private val coinRainOverlay = group("Alerts") { toggle("coin_rain_overlay", "Coin Rain Overlay", true) }
    private val highlightPests = group("Highlight") { toggle("highlight_pests", "Highlight Pests", true) }
    private val pestColor = group("Highlight") { color("pest_color", "Pest Color", 0xB62F00, { highlightPests.value }) }
    private val contestColor = group("Highlight") {
        toggle("contest", "Contest Crop Color", true) { highlightPests.value }.describedAs("green for pests of the jacob crop")
    }
    private val vinylColor = group("Highlight") {
        toggle("vinyl", "Vinyl Color", true) { highlightPests.value }.describedAs("aqua for pests your vinyl attracts")
    }
    private val stereoHelper = group("Highlight") {
        toggle("stereo_helper", "Stereo Harmony Helper", true).describedAs("marks vinyls for the jacob crop")
    }
    private val infestedBorders = group("Plots") { toggle("infested_borders", "Infested Plot Borders", true) }
    private val infestedWaypoints = group("Plots") { toggle("pest_finder", "Infested Plot Waypoints", true) }
    private val vacuumGuess = group("Plots") { toggle("vacuum_guess", "Vacuum Trail Waypoint", true) }
    private val infestedColor = group("Plots") { color("infested_color", "Infested Color", 0xFF5555) }
    private val trackProfit = group("Profit") { toggle("profit_tracker", "Profit Tracker") }
    private val profitHud = group("Profit") {
        hud("pest_profit", "Pest Profit", HudBounds(x = 0f, y = -36f, anchor = HudAnchor.BOTTOM_CENTER), listOf(
            "Enchanted Potato x1,920: 1.1M", "Mutant Nether Wart x9: 800k", "pests killed: 34", "sprays: 3 (-90k)", "profit: 1.8M",
        ), visibleWhen = trackProfit::value)
    }
    private val profitRows = group("Profit") { slider("rows", "Items Shown", 8.0, 1.0..30.0) { trackProfit.value } }
    private val hideDropChat = group("Profit") { toggle("hide_chat", "Hide Pest Drop Chat") { trackProfit.value } }

    private val tracker = PestTracker(alerts)
    private val highlighter = PestHighlighter(highlightPests, pestColor, contestColor, vinylColor)
    private val plotMarkers = PestPlotMarkers(infestedBorders, infestedWaypoints, vacuumGuess, infestedColor)

    internal val infestedPlots: List<String> get() = tracker.infestedPlots

    internal val showsSprays: Boolean get() = enabled && showHud.value

    internal fun activeSprays(now: Long): Map<String, GardenSprays.Spray> = tracker.activeSprays(now)

    internal fun outlinesInfested(plot: String): Boolean =
        enabled && infestedBorders.value && tracker.infestedPlots.any { GardenPlotsLogic.area(it)?.plot == plot }

    init {
        group("Profit") { action("reset", "Reset Pest Profit", { trackProfit.value }) { PestProfitTracker.reset() } }
        listen<TabListUpdateEvent>(GsmMod.events) { event ->
            GardenProfileStore.observeTab(event.lines)
            tracker.observeTab(event.lines)
        }
        listen<ScoreboardUpdateEvent>(GsmMod.events) { tracker.observeSidebar(it.lines) }
        listen<ChatReceiveCheck>(GsmMod.events) { check ->
            if (trackProfit.value && hideDropChat.value && !check.message.actionbar &&
                PestProfitTracker.isDropMessage(check.message.plain)
            ) check.hide()
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            GardenProfileStore.observeChat(event.plain)
            tracker.observeChat(event.plain)
            plotMarkers.observeChat(event.plain)
            if (trackProfit.value) PestProfitTracker.observeChat(event.plain)
        }
        listen<ClientTickEvent>(GsmMod.events) { event ->
            tracker.tick()
            highlighter.tick(event.client)
            plotMarkers.tick(event.client)
        }
        listen<WorldRenderEvent>(GsmMod.events) { event ->
            highlighter.render(event)
            plotMarkers.render(event, tracker.infestedPlots)
        }
        listen<HudRenderEvent>(GsmMod.events) { event -> if (coinRainOverlay.value) tracker.renderCoinRain(event.graphics) }
        listen<ContainerRenderEvent>(GsmMod.events) { event -> if (stereoHelper.value) highlighter.renderStereo(event) }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen is AbstractContainerScreen<*> && screen.title.string == PestHighlighterLogic.STEREO_TITLE) {
                ScreenEvents.remove(screen).register {
                    if (enabled && GsmMod.skyBlock.island == SkyBlockIsland.GARDEN) highlighter.captureVinyl(screen)
                }
            }
        }
        GsmMod.events.subscribe<WorldChangeEvent> {
            tracker.clearPests()
            highlighter.clear()
            plotMarkers.clear()
            GardenProfileStore.worldChanged()
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            tracker.resetSprays()
            highlighter.forgetVinyl()
            plotMarkers.clear()
        }
        HudManager.registerLineHud(this, display, preview = { tracker.previewLines() }) {
            if (showHud.value) tracker.lines(showBaitType.value) else emptyList()
        }
        HudManager.registerLineHud(this, profitHud, preview = { PestProfitTracker.previewLines() }) {
            if (trackProfit.value) PestProfitTracker.lines(profitRows.value.toInt()) else emptyList()
        }
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.island != SkyBlockIsland.GARDEN) return
        tracker.observeSidebar(GsmMod.skyBlock.scoreboardLines)
        tracker.observeTab(GsmMod.skyBlock.tabLines)
    }

    override fun onDisable() {
        tracker.clearPests()
        tracker.resetSprays()
        highlighter.clear()
        plotMarkers.clear()
    }
}
