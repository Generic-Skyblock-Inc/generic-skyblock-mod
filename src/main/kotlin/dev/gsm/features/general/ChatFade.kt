package dev.gsm.features.general

import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.util.nowMs
import net.minecraft.client.multiplayer.chat.GuiMessage

@GsmFeature
internal object ChatFade : Feature("chat_fade", "Chat Fade In", "new chat messages fade in smoothly", Category.CHAT) {
    private val durationMs = slider("duration_ms", "Fade Time (ms)", 200.0, 50.0..1000.0)
    private val clock = ChatFadeClock()

    override fun onDisable() = clock.clear()

    @JvmStatic
    fun onAdded(message: GuiMessage) {
        if (enabled) clock.added(message, nowMs(), durationMs.value.toLong())
    }

    @JvmStatic
    fun alpha(alpha: Float, message: GuiMessage): Float {
        if (!enabled) return alpha
        return alpha * clock.opacity(message, nowMs(), durationMs.value.toLong())
    }
}

internal class ChatFadeClock {
    private class Entry(val key: Any, val addedAt: Long)

    private val recent = ArrayDeque<Entry>()

    fun added(key: Any, now: Long, durationMs: Long) {
        dropExpired(now, durationMs)
        recent.addFirst(Entry(key, now))
    }

    fun opacity(key: Any, now: Long, durationMs: Long): Float {
        dropExpired(now, durationMs)
        val entry = recent.firstOrNull { it.key === key } ?: return FULL
        val progress = ((now - entry.addedAt).toFloat() / durationMs).coerceIn(0f, 1f)
        val remaining = 1f - progress
        return FULL - remaining * remaining * remaining
    }

    fun clear() = recent.clear()

    private fun dropExpired(now: Long, durationMs: Long) {
        while (recent.isNotEmpty() && now - recent.last().addedAt >= durationMs) recent.removeLast()
    }

    private companion object {
        const val FULL = 1f
    }
}
