package dev.gsm.features.hud

import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.core.skyblock.SkyBlockRarity
import dev.gsm.util.LegacyText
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

    data class Filter(val minimumValue: Double) {
        fun shows(value: Double?): Boolean = value == null || minimumValue <= 0.0 || value >= minimumValue

        companion object {
            val DEFAULT = Filter(1_000_000.0)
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
    }

    private val tierLabels = Tier.entries.associateBy { it.label }
    private val announcement = Regex(
        """^\s*(?:[⛃]\s*)?((?:UNCOMMON|RARE|VERY RARE|CRAZY RARE|INSANE|PRAY TO RNGESUS|PET|ENCHANTED BOOK) DROP|(?:RARE|VERY RARE|CRAZY RARE) CROP|(?:GOOD|GREAT|OUTSTANDING) CATCH|RARE REWARD)!\s+(.+)$""",
    )
    private val dyeAnnouncement = Regex(
        """^\s*(SUPER WOW|WOW)! (?:\[[^\]]+] )?(\w{1,16}) (?:found|lootshared) (?:an? )?(.+? Dye)(?: #[\d,]+)?!.*$""",
    )
    private val rewardBroadcast = Regex("""^.+?\s+found\s+an?\s+.+[!.]?$""", RegexOption.IGNORE_CASE)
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
    private val leadingCount = Regex("""^([\d,]+)x\s+(.+)$""")
    private val count = Regex("""\s+x([\d,]+)$""")
    private val petLevel = Regex("""^\[Lvl \d+] """)
    private val rarityWord = Regex("""^(COMMON|UNCOMMON|RARE|EPIC|LEGENDARY|MYTHIC) (.+)$""")
    private val bookPrefix = "Enchanted Book"

    fun argb(code: Char): Int = (LegacyText.rgb(code) ?: 0xFFFFFF) or 0xFF000000.toInt()

    fun parse(legacy: String, playerName: String? = null): Drop? {
        val text = ColoredText.of(legacy)
        val line = text.plain
        if (':' in line) return null
        dyeAnnouncement.matchEntire(line)?.let { return ownDye(text, it, playerName) }
        val match = announcement.matchEntire(line) ?: return null
        val tier = tierLabels.getValue(match.groupValues[1])
        val tierColor = text.colorAt(match.groups[1]!!.range.first) ?: tier.defaultColor
        var body = match.groupValues[2].trim()
        if (tier == Tier.RARE_REWARD && rewardBroadcast.matches(body)) return null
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
        leadingCount.matchEntire(body)?.let {
            amount = SkyBlockNumbers.parseGroupedInt(it.groupValues[1])?.takeIf { value -> value > 0 } ?: return null
            body = it.groupValues[2]
        }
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
        if (petRarity == null && (tier == Tier.PET || levelled != null)) petRarity = SkyBlockRarity.ofPetColorCode(itemColor)?.label
        return Drop(tier, item, amount, magicFind, itemColor, tierColor, petRarity)
    }

    fun marketIds(drop: Drop): List<String> {
        val candidates = SkyBlockNumbers.candidateMarketIds(drop.item)
        val pet = drop.petRarity?.let { SkyBlockItemUtil.petMarketId(SkyBlockNumbers.normalizeItemId(drop.item), it) }
        val ordered = when {
            pet != null -> listOf(pet)
            drop.tier == Tier.DYE || drop.tier == Tier.LOOTSHARED_DYE -> listOfNotNull(dyeMarketId(drop.item)) + candidates
            else -> candidates
        }
        return ordered.distinct()
    }

    fun estimateValue(drop: Drop, ids: List<String>, unitPrice: (String) -> Double?): Double? = ids.firstNotNullOfOrNull { id ->
        unitPrice(id)?.times(drop.amount)?.takeIf { it.isFinite() && it > 0.0 }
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
        SkyBlockNumbers.normalizeItemId(item.removeSuffix(DYE_SUFFIX)).takeIf(String::isNotEmpty)?.let { DYE_ID_PREFIX + it }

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
                        if (LegacyText.rgb(code) != null) color = code else if (code == 'r') color = null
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
