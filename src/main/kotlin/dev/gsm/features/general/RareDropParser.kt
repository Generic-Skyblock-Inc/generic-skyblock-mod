package dev.gsm.features.general

import dev.gsm.core.data.PriceService.Snapshot
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting

internal object RareDropParser {
    enum class Tier(val label: String, val accent: Int, val announceByRarity: Boolean = false) {
        UNCOMMON("UNCOMMON DROP", 0xFF55FF55.toInt()),
        RARE("RARE DROP", 0xFFFFAA00.toInt()),
        VERY_RARE("VERY RARE DROP", 0xFF55FFFF.toInt()),
        CRAZY_RARE("CRAZY RARE DROP", 0xFFFF55FF.toInt(), true),
        INSANE("INSANE DROP", 0xFFFF5555.toInt(), true),
        RNGESUS("PRAY TO RNGESUS DROP", 0xFFFF5555.toInt(), true),
        PET("PET DROP", 0xFFFFAA00.toInt()),
    }

    data class Drop(
        val tier: Tier, val item: String, val magicFind: Int? = null, val amount: Int = 1, val petRarity: String? = null,
    ) {
        val displayItem: String get() = if (amount == 1) item else "${amount}x $item"
    }

    private val tiers = Tier.entries.associateBy(Tier::label)
    private val announcement = Regex("""([A-Z ]+ DROP)!\s+(.+)""")
    private val cropFever = Regex("""You dropped (\d+)x ([\w ]+)!""")
    private val itemMagicFind = Regex("""\s+\(\+([\d,]+)%?\s*(?:[✯\uE01A]\s*)?Magic Find\)$""")
    private val petMagicFind = Regex("""\s+\(\+([\d,]+)%?[^)]*\)$""")
    private val petRarity = Regex("""(COMMON|UNCOMMON|RARE|EPIC|LEGENDARY|MYTHIC|DIVINE|SPECIAL|VERY SPECIAL) (.+)""")

    fun parse(plain: String, formatted: String = plain): Drop? {
        val line = stripFormatting(plain).trim()
        if (':' in line) return null
        return parseLine(line) ?: parseLine(stripFormatting(formatted).trim())
    }

    fun marketIds(item: String): List<String> = SkyBlockNumbers.candidateMarketIds(item)

    fun estimateValue(drop: Drop, preferredId: String?, prices: Snapshot): Double? {
        preferredId?.let { prices.unitPrice(it)?.times(drop.amount) }?.takeIf { it.isFinite() && it > 0.0 }?.let { return it }
        return marketIds(drop.item).firstNotNullOfOrNull { id ->
            prices.unitPrice(id)?.times(drop.amount)?.takeIf { it.isFinite() && it > 0.0 }
        }
    }

    private fun parseLine(line: String): Drop? {
        if (':' in line) return null
        val match = announcement.matchEntire(line) ?: return null
        val tier = tiers[match.groupValues[1]] ?: return null
        val body = match.groupValues[2]
        if (tier != Tier.PET && body.startsWith("You dropped ")) {
            val crop = cropFever.matchEntire(body) ?: return null
            val amount = crop.groupValues[1].toIntOrNull()?.takeIf { it > 0 } ?: return null
            val item = crop.groupValues[2].trim().takeIf(String::isNotEmpty) ?: return null
            return Drop(tier, item, amount = amount)
        }
        if (tier == Tier.UNCOMMON) return null
        val magicFind = (if (tier == Tier.PET) petMagicFind else itemMagicFind).find(body)
        val item = body.substring(0, magicFind?.range?.first ?: body.length).trim().removeSurrounding("(", ")").trim()
        if (item.isEmpty()) return null
        val bonus = magicFind?.groupValues?.get(1)?.let(SkyBlockNumbers::parseGroupedInt)
        if (tier == Tier.PET) {
            val ranked = petRarity.matchEntire(item)
            if (ranked != null) return Drop(tier, ranked.groupValues[2], bonus, petRarity = ranked.groupValues[1])
        }
        return Drop(tier, item, bonus)
    }
}
