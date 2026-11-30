package dev.gsm.features.dungeons.boss

import dev.gsm.features.dungeons.DungeonFloor
import dev.gsm.util.formatCoins
import dev.gsm.util.stripFormatting
import kotlin.math.roundToLong

internal object BossBarHealth {
    private data class MaxHealth(val normal: Double, val master: Double)

    private val bosses = mapOf(
        "Thorn" to MaxHealth(4.0, 6.0),
        "Maxor" to MaxHealth(100_000_000.0, 800_000_000.0),
        "Storm" to MaxHealth(400_000_000.0, 1_000_000_000.0),
        "Goldor" to MaxHealth(750_000_000.0, 1_200_000_000.0),
        "Necron" to MaxHealth(1_000_000_000.0, 1_400_000_000.0),
    )

    fun maxHealth(barName: String, floor: DungeonFloor): Double? {
        val health = bosses[stripFormatting(barName).trim()] ?: return null
        return if (floor.name.startsWith("M")) health.master else health.normal
    }

    fun label(barName: String, progress: Float, floor: DungeonFloor): String? {
        if (!progress.isFinite()) return null
        val max = maxHealth(barName, floor) ?: return null
        val current = (progress.coerceIn(0f, 1f) * max).roundToLong().toDouble()
        return "${formatCoins(current)}/${formatCoins(max)}❤"
    }
}
