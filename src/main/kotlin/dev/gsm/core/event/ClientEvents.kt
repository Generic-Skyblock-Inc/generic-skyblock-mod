package dev.gsm.core.event

import dev.gsm.core.hypixel.HypixelLocation
import dev.gsm.core.hypixel.HypixelModApi
import dev.gsm.core.hypixel.HypixelServer
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockState
import dev.gsm.mixin.PlayerTabOverlayAccess
import dev.gsm.util.ClientFeedback
import dev.gsm.util.LegacyText
import dev.gsm.util.cleanText
import dev.gsm.util.stripFormatting
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.resources.ResourceKey
import net.minecraft.world.level.Level
import net.minecraft.world.scores.DisplaySlot
import net.minecraft.world.scores.PlayerScoreEntry
import net.minecraft.world.scores.PlayerTeam

internal class ClientEvents(private val events: EventBus, private val skyBlock: SkyBlockState) {
    private var previousLevel: ClientLevel? = null
    private var previousDimension: ResourceKey<Level>? = null
    private var worldInSkyBlock: Boolean? = null
    private var worldIsland: SkyBlockIsland? = null
    private var worldServer: String? = null
    private var ticksUntilRead = 0
    private var hypixelLocationPending = false
    private var previousSidebar = ScoreboardUpdateEvent("", emptyList())
    private var previousObjectiveName: String? = null
    private var previousTab = TabListUpdateEvent(emptyList())
    private var windowFocused: Boolean? = null
    private val sidebarOrder = compareByDescending(PlayerScoreEntry::value).thenBy(String.CASE_INSENSITIVE_ORDER, PlayerScoreEntry::owner)

    fun register() {
        HypixelModApi.register(::onHypixelLocation)
        ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register { client, level -> changeLevel(client, level) }
        ClientPlayConnectionEvents.JOIN.register { _, _, client ->
            val hypixel = onHypixel(client)
            if (skyBlock.onHypixel != hypixel) reset(hypixel)
        }
        ClientPlayConnectionEvents.DISCONNECT.register { _, client ->
            changeLevel(client, null)
            ClientFeedback.resetHeldChat()
            events.post(ServerDisconnectEvent)
        }
        ClientTickEvents.END_CLIENT_TICK.register { client ->
            ClientFeedback.tickHeldChat()
            val focused = client.isWindowActive
            if (windowFocused != focused) {
                val hadPrevious = windowFocused != null
                windowFocused = focused
                if (hadPrevious && events.hasSubscribers<WindowFocusEvent>()) events.post(WindowFocusEvent(focused))
            }
            changeLevel(client, client.level)
            if (skyBlock.onHypixel && client.player != null && ticksUntilRead-- <= 0) {
                readText(client)
                ticksUntilRead = 4
            }
            if (skyBlock.inSkyBlock) skyBlock.expireActionbarStats()
            if (client.isLocalServer && !client.isPaused && client.level != null && events.hasSubscribers<ServerTickEvent>()) {
                events.post(ServerTickEvent)
            }
            if (events.hasSubscribers<ClientTickEvent>()) events.post(ClientTickEvent(client))
        }
        registerChat()

        HudElementRegistry.attachElementBefore(
            VanillaHudElements.SUBTITLES, Identifier.fromNamespaceAndPath("gsm", "hud"),
        ) { graphics, delta ->
            if (events.hasSubscribers<HudRenderEvent>()) events.post(HudRenderEvent(graphics, delta.getGameTimeDeltaPartialTick(false)))
        }
        ItemTooltipCallback.EVENT.register { stack, context, flags, lines ->
            if (!Minecraft.getInstance().isSameThread) return@register
            if (events.hasSubscribers<TooltipEvent>()) events.post(TooltipEvent(stack, context, flags, lines))
        }
        LevelRenderEvents.BEFORE_BLOCK_OUTLINE.register { _, outline ->
            if (!events.hasSubscribers<BlockOutlineEvent>()) return@register true
            val delta = Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(false)
            val event = BlockOutlineEvent(outline.pos(), outline.shape(), delta)
            events.post(event)
            !event.hidden
        }
        LevelRenderEvents.BEFORE_GIZMOS.register { context ->
            if (events.hasSubscribers<WorldRenderEvent>()) {
                val delta = Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(false)
                events.post(WorldRenderEvent(context, delta))
            }
        }
        ClientLifecycleEvents.CLIENT_STARTED.register { client ->
            client.soundManager.addListener { sound, soundEvent, range ->
                if (events.hasSubscribers<SoundEvent>()) {
                    client.execute { events.post(SoundEvent(sound, soundEvent, range)) }
                }
            }
        }
    }

    internal fun registerChat() {
        ClientReceiveMessageEvents.ALLOW_GAME.register(::allowChat)
        ClientReceiveMessageEvents.ALLOW_CHAT.register { message, _, _, _, _ -> allowChat(message, false) }
        ClientReceiveMessageEvents.GAME.register(::publishChat)
        ClientReceiveMessageEvents.GAME_CANCELED.register(::publishChat)
        ClientReceiveMessageEvents.CHAT.register { message, _, _, _, _ -> publishChat(message, false) }
        ClientReceiveMessageEvents.CHAT_CANCELED.register { message, _, _, _, _ -> publishChat(message, false) }
    }

    private fun changeLevel(client: Minecraft, level: ClientLevel?) {
        val previous = previousLevel
        val dimension = level?.dimension()
        if (previous === level && previousDimension == dimension) {
            if (level == null && skyBlock.onHypixel) reset(hypixel = false)
            return
        }
        val pendingLocation = if (level != null && hypixelLocationPending) skyBlock.hypixelLocation else null
        previousLevel = level
        previousDimension = dimension
        reset(level != null && (onHypixel(client) || pendingLocation != null))
        if (pendingLocation != null) onHypixelLocation(pendingLocation)
        events.post(WorldChangeEvent(previous, level))
    }

    private fun onHypixel(client: Minecraft): Boolean =
        HypixelServer.matches(client.currentServer?.ip, client.connection?.serverBrand())

    private fun onHypixelLocation(location: HypixelLocation) {
        skyBlock.onHypixelLocation(location)
        hypixelLocationPending = true
        ticksUntilRead = 0
    }

    private fun reset(hypixel: Boolean) {
        skyBlock.reset(hypixel)
        worldInSkyBlock = null
        worldIsland = null
        worldServer = null
        previousSidebar = ScoreboardUpdateEvent("", emptyList())
        previousObjectiveName = null
        previousTab = TabListUpdateEvent(emptyList())
        ticksUntilRead = 0
        hypixelLocationPending = false
    }

    private fun allowChat(message: Component, actionbar: Boolean): Boolean {
        if (!actionbar) ClientFeedback.chatLineArriving()
        if (actionbar || !skyBlock.inSkyBlock || !events.hasSubscribers<ChatReceiveCheck>()) return true
        val check = ChatReceiveCheck(ChatMessageEvent(message.string, message, actionbar))
        events.post(check)
        return !check.hidden
    }

    private fun publishChat(message: Component, actionbar: Boolean) {
        if (!actionbar) ClientFeedback.chatLineReceived(stripFormatting(message.string))
        if (!skyBlock.inSkyBlock && !events.hasSubscribers<ChatMessageEvent>()) return
        val event = ChatMessageEvent(message.string, message, actionbar)
        skyBlock.onChat(event)
        events.post(event)
    }

    private fun readText(client: Minecraft) {
        val level = client.level ?: return
        val player = client.player ?: return
        val scoreboard = level.scoreboard
        val color = scoreboard.getPlayersTeam(player.scoreboardName)?.color?.orElse(null)
        val objective = color?.let { scoreboard.getDisplayObjective(it.displaySlot()) }
            ?: scoreboard.getDisplayObjective(DisplaySlot.SIDEBAR)
        val sidebar = if (objective == null) ScoreboardUpdateEvent("", emptyList()) else {
            val lines = scoreboard.listPlayerScores(objective).asSequence()
                .filterNot { it.isHidden }
                .sortedWith(sidebarOrder)
                .take(15)
                .map { PlayerTeam.formatNameForTeam(scoreboard.getPlayersTeam(it.owner()), it.ownerName()) }
                .toList()
            ScoreboardUpdateEvent(objective.displayName.string, lines.map { it.string }, lines.map(::styledText))
        }

        val overlay = client.gui.hud.tabList
        val access = overlay as PlayerTabOverlayAccess
        val tabRows = buildList<Component> {
            access.`gsm$getHeader`()?.let(::add)
            for (info in access.`gsm$getOrderedPlayers`()) add(overlay.getNameForDisplay(info))
            access.`gsm$getFooter`()?.let(::add)
        }
        val tab = TabListUpdateEvent(tabRows.flatMap { it.string.lines() }, tabRows.flatMap { styledText(it).lines() })

        updateText(sidebar, tab, objective?.name)
    }

    private fun styledText(text: Component): String =
        LegacyText.of(text, resetUncolored = true, bold = true, emptySegments = false)

    internal fun updateText(sidebar: ScoreboardUpdateEvent, tab: TabListUpdateEvent, objectiveName: String? = null) {
        val sidebarChanged = sidebar != previousSidebar || objectiveName != previousObjectiveName
        val tabChanged = tab != previousTab
        if (!sidebarChanged && !tabChanged && !hypixelLocationPending) return
        hypixelLocationPending = false

        val wasInSkyBlock = skyBlock.inSkyBlock
        val previousIsland = skyBlock.island
        skyBlock.onText(sidebar, tab, objectiveName)
        previousSidebar = sidebar
        previousObjectiveName = objectiveName
        previousTab = tab

        val worldChanged = skyBlock.onHypixel && updateHypixelWorld(sidebar, tab)
        val enteredIsland = skyBlock.inSkyBlock && (!wasInSkyBlock ||
            (skyBlock.island != SkyBlockIsland.UNKNOWN && skyBlock.island != previousIsland))
        val publishSidebar = sidebarChanged || (worldChanged && sidebar.title.isNotBlank())
        val publishTab = tabChanged || ((enteredIsland || worldChanged) && tab.lines.isNotEmpty())
        if (worldChanged) events.post(WorldChangeEvent(previousLevel, previousLevel))
        events.post(SkyBlockTextUpdateEvent(publishSidebar, publishTab))
        if (publishSidebar) events.post(sidebar)
        if (publishTab) events.post(tab)
    }

    private fun updateHypixelWorld(sidebar: ScoreboardUpdateEvent, tab: TabListUpdateEvent): Boolean {
        val inSkyBlock = skyBlock.inSkyBlock
        if (!inSkyBlock && sidebar.title.isBlank()) return false
        val island = skyBlock.island.takeUnless { it == SkyBlockIsland.UNKNOWN }
        val server = skyBlock.hypixelLocation?.serverName?.takeIf(String::isNotBlank)
            ?: sidebar.lines.firstNotNullOfOrNull { sidebarServer.find(cleanText(it))?.groupValues?.get(1) }
            ?: tab.lines.firstNotNullOfOrNull { tabServer.matchEntire(cleanText(it))?.groupValues?.get(1) }
        val modeChanged = worldInSkyBlock != null && inSkyBlock != worldInSkyBlock
        val islandChanged = island != null && worldIsland != null && island != worldIsland
        val serverChanged = server != null && worldServer != null && !server.equals(worldServer, ignoreCase = true)

        worldInSkyBlock = inSkyBlock
        if (inSkyBlock == false) worldIsland = null
        if (island != null) worldIsland = island
        if (server != null) worldServer = server
        return modeChanged || islandChanged || serverChanged
    }

    private companion object {
        val sidebarServer = Regex("""^\d{2}/\d{2}/\d{2}\s+([A-Za-z]+\d+[A-Za-z]*)\b""")
        val tabServer = Regex("""Server:\s*([A-Za-z]+\d+[A-Za-z]*)""", RegexOption.IGNORE_CASE)
    }
}
