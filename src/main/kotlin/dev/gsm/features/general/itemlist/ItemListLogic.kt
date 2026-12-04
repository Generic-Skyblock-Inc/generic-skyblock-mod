package dev.gsm.features.general.itemlist

import dev.gsm.core.data.PriceService
import dev.gsm.core.repo.NeuItem
import dev.gsm.core.repo.NeuItemIds
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.features.foraging.ShardMarket
import dev.gsm.features.render.ContainerSearchState
import dev.gsm.util.ContainerPanelBounds
import dev.gsm.util.stripFormatting
import kotlin.math.ceil

internal enum class ItemSort(val label: String) {
    NAME("name"),
    RARITY("rarity"),
    LOWEST_BIN("lowest bin"),
    AVG_BIN("avg bin"),
    ;

    fun orderLabel(reversed: Boolean): String = when (this) {
        NAME -> if (reversed) "z-a" else "a-z"
        else -> if (reversed) "lowest first" else "highest first"
    }
}

internal class SortPrices(val version: Long, val byId: Map<String, Double>) {
    companion object {
        val NONE = SortPrices(0, emptyMap())
    }
}

internal class CatalogEntry(val item: NeuItem) {
    val rarity: String? = ItemListLogic.rarityOf(item.lore)
    val rarityRank: Int = ItemListLogic.rarityRank(rarity)
    val sortName = ItemListLogic.displayName(item, rarity).lowercase()
    val searchName = "${item.plainName} $sortName ${item.id} ${item.id.replace('_', ' ').replace(';', ' ')}"
    val searchLore by lazy(LazyThreadSafetyMode.NONE) { item.lore.map(::stripFormatting) }
    val marketIds: List<String> = NeuItemIds.marketCandidates(item.id)
}

internal class ItemCatalog(val index: NeuRepoIndex) {
    val entries: List<CatalogEntry> = ItemListLogic.sorted(index.items.values.map(::CatalogEntry), ItemSort.NAME, emptySet())

    fun matching(
        query: ContainerSearchState, sort: ItemSort, lore: Boolean, favourites: Set<String>, onlyFavourites: Boolean,
        reversed: Boolean = false, prices: SortPrices = SortPrices.NONE,
    ): List<CatalogEntry> {
        val matches = if (query.query.isBlank() && !onlyFavourites) entries else entries.filter { entry ->
            (!onlyFavourites || entry.item.id in favourites) &&
                query.matchesPrepared(entry.searchName, if (lore) entry.searchLore else emptyList(), entry.rarity)
        }
        if (sort == ItemSort.NAME && !reversed && (favourites.isEmpty() || onlyFavourites)) return matches
        return ItemListLogic.sorted(matches, sort, favourites, reversed, prices.byId)
    }
}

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

internal enum class PanelControl { PREVIOUS, NEXT, SORT, FAV }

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

    val compact get() = columns < 6
    val pagerWidth get() = minOf(ItemListLogic.PAGER_BUTTON, columns * ItemListLogic.CELL / 2)
    val controlWidth get() = minOf(26, columns * ItemListLogic.CELL / 2)
    fun controlBounds(control: PanelControl): ContainerPanelBounds {
        val left = x + ItemListLogic.PADDING
        val right = x + width - ItemListLogic.PADDING
        val top = if (compact) pagerY + ItemListLogic.PAGER_HEIGHT + 1 else pagerY
        return when (control) {
            PanelControl.PREVIOUS -> ContainerPanelBounds(left, pagerY, pagerWidth, ItemListLogic.PAGER_HEIGHT)
            PanelControl.NEXT -> ContainerPanelBounds(right - pagerWidth, pagerY, pagerWidth, ItemListLogic.PAGER_HEIGHT)
            PanelControl.SORT -> ContainerPanelBounds(if (compact) left else left + pagerWidth + 1, top, controlWidth, ItemListLogic.PAGER_HEIGHT)
            PanelControl.FAV -> ContainerPanelBounds(if (compact) right - controlWidth else right - pagerWidth - 1 - controlWidth, top, controlWidth, ItemListLogic.PAGER_HEIGHT)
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

    private val rarities = listOf(
        "COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY", "MYTHIC", "DIVINE", "SPECIAL", "VERY SPECIAL", "ULTIMATE", "ADMIN",
    )
    private val rarityLine = Regex("""^(?:a )?(VERY SPECIAL|UNOBTAINABLE|COMMON|UNCOMMON|RARE|EPIC|LEGENDARY|MYTHIC|DIVINE|SPECIAL|ULTIMATE|ADMIN)\b""")
    private val notRarity = Regex("""^RARE CROPS?$""")
    private val levelPlaceholder = Regex("""\[Lvl \{LVL}]\s*""")

    fun cleanName(name: String): String = levelPlaceholder.replace(name, "")

    fun displayName(item: NeuItem, rarity: String? = null): String {
        val name = cleanName(item.plainName).ifEmpty { item.id }
        val tier = item.id.substringAfterLast(';', "").toIntOrNull() ?: return name
        val base = item.id.substringBeforeLast(';').lowercase().replace('_', ' ')
        return when {
            item.minecraftId.substringAfter(':') == "enchanted_book" -> "$base $tier"
            item.plainName.contains("{LVL}") -> "$name (${(rarity ?: rarityOf(item.lore))?.lowercase() ?: tier})"
            item.id.startsWith("POTION_") -> "$name (tier $tier)"
            else -> name
        }
    }

    fun rarityOf(lore: List<String>): String? = lore.asReversed().firstNotNullOfOrNull { line ->
        val text = stripFormatting(line).trim()
        if (notRarity.matches(text)) null else rarityLine.find(text)?.groupValues?.get(1)
    }

    fun rarityRank(rarity: String?): Int = rarities.indexOf(rarity)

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
        val controlsHeight = if (columns < 6) 2 * PAGER_HEIGHT + 1 else PAGER_HEIGHT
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
        if (';' in item.id && item.minecraftId.substringAfter(':') != "enchanted_book") return null
        return NeuItemIds.marketCandidates(item.id).firstOrNull { it in products }
    }

    fun priceLines(id: String, count: Double, snapshot: PriceService.Snapshot, npcSell: Double?): List<PriceLine> = buildList {
        val candidates = NeuItemIds.marketCandidates(id)
        val bazaarId = candidates.firstOrNull { it in snapshot.bazaar }
        val bazaar = bazaarId?.let { snapshot.bazaar[it] }
        val bazaarBuy = bazaar?.buyPrice?.takeIf { it > 0.0 && it.isFinite() }
        val bazaarSell = bazaar?.sellPrice?.takeIf { it > 0.0 && it.isFinite() }
        bazaarBuy?.let { add(PriceLine("bazaar buy", it)) }
        bazaarSell?.let { add(PriceLine("bazaar sell", it)) }
        val bin = candidates.firstNotNullOfOrNull(snapshot::lowestBinQuote)
        val lowestBin = bin.takeIf { bazaarBuy == null && bazaarSell == null }
        lowestBin?.let { add(PriceLine("lowest bin", it)) }
        npcSell?.takeIf { it > 0.0 }?.let { add(PriceLine("npc sell", it)) }
        val unit = bazaarSell ?: bin
        if (count > 1.0 && unit != null) (unit * count).takeIf(Double::isFinite)?.let { add(PriceLine("total", it)) }
    }
}
