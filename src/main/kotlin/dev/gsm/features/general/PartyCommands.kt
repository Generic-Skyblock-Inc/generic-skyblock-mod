package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.command.ShortcutRegistry
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.features.general.PartyCommandsParser.Action
import dev.gsm.features.general.PartyCommandsParser.Kind
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft

internal object PartyCommands : Feature(
    "party_commands", "Party Commands", "runs commands like !warp from party chat", Category.CHAT,
) {
    private val prefix = text("prefix", "Prefix", "!")
    private val cooldownSec = slider("cooldown_sec", "Cooldown (seconds)", 1.5, 0.5..10.0)
    private val commands = group("Commands") {
        mapOf(
            Kind.WARP to toggle("warp", "Warp", true),
            Kind.TRANSFER to toggle("transfer", "Transfer", true),
            Kind.ALL_INVITE to toggle("all_invite", "All invite", true),
            Kind.INSTANCE to toggle("instance", "Join instance", true),
            Kind.DOWNTIME to toggle("downtime", "Downtime", true),
            Kind.COORDINATES to toggle("coordinates", "Coordinates", true),
            Kind.PING to toggle("ping", "Ping", true),
            Kind.KICK to toggle("kick", "Kick"),
            Kind.HELP to toggle("help", "Help", true),
        )
    }
    private val cooldown = ChatCooldown()
    private val downtime = PartyCommandsParser.DowntimeRequests()

    init {
        GsmMod.events.subscribe<ServerDisconnectEvent> { reset() }
        GsmMod.events.subscribe<ChatMessageEvent>(enabledCheck = { enabled }) { event ->
            if (event.actionbar || !GsmMod.skyBlock.onHypixel) return@subscribe
            downtime.updateParty(event.plain)
            if (!GsmMod.skyBlock.inSkyBlock) return@subscribe
            if (ChatUtilsParser.isRunEnd(event.plain)) remindDowntime()

            val message = PartyCommandsParser.parse(event.plain) ?: return@subscribe
            val client = Minecraft.getInstance()
            val player = client.player ?: return@subscribe
            val request = PartyCommandsParser.request(message, prefix.value, player.gameProfile.name) ?: return@subscribe
            if (commands.getValue(request.kind).value && cooldown.tryAcquire(nowMs(), (cooldownSec.value * 1_000).toLong())) {
                dispatch(request, client)
            }
        }
    }

    override fun onDisable() = reset()

    private fun dispatch(request: PartyCommandsParser.Request, client: Minecraft) {
        when (val action = request.action) {
            is Action.ServerCommand -> ClientFeedback.sendServerCommand(action.command)
            is Action.JoinInstance -> ShortcutRegistry.builtIns[action.alias]?.takeIf { it.group == ShortcutRegistry.Group.INSTANCE }
                ?.let { ClientFeedback.sendServerCommand(it.command) }
            is Action.Downtime -> {
                val details = downtime.add(request.sender, action.reason)
                PopupManager.banner("Downtime Requested", "by $details")
            }
            Action.Coordinates -> Shortcuts.sendCoordinates(client)
            Action.Ping -> client.player?.let { player -> client.connection?.getPlayerInfo(player.uuid)?.latency }
                ?.let { ClientFeedback.sendPartyChat("Ping: $it ms") }
            Action.Help -> {
                val enabled = commands.filterValues { it.value }.keys.joinToString(", ") { kind ->
                    kind.help.split(", ").joinToString(", ") { "${prefix.value}$it" }
                }
                ClientFeedback.sendPartyChat("[GSM] Commands: $enabled")
            }
        }
    }

    private fun remindDowntime() {
        val reminder = downtime.takeReminder()
        if (reminder != null && commands.getValue(Kind.DOWNTIME).value) {
            ClientFeedback.sendPartyChat("[GSM] Downtime requested by $reminder")
        }
    }

    private fun reset() {
        cooldown.reset()
        downtime.clear()
    }
}
