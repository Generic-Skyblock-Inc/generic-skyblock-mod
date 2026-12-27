package dev.gsm.features.general.navigation

import dev.gsm.util.ColorUtil
import dev.gsm.util.GizmoDepth
import dev.gsm.util.WorldRenderUtil
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import kotlin.math.floor
import kotlin.math.roundToInt

internal data class PathSegment(val from: GraphVec, val to: GraphVec, val onTop: Boolean)

internal class PathRenderer(val trail: WalkTrail, val target: GraphVec) {
    private var surfaces: List<Double> = emptyList()

    val remainingDistance: Double get() = trail.remaining

    fun follow(feet: GraphVec, eye: GraphVec, look: GraphVec, startFromEye: Boolean, probe: WalkProbe, now: Long) {
        if (!startFromEye) {
            trail.follow(GraphVec(feet.x, feet.y + WalkShaper.LINE_HEIGHT, feet.z), steadyHeight = true, now)
            return
        }
        var reach = EYE_REACH
        while (reach > 0.5 && !probe.canSee(eye, eye + look * (reach + 0.2))) reach -= 0.25
        trail.follow(eye + look * reach, steadyHeight = false, now)
    }

    fun findWaterSurfaces(eye: GraphVec, probe: WalkProbe) {
        val found = ArrayList<Double>()
        var wet: Boolean? = null
        var d = -PEEK_DISTANCE
        while (d <= PEEK_SEARCH) {
            val s = trail.progress + d
            if (s in 0.0..trail.line.length) {
                val at = trail.line.at(s)
                val now = probe.cell(floor(at.x).toInt(), floor(at.y).toInt(), floor(at.z).toInt()) == CellKind.WATER
                if (wet != null && now != wet && probe.canSee(eye, at)) found.add(s)
                wet = now
            }
            d += 1.0
        }
        surfaces = found
    }

    fun segments(camera: GraphVec, startFromEye: Boolean, underwater: Boolean, throughWalls: Boolean, reach: Double = MAX_DISTANCE): List<PathSegment> {
        val stops = trail.distances(reach, surfaces.flatMap { listOf(it - PEEK_DISTANCE, it + PEEK_DISTANCE) })
        val out = ArrayList<PathSegment>(stops.size)
        val body = trail.place(0.0)
        var from = body
        var fromAt = 0.0
        var started = startFromEye
        for (index in 1 until stops.size) {
            val at = stops[index]
            if (at - fromAt < 1e-4) continue
            val to = trail.place(at)
            if (!started && to.distanceSq(body) < START_GAP * START_GAP) {
                from = to
                fromAt = at
                continue
            }
            if (!started) {
                started = true
                from = leaveBody(body, from, to)
            }
            val middle = trail.progress + (fromAt + at) / 2
            val torn = trail.line.crossesGap(trail.progress + fromAt, trail.progress + at)
            if (!torn && (from.distanceSq(camera) < MAX_DISTANCE_SQ || to.distanceSq(camera) < MAX_DISTANCE_SQ)) {
                val onTop = throughWalls || underwater && at < UNDERWATER_REACH || surfaces.any { middle in it - PEEK_DISTANCE..it + PEEK_DISTANCE }
                out.add(PathSegment(from, to, onTop))
            }
            from = to
            fromAt = at
        }
        return out
    }

    private fun leaveBody(body: GraphVec, from: GraphVec, to: GraphVec): GraphVec {
        var near = 0.0
        var far = 1.0
        repeat(8) {
            val t = (near + far) / 2
            if ((from + (to - from) * t).distanceSq(body) < START_GAP * START_GAP) near = t else far = t
        }
        return from + (to - from) * far
    }

    fun renderLine(context: LevelRenderContext, eye: GraphVec, colorArgb: Int, lineWidth: Float, reach: Double) {
        val shown = segments(eye, startFromEye = false, underwater = false, throughWalls = false, reach)
        if (shown.isEmpty()) return
        WorldRenderUtil.drawGizmos(context, GizmoDepth.TESTED) {
            for (segment in shown) addLine(segment.from.toVec3(), segment.to.toVec3(), colorArgb, lineWidth)
        }
    }

    fun render(
        context: LevelRenderContext,
        eye: GraphVec,
        colorArgb: Int,
        label: String?,
        startFromEye: Boolean,
        underwater: Boolean,
        throughWalls: Boolean,
        lineWidth: Float,
    ) {
        val (onTop, tested) = segments(eye, startFromEye, underwater, throughWalls).partition { it.onTop }
        if (tested.isNotEmpty()) {
            WorldRenderUtil.drawGizmos(context, GizmoDepth.TESTED) {
                for (segment in tested) addLine(segment.from.toVec3(), segment.to.toVec3(), colorArgb, lineWidth)
            }
        }
        val x = floor(target.x).toInt()
        val y = floor(target.y).toInt()
        val z = floor(target.z).toInt()
        val camera = WorldRenderUtil.cameraPos(context)
        WorldRenderUtil.drawGizmos(context, GizmoDepth.THROUGH_WALLS) {
            for (segment in onTop) addLine(segment.from.toVec3(), segment.to.toVec3(), colorArgb, lineWidth)
            WorldRenderUtil.emitBlockBox(this, x, y, z, colorArgb, ColorUtil.withAlpha(colorArgb, TARGET_FILL_ALPHA), lineWidth = 2f)
            if (!label.isNullOrBlank()) {
                val distance = remainingDistance.roundToInt()
                val text = if (distance > 0) "$label (${distance}m)" else label
                WorldRenderUtil.emitDistanceText(this, camera, x + 0.5, y + 1.6, z + 0.5, text, colorArgb)
            }
        }
    }

    companion object {
        const val MAX_DISTANCE = 160.0
        private const val MAX_DISTANCE_SQ = MAX_DISTANCE * MAX_DISTANCE
        private const val EYE_REACH = 2.0
        private const val START_GAP = 0.7
        private const val UNDERWATER_REACH = 10.0
        private const val PEEK_DISTANCE = 4.0
        private const val PEEK_SEARCH = 60.0
        private const val TARGET_FILL_ALPHA = 0x38
    }
}
