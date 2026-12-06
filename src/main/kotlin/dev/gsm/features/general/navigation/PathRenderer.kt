package dev.gsm.features.general.navigation

import dev.gsm.util.ColorUtil
import dev.gsm.util.GizmoDepth
import dev.gsm.util.WorldRenderUtil
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal data class PathSegment(val from: GraphVec, val to: GraphVec, val width: Float)

internal data class PathRenderFrame(
    val depthTested: List<PathSegment>,
    val throughWalls: List<PathSegment>,
)

internal class PathRenderer(
    val nodePositions: List<GraphVec>,
    val targetLocation: GraphVec,
    hardBreaks: BooleanArray = BooleanArray(max(0, nodePositions.size - 1)),
    isWater: (GraphVec) -> Boolean = { false },
) {
    private val px: DoubleArray
    private val py: DoubleArray
    private val pz: DoubleArray
    private val vec3s: Array<Vec3>
    private val suffixDist: DoubleArray
    private val sourceWaypointIdx: IntArray
    private val pointWater: BooleanArray
    private val pointPeek: BooleanArray
    private val targetCenter: GraphVec = targetLocation.addHalf()
    private val targetCenterVec: Vec3 = targetCenter.toVec3()
    private val lastNodeCenter: GraphVec? = nodePositions.lastOrNull()?.addHalf()
    private val lastNodeCenterVec: Vec3? = lastNodeCenter?.toVec3()
    private val bezierScratch = Array(BEZIER_SEGMENTS + 1) { Vec3.ZERO }

    private var cachedClosestIdx: Int = 0
    private var projX: Double = 0.0
    private var projY: Double = 0.0
    private var projZ: Double = 0.0
    private var projNextIdx: Int = 1

    private var curveEndX: Double = 0.0
    private var curveEndY: Double = 0.0
    private var curveEndZ: Double = 0.0
    private var curveTanX: Double = 0.0
    private var curveTanY: Double = 0.0
    private var curveTanZ: Double = 0.0
    private var curveNextIdx: Int = 1

    var nearCurveLength: Double = SUBDIVISION_STEP
        private set

    var remainingDistance: Double = 0.0
        private set

    val pointCount: Int get() = px.size

    fun currentWaypointIndex(): Int {
        if (sourceWaypointIdx.isEmpty()) return 0
        return sourceWaypointIdx[cachedClosestIdx.coerceIn(0, sourceWaypointIdx.lastIndex)]
    }

    init {
        val centers = nodePositions.map(GraphVec::addHalf)
        val (subdivided, owners) = subdivideWithOwners(centers, hardBreaks)
        val n = subdivided.size
        px = DoubleArray(n)
        py = DoubleArray(n)
        pz = DoubleArray(n)
        sourceWaypointIdx = owners
        pointWater = BooleanArray(n)
        pointPeek = BooleanArray(n)
        vec3s = Array(n) { i ->
            val p = subdivided[i]
            px[i] = p.x
            py[i] = p.y
            pz[i] = p.z
            pointWater[i] = isWater(p)
            Vec3(p.x, p.y, p.z)
        }
        suffixDist = DoubleArray(n)
        if (n > 0) {
            suffixDist[n - 1] = dist(px[n - 1], py[n - 1], pz[n - 1], targetCenter.x, targetCenter.y, targetCenter.z)
            for (i in n - 2 downTo 0) {
                suffixDist[i] = suffixDist[i + 1] + dist(px[i], py[i], pz[i], px[i + 1], py[i + 1], pz[i + 1])
            }
        }
    }

    fun updateNearSegment(
        playerPos: GraphVec,
        canBeSeen: (GraphVec) -> Boolean,
        isWaterAt: ((GraphVec) -> Boolean)? = null,
    ) {
        val n = px.size
        if (n == 0) {
            remainingDistance = playerPos.distance(targetCenter)
            nearCurveLength = SUBDIVISION_STEP
            return
        }
        pointPeek.fill(false)

        if (n == 1) {
            cachedClosestIdx = 0
            remainingDistance = dist(px[0], py[0], pz[0], playerPos.x, playerPos.y, playerPos.z) + suffixDist[0]
            nearCurveLength = SUBDIVISION_STEP
            if (isWaterAt != null) pointWater[0] = isWaterAt(GraphVec(px[0], py[0], pz[0]))
            return
        }

        projectOntoPath(playerPos.x, playerPos.y, playerPos.z)
        val closestIdx = cachedClosestIdx
        val nextIdx = projNextIdx
        remainingDistance = dist(projX, projY, projZ, px[nextIdx], py[nextIdx], pz[nextIdx]) + suffixDist[nextIdx]

        var totalDist = 0.0
        var walkStartIdx = nextIdx
        var prevX = projX
        var prevY = projY
        var prevZ = projZ

        if (!canBeSeen(GraphVec(projX, projY, projZ))) {
            var recoveryDist = 0.0
            var rx = projX
            var ry = projY
            var rz = projZ
            for (i in nextIdx until n) {
                val segLen = dist(rx, ry, rz, px[i], py[i], pz[i])
                val subSteps = ceil(segLen / SUBDIVISION_STEP).toInt().coerceAtLeast(1)
                var recovered = false
                for (s in 1..subSteps) {
                    val t = s.toDouble() / subSteps
                    val sx = rx + (px[i] - rx) * t
                    val sy = ry + (py[i] - ry) * t
                    val sz = rz + (pz[i] - rz) * t
                    recoveryDist += segLen / subSteps
                    if (recoveryDist > OCCLUDED_RECOVERY_DIST) break
                    if (canBeSeen(GraphVec(sx, sy, sz))) {
                        totalDist = min(recoveryDist, CURVE_RADIUS)
                        prevX = sx
                        prevY = sy
                        prevZ = sz
                        walkStartIdx = i
                        recovered = true
                        break
                    }
                }
                if (recovered || recoveryDist > OCCLUDED_RECOVERY_DIST) break
                rx = px[i]
                ry = py[i]
                rz = pz[i]
            }
        }

        val maxAllowedY = playerPos.y + ELEVATION_JUMP_LIMIT
        if (totalDist < CURVE_RADIUS) {
            outer@ for (i in walkStartIdx until n) {
                val ex = px[i]
                val ey = py[i]
                val ez = pz[i]
                val segLen = dist(prevX, prevY, prevZ, ex, ey, ez)
                if (segLen <= 1e-6) continue
                val subSteps = ceil(segLen / SUBDIVISION_STEP).toInt().coerceAtLeast(1)
                val stepDist = segLen / subSteps
                for (s in 1..subSteps) {
                    val t = s.toDouble() / subSteps
                    val sx = prevX + (ex - prevX) * t
                    val sy = prevY + (ey - prevY) * t
                    val sz = prevZ + (ez - prevZ) * t
                    if (totalDist >= MIN_ELEVATION_CURVE && sy > maxAllowedY) break@outer
                    if (!canBeSeen(GraphVec(sx, sy, sz))) break@outer
                    totalDist += stepDist
                    if (totalDist >= CURVE_RADIUS) {
                        totalDist = CURVE_RADIUS
                        break@outer
                    }
                }
                prevX = ex
                prevY = ey
                prevZ = ez
            }
        }
        nearCurveLength = totalDist.coerceAtLeast(SUBDIVISION_STEP)

        val scanStart = max(0, closestIdx - 1)
        if (isWaterAt != null) {
            for (i in scanStart until n) {
                if (i > closestIdx + 1 && distSq(px[i], py[i], pz[i], playerPos.x, playerPos.y, playerPos.z) > WATER_SCAN_DIST_SQ) break
                pointWater[i] = isWaterAt(GraphVec(px[i], py[i], pz[i]))
            }
        }
        for (i in scanStart until n - 1) {
            if (pointWater[i] == pointWater[i + 1]) continue
            if (!canBeSeen(GraphVec(px[i], py[i], pz[i]))) break
            var backDist = 0.0
            var j = i + 1
            pointPeek[j] = true
            while (j > 0 && backDist < PEEK_DISTANCE) {
                backDist += dist(px[j], py[j], pz[j], px[j - 1], py[j - 1], pz[j - 1])
                j--
                pointPeek[j] = true
            }
            var fwdDist = 0.0
            j = i + 1
            while (j < n - 1 && fwdDist < PEEK_DISTANCE) {
                fwdDist += dist(px[j], py[j], pz[j], px[j + 1], py[j + 1], pz[j + 1])
                j++
                pointPeek[j] = true
            }
        }
    }

    fun nearestPathDistanceSq(playerPos: GraphVec): Double {
        val n = px.size
        if (n == 0) return Double.MAX_VALUE
        if (n == 1) return distSq(px[0], py[0], pz[0], playerPos.x, playerPos.y, playerPos.z)
        projectOntoPath(playerPos.x, playerPos.y, playerPos.z)
        return distSq(projX, projY, projZ, playerPos.x, playerPos.y, playerPos.z)
    }

    fun buildFrame(
        eyePos: GraphVec,
        lookAngle: GraphVec,
        playerEyeHeight: Double,
        startFromEye: Boolean,
        isUnderwater: Boolean,
        throughWalls: Boolean,
        nearWidth: Float = NEAR_LINE_WIDTH,
        farWidth: Float = FAR_LINE_WIDTH,
    ): PathRenderFrame {
        val tested = ArrayList<PathSegment>()
        val onTop = ArrayList<PathSegment>()

        fun emitLine(x1: Double, y1: Double, z1: Double, x2: Double, y2: Double, z2: Double, width: Float, depth: Boolean) {
            if (distSq(x1, y1, z1, x2, y2, z2) <= MIN_SEGMENT_SQ) return
            val segment = PathSegment(GraphVec(x1, y1, z1), GraphVec(x2, y2, z2), width)
            if (depth && !throughWalls) tested.add(segment) else onTop.add(segment)
        }

        val n = px.size
        if (n > 0) {
            val ax0 = anchorOriginX(eyePos.x, lookAngle.x, startFromEye)
            val ay0 = anchorOriginY(eyePos.y, lookAngle.y, playerEyeHeight, startFromEye)
            val az0 = anchorOriginZ(eyePos.z, lookAngle.z, startFromEye)
            val bezierDepth = !isUnderwater
            if (n == 1) {
                computeCurvePoints(ax0, ay0, az0, eyePos.x, eyePos.y, eyePos.z, px[0], py[0], pz[0], px[0] - eyePos.x, py[0] - eyePos.y, pz[0] - eyePos.z)
                for (step in 0 until BEZIER_SEGMENTS) {
                    val a = bezierScratch[step]
                    val b = bezierScratch[step + 1]
                    emitLine(a.x, a.y, a.z, b.x, b.y, b.z, nearWidth, bezierDepth)
                }
            } else {
                projectOntoPath(eyePos.x, eyePos.y, eyePos.z)
                if (findBezierEnd()) {
                    computeCurvePoints(ax0, ay0, az0, eyePos.x, eyePos.y, eyePos.z, curveEndX, curveEndY, curveEndZ, curveTanX, curveTanY, curveTanZ)
                    for (step in 0 until BEZIER_SEGMENTS) {
                        val a = bezierScratch[step]
                        val b = bezierScratch[step + 1]
                        emitLine(a.x, a.y, a.z, b.x, b.y, b.z, nearWidth, bezierDepth)
                    }
                    if (curveNextIdx < n) {
                        emitLine(curveEndX, curveEndY, curveEndZ, px[curveNextIdx], py[curveNextIdx], pz[curveNextIdx], nearWidth, bezierDepth && !pointPeek[curveNextIdx])
                        for (i in curveNextIdx until n - 1) {
                            emitLine(px[i], py[i], pz[i], px[i + 1], py[i + 1], pz[i + 1], nearWidth, !pointPeek[i] && !pointPeek[i + 1])
                        }
                    }
                }
            }

            val lastCenter = lastNodeCenter
            if (lastCenter != null) {
                emitLine(lastCenter.x, lastCenter.y, lastCenter.z, targetCenter.x, targetCenter.y, targetCenter.z, farWidth, !pointPeek[n - 1])
            }
        }

        return PathRenderFrame(tested, onTop)
    }

    fun render(
        context: LevelRenderContext,
        eyeX: Double,
        eyeY: Double,
        eyeZ: Double,
        lookX: Double,
        lookY: Double,
        lookZ: Double,
        playerEyeHeight: Double,
        colorArgb: Int,
        label: String?,
        startFromEye: Boolean,
        isUnderwater: Boolean,
        throughWalls: Boolean,
        lineWidth: Float,
    ) {
        val farWidth = (lineWidth * (FAR_LINE_WIDTH / NEAR_LINE_WIDTH)).coerceAtLeast(2f)
        val n = px.size
        val bezierDepth = !isUnderwater && !throughWalls
        var hasBezier = false
        var hasCurveToFar = false
        var curveToFarDepth = false
        var curveEndVec = Vec3.ZERO

        if (n > 0) {
            val ax0 = anchorOriginX(eyeX, lookX, startFromEye)
            val ay0 = anchorOriginY(eyeY, lookY, playerEyeHeight, startFromEye)
            val az0 = anchorOriginZ(eyeZ, lookZ, startFromEye)
            if (n == 1) {
                computeCurvePoints(ax0, ay0, az0, eyeX, eyeY, eyeZ, px[0], py[0], pz[0], px[0] - eyeX, py[0] - eyeY, pz[0] - eyeZ)
                hasBezier = true
                curveNextIdx = n
            } else {
                projectOntoPath(eyeX, eyeY, eyeZ)
                if (findBezierEnd()) {
                    computeCurvePoints(ax0, ay0, az0, eyeX, eyeY, eyeZ, curveEndX, curveEndY, curveEndZ, curveTanX, curveTanY, curveTanZ)
                    hasBezier = true
                    curveEndVec = bezierScratch[BEZIER_SEGMENTS]
                    if (curveNextIdx < n) {
                        hasCurveToFar = true
                        curveToFarDepth = bezierDepth && !pointPeek[curveNextIdx]
                    }
                }
            }
        }

        val camera = WorldRenderUtil.cameraPos(context)
        val camX = camera.x
        val camY = camera.y
        val camZ = camera.z
        val lastVec = lastNodeCenterVec
        val hasFinalConnector = n > 0 && lastVec != null && lastVec.distanceToSqr(targetCenterVec) > MIN_SEGMENT_SQ &&
            (distSq(lastVec.x, lastVec.y, lastVec.z, camX, camY, camZ) <= MAX_RENDER_DIST_SQ ||
                distSq(targetCenterVec.x, targetCenterVec.y, targetCenterVec.z, camX, camY, camZ) <= MAX_RENDER_DIST_SQ)
        val finalConnectorDepth = n > 0 && !throughWalls && !pointPeek[n - 1]

        if (!throughWalls) {
            WorldRenderUtil.drawGizmos(context, GizmoDepth.TESTED) {
                if (hasBezier && bezierDepth) {
                    for (step in 0 until BEZIER_SEGMENTS) {
                        val a = bezierScratch[step]
                        val b = bezierScratch[step + 1]
                        if (a.distanceToSqr(b) > MIN_SEGMENT_SQ) addLine(a, b, colorArgb, lineWidth)
                    }
                }
                if (hasCurveToFar && curveToFarDepth) {
                    val far = vec3s[curveNextIdx]
                    if (curveEndVec.distanceToSqr(far) > MIN_SEGMENT_SQ) addLine(curveEndVec, far, colorArgb, lineWidth)
                }
                if (hasBezier && curveNextIdx < n) {
                    for (i in curveNextIdx until n - 1) {
                        if (pointPeek[i] || pointPeek[i + 1]) continue
                        if (distSq(px[i], py[i], pz[i], camX, camY, camZ) > MAX_RENDER_DIST_SQ &&
                            distSq(px[i + 1], py[i + 1], pz[i + 1], camX, camY, camZ) > MAX_RENDER_DIST_SQ
                        ) continue
                        addLine(vec3s[i], vec3s[i + 1], colorArgb, lineWidth)
                    }
                }
                if (hasFinalConnector && finalConnectorDepth) {
                    addLine(lastVec, targetCenterVec, colorArgb, farWidth)
                }
            }
        }

        val targetX = floor(targetLocation.x).toInt()
        val targetY = floor(targetLocation.y).toInt()
        val targetZ = floor(targetLocation.z).toInt()
        val fill = ColorUtil.withAlpha(colorArgb, TARGET_FILL_ALPHA)

        WorldRenderUtil.drawGizmos(context, GizmoDepth.THROUGH_WALLS) {
            if (hasBezier && !bezierDepth) {
                for (step in 0 until BEZIER_SEGMENTS) {
                    val a = bezierScratch[step]
                    val b = bezierScratch[step + 1]
                    if (a.distanceToSqr(b) > MIN_SEGMENT_SQ) addLine(a, b, colorArgb, lineWidth)
                }
            }
            if (hasCurveToFar && !curveToFarDepth) {
                val far = vec3s[curveNextIdx]
                if (curveEndVec.distanceToSqr(far) > MIN_SEGMENT_SQ) addLine(curveEndVec, far, colorArgb, lineWidth)
            }
            if (hasBezier && curveNextIdx < n) {
                for (i in curveNextIdx until n - 1) {
                    if (!throughWalls && !pointPeek[i] && !pointPeek[i + 1]) continue
                    if (distSq(px[i], py[i], pz[i], camX, camY, camZ) > MAX_RENDER_DIST_SQ &&
                        distSq(px[i + 1], py[i + 1], pz[i + 1], camX, camY, camZ) > MAX_RENDER_DIST_SQ
                    ) continue
                    addLine(vec3s[i], vec3s[i + 1], colorArgb, lineWidth)
                }
            }
            if (hasFinalConnector && !finalConnectorDepth) {
                addLine(lastVec, targetCenterVec, colorArgb, farWidth)
            }
            WorldRenderUtil.emitBlockBox(this, targetX, targetY, targetZ, colorArgb, fill, lineWidth = 2f)
            if (!label.isNullOrBlank()) {
                val dist = remainingDistance.roundToInt()
                val text = if (dist > 0) "$label (${dist}m)" else label
                WorldRenderUtil.emitDistanceText(
                    this,
                    camera,
                    targetX + 0.5,
                    targetY + 1.6,
                    targetZ + 0.5,
                    text,
                    colorArgb,
                )
            }
        }
    }

    private fun computeCurvePoints(
        lineStartX: Double,
        lineStartY: Double,
        lineStartZ: Double,
        eyeX: Double,
        eyeY: Double,
        eyeZ: Double,
        endX: Double,
        endY: Double,
        endZ: Double,
        rawTanX: Double,
        rawTanY: Double,
        rawTanZ: Double,
    ) {
        val toX = endX - eyeX
        val toY = endY - eyeY
        val toZ = endZ - eyeZ
        val toLen = sqrt(toX * toX + toY * toY + toZ * toZ)
        val dirX = if (toLen > 1e-6) toX / toLen else 0.0
        val dirY = if (toLen > 1e-6) toY / toLen else 0.0
        val dirZ = if (toLen > 1e-6) toZ / toLen else 0.0

        val horiz = sqrt(toX * toX + toZ * toZ)
        val vertical = abs(toY)
        val verticalBlend = if (vertical > 0.5 && horiz < vertical * 0.5) {
            (1.0 - horiz / (vertical * 0.5)).coerceIn(0.0, 1.0)
        } else 0.0
        val anchorDist = ANCHOR_FORWARD_DIST * (1.0 - 0.7 * verticalBlend)
        val ctrlScale = CONTROL_POINT_SCALE * (1.0 - 0.5 * verticalBlend)

        val ax = lineStartX + dirX * anchorDist
        val ay = lineStartY + dirY * anchorDist
        val az = lineStartZ + dirZ * anchorDist

        val tanLen = sqrt(rawTanX * rawTanX + rawTanY * rawTanY + rawTanZ * rawTanZ)
        val tx = if (tanLen > 1e-6) rawTanX / tanLen else dirX
        val ty = if (tanLen > 1e-6) rawTanY / tanLen else dirY
        val tz = if (tanLen > 1e-6) rawTanZ / tanLen else dirZ

        val scale = dist(ax, ay, az, endX, endY, endZ) * ctrlScale
        val cx = endX - tx * scale
        val cy = endY - ty * scale
        val cz = endZ - tz * scale

        for (step in 0..BEZIER_SEGMENTS) {
            val t = step.toDouble() / BEZIER_SEGMENTS
            val u = 1.0 - t
            val uu = u * u
            val twoUt = 2.0 * u * t
            val tt = t * t
            bezierScratch[step] = Vec3(
                uu * ax + twoUt * cx + tt * endX,
                uu * ay + twoUt * cy + tt * endY,
                uu * az + twoUt * cz + tt * endZ,
            )
        }
    }

    private fun walkTangent(startPathIdx: Int, sx: Double, sy: Double, sz: Double) {
        val n = px.size
        var remaining = TANGENT_LOOKAHEAD
        var prevX = sx
        var prevY = sy
        var prevZ = sz
        for (i in startPathIdx until n) {
            val nx = px[i]
            val ny = py[i]
            val nz = pz[i]
            val d = dist(prevX, prevY, prevZ, nx, ny, nz)
            if (d >= remaining && d > 1e-6) {
                val ratio = remaining / d
                val lx = prevX + (nx - prevX) * ratio - sx
                val ly = prevY + (ny - prevY) * ratio - sy
                val lz = prevZ + (nz - prevZ) * ratio - sz
                val len = sqrt(lx * lx + ly * ly + lz * lz)
                if (len > 1e-6) {
                    curveTanX = lx / len
                    curveTanY = ly / len
                    curveTanZ = lz / len
                    return
                }
            }
            remaining -= d
            prevX = nx
            prevY = ny
            prevZ = nz
        }
        val dx = prevX - sx
        val dy = prevY - sy
        val dz = prevZ - sz
        val lenSq = dx * dx + dy * dy + dz * dz
        if (lenSq > 0.0001) {
            val inv = 1.0 / sqrt(lenSq)
            curveTanX = dx * inv
            curveTanY = dy * inv
            curveTanZ = dz * inv
        } else if (n >= 2) {
            val lx = px[n - 1] - px[n - 2]
            val ly = py[n - 1] - py[n - 2]
            val lz = pz[n - 1] - pz[n - 2]
            val len = sqrt(lx * lx + ly * ly + lz * lz)
            if (len > 1e-6) {
                curveTanX = lx / len
                curveTanY = ly / len
                curveTanZ = lz / len
            } else {
                curveTanX = 0.0
                curveTanY = 0.0
                curveTanZ = 0.0
            }
        }
    }

    private fun findBezierEnd(): Boolean {
        val n = px.size
        var totalDist = 0.0
        var found = false
        var segStartX = projX
        var segStartY = projY
        var segStartZ = projZ

        for (i in projNextIdx until n) {
            val segEndX = px[i]
            val segEndY = py[i]
            val segEndZ = pz[i]
            val segLen = dist(segStartX, segStartY, segStartZ, segEndX, segEndY, segEndZ)
            val remaining = nearCurveLength - totalDist
            if (segLen >= remaining && segLen > 1e-6) {
                val ratio = remaining / segLen
                curveEndX = segStartX + (segEndX - segStartX) * ratio
                curveEndY = segStartY + (segEndY - segStartY) * ratio
                curveEndZ = segStartZ + (segEndZ - segStartZ) * ratio
                walkTangent(i, curveEndX, curveEndY, curveEndZ)
                curveNextIdx = i
                return true
            }
            totalDist += segLen
            if (segLen > 1e-6 || !found) {
                curveEndX = segEndX
                curveEndY = segEndY
                curveEndZ = segEndZ
                if (segLen > 1e-6) {
                    val inv = 1.0 / segLen
                    curveTanX = (segEndX - segStartX) * inv
                    curveTanY = (segEndY - segStartY) * inv
                    curveTanZ = (segEndZ - segStartZ) * inv
                }
                curveNextIdx = i
                found = true
            }
            segStartX = segEndX
            segStartY = segEndY
            segStartZ = segEndZ
        }
        return found
    }

    private fun projectOntoPath(ex: Double, ey: Double, ez: Double) {
        val lastSeg = px.size - 2
        var bestDistSq = Double.MAX_VALUE
        var bestX = px[0]
        var bestY = py[0]
        var bestZ = pz[0]
        var bestNextIdx = 1

        fun scanRange(from: Int, to: Int) {
            for (i in from..to) {
                val ax = px[i]
                val ay = py[i]
                val az = pz[i]
                val sx = px[i + 1] - ax
                val sy = py[i + 1] - ay
                val sz = pz[i + 1] - az
                val dp = sx * sx + sy * sy + sz * sz
                val t = if (dp > 0.0) {
                    (((ex - ax) * sx + (ey - ay) * sy + (ez - az) * sz) / dp).coerceIn(0.0, 1.0)
                } else 0.0
                val qx = ax + sx * t
                val qy = ay + sy * t
                val qz = az + sz * t
                val dSq = distSq(ex, ey, ez, qx, qy, qz)
                if (dSq < bestDistSq) {
                    bestDistSq = dSq
                    bestX = qx
                    bestY = qy
                    bestZ = qz
                    bestNextIdx = i + 1
                }
            }
        }

        val winStart = max(0, cachedClosestIdx - LOCAL_WINDOW_BACK)
        val winEnd = min(lastSeg, cachedClosestIdx + LOCAL_WINDOW_FWD)
        scanRange(winStart, winEnd)

        if (bestDistSq > FULL_SCAN_THRESHOLD_SQ && (winStart > 0 || winEnd < lastSeg)) {
            if (winStart > 0) scanRange(0, winStart - 1)
            if (winEnd < lastSeg) scanRange(winEnd + 1, lastSeg)
        }

        projX = bestX
        projY = bestY
        projZ = bestZ
        projNextIdx = bestNextIdx
        cachedClosestIdx = bestNextIdx - 1
    }

    companion object {
        const val SUBDIVISION_STEP = 0.5
        const val STRAIGHT_STEP = 4.0
        const val CORNER_FILLET_DIST = 2.5
        const val CURVE_RADIUS = 8.0
        const val ANCHOR_Y_OFFSET = -1.0
        const val ANCHOR_FORWARD_DIST = 0.7
        const val CONTROL_POINT_SCALE = 0.5
        const val TANGENT_LOOKAHEAD = 1.5
        const val NEAR_LINE_WIDTH = 6f
        const val FAR_LINE_WIDTH = 4f
        const val PEEK_DISTANCE = 4.0
        const val STANDING_EYE_HEIGHT = 1.62
        const val BEZIER_SEGMENTS = 30
        const val MAX_RENDER_DIST = 160.0
        private const val MAX_RENDER_DIST_SQ = MAX_RENDER_DIST * MAX_RENDER_DIST
        private const val TARGET_FILL_ALPHA = 0x38
        private const val MIN_SEGMENT_SQ = 1e-8
        private const val WATER_SCAN_DIST_SQ = 150.0 * 150.0
        private const val LOCAL_WINDOW_BACK = 12
        private const val LOCAL_WINDOW_FWD = 18
        private const val FULL_SCAN_THRESHOLD_SQ = 16.0
        private const val OCCLUDED_RECOVERY_DIST = 12.0
        private const val ELEVATION_JUMP_LIMIT = 1.8
        private const val MIN_ELEVATION_CURVE = 1.5
        private const val STRAIGHT_COS_THRESHOLD = 0.992
        private const val KNOT_EPS = 1e-4

        private fun distSq(x1: Double, y1: Double, z1: Double, x2: Double, y2: Double, z2: Double): Double {
            val dx = x2 - x1
            val dy = y2 - y1
            val dz = z2 - z1
            return dx * dx + dy * dy + dz * dz
        }

        private fun dist(x1: Double, y1: Double, z1: Double, x2: Double, y2: Double, z2: Double): Double =
            sqrt(distSq(x1, y1, z1, x2, y2, z2))

        private fun anchorOriginX(eyeX: Double, lookX: Double, startFromEye: Boolean): Double =
            if (startFromEye) eyeX + lookX * 2.0 else eyeX

        private fun anchorOriginY(eyeY: Double, lookY: Double, playerEyeHeight: Double, startFromEye: Boolean): Double =
            if (startFromEye) eyeY + lookY * 2.0 else (eyeY - playerEyeHeight + STANDING_EYE_HEIGHT + ANCHOR_Y_OFFSET)

        private fun anchorOriginZ(eyeZ: Double, lookZ: Double, startFromEye: Boolean): Double =
            if (startFromEye) eyeZ + lookZ * 2.0 else eyeZ

        internal fun centripetalCatmullRomPoint(p0: GraphVec, p1: GraphVec, p2: GraphVec, p3: GraphVec, u: Double): GraphVec {
            val d01 = max(p0.distance(p1), KNOT_EPS).pow(0.5)
            val d12 = max(p1.distance(p2), KNOT_EPS).pow(0.5)
            val d23 = max(p2.distance(p3), KNOT_EPS).pow(0.5)
            val t0 = 0.0
            val t1 = d01
            val t2 = t1 + d12
            val t3 = t2 + d23
            val t = t1 + u * (t2 - t1)

            val a1 = lerp(p0, p1, (t - t0) / (t1 - t0))
            val a2 = lerp(p1, p2, (t - t1) / (t2 - t1))
            val a3 = lerp(p2, p3, (t - t2) / (t3 - t2))
            val b1 = lerp(a1, a2, (t - t0) / (t2 - t0))
            val b2 = lerp(a2, a3, (t - t1) / (t3 - t1))
            return lerp(b1, b2, (t - t1) / (t2 - t1))
        }

        private fun lerp(a: GraphVec, b: GraphVec, t: Double): GraphVec =
            GraphVec(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.z + (b.z - a.z) * t)

        private fun isSteepVertical(a: GraphVec, b: GraphVec): Boolean {
            val dy = abs(b.y - a.y)
            if (dy <= 1.5) return false
            val horiz = sqrt((b.x - a.x) * (b.x - a.x) + (b.z - a.z) * (b.z - a.z))
            return dy > horiz * 1.4
        }

        internal fun subdividePositions(
            positions: List<GraphVec>,
            hardBreaks: BooleanArray = BooleanArray(max(0, positions.size - 1)),
        ): List<GraphVec> = subdivideWithOwners(positions, hardBreaks).first

        private fun subdivideWithOwners(
            positions: List<GraphVec>,
            hardBreaks: BooleanArray,
        ): Pair<List<GraphVec>, IntArray> {
            if (positions.size < 2) return positions to IntArray(positions.size) { it }
            val anchored = ArrayList<GraphVec>(positions.size * 2)
            val anchoredBreaks = ArrayList<Boolean>(positions.size * 2)
            val anchoredOwners = ArrayList<Int>(positions.size * 2)
            anchored.add(positions.first())
            anchoredOwners.add(0)

            for (i in 0 until positions.lastIndex) {
                val p1 = positions[i]
                val p2 = positions[i + 1]
                val segLen = p1.distance(p2)
                if (segLen <= 1e-6) continue
                val hard = hardBreaks.getOrElse(i) { false } || segLen > IslandGraph.TELEPORT_EDGE_DIST || isSteepVertical(p1, p2)
                if (!hard && segLen > CORNER_FILLET_DIST * 2.5) {
                    val t = CORNER_FILLET_DIST / segLen
                    anchoredBreaks.add(false)
                    anchored.add(lerp(p1, p2, t))
                    anchoredOwners.add(i)
                    anchoredBreaks.add(false)
                    anchored.add(lerp(p1, p2, 1.0 - t))
                    anchoredOwners.add(i)
                    anchoredBreaks.add(false)
                    anchored.add(p2)
                    anchoredOwners.add(i + 1)
                } else {
                    anchoredBreaks.add(hard)
                    anchored.add(p2)
                    anchoredOwners.add(i + 1)
                }
            }

            val result = ArrayList<GraphVec>(anchored.size * 3)
            val owners = ArrayList<Int>(anchored.size * 3)
            result.add(anchored.first())
            owners.add(0)

            for (i in 0 until anchored.lastIndex) {
                val p1 = anchored[i]
                val p2 = anchored[i + 1]
                val segLen = p1.distance(p2)
                if (segLen <= 1e-6) continue

                val hard = anchoredBreaks[i] || segLen > IslandGraph.TELEPORT_EDGE_DIST || isSteepVertical(p1, p2)
                val prevHard = i == 0 || anchoredBreaks[i - 1] || isSteepVertical(anchored[i - 1], p1)
                val nextHard = i == anchored.lastIndex - 1 || anchoredBreaks[i + 1] || isSteepVertical(p2, anchored[i + 2])

                val p0 = if (prevHard) p1 else anchored[i - 1]
                val p3 = if (nextHard) p2 else anchored[i + 2]

                val dir = (p2 - p1).normalize()
                val cosIn = if (prevHard) 1.0 else (p1 - p0).normalize().dot(dir)
                val cosOut = if (nextHard) 1.0 else dir.dot((p3 - p2).normalize())
                val straight = hard || (cosIn >= STRAIGHT_COS_THRESHOLD && cosOut >= STRAIGHT_COS_THRESHOLD)

                val stepSize = when {
                    hard -> max(STRAIGHT_STEP * 2.0, segLen / 6.0)
                    straight -> STRAIGHT_STEP
                    else -> SUBDIVISION_STEP
                }
                val steps = ceil(segLen / stepSize).toInt().coerceAtLeast(1)
                val owner = anchoredOwners[i + 1]
                if (straight) {
                    for (step in 1..steps) {
                        result.add(lerp(p1, p2, step.toDouble() / steps))
                        owners.add(owner)
                    }
                } else {
                    for (step in 1..steps) {
                        result.add(centripetalCatmullRomPoint(p0, p1, p2, p3, step.toDouble() / steps))
                        owners.add(owner)
                    }
                }
            }
            return result to IntArray(owners.size) { owners[it] }
        }
    }
}
