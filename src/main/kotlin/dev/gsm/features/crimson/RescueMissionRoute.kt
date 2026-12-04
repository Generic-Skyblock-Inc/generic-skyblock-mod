package dev.gsm.features.crimson

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.SkyHanniRepo
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.rift.ParkourRoute
import dev.gsm.util.ClientFeedback
import dev.gsm.util.chestSlots
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.util.ARGB

@GsmFeature
internal object RescueMissionRoute : Feature(
    "rescue_mission", "Rescue Mission", "hostage route, open the quest on the town board first so the tier is known", Category.CRIMSON,
    islands = setOf(SkyBlockIsland.CRIMSON_ISLE), defaultEnabled = true,
) {
    private const val UPDATE_INTERVAL = 5
    private const val TIER_SLOT = 22
    private const val DETECTION_RANGE = 3.5
    private const val LOOK_AHEAD = 4

    private val sRankVariant = dropdown("rescue_variant", "S Rank Route", listOf("1", "2"), "1")
    private val routeColor = color("rescue_color", "Route Color", 0xFFFFFF55.toInt())

    private val reputation = ReputationTracker()
    private val routes = SkyHanniRepo.constant("RescueMissionWaypoints", RescueRoutes::parse)
    private val mission = RescueMission()
    private var route: ParkourRoute? = null
    private var updateDelay = 0

    init {
        listen<ChatMessageEvent>(GsmMod.events) { event -> if (!event.actionbar) onChat(event.plain) }
        listen<TabListUpdateEvent>(GsmMod.events) { reputation.updateTab(it.lines) }
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<WorldRenderEvent>(GsmMod.events) { event -> route?.render(event, LOOK_AHEAD, ARGB.opaque(routeColor.value)) }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.island == SkyBlockIsland.CRIMSON_ISLE) reputation.updateTab(GsmMod.skyBlock.tabLines)
    }

    override fun onDisable() = clear()

    private fun clear() {
        reputation.reset()
        mission.reset()
        route = null
        updateDelay = 0
    }

    private fun onChat(message: String) {
        when (mission.onChat(message)) {
            RescueMission.Event.START -> startRoute()
            RescueMission.Event.CAUGHT -> route?.reset()
            RescueMission.Event.STOP -> route = null
            null -> Unit
        }
    }

    private fun startRoute() {
        val faction = reputation.faction
        val key = mission.routeKey(sRankVariant.value)
        val points = if (faction != null && key != null) routes.value?.route(faction, key) else null
        if (points == null) {
            ClientFeedback.sendClientMessage("rescue tier unknown, check the town board quest first")
            return
        }
        route = ParkourRoute(points, DETECTION_RANGE, inOrder = false)
    }

    private fun onTick(event: ClientTickEvent) {
        if (event.client.level == null) return
        val player = event.client.player ?: return
        if (updateDelay-- > 0) return
        updateDelay = UPDATE_INTERVAL - 1
        val screen = event.client.gui.screen()
        if (screen is AbstractContainerScreen<*>) {
            mission.readMenu(screen.title.string, screen.chestSlots().getOrNull(TIER_SLOT)?.item?.hoverName?.string)
        }
        val current = route ?: return
        current.update(player.x, player.y, player.z)
        if (current.finished) route = null
    }
}
