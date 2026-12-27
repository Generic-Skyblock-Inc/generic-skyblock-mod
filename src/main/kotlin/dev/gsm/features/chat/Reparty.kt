package dev.gsm.features.chat

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.util.ClientFeedback
import dev.gsm.util.LegacyText
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft

@GsmFeature
internal object Reparty : Feature(
    "reparty", "Reparty", "disbands and reinvites your party with /rp", Category.CHAT,
) {
    private val session = RepartySession()

    init {
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar || !session.isActive) return@listen
            apply(session.onChat(LegacyText.of(event.formatted, resetUncolored = true), nowMs()))
        }
        listen<ClientTickEvent>(GsmMod.events) {
            if (!session.isActive) return@listen
            apply(session.tick(nowMs()))
        }
        GsmMod.events.subscribe<WorldChangeEvent> { if (!GsmMod.skyBlock.inSkyBlock) session.reset() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { session.reset() }
    }

    override fun onDisable() = session.reset()

    fun run(): Int {
        if (!enabled || !GsmMod.skyBlock.inSkyBlock) return 0
        val playerName = Minecraft.getInstance().player?.gameProfile?.name.orEmpty()
        val outcome = session.start(playerName, nowMs())
        apply(outcome)
        return if (outcome.error == null) 1 else 0
    }

    private fun apply(outcome: RepartySession.Outcome) {
        outcome.commands.forEach(ClientFeedback::sendServerCommand)
        outcome.message?.let { ClientFeedback.sendClientMessage(it) }
        outcome.error?.let { ClientFeedback.sendClientError(it) }
    }
}
