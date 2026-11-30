package dev.gsm.features.general.itemlist

import dev.gsm.core.data.PriceService
import dev.gsm.core.repo.NeuItem
import dev.gsm.core.repo.NeuItemIds
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.util.stripFormatting
import kotlin.math.ceil

internal enum class ItemSort(val label: String) {
    NAME("name"),
    RARITY("rarity"),
}

internal class CatalogEntry(val item: NeuItem) {
    val rarity: String? = ItemListLogic.rarityOf(item.lore)
    val rarityRank: Int = ItemListLogic.rarityRank(rarity)
    val sortName: String = ItemListLogic.cleanName(item.plainName).lowercase()
    val searchLore by lazy(LazyThreadSafetyMode.NONE) { item.lore.map(::stripFormatting) }
}

internal class ItemCatalog(val index: NeuRepoIndex) {
    val entries: List<CatalogEntry> = index.items.values.map(::CatalogEntry)
}

internal enum class PagerButton(val step: Int) {
    PREVIOUS(-1),
    NEXT(1),
}

internal data class ItemPage(val index: Int, val count: Int, val range: IntRange)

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
) {
    val pageSize: Int get() = columns * rows

    fun contains(mouseX: Int, mouseY: Int): Boolean = mouseX in x until x + width && mouseY in y until y + height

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
        mouseX in x + ItemListLogic.PADDING until x + width - ItemListLogic.PADDING &&
            mouseY in searchY until searchY + ItemListLogic.SEARCH_HEIGHT

    fun pagerButtonAt(mouseX: Int, mouseY: Int): PagerButton? {
        if (mouseY !in pagerY until pagerY + ItemListLogic.PAGER_HEIGHT) return null
        return when (mouseX) {
            in x + ItemListLogic.PADDING until x + ItemListLogic.PADDING + ItemListLogic.PAGER_BUTTON -> PagerButton.PREVIOUS
            in x + width - ItemListLogic.PADDING - ItemListLogic.PAGER_BUTTON until x + width - ItemListLogic.PADDING -> PagerButton.NEXT
            else -> null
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
    const val MIN_COLUMNS = 3
    const val MIN_ROWS = 2

    private val rarities = listOf(
        "COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY", "MYTHIC", "DIVINE", "SPECIAL", "VERY SPECIAL", "ULTIMATE", "ADMIN",
    )
    private val rarityLine = Regex("""^(?:a )?(VERY SPECIAL|UNOBTAINABLE|COMMON|UNCOMMON|RARE|EPIC|LEGENDARY|MYTHIC|DIVINE|SPECIAL|ULTIMATE|ADMIN)\b""")
    private val notRarity = Regex("""^RARE CROPS?$""")
    private val levelPlaceholder = Regex("""\[Lvl \{LVL}]\s*""")

    fun cleanName(name: String): String = levelPlaceholder.replace(name, "")

    fun rarityOf(lore: List<String>): String? = lore.asReversed().firstNotNullOfOrNull { line ->
        val text = stripFormatting(line).trim()
        if (notRarity.matches(text)) null else rarityLine.find(text)?.groupValues?.get(1)
    }

    fun rarityRank(rarity: String?): Int = rarities.indexOf(rarity)

    fun sorted(entries: List<CatalogEntry>, sort: ItemSort, favourites: Set<String>): List<CatalogEntry> {
        val byName = compareBy<CatalogEntry>({ it.sortName }, { it.item.id })
        val order = when (sort) {
            ItemSort.NAME -> byName
            ItemSort.RARITY -> compareByDescending<CatalogEntry> { it.rarityRank }.then(byName)
        }
        return entries.sortedWith(compareBy<CatalogEntry> { it.item.id !in favourites }.then(order))
    }

    fun page(total: Int, pageSize: Int, requested: Int): ItemPage {
        if (pageSize <= 0) return ItemPage(0, 1, IntRange.EMPTY)
        val count = ceil(total / pageSize.toDouble()).toInt().coerceAtLeast(1)
        val index = requested.coerceIn(0, count - 1)
        val start = index * pageSize
        return ItemPage(index, count, start until minOf(total, start + pageSize))
    }

    fun panelLayout(screenWidth: Int, screenHeight: Int, reservedRight: Int, maxColumns: Int): PanelLayout? {
        val right = screenWidth - MARGIN
        val available = right - (reservedRight + GAP)
        val columns = minOf(maxColumns, (available - 2 * PADDING) / CELL)
        if (columns < MIN_COLUMNS) return null
        val width = columns * CELL + 2 * PADDING
        val x = right - width
        val y = MARGIN
        val height = screenHeight - 2 * MARGIN
        val pagerY = y + PADDING
        val gridY = pagerY + PAGER_HEIGHT + PADDING
        val searchY = y + height - PADDING - SEARCH_HEIGHT
        val rows = (searchY - PADDING - gridY) / CELL
        if (rows < MIN_ROWS) return null
        return PanelLayout(x, y, width, height, columns, rows, x + PADDING, gridY, pagerY, searchY)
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
