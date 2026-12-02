package dev.gsm.features.crimson

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ScoreboardUpdateEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.crimson.KuudraTracker.Phase
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import java.util.concurrent.CopyOnWriteArrayList

internal object KuudraRunState {
    val tracker = KuudraTracker()
    private val listeners = CopyOnWriteArrayList<(KuudraTracker.Update) -> Unit>()
    private val resetListeners = CopyOnWriteArrayList<() -> Unit>()
    private var registered = false

    fun register() {
        if (registered) return
        registered = true
        val kuudraScope = setOf(SkyBlockIsland.KUUDRA)
        GsmMod.events.subscribe<ChatMessageEvent>(islandScope = kuudraScope) { event ->
            tracker.observeBuildProgress(event.plain)
            if (event.actionbar) return@subscribe
            val player = Minecraft.getInstance().player?.gameProfile?.name
            val update = tracker.onChat(event.plain, nowMs(), player, KuudraTiers.fromArea(GsmMod.skyBlock.area)) ?: return@subscribe
            if (update.entered == Phase.COMPLETE) {
                KuudraTiers.fromArea(GsmMod.skyBlock.area)?.let(CrimsonDailies::kuudraComplete)
            }
            for (listener in listeners) listener(update)
        }
        GsmMod.events.subscribe<ScoreboardUpdateEvent>(islandScope = kuudraScope) { event ->
            event.lines.forEach(tracker::observeBuildProgress)
        }
        GsmMod.events.subscribe<WorldChangeEvent> { reset() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { reset() }
    }

    fun onUpdate(listener: (KuudraTracker.Update) -> Unit) {
        listeners += listener
    }

    fun onReset(listener: () -> Unit) {
        resetListeners += listener
    }

    private fun reset() {
        tracker.reset()
        for (listener in resetListeners) listener()
    }
}
