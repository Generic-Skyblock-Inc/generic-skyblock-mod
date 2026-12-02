package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ParticlePacketTap
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.util.ChatMessageFormat
import dev.gsm.util.ClientFeedback
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.item.Items
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.slf4j.LoggerFactory

@GsmFeature
internal object FishingSpots : Feature(
    "fishing_spots", "Fishing Spots", "hotspot radar and wormhole finder", Category.FISHING,
    islands = setOf(
        SkyBlockIsland.HUB, SkyBlockIsland.SPIDERS_DEN, SkyBlockIsland.CRIMSON_ISLE, SkyBlockIsland.THE_PARK,
        SkyBlockIsland.TORRHUS_CANYON, SkyBlockIsland.BACKWATER_BAYOU, SkyBlockIsland.LOTUS_ATOLL,
    ),
) {
    private val hotspotFound = group("Hotspots") { toggle("hotspot_found", "found alert", true) }
    private val hotspotGone = group("Hotspots") { toggle("hotspot_gone", "gone alert", true) }
    private val hotspotWaypoint = group("Hotspots") { toggle("hotspot_waypoint", "waypoint", true) }
    private val wormholeFinder = group("Wormholes") {
        toggle("wormhole_finder", "wormhole finder", true).describedAs("marks wormholes on lotus atoll")
    }

    private val logger = LoggerFactory.getLogger("GSM Fishing Spots")
    private val particleTap = ParticlePacketTap(logger, "wormhole")
    private val hotspots = HotspotTracker()
    private val wormholes = WormholeClusters()
    private var shownWormholes = emptyList<Vec3>()
    private var ticks = 0

    init {
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun tick(client: Minecraft) {
        val level = client.level ?: return
        val player = client.player ?: return
        if (wormholeFinder.value && GsmMod.skyBlock.island == SkyBlockIsland.LOTUS_ATOLL) startParticleTap(client, level) else {
            particleTap.detach()
            wormholes.clear()
        }
        shownWormholes = wormholes.visible(nowMs())
        if (!hasRodInHotbar(player) || !hotspotFound.value && !hotspotGone.value && !hotspotWaypoint.value) {
            hotspots.clear()
            return
        }
        if (++ticks % SCAN_TICKS != 0) return
        val changes = hotspots.observe(scanHotspots(level, player), player.position()) { position ->
            val pos = BlockPos.containing(position)
            level.hasChunk(pos.x shr 4, pos.z shr 4)
        }
        for (change in changes) announce(change)
    }

    private fun scanHotspots(level: ClientLevel, player: LocalPlayer): List<HotspotTracker.Sighting> {
        val stands = level.getEntitiesOfClass(ArmorStand::class.java,
            AABB.ofSize(player.position(), SCAN_SIZE, SCAN_SIZE, SCAN_SIZE)) { it.isAlive && it.hasCustomName() }
        return stands.filter { FishingSpotsLogic.isHotspotName(it.customName?.string.orEmpty()) }.map { hotspot ->
            val perk = stands.firstOrNull { FishingSpotsLogic.isPerkFor(hotspot.position(), it.position()) }
            HotspotTracker.Sighting(hotspot.id, hotspot.position(),
                perk?.customName?.string?.let(FishingSpotsLogic::buff), player.hasLineOfSight(hotspot))
        }
    }

    private fun announce(change: HotspotTracker.Change) {
        val hotspot = change.hotspot
        val block = hotspot.position
        val pos = BlockPos.containing(block)
        when (change) {
            is HotspotTracker.Change.Found -> if (hotspotFound.value) {
                ClientFeedback.sendTitle("hotspot", hotspot.buff.stat)
                ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
                ClientFeedback.prefillChat(
                    "hotspot: ${hotspot.buff.toString().lowercase()} at ${ChatMessageFormat.coords(pos.x, pos.y, pos.z)}, click to share",
                    "/pc ${ClientFeedback.formatCoords(pos.x, pos.y, pos.z, "(${hotspot.buff} Hotspot)")}",
                )
            }
            is HotspotTracker.Change.Gone -> if (hotspotGone.value) {
                ClientFeedback.sendTitle("hotspot gone", stay = 20)
                ClientFeedback.sendClientMessage("hotspot gone: ${hotspot.buff.toString().lowercase()}")
            }
        }
    }

    private fun render(event: WorldRenderEvent) {
        val shownHotspots = if (hotspotWaypoint.value) hotspots.hotspots else emptyList()
        if (shownHotspots.isEmpty() && shownWormholes.isEmpty()) return
        val camera = WorldRenderUtil.cameraPos(event.context)
        WorldRenderUtil.drawGizmos(event.context) {
            for (hotspot in shownHotspots) {
                val center = hotspot.position
                WorldRenderUtil.emitBox(this, AABB(center.x - 0.5, center.y - 1.0, center.z - 0.5,
                    center.x + 0.5, center.y, center.z + 0.5), HOTSPOT_COLOR)
                WorldRenderUtil.emitDistanceText(this, camera, center.x, center.y + 1.0, center.z,
                    "hotspot: ${hotspot.buff}", HOTSPOT_COLOR, maxDistanceSq = LABEL_RANGE * LABEL_RANGE)
            }
            for (center in shownWormholes) {
                WorldRenderUtil.emitBox(this, AABB.ofSize(center, 1.0, 1.0, 1.0), WORMHOLE_COLOR)
                WorldRenderUtil.emitDistanceText(this, camera, center.x, center.y + 1.0, center.z,
                    "wormhole", WORMHOLE_COLOR, maxDistanceSq = LABEL_RANGE * LABEL_RANGE)
            }
        }
    }

    private fun hasRodInHotbar(player: LocalPlayer): Boolean =
        (0 until HOTBAR_SIZE).any { player.inventory.getItem(it).`is`(Items.FISHING_ROD) }

    private fun startParticleTap(client: Minecraft, level: ClientLevel) {
        particleTap.attach(client) { packet, isCurrent ->
            //? if >=26.3 {
            /*val speed = packet.xMaxSpeed
            *///?} else {
            val speed = packet.maxSpeed
            //?}
            if (packet.particle.type == ParticleTypes.PORTAL && FishingSpotsLogic.isWormholeParticle(packet.count, speed)) {
                val position = Vec3(packet.x, packet.y, packet.z)
                client.execute { if (client.level === level && isCurrent()) wormholes.particle(position, nowMs()) }
            }
        }
    }

    private fun clear() {
        particleTap.detach()
        hotspots.clear()
        wormholes.clear()
        shownWormholes = emptyList()
        ticks = 0
    }

    private const val SCAN_TICKS = 10
    private const val SCAN_SIZE = 96.0
    private const val HOTBAR_SIZE = 9
    private const val LABEL_RANGE = 128.0
    private const val HOTSPOT_COLOR = 0xFFFF55FF.toInt()
    private const val WORMHOLE_COLOR = 0xFFAA00AA.toInt()
}
