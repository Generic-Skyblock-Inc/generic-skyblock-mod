package dev.gsm.features.mining

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.SkyHanniRepo
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.rift.ParkourRoute
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen

@GsmFeature
internal object DeepCavernsGuide : Feature(
    "deep_caverns_guide", "Deep Caverns Guide", "path down to the obsidian sanctuary",
    Category.MINING, setOf(SkyBlockIsland.DEEP_CAVERNS),
) {
    private val autoStart = toggle("auto_start", "Start when lifts are locked", true)
    private val lookAhead = slider("look_ahead", "Look ahead", 3.0, 1.0..10.0)

    private val routeFile = SkyHanniRepo.constant("DeepCavernsParkour", DeepCavernsLogic::parseRoute)

    @Volatile
    private var route: ParkourRoute? = null
    private var checkedScreen: AbstractContainerScreen<*>? = null

    init {
        action("start", "Start guide") { startGuide() }
        action("stop", "Stop guide") { stopGuide() }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar && autoStart.value && GsmMod.skyBlock.area == DeepCavernsLogic.START_AREA &&
                DeepCavernsLogic.isLiftLocked(event.plain)
            ) {
                startGuide()
            }
        }
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::checkLiftMenu)
        listen<ClientTickEvent>(GsmMod.events) { event ->
            val player = event.client.player ?: return@listen
            val current = route ?: return@listen
            current.update(player.x, player.y, player.z)
            if (current.finished) {
                route = null
                ClientFeedback.sendClientMessage("deep caverns guide: you made it")
            }
        }
        listen<WorldRenderEvent>(GsmMod.events) { event -> route?.render(event, lookAhead.value.toInt(), HudText.AQUA) }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun checkLiftMenu(event: ContainerRenderEvent) {
        if (!autoStart.value || route != null || checkedScreen === event.screen) return
        if (event.screen.title.string.trim() != DeepCavernsLogic.LIFT_MENU || GsmMod.skyBlock.area != DeepCavernsLogic.START_AREA) return
        val lastLift = event.screen.menu.slots.getOrNull(DeepCavernsLogic.LAST_LIFT_SLOT)?.item ?: return
        if (lastLift.isEmpty) return
        checkedScreen = event.screen
        if (DeepCavernsLogic.needsGuide(lastLift.hoverName.string)) startGuide()
    }

    private fun startGuide() {
        if (route != null) return
        if (GsmMod.skyBlock.island != SkyBlockIsland.DEEP_CAVERNS) {
            ClientFeedback.sendClientMessage("deep caverns guide: go to the deep caverns first")
            return
        }
        val points = routeFile.value ?: run {
            ClientFeedback.sendClientMessage("deep caverns guide: route not downloaded yet, try again soon")
            return
        }
        route = ParkourRoute(points, DeepCavernsLogic.DETECTION_RANGE, inOrder = true)
        ClientFeedback.sendClientMessage("deep caverns guide: follow the boxes down")
    }

    private fun stopGuide() {
        route = null
    }

    private fun clear() {
        route = null
        checkedScreen = null
    }
}
