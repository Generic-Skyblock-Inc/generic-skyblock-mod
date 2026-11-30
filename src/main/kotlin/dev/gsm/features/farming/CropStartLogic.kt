package dev.gsm.features.farming

import dev.gsm.features.farming.GardenSuiteLogic.Crop
import java.util.EnumMap

internal object CropStartLogic {
    enum class Mode(val label: String, val showsStart: Boolean, val showsLastFarmed: Boolean) {
        START("start", true, false),
        LAST_FARMED("last farmed", false, true),
        BOTH("both", true, true),
    }

    fun withFirstStart(starts: Map<String, BlockSpot>, crop: Crop, at: BlockSpot): Map<String, BlockSpot>? =
        if (crop.name in starts) null else starts + (crop.name to at)

    fun distanceSq(spot: BlockSpot, x: Double, y: Double, z: Double): Double {
        val dx = spot.x + 0.5 - x
        val dy = spot.y - y
        val dz = spot.z + 0.5 - z
        return dx * dx + dy * dy + dz * dz
    }
}

internal class LastFarmedSpots(private val revealDistance: Double) {
    private class Spot(val at: BlockSpot, var revealed: Boolean)

    private val spots = EnumMap<Crop, Spot>(Crop::class.java)

    fun farmed(crop: Crop, at: BlockSpot) {
        spots[crop] = Spot(at, revealed = false)
    }

    fun shown(crop: Crop, x: Double, y: Double, z: Double): BlockSpot? {
        val spot = spots[crop] ?: return null
        if (!spot.revealed && CropStartLogic.distanceSq(spot.at, x, y, z) >= revealDistance * revealDistance) spot.revealed = true
        return spot.at.takeIf { spot.revealed }
    }

    fun clear() = spots.clear()
}
