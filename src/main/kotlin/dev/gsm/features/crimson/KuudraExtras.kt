package dev.gsm.features.crimson

import dev.gsm.features.crimson.KuudraChestProfit.Chest
import dev.gsm.util.stripFormatting

internal enum class PreSpot(val label: String, private val x: Double, private val y: Double, private val z: Double, private val range: Double) {
    TRIANGLE("Triangle", -67.5, 77.0, -122.5, 15.0),
    X("X", -142.5, 77.0, -151.0, 30.0),
    EQUALS("Equals", -65.5, 76.0, -87.5, 15.0),
    SLASH("Slash", -113.5, 77.0, -68.5, 15.0);

    companion object {
        fun at(x: Double, y: Double, z: Double): PreSpot? = entries.firstOrNull { spot ->
            val dx = spot.x - x
            val dy = spot.y - y
            val dz = spot.z - z
            dx * dx + dy * dy + dz * dz < spot.range * spot.range
        }
    }
}

internal object CratePriority {
    private const val X_CANNON = "grab x cannon"
    private const val SHOP = "grab shop"
    private const val PULL_SQUARE = "pull square, grab shop"

    private fun squareOn(pile: String) = "grab square, place on $pile"

    fun advice(pre: PreSpot, missing: PearlLineup): String = when (missing) {
        PearlLineup.SHOP -> when (pre) {
            PreSpot.TRIANGLE, PreSpot.X -> X_CANNON
            PreSpot.EQUALS, PreSpot.SLASH -> squareOn("shop")
        }
        PearlLineup.TRIANGLE -> when (pre) {
            PreSpot.TRIANGLE -> PULL_SQUARE
            PreSpot.X, PreSpot.EQUALS -> X_CANNON
            PreSpot.SLASH -> squareOn("triangle")
        }
        PearlLineup.EQUALS -> when (pre) {
            PreSpot.TRIANGLE, PreSpot.X -> X_CANNON
            PreSpot.EQUALS -> PULL_SQUARE
            PreSpot.SLASH -> squareOn("equals")
        }
        PearlLineup.SLASH -> when (pre) {
            PreSpot.TRIANGLE -> squareOn("slash")
            PreSpot.X, PreSpot.EQUALS -> X_CANNON
            PreSpot.SLASH -> PULL_SQUARE
        }
        PearlLineup.SQUARE -> when (pre) {
            PreSpot.TRIANGLE, PreSpot.EQUALS -> SHOP
            PreSpot.X, PreSpot.SLASH -> X_CANNON
        }
        PearlLineup.X_CANNON -> when (pre) {
            PreSpot.TRIANGLE, PreSpot.EQUALS -> SHOP
            PreSpot.X, PreSpot.SLASH -> squareOn("x cannon")
        }
        PearlLineup.X -> when (pre) {
            PreSpot.TRIANGLE, PreSpot.EQUALS -> X_CANNON
            PreSpot.X -> PULL_SQUARE
            PreSpot.SLASH -> squareOn("x")
        }
    }
}

internal object KuudraBuildPiles {
    private val pileProgress = Regex("""^PROGRESS: (\d{1,3})%$""")

    fun percent(name: String): Int? =
        pileProgress.matchEntire(stripFormatting(name).trim())?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 0..100 }
}

internal object KuudraSupplyTimes {
    fun chatLine(pickup: KuudraTracker.SupplyPickup, time: String): String = "${pickup.player} supply ${pickup.count}/6 at $time"

    fun partyLine(pickup: KuudraTracker.SupplyPickup, time: String): String = "supply ${pickup.count}/6 at $time"
}

internal object KuudraTiers {
    private val areaTier = Regex("""Kuudra's Hollow \(T([1-5])\)""", RegexOption.IGNORE_CASE)

    fun fromArea(area: String?): KuudraChestProfit.Key? {
        val tier = area?.let { areaTier.find(stripFormatting(it))?.groupValues?.get(1)?.toIntOrNull() } ?: return null
        return KuudraChestProfit.Key.entries[tier - 1]
    }
}

internal object VesuviusMenu {
    enum class LootState { UNOPENED, OPENED }

    private const val HOLLOW = "Kuudra's Hollow"
    private const val RUN_MENU_PREFIX = "Kuudra - "
    private val tierLabels = mapOf("Hot Tier" to "T2", "Burning Tier" to "T3", "Fiery Tier" to "T4", "Infernal Tier" to "T5")

    fun isLootMenu(title: String): Boolean = "Vesuvius" in stripFormatting(title)

    fun isRunMenu(title: String): Boolean = stripFormatting(title).trim().startsWith(RUN_MENU_PREFIX)

    fun runTier(title: String): KuudraChestProfit.Key? {
        val plain = stripFormatting(title).trim()
        if (!plain.startsWith(RUN_MENU_PREFIX)) return null
        val tier = plain.removePrefix(RUN_MENU_PREFIX).substringBefore(' ')
        return KuudraChestProfit.Key.entries.firstOrNull { it.name.equals(tier, ignoreCase = true) }
    }

    fun lootState(name: String, lore: List<String>): LootState? {
        if (stripFormatting(name).trim() != HOLLOW) return null
        val lines = lore.map { stripFormatting(it).trim() }
        return when {
            lines.any { it.startsWith("Chests expire ") } -> LootState.UNOPENED
            lines.any { it == "No more chests to open!" } -> LootState.OPENED
            else -> null
        }
    }

    fun tierLabel(lore: List<String>): String = tierLabels[lore.firstOrNull()?.let { stripFormatting(it).trim() }] ?: "T1"

    fun chest(name: String): Chest? {
        val plain = stripFormatting(name).trim()
        return when {
            plain == "Free Chest" -> Chest.FREE
            plain == "Paid Chest" -> Chest.PAID
            else -> null
        }
    }
}
