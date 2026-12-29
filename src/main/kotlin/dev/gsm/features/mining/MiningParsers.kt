package dev.gsm.features.mining

import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.cleanText
import dev.gsm.util.parseDurationMillis
import net.minecraft.util.Mth
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal object MiningParsers {
    data class Ability(val name: String, val cooldown: Long?, val activeDuration: Long? = null)
    data class Fuel(val current: Long, val capacity: Long)
    data class FuelBar(val width: Int, val color: Int)
    private const val ITEM_BAR_WIDTH = 13
    private val fuel = Regex("""Fuel: ([\d,.]+[kKmM]?)/([\d,.]+[kKmM]?)""")
    private val selected = Regex("""You selected (.+?) as your Pickaxe Ability\. This ability will apply to all of your pickaxes!""")
    private val remaining = Regex("""Your Pickaxe ability is on cooldown for (.+?)\.(?: \(x\d+\))?""")
    private val mineshaftSpawn = Regex("""WOW! You found a Glacite Mineshaft portal!(?: \(\d+\))?""")
    private val loreAbility = Regex("""(?:Pickaxe )?Ability: (.+?)(?:\s+(?:RIGHT|LEFT) CLICK)?""")
    private val loreCooldown = Regex("""Cooldown: (.+)""")
    private val loreActiveDuration = Regex("""\bfor\s+(\d+(?:\.\d+)?)\s*s(?:ec(?:ond)?s?)?\b""", RegexOption.IGNORE_CASE)
    private val used = Regex("""You used your (.+?) Pickaxe Ability!""")
    private val ready = Regex("""(.+?) is now available!""")
    val baseCooldownSeconds = mapOf(
        "Mining Speed Boost" to 120, "Pickobulus" to 60, "Tunnel Vision" to 120,
        "Maniac Miner" to 60, "Gemstone Infusion" to 140, "Sheer Force" to 120,
        "Anomalous Desire" to 120, "Vein Seeker" to 60, "Hazardous Miner" to 140,
    )
    val baseActiveDurationSeconds = mapOf(
        "Mining Speed Boost" to 15, "Maniac Miner" to 10, "Gemstone Infusion" to 16,
        "Sheer Force" to 10, "Vein Seeker" to 15, "Tunnel Vision" to 15,
    )

    fun isMineshaftSpawn(raw: String): Boolean =
        mineshaftSpawn.matches(cleanText(raw))

    fun usedAbility(raw: String): String? = used.matchEntire(cleanText(raw))?.groupValues?.get(1)
    fun readyAbility(raw: String): String? = ready.matchEntire(cleanText(raw))?.groupValues?.get(1)

    fun selectedAbility(raw: String): String? = selected.matchEntire(cleanText(raw))?.groupValues?.get(1)

    fun remainingCooldown(raw: String): Long? =
        remaining.matchEntire(cleanText(raw))?.groupValues?.get(1)?.let(::parseDurationMillis)

    fun heldAbility(lore: List<String>): Ability? {
        val lines = lore.map(::cleanText)
        if (lines.none { it.startsWith("Breaking Power") || it.startsWith("Pickaxe Ability:") }) return null
        val index = lines.indexOfFirst(loreAbility::matches)
        if (index < 0) return null
        val name = requireNotNull(loreAbility.matchEntire(lines[index])).groupValues[1]
        val section = lines.asSequence().drop(index + 1).takeWhile { !loreAbility.matches(it) }.toList()
        val cooldown = section.firstNotNullOfOrNull { loreCooldown.matchEntire(it)?.groupValues?.get(1)?.let(::parseDurationMillis) }
        val activeDuration = section.firstNotNullOfOrNull { line ->
            if (loreCooldown.matches(line)) null
            else loreActiveDuration.find(line)?.groupValues?.get(1)?.toDoubleOrNull()?.let { (it * 1_000.0).roundToLong() }
        }
        return Ability(name, cooldown, activeDuration)
    }

    fun drillFuel(lore: List<String>): Fuel? {
        val match = lore.firstNotNullOfOrNull { fuel.matchEntire(cleanText(it)) } ?: return null
        val (current, capacity) = match.destructured
        val left = SkyBlockNumbers.parseCompactNumber(current)?.toLong() ?: return null
        val max = SkyBlockNumbers.parseCompactNumber(capacity)?.toLong()?.takeIf { it > 0 } ?: return null
        return Fuel(left, max)
    }

    fun isDrill(itemId: String?): Boolean = itemId != null && "DRILL" in itemId

    fun fuelBar(fuel: Fuel): FuelBar {
        val ratio = if (fuel.capacity > 0) (fuel.current.toDouble() / fuel.capacity).coerceIn(0.0, 1.0) else 0.0
        return FuelBar((ratio * ITEM_BAR_WIDTH).roundToInt(), Mth.hsvToRgb((ratio / 3).toFloat(), 1f, 1f))
    }
}
