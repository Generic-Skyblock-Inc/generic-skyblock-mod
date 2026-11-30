package dev.gsm.features.farming

import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.formatCoins
import dev.gsm.util.stripFormatting

internal object GardenVisitorsLogic {
    data class Accepted(val name: String, val rarity: VisitorRarity?)

    enum class Currency(val label: String, val names: Set<String>) {
        COPPER("copper", setOf("Copper")),
        GARDEN_XP("garden xp", setOf("Garden Experience", "Garden XP")),
        FARMING_XP("farming xp", setOf("Farming XP", "Farming Experience")),
        BITS("bits", setOf("Bits")),
        MITHRIL_POWDER("mithril powder", setOf("Mithril Powder")),
        GEMSTONE_POWDER("gemstone powder", setOf("Gemstone Powder")),
    }

    sealed interface Reward {
        data class Amount(val currency: Currency, val amount: Double) : Reward
        data class Item(val name: String, val count: Long) : Reward
    }

    private val accepted = Regex("""^OFFER ACCEPTED with (.+?) \(([A-Z ]+)\)$""")
    private val rewardLine = Regex("""^ {4}\s*\+?(?:([\d,]+(?:\.\d+)?[kKmM]?)x? )?(.+?)(?: x([\d,]+))?$""")
    private val npcLine = Regex("""^\[NPC] (.+?): .*""")
    private val currencies = Currency.entries.flatMap { currency -> currency.names.map { it to currency } }.toMap()
    private const val CHARMED = "This Visitor has been Charmed!"
    const val CHARMED_SLOT = 48
    const val REFUSE_OFFER = "Refuse Offer"

    fun accepted(raw: String): Accepted? {
        val match = accepted.matchEntire(stripFormatting(raw).trim()) ?: return null
        val name = VisitorShoppingParsers.visitorName(match.groupValues[1]).takeIf(String::isNotEmpty) ?: return null
        return Accepted(name, VisitorRarity.of(match.groupValues[2]))
    }

    fun npcSpeaker(raw: String): String? =
        npcLine.matchEntire(stripFormatting(raw).trim())?.groupValues?.get(1)
            ?.let(VisitorShoppingParsers::visitorName)?.takeIf(String::isNotEmpty)

    fun isRewardsHeader(raw: String): Boolean {
        val text = stripFormatting(raw)
        return text.trim() == "REWARDS" && text.startsWith("  ")
    }

    fun reward(raw: String): Reward? {
        val text = stripFormatting(raw).trimEnd()
        if (text.isBlank()) return null
        val match = rewardLine.matchEntire(text) ?: return null
        val (amountText, name, suffixCount) = match.destructured
        val label = name.trim().takeIf(String::isNotEmpty) ?: return null
        currencies[label]?.let { currency ->
            val amount = SkyBlockNumbers.parseCompactNumber(amountText)?.takeIf { it > 0 } ?: return null
            return Reward.Amount(currency, amount)
        }
        val count = when {
            suffixCount.isNotEmpty() -> SkyBlockNumbers.parseGroupedLong(suffixCount)
            amountText.isNotEmpty() -> SkyBlockNumbers.parseCompactNumber(amountText)?.toLong()
            else -> 1L
        }?.takeIf { it > 0 } ?: return null
        return Reward.Item(label, count)
    }

    fun record(stats: VisitorStats, visitor: Accepted, rewards: List<Reward>): VisitorStats {
        var next = stats.copy(accepted = stats.accepted + 1)
        visitor.rarity?.let { rarity ->
            next = next.copy(rarities = next.rarities + (rarity.label to (next.rarities[rarity.label] ?: 0) + 1))
        }
        val drops = next.drops.toMutableMap()
        for (reward in rewards) {
            when (reward) {
                is Reward.Item -> drops[reward.name] = (drops[reward.name] ?: 0) + reward.count
                is Reward.Amount -> next = when (reward.currency) {
                    Currency.COPPER -> next.copy(copper = next.copper + reward.amount.toLong())
                    Currency.GARDEN_XP -> next.copy(gardenXp = next.gardenXp + reward.amount.toLong())
                    Currency.FARMING_XP -> next.copy(farmingXp = next.farmingXp + reward.amount)
                    Currency.BITS -> next.copy(bits = next.bits + reward.amount.toLong())
                    Currency.MITHRIL_POWDER -> next.copy(mithrilPowder = next.mithrilPowder + reward.amount.toLong())
                    Currency.GEMSTONE_POWDER -> next.copy(gemstonePowder = next.gemstonePowder + reward.amount.toLong())
                }
            }
        }
        return next.copy(drops = drops)
    }

    fun compact(visitor: Accepted, rewards: List<Reward>): String {
        val parts = rewards.map { reward ->
            when (reward) {
                is Reward.Amount -> "${formatCoins(reward.amount)} ${reward.currency.label}"
                is Reward.Item -> if (reward.count == 1L) reward.name else "${reward.name} x${reward.count}"
            }
        }
        val rarity = visitor.rarity?.let { " (${it.label})" }.orEmpty()
        return if (parts.isEmpty()) "accepted ${visitor.name}$rarity" else "accepted ${visitor.name}$rarity: ${parts.joinToString(", ")}"
    }

    fun isCharmed(itemName: String): Boolean = stripFormatting(itemName).trim().startsWith(CHARMED)

    fun newVisitors(previous: Set<String>?, current: List<String>): List<String> {
        if (previous == null) return emptyList()
        return current.filter { it.lowercase() !in previous }
    }
}
