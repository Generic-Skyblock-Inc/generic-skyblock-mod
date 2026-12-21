package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ItemUseEvent
import dev.gsm.core.event.ParticlePacketTap
import dev.gsm.core.event.ParticleSpawnCheck
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.util.ChatMessageFormat
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.GizmoDepth
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.nowMs
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.sounds.SoundEvents
import net.minecraft.util.ARGB
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.item.Items
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.slf4j.LoggerFactory
import kotlin.math.roundToInt

@GsmFeature
internal object FishingSpots : Feature(
    "fishing_spots", "Fishing Spots", "hotspot radar and wormhole finder", Category.FISHING,
    islands = setOf(
        SkyBlockIsland.HUB, SkyBlockIsland.SPIDERS_DEN, SkyBlockIsland.CRIMSON_ISLE, SkyBlockIsland.THE_PARK,
        SkyBlockIsland.TORRHUS_CANYON, SkyBlockIsland.BACKWATER_BAYOU, SkyBlockIsland.LOTUS_ATOLL, SkyBlockIsland.JERRYS_WORKSHOP,
    ),
) {
    private val hotspotFound = group("Hotspots") { toggle("hotspot_found", "Found Alert", true) }
    private val hotspotGone = group("Hotspots") { toggle("hotspot_gone", "Gone Alert", true) }
    private val hotspotWaypoint = group("Hotspots") { toggle("hotspot_waypoint", "Waypoint", true) }
    private val hotspotCircle = group("Hotspots") { toggle("hotspot_circle", "Circle and Column", true) { hotspotWaypoint.value } }
    private val hideSpotParticles = group("Hotspots") { toggle("hide_spot_particles", "Hide Hotspot Particles") }
    private val radarGuess = group("Hotspot Radar") {
        toggle("radar_guess", "Hotspot Radar Guessing", true).describedAs("fits radar particles into a line and marks the likely hotspot")
    }
    private val radarHideParticles = group("Hotspot Radar") { toggle("radar_hide_particles", "Replace Radar Particles with Line") { radarGuess.value } }
    private val radarColor = group("Hotspot Radar") { color("radar_color", "Radar Line Color", 0xFF55FFFF.toInt(), { radarGuess.value }) }
    private val wormholeFinder = group("Wormholes") {
        toggle("wormhole_finder", "Wormhole Finder", true).describedAs("marks wormholes on lotus atoll")
    }
    private val wormholeGone = group("Wormholes") { toggle("wormhole_gone", "Wormhole Gone Alert", true) { wormholeFinder.value } }

    private val logger = LoggerFactory.getLogger("GSM Fishing Spots")
    private val particleTap = ParticlePacketTap(logger, "wormhole")
    private val hotspots = HotspotTracker()
    private val wormholes = WormholeClusters()
    private val radar = HotspotRadarGuesser()
    private var shownWormholes = emptyList<Vec3>()
    private var ticks = 0

    init {
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<ItemUseEvent>(GsmMod.events) { event ->
            if (!radarGuess.value || event.hand != InteractionHand.MAIN_HAND) return@listen
            val id = SkyBlockItemUtil.metadata(event.player.mainHandItem).id
            if (id == "HOTSPOT_RADAR" || event.player.mainHandItem.hoverName.string.contains("Hotspot Radar", ignoreCase = true)) {
                radar.arm(nowMs())
            }
        }
        listen<ParticleSpawnCheck>(GsmMod.events) { check ->
            val now = nowMs()
            val pos = Vec3(check.x, check.y, check.z)
            if (radarGuess.value && radar.isArmed(now) && check.particle.type in RADAR_PARTICLES) {
                val player = Minecraft.getInstance().player
                if (player != null && radar.observeParticle(player.eyePosition, pos, GsmMod.skyBlock.island, now)) {
                    if (radarHideParticles.value) check.cancel()
                    return@listen
                }
            }
            if (hideSpotParticles.value && check.particle.type in SPOT_PARTICLES) {
                if (hotspots.hotspots.any { it.position.distanceToSqr(pos) <= FishingSpotsLogic.HOTSPOT_RADIUS * FishingSpotsLogic.HOTSPOT_RADIUS }) {
                    check.cancel()
                }
            }
        }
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
        val now = nowMs()
        val goneWormholes = wormholes.expireAndReportGone(now, player.position())
        if (wormholeGone.value && goneWormholes.isNotEmpty()) {
            ClientFeedback.sendTitle("wormhole gone", "", ChatFormatting.YELLOW, stay = 20)
            ClientFeedback.sendClientMessage("wormhole expired nearby")
        }
        shownWormholes = wormholes.visible(now)
        if (!hasRodInHotbar(player) || !hotspotFound.value && !hotspotGone.value && !hotspotWaypoint.value && !hideSpotParticles.value) {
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
                ClientFeedback.sendTitle("hotspot", hotspot.buff.stat, ChatFormatting.AQUA)
                ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
                ClientFeedback.prefillChat(
                    "hotspot: ${hotspot.buff.toString().lowercase()} at ${ChatMessageFormat.coords(pos.x, pos.y, pos.z)}, click to share",
                    "/pc ${ClientFeedback.formatCoords(pos.x, pos.y, pos.z, "(${hotspot.buff} Hotspot)")}",
                )
            }
            is HotspotTracker.Change.Gone -> if (hotspotGone.value) {
                ClientFeedback.sendTitle("hotspot gone", "", ChatFormatting.YELLOW, stay = 20)
                ClientFeedback.sendClientMessage("hotspot gone: ${hotspot.buff.toString().lowercase()}")
            }
        }
    }

    private fun render(event: WorldRenderEvent) {
        val now = nowMs()
        val shownHotspots = if (hotspotWaypoint.value) hotspots.hotspots else emptyList()
        val prediction = if (radarGuess.value) radar.activePrediction(now) else null
        if (shownHotspots.isEmpty() && shownWormholes.isEmpty() && prediction == null) return
        val camera = WorldRenderUtil.cameraPos(event.context)
        WorldRenderUtil.drawGizmos(event.context) {
            if (hotspotCircle.value) {
                for (hotspot in shownHotspots) {
                    val center = hotspot.position
                    val surfaceY = center.y - 0.9
                    WorldRenderUtil.emitCircle(this, center.x, surfaceY, center.z, FishingSpotsLogic.HOTSPOT_RADIUS, 32, HOTSPOT_COLOR, 2f)
                    WorldRenderUtil.emitCircleSurface(this, center.x, surfaceY, center.z, FishingSpotsLogic.HOTSPOT_RADIUS, 32, ColorUtil.withAlpha(HOTSPOT_COLOR, 0x26))
                    WorldRenderUtil.emitColumn(this, center.x, surfaceY, surfaceY + 4.0, center.z, 0.35, 12, ColorUtil.withAlpha(HOTSPOT_COLOR, 0x30))
                }
            }
            for (center in shownWormholes) {
                WorldRenderUtil.emitCircle(this, center.x, center.y, center.z, FishingSpotsLogic.WORMHOLE_RADIUS, 24, WORMHOLE_COLOR, 2f)
                WorldRenderUtil.emitCircleSurface(this, center.x, center.y, center.z, FishingSpotsLogic.WORMHOLE_RADIUS, 24, ColorUtil.withAlpha(WORMHOLE_COLOR, 0x2A))
                WorldRenderUtil.emitColumn(this, center.x, center.y, center.y + 3.5, center.z, 0.4, 12, ColorUtil.withAlpha(WORMHOLE_COLOR, 0x36))
                WorldRenderUtil.emitDistanceText(this, camera, center.x, center.y + 1.0, center.z,
                    "wormhole", WORMHOLE_COLOR, maxDistanceSq = LABEL_RANGE * LABEL_RANGE)
            }
        }
        WorldRenderUtil.drawGizmos(event.context, GizmoDepth.THROUGH_WALLS) {
            for (hotspot in shownHotspots) {
                val center = hotspot.position
                if (!hotspotCircle.value) {
                    WorldRenderUtil.emitBox(this, AABB(center.x - 0.5, center.y - 1.0, center.z - 0.5,
                        center.x + 0.5, center.y, center.z + 0.5), HOTSPOT_COLOR)
                }
                WorldRenderUtil.emitDistanceText(this, camera, center.x, center.y + 1.0, center.z,
                    "hotspot: ${hotspot.buff}", HOTSPOT_COLOR, maxDistanceSq = LABEL_RANGE * LABEL_RANGE)
            }
            if (prediction != null) {
                val base = ARGB.opaque(radarColor.value)
                val alpha = ((1.0 - (now - prediction.createdAt).toDouble() / 12_000.0).coerceIn(0.15, 1.0) * 255.0).roundToInt()
                WorldRenderUtil.emitPolyline(this, listOf(prediction.origin, prediction.end), ColorUtil.withAlpha(base, alpha), lineWidth = 2.5f)
                prediction.predictedHotspot?.let { spot ->
                    WorldRenderUtil.emitCircle(this, spot.x, spot.y, spot.z, FishingSpotsLogic.HOTSPOT_RADIUS, 24, base, 2f)
                    WorldRenderUtil.emitDistanceText(this, camera, spot.x, spot.y + 1.5, spot.z, "likely hotspot", base)
                }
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
        radar.clear()
        shownWormholes = emptyList()
        ticks = 0
    }

    private const val SCAN_TICKS = 10
    private const val SCAN_SIZE = 96.0
    private const val HOTBAR_SIZE = 9
    private const val LABEL_RANGE = 128.0
    private const val HOTSPOT_COLOR = 0xFFFF55FF.toInt()
    private const val WORMHOLE_COLOR = 0xFFAA00AA.toInt()
    private val RADAR_PARTICLES = setOf(
        ParticleTypes.FLAME, ParticleTypes.DUST, ParticleTypes.END_ROD,
    )
    private val SPOT_PARTICLES = setOf(ParticleTypes.DUST, ParticleTypes.FLAME, ParticleTypes.SMOKE, ParticleTypes.BUBBLE)
}
