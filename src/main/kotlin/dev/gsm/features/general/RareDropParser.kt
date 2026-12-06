package dev.gsm.features.general

import dev.gsm.core.data.PriceService.Snapshot
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.util.SkyBlockNumbers

internal object RareDropParser {
    enum class Tier(val label: String, val rank: Int, val defaultColor: Char) {
        UNCOMMON("UNCOMMON DROP", 0, 'a'),
        GOOD_CATCH("GOOD CATCH", 0, '6'),
        RARE("RARE DROP", 1, '6'),
        RARE_CROP("RARE CROP", 1, '6'),
        ENCHANTED_BOOK("ENCHANTED BOOK DROP", 1, '6'),
        VERY_RARE("VERY RARE DROP", 2, '9'),
        VERY_RARE_CROP("VERY RARE CROP", 2, '6'),
        GREAT_CATCH("GREAT CATCH", 2, '6'),
        PET("PET DROP", 2, '6'),
        RARE_REWARD("RARE REWARD", 2, '6'),
        CRAZY_RARE("CRAZY RARE DROP", 3, 'd'),
        CRAZY_RARE_CROP("CRAZY RARE CROP", 3, 'd'),
        OUTSTANDING_CATCH("OUTSTANDING CATCH", 3, 'd'),
        INSANE("INSANE DROP", 4, 'c'),
        RNGESUS("PRAY TO RNGESUS DROP", 5, 'd'),
        DYE("WOW", 5, 'd'),
        LOOTSHARED_DYE("SUPER WOW", 5, 'd'),
    }

    enum class MinimumTier(val label: String, val rank: Int) {
        ALL("All", 0),
        RARE("Rare", 1),
        VERY_RARE("Very Rare", 2),
        CRAZY_RARE("Crazy Rare", 3),
        INSANE("Insane", 4),
        RNGESUS("RNGesus", 5);

        companion object {
            fun parse(label: String) = entries.firstOrNull { it.label == label } ?: RARE
        }
    }

    data class Filter(val minimumTier: MinimumTier, val minimumValue: Double) {
        fun shows(drop: Drop, value: Double?): Boolean =
            drop.tier.rank >= minimumTier.rank && (value == null || minimumValue <= 0.0 || value >= minimumValue)

        companion object {
            val DEFAULT = Filter(MinimumTier.RARE, 1_000_000.0)
        }
    }

    data class Drop(
        val tier: Tier,
        val item: String,
        val amount: Int = 1,
        val magicFind: Int? = null,
        val itemColor: Char = 'f',
        val tierColor: Char = tier.defaultColor,
        val petRarity: String? = null,
    ) {
        val displayItem: String get() = if (amount == 1) item else "${amount}x $item"
        val itemArgb: Int get() = argb(itemColor)
        val tierArgb: Int get() = argb(tierColor)
    }

    private val tierLabels = Tier.entries.associateBy { it.label }
    private val announcement = Regex(
        """^\s*(?:[⛃]\s*)?((?:UNCOMMON|RARE|VERY RARE|CRAZY RARE|INSANE|PRAY TO RNGESUS|PET|ENCHANTED BOOK) DROP|(?:RARE|VERY RARE|CRAZY RARE) CROP|(?:GOOD|GREAT|OUTSTANDING) CATCH|RARE REWARD)!\s+(.+)$""",
    )
    private val dyeAnnouncement = Regex(
        """^\s*(SUPER WOW|WOW)! (?:\[[^\]]+] )?(\w{1,16}) (?:found|lootshared) (?:an? )?(.+? Dye)(?: #[\d,]+)?!.*$""",
    )
    private const val SELF = "You"
    private const val DYE_SUFFIX = " Dye"
    private const val DYE_ID_PREFIX = "DYE_"
    private val youDropped = Regex("""^You dropped ([\d,]+)x (.+?)!$""")
    private val dugOut = Regex("""^You dug out (?:an? )?(.+?)!$""")
    private val caught = Regex("""^You (?:caught|found) (?:an? )?(.+?)!?$""")
    private val coins = Regex("""^[\d,]+ Coins$""")
    private val bonus = Regex("""\s*\(\+([\d,.]+)%?\s*([^)]*)\)$""")
    private val magicFindLabel = Regex("""^(?:[✯]\s*)?Magic Find$""")
    private val cocoaleech = Regex("""\s*\(Cocoaleech\)$""")
    private val count = Regex("""\s+x([\d,]+)$""")
    private val petLevel = Regex("""^\[Lvl \d+] """)
    private val rarityWord = Regex("""^(COMMON|UNCOMMON|RARE|EPIC|LEGENDARY|MYTHIC) (.+)$""")
    private val bookPrefix = "Enchanted Book"
    private val petRarities = mapOf('f' to "COMMON", 'a' to "UNCOMMON", '9' to "RARE", '5' to "EPIC", '6' to "LEGENDARY", 'd' to "MYTHIC")
    private val colors = mapOf(
        '0' to 0x000000, '1' to 0x0000AA, '2' to 0x00AA00, '3' to 0x00AAAA, '4' to 0xAA0000, '5' to 0xAA00AA, '6' to 0xFFAA00,
        '7' to 0xAAAAAA, '8' to 0x555555, '9' to 0x5555FF, 'a' to 0x55FF55, 'b' to 0x55FFFF, 'c' to 0xFF5555, 'd' to 0xFF55FF,
        'e' to 0xFFFF55, 'f' to 0xFFFFFF,
    )

    fun argb(code: Char): Int = (colors[code] ?: 0xFFFFFF) or 0xFF000000.toInt()

    fun parse(legacy: String, playerName: String? = null): Drop? {
        val text = ColoredText.of(legacy)
        val line = text.plain
        if (':' in line) return null
        dyeAnnouncement.matchEntire(line)?.let { return ownDye(text, it, playerName) }
        val match = announcement.matchEntire(line) ?: return null
        val tier = tierLabels.getValue(match.groupValues[1])
        val tierColor = text.colorAt(match.groups[1]!!.range.first) ?: tier.defaultColor
        var body = match.groupValues[2].trim()
        var magicFind: Int? = null
        while (true) {
            val suffix = bonus.find(body) ?: break
            if (magicFindLabel.matches(suffix.groupValues[2].trim())) magicFind = SkyBlockNumbers.parseGroupedInt(suffix.groupValues[1])
            body = body.substring(0, suffix.range.first).trimEnd()
        }
        body = body.replace(cocoaleech, "")
        var amount = 1
        youDropped.matchEntire(body)?.let {
            amount = SkyBlockNumbers.parseGroupedInt(it.groupValues[1])?.takeIf { value -> value > 0 } ?: return null
            body = it.groupValues[2]
        } ?: dugOut.matchEntire(body)?.let { body = it.groupValues[1] }
        if (tier == Tier.GOOD_CATCH || tier == Tier.GREAT_CATCH || tier == Tier.OUTSTANDING_CATCH) {
            body = caught.matchEntire(body)?.groupValues?.get(1) ?: return null
            if (coins.matches(body)) return null
        }
        count.find(body)?.let {
            amount = SkyBlockNumbers.parseGroupedInt(it.groupValues[1])?.takeIf { value -> value > 0 } ?: return null
            body = body.substring(0, it.range.first)
        }
        body = unwrap(body.trim())
        val levelled = petLevel.find(body)
        if (levelled != null) body = body.substring(levelled.range.last + 1)
        var petRarity: String? = null
        if (tier == Tier.PET) {
            rarityWord.matchEntire(body)?.let {
                petRarity = it.groupValues[1]
                body = it.groupValues[2]
            }
        }
        if (tier == Tier.ENCHANTED_BOOK && !body.startsWith(bookPrefix)) body = "$bookPrefix ($body)"
        val item = body.trim().takeIf(String::isNotEmpty) ?: return null
        val itemStart = line.indexOf(item, match.groups[2]!!.range.first).takeIf { it >= 0 }
        val colorIndex = if (item.startsWith("$bookPrefix (")) itemStart?.plus(bookPrefix.length + 2) else itemStart
        val itemColor = colorIndex?.let(text::colorAt) ?: 'f'
        if (petRarity == null && (tier == Tier.PET || levelled != null)) petRarity = petRarities[itemColor]
        return Drop(tier, item, amount, magicFind, itemColor, tierColor, petRarity)
    }

    fun marketIds(drop: Drop, repoIds: List<String>): List<String> {
        val candidates = SkyBlockNumbers.candidateMarketIds(drop.item)
        val pet = drop.petRarity?.let { rarity -> candidates.firstOrNull()?.let { SkyBlockItemUtil.petMarketId(it, rarity) } }
        val ordered = when {
            pet != null -> listOf(pet)
            drop.tier == Tier.DYE || drop.tier == Tier.LOOTSHARED_DYE -> listOfNotNull(dyeMarketId(drop.item)) + repoIds + candidates
            drop.item.startsWith(bookPrefix) -> candidates + repoIds
            else -> repoIds + candidates
        }
        return ordered.distinct()
    }

    fun estimateValue(drop: Drop, ids: List<String>, prices: Snapshot): Double? = ids.firstNotNullOfOrNull { id ->
        prices.unitPrice(id)?.times(drop.amount)?.takeIf { it.isFinite() && it > 0.0 }
    }

    private fun ownDye(text: ColoredText, match: MatchResult, playerName: String?): Drop? {
        val finder = match.groupValues[2]
        val own = finder == SELF || (playerName != null && finder.equals(playerName, ignoreCase = true))
        if (!own) return null
        val tier = tierLabels.getValue(match.groupValues[1])
        val item = match.groups[3]!!
        val color = text.colorAt(item.range.first) ?: tier.defaultColor
        return Drop(tier, item.value, itemColor = color, tierColor = color)
    }

    private fun dyeMarketId(item: String): String? =
        SkyBlockNumbers.candidateMarketIds(item.removeSuffix(DYE_SUFFIX)).firstOrNull()?.let { DYE_ID_PREFIX + it }

    private fun unwrap(text: String): String {
        if (!text.startsWith('(') || !text.endsWith(')')) return text
        var depth = 0
        for ((index, char) in text.withIndex()) {
            if (char == '(') depth++
            if (char == ')') depth--
            if (depth == 0 && index < text.lastIndex) return text
        }
        return text.substring(1, text.length - 1).trim()
    }

    private class ColoredText(val plain: String, private val colors: Array<Char?>) {
        fun colorAt(index: Int): Char? = colors.getOrNull(index)

        companion object {
            fun of(legacy: String): ColoredText {
                val plain = StringBuilder(legacy.length)
                val colors = ArrayList<Char?>(legacy.length)
                var color: Char? = null
                var index = 0
                while (index < legacy.length) {
                    val char = legacy[index]
                    if (char == '§' && index + 1 < legacy.length) {
                        val code = legacy[index + 1].lowercaseChar()
                        if (code in RareDropParser.colors) color = code else if (code == 'r') color = null
                        index += 2
                        continue
                    }
                    plain.append(char)
                    colors += color
                    index++
                }
                return ColoredText(plain.toString(), colors.toTypedArray())
            }
        }
    }
}
