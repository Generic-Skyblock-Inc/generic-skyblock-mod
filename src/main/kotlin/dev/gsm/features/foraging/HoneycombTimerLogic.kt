package dev.gsm.features.foraging

import dev.gsm.features.farming.FarmingStatsLogic
import dev.gsm.features.farming.GardenSuiteLogic
import dev.gsm.util.JsonFiles
import dev.gsm.util.stripFormatting
import kotlinx.serialization.Serializable
import java.nio.file.Path
import kotlin.math.abs

internal object HoneycombTimerLogic {
    const val COLLECT_RANGE = 10.0
    private const val RESYNC_TOLERANCE_MS = 5_000L
    private const val STUCK_TIMER = "1s"
    private val critterTimer = Regex("""Critter in:\s*(.+?)\s*$""")

    @Serializable
    data class Honeycomb(val island: String, val x: Int, val y: Int, val z: Int, val readyAt: Long, val notified: Boolean = false) {
        fun at(island: String, x: Int, y: Int, z: Int): Boolean = this.island == island && this.x == x && this.y == y && this.z == z
    }

    fun critterMillis(name: String): Long? {
        val timer = critterTimer.find(stripFormatting(name))?.groupValues?.get(1) ?: return null
        if (timer == STUCK_TIMER) return null
        return GardenSuiteLogic.duration(timer)
    }

    fun record(honeycombs: List<Honeycomb>, island: String, x: Int, y: Int, z: Int, readyAt: Long, now: Long): List<Honeycomb> {
        val index = honeycombs.indexOfFirst { it.at(island, x, y, z) }
        if (index < 0) return honeycombs + Honeycomb(island, x, y, z, readyAt)
        val known = honeycombs[index]
        if (abs(known.readyAt - readyAt) < RESYNC_TOLERANCE_MS) return honeycombs
        val updated = known.copy(readyAt = readyAt, notified = known.notified && readyAt <= now)
        return honeycombs.toMutableList().also { it[index] = updated }
    }

    fun due(honeycombs: List<Honeycomb>, now: Long): List<Honeycomb> = honeycombs.filter { !it.notified && it.readyAt <= now }

    fun markNotified(honeycombs: List<Honeycomb>, notified: List<Honeycomb>): List<Honeycomb> =
        honeycombs.map { if (it in notified) it.copy(notified = true) else it }

    fun collected(honeycombs: List<Honeycomb>, island: String, x: Double, y: Double, z: Double): List<Honeycomb> =
        honeycombs.filterNot { comb ->
            comb.notified && comb.island == island && squaredDistance(comb, x, y, z) <= COLLECT_RANGE * COLLECT_RANGE
        }

    fun number(honeycombs: List<Honeycomb>, honeycomb: Honeycomb): Int =
        honeycombs.filter { it.island == honeycomb.island }.indexOf(honeycomb) + 1

    fun label(number: Int, readyAt: Long, now: Long): String {
        val left = readyAt - now
        return "#$number: ${if (left <= 0) "ready" else FarmingStatsLogic.span(left)}"
    }

    fun readyMessage(number: Int, islandName: String): String = "honeycomb #$number on ${islandName.lowercase()} is ready"

    private fun squaredDistance(comb: Honeycomb, x: Double, y: Double, z: Double): Double {
        val dx = comb.x + 0.5 - x
        val dy = comb.y + 0.5 - y
        val dz = comb.z + 0.5 - z
        return dx * dx + dy * dy + dz * dz
    }
}

internal class HoneycombStore(private val path: Path) {
    fun load(): List<HoneycombTimerLogic.Honeycomb> = JsonFiles.readRecoverable(path) { content, _ ->
        JsonFiles.prettyJson.decodeFromString<List<HoneycombTimerLogic.Honeycomb>>(content)
    }.orEmpty()

    fun save(honeycombs: List<HoneycombTimerLogic.Honeycomb>) {
        JsonFiles.writeAtomic(path, "gsm-honeycombs-", JsonFiles.prettyJson.encodeToString(honeycombs))
    }
}
