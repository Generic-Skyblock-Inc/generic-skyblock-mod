package dev.gsm.features.crimson

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.crimson.KuudraTracker.Phase
import dev.gsm.features.crimson.KuudraTracker.SupplyPile
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ColorUtil
import dev.gsm.util.GizmoDepth
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.stripFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.util.ARGB
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.monster.Giant
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.cos
import kotlin.math.sin

@GsmFeature
internal object KuudraWaypoints : Feature(
    "kuudra_waypoints", "Kuudra Waypoints", "supply drop and build pile highlights", Category.CRIMSON,
    islands = setOf(SkyBlockIsland.KUUDRA), defaultEnabled = true,
) {
    private const val ARENA_SCAN_RANGE = 80.0
    private const val GIANT_MAX_Y = 67
    private const val SUPPLY_Y = 75.0

    private val supplyWaypoints = toggle("supply_waypoints", "Supply Waypoints", true)
    private val supplyColor = color("supply_color", "Supply Waypoint Color", 0xFFFFD36C.toInt(), visibleWhen = { supplyWaypoints.value })
    private val buildPiles = toggle("build_piles", "Build Pile Progress", true)
    private val pileColor = color("pile_color", "Build Pile Color", 0xFFFF5555.toInt(), visibleWhen = { buildPiles.value })

    private data class Marker(val position: BlockPos, val label: String, val color: Int)

    private val tracker get() = KuudraRunState.tracker
    private var scanDelay = 0

    @Volatile
    private var markers = emptyList<Marker>()

    @Volatile
    private var pileMarkers = emptyList<Marker>()

    init {
        KuudraRunState.onUpdate { update ->
            if (update.entered != null) {
                scanDelay = 0
                markers = emptyList()
                pileMarkers = emptyList()
            }
        }
        KuudraRunState.onReset(::clear)
        listen<ClientTickEvent>(GsmMod.events) { event ->
            if (scanDelay-- <= 0) {
                scanArena(event.client)
                scanDelay = 4
            }
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::renderWaypoints)
    }

    override fun onDisable() = clear()

    private fun scanArena(client: Minecraft) {
        val level = client.level ?: return
        val player = client.player ?: return
        val origin = player.position()
        val area = AABB.ofSize(origin, 2 * ARENA_SCAN_RANGE, 2 * ARENA_SCAN_RANGE, 2 * ARENA_SCAN_RANGE)
        when (tracker.phase) {
            Phase.SUPPLIES -> {
                markers = if (supplyWaypoints.value) scanSupplies(level, area) else emptyList()
            }
            Phase.BUILD -> {
                val stands = level.getEntitiesOfClass(ArmorStand::class.java, area) { it.isAlive && it.hasCustomName() }
                pileMarkers = if (buildPiles.value) stands.mapNotNull { stand ->
                    val percent = stand.customName?.string?.let(KuudraBuildPiles::percent) ?: return@mapNotNull null
                    Marker(BlockPos.containing(stand.x, stand.y, stand.z), "$percent%", buildPileColor(percent))
                } else emptyList()
            }
            else -> Unit
        }
    }

    private fun scanSupplies(level: ClientLevel, area: AABB): List<Marker> {
        val pickupColor = if (supplyColor.value != supplyColor.defaultValue) ARGB.opaque(supplyColor.value) else HudText.AQUA
        val drops = linkedSetOf<Marker>()
        for (giant in level.getEntitiesOfClass(Giant::class.java, area) {
            it.isAlive && it.y < GIANT_MAX_Y && it.mainHandItem.hoverName.string.endsWith("Head")
        }) {
            val angle = Math.toRadians(giant.yRot + 115.0)
            val position = BlockPos.containing(giant.x + 4.5 * cos(angle), SUPPLY_Y, giant.z + 4.5 * sin(angle))
            drops.add(Marker(position, "Pick up supply", pickupColor))
        }
        for (stand in level.getEntitiesOfClass(ArmorStand::class.java, area) { it.isAlive && it.hasCustomName() }) {
            val name = stripFormatting(stand.name.string)
            val received = "SUPPLIES RECEIVED" in name
            if (!received && "BRING SUPPLY CHEST HERE" !in name) continue
            val pile = SupplyPile.entries.firstOrNull {
                Vec3(it.x + 0.5, stand.y, it.z + 0.5).distanceToSqr(stand.position()) <= 4.0
            }
            if (received) {
                pile?.let(tracker::markSupplyPlaced)
            } else if (pile == null) {
                drops.add(Marker(stand.blockPosition(), "Place supply", HudText.GREEN))
            }
        }
        return buildList {
            addAll(drops)
            for (pile in tracker.missingSupplyPiles) {
                add(Marker(BlockPos(pile.x, pile.y, pile.z), "Place supply, ${pile.label}", HudText.GREEN))
            }
        }
    }

    private fun buildPileColor(percent: Int): Int = when {
        percent < 33 -> if (pileColor.value != pileColor.defaultValue) ARGB.opaque(pileColor.value) else HudText.RED
        percent < 67 -> HudText.YELLOW
        else -> HudText.GREEN
    }

    private fun renderWaypoints(event: WorldRenderEvent) {
        if (supplyWaypoints.value) renderMarkers(event, markers)
        if (buildPiles.value && tracker.phase == Phase.BUILD) renderMarkers(event, pileMarkers)
    }

    private fun renderMarkers(event: WorldRenderEvent, current: List<Marker>) {
        if (current.isEmpty()) return
        val camera = WorldRenderUtil.cameraPos(event.context)
        val labelHeight = 1.0
        val labelScaleOrigin = camera.add(0.0, labelHeight, 0.0)
        WorldRenderUtil.drawGizmos(event.context, GizmoDepth.THROUGH_WALLS) {
            for (marker in current) {
                val pos = marker.position
                val centerX = pos.x + 0.5
                val centerY = pos.y + 0.5
                val centerZ = pos.z + 0.5
                if (camera.distanceToSqr(centerX, centerY, centerZ) > 256.0 * 256.0) continue
                val color = marker.color
                WorldRenderUtil.emitBlockBox(this, pos.x, pos.y, pos.z, color, ColorUtil.withAlpha(color, 0x26))
                WorldRenderUtil.emitDistanceText(this, labelScaleOrigin, centerX, centerY + labelHeight, centerZ, marker.label, color)
            }
        }
    }

    private fun clear() {
        markers = emptyList()
        pileMarkers = emptyList()
        scanDelay = 0
    }
}
