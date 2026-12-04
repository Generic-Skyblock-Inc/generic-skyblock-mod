package dev.gsm.features.crimson

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.crimson.CrimsonIsleParser.ChatNotice
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.sounds.SoundEvents

@GsmFeature
internal object VanquisherAlert : Feature(
    "vanquisher_alert", "Vanquisher Alert", "spawn alert, waypoint and party coords", Category.CRIMSON,
    islands = setOf(SkyBlockIsland.CRIMSON_ISLE), defaultEnabled = true,
) {
    private const val VANQUISHER_LIFETIME_MS = 60_000L

    private val waypoint = toggle("vanquisher_waypoint", "Vanquisher Waypoint", true)
    private val shareVanquisherCoords = toggle("share_vanquisher_coords", "Share Coords in Party Chat", default = false)

    val active: Boolean
        get() = enabled && GsmMod.skyBlock.island == SkyBlockIsland.CRIMSON_ISLE

    private val parser = CrimsonIsleParser()
    private data class VanquisherMarker(val position: BlockPos, val expiresAtMs: Long)

    @Volatile
    private var vanquisherMarker: VanquisherMarker? = null

    init {
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<WorldRenderEvent>(GsmMod.events, handler = ::renderVanquisher)
        GsmMod.events.subscribe<WorldChangeEvent> { vanquisherMarker = null }
        GsmMod.events.subscribe<ServerDisconnectEvent> { vanquisherMarker = null }
    }

    override fun onDisable() {
        vanquisherMarker = null
    }

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar) return
        val now = nowMs()
        if (parser.observeChat(event.plain, now) != ChatNotice.Vanquisher) return
        val position = Minecraft.getInstance().player?.blockPosition()
        PopupManager.banner(
            "Vanquisher", "Spawning nearby", HudText.WARN,
            sound = SoundEvents.PLAYER_LEVELUP,
            tag = "crimson_isle:vanquisher",
        )
        if (waypoint.value && position != null) {
            vanquisherMarker = VanquisherMarker(position, now + VANQUISHER_LIFETIME_MS)
        }
        if (shareVanquisherCoords.value && position != null) {
            ClientFeedback.sendPartyChat(ClientFeedback.formatCoords(position.x, position.y, position.z, "Vanquisher!"))
        }
    }

    private fun renderVanquisher(event: WorldRenderEvent) {
        if (!waypoint.value) return
        val marker = vanquisherMarker ?: return
        if (nowMs() >= marker.expiresAtMs) return
        val pos = marker.position
        val labelHeight = 1.5
        val labelScaleOrigin = WorldRenderUtil.cameraPos(event.context).add(0.0, labelHeight, 0.0)
        WorldRenderUtil.drawGizmos(event.context) {
            WorldRenderUtil.emitBlockBox(this, pos.x, pos.y, pos.z, HudText.RED)
            WorldRenderUtil.emitDistanceText(
                this, labelScaleOrigin, pos.x + 0.5, pos.y + 0.5 + labelHeight, pos.z + 0.5, "Vanquisher", HudText.RED,
            )
        }
    }
}
