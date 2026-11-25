package dev.gsm.util

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.gizmos.CuboidGizmo
import net.minecraft.gizmos.GizmoPrimitives
import net.minecraft.gizmos.GizmoStyle
import net.minecraft.gizmos.Gizmos
import net.minecraft.gizmos.TextGizmo
import net.minecraft.world.entity.Entity
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

object WorldRenderUtil {
    fun drawBox(context: LevelRenderContext, aabb: AABB, argb: Int, lineWidth: Float = 2f, throughWalls: Boolean = true) {
        drawGizmos(context, throughWalls) {
            emitBox(this, aabb, argb, lineWidth = lineWidth)
        }
    }

    fun drawBlockBox(context: LevelRenderContext, x: Int, y: Int, z: Int, argb: Int, throughWalls: Boolean = true) {
        drawGizmos(context, throughWalls) {
            emitBlockBox(this, x, y, z, argb)
        }
    }

    fun drawBeaconLine(context: LevelRenderContext, x: Double, y: Double, z: Double, argb: Int, height: Double = 256.0) {
        drawGizmos(context) {
            emitBeacon(this, x, y, z, argb, height, 1.5f)
        }
    }

    fun drawBillboardText(context: LevelRenderContext, x: Double, y: Double, z: Double, text: String, argb: Int, scale: Float = 1f) {
        drawGizmos(context) {
            addText(Vec3(x, y, z), text, TextGizmo.Style.forColorAndCentered(argb).withScale(scale))
        }
    }

    fun drawGizmos(context: LevelRenderContext, throughWalls: Boolean = true, emit: GizmoPrimitives.() -> Unit) {
        context.levelRenderer().collectPerFrameRenderThreadGizmos().use {
            enqueueGizmos(throughWalls, emit)
        }
    }

    internal fun enqueueGizmos(throughWalls: Boolean, emit: GizmoPrimitives.() -> Unit) {
        val gizmo = Gizmos.addGizmo { primitives, _ -> primitives.emit() }
        if (throughWalls) gizmo.setAlwaysOnTop()
    }

    fun emitBox(primitives: GizmoPrimitives, aabb: AABB, strokeArgb: Int, fillArgb: Int = 0, lineWidth: Float = 2f) {
        val style = if (fillArgb == 0) GizmoStyle.stroke(strokeArgb, lineWidth)
        else GizmoStyle.strokeAndFill(strokeArgb, lineWidth, fillArgb)
        CuboidGizmo(aabb, style, false).emit(primitives, 1f)
    }

    fun emitBlockBox(
        primitives: GizmoPrimitives, x: Int, y: Int, z: Int, strokeArgb: Int, fillArgb: Int = 0, lineWidth: Float = 2f,
    ) {
        val aabb = AABB(x.toDouble(), y.toDouble(), z.toDouble(), x + 1.0, y + 1.0, z + 1.0)
        emitBox(primitives, aabb, strokeArgb, fillArgb, lineWidth)
    }

    fun emitBeacon(
        primitives: GizmoPrimitives, x: Double, y: Double, z: Double, argb: Int, height: Double = 256.0, lineWidth: Float = 2f,
    ) {
        primitives.addLine(Vec3(x, y, z), Vec3(x, y + height, z), argb, lineWidth)
    }

    fun emitDistanceText(
        primitives: GizmoPrimitives, cameraPos: Vec3, x: Double, y: Double, z: Double, text: String, argb: Int,
        baseScale: Float = 0.035f, minScale: Float = 0.32f, maxScale: Float = 9f, maxDistanceSq: Double = 0.0,
    ) {
        val distanceSq = cameraPos.distanceToSqr(x, y, z)
        if (maxDistanceSq > 0.0 && distanceSq > maxDistanceSq) return
        val scale = (sqrt(distanceSq) * baseScale).toFloat().coerceIn(minScale, maxScale)
        primitives.addText(Vec3(x, y, z), text, TextGizmo.Style.forColorAndCentered(argb).withScale(scale))
    }

    fun emitPolyline(primitives: GizmoPrimitives, points: List<Vec3>, argb: Int, lineWidth: Float = 2f, closed: Boolean = false) {
        if (points.size < 2) return
        val iterator = points.iterator()
        val first = iterator.next()
        var previous = first
        while (iterator.hasNext()) {
            val next = iterator.next()
            primitives.addLine(previous, next, argb, lineWidth)
            previous = next
        }
        if (closed) primitives.addLine(previous, first, argb, lineWidth)
    }

    fun emitCircle(
        primitives: GizmoPrimitives, cx: Double, y: Double, cz: Double, radius: Double, segments: Int, argb: Int, lineWidth: Float = 2f,
    ) {
        if (segments < 3 || radius <= 0.0 || !radius.isFinite()) return
        val angleStep = 2.0 * PI / segments
        val first = Vec3(cx + radius, y, cz)
        var previous = first
        for (segment in 1 until segments) {
            val angle = angleStep * segment
            val next = Vec3(cx + radius * cos(angle), y, cz + radius * sin(angle))
            primitives.addLine(previous, next, argb, lineWidth)
            previous = next
        }
        primitives.addLine(previous, first, argb, lineWidth)
    }

    fun cameraPos(context: LevelRenderContext): Vec3 = context.levelState().cameraRenderState.pos
}

fun Entity.interpolatedBox(tickDelta: Float, inflate: Double = 0.0): AABB {
    val interpolated = getPosition(tickDelta)
    val current = position()
    val dx = interpolated.x - current.x
    val dy = interpolated.y - current.y
    val dz = interpolated.z - current.z
    val box = boundingBox
    if (dx == 0.0 && dy == 0.0 && dz == 0.0 && inflate == 0.0) return box
    return AABB(
        box.minX + dx - inflate, box.minY + dy - inflate, box.minZ + dz - inflate,
        box.maxX + dx + inflate, box.maxY + dy + inflate, box.maxZ + dz + inflate,
    )
}
