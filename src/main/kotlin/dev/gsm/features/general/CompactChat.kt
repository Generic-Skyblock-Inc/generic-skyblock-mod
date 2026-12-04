package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatReceiveCheck
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.util.nowMs

@GsmFeature
internal object CompactChat : Feature(
    "compact_chat", "Compact Chat", "hides or stacks repeated messages", Category.CHAT,
) {
    private val stackRepeats = toggle("stack_duplicates", "Stack Repeats with a Count")
    private val duplicates = ChatDuplicateFilter()

    val stacksDuplicates: Boolean
        get() = enabled && stackRepeats.value

    init {
        GsmMod.events.subscribe<WorldChangeEvent> { duplicates.reset() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { duplicates.reset() }
        listen<ChatReceiveCheck>(GsmMod.events) { event ->
            if (event.message.actionbar) return@listen
            if (stackRepeats.value) {
                duplicates.reset()
            } else if (duplicates.shouldHide(event.message.plain, nowMs())) {
                event.hide()
            }
        }
    }

    override fun onDisable() = duplicates.reset()
}

internal class ChatDuplicateFilter {
    private var previousLine: String? = null
    private var previousAt = 0L
    private var visibleCopies = 0

    fun shouldHide(line: String, now: Long): Boolean {
        if (line != previousLine || now - previousAt > 2_000) visibleCopies = 0
        previousLine = line
        previousAt = now
        if (visibleCopies >= 2) return true
        visibleCopies++
        return false
    }

    fun reset() {
        previousLine = null
        visibleCopies = 0
    }
}
