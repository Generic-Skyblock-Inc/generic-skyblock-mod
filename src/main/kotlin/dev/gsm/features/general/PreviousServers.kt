package dev.gsm.features.general

import com.mojang.brigadier.builder.LiteralArgumentBuilder
import dev.gsm.GsmMod
import dev.gsm.command.GsmCommand
import dev.gsm.command.literal
import dev.gsm.core.event.ScoreboardUpdateEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.util.ClientFeedback
import dev.gsm.util.nowMs
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource

@GsmFeature
internal object PreviousServers : Feature(
    "previous_servers", "Previous Servers", "remembers lobbies you visited", Category.GENERAL, defaultEnabled = true,
) {
    private val warnRejoin = toggle("warn_rejoin", "Warn on Rejoin", true).describedAs("tells you when you join a lobby you were in")
    private val window = slider("warn_window", "Warn Window (min)", 30.0, 1.0..240.0, warnRejoin::value)
    private val history = ServerHistory()

    init {
        listen<ScoreboardUpdateEvent>(GsmMod.events) { event ->
            if (!GsmMod.skyBlock.onHypixel) return@listen
            val id = PreviousServersLogic.serverId(event.lines) ?: return@listen
            val now = nowMs()
            val previous = history.enter(id, now) ?: return@listen
            val away = now - previous.lastSeenAt
            if (warnRejoin.value && away <= window.value * 60_000) {
                ClientFeedback.sendClientMessage("already been in $id ${PreviousServersLogic.ago(away)} ago")
            }
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { history.leave(nowMs()) }
    }

    override fun onEnable() {
        if (!GsmMod.skyBlock.onHypixel) return
        PreviousServersLogic.serverId(GsmMod.skyBlock.scoreboardLines)?.let { history.enter(it, nowMs()) }
    }

    @GsmCommand
    fun command(): LiteralArgumentBuilder<FabricClientCommandSource> = literal("servers", "lists the lobbies you were in recently").executes { context ->
        val now = nowMs()
        val visits = history.recent(now)
        if (visits.isEmpty()) context.source.sendFeedback(ClientFeedback.chatMessage("no lobbies yet"))
        for (visit in visits) {
            val time = if (visit.id == history.current) "here now" else "${PreviousServersLogic.ago(now - visit.lastSeenAt)} ago"
            context.source.sendFeedback(ClientFeedback.chatMessage("${visit.id}, $time"))
        }
        visits.size
    }
}
