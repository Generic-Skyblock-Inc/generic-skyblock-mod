package dev.gsm.features.inventory

import dev.gsm.core.skyblock.SkyBlockItemUtil.Metadata
import dev.gsm.features.farming.ComposterLogic
import dev.gsm.features.inventory.ItemBadgeLogic.Badge
import dev.gsm.features.inventory.ItemBadgeLogic.GOLD
import dev.gsm.features.inventory.ItemBadgeLogic.GREEN
import dev.gsm.features.inventory.ItemBadgeLogic.Kind
import dev.gsm.features.inventory.ItemBadgeLogic.WHITE
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.cleanText

internal object MenuBadgeLogic {
    enum class Menu {
        STATS_TUNING,
        ACCESSORY_POWERS,
        ESSENCE_SHOP,
        COMPOSTER_UPGRADES,
        GARDEN_UPGRADES,
        COLLECTIONS,
    }

    private data class Tier(val level: Int, val max: Int?)

    private const val COMPOSTER_MAX_LEVEL = 25
    private const val POWER_SELECTED = "Power is selected!"
    private const val SELECT_POWER = "Click to select power!"
    private const val CLICK_SELECT = "Click to select!"
    private const val SELECTED_MARK = "★"
    private const val LEARNED_MARK = "✔"
    private const val TIER_VALUE = """([IVXL]+|\d{1,3})"""

    private val statsTuningTitle = Regex("""^Stats Tuning(?: .+)?$""")
    private val thaumaturgyTitle = Regex("""^(?:\(\d+/\d+\) )?Accessory Bag Thaumaturgy(?: \(\d+/\d+\))?$""")
    private val essenceShopTitle = Regex("""^(?:\(\d+/\d+\) )?(?:[A-Za-z]+ )?Essence Shop(?: \(\d+/\d+\))?$""")
    private val cropUpgradesTitle = Regex("""^(?:\(\d+/\d+\) )?Crop Upgrades(?: \(\d+/\d+\))?$""")
    private val collectionsTitle = Regex("""^(?:\(\d+/\d+\) )?\w+ Collections(?: \(\d+/\d+\))?$""")
    private val collectionName = Regex("""^\S.* ([IVXL]+)$""")
    private val collectionProgress = Regex("""^Progress to .+""")
    private val firstCollectionProgress = Regex("""^Progress to .+ I(?::.*)?$""")
    private val statPoints = Regex("""^Stat has:\s*([\d,]+)\s+points?(?:\s.*)?$""", RegexOption.IGNORE_CASE)
    private val powerCardLine = Regex("""^(?:Starter Power|Power Stone|Unique Power Bonus:?|Stats:)$""", RegexOption.IGNORE_CASE)
    private val trailingRoman = Regex(""" ([IVXL]+)$""")
    private val essenceCost = Regex("""^[\d,]+\s+[A-Za-z]+\s+Essence$""")
    private val labeledTier = Regex(
        """^(?:Current |Upgrade )?(?:Tier|Level):\s*$TIER_VALUE(?:\s*/\s*$TIER_VALUE)?(?:\s.*)?$""",
        RegexOption.IGNORE_CASE,
    )
    private val fractionTier = Regex(
        """^(?:Tier|Level)\s+$TIER_VALUE\s*/\s*$TIER_VALUE(?:\s.*)?$""",
        RegexOption.IGNORE_CASE,
    )
    private val maxedLore = Regex(
        """^(?:MAXED!?|MAX (?:TIER|LEVEL)(?: REACHED)?!?|You (?:already |have )?maxed .*|You have unlocked all tiers!?)$""",
        RegexOption.IGNORE_CASE,
    )
    private val essenceMaxedLore = Regex(
        """^(?:UNLOCKED!?|MAXED!?|MAX (?:TIER|LEVEL)(?: REACHED)?!?|You (?:already |have )?maxed .*|You have unlocked all tiers!?)$""",
        RegexOption.IGNORE_CASE,
    )

    fun menu(title: String): Menu? {
        val clean = cleanText(title)
        if (clean.isEmpty()) return null
        return when {
            clean == ComposterLogic.UPGRADES_TITLE -> Menu.COMPOSTER_UPGRADES
            statsTuningTitle.matches(clean) -> Menu.STATS_TUNING
            thaumaturgyTitle.matches(clean) -> Menu.ACCESSORY_POWERS
            essenceShopTitle.matches(clean) -> Menu.ESSENCE_SHOP
            cropUpgradesTitle.matches(clean) || isGardenUpgradeMenu(clean) -> Menu.GARDEN_UPGRADES
            collectionsTitle.matches(clean) -> Menu.COLLECTIONS
            else -> null
        }
    }

    fun badge(menu: Menu, item: Metadata, name: String, enabled: Set<Kind>): Badge? {
        if (item.id != null && menu != Menu.COLLECTIONS) return null
        return when (menu) {
            Menu.STATS_TUNING -> if (Kind.ACCESSORY_MENU in enabled) statsTuningBadge(item.lore) else null
            Menu.ACCESSORY_POWERS -> if (Kind.ACCESSORY_MENU in enabled) accessoryPowerBadge(item.lore) else null
            Menu.ESSENCE_SHOP -> if (Kind.UPGRADE_MENUS in enabled) essenceShopBadge(item.lore, name) else null
            Menu.COMPOSTER_UPGRADES -> if (Kind.UPGRADE_MENUS in enabled) composterUpgradeBadge(item.lore, name) else null
            Menu.GARDEN_UPGRADES -> if (Kind.UPGRADE_MENUS in enabled) loreTierBadge(item.lore.map(::cleanText)) else null
            Menu.COLLECTIONS -> if (Kind.MENU_LEVEL in enabled) collectionBadge(item.lore, name) else null
        }
    }

    private fun isGardenUpgradeMenu(clean: String): Boolean =
        clean == "Configure Plots" ||
            clean == "The Garden" ||
            clean == "Desk" ||
            clean == "The Desk" ||
            clean == "Garden Desk" ||
            clean == "Garden Upgrades" ||
            clean == "Greenhouse Upgrades" ||
            clean == "Plot Upgrades" ||
            clean.startsWith("Desk ") ||
            clean.startsWith("Desk:") ||
            clean.startsWith("Configure Plot")

    private fun collectionBadge(lore: List<String>, name: String): Badge? {
        val lines = lore.map(::cleanText)
        if (lines.any(firstCollectionProgress::matches)) return Badge("0", WHITE, asStackCount = true)
        val roman = collectionName.matchEntire(name)?.groupValues?.get(1) ?: return null
        val level = SkyBlockNumbers.parseRomanNumeral(roman)?.takeIf { it in 1..60 } ?: return null
        return Badge(level.toString(), if (lines.any(collectionProgress::matches)) WHITE else GOLD, asStackCount = true)
    }

    private fun statsTuningBadge(lore: List<String>): Badge? {
        val points = lore.firstNotNullOfOrNull { line ->
            statPoints.matchEntire(cleanText(line))?.groupValues?.get(1)?.let(SkyBlockNumbers::parseGroupedInt)
        }?.takeIf { it > 0 } ?: return null
        return Badge(points.toString(), WHITE)
    }

    private fun accessoryPowerBadge(lore: List<String>): Badge? {
        if (lore.isEmpty()) return null
        val lines = lore.map(::cleanText)
        if (POWER_SELECTED in lines) return Badge(SELECTED_MARK, GOLD)
        if (lines.any { it.equals(SELECT_POWER, ignoreCase = true) }) return Badge(LEARNED_MARK, GREEN)
        val isPowerCard = lines.any(powerCardLine::matches)
        if (isPowerCard && lines.any { it.equals(CLICK_SELECT, ignoreCase = true) }) return Badge(LEARNED_MARK, GREEN)
        return null
    }

    private fun essenceShopBadge(lore: List<String>, name: String): Badge? {
        if (lore.isEmpty()) return null
        val lines = lore.map(::cleanText)
        loreTierBadge(lines)?.let { return it }
        val roman = trailingRoman.find(name)?.groupValues?.get(1) ?: return null
        val tier = SkyBlockNumbers.parseRomanNumeral(roman)?.takeIf { it in 1..39 } ?: return null
        val hasCost = lines.any(essenceCost::matches)
        if (!hasCost && lines.any(essenceMaxedLore::matches)) return Badge(tier.toString(), GOLD)
        if (hasCost) return Badge((tier - 1).coerceAtLeast(0).toString(), WHITE)
        return null
    }

    private fun composterUpgradeBadge(lore: List<String>, name: String): Badge? {
        if (lore.isEmpty()) return null
        val lines = lore.map(::cleanText)
        loreTierBadge(lines)?.let { return it }
        val (_, level) = ComposterLogic.upgrade(name) ?: return null
        val maxed = level >= COMPOSTER_MAX_LEVEL || lines.any(maxedLore::matches)
        return Badge(level.toString(), if (maxed) GOLD else WHITE)
    }

    private fun loreTierBadge(lines: List<String>): Badge? {
        val tier = lines.firstNotNullOfOrNull(::parseTier) ?: return null
        val maxed = (tier.max != null && tier.level >= tier.max) || lines.any(maxedLore::matches)
        return Badge(tier.level.toString(), if (maxed) GOLD else WHITE)
    }

    private fun parseTier(line: String): Tier? {
        val match = labeledTier.matchEntire(line) ?: fractionTier.matchEntire(line) ?: return null
        val level = parseTierNumber(match.groupValues[1])?.takeIf { it in 0..999 } ?: return null
        val maxRaw = match.groupValues[2]
        val max = if (maxRaw.isEmpty()) null else parseTierNumber(maxRaw)?.takeIf { it > 0 } ?: return null
        return Tier(level, max)
    }

    private fun parseTierNumber(raw: String): Int? =
        raw.toIntOrNull() ?: SkyBlockNumbers.parseRomanNumeral(raw)
}
