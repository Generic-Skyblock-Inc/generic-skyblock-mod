package dev.gsm.features.inventory.itemlist

import dev.gsm.core.data.PriceService
import dev.gsm.core.repo.NeuItem
import dev.gsm.core.repo.NeuItemIds
import dev.gsm.core.repo.NeuPetNumbers
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.core.skyblock.SkyBlockRarity
import dev.gsm.features.foraging.ShardMarket
import dev.gsm.features.inventory.ContainerSearchState
import dev.gsm.features.inventory.DirectStatHit
import dev.gsm.features.inventory.EnchantCatalog
import dev.gsm.features.inventory.ItemLoreIndex
import dev.gsm.features.inventory.SearchMatchScope
import dev.gsm.features.inventory.SearchTerm
import dev.gsm.features.inventory.SearchTermKind
import dev.gsm.util.ColorUtil
import dev.gsm.util.ContainerPanelBounds
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting
import kotlin.math.ceil

internal enum class ItemSort(val label: String) {
    NAME("name"),
    RARITY("rarity"),
    LOWEST_BIN("lowest bin"),
    AVG_BIN("avg bin"),
    ;

    fun orderLabel(reversed: Boolean): String = when (this) {
        NAME -> if (reversed) "Z to A" else "A to Z"
        else -> if (reversed) "lowest first" else "highest first"
    }
}

internal class SortPrices(val version: Long, val byId: Map<String, Double>) {
    companion object {
        val NONE = SortPrices(0, emptyMap())
    }
}

internal enum class ItemCategory(val label: String) {
    ALL("all"),
    WEAPONS("weapons"),
    ARMOR("armor"),
    EQUIPMENT("equipment"),
    TOOLS("tools"),
    ACCESSORIES("accessories"),
    PETS("pets"),
    ENCHANTS("enchants"),
    SHARDS("shards"),
    UPGRADES("upgrades"),
    MINIONS("minions"),
    POTIONS("potions"),
    RUNES("runes"),
    NPCS("NPCs"),
    MOBS("mobs"),
    ;

    val searchOnly: Boolean get() = this == NPCS || this == MOBS
}

internal data class ItemFamily(val key: String, val name: String, val tier: Int)

internal data class ItemFold(val key: String, val name: String, val size: Int, val expanded: Boolean)

internal data class ListCell(val entry: CatalogEntry, val fold: ItemFold? = null, val unfolded: Boolean = false)

internal data class ItemFilter(
    val scope: SearchMatchScope = SearchMatchScope.ALL,
    val category: ItemCategory = ItemCategory.ALL,
    val rarity: String? = null,
    val hideCosmetics: Boolean = false,
) {
    val active: Boolean
        get() = scope != SearchMatchScope.ALL || category != ItemCategory.ALL || rarity != null || hideCosmetics

    fun matches(entry: CatalogEntry): Boolean {
        if (hideCosmetics && entry.isCosmetic) return false
        if (category != ItemCategory.ALL && entry.category != category) return false
        if (rarity != null && !rarity.equals(entry.rarity, ignoreCase = true)) return false
        return true
    }

    fun summary(): String = buildList {
        if (scope != SearchMatchScope.ALL) add("match ${scope.label}")
        if (category != ItemCategory.ALL) add(category.label)
        rarity?.let { add(it.lowercase()) }
        if (hideCosmetics) add("no cosmetics")
    }.joinToString(", ").ifEmpty { "none" }
}

internal class CatalogEntry(
    val item: NeuItem,
    reforgeStats: Map<String, Double> = emptyMap(),
    petNumbers: NeuPetNumbers? = null,
) {
    constructor(item: NeuItem) : this(item, emptyMap(), null)

    val rarity: String? = ItemListLogic.rarityOf(item.lore)
    val rarityRank: Int = ItemListLogic.rarityRank(rarity)
    private val displayName = ItemListLogic.displayName(item, rarity)
    val sortName = (ItemListLogic.numberedBookName(item) ?: displayName).lowercase()
    val searchIdLower = "${item.id} ${item.id.replace('_', ' ').replace(';', ' ')}".lowercase()
    val searchName = "${item.plainName} $displayName $sortName ${item.id} ${item.id.replace('_', ' ').replace(';', ' ')}"
    val loreIndex: ItemLoreIndex = ItemLoreIndex.fromStripped(
        item.lore.map(::stripFormatting),
        petStats = petNumbers?.statsHigh?.entries?.associate { (key, value) -> key.lowercase().replace('_', ' ') to value }.orEmpty(),
        petOther = petNumbers?.otherHigh.orEmpty(),
        reforgeStats = reforgeStats,
        displayName = item.plainName,
        minecraftId = item.minecraftId,
    )
    val category: ItemCategory = ItemListLogic.categoryOf(item, loreIndex.typeTags)
    val family: ItemFamily? = ItemListLogic.familyOf(item)
    val isCosmetic: Boolean = "cosmetic" in loreIndex.typeTags
    val marketIds: List<String> = NeuItemIds.marketCandidates(item.id)
}

internal class ItemCatalog(val index: NeuRepoIndex) {
    val entries: List<CatalogEntry> = run {
        val reforgeByStone = buildMap<String, Map<String, Double>> {
            for (stone in index.reforgeStones.values) {
                val best = LinkedHashMap<String, Double>()
                for (tierStats in stone.stats.values) {
                    for ((stat, raw) in tierStats) {
                        val value = raw.replace(",", "").toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 } ?: continue
                        val key = stat.lowercase().replace('_', ' ')
                        best[key] = maxOf(best[key] ?: 0.0, value)
                    }
                }
                if (best.isNotEmpty()) put(stone.stoneId, best)
            }
        }
        val built = index.items.values.map { item ->
            val pet = ItemListLogic.petNumbers(index, item)
            CatalogEntry(item, reforgeByStone[item.id].orEmpty(), pet)
        }
        ItemListLogic.sorted(built, ItemSort.NAME, emptySet())
    }

    private val browsable: List<CatalogEntry> =
        if (entries.none { it.category.searchOnly }) entries else entries.filterNot { it.category.searchOnly }

    val firstShown: List<CatalogEntry> = ItemListLogic.cells(browsable, emptySet(), emptySet()).map { it.entry }

    fun matching(
        query: ContainerSearchState, sort: ItemSort, lore: Boolean, favourites: Set<String>, onlyFavourites: Boolean,
        reversed: Boolean = false, prices: SortPrices = SortPrices.NONE, filter: ItemFilter = ItemFilter(),
        hidden: Set<String> = emptySet(),
    ): List<CatalogEntry> {
        val hasQuery = query.clauses.isNotEmpty()
        val browsing = !hasQuery && !onlyFavourites && filter.category == ItemCategory.ALL
        val matches = if (browsing && !filter.active && hidden.isEmpty() && favourites.isEmpty()) browsable else entries.filter { entry ->
            val searchableName = if (filter.scope == SearchMatchScope.NAME) entry.sortName else entry.searchName
            entry.item.id !in hidden &&
                (!browsing || !entry.category.searchOnly || entry.item.id in favourites) &&
                (!onlyFavourites || entry.item.id in favourites) &&
                filter.matches(entry) &&
                query.matchesPrepared(searchableName, entry.loreIndex, entry.rarity, lore, filter.scope)
        }
        if (hasQuery && ItemListLogic.hasRankingTerms(query)) {
            return ItemListLogic.ranked(matches, query, sort, lore, favourites, reversed, prices.byId, filter.scope)
        }
        if (sort == ItemSort.NAME && !reversed && (favourites.isEmpty() || onlyFavourites)) return matches
        return ItemListLogic.sorted(matches, sort, favourites, reversed, prices.byId)
    }
}

internal data class PetPreview(val name: String, val lore: List<String>, val maxLevel: Int?)

internal data class ItemPage(val index: Int, val count: Int, val range: IntRange)

internal class WheelSteps {
    private var remainder = 0.0

    fun take(amount: Double): Int {
        if (!amount.isFinite()) return 0
        val sum = remainder + amount
        val nearest = kotlin.math.round(sum)
        val snapped = if (kotlin.math.abs(sum - nearest) < 1e-9) nearest else sum
        val whole = snapped.toInt()
        remainder = snapped % 1.0
        return whole
    }

    fun clear() {
        remainder = 0.0
    }
}

internal enum class PanelControl { PREVIOUS, NEXT, SORT, FILTER, FAV }

internal sealed interface FilterMenuAction {
    data class Scope(val scope: SearchMatchScope) : FilterMenuAction
    data class Category(val category: ItemCategory) : FilterMenuAction
    data class Rarity(val rarity: String?) : FilterMenuAction
    data object ToggleCosmetics : FilterMenuAction
    data object Clear : FilterMenuAction
    data class Sort(val sort: ItemSort) : FilterMenuAction
    data class Order(val reversed: Boolean) : FilterMenuAction
}

internal data class FilterMenuChip(
    val bounds: ContainerPanelBounds,
    val label: String,
    val action: FilterMenuAction,
    val selected: Boolean,
    val accentColor: Int? = null,
)

internal data class FilterMenuSection(val label: String, val x: Int, val y: Int)

internal data class FilterMenuLayout(
    val bounds: ContainerPanelBounds,
    val sections: List<FilterMenuSection>,
    val chips: List<FilterMenuChip>,
) {
    fun actionAt(mouseX: Int, mouseY: Int): FilterMenuAction? =
        chips.firstOrNull { it.bounds.contains(mouseX, mouseY) }?.action
}

internal data class PanelLayout(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val columns: Int,
    val rows: Int,
    val gridX: Int,
    val gridY: Int,
    val pagerY: Int,
    val searchY: Int,
    val hasSearch: Boolean = true,
) {
    val pageSize: Int get() = columns * rows

    fun contains(mouseX: Int, mouseY: Int): Boolean = mouseX in x until x + width && mouseY in y until y + height

    fun edgeContains(mouseX: Int, mouseY: Int): Boolean =
        mouseX in x - ItemListLogic.EDGE_GRAB until x + ItemListLogic.EDGE_GRAB && mouseY in y until y + height

    fun cellAt(mouseX: Int, mouseY: Int): Int? {
        if (mouseX < gridX || mouseY < gridY) return null
        val column = (mouseX - gridX) / ItemListLogic.CELL
        val row = (mouseY - gridY) / ItemListLogic.CELL
        if (column >= columns || row >= rows) return null
        return row * columns + column
    }

    fun cellX(cell: Int): Int = gridX + cell % columns * ItemListLogic.CELL

    fun cellY(cell: Int): Int = gridY + cell / columns * ItemListLogic.CELL

    fun searchContains(mouseX: Int, mouseY: Int): Boolean =
        hasSearch &&
            mouseX in x + ItemListLogic.PADDING until x + width - ItemListLogic.PADDING &&
            mouseY in searchY until searchY + ItemListLogic.SEARCH_HEIGHT

    val bounds get() = ContainerPanelBounds(x - ItemListLogic.EDGE_GRAB, y, width + ItemListLogic.EDGE_GRAB, height)

    val compact get() = columns < ItemListLogic.WIDE_COLUMNS
    val pagerWidth get() = minOf(ItemListLogic.PAGER_BUTTON, columns * ItemListLogic.CELL / 2)
    val sortWidth get() = 28
    val filterWidth get() = 34
    val favWidth get() = 22

    val pageLabelLeft: Int
        get() {
            val left = x + ItemListLogic.PADDING
            return if (compact) left + pagerWidth + 2 else left + pagerWidth + 1 + sortWidth + 1 + filterWidth + 2
        }

    val pageLabelRight: Int
        get() {
            val right = x + width - ItemListLogic.PADDING
            return if (compact) right - pagerWidth - 2 else right - pagerWidth - 1 - favWidth - 2
        }

    fun controlBounds(control: PanelControl): ContainerPanelBounds {
        val left = x + ItemListLogic.PADDING
        val right = x + width - ItemListLogic.PADDING
        if (compact) {
            val row2 = pagerY + ItemListLogic.PAGER_HEIGHT + 1
            val inner = right - left
            val slot = ((inner - 2) / 3).coerceAtLeast(1)
            val secondX = left + slot + 1
            val thirdX = secondX + slot + 1
            return when (control) {
                PanelControl.PREVIOUS -> ContainerPanelBounds(left, pagerY, pagerWidth, ItemListLogic.PAGER_HEIGHT)
                PanelControl.NEXT -> ContainerPanelBounds(right - pagerWidth, pagerY, pagerWidth, ItemListLogic.PAGER_HEIGHT)
                PanelControl.SORT -> ContainerPanelBounds(left, row2, slot, ItemListLogic.PAGER_HEIGHT)
                PanelControl.FILTER -> ContainerPanelBounds(secondX, row2, slot, ItemListLogic.PAGER_HEIGHT)
                PanelControl.FAV -> ContainerPanelBounds(thirdX, row2, (right - thirdX).coerceAtLeast(1), ItemListLogic.PAGER_HEIGHT)
            }
        }
        return when (control) {
            PanelControl.PREVIOUS -> ContainerPanelBounds(left, pagerY, pagerWidth, ItemListLogic.PAGER_HEIGHT)
            PanelControl.NEXT -> ContainerPanelBounds(right - pagerWidth, pagerY, pagerWidth, ItemListLogic.PAGER_HEIGHT)
            PanelControl.SORT -> ContainerPanelBounds(left + pagerWidth + 1, pagerY, sortWidth, ItemListLogic.PAGER_HEIGHT)
            PanelControl.FILTER -> ContainerPanelBounds(left + pagerWidth + 1 + sortWidth + 1, pagerY, filterWidth, ItemListLogic.PAGER_HEIGHT)
            PanelControl.FAV -> ContainerPanelBounds(right - pagerWidth - 1 - favWidth, pagerY, favWidth, ItemListLogic.PAGER_HEIGHT)
        }
    }
}

internal data class PriceLine(val label: String, val coins: Double)

internal object ItemListLogic {
    const val CELL = 18
    const val PADDING = 4
    const val GAP = 6
    const val MARGIN = 4
    const val PAGER_HEIGHT = 12
    const val PAGER_BUTTON = 14
    const val SEARCH_HEIGHT = 14
    const val MIN_COLUMNS = 1
    const val MIN_ROWS = 2
    const val MAX_COLUMNS = 30
    const val EDGE_GRAB = 3
    const val WIDE_COLUMNS = 9
    private const val MENU_PAD = 5
    private const val MENU_GAP = 3
    private const val MENU_CHIP = 12
    private const val MENU_LABEL = 10

    val filterRarities: List<Pair<String, Int>> = listOf(
        SkyBlockRarity.COMMON, SkyBlockRarity.UNCOMMON, SkyBlockRarity.RARE, SkyBlockRarity.EPIC,
        SkyBlockRarity.LEGENDARY, SkyBlockRarity.MYTHIC, SkyBlockRarity.SPECIAL,
    ).map { it.label to ColorUtil.withAlpha(it.color, 0xFF) }

    private val npcName = Regex("""\((?:.+ )?NPC\)$""", RegexOption.IGNORE_CASE)
    private val mobName = Regex("""\((?:.+ )?(?:Monster|Creature|Boss|Miniboss|Mayor|Animal)\)$""", RegexOption.IGNORE_CASE)
    private val tieredId = Regex("""^(.+)(?:;|(?<=_GENERATOR)_)(\d+)$""")
    private val tierNumeral = Regex(""" [IVXL]+(?= Potion$|$)""")

    fun familyOf(item: NeuItem): ItemFamily? {
        val (key, tier) = tieredId.matchEntire(item.id)?.destructured ?: return null
        val number = tier.toIntOrNull() ?: return null
        val name = if (isEnchantedBook(item)) enchantName(item, number) else tierNumeral.replace(cleanName(item.plainName), "")
        return ItemFamily(key, name, number)
    }

    fun cells(entries: List<CatalogEntry>, favourites: Set<String>, expanded: Set<String>): List<ListCell> {
        val families = entries.filter { it.family != null && it.item.id !in favourites }.groupBy { it.family?.key }.filterValues { it.size > 1 }
        val placed = HashSet<String>()
        return buildList(entries.size) {
            for (entry in entries) {
                val family = entry.family?.takeIf { entry.item.id !in favourites }
                val members = family?.let { families[it.key] }
                if (family == null || members == null) {
                    add(ListCell(entry))
                    continue
                }
                if (!placed.add(family.key)) continue
                val tiers = members.sortedBy { it.family?.tier }
                val open = family.key in expanded
                add(ListCell(tiers.first(), ItemFold(family.key, family.name, tiers.size, open)))
                if (open) tiers.mapTo(this) { ListCell(it, unfolded = true) }
            }
        }
    }

    fun categoryOf(item: NeuItem, typeTags: Set<String>): ItemCategory = when {
        npcName.containsMatchIn(item.plainName) -> ItemCategory.NPCS
        mobName.containsMatchIn(item.plainName) -> ItemCategory.MOBS
        "_GENERATOR_" in item.id -> ItemCategory.MINIONS
        item.id.startsWith("POTION_") -> ItemCategory.POTIONS
        "_RUNE;" in item.id -> ItemCategory.RUNES
        "weapons" in typeTags -> ItemCategory.WEAPONS
        "armor" in typeTags -> ItemCategory.ARMOR
        "equipment" in typeTags -> ItemCategory.EQUIPMENT
        "tools" in typeTags -> ItemCategory.TOOLS
        "accessories" in typeTags -> ItemCategory.ACCESSORIES
        "pets" in typeTags -> ItemCategory.PETS
        "enchants" in typeTags -> ItemCategory.ENCHANTS
        "shards" in typeTags -> ItemCategory.SHARDS
        "upgrades" in typeTags -> ItemCategory.UPGRADES
        else -> ItemCategory.ALL
    }

    private fun String.capitalized(): String = replaceFirstChar(Char::uppercaseChar)

    private class MenuBuilder(layout: PanelLayout, screenWidth: Int, private val textWidth: (String) -> Int) {
        val width = maxOf(layout.width - 2 * PADDING, 148).coerceAtMost(screenWidth - 2 * MARGIN)
        val x = ((layout.x + layout.width - PADDING).coerceAtMost(screenWidth - MARGIN) - width).coerceAtLeast(MARGIN)
        val sections = ArrayList<FilterMenuSection>()
        val chips = ArrayList<FilterMenuChip>()
        var height = MENU_PAD
            private set
        private val innerWidth = (width - 2 * MENU_PAD).coerceAtLeast(60)

        fun section(title: String, items: List<MenuItem>) {
            sections.add(FilterMenuSection(title, x + MENU_PAD, height))
            height += MENU_LABEL
            row(items)
        }

        fun row(items: List<MenuItem>) {
            val left = x + MENU_PAD
            var cursor = left
            for (item in items) {
                val label = item.label.capitalized()
                val chipWidth = (textWidth(label) + 8).coerceAtMost(innerWidth)
                if (cursor > left && cursor + chipWidth > left + innerWidth) {
                    cursor = left
                    height += MENU_CHIP + MENU_GAP
                }
                chips.add(FilterMenuChip(ContainerPanelBounds(cursor, height, chipWidth, MENU_CHIP), label, item.action, item.selected, item.color))
                cursor += chipWidth + MENU_GAP
            }
            height += MENU_CHIP + MENU_PAD
        }
    }

    private class MenuItem(val label: String, val action: FilterMenuAction, val selected: Boolean, val color: Int? = null)

    private fun menuLayout(
        layout: PanelLayout, screenWidth: Int, screenHeight: Int, textWidth: (String) -> Int, build: MenuBuilder.() -> Unit,
    ): FilterMenuLayout {
        val menu = MenuBuilder(layout, screenWidth, textWidth).apply(build)
        val top = layout.gridY.coerceAtMost((screenHeight - MARGIN - menu.height).coerceAtLeast(MARGIN))
        return FilterMenuLayout(
            ContainerPanelBounds(menu.x, top, menu.width, menu.height),
            menu.sections.map { it.copy(y = it.y + top) },
            menu.chips.map { it.copy(bounds = it.bounds.copy(y = it.bounds.y + top)) },
        )
    }

    fun sortMenuLayout(
        layout: PanelLayout, screenWidth: Int, screenHeight: Int, sort: ItemSort, reversed: Boolean, textWidth: (String) -> Int,
    ): FilterMenuLayout = menuLayout(layout, screenWidth, screenHeight, textWidth) {
        section("Sort by", ItemSort.entries.map { MenuItem(it.label.replace("bin", "BIN"), FilterMenuAction.Sort(it), it == sort) })
        section("Order", listOf(false, true).map { MenuItem(sort.orderLabel(it), FilterMenuAction.Order(it), it == reversed) })
    }

    fun filterMenuLayout(
        layout: PanelLayout, screenWidth: Int, screenHeight: Int, filter: ItemFilter, textWidth: (String) -> Int,
    ): FilterMenuLayout = menuLayout(layout, screenWidth, screenHeight, textWidth) {
        section("Match", SearchMatchScope.entries.map { MenuItem(it.label, FilterMenuAction.Scope(it), filter.scope == it) })
        section("Type", ItemCategory.entries.map { MenuItem(it.label, FilterMenuAction.Category(it), filter.category == it) })
        section("Rarity", listOf(MenuItem("any", FilterMenuAction.Rarity(null), filter.rarity == null)) + filterRarities.map { (name, color) ->
            MenuItem(name.lowercase(), FilterMenuAction.Rarity(name), name.equals(filter.rarity, ignoreCase = true), color)
        })
        row(listOfNotNull(
            MenuItem("Hide cosmetics", FilterMenuAction.ToggleCosmetics, filter.hideCosmetics),
            MenuItem("Clear filter", FilterMenuAction.Clear, false).takeIf { filter.active },
        ))
    }

    private val rarityLine = Regex("""^(?:a )?(${SkyBlockRarity.LABEL_PATTERN})\b""")
    private val notRarity = Regex("""^RARE CROPS?$""")
    const val PET_LEVEL = "{LVL}"
    private val levelPlaceholder = Regex("""\[Lvl (?:\{LVL}|\d+)]\s*""")

    fun cleanName(name: String): String = levelPlaceholder.replace(name, "")

    fun isPet(item: NeuItem): Boolean = levelPlaceholder.containsMatchIn(item.plainName) && ';' in item.id

    fun petNumbers(index: NeuRepoIndex, item: NeuItem): NeuPetNumbers? {
        if (!isPet(item)) return null
        val rarity = rarityOf(item.lore) ?: return null
        return index.petNumbers[item.id.substringBeforeLast(';')]?.get(rarity)
    }

    fun petPreview(item: NeuItem, numbers: NeuPetNumbers, maxed: Boolean): PetPreview {
        val level = if (maxed) numbers.maxLevel else numbers.minLevel
        return PetPreview(
            name = item.displayName.replace(PET_LEVEL, level.toString()),
            lore = item.lore.map { numbers.fill(it, level) },
            maxLevel = numbers.maxLevel.takeUnless { maxed },
        )
    }

    fun displayName(item: NeuItem, rarity: String? = null): String {
        val name = cleanName(item.plainName).ifEmpty { item.id }
        val tier = item.id.substringAfterLast(';', "").toIntOrNull() ?: return name
        return when {
            isEnchantedBook(item) -> "${enchantName(item, tier)} ${SkyBlockNumbers.romanLevel(tier)}"
            item.plainName.contains("{LVL}") -> "$name (${(rarity ?: rarityOf(item.lore))?.lowercase() ?: tier})"
            item.id.startsWith("POTION_") -> "$name (tier $tier)"
            else -> name
        }
    }

    fun numberedBookName(item: NeuItem): String? =
        bookTier(item)?.let { tier -> "${enchantName(item, tier)} $tier" }

    fun enchantLine(item: NeuItem): String? {
        val numeral = SkyBlockNumbers.romanLevel(bookTier(item) ?: return null)
        return item.lore.firstOrNull { stripFormatting(it).trim().endsWith(" $numeral") }
    }

    private fun enchantName(item: NeuItem, tier: Int): String =
        enchantLine(item)?.let { stripFormatting(it).trim().removeSuffix(" ${SkyBlockNumbers.romanLevel(tier)}") }
            ?: EnchantCatalog.fallbackName(item.id.substringBeforeLast(';'))

    private fun bookTier(item: NeuItem): Int? =
        if (isEnchantedBook(item)) item.id.substringAfterLast(';', "").toIntOrNull() else null

    private fun isEnchantedBook(item: NeuItem): Boolean = item.minecraftId.substringAfter(':') == "enchanted_book"

    fun rarityOf(lore: List<String>): String? = lore.asReversed().firstNotNullOfOrNull { line ->
        val text = stripFormatting(line).trim()
        if (notRarity.matches(text)) null else rarityLine.find(text)?.groupValues?.get(1)
    }

    fun rarityRank(rarity: String?): Int =
        SkyBlockRarity.ofLabel(rarity)?.takeIf { it <= SkyBlockRarity.ADMIN }?.ordinal ?: -1

    fun sorted(
        entries: List<CatalogEntry>, sort: ItemSort, favourites: Set<String>,
        reversed: Boolean = false, prices: Map<String, Double> = emptyMap(),
    ): List<CatalogEntry> {
        val byName = compareBy<CatalogEntry>({ it.sortName }, { it.item.id })
        fun <T> Comparator<T>.inDirection() = if (reversed) reversed() else this
        val favouritesFirst = compareBy<CatalogEntry> { it.item.id !in favourites }
        return when (sort) {
            ItemSort.NAME -> entries.sortedWith(favouritesFirst.then(byName.inDirection()))
            ItemSort.RARITY -> entries.sortedWith(favouritesFirst.then(compareByDescending<CatalogEntry> { it.rarityRank }.inDirection()).then(byName))
            ItemSort.LOWEST_BIN, ItemSort.AVG_BIN -> entries
                .map { PricedEntry(it, price(it, prices)) }
                .sortedWith(
                    compareBy<PricedEntry, CatalogEntry>(favouritesFirst) { it.entry }
                        .thenBy { it.price == null }
                        .then(compareByDescending<PricedEntry> { it.price }.inDirection())
                        .then(compareBy(byName) { it.entry }),
                )
                .map { it.entry }
        }
    }

    private class PricedEntry(val entry: CatalogEntry, val price: Double?)

    private class RankedEntry(val entry: CatalogEntry, val rank: SearchRank, val price: Double?)

    private data class SearchRank(val bucket: Int, val subTier: Int, val negStat: Double, val negRarity: Int) : Comparable<SearchRank> {
        override fun compareTo(other: SearchRank): Int {
            val byBucket = bucket.compareTo(other.bucket)
            if (byBucket != 0) return byBucket
            val bySubTier = subTier.compareTo(other.subTier)
            if (bySubTier != 0) return bySubTier
            val byStat = negStat.compareTo(other.negStat)
            if (byStat != 0) return byStat
            return negRarity.compareTo(other.negRarity)
        }
    }

    fun hasRankingTerms(query: ContainerSearchState): Boolean =
        query.clauses.any { clause -> clause.any { !it.negated && it.kind != SearchTermKind.RARITY && it.kind != SearchTermKind.TYPE } }

    fun ranked(
        entries: List<CatalogEntry>,
        query: ContainerSearchState,
        sort: ItemSort,
        searchLore: Boolean,
        favourites: Set<String>,
        reversed: Boolean = false,
        prices: Map<String, Double> = emptyMap(),
        scope: SearchMatchScope = SearchMatchScope.ALL,
    ): List<CatalogEntry> {
        val byName = compareBy<CatalogEntry>({ it.sortName }, { it.item.id })
        val favouritesFirst = compareBy<CatalogEntry> { it.item.id !in favourites }
        fun <T> Comparator<T>.inDirection() = if (reversed) reversed() else this
        val needsPrices = sort == ItemSort.LOWEST_BIN || sort == ItemSort.AVG_BIN
        val rankedEntries = entries.map { entry ->
            RankedEntry(entry, bestRank(entry, query, searchLore, scope), if (needsPrices) price(entry, prices) else null)
        }
        val order: Comparator<RankedEntry> = when (sort) {
            ItemSort.NAME -> compareBy<RankedEntry> { it.rank }.then(compareBy(byName) { it.entry }).inDirection()
            ItemSort.RARITY -> compareBy<RankedEntry> { it.rank.bucket }
                .then(compareByDescending<RankedEntry> { it.entry.rarityRank }.inDirection())
                .thenBy { it.rank.subTier }
                .thenBy { it.rank.negStat }
                .then(compareBy(byName) { it.entry })
            ItemSort.LOWEST_BIN, ItemSort.AVG_BIN -> compareBy<RankedEntry> { it.rank.bucket }
                .thenBy { it.price == null }
                .then(compareByDescending<RankedEntry> { it.price }.inDirection())
                .thenBy { it.rank.subTier }
                .thenBy { it.rank.negStat }
                .then(compareBy(byName) { it.entry })
        }
        return rankedEntries
            .sortedWith(compareBy<RankedEntry, CatalogEntry>(favouritesFirst) { it.entry }.then(order))
            .map { it.entry }
    }

    private fun bestRank(entry: CatalogEntry, query: ContainerSearchState, searchLore: Boolean, scope: SearchMatchScope): SearchRank {
        var best: SearchRank? = null
        val searchableName = if (scope == SearchMatchScope.NAME) entry.sortName else entry.searchName
        for (clause in query.clauses) {
            if (!query.matchesClause(clause, searchableName, entry.loreIndex, entry.rarity, searchLore, scope)) continue
            val candidate = rankClause(entry, clause, scope)
            if (best == null || candidate < best) best = candidate
        }
        return best ?: SearchRank(3, 0, 0.0, -entry.rarityRank)
    }

    private fun rankClause(entry: CatalogEntry, clause: List<SearchTerm>, scope: SearchMatchScope): SearchRank {
        val statTerms = clause.filter { !it.negated && it.kind == SearchTermKind.STAT }
        if (statTerms.isNotEmpty()) return rankStatTerms(entry, statTerms)
        val loreTerms = clause.filter { !it.negated && it.kind == SearchTermKind.LORE }
        val textTerms = clause.filter { !it.negated && it.kind == SearchTermKind.ANY }
        if (loreTerms.isNotEmpty() && textTerms.isEmpty()) return rankLoreTerms(entry, loreTerms)
        if (loreTerms.isNotEmpty()) {
            rankStatMatch(entry, loreTerms)?.let { return it }
        }
        if (textTerms.isNotEmpty()) {
            return when (scope) {
                SearchMatchScope.STATS -> rankStatTerms(entry, textTerms)
                SearchMatchScope.LORE -> rankLoreTerms(entry, textTerms)
                SearchMatchScope.NAME, SearchMatchScope.ALL -> rankTextTerms(entry, textTerms)
            }
        }
        return SearchRank(3, 0, 0.0, -entry.rarityRank)
    }

    private fun rankStatTerms(entry: CatalogEntry, terms: List<SearchTerm>): SearchRank {
        var best: SearchRank? = null
        val phrase = terms.joinToString(" ") { it.valueLower }
        val phraseHit = rankSingleStat(entry, phrase)
        if (phraseHit != null) best = phraseHit
        if (terms.size > 1 || best == null) {
            for (term in terms) {
                val candidate = rankSingleStat(entry, term.valueLower) ?: continue
                if (best == null || candidate < best) best = candidate
            }
        }
        return best ?: SearchRank(1, 3, 0.0, -entry.rarityRank)
    }

    private fun rankSingleStat(entry: CatalogEntry, needle: String): SearchRank? {
        val direct = entry.loreIndex.directStat(needle)
        if (direct != null && direct.exact) return SearchRank(1, 0, -direct.value, -entry.rarityRank)
        if (direct != null) return SearchRank(1, 1, -direct.value, -entry.rarityRank)
        val prose = entry.loreIndex.proseStat(needle, allowPartial = true) ?: return null
        return if (prose > 0.0) SearchRank(1, 2, -prose, -entry.rarityRank)
        else SearchRank(1, 3, 0.0, -entry.rarityRank)
    }

    private fun rankLoreTerms(entry: CatalogEntry, terms: List<SearchTerm>): SearchRank =
        rankStatMatch(entry, terms) ?: SearchRank(3, 0, 0.0, -entry.rarityRank)

    private fun rankStatMatch(entry: CatalogEntry, terms: List<SearchTerm>): SearchRank? {
        val phrase = terms.joinToString(" ") { it.valueLower }
        val direct = bestDirectStat(entry, phrase, terms)
        if (direct != null && direct.exact) return SearchRank(1, 0, -direct.value, -entry.rarityRank)
        val prose = bestProseStat(entry, phrase, terms)
        if (prose != null && prose > 0.0) return SearchRank(1, 1, -prose, -entry.rarityRank)
        if (direct != null) return SearchRank(1, 2, -direct.value, -entry.rarityRank)
        if (prose != null) return SearchRank(1, 3, 0.0, -entry.rarityRank)
        return null
    }

    private fun rankTextTerms(entry: CatalogEntry, terms: List<SearchTerm>): SearchRank {
        val phrase = terms.joinToString(" ") { it.valueLower }
        val allInDisplay = terms.all { it.valueLower in entry.sortName }
        if (allInDisplay) {
            val subTier = when {
                entry.sortName == phrase -> 0
                startsWithWord(entry.sortName, phrase) -> 1
                entry.sortName.startsWith(phrase) -> 2
                containsWordStart(entry.sortName, phrase) -> 3
                else -> 4
            }
            return SearchRank(0, subTier, 0.0, 0)
        }
        rankStatMatch(entry, terms)?.let { return it }
        if (entry.loreIndex.matchesType(phrase) || (terms.size > 1 && terms.any { entry.loreIndex.matchesType(it.valueLower) })) {
            return SearchRank(2, 0, 0.0, -entry.rarityRank)
        }
        if (terms.all { it.valueLower in entry.sortName || it.valueLower in entry.searchIdLower }) {
            return SearchRank(2, 1, 0.0, 0)
        }
        return SearchRank(3, 0, 0.0, -entry.rarityRank)
    }

    private fun bestDirectStat(entry: CatalogEntry, phrase: String, terms: List<SearchTerm>): DirectStatHit? {
        var best = entry.loreIndex.directStat(phrase)
        if (best != null && best.exact) return best
        if (terms.size > 1) {
            for (term in terms) {
                val candidate = entry.loreIndex.directStat(term.valueLower) ?: continue
                if (best == null || (candidate.exact && !best.exact) || (candidate.exact == best.exact && candidate.value > best.value)) {
                    best = candidate
                }
            }
        }
        return best
    }

    private fun bestProseStat(entry: CatalogEntry, phrase: String, terms: List<SearchTerm>): Double? {
        var best = entry.loreIndex.proseStat(phrase)
        if (terms.size > 1) {
            for (term in terms) {
                val candidate = entry.loreIndex.proseStat(term.valueLower) ?: continue
                if (best == null || candidate > best) best = candidate
            }
        }
        return best
    }

    private fun startsWithWord(text: String, prefix: String): Boolean =
        text.startsWith(prefix) && (text.length == prefix.length || !text[prefix.length].isLetterOrDigit())

    private fun containsWordStart(text: String, needle: String): Boolean {
        if (needle.isEmpty()) return true
        var from = 0
        while (true) {
            val idx = text.indexOf(needle, from)
            if (idx < 0) return false
            if (idx == 0 || !text[idx - 1].isLetterOrDigit()) return true
            from = idx + 1
        }
    }

    private fun price(entry: CatalogEntry, prices: Map<String, Double>): Double? =
        entry.marketIds.firstNotNullOfOrNull { candidate -> prices[candidate]?.takeIf { it > 0.0 && it.isFinite() } }

    fun page(total: Int, pageSize: Int, requested: Int): ItemPage {
        if (pageSize <= 0) return ItemPage(0, 1, IntRange.EMPTY)
        val count = ceil(total / pageSize.toDouble()).toInt().coerceAtLeast(1)
        val index = requested.coerceIn(0, count - 1)
        val start = index * pageSize
        return ItemPage(index, count, start until minOf(total, start + pageSize))
    }

    fun pageFromFirst(total: Int, pageSize: Int, first: Int): ItemPage {
        if (total <= 0 || pageSize <= 0) return ItemPage(0, 1, 0 until 0)
        val start = first.coerceIn(0, total - 1)
        return page(total, pageSize, start / pageSize).copy(range = start until minOf(total, start + pageSize))
    }

    private fun columnsThatFit(screenWidth: Int, reservedRight: Int): Int =
        (screenWidth - MARGIN - (reservedRight + GAP) - 2 * PADDING) / CELL

    fun draggedColumns(screenWidth: Int, reservedRight: Int, edgeX: Int): Int {
        val wanted = Math.round((screenWidth - MARGIN - edgeX - 2 * PADDING) / CELL.toDouble()).toInt()
        val limit = columnsThatFit(screenWidth, reservedRight).coerceIn(MIN_COLUMNS, MAX_COLUMNS)
        return wanted.coerceIn(MIN_COLUMNS, limit)
    }

    fun panelLayout(
        screenWidth: Int, screenHeight: Int, reservedRight: Int, maxColumns: Int,
        occupied: List<ContainerPanelBounds> = emptyList(), showSearch: Boolean = true,
    ): PanelLayout? {
        val right = screenWidth - MARGIN
        val columns = minOf(maxColumns, columnsThatFit(screenWidth, reservedRight))
        if (columns < MIN_COLUMNS) return null
        val full = fitPanel(right, MARGIN, screenHeight - MARGIN, columns, showSearch) ?: return null
        if (occupied.none(full.bounds::intersects)) return full
        var best: PanelLayout? = null
        val rightEdges = listOf(right) + occupied.map { it.x }.filter { it in reservedRight + GAP..right }.distinct()
        for (edge in rightEdges) {
            val availableColumns = minOf(columns, (edge - reservedRight - GAP - 2 * PADDING) / CELL)
            for (count in availableColumns downTo MIN_COLUMNS) {
                val left = edge - count * CELL - 2 * PADDING - EDGE_GRAB
                val blockers = occupied.filter { it.x < edge && it.x + it.width > left }.sortedBy { it.y }
                var top = MARGIN
                fun consider(bottom: Int) {
                    val candidate = fitPanel(edge, top, minOf(bottom, screenHeight - MARGIN), count, showSearch) ?: return
                    if (candidate.pageSize > (best?.pageSize ?: 0)) best = candidate
                }
                for (blocker in blockers) {
                    consider(blocker.y)
                    top = maxOf(top, blocker.y + blocker.height)
                }
                consider(screenHeight - MARGIN)
            }
        }
        return best
    }

    private fun fitPanel(right: Int, y: Int, bottom: Int, columns: Int, showSearch: Boolean): PanelLayout? {
        val width = columns * CELL + 2 * PADDING
        val x = right - width
        val height = bottom - y
        val pagerY = y + PADDING
        val controlsHeight = if (columns < WIDE_COLUMNS) 2 * PAGER_HEIGHT + 1 else PAGER_HEIGHT
        val gridY = pagerY + controlsHeight + PADDING
        val searchY = bottom - PADDING - SEARCH_HEIGHT
        val gridBottom = if (showSearch) searchY - PADDING else bottom - PADDING
        val rows = (gridBottom - gridY) / CELL
        if (rows < MIN_ROWS) return null
        return PanelLayout(x, y, width, height, columns, rows, x + PADDING, gridY, pagerY, searchY, showSearch)
    }

    fun bazaarProduct(item: NeuItem, products: Map<String, *>): String? {
        if (item.id in products) return item.id
        if (item.id.startsWith("ATTRIBUTE_SHARD_") && item.plainName.endsWith(" Shard")) {
            return ShardMarket.bazaarId(item.plainName.removeSuffix(" Shard")).takeIf { it in products }
        }
        if (';' in item.id && !isEnchantedBook(item)) return null
        return NeuItemIds.marketCandidates(item.id).firstOrNull { it in products }
    }

    fun priceLines(id: String, count: Double, snapshot: PriceService.Snapshot, npcSell: Double?): List<PriceLine> = buildList {
        val candidates = NeuItemIds.marketCandidates(id)
        val bazaarId = candidates.firstOrNull { it in snapshot.bazaar }
        val bazaar = bazaarId?.let { snapshot.bazaar[it] }
        val bazaarBuy = bazaar?.buyPrice?.takeIf { it > 0.0 && it.isFinite() }
        val bazaarSell = bazaar?.sellPrice?.takeIf { it > 0.0 && it.isFinite() }
        bazaarBuy?.let { add(PriceLine("Bazaar buy", it)) }
        bazaarSell?.let { add(PriceLine("Bazaar sell", it)) }
        val bin = candidates.firstNotNullOfOrNull(snapshot::lowestBinQuote)
        val lowestBin = bin.takeIf { bazaarBuy == null && bazaarSell == null }
        lowestBin?.let { add(PriceLine("Lowest BIN", it)) }
        npcSell?.takeIf { it > 0.0 }?.let { add(PriceLine("NPC sell", it)) }
        val unit = bazaarSell ?: bin
        if (count > 1.0 && unit != null) (unit * count).takeIf(Double::isFinite)?.let { add(PriceLine("Total", it)) }
    }
}
