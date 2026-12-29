package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.GsmEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.util.nowMs

private const val DOUBLE_HOOK_WINDOW_MS = 100L

internal data class FishingCatch(val creature: String, val quantity: Int, val rare: Boolean, val time: Long) : GsmEvent {
    companion object {
        fun register() {
            val sequence = FishingCatchSequence()
            GsmMod.events.subscribe<WorldChangeEvent> { sequence.clear() }
            GsmMod.events.subscribe<ServerDisconnectEvent> { sequence.clear() }
            GsmMod.events.subscribe<ChatMessageEvent>(islandScope = emptySet()) {
                if (!it.actionbar) sequence.chat(it.plain, nowMs())?.let(GsmMod.events::post)
            }
        }
    }
}

internal class FishingCatchSequence {
    private var pendingDoubleHook: Long? = null

    fun chat(line: String, now: Long): FishingCatch? {
        val creature = FishingParsers.caughtCreature(line)
        val hook = FishingParsers.doubleHook(line)
        if (creature == null) {
            if (hook) pendingDoubleHook = now
            else if (FishingParsers.isTreasureCatch(line) || FishingParsers.isVanquisher(line)) clear()
            return null
        }
        val doubled = FishingParsers.canBeDoubleHooked(creature) &&
            (hook || pendingDoubleHook?.let { now - it in 0..DOUBLE_HOOK_WINDOW_MS } == true)
        clear()
        return FishingCatch(creature, if (doubled) 2 else 1, FishingParsers.isRare(creature), now)
    }

    fun clear() {
        pendingDoubleHook = null
    }
}
