package dev.gsm.features.crimson

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.crimson.CrimsonIsleParser.ChatNotice
import dev.gsm.features.render.WaypointParser
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.GizmoDepth
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.boss.wither.WitherBoss
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3

@GsmFeature
internal object VanquisherAlert : Feature(
    "vanquisher_alert", "Vanquisher Alert", "spawn alert, waypoint and party coords", Category.CRIMSON,
    islands = setOf(SkyBlockIsland.CRIMSON_ISLE), defaultEnabled = true,
) {
    private const val VANQUISHER_LIFETIME_MS = 60_000L
    private const val ENTITY_SCAN_INTERVAL = 5
    private const val ENTITY_SCAN_RADIUS = 24.0
    private val vanquisherMention = Regex("""\bvanq(?:uisher)?\b""", RegexOption.IGNORE_CASE)
    private val netherStarDrop = Regex("""^RARE DROP!.*Nether Star""", RegexOption.IGNORE_CASE)
    private val playerPrefix = Regex("""^(?:Party > )?(?:(?:\[[^\]]+]|[^\w\s:\[]+) )*(\w{1,16}): """)

    private val waypoint = toggle("vanquisher_waypoint", "Vanquisher Waypoint", true)
    private val shareVanquisherCoords = toggle("share_vanquisher_coords", "Share Coords in Party Chat", default = false)

    private val parser = CrimsonIsleParser()
    private data class VanquisherMarker(val position: BlockPos, val expiresAtMs: Long, val sender: String? = null) {
        val label = sender?.let { "Vanquisher ($it)" } ?: "Vanquisher"
    }

    @Volatile
    private var vanquisherMarker: VanquisherMarker? = null
    private var trackedEntityId: Int? = null
    private var scanTicks = 0

    init {
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<WorldRenderEvent>(GsmMod.events, handler = ::renderVanquisher)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun clear() {
        vanquisherMarker = null
        trackedEntityId = null
        scanTicks = 0
    }

    internal fun sharedSender(line: String): String? = playerPrefix.find(line)?.groupValues?.get(1)

    internal fun clearsMarker(line: String, sender: String?): Boolean =
        netherStarDrop.containsMatchIn(line) ||
            (sender != null && line.substringAfter(": ", "").equals("Vanquisher dead!", ignoreCase = true) &&
                sender.equals(sharedSender(line), ignoreCase = true))

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar) return
        val now = nowMs()
        if (parser.observeChat(event.plain, now) == ChatNotice.Vanquisher) {
            val position = Minecraft.getInstance().player?.blockPosition()
            PopupManager.banner(
                "Vanquisher", "spawning nearby", HudText.WARN,
                sound = SoundEvents.PLAYER_LEVELUP,
                tag = "crimson_isle:vanquisher",
            )
            if (waypoint.value && position != null) {
                vanquisherMarker = VanquisherMarker(position, now + VANQUISHER_LIFETIME_MS)
                trackedEntityId = null
            }
            if (shareVanquisherCoords.value && position != null) {
                ClientFeedback.sendPartyChat(ClientFeedback.formatCoords(position.x, position.y, position.z, "Vanquisher!"))
            }
            return
        }
        val clean = stripFormatting(event.plain).trim()
        val marker = vanquisherMarker
        if (marker != null && clearsMarker(clean, marker.sender)) {
            clear()
            return
        }
        if (!waypoint.value || !vanquisherMention.containsMatchIn(clean)) return
        val shared = WaypointParser.parse(event.plain, now, VANQUISHER_LIFETIME_MS) ?: return
        val localPlayer = Minecraft.getInstance().player?.gameProfile?.name
        val sender = shared.sender ?: sharedSender(clean)?.takeUnless { it.equals("x", ignoreCase = true) }
        if (sender != null && sender.equals(localPlayer, ignoreCase = true)) return
        val sharedMarker = VanquisherMarker(
            BlockPos(shared.position.x, shared.position.y, shared.position.z),
            now + VANQUISHER_LIFETIME_MS,
            sender,
        )
        vanquisherMarker = sharedMarker
        trackedEntityId = null
        PopupManager.toast(sharedMarker.label, shared.position.toString(), HudText.WARN, sound = SoundEvents.EXPERIENCE_ORB_PICKUP, tag = "crimson_isle:vanquisher")
    }

    private fun onTick(event: ClientTickEvent) {
        val marker = vanquisherMarker ?: return
        if (nowMs() >= marker.expiresAtMs) {
            clear()
            return
        }
        if (++scanTicks % ENTITY_SCAN_INTERVAL != 0) return
        val level = event.client.level ?: return
        val existingId = trackedEntityId
        if (existingId != null) {
            val entity = level.getEntity(existingId)
            if (entity == null || !entity.isAlive || entity.isRemoved) clear()
            return
        }
        val center = Vec3(marker.position.x + 0.5, marker.position.y + 0.5, marker.position.z + 0.5)
        val area = AABB.ofSize(center, 2 * ENTITY_SCAN_RADIUS, 2 * ENTITY_SCAN_RADIUS, 2 * ENTITY_SCAN_RADIUS)
        val wither = level.getEntitiesOfClass(WitherBoss::class.java, area) { it.isAlive }
            .minByOrNull { it.distanceToSqr(center) }
        if (wither != null) trackedEntityId = wither.id
    }

    private fun renderVanquisher(event: WorldRenderEvent) {
        if (!waypoint.value) return
        val marker = vanquisherMarker ?: return
        if (nowMs() >= marker.expiresAtMs) return
        val pos = marker.position
        val labelHeight = 1.5
        val labelScaleOrigin = WorldRenderUtil.cameraPos(event.context).add(0.0, labelHeight, 0.0)
        WorldRenderUtil.drawGizmos(event.context, GizmoDepth.THROUGH_WALLS) {
            WorldRenderUtil.emitBlockBox(this, pos.x, pos.y, pos.z, HudText.RED)
            WorldRenderUtil.emitDistanceText(
                this, labelScaleOrigin, pos.x + 0.5, pos.y + 0.5 + labelHeight, pos.z + 0.5, marker.label, HudText.RED,
            )
        }
    }
}
