package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ChatReceiveCheck
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.HudRenderEvent
import dev.gsm.core.event.KeyPressEvent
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
import dev.gsm.util.ClientFeedback
import dev.gsm.util.InputUtil
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen

internal enum class PestPart(val label: String, val shownByDefault: Boolean) {
    HUD("Pests HUD", true),
    BAIT_TARGETS("Spray Bait Targets", true),
    HIGHLIGHT("Highlight Pests", true),
    STEREO_HELPER("Stereo Harmony Helper", true),
    INFESTED_BORDERS("Infested Plot Borders", true),
    INFESTED_WAYPOINTS("Infested Plot Waypoints", true),
    VACUUM_TRAIL("Vacuum Trail Waypoint", true),
    PROFIT_TRACKER("Profit Tracker", false),
}

internal enum class PestAlert(val label: String, val shownByDefault: Boolean) {
    SPAWN("Pest Spawn", true),
    HIGH_PESTS("High Pest Count", true),
    TRAP_FULL("Pest Trap Full", true),
    TRAP_NO_BAIT("Pest Trap No Bait", true),
    COOLDOWN("Pest Cooldown", false),
    SPRAY_EXPIRED("Spray Expired", false),
    CROP_FEVER("Crop Fever", true),
    COIN_RAIN("Coin Rain Overlay", true),
}

internal enum class PestHighlightColor(val label: String) {
    CONTEST("Contest Crop"),
    VINYL("Vinyl"),
}

@GsmFeature
internal object Pests : Feature(
    "pests", "Pests", "pest hud, alerts, highlights, plot markers and drop profit", Category.FARMING, setOf(SkyBlockIsland.GARDEN), defaultEnabled = true,
) {
    private val parts = multiSelect(
        "show", "Show", PestPart.entries.map { it.label }, PestPart.entries.filter { it.shownByDefault }.mapTo(mutableSetOf()) { it.label },
    ).describedAs("stereo harmony helper marks vinyls for the jacob crop")
    private val alerts = multiSelect(
        "alerts", "Alerts", PestAlert.entries.map { it.label }, PestAlert.entries.filter { it.shownByDefault }.mapTo(mutableSetOf()) { it.label },
    ).describedAs("high pest count alerts at 4 or more pests")
    private val display = group("HUDs") {
        hud(
            "pests", "Pests and Sprays", HudBounds(x = 8f, y = 96f), listOf("Pests: 4", "Infested plots: 6, 7", "Plot 7 spray: Plant Matter 22:40"),
            option = parts to PestPart.HUD.label,
        )
    }
    private val profitHud = group("HUDs") {
        hud("pest_profit", "Pest Profit", HudBounds(x = 0f, y = -36f, anchor = HudAnchor.BOTTOM_CENTER), listOf(
            "Enchanted Potato x1,920: 1.1M", "Mutant Nether Wart x9: 800k", "Pests killed: 34", "Sprays: 3 (-90k)", "Profit: 1.8M",
        ), option = parts to PestPart.PROFIT_TRACKER.label)
    }
    private val highlightColors = group("Waypoints & Highlights") {
        multiSelect(
            "highlight_colors", "Highlight Colors", PestHighlightColor.entries.map { it.label },
            PestHighlightColor.entries.mapTo(mutableSetOf()) { it.label }, { shows(PestPart.HIGHLIGHT) },
        ).describedAs("green for jacob crop pests, aqua for pests your vinyl attracts")
    }
    private val pestColor = group("Waypoints & Highlights") {
        color("pest_color", "Pest Color", 0xB62F00, { shows(PestPart.HIGHLIGHT) })
    }
    private val infestedColor = group("Waypoints & Highlights") {
        color(
            "infested_color", "Infested Color", 0xFF5555, { shows(PestPart.INFESTED_BORDERS) || shows(PestPart.INFESTED_WAYPOINTS) },
        )
    }
    private val tpInfestedKey = group("Waypoints & Highlights") {
        keybind("tp_infested_key", "Warp to Infested Plot Key")
    }
    private val profitRows = group("Tracker") { slider("rows", "Items Shown", 8.0, 1.0..30.0) { shows(PestPart.PROFIT_TRACKER) } }
    private val hideDropChat = group("Tracker") { toggle("hide_chat", "Hide Pest Drop Chat") { shows(PestPart.PROFIT_TRACKER) } }

    private val tracker = PestTracker(PestAlerts(
        spawn = { alertOn(PestAlert.SPAWN) },
        highPests = { alertOn(PestAlert.HIGH_PESTS) },
        cooldown = { alertOn(PestAlert.COOLDOWN) },
        sprayExpired = { alertOn(PestAlert.SPRAY_EXPIRED) },
        cropFever = { alertOn(PestAlert.CROP_FEVER) },
        trapFull = { alertOn(PestAlert.TRAP_FULL) },
        trapNoBait = { alertOn(PestAlert.TRAP_NO_BAIT) },
    ))
    private val highlighter = PestHighlighter(
        { shows(PestPart.HIGHLIGHT) }, pestColor,
        { PestHighlightColor.CONTEST.label in highlightColors.value }, { PestHighlightColor.VINYL.label in highlightColors.value },
    )
    private val plotMarkers = PestPlotMarkers(
        { shows(PestPart.INFESTED_BORDERS) }, { shows(PestPart.INFESTED_WAYPOINTS) }, { shows(PestPart.VACUUM_TRAIL) }, infestedColor,
    )

    internal val infestedPlots: List<String> get() = tracker.infestedPlots

    internal val showsSprays: Boolean get() = enabled && shows(PestPart.HUD)

    internal fun activeSprays(now: Long): Map<String, GardenSprays.Spray> = tracker.activeSprays(now)

    internal fun outlinesInfested(plot: String): Boolean =
        enabled && shows(PestPart.INFESTED_BORDERS) && tracker.infestedPlots.any { GardenPlotsLogic.area(it)?.plot == plot }

    init {
        group("Tracker") {
            action("reset", "Reset Pest Profit", { shows(PestPart.PROFIT_TRACKER) }) { PestProfitTracker.reset() }
        }
        listen<TabListUpdateEvent>(GsmMod.events) { event ->
            GardenProfileStore.observeTab(event.lines)
            tracker.observeTab(event.lines)
        }
        listen<ScoreboardUpdateEvent>(GsmMod.events) { tracker.observeSidebar(it.lines) }
        listen<ChatReceiveCheck>(GsmMod.events) { check ->
            if (shows(PestPart.PROFIT_TRACKER) && hideDropChat.value && !check.message.actionbar &&
                PestProfitTracker.isDropMessage(check.message.plain)
            ) check.hide()
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            GardenProfileStore.observeChat(event.plain)
            tracker.observeChat(event.plain)
            plotMarkers.observeChat(event.plain)
            if (shows(PestPart.PROFIT_TRACKER)) PestProfitTracker.observeChat(event.plain)
        }
        listen<ClientTickEvent>(GsmMod.events) { event ->
            tracker.tick()
            highlighter.tick(event.client)
            plotMarkers.tick(event.client)
        }
        listen<KeyPressEvent>(GsmMod.events) { event ->
            if (event.consumed || Minecraft.getInstance().gui.screen() != null || !InputUtil.matchesKey(tpInfestedKey.value, event.key)) {
                return@listen
            }
            event.consume()
            warpToInfested()
        }
        listen<WorldRenderEvent>(GsmMod.events) { event ->
            highlighter.render(event)
            plotMarkers.render(event, tracker.infestedPlots)
        }
        listen<HudRenderEvent>(GsmMod.events) { event -> if (alertOn(PestAlert.COIN_RAIN)) tracker.renderCoinRain(event.graphics) }
        listen<ContainerRenderEvent>(GsmMod.events) { event -> if (shows(PestPart.STEREO_HELPER)) highlighter.renderStereo(event) }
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
            tracker.resetSession()
            highlighter.forgetVinyl()
            plotMarkers.clear()
        }
        HudManager.registerLineHud(this, display, preview = { tracker.previewLines() }) {
            if (shows(PestPart.HUD)) tracker.lines(shows(PestPart.BAIT_TARGETS)) else emptyList()
        }
        HudManager.registerLineHud(this, profitHud, preview = { PestProfitTracker.previewLines() }) {
            if (shows(PestPart.PROFIT_TRACKER)) PestProfitTracker.lines(profitRows.value.toInt()) else emptyList()
        }
    }

    private fun warpToInfested() {
        val plots = tracker.infestedPlots
        if (plots.isEmpty()) {
            ClientFeedback.sendClientMessage("no infested plots")
            return
        }
        val player = Minecraft.getInstance().player
        val target = player?.let { p ->
            plots.minByOrNull { plot ->
                GardenPlotsLogic.area(plot)?.let { area ->
                    val dx = area.centerX - p.x
                    val dz = area.centerZ - p.z
                    dx * dx + dz * dz
                } ?: Double.MAX_VALUE
            }
        } ?: plots.first()
        ClientFeedback.sendServerCommand(PlotsWidgetLogic.teleportCommand(target))
    }

    private fun shows(part: PestPart): Boolean = part.label in parts.value

    private fun alertOn(alert: PestAlert): Boolean = alert.label in alerts.value

    override fun onEnable() {
        if (GsmMod.skyBlock.island != SkyBlockIsland.GARDEN) return
        tracker.observeSidebar(GsmMod.skyBlock.scoreboardLines)
        tracker.observeTab(GsmMod.skyBlock.tabLines)
    }

    override fun onDisable() {
        tracker.clearPests()
        tracker.resetSession()
        highlighter.clear()
        plotMarkers.clear()
    }
}
