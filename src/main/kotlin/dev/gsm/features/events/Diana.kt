package dev.gsm.features.events

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.interpolatedBox
import net.minecraft.client.Minecraft
import net.minecraft.client.player.RemotePlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.util.ARGB
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand

internal object Diana : Feature(
    "diana", "Diana Ritual", "tracks griffin burrows and alerts for inquisitors", Category.EVENTS,
    islands = setOf(SkyBlockIsland.HUB), defaultEnabled = true,
) {
    private val dianaHud = group("Display") {
        hud("diana_hud", "Diana chain", HudBounds(x = 10f, y = 112f),
            listOf("Chain: 2/4", "Burrows: 12", "Inquisitors: 1", "Griffin feathers: 3", "Burrow drops: 5"))
    }
    private val highlightInquisitor = group("Display") { toggle("highlight_inquisitor", "Highlight Inquisitors", true) }
    private val inquisitorColor = group("Display") { color("inquisitor_color", "Inquisitor color", 0xFFFF6060.toInt()) }
    private val inquisitorAlert = group("Alerts") { toggle("inquisitor_alert", "Inquisitor popup", true) }
    private val shareInquisitorCoords = group("Party Chat") {
        toggle("share_inquisitor_coords", "Share Inquisitor coordinates", default = false)
            .describedAs("sends your coordinates in party chat")
    }

    private var session = DianaLogic.Session()
    private val inquisitorScan = DianaLogic.InquisitorScan()
    @Volatile
    private var nearbyInquisitors = emptyList<LivingEntity>()

    init {
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<ClientTickEvent>(GsmMod.events, handler = ::findInquisitors)
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clearWorld() }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            clearWorld()
            session = DianaLogic.Session()
        }
        HudManager.registerTextHud(this, dianaHud, ::hudLines)
    }

    override fun onDisable() = clearWorld()

    private fun clearWorld() {
        session = session.copy(chain = null)
        inquisitorScan.reset()
        nearbyInquisitors = emptyList()
    }

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar) return
        val message = DianaLogic.parse(event.plain) ?: return
        session = session.record(message)
        if (message !is DianaLogic.Message.Spawn || message.creature != DianaLogic.Creature.MINOS_INQUISITOR) return
        if (inquisitorAlert.value) {
            PopupManager.banner(
                "MINOS INQUISITOR!",
                accentColor = inquisitorColor.value,
                sound = SoundEvents.EXPERIENCE_ORB_PICKUP,
            )
        }
        if (shareInquisitorCoords.value) {
            val position = Minecraft.getInstance().player?.blockPosition() ?: return
            ClientFeedback.sendPartyChat(ClientFeedback.formatCoords(position.x, position.y, position.z, "Inquisitor!"))
        }
    }

    private fun hudLines(): List<String> {
        val current = session
        if (current == DianaLogic.Session()) return emptyList()
        val chain = current.chain?.let { "${it.current}/${it.total}" } ?: "—"
        return listOf(
            "Chain: $chain",
            "Burrows: ${current.burrows}",
            "Inquisitors: ${current.inquisitors}",
            "Griffin feathers: ${current.feathers}",
            "Burrow drops: ${current.drops}",
        )
    }

    private fun findInquisitors(event: ClientTickEvent) {
        val player = event.client.player
        val level = event.client.level
        if (!highlightInquisitor.value || player == null || level == null) {
            inquisitorScan.reset()
            nearbyInquisitors = emptyList()
            return
        }
        if (!inquisitorScan.shouldScan()) return
        nearbyInquisitors = level.getEntitiesOfClass(LivingEntity::class.java, player.boundingBox.inflate(HIGHLIGHT_RANGE)) { entity ->
            if (entity is ArmorStand || !entity.isAlive || entity.distanceToSqr(player) > HIGHLIGHT_RANGE * HIGHLIGHT_RANGE) {
                return@getEntitiesOfClass false
            }
            val name = entity.customName?.string ?: (entity as? RemotePlayer)?.name?.string
            name != null && DianaLogic.isInquisitorName(name)
        }
    }

    private fun render(event: WorldRenderEvent) {
        val targets = nearbyInquisitors
        if (!highlightInquisitor.value || targets.isEmpty()) return
        val color = ARGB.opaque(inquisitorColor.value)
        val fill = ColorUtil.withAlpha(color, 0x24)
        WorldRenderUtil.drawGizmos(event.context, throughWalls = true) {
            for (entity in targets) {
                if (!entity.isAlive) continue
                WorldRenderUtil.emitBox(this, entity.interpolatedBox(event.tickDelta, inflate = 0.06), color, fill)
            }
        }
    }

    private const val HIGHLIGHT_RANGE = 48.0
}
