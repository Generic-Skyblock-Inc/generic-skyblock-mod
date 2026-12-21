package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback

@GsmFeature
internal object CryptReminder : Feature(
    "crypt_reminder", "Crypt Reminder", "reminds when crypts are missing", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS),
) {
    private val cryptTrigger =
        dropdown("crypt_trigger", "Remind At", CryptTrigger.entries.map { it.label }, CryptTrigger.RUN_TIME.label)
    private val cryptDelay = slider(
        "crypt_delay", "Run Time (seconds)", 300.0, 30.0..900.0,
        visibleWhen = { cryptTrigger.value == CryptTrigger.RUN_TIME.label },
    )
    private val cryptMessage = text("crypt_message", "Reminder Text", DEFAULT_MESSAGE)
    private val cryptPartyChat = toggle("crypt_party_chat", "Send in Party Chat")

    private val crypts = CryptReminderState()
    private var run = -1

    init {
        listen<ClientTickEvent>(GsmMod.events) { onTick() }
        GsmMod.events.subscribe<WorldChangeEvent> { crypts.clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { crypts.clear() }
    }

    override fun onDisable() = crypts.clear()

    private fun onTick() {
        if (run != DungeonState.run) {
            run = DungeonState.run
            crypts.clear()
        }
        val progress = DungeonState.progress ?: return
        if (DungeonState.runFinished) return
        val trigger = CryptTrigger.fromLabel(cryptTrigger.value)
        if (!crypts.shouldRemind(trigger, cryptDelay.value.toInt(), progress)) return
        val message = CryptReminderState.format(cryptMessage.value.trim().ifEmpty { DEFAULT_MESSAGE }, progress.crypts)
        PopupManager.banner(message, "Crypts missing")
        if (cryptPartyChat.value) ClientFeedback.sendPartyChat(message)
    }

    private const val DEFAULT_MESSAGE = "{crypts}/5 crypts"
}
