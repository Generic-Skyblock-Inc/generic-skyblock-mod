package dev.gsm.features.dungeons

import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.core.skyblock.SkyBlockRarity
import dev.gsm.features.dungeons.ChestProfitCalculator.Cost
import dev.gsm.features.dungeons.ChestProfitCalculator.Profit
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting

internal object CroesusLogic {
    enum class RunState { UNOPENED, OPENED, CLAIMED }

    data class RunIdentity(val master: Boolean, val floor: Int?) {
        fun sameRun(other: RunIdentity): Boolean =
            master == other.master && (floor == null || other.floor == null || floor == other.floor)
    }

    data class Run(val identity: RunIdentity, val state: RunState, val kismetAvailable: Boolean)
    data class ChestPreview(val type: String, val contents: List<String>, val cost: Cost, val opened: Boolean)
    data class ChestValue(val preview: ChestPreview, val profit: Profit)
    data class RunValue(val chests: List<ChestValue>, val best: ChestValue?, val worthKey: ChestValue?) {
        val anyOpened: Boolean get() = chests.any { it.preview.opened }
    }

    data class RunProfit(val identity: RunIdentity, val anyOpened: Boolean, val best: Profit?)
    data class Summary(val unclaimed: Double, val estimated: Boolean, val unviewed: Int)

    private val chestTypes = setOf("Wood", "Gold", "Diamond", "Emerald", "Obsidian", "Bedrock")
    private val croesusTitle = Regex("""^(?:\((\d+)/(\d+)\)\s+)?Croesus$""")
    private val runViewTitle = Regex("""^(Master )?Catacombs - (.*)$""")
    private val floorText = Regex("""Floor ([IVX]+)""")
    private val quantity = Regex("""^(.+?) x([\d,]+)$""")
    private val essence = Regex("""^(\w+) Essence$""")
    private val book = Regex("""^Enchanted Book \((.+) ([IVXLCDM]+)\)$""")
    private val pet = Regex("""^\[Lvl \d+] (.+)$""")
    private val shard = Regex("""^(.+) Shard$""")
    private val ultimateEnchants = setOf(
        "Bank", "Combo", "Last Stand", "Legion", "No Pain No Gain", "One For All", "Rend", "Soul Eater", "Swarm", "Wisdom",
    )
    private val itemAliases = mapOf(
        "Necromancer's Brooch" to "NECROMANCER_BROOCH",
        "Bonzo's Staff" to "BONZO_STAFF",
        "Bonzo's Mask" to "BONZO_MASK",
        "Adaptive Blade" to "STONE_BLADE",
        "Scarf's Studies" to "SCARF_STUDIES",
        "Spirit Shortbow" to "ITEM_SPIRIT_BOW",
        "Spirit Boots" to "THORNS_BOOTS",
        "Spirit Stone" to "SPIRIT_DECOY",
        "Warped Stone" to "AOTE_STONE",
        "Sadan's Brooch" to "SADAN_BROOCH",
        "Necron's Handle" to "NECRON_HANDLE",
        "Necron Dye" to "DYE_NECRON",
        "Livid Dye" to "DYE_LIVID",
        "Shadow Warp" to "SHADOW_WARP_SCROLL",
        "Wither Shield" to "WITHER_SHIELD_SCROLL",
        "Implosion" to "IMPLOSION_SCROLL",
        "Wither Cloak Sword" to "WITHER_CLOAK",
        "Dungeon Disc" to "DUNGEON_DISC_1",
        "Clown Disc" to "DUNGEON_DISC_2",
        "Watcher Disc" to "DUNGEON_DISC_3",
        "Old Disc" to "DUNGEON_DISC_4",
        "Necron Disc" to "DUNGEON_DISC_5",
    )

    fun croesusPage(title: String): Int? {
        val match = croesusTitle.matchEntire(stripFormatting(title).trim()) ?: return null
        if (match.groups[1] == null) return 1
        val page = match.groupValues[1].toIntOrNull() ?: return null
        val pages = match.groupValues[2].toIntOrNull() ?: return null
        return page.takeIf { it in 1..pages }
    }

    fun runViewIdentity(title: String): RunIdentity? {
        val match = runViewTitle.matchEntire(stripFormatting(title).trim()) ?: return null
        val detail = match.groupValues[2]
        val floor = if (detail == "Entrance") 0 else floorText.find(detail)?.let { SkyBlockNumbers.parseRomanNumeral(it.groupValues[1]) }
        return RunIdentity(match.groupValues[1].isNotEmpty(), floor)
    }

    fun parseRun(name: String, lore: List<String>): Run? {
        val title = stripFormatting(name).trim()
        val master = when (title) {
            "The Catacombs" -> false
            "Master Mode The Catacombs" -> true
            else -> return null
        }
        val lines = lore.map { stripFormatting(it).trim() }
        val opened = lines.any { it.startsWith("Opened Chest:", ignoreCase = true) }
        val keyUsed = lore.any { "Dungeon Chest Key" in struckText(it) }
        val state = when {
            lines.any { it == "No more chests to open!" } -> RunState.CLAIMED
            opened && keyUsed -> RunState.CLAIMED
            opened -> RunState.OPENED
            lines.any { it == "No chests opened yet!" } -> RunState.UNOPENED
            else -> return null
        }
        val floor = lines.firstNotNullOfOrNull { line ->
            if (line == "Entrance") 0 else floorText.find(line)?.let { SkyBlockNumbers.parseRomanNumeral(it.groupValues[1]) }
        }
        val kismetLine = lore.firstOrNull { "Kismet Feather" in stripFormatting(it) }
        val kismetAvailable = kismetLine != null && "Kismet Feather" !in struckText(kismetLine)
        return Run(RunIdentity(master, floor), state, kismetAvailable && state != RunState.CLAIMED)
    }

    fun parseChest(name: String, lore: List<String>): ChestPreview? {
        val type = stripFormatting(name).trim().removeSuffix(" Chest").takeIf { it in chestTypes } ?: return null
        val lines = lore.map { stripFormatting(it).trim() }
        val contentStart = lines.indexOfFirst { it.startsWith("Contents") }
        if (contentStart < 0) return null
        val contents = lore.drop(contentStart + 1).takeWhile {
            val line = stripFormatting(it).trim()
            line.isNotEmpty() && line != "Cost" && line != "Already opened!"
        }
        val opened = lines.any { it == "Already opened!" }
        val costStart = lines.indexOfFirst { it == "Cost" }
        val costLines = if (costStart < 0) emptyList() else lines.drop(costStart + 1).takeWhile(String::isNotEmpty)
        val cost = ChestProfitCalculator.openCost(costLines, type == "Wood") ?: if (opened) Cost(0, 0) else return null
        return ChestPreview(type, contents, cost, opened)
    }

    fun contentPrice(line: String, price: (String) -> Double?): Double? {
        val plain = stripFormatting(line).trim()
        val counted = quantity.matchEntire(plain)
        val name = counted?.groupValues?.get(1) ?: plain
        val count = if (counted == null) 1L else
            counted.groupValues[2].let(SkyBlockNumbers::parseGroupedLong)?.takeIf { it > 0 } ?: return null
        val unit = contentIds(name, line).firstNotNullOfOrNull(price) ?: return null
        return unit * count
    }

    fun evaluate(previews: List<ChestPreview>, price: (String) -> Double?, costPrice: (String) -> Double?): RunValue {
        val anyOpened = previews.any { it.opened }
        val keyQuote = costPrice(ChestProfitCalculator.CHEST_KEY_ID)
        val chests = previews.map { preview ->
            val keys = if (anyOpened && !preview.opened) maxOf(preview.cost.keys, 1) else preview.cost.keys
            val values = preview.contents.map { contentPrice(it, price) }
            val keyCost = if (keys == 0) 0.0 else keys * (keyQuote ?: 0.0)
            val estimated = values.any { it == null } || (keys > 0 && keyQuote == null)
            ChestValue(preview, Profit(values.sumOf { it ?: 0.0 }, preview.cost.coins + keyCost, estimated))
        }
        val ranked = chests.filter { !it.preview.opened }.sortedByDescending { it.profit.net }
        val best = ranked.firstOrNull()?.takeIf { it.profit.net > 0 }
        val runnerUp = ranked.getOrNull(1)
        val worthKey = if (anyOpened || best == null || runnerUp == null || keyQuote == null) null
        else runnerUp.takeIf { it.profit.net - keyQuote > 0 }
        return RunValue(chests, best, worthKey)
    }

    fun profitFor(run: Run, profit: RunProfit?): RunProfit? = profit?.takeIf {
        run.state != RunState.CLAIMED && it.identity.sameRun(run.identity) && it.anyOpened == (run.state == RunState.OPENED)
    }

    fun <K> summarize(runs: Map<K, Run>, profits: Map<K, RunProfit>): Summary {
        var unclaimed = 0.0
        var estimated = false
        var unviewed = 0
        for ((key, run) in runs) {
            if (run.state == RunState.CLAIMED) continue
            val profit = profitFor(run, profits[key])
            if (profit == null) {
                unviewed++
                continue
            }
            val best = profit.best ?: continue
            unclaimed += best.net
            estimated = estimated || best.estimated
        }
        return Summary(unclaimed, estimated, unviewed)
    }

    fun marketIds(name: String): List<String> = contentIds(stripFormatting(name).trim(), name)

    private fun contentIds(name: String, legacyLine: String): List<String> {
        essence.matchEntire(name)?.let { return listOf("ESSENCE_${SkyBlockNumbers.normalizeItemId(it.groupValues[1])}") }
        book.matchEntire(name)?.let { match ->
            val enchant = match.groupValues[1]
            val level = SkyBlockNumbers.parseRomanNumeral(match.groupValues[2]) ?: return emptyList()
            val prefix = if (enchant in ultimateEnchants) "ULTIMATE_" else ""
            return listOf("ENCHANTMENT_$prefix${SkyBlockNumbers.normalizeItemId(enchant)}_$level")
        }
        pet.matchEntire(name)?.let { match ->
            val rarity = colorBefore(legacyLine, match.groupValues[1])?.let(SkyBlockRarity::ofPetColorCode)?.label ?: return emptyList()
            return listOfNotNull(SkyBlockItemUtil.petMarketId(SkyBlockNumbers.normalizeItemId(match.groupValues[1]), rarity))
        }
        shard.matchEntire(name)?.let { return listOfNotNull(SkyBlockItemUtil.shardBazaarId(it.groupValues[1])) }
        itemAliases[name]?.let { return listOf(it) }
        val base = name.removePrefix("Shiny ")
        val id = itemAliases[base] ?: SkyBlockNumbers.normalizeItemId(base)
        return if (base != name) listOf("SHINY_$id", id) else listOf(id)
    }

    internal fun struckText(line: String): String = buildString {
        var struck = false
        var index = 0
        while (index < line.length) {
            val char = line[index]
            if (char == '§' && index + 1 < line.length) {
                val code = line[index + 1].lowercaseChar()
                if (code == 'm') struck = true else if (code in "0123456789abcdefr") struck = false
                index += 2
                continue
            }
            if (struck) append(char)
            index++
        }
    }

    private fun colorBefore(line: String, text: String): Char? {
        val end = line.lastIndexOf(text).takeIf { it >= 0 } ?: line.length
        var color: Char? = null
        var index = line.indexOf('§')
        while (index in 0 until end - 1) {
            val code = line[index + 1].lowercaseChar()
            if (code in "0123456789abcdef") color = code
            index = line.indexOf('§', index + 2)
        }
        return color
    }
}
