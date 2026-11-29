package dev.gsm.features.mining

import dev.gsm.util.parseDurationMillis
import dev.gsm.util.stripFormatting

internal object MiningParsers {
    data class Ability(val name: String, val cooldown: Long?)
    private val selected = Regex("""You selected (.+?) as your Pickaxe Ability\. This ability will apply to all of your pickaxes!""")
    private val remaining = Regex("""Your pickaxe ability is on cooldown for (.+?)\.""")
    private val loreAbility = Regex("""(?:Pickaxe )?Ability: (.+?)(?:\s+(?:RIGHT|LEFT) CLICK)?""")
    private val loreCooldown = Regex("""Cooldown: (.+)""")
    private val used = Regex("""You used your (.+?) Pickaxe Ability!""")
    private val ready = Regex("""(.+?) is now available!""")
    val baseCooldownSeconds = mapOf(
        "Mining Speed Boost" to 120, "Pickobulus" to 60, "Tunnel Vision" to 120,
        "Maniac Miner" to 120, "Gemstone Infusion" to 120, "Sheer Force" to 120,
        "Anomalous Desire" to 120,
    )

    fun isMineshaftSpawn(raw: String): Boolean =
        clean(raw) == "WOW! You found a Glacite Mineshaft portal!"

    fun usedAbility(raw: String): String? = used.matchEntire(clean(raw))?.groupValues?.get(1)
    fun readyAbility(raw: String): String? = ready.matchEntire(clean(raw))?.groupValues?.get(1)

    fun selectedAbility(raw: String): String? = selected.matchEntire(clean(raw))?.groupValues?.get(1)

    fun remainingCooldown(raw: String): Long? =
        remaining.matchEntire(clean(raw))?.groupValues?.get(1)?.let(::parseDurationMillis)

    fun heldAbility(lore: List<String>): Ability? {
        val lines = lore.map(::clean)
        if (lines.none { it.startsWith("Breaking Power") || it.startsWith("Pickaxe Ability:") }) return null
        val index = lines.indexOfFirst(loreAbility::matches)
        if (index < 0) return null
        val name = requireNotNull(loreAbility.matchEntire(lines[index])).groupValues[1]
        val cooldown = lines.asSequence().drop(index + 1).takeWhile { !loreAbility.matches(it) }
            .firstNotNullOfOrNull { loreCooldown.matchEntire(it)?.groupValues?.get(1)?.let(::parseDurationMillis) }
        return Ability(name, cooldown)
    }

    private fun clean(raw: String) = stripFormatting(raw).trim()
}
