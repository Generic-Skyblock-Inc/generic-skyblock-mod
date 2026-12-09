package dev.gsm.features.mining

import dev.gsm.features.hud.SackParser
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting
import kotlin.math.pow

internal object GemstoneTrackerLogic {
    enum class Tier(val label: String) {
        ROUGH("Rough"), FLAWED("Flawed"), FINE("Fine"), FLAWLESS("Flawless");

        fun marketId(gem: String): String = "${name}_${gem.uppercase()}_GEM"

        fun unitsOf(lower: Tier): Double = CRAFT_RATIO.pow(ordinal - lower.ordinal)
    }

    data class Gain(val gem: String, val tier: Tier, val amount: Long)

    private const val CRAFT_RATIO = 80.0
    const val IDLE_TIMEOUT_MS = 90_000L
    private val pristine = Regex("""PRISTINE! You found \S+ Flawed (\w+) Gemstone x([\d,]+)!""")
    private val roughSackItem = Regex("""Rough (\w+) Gemstone""")

    fun pristine(raw: String): Gain? {
        val match = pristine.matchEntire(stripFormatting(raw).trim()) ?: return null
        val amount = SkyBlockNumbers.parseGroupedLong(match.groupValues[2])?.takeIf { it > 0 } ?: return null
        return Gain(match.groupValues[1], Tier.FLAWED, amount)
    }

    fun sackGains(changes: List<SackParser.Change>): List<Gain> = changes.mapNotNull { change ->
        if (change.delta <= 0) return@mapNotNull null
        val gem = roughSackItem.matchEntire(change.name)?.groupValues?.get(1) ?: return@mapNotNull null
        Gain(gem, Tier.ROUGH, change.delta)
    }

    class Session {
        private val roughUnits = linkedMapOf<String, Double>()
        private val pristineUnits = linkedMapOf<String, Double>()
        private var lastGainAt: Long? = null

        var pristineProcs = 0
            private set

        var uptimeMs = 0L
            private set

        val isEmpty: Boolean get() = roughUnits.isEmpty()

        fun addSack(gain: Gain, now: Long) = add(gain, now, SACK_REPORT_MS)

        fun addPristine(gain: Gain, now: Long) {
            add(gain, now, reportedOverMs = 0)
            pristineUnits.addUnits(gain)
            pristineProcs++
        }

        private fun add(gain: Gain, now: Long, reportedOverMs: Long) {
            val last = lastGainAt
            uptimeMs += if (last != null && now - last in 0..IDLE_TIMEOUT_MS) now - last else reportedOverMs
            lastGainAt = now
            roughUnits.addUnits(gain)
        }

        fun value(sellAs: Tier, price: (String) -> Double?): Double = valueOf(roughUnits, sellAs, price)

        fun pristineValue(sellAs: Tier, price: (String) -> Double?): Double = valueOf(pristineUnits, sellAs, price)

        private fun MutableMap<String, Double>.addUnits(gain: Gain) {
            this[gain.gem] = (this[gain.gem] ?: 0.0) + gain.amount * gain.tier.unitsOf(Tier.ROUGH)
        }

        private fun valueOf(units: Map<String, Double>, sellAs: Tier, price: (String) -> Double?): Double =
            units.entries.sumOf { (gem, amount) ->
                val each = price(sellAs.marketId(gem)) ?: return@sumOf 0.0
                amount / sellAs.unitsOf(Tier.ROUGH) * each
            }

        fun hourly(value: Double): Double? = if (uptimeMs < MIN_UPTIME_MS) null else value / uptimeMs * HOUR_MS

        fun idle(now: Long): Boolean = lastGainAt?.let { now - it > IDLE_TIMEOUT_MS } ?: true

        fun reset() {
            roughUnits.clear()
            pristineUnits.clear()
            pristineProcs = 0
            lastGainAt = null
            uptimeMs = 0
        }
    }

    private const val SACK_REPORT_MS = 30_000L
    private const val MIN_UPTIME_MS = 10_000L
    private const val HOUR_MS = 3_600_000.0
}
