package dev.gsm.features.crimson

import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting
import kotlin.math.roundToInt

internal class KuudraTracker {
    enum class Phase(val label: String) {
        NONE("Waiting"), SUPPLIES("Supplies"), BUILD("Build"), EATEN("Ballista ready"), STUN("Stun"),
        DPS("DPS"), CANNONS("Cannons"), SKIP("Phase clear"), KUUDRA_LAIR("Kuudra's lair"), COMPLETE("Complete"),
    }

    enum class SupplyPile(val label: String, val x: Int, val y: Int, val z: Int) {
        TRIANGLE("Triangle", -94, 78, -106),
        X("X", -106, 78, -112),
        EQUALS("Equals", -98, 78, -99),
        SLASH("Slash", -106, 78, -99),
        SHOP("Shop", -98, 78, -112),
        X_CANNON("X Cannon", -110, 78, -106),
    }

    data class Split(val phase: Phase, val durationMs: Long)
    data class SupplyPickup(val player: String, val count: Int, val elapsedMs: Long, val own: Boolean)
    data class Update(
        val entered: Phase? = null,
        val previousSplit: Split? = null,
        val freshActivated: Boolean = false,
        val supply: SupplyPickup? = null,
    )

    var phase = Phase.NONE
        private set
    var suppliesRecovered = 0
        private set
    var buildPercent = 0
        private set
    var builders = 0
        private set

    private val completedSplits = mutableListOf<Split>()
    private val placedSupplies = mutableSetOf<SupplyPile>()
    private val freshers = mutableMapOf<String, Long>()
    private var runStartedAt: Long? = null
    private var phaseStartedAt: Long? = null
    private var completedAt: Long? = null
    private var ownFreshAt: Long? = null

    val splits: List<Split> get() = completedSplits.toList()
    val missingSupplyPiles: List<SupplyPile> get() = SupplyPile.entries.filterNot(placedSupplies::contains)

    fun elapsedMs(now: Long): Long? = runStartedAt?.let { ((completedAt ?: now) - it).coerceAtLeast(0) }

    fun phaseElapsedMs(now: Long): Long? = phaseStartedAt?.let { (now - it).coerceAtLeast(0) }

    fun freshRemainingMs(now: Long): Long = freshRemainingMs(ownFreshAt, now)

    fun activeFreshCount(now: Long): Int = freshers.values.count { freshRemainingMs(it, now) > 0 }

    fun bossHealthPercent(health: Float, entityMaxHealth: Float): Int? {
        if (phase != Phase.DPS && phase != Phase.CANNONS && phase != Phase.KUUDRA_LAIR) return null
        if (!health.isFinite() || health < 0f || !entityMaxHealth.isFinite() || entityMaxHealth <= 0f) return null
        val maximum = if (phase == Phase.KUUDRA_LAIR && entityMaxHealth == ARENA_ENTITY_MAX_HEALTH) {
            INFERNAL_LAIR_ENTITY_HEALTH
        } else {
            entityMaxHealth
        }
        return ((health / maximum).coerceAtMost(1f) * 100).roundToInt()
    }

    fun bossDisplayHealth(health: Float, entityMaxHealth: Float): Double? {
        if (phase != Phase.DPS && phase != Phase.CANNONS && phase != Phase.KUUDRA_LAIR) return null
        if (!health.isFinite() || health < 0f || !entityMaxHealth.isFinite() || entityMaxHealth <= 0f) return null
        return if (phase == Phase.KUUDRA_LAIR && entityMaxHealth == ARENA_ENTITY_MAX_HEALTH) {
            health.toDouble() * INFERNAL_LAIR_HP_SCALE
        } else {
            health.toDouble()
        }
    }

    fun onChat(raw: String, now: Long, localPlayer: String? = null, tier: KuudraChestProfit.Key? = null): Update? {
        val message = stripFormatting(raw).trim()
        val hasStunPhase = tier == null || tier == KuudraChestProfit.Key.INFERNAL
        val next = when {
            message == START || message == START_WITH_LAVA || message == SUPPLIES_DROPPED -> Phase.SUPPLIES
            message == BUILD -> Phase.BUILD
            message == BALLISTA_READY -> if (hasStunPhase) Phase.EATEN else Phase.CANNONS
            hasStunPhase && message == LAIR -> Phase.KUUDRA_LAIR
            message == "KUUDRA DOWN!" || message.startsWith(FINISHED) -> Phase.COMPLETE
            message == POW -> Phase.SKIP
            hasStunPhase && eaten.matches(message) -> Phase.STUN
            hasStunPhase && podDestroyed.matches(message) -> Phase.DPS
            else -> null
        }
        if (next != null) return enter(next, now)
        if (phase == Phase.NONE || phase == Phase.COMPLETE) return null

        if (phase == Phase.SUPPLIES) {
            supplyRecovered.matchEntire(message)?.let { match ->
                val player = match.groupValues[1]
                val count = match.groupValues[2].toInt()
                if (count <= suppliesRecovered) return null
                suppliesRecovered = count
                val elapsed = phaseElapsedMs(now) ?: return null
                return Update(supply = SupplyPickup(player, count, elapsed, player.equals(localPlayer, ignoreCase = true)))
            }
        }
        if (message == OWN_FRESH) {
            val player = localPlayer?.lowercase().orEmpty()
            val newProc = ownFreshAt != now
            ownFreshAt = now
            freshers[player] = now
            return if (newProc) Update(freshActivated = true) else null
        }
        partyFresh.matchEntire(message)?.groupValues?.get(1)?.lowercase()?.let { player ->
            freshers.entries.removeAll { freshRemainingMs(it.value, now) == 0L }
            if (player != localPlayer?.lowercase() || freshRemainingMs(now) == 0L) freshers[player] = now
        }
        return null
    }

    fun observeBuildProgress(text: String) {
        if (phase != Phase.BUILD) return
        val match = buildProgress.find(stripFormatting(text)) ?: return
        val percent = match.groupValues[1].toIntOrNull()?.takeIf { it in 0..100 } ?: return
        buildPercent = percent
        match.groups[2]?.value?.toIntOrNull()?.let { builders = it }
    }

    fun markSupplyPlaced(pile: SupplyPile) {
        if (phase == Phase.SUPPLIES) placedSupplies.add(pile)
    }

    fun reset() {
        phase = Phase.NONE
        suppliesRecovered = 0
        buildPercent = 0
        builders = 0
        completedSplits.clear()
        placedSupplies.clear()
        freshers.clear()
        runStartedAt = null
        phaseStartedAt = null
        completedAt = null
        ownFreshAt = null
    }

    private fun enter(next: Phase, now: Long): Update? {
        if (next == Phase.SUPPLIES && phase == Phase.COMPLETE) reset()
        if (next <= phase) return null
        val start = phaseStartedAt
        if (start != null && now < start) return null
        val previousSplit = start?.let { Split(phase, now - it) }?.also(completedSplits::add)
        if (runStartedAt == null) runStartedAt = now
        if (next >= Phase.BUILD) {
            suppliesRecovered = SupplyPile.entries.size
            placedSupplies.addAll(SupplyPile.entries)
        }
        if (next >= Phase.EATEN) {
            buildPercent = 100
            builders = 0
        }
        phase = next
        phaseStartedAt = now.takeUnless { next == Phase.COMPLETE }
        if (next == Phase.COMPLETE) {
            completedAt = now
            ownFreshAt = null
            freshers.clear()
        }
        return Update(next, previousSplit)
    }

    private fun freshRemainingMs(start: Long?, now: Long): Long =
        if (start == null || now < start) 0 else (10_000L - (now - start)).coerceAtLeast(0)

    companion object {
        private const val ARENA_ENTITY_MAX_HEALTH = 100_000f
        private const val INFERNAL_LAIR_ENTITY_HEALTH = 25_000f
        private const val INFERNAL_LAIR_HP_SCALE = 12_000.0
        private const val ELLE = "[NPC] Elle: "
        private const val START = ELLE + "Okay adventurers, I will go and fish up Kuudra!"
        private const val START_WITH_LAVA = ELLE + "Okay adventurers, I will go and fish up Kuudra from the lava!"
        private const val SUPPLIES_DROPPED = ELLE + "ARGH! All of the supplies fell into the lava! You need to retrieve them quickly!"
        private const val BUILD = ELLE + "OMG! Great work collecting my supplies!"
        private const val BALLISTA_READY = ELLE + "Phew! The Ballista is finally ready! It should be strong enough to tank Kuudra's blows now!"
        private const val POW = ELLE + "POW! SURELY THAT'S IT! I don't think he has any more in him!"
        private const val LAIR = ELLE + "What just happened!? Is this Kuudra's real lair?"
        private const val FINISHED = ELLE + "Good job everyone. A hard fought battle come to an end."
        private const val OWN_FRESH = "Your Fresh Tools Perk bonus doubles your building speed for the next 10 seconds!"
        private const val RANK = "(?:\\[[^]]+]\\s*)?"

        private val supplyRecovered = Regex("""$RANK(\w{1,16}) recovered one of Elle's supplies! \(([1-6])/6\)""")
        private val eaten = Regex("""$RANK(?!Elle )\w{1,16} has been eaten by Kuudra!""")
        private val podDestroyed = Regex("""$RANK\w{1,16} destroyed one of Kuudra's pods!""")
        private val partyFresh = Regex("""Party >\s*$RANK(\w{1,16}):\s*FRESH""", RegexOption.IGNORE_CASE)
        private val buildProgress = Regex("""Building Progress:? (\d{1,3})%(?: \((\d+) Players? Helping\))?""")

        fun lairDirection(x: Double, z: Double): String? = when {
            x < -128.0 -> "RIGHT"
            z > -84.0 -> "FRONT"
            x > -72.0 -> "LEFT"
            z < -132.0 -> "BACK"
            else -> null
        }
    }
}

internal object KuudraChestProfit {
    enum class Chest {
        FREE, PAID;

        companion object {
            fun fromTitle(title: String): Chest? = when (stripFormatting(title).trim()) {
                "Free Chest", "Free Chest Chest" -> FREE
                "Paid Chest", "Paid Chest Chest" -> PAID
                else -> null
            }
        }
    }

    enum class Key(val label: String, val id: String, val baseCoins: Int, val materials: Int) {
        BASIC("Kuudra Key", "KUUDRA_TIER_KEY", 200_000, 2),
        HOT("Hot Kuudra Key", "KUUDRA_HOT_TIER_KEY", 400_000, 4),
        BURNING("Burning Kuudra Key", "KUUDRA_BURNING_TIER_KEY", 750_000, 16),
        FIERY("Fiery Kuudra Key", "KUUDRA_FIERY_TIER_KEY", 1_500_000, 40),
        INFERNAL("Infernal Kuudra Key", "KUUDRA_INFERNAL_TIER_KEY", 3_000_000, 80),
    }

    data class Cost(val coins: Long = 0, val key: Key? = null, val keyCount: Int = 1)
    data class KeyPrice(val coins: Double, val crafted: Boolean)
    data class Reward(val name: String, val marketId: String?, val count: Int, val lore: List<String> = emptyList())
    data class Profit(val rewardValues: List<Double?>, val cost: Double, val estimated: Boolean) {
        val gross: Double = rewardValues.sumOf { it ?: 0.0 }
        val net: Double get() = gross - cost
    }

    private val coins = Regex("""([\d,]+) Coins""", RegexOption.IGNORE_CASE)
    private val keyCost = Regex(
        """(?:(?:Requires?|Cost:)\s+(?:an?\s+)?)?(?:(\d+)x?\s+)?((?:(?:Basic|Hot|Burning|Fiery|Infernal) )?Kuudra Key|KUUDRA(?:_(?:HOT|BURNING|FIERY|INFERNAL))?_TIER_KEY)(?:\s+x(\d+))?""",
        RegexOption.IGNORE_CASE,
    )
    private val essence = Regex("""Crimson Essence(?: x([\d,]+))?""", RegexOption.IGNORE_CASE)
    private val quantity = Regex("""(.+) x([\d,]+)""")
    private val shard = Regex("""(?:Attribute )?([A-Za-z' ]+) Shard""")
    private val book = Regex("""Enchanted Book\s+\(?([\w ]+) ([IVX]+)\)?""")
    private val bookAliases = mapOf(
        "VIVACIOUS_VITALITY" to "FEROCIOUS_MANA", "HARDENED_VITALITY" to "HARDENED_MANA",
        "STRONG_VITALITY" to "STRONG_MANA", "VAMPIRIC_VITALITY" to "MANA_VAMPIRE",
        "FATAL_TEMPO" to "ULTIMATE_FATAL_TEMPO", "INFERNO" to "ULTIMATE_INFERNO",
    )
    private val loreItemAliases = mapOf("HELLSTORM_WAND" to "HELLSTORM_STAFF", "AURORA_STAFF" to "RUNIC_STAFF")

    fun openCost(chest: Chest, lore: List<String>): Cost? {
        if (chest == Chest.FREE) return Cost()
        var key: Key? = null
        var count = 1
        var coinCost = 0L
        for (raw in lore) {
            val row = stripFormatting(raw).trim()
            coins.matchEntire(row)?.let { coinCost = SkyBlockNumbers.parseGroupedLong(it.groupValues[1]) ?: return null }
            val match = keyCost.matchEntire(row) ?: continue
            val rawName = match.groupValues[2]
            val name = if (rawName.startsWith("Basic ", true)) rawName.drop(6) else rawName
            val tier = Key.entries.firstOrNull { it.label.equals(name, true) || it.id.equals(name, true) } ?: continue
            if (key != null && key != tier) return null
            key = tier
            val amount = match.groups[1]?.value ?: match.groups[3]?.value
            if (amount != null) count = amount.toIntOrNull()?.takeIf { it > 0 } ?: return null
        }
        return key?.let { Cost(coinCost, it, count) }
    }

    fun rewardsFromLore(lore: List<String>): List<Reward> {
        val lines = lore.map { stripFormatting(it).trim() }
        val contentStart = lines.indexOfFirst { it.equals("Contents", true) || it.equals("Contents:", true) }
        if (contentStart < 0) return emptyList()
        return lines.asSequence().drop(contentStart + 1).dropWhile(String::isEmpty)
            .takeWhile {
                it.isNotEmpty() && !it.startsWith("Cost", true) && keyCost.matchEntire(it) == null &&
                    !it.equals("FREE", true) && it !in setOf("Click to open!", "Already opened!", "Can't open another chest!")
            }.toList()
            .map { Reward(it, null, 1) }
    }

    fun isRewardPreview(reward: Reward): Boolean {
        val (name) = rewardNameAndCount(reward)
        return essenceAmount(reward) != null || shard.matches(name) || book.matches(name) || name == "Enchanted Book"
    }

    fun essenceMultiplier(kuudraPetPercent: Double, lavaLeechPercent: Double): Double =
        (1 + kuudraPetPercent / 100) * (1 + lavaLeechPercent / 100)

    fun calculate(
        rewards: List<Reward>, cost: Cost, price: (String) -> Double?, essenceMultiplier: Double = 1.0,
        replacementPrice: (String) -> Double? = price,
    ): Profit {
        val values = rewards.map { reward ->
            val amount = essenceAmount(reward)
            if (amount != null) price("ESSENCE_CRIMSON")?.times(amount * essenceMultiplier)
            else {
                val (name, count) = rewardNameAndCount(reward)
                rewardPrice(reward, name, price)?.times(count)
            }
        }
        val keyPrice = cost.key?.let { keyPrice(it, price, replacementPrice) }
        val keyValue = keyPrice?.coins ?: 0.0
        return Profit(values, cost.coins + cost.keyCount * keyValue, values.any { it == null } || keyPrice?.crafted == true)
    }

    fun keyPrice(key: Key, price: (String) -> Double?, replacementPrice: (String) -> Double? = price): KeyPrice {
        (replacementPrice(key.id) ?: price(key.id))?.let { return KeyPrice(it, crafted = false) }
        val material = listOfNotNull(replacementPrice("ENCHANTED_MYCELIUM"), replacementPrice("ENCHANTED_RED_SAND")).minOrNull()
        val star = replacementPrice("CORRUPTED_NETHER_STAR")
        return KeyPrice(key.baseCoins + key.materials * (material ?: 0.0) + 2 * (star ?: 0.0), crafted = true)
    }

    fun keyById(id: String?): Key? = Key.entries.firstOrNull { it.id == id }

    private fun rewardPrice(reward: Reward, name: String, price: (String) -> Double?): Double? {
        reward.marketId?.let(price)?.let { return it }
        val shardMatch = shard.matchEntire(name)
        if (shardMatch != null) return SkyBlockItemUtil.shardBazaarId(shardMatch.groupValues[1])?.let(price)
        val bookMatch = book.matchEntire(name) ?: if (name == "Enchanted Book") {
            reward.lore.firstNotNullOfOrNull { book.matchEntire("Enchanted Book ${stripFormatting(it).trim()}") }
        } else null
        if (bookMatch != null) {
            val enchant = SkyBlockNumbers.normalizeItemId(bookMatch.groupValues[1])
            val level = SkyBlockNumbers.parseRomanNumeral(bookMatch.groupValues[2])?.takeIf { it in 1..10 } ?: return null
            return price("ENCHANTMENT_${bookAliases[enchant] ?: enchant}_$level")
        }
        val id = SkyBlockNumbers.normalizeItemId(name)
        return if (reward.marketId == null) price(loreItemAliases[id] ?: id) else null
    }

    private fun rewardNameAndCount(reward: Reward): Pair<String, Int> {
        val name = stripFormatting(reward.name).trim()
        val match = quantity.matchEntire(name) ?: return name to reward.count
        val count = parseQuantity(match.groupValues[2]) ?: return name to reward.count
        return match.groupValues[1] to count
    }

    private fun essenceAmount(reward: Reward): Int? {
        val name = essence.matchEntire(stripFormatting(reward.name).trim())
        if (name == null && reward.marketId != null && reward.marketId != "ESSENCE_CRIMSON") return null
        val loreAmount = reward.lore.firstNotNullOfOrNull {
            essence.matchEntire(stripFormatting(it).trim())?.groups?.get(1)?.value
        }
        val amount = name?.groups?.get(1)?.value ?: loreAmount
        if (amount != null) return parseQuantity(amount)
        return reward.count.takeIf { name != null || reward.marketId == "ESSENCE_CRIMSON" }
    }

    private fun parseQuantity(text: String): Int? =
        SkyBlockNumbers.parseGroupedLong(text)?.takeIf { it in 0..Int.MAX_VALUE.toLong() }?.toInt()
}
