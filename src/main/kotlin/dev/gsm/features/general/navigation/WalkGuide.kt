package dev.gsm.features.general.navigation

import kotlin.math.floor

internal class WalkGuide(
    private val probe: WalkProbe,
    private val profile: MovementProfile,
    playerBlock: GraphVec,
    private val stops: List<GraphVec>,
    private val breaks: BooleanArray = BooleanArray(0),
    previous: WalkTrail? = null,
    private val everyStop: Boolean = false,
) {
    private var route = plan(playerBlock, 0)
    val trail = previous?.also { it.show(route.line, keepProgress = false) } ?: WalkTrail(route.line, staysNear = everyStop)
    private var lastRejoin: GraphVec? = null

    var rejoined = false
        private set

    private fun plan(from: GraphVec, nextStop: Int) =
        WalkRoute(probe, profile, from, stops.drop(nextStop), breaks, everyStop).also { it.prepare(FIRST_LENGTH, FIRST_NANOS) }

    fun restart(feet: GraphVec, nextStop: Int) {
        lastRejoin = feet
        route = plan(headBlock(feet), nextStop)
        trail.show(route.line, keepProgress = false)
    }

    fun update(feet: GraphVec, onGround: Boolean, nextStop: Int = 0) {
        probe.refresh()
        val block = headBlock(feet)
        if (!route.started) route.origin = block
        if (!route.finished && route.walkedLength < trail.progress + KEEP_AHEAD && route.extend()) trail.show(route.line, keepProgress = true)
        trail.check(probe)
        if (!onGround || !trail.blocked && trail.strayed < STRAY_DISTANCE) return
        if (lastRejoin?.let { it.distanceSq(feet) < REJOIN_MOVE * REJOIN_MOVE } == true) return
        lastRejoin = feet
        if (everyStop) return restart(feet, nextStop)
        if (route.rejoin(block, trail.progress)) {
            rejoined = true
            trail.show(route.line, keepProgress = false)
        }
    }

    companion object {
        private const val FIRST_LENGTH = 64.0
        private const val FIRST_NANOS = 6_000_000L
        private const val KEEP_AHEAD = 96.0
        private const val STRAY_DISTANCE = 3.0
        private const val REJOIN_MOVE = 2.0

        fun headBlock(feet: GraphVec) = GraphVec(floor(feet.x), floor(feet.y + 0.01) + 1, floor(feet.z))
    }
}
