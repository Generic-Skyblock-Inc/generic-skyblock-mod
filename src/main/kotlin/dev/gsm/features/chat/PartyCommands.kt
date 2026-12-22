package dev.gsm.features.chat

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.features.chat.PartyCommandsParser.Action
import dev.gsm.features.chat.PartyCommandsParser.Kind
import dev.gsm.features.fishing.FishingTrackers
import dev.gsm.features.general.Shortcuts
import dev.gsm.features.hud.SystemInfoHud
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import java.util.Locale

@GsmFeature
internal object PartyCommands : Feature(
    "party_commands", "Party Commands", "answers !dt, !coords, !ping and !help in party chat", Category.CHAT,
) {
    private val prefix = text("prefix", "Prefix", "!")
    private val cooldownSec = slider("cooldown_sec", "Cooldown (seconds)", 1.5, 0.5..10.0)
    private val commands = group("Commands") {
        mapOf(
            Kind.DOWNTIME to toggle("downtime", "Downtime", true),
            Kind.COORDINATES to toggle("coordinates", "Coordinates", true),
            Kind.PING to toggle("ping", "Ping", true),
            Kind.FPS to toggle("fps", "FPS"),
            Kind.HELP to toggle("help", "Help", true),
            Kind.FISHING_STATS to toggle("fishing_stats", "Fishing Stats (!since, !streak, !sc, !drop)"),
            Kind.LEADER to toggle("leader_commands", "Leader Commands (!warp, !pt, !allinv, !f/m/t)", false),
        )
    }
    private val leaderCommands = commands.getValue(Kind.LEADER)
    private val cooldown = ChatCooldown()
    private val downtime = PartyCommandsParser.DowntimeRequests()

    internal var downtimeBlockedThisRun: Boolean = false
        private set

    internal fun blocksRequeue(): Boolean = downtimeBlockedThisRun || downtime.hasPending()

    init {
        GsmMod.events.subscribe<ServerDisconnectEvent> { reset() }
        GsmMod.events.subscribe<WorldChangeEvent> { downtimeBlockedThisRun = false }
        GsmMod.events.subscribe<ChatMessageEvent>(enabledCheck = { enabled }) { event ->
            if (event.actionbar || !GsmMod.skyBlock.onHypixel) return@subscribe
            downtime.updateParty(event.plain)
            if (!GsmMod.skyBlock.inSkyBlock) return@subscribe
            if (RunEndParser.isRunEnd(event.plain)) remindDowntime()

            val message = PartyCommandsParser.parse(event.plain) ?: return@subscribe
            val client = Minecraft.getInstance()
            val player = client.player ?: return@subscribe
            val request = PartyCommandsParser.request(message, prefix.value, player.gameProfile.name, leaderCommands.value) ?: return@subscribe
            if (commands.getValue(request.kind).value && cooldown.tryAcquire(nowMs(), (cooldownSec.value * 1_000).toLong())) {
                dispatch(request, client)
            }
        }
    }

    override fun onDisable() = reset()

    private fun dispatch(request: PartyCommandsParser.Request, client: Minecraft) {
        when (val action = request.action) {
            is Action.Downtime -> {
                val details = downtime.add(request.sender, action.reason)
                PopupManager.banner("Downtime requested", "by $details")
            }
            Action.Coordinates -> Shortcuts.sendCoordinates(client)
            Action.Ping -> GsmMod.ping.lastPingMs?.let { ClientFeedback.sendPartyChat("Ping: $it ms") }
            Action.Fps -> ClientFeedback.sendPartyChat("FPS: ${client.fps}")
            Action.Help -> {
                val enabled = commands.filterValues { it.value }.keys.joinToString(", ") { kind ->
                    kind.help.split(", ").joinToString(", ") { "${prefix.value}$it" }
                }
                ClientFeedback.sendPartyChat("[GSM] Commands: $enabled")
            }
            is Action.FishingStat -> FishingTrackers.partyStatReply(action.kind)?.let { ClientFeedback.sendPartyChat("[GSM] $it") }
            Action.Warp -> ClientFeedback.sendServerCommand("p warp")
            is Action.Transfer -> ClientFeedback.sendServerCommand("p transfer ${action.target}")
            Action.AllInvite -> ClientFeedback.sendServerCommand("p settings allinvite")
            is Action.JoinInstance -> ClientFeedback.sendServerCommand("joininstance ${action.instance}")
            Action.Tps -> SystemInfoHud.serverTps()?.let { ClientFeedback.sendPartyChat("TPS: ${String.format(Locale.ROOT, "%.1f", it)}") }
        }
    }

    private fun remindDowntime() {
        val reminder = downtime.takeReminder()
        if (reminder != null && commands.getValue(Kind.DOWNTIME).value) {
            downtimeBlockedThisRun = true
            ClientFeedback.sendPartyChat("[GSM] Downtime requested by $reminder")
        }
    }

    private fun reset() {
        cooldown.reset()
        downtime.clear()
        downtimeBlockedThisRun = false
    }
}
