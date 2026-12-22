package dev.gsm.features.dungeons

import dev.gsm.util.stripFormatting
import kotlin.math.floor

internal enum class LeapStatus { READY, DEAD, UNAVAILABLE }

internal enum class LeapSort(val label: String) {
    CLASS("class"),
    CUSTOM("custom"),
    ALPHABETICAL("alphabetical"),
    MENU("menu order");

    companion object {
        fun fromLabel(label: String): LeapSort = entries.firstOrNull { it.label == label } ?: CLASS
    }
}

internal enum class LeapLayout(val label: String) {
    GRID("grid"),
    LIST("list");

    companion object {
        fun fromLabel(label: String): LeapLayout = entries.firstOrNull { it.label == label } ?: GRID
    }
}

internal data class LeapHead(val name: String, val status: LeapStatus)

internal data class LeapTarget(val name: String, val dungeonClass: DungeonClass?, val slot: Int?, val status: LeapStatus) {
    val canLeap: Boolean get() = slot != null && status == LeapStatus.READY
}

internal data class LeapTile(val x: Int, val y: Int, val width: Int, val height: Int) {
    fun contains(px: Int, py: Int): Boolean = px in x until x + width && py in y until y + height
}

internal data class LeapArea(val x: Int, val y: Int, val width: Int, val height: Int)

internal data class LeapBoard(val tiles: List<LeapTile>, val scale: Float) {
    fun tileAt(x: Int, y: Int): Int? = SpiritLeapLogic.tileAt(tiles, floor(x / scale).toInt(), floor(y / scale).toInt())
}

internal object SpiritLeapLogic {
    const val GRID_TILE_WIDTH = 150
    const val GRID_TILE_HEIGHT = 44
    const val LIST_TILE_WIDTH = 200
    const val LIST_TILE_HEIGHT = 26
    const val GRID_GAP = 8
    const val LIST_GAP = 4
    const val DEFAULT_LEAP_MESSAGE = "Leaping to {name}"
    private const val GRID_COLUMNS = 2
    private const val UNBOUNDED = 10_000
    private val menuTitles = setOf("Spirit Leap", "Teleport to Player")
    private val headName = Regex("""^(?:\[[^\]]+] )?([A-Za-z0-9_]{1,16})$""")
    private val deadLore = Regex("""\bdead\b""", RegexOption.IGNORE_CASE)
    private val unavailableLore = Regex("""\b(?:offline|unavailable|disconnected)\b""", RegexOption.IGNORE_CASE)
    private val orderSeparators = Regex("""[\s,]+""")
    private val witherDoorOpened = Regex("""^(?:\[[^\]]+] )?(\w{1,16}) opened a WITHER door!$""")

    fun isLeapMenu(title: String): Boolean = stripFormatting(title).trim() in menuTitles

    fun doorOpener(line: String): String? = witherDoorOpened.matchEntire(stripFormatting(line).trim())?.groupValues?.get(1)

    fun classLetter(dungeonClass: DungeonClass?): String = dungeonClass?.name?.first()?.toString() ?: "?"

    fun readHead(plainName: String, lore: List<String>): LeapHead? {
        val name = headName.matchEntire(plainName.trim())?.groupValues?.get(1) ?: return null
        val status = when {
            lore.any(deadLore::containsMatchIn) -> LeapStatus.DEAD
            lore.any(unavailableLore::containsMatchIn) -> LeapStatus.UNAVAILABLE
            else -> LeapStatus.READY
        }
        return LeapHead(name, status)
    }

    fun targets(headsBySlot: Map<Int, LeapHead>, classes: Map<String, DungeonClass>, self: String?): List<LeapTarget> {
        if (headsBySlot.isEmpty()) return emptyList()
        val shown = headsBySlot.mapNotNull { (slot, head) ->
            if (head.name.equals(self, ignoreCase = true)) null
            else LeapTarget(head.name, classes[head.name.lowercase()], slot, head.status)
        }
        val listed = headsBySlot.values.mapTo(mutableSetOf()) { it.name.lowercase() }
        val selfName = self?.lowercase()
        val missing = classes.filterKeys { it !in listed && it != selfName }
            .map { (name, dungeonClass) -> LeapTarget(name, dungeonClass, null, LeapStatus.UNAVAILABLE) }
        return shown + missing
    }

    fun sort(targets: List<LeapTarget>, sort: LeapSort, customOrder: String): List<LeapTarget> {
        val byName = compareBy<LeapTarget> { it.name.lowercase() }
        val byClass = compareBy<LeapTarget> { it.dungeonClass == null }.thenBy { it.dungeonClass?.name }.then(byName)
        return when (sort) {
            LeapSort.CLASS -> targets.sortedWith(byClass)
            LeapSort.ALPHABETICAL -> targets.sortedWith(byName)
            LeapSort.MENU -> targets.sortedWith(compareBy<LeapTarget> { it.slot ?: Int.MAX_VALUE }.then(byClass))
            LeapSort.CUSTOM -> {
                val tokens = orderTokens(customOrder)
                targets.sortedWith(compareBy<LeapTarget> { customRank(it, tokens) }.then(byClass))
            }
        }
    }

    fun orderTokens(customOrder: String): List<String> =
        customOrder.lowercase().split(orderSeparators).filter(String::isNotEmpty)

    private fun customRank(target: LeapTarget, tokens: List<String>): Int {
        val name = target.name.lowercase()
        val aliases = classAliases(target.dungeonClass)
        val rank = tokens.indexOfFirst { it == name || it in aliases }
        return if (rank < 0) tokens.size else rank
    }

    private fun classAliases(dungeonClass: DungeonClass?): Set<String> {
        dungeonClass ?: return emptySet()
        val name = dungeonClass.name.lowercase()
        return if (dungeonClass == DungeonClass.BERSERK) setOf(name, "berserker", name.take(1)) else setOf(name, name.take(1))
    }

    fun layout(count: Int, mode: LeapLayout, area: LeapArea): List<LeapTile> {
        if (count <= 0) return emptyList()
        val columns = if (mode == LeapLayout.GRID) minOf(GRID_COLUMNS, count) else 1
        val rows = (count + columns - 1) / columns
        val preferredWidth = if (mode == LeapLayout.GRID) GRID_TILE_WIDTH else LIST_TILE_WIDTH
        val height = if (mode == LeapLayout.GRID) GRID_TILE_HEIGHT else LIST_TILE_HEIGHT
        val gap = if (mode == LeapLayout.GRID) GRID_GAP else LIST_GAP
        val width = minOf(preferredWidth, ((area.width - (columns - 1) * gap) / columns).coerceAtLeast(1))
        val totalWidth = columns * width + (columns - 1) * gap
        val totalHeight = rows * height + (rows - 1) * gap
        val left = area.x + (area.width - totalWidth) / 2
        val top = area.y + ((area.height - totalHeight) / 2).coerceAtLeast(0)
        return (0 until count).map { index ->
            LeapTile(left + index % columns * (width + gap), top + index / columns * (height + gap), width, height)
        }
    }

    fun board(count: Int, mode: LeapLayout, area: LeapArea, wantedScale: Float): LeapBoard {
        if (count <= 0) return LeapBoard(emptyList(), 1f)
        val fullSize = layout(count, mode, LeapArea(0, 0, UNBOUNDED, UNBOUNDED))
        val fullWidth = fullSize.maxOf { it.x + it.width } - fullSize.first().x
        val fullHeight = fullSize.last().y + fullSize.last().height - fullSize.first().y
        val fit = minOf(area.width.toFloat() / fullWidth, area.height.toFloat() / fullHeight).coerceAtLeast(1f)
        val scale = wantedScale.coerceAtMost(fit)
        fun scaled(value: Int) = (value / scale).toInt()
        return LeapBoard(layout(count, mode, LeapArea(scaled(area.x), scaled(area.y), scaled(area.width), scaled(area.height))), scale)
    }

    fun tileAt(tiles: List<LeapTile>, x: Int, y: Int): Int? = tiles.indexOfFirst { it.contains(x, y) }.takeIf { it >= 0 }

    fun leapMessage(template: String, player: String): String =
        template.trim().ifEmpty { DEFAULT_LEAP_MESSAGE }.replace("{name}", player)

    fun classForKey(classKeys: Map<DungeonClass, String>, pressed: String): DungeonClass? =
        if (pressed.isEmpty()) null else classKeys.entries.firstOrNull { it.value == pressed }?.key

    fun classTarget(targets: List<LeapTarget>, dungeonClass: DungeonClass): LeapTarget? =
        targets.filter { it.dungeonClass == dungeonClass }.let { matches -> matches.firstOrNull { it.canLeap } ?: matches.firstOrNull() }

    fun keyIndex(slotKeys: List<String>, pressed: String): Int? =
        if (pressed.isEmpty()) null else slotKeys.indexOf(pressed).takeIf { it >= 0 }
}
