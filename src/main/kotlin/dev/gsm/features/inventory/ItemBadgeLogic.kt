package dev.gsm.features.inventory

import dev.gsm.core.skyblock.SkyBlockItemUtil.Metadata
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.cleanText
import java.lang.ref.WeakReference
import kotlin.math.roundToInt

internal object ItemBadgeLogic {
    enum class Kind {
        PET_LEVEL,
        STARS,
        BOOK_INITIALS,
        BOOK_TIER,
        MINION_AND_CAKE,
        DRILL_FUEL,
        MENU_LEVEL,
        ACCESSORY_MENU,
        UPGRADE_MENUS,
    }

    data class Badge(val text: String, val color: Int = WHITE, val asStackCount: Boolean = false)

    data class Settings(val kinds: Set<Kind>, val showUpgrade: Boolean)
    data class SlotBadges(val primary: Badge?, val upgrade: Badge?)

    class Cache {
        private data class Entry(val metadata: Metadata, val inMenu: Boolean, val badges: SlotBadges)

        private var screen = WeakReference<Any>(null)
        private var settings = Settings(emptySet(), false)
        private var rawTitle: String? = null
        private var menu: MenuBadgeLogic.Menu? = null
        private val entries = mutableMapOf<Int, Entry>()

        fun prepare(scope: Any, settings: Settings, menuTitle: String? = null) {
            if (screen.get() !== scope) {
                screen = WeakReference(scope)
                rawTitle = null
                menu = null
                entries.clear()
            }
            if (this.settings != settings) {
                this.settings = settings
                entries.clear()
            }
            if (rawTitle != menuTitle) {
                rawTitle = menuTitle
                menu = menuTitle?.let(MenuBadgeLogic::menu)
                entries.clear()
            }
        }

        fun badges(slot: Int, item: Metadata, inMenu: Boolean = true): SlotBadges {
            entries[slot]?.takeIf { it.metadata === item && it.inMenu == inMenu }?.let { return it.badges }
            val activeMenu = if (inMenu) menu else null
            val badges = SlotBadges(
                if (settings.kinds.isEmpty()) null else primaryBadge(item, settings.kinds, activeMenu),
                if (settings.showUpgrade) upgradeIndicator(item) else null,
            )
            entries[slot] = Entry(item, inMenu, badges)
            return badges
        }

        fun clear() {
            screen = WeakReference(null)
            rawTitle = null
            menu = null
            entries.clear()
        }
    }

    internal const val WHITE = 0xFFFFFFFF.toInt()
    internal const val GOLD = 0xFFFFAA00.toInt()
    internal const val GREEN = 0xFF55FF55.toInt()
    private const val YELLOW = 0xFFFFFF55.toInt()
    private const val RED = 0xFFFF5555.toInt()
    private const val MASTER_STARS = "➊➋➌➍➎"
    private const val ROMAN = "[XVI]+"
    private const val UNIT_COUNT = "(?:[0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)(?:\\.[0-9]+)?[kKmM]?"
    private val petLevel = Regex("""^(?:⭐\s*)?\[Lvl (\d{1,3})]\s+\S""")
    private val candyUsed = Regex("""(?:Pet Candy Used: (\d+)\s*/\s*\d+|\(?(\d+)\s*/\s*\d+\)? Pet Candy Used)""", RegexOption.IGNORE_CASE)
    private val trailingTier = Regex("(?:^| )($ROMAN)\\)?$")
    private val potionTier = Regex(" ($ROMAN) Potion(?: \\(.*\\))?$")
    private val shardTier = Regex(" \\([^)]+ ($ROMAN)\\)$")
    private val cakeYear = Regex("""\bYear ([1-9]\d*)\b""", RegexOption.IGNORE_CASE)
    private val fuel = Regex("Fuel: ($UNIT_COUNT)\\s*/\\s*($UNIT_COUNT)(?: Fuel)?", RegexOption.IGNORE_CASE)
    private val menuLevelName = Regex("""^[A-Z][A-Za-z' ]+ ([IVXL]+|\d{1,2})$""")
    private val bookEnchant = Regex("^([A-Za-z][A-Za-z' -]+) ([IVXL]+)$")
    private val menuProgress = Regex("""^Progress to .+|.*\bMAX(?:ED)?\b.*|.*Max Skill level reached!.*""")
    private val firstLevelProgress = Regex("""^Progress to .+ (?:I|1)(?::.*)?$""")
    private const val MASTER_SKULL_PREFIX = "MASTER_SKULL_TIER_"
    private val namedKuudraTiers = mapOf("Basic" to "I", "Hot" to "II", "Burning" to "III", "Fiery" to "IV", "Infernal" to "V")

    fun primaryBadge(item: Metadata, enabled: Set<Kind>, menuTitle: String? = null): Badge? =
        primaryBadge(item, enabled, menuTitle?.let(MenuBadgeLogic::menu))

    internal fun primaryBadge(item: Metadata, enabled: Set<Kind>, menu: MenuBadgeLogic.Menu?): Badge? {
        val name = cleanText(item.displayName)
        if (menu != null) {
            MenuBadgeLogic.badge(menu, item, name, enabled)?.let { return it }
        }
        if (Kind.PET_LEVEL in enabled) petLevelBadge(name)?.let { return it }
        if (Kind.STARS in enabled) starBadge(item.stars, name)?.let { return it }
        if (Kind.BOOK_INITIALS in enabled) bookInitials(item, name)?.let { return Badge(it) }
        if (Kind.BOOK_TIER in enabled) bookTier(item, name)?.let { return Badge(it) }
        if (Kind.MINION_AND_CAKE in enabled) itemTier(item, name)?.let { return Badge(it) }
        if (Kind.DRILL_FUEL in enabled) drillFuelBadge(item.lore)?.let { return it }
        if (Kind.MENU_LEVEL in enabled) return menuLevelBadge(item, name)
        return null
    }

    private fun menuLevelBadge(item: Metadata, name: String): Badge? {
        if (item.id != null) return null
        val number = menuLevelName.matchEntire(name)?.groupValues?.get(1)
            ?: return if (item.lore.any { firstLevelProgress.matches(cleanText(it)) }) Badge("0") else null
        if (item.lore.none { menuProgress.matches(cleanText(it)) }) return null
        val level = (number.toIntOrNull() ?: SkyBlockNumbers.parseRomanNumeral(number))?.takeIf { it in 0..60 } ?: return null
        return Badge(level.toString())
    }

    fun upgradeIndicator(item: Metadata): Badge? {
        val hasPetCandy = item.id == "PET" && item.lore.any { line ->
            val match = candyUsed.matchEntire(cleanText(line)) ?: return@any false
            match.groupValues.drop(1).any { (it.toIntOrNull() ?: 0) > 0 }
        }
        return if (item.isUpgraded || hasPetCandy) Badge("✦", GOLD) else null
    }

    private fun petLevelBadge(name: String): Badge? {
        val level = petLevel.find(name)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1..200 } ?: return null
        return Badge(level.toString(), if (level == 100 || level == 200) GOLD else WHITE)
    }

    private fun starBadge(stars: Int, name: String): Badge? {
        val master = MASTER_STARS.indexOfLast { it in name } + 1
        val total = if (master > 0) 5 + master else if (stars > 0) stars else name.count { it == '✪' }
        return when (total) {
            in 1..5 -> Badge("$total✪", GOLD)
            in 6..10 -> Badge("5+${total - 5}", RED)
            else -> null
        }
    }

    private fun bookInitials(item: Metadata, name: String): String? {
        if (item.id != "ENCHANTED_BOOK" && name.substringBefore(" (") != "Enchanted Book") return null
        val match = item.lore.firstNotNullOfOrNull { bookEnchant.matchEntire(cleanText(it)) } ?: return null
        val level = SkyBlockNumbers.parseRomanNumeral(match.groupValues[2])?.takeIf { it in 1..39 } ?: return null
        val initials = match.groupValues[1].split(' ', '-').filter(String::isNotEmpty).joinToString("") { it.first().uppercase() }
        return initials + level
    }

    private fun bookTier(item: Metadata, name: String): String? = when {
        item.id == "ATTRIBUTE_SHARD" || name.startsWith("Attribute Shard") ->
            romanTier(shardTier, name) ?: item.lore.firstNotNullOfOrNull { tier(cleanText(it)) }
        item.id == "ENCHANTED_BOOK" || name.substringBefore(" (") == "Enchanted Book" ->
            item.lore.firstNotNullOfOrNull { tier(cleanText(it)) } ?: tier(name)
        else -> null
    }

    private fun itemTier(item: Metadata, name: String): String? = when {
        item.id == "NEW_YEAR_CAKE" || "New Year Cake" in name -> {
            fun year(text: String) = cakeYear.find(text)?.groupValues?.get(1)
            year(name) ?: item.lore.firstNotNullOfOrNull { year(cleanText(it)) }
        }
        item.id?.startsWith(MASTER_SKULL_PREFIX) == true ->
            item.id.orEmpty().removePrefix(MASTER_SKULL_PREFIX).takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
        "Minion " in name || item.id?.contains("_GENERATOR_") == true -> tier(name)
        "Potion" in name || item.id == "POTION" ->
            tier(name) ?: romanTier(potionTier, name) ?: item.lore.firstNotNullOfOrNull { line ->
                tier(cleanText(line).substringBefore(" ("))
            }
        "Kuudra" in name -> tier(name) ?: namedKuudraTiers[name.substringBefore(" Kuudra")]
        else -> null
    }

    private fun drillFuelBadge(lore: List<String>): Badge? {
        val match = lore.firstNotNullOfOrNull { fuel.matchEntire(cleanText(it)) } ?: return null
        val current = fuelUnits(match.groupValues[1]) ?: return null
        val capacity = fuelUnits(match.groupValues[2])?.takeIf { it > 0.0 } ?: return null
        val ratio = (current / capacity).coerceAtMost(1.0)
        val color = when {
            ratio >= 0.5 -> GREEN
            ratio >= 0.2 -> YELLOW
            else -> RED
        }
        return Badge("${(ratio * 100).roundToInt()}%", color)
    }

    private fun fuelUnits(text: String): Double? =
        if (text.last().isDigit()) SkyBlockNumbers.parseGroupedDouble(text) else SkyBlockNumbers.parseCompactNumber(text)

    private fun tier(text: String) = romanTier(trailingTier, text)

    private fun romanTier(pattern: Regex, text: String): String? =
        pattern.find(text)?.groupValues?.get(1)?.takeIf { (SkyBlockNumbers.parseRomanNumeral(it) ?: 0) in 1..39 }
}
