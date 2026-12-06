package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.util.ClientFeedback
import java.text.NumberFormat
import java.util.Locale

@GsmFeature
internal object SackNotification : Feature(
    "sack_notification", "Sack Notification", "chat line when chosen items go into your sacks", Category.CHAT,
) {
    private val items = text("items", "Items (comma separated)", "Glossy Gemstone")

    init {
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
    }

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar || !SackParser.isSackMessage(event.plain)) return
        val wanted = SackValues.chosenNames(items.value)
        if (wanted.isEmpty()) return
        val line = SackNotificationLogic.message(SackParser.chatChanges(event.formatted), wanted) ?: return
        ClientFeedback.sendClientMessage(line)
    }
}

internal object SackNotificationLogic {
    private val amounts = NumberFormat.getIntegerInstance(Locale.US)

    fun message(changes: List<SackParser.Change>, wanted: List<String>): String? {
        val names = wanted.mapTo(HashSet(), String::lowercase)
        val gained = LinkedHashMap<String, Long>()
        for (change in changes) {
            if (change.delta <= 0 || change.name.lowercase() !in names) continue
            gained.merge(change.name, change.delta, Long::plus)
        }
        if (gained.isEmpty()) return null
        return "sacks: " + gained.entries.joinToString(", ") { (name, amount) -> "$name x${amounts.format(amount)}" }
    }
}
