package dev.gsm.features.dungeons

import dev.gsm.features.dungeons.SecretWaypointLogic.SecretType
import kotlinx.serialization.Serializable

@Serializable
internal data class SecretSpot(val type: SecretType, val pos: RoomPos, val misses: Int = 0)

internal class SecretMemory(saved: Map<String, List<SecretSpot>> = emptyMap()) {
    class Sighting(val type: SecretType, val pos: RoomPos, val settled: Boolean)

    private data class VisitKey(val room: String, val type: SecretType, val pos: RoomPos)

    private class Visit {
        var seen = false
        var gone = false
        var sightRange = NEAR_RANGE
        var missingSince: Long? = null
        private var visible = false

        fun sighted(distance: Double) {
            seen = true
            visible = true
            gone = false
            sightRange = maxOf(sightRange, distance)
            missingSince = null
        }

        fun turnedOutGone(distance: Double, tick: Long): Boolean {
            val justVanished = visible
            visible = false
            if (gone) return false
            if (justVanished && distance <= PICKUP_RANGE) {
                gone = true
                return true
            }
            if (distance > sightRange) {
                missingSince = null
                return false
            }
            val since = missingSince ?: tick.also { missingSince = it }
            gone = tick - since >= MISSING_TICKS
            return gone
        }
    }

    private val spots = saved.toMutableMap()
    private val visits = mutableMapOf<VisitKey, Visit>()
    private var lastRoom: String? = null

    var unsaved = false
        private set
    val saved: Map<String, List<SecretSpot>> get() = spots.toMap()

    fun markSaved() {
        unsaved = false
    }

    fun endRun() {
        visits.clear()
        lastRoom = null
    }

    fun outOfSight(
        room: String,
        sightings: List<Sighting>,
        tick: Long,
        roomDone: Boolean,
        distanceTo: (RoomPos) -> Double,
    ): List<SecretSpot> {
        if (room != lastRoom) {
            lastRoom = room
            visits.values.forEach { it.missingSince = null }
        }
        val known = spots[room].orEmpty()
        val unmatched = known.toMutableList()
        val sighted = mutableListOf<SecretSpot>()
        for (sighting in sightings) {
            val match = unmatched
                .filter { it.type == sighting.type && it.pos.distanceSquared(sighting.pos) <= matchDistanceSq(it.type) }
                .minByOrNull { it.pos.distanceSquared(sighting.pos) }
            val spot = when {
                match != null -> match.copy(misses = 0)
                sighting.settled -> SecretSpot(sighting.type, sighting.pos)
                else -> continue
            }
            unmatched.remove(match)
            visit(room, spot).sighted(distanceTo(spot.pos))
            sighted += spot
        }
        val missing = if (roomDone) unmatched else unmatched.mapNotNull { spot ->
            val visit = visit(room, spot)
            val missed = visit.turnedOutGone(distanceTo(spot.pos), tick) && !visit.seen
            if (missed) spot.copy(misses = spot.misses + 1).takeIf { it.misses < MAX_MISSES } else spot
        }
        val updated = sighted + missing
        if (updated.toSet() != known.toSet()) {
            spots[room] = updated
            unsaved = true
        }
        return if (roomDone) emptyList() else missing.filterNot { visit(room, it).gone }
    }

    private fun visit(room: String, spot: SecretSpot) = visits.getOrPut(VisitKey(room, spot.type, spot.pos), ::Visit)

    private fun matchDistanceSq(type: SecretType) = when (type) {
        SecretType.BAT -> BAT_MATCH_DISTANCE_SQ
        SecretType.ITEM -> ITEM_MATCH_DISTANCE_SQ
        else -> 0
    }

    private companion object {
        const val NEAR_RANGE = 4.0
        const val PICKUP_RANGE = 6.0
        const val MISSING_TICKS = 40L
        const val MAX_MISSES = 3
        const val BAT_MATCH_DISTANCE_SQ = 64
        const val ITEM_MATCH_DISTANCE_SQ = 2
    }
}
