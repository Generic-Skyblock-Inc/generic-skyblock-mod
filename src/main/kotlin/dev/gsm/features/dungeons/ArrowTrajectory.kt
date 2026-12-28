package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.general.ClientTweaksLogic
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.interpolatedBox
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.Direction
import net.minecraft.gizmos.GizmoPrimitives
import net.minecraft.util.ARGB
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.arrow.AbstractArrow
import net.minecraft.world.item.BowItem
import net.minecraft.world.item.Items
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3

@GsmFeature
internal object ArrowTrajectory : Feature(
    "arrow_trajectory", "Arrow Trajectory", "shows where your arrows will land", Category.DUNGEONS,
) {
    private const val SHOW = "When to Show"
    private const val LOOK = "Look"
    private const val CIRCLE = "Circle"
    private const val BOX = "Box"
    private const val OFF = "Off"

    private val onlyInDungeons = group(SHOW) { toggle("only_in_dungeons", "Only in Dungeons", true) }
    private val onlyInStorm = group(SHOW) { toggle("only_in_storm", "Only in P2 (Storm)", visibleWhen = { onlyInDungeons.value }) }
    private val onlyWhileFiring = group(SHOW) { toggle("only_while_firing", "Only While Firing") }
    private val lineWidth = group(LOOK) { slider("line_width", "Line Width", 2.0, 1.0..6.0) }
    private val landingMarker = group(LOOK) { dropdown("landing_marker", "Landing Marker", listOf(CIRCLE, BOX, OFF), CIRCLE) }
    private val markerSize = group(LOOK) {
        slider("marker_size", "Marker Size", 1.0, 0.5..3.0, visibleWhen = { landingMarker.value != OFF })
    }
    private val highlightMob = group(LOOK) { toggle("highlight_mob", "Highlight Mob", true).describedAs("boxes the mob your arrow will hit") }
    private val lineColor = group(LOOK) { color("line_color", "Line Color", 0x55FFFF) }
    private val mobHitColor = group(LOOK) { color("mob_hit_color", "Mob Hit Color", 0x55FF55) }

    private const val FIRING_LINGER_MS = 1_000L
    private const val NEW_ARROW_TICKS = 3
    private const val NEW_ARROW_RANGE = 16.0
    private const val MOB_RANGE = 128.0
    private const val FADE_START = 1.5
    private const val FADE_SHARE = 0.6
    private const val FADE_STEPS = 4
    private const val MARKER_SCALE = 0.01
    private const val MIN_MARKER = 0.15
    private const val MARKER_LIFT = 0.04
    private const val MARKER_SEGMENTS = 32
    private const val MARKER_WIDTH = 2f
    private const val MARKER_FILL_ALPHA = 0x50
    private const val MOB_FILL_ALPHA = 0x24
    private const val MOB_INFLATE = 0.06
    private const val REAL_PLAYER_UUID_VERSION = 4

    private var shot: BowShot? = null
    private var mobs = emptyList<LivingEntity>()
    private var firedAt: Long? = null

    init {
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun clear() {
        shot = null
        mobs = emptyList()
        firedAt = null
    }

    private fun onTick(event: ClientTickEvent) {
        val player = event.client.player
        val level = event.client.level
        if (player == null || level == null || !inScope() || !player.mainHandItem.`is`(Items.BOW)) {
            clear()
            return
        }
        shot = if (onlyWhileFiring.value && !firing(player, level)) null else heldShot(player)
        mobs = if (shot == null) emptyList() else level.getEntitiesOfClass(
            LivingEntity::class.java, player.boundingBox.inflate(MOB_RANGE),
        ) { it !== player && it.isTarget() }
    }

    private fun inScope(): Boolean {
        if (!onlyInDungeons.value) return GsmMod.skyBlock.inSkyBlock
        if (GsmMod.skyBlock.island != SkyBlockIsland.CATACOMBS) return false
        return !onlyInStorm.value || inStormPhase(DungeonState.splits) && !DungeonState.runFinished
    }

    internal fun inStormPhase(splits: DungeonSplits): Boolean =
        splits[DungeonSplit.MAXOR] != null && splits[DungeonSplit.STORM] == null

    private fun firing(player: LocalPlayer, level: ClientLevel): Boolean {
        val now = nowMs()
        val newArrows = level.getEntitiesOfClass(AbstractArrow::class.java, player.boundingBox.inflate(NEW_ARROW_RANGE)) {
            it.tickCount <= NEW_ARROW_TICKS && it.owner === player
        }
        if (newArrows.isNotEmpty() || player.isUsingItem) firedAt = now
        return firedAt?.let { now - it <= FIRING_LINGER_MS } == true
    }

    private fun heldShot(player: LocalPlayer): BowShot? {
        val item = SkyBlockItemUtil.metadata(player.mainHandItem)
        val drawPower = if (player.isUsingItem) BowItem.getPowerForTime(player.ticksUsingItem) else null
        return ArrowTrajectoryLogic.shot(item.id, ClientTweaksLogic.isShortbow(item.lore), drawPower)
    }

    private fun LivingEntity.isTarget(): Boolean =
        this !is ArmorStand && !isInvisible && canBeHitByProjectile() && !(this is Player && uuid.version() == REAL_PLAYER_UUID_VERSION)

    private fun render(event: WorldRenderEvent) {
        val shot = shot ?: return
        val client = Minecraft.getInstance()
        val player = client.player ?: return
        val level = client.level ?: return
        val start = player.getEyePosition(event.tickDelta).subtract(0.0, ArrowTrajectoryLogic.EYE_TO_ARROW, 0.0)
        val pitch = player.getViewXRot(event.tickDelta)
        val yaw = player.getViewYRot(event.tickDelta)
        val targets = mobs.filter(LivingEntity::isAlive).map { it.interpolatedBox(event.tickDelta) }
        val flights = shot.yawOffsets.map { offset ->
            ArrowTrajectoryLogic.flight(start, Vec3.directionFromRotation(pitch, yaw + offset), shot.speed, targets) { from, to ->
                level.clip(ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player))
                    .takeIf { it.type != HitResult.Type.MISS }
            }
        }
        val mobColor = ARGB.opaque(mobHitColor.value)
        val camera = WorldRenderUtil.cameraPos(event.context)
        WorldRenderUtil.drawGizmos(event.context) {
            for (flight in flights) {
                val color = if (flight.mobIndex != null) mobColor else ARGB.opaque(lineColor.value)
                val mobBox = flight.mobIndex?.takeIf { highlightMob.value }?.let { targets[it].inflate(MOB_INFLATE) }
                val marker = flight.blockFace?.let { landingMark(start, flight.points.last(), it) }
                emitLine(this, start, flight.points, color) { point ->
                    mobBox != null && ArrowTrajectoryLogic.boxCovers(camera, mobBox, point) || marker != null && marker.covers(camera, point)
                }
                marker?.let { emitMarker(this, it, color) }
            }
            if (highlightMob.value) {
                for (index in flights.mapNotNullTo(mutableSetOf(), ArrowFlight::mobIndex)) {
                    WorldRenderUtil.emitBox(this, targets[index].inflate(MOB_INFLATE), mobColor, ColorUtil.withAlpha(mobColor, MOB_FILL_ALPHA))
                }
            }
        }
    }

    private fun emitLine(primitives: GizmoPrimitives, start: Vec3, points: List<Vec3>, color: Int, covered: (Vec3) -> Boolean) {
        val width = lineWidth.value.toFloat()
        val fadeEnd = start.distanceTo(points.last()) * FADE_SHARE
        for ((from, to) in points.zipWithNext()) {
            val steps = if (start.distanceTo(from) < fadeEnd) FADE_STEPS else 1
            for (step in 0 until steps) {
                val partEnd = from.lerp(to, (step + 1.0) / steps)
                val distance = start.distanceTo(partEnd)
                if (distance <= FADE_START) continue
                val shown = ((distance - FADE_START) / (fadeEnd - FADE_START).coerceAtLeast(FADE_START)).coerceIn(0.0, 1.0)
                val (shownFrom, shownTo) =
                    ArrowTrajectoryLogic.uncovered(from.lerp(to, step.toDouble() / steps), partEnd, covered) ?: continue
                primitives.addLine(shownFrom, shownTo, ColorUtil.scaleAlpha(color, shown.toFloat()), width)
            }
        }
    }

    private data class LandingMark(val center: Vec3, val face: Direction, val radius: Double, val style: String) {
        val box: AABB get() = AABB.ofSize(center, radius * 2, radius * 2, radius * 2)

        fun covers(camera: Vec3, point: Vec3): Boolean =
            if (style == BOX) ArrowTrajectoryLogic.boxCovers(camera, box, point)
            else ArrowTrajectoryLogic.ringCovers(camera, center, face, radius, point)
    }

    private fun landingMark(start: Vec3, end: Vec3, face: Direction): LandingMark? {
        val style = landingMarker.value
        if (style == OFF) return null
        val radius = (start.distanceTo(end) * MARKER_SCALE).coerceAtLeast(MIN_MARKER) * markerSize.value
        val center = if (style == CIRCLE) end.add(face.unitVec3.scale(MARKER_LIFT)) else end
        return LandingMark(center, face, radius, style)
    }

    private fun emitMarker(primitives: GizmoPrimitives, mark: LandingMark, color: Int) {
        val fill = ColorUtil.withAlpha(color, MARKER_FILL_ALPHA)
        if (mark.style == BOX) {
            WorldRenderUtil.emitBox(primitives, mark.box, color, fill)
            return
        }
        val ring = ArrowTrajectoryLogic.ring(mark.center, mark.face, mark.radius, MARKER_SEGMENTS)
        primitives.addTriangleFan(ring.toTypedArray(), fill)
        WorldRenderUtil.emitPolyline(primitives, ring, color, MARKER_WIDTH, closed = true)
    }
}
