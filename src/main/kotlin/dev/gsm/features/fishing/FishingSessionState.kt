package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.item.Items

internal object FishingSessionState {
    private const val DEFAULT_WINDOW_MS = 180_000L
    private var lastFishedAt: Long? = null
    private var initialized = false

    fun ensureSubscribed() {
        if (initialized) return
        initialized = true
        GsmMod.events.subscribe<ClientTickEvent> { event ->
            val player = event.client.player ?: return@subscribe
            if (OwnBobber.inLiquid(player.fishing)) markActive(nowMs())
        }
        GsmMod.events.subscribe<FishingCatch> { markActive(it.time) }
        GsmMod.events.subscribe<WorldChangeEvent> { lastFishedAt = null }
        GsmMod.events.subscribe<ServerDisconnectEvent> { lastFishedAt = null }
    }

    fun markActive(now: Long = nowMs()) {
        lastFishedAt = now
    }

    fun isFishing(now: Long = nowMs(), windowMs: Long = DEFAULT_WINDOW_MS): Boolean {
        ensureSubscribed()
        val player = Minecraft.getInstance().player
        if (player != null && (player.fishing != null || isHoldingRod(player))) return true
        val recent = lastFishedAt ?: return false
        return now - recent in 0..windowMs
    }

    fun isHoldingRod(player: LocalPlayer): Boolean =
        player.mainHandItem.`is`(Items.FISHING_ROD) || player.offhandItem.`is`(Items.FISHING_ROD)
}
