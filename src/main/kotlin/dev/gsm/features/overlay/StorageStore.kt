package dev.gsm.features.overlay

import dev.gsm.core.config.GsmPaths
import dev.gsm.ui.hud.HudRect
import dev.gsm.util.JsonFiles
import dev.gsm.util.stripFormatting
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import java.io.IOException
import java.nio.charset.CharacterCodingException
import java.nio.file.Path
import java.util.UUID
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

internal data class StoragePage(val kind: Kind, val number: Int) {
    enum class Kind(val label: String, val fileKey: String, val pages: Int, val firstMenuSlot: Int, val command: String) {
        ENDER_CHEST("Ender Chest", "ender_chest", 9, 9, "enderchest"),
        BACKPACK("Backpack", "backpack", 18, 27, "backpack"),
    }

    init {
        require(number in 1..kind.pages) { "Invalid ${kind.label} page $number" }
    }

    val label: String get() = "${kind.label} $number"
    val fileName: String get() = "${kind.fileKey}_$number.json"
    val menuSlot: Int get() = kind.firstMenuSlot + number - 1
    val command: String get() = "${kind.command} $number"

    fun availableIn(menuItemName: String): Boolean {
        val name = stripFormatting(menuItemName).trim()
        if (name.isEmpty()) return false
        return when (kind) {
            Kind.ENDER_CHEST -> !name.startsWith("Locked", ignoreCase = true)
            Kind.BACKPACK -> !name.startsWith("Empty", ignoreCase = true) && !name.startsWith("Locked", ignoreCase = true)
        }
    }

    companion object {
        const val STORAGE_TITLE = "Storage"
        const val NAVIGATION_SLOTS = 9
        private val enderChestTitle = Regex("""^Ender Chest.*\((\d+)/\d+\)$""", RegexOption.IGNORE_CASE)
        private val backpackTitle = Regex("""^.*Backpack.*\(Slot #(\d+)\)$""", RegexOption.IGNORE_CASE)

        val all: List<StoragePage> = Kind.entries.flatMap { kind -> (1..kind.pages).map { StoragePage(kind, it) } }

        fun fromTitle(title: String): StoragePage? {
            val clean = stripFormatting(title).trim()
            enderChestTitle.matchEntire(clean)?.let { return page(Kind.ENDER_CHEST, it) }
            backpackTitle.matchEntire(clean)?.let { return page(Kind.BACKPACK, it) }
            return null
        }

        fun isStorageMenu(title: String): Boolean = stripFormatting(title).trim() == STORAGE_TITLE

        private fun page(kind: Kind, match: MatchResult): StoragePage? =
            match.groupValues[1].toIntOrNull()?.takeIf { it in 1..kind.pages }?.let { StoragePage(kind, it) }
    }
}

@Serializable
internal data class StoredStoragePage(val title: String, val size: Int, val items: Map<Int, JsonElement>) {
    init {
        require(size in 1..MAX_SIZE && size % 9 == 0) { "Invalid storage page size $size" }
        require(items.keys.all { it in 0 until size }) { "Storage item slot out of range" }
    }

    val rows: Int get() = size / 9

    companion object {
        const val MAX_SIZE = 45
    }
}

internal object StorageProfile {
    private val chatProfile = Regex("""^(?:You are playing on profile|Your profile was changed to): ([A-Za-z]+)""")
    private val tabProfile = Regex("""^\s*Profile:\s*([A-Za-z]+)""")

    fun fromChat(line: String): String? = chatProfile.find(stripFormatting(line).trim())?.groupValues?.get(1)

    fun fromTab(lines: List<String>): String? =
        lines.firstNotNullOfOrNull { tabProfile.find(stripFormatting(it))?.groupValues?.get(1) }
}

internal class StorageProfileSelector(private val keepChatPinOnWorldChange: Boolean = false) {
    private var chatProfile: String? = null

    fun chat(line: String): String? = StorageProfile.fromChat(line)?.also { chatProfile = it }

    fun tab(lines: List<String>): String? {
        val name = StorageProfile.fromTab(lines) ?: return null
        val pinned = chatProfile ?: return name
        if (pinned != name) return null
        chatProfile = null
        return name
    }

    fun worldChanged() {
        if (!keepChatPinOnWorldChange) clear()
    }

    fun clear() {
        chatProfile = null
    }
}

internal class StorageStore(private val directory: Path) {
    constructor(paths: GsmPaths, uuid: UUID, profile: String) :
        this(paths.profileDir(uuid.toString(), profile, "storage"))

    private val unreadablePages = mutableMapOf<StoragePage, Exception>()

    fun load(onError: (StoragePage, Exception) -> Unit): Map<StoragePage, StoredStoragePage> = buildMap {
        for (page in StoragePage.all) {
            val stored = try {
                JsonFiles.readRecoverable(directory.resolve(page.fileName)) { content, _ ->
                    JsonFiles.prettyJson.decodeFromString<StoredStoragePage>(content)
                }.also { unreadablePages.remove(page) }
            } catch (error: Exception) {
                when (error) {
                    is IllegalArgumentException, is CharacterCodingException -> unreadablePages.remove(page)
                    is IOException, is SecurityException -> unreadablePages[page] = error
                    else -> throw error
                }
                onError(page, error)
                null
            }
            if (stored != null) put(page, stored)
        }
    }

    fun save(page: StoragePage, stored: StoredStoragePage) {
        unreadablePages[page]?.let { throw IOException("reload ${page.fileName} before saving", it) }
        val content = if (stored.items.isEmpty()) null else JsonFiles.prettyJson.encodeToString(stored)
        JsonFiles.writeOrDelete(directory.resolve(page.fileName), "gsm-storage-", content)
    }

    fun clear() {
        for (page in StoragePage.all) {
            if (page in unreadablePages) continue
            JsonFiles.writeOrDelete(directory.resolve(page.fileName), "gsm-storage-", null)
        }
    }
}

internal object StorageLayout {
    const val CELL = 18
    const val PADDING = 4
    const val HEADER = 12
    const val GAP = 6
    const val PANEL_WIDTH = 9 * CELL + 2 * PADDING
    const val HOTBAR_GAP = 4
    const val INVENTORY_HEIGHT = HEADER + 4 * CELL + HOTBAR_GAP + PADDING
    const val SCREEN_EDGE = 4
    private const val HOTBAR_SIZE = 9
    private const val INVENTORY_SIZE = 36

    data class Panel(val page: StoragePage, val x: Int, val y: Int, val rows: Int) {
        val height: Int get() = HEADER + rows * CELL + PADDING
        val gridX: Int get() = x + PADDING
        val gridY: Int get() = y + HEADER

        fun contains(px: Int, py: Int): Boolean = px >= x && px < x + PANEL_WIDTH && py >= y && py < y + height

        fun slotAt(px: Int, py: Int): Int? {
            if (px < gridX || py < gridY) return null
            val column = (px - gridX) / CELL
            val row = (py - gridY) / CELL
            return if (column in 0 until 9 && row in 0 until rows) row * 9 + column else null
        }
    }

    data class Layout(val panels: List<Panel>, val contentHeight: Int)

    data class Cell(val x: Int, val y: Int) {
        fun contains(px: Int, py: Int): Boolean = px in x until x + CELL && py in y until y + CELL
    }

    data class Scrollbar(val x: Int, val top: Int, val height: Int, val contentHeight: Int) {
        val maxScroll = contentHeight - height
        val thumbHeight = (height.toDouble() * height / contentHeight).roundToInt().coerceIn(minOf(8, height), height)
        fun thumbTop(scroll: Int) = top + ((height - thumbHeight).toDouble() * scroll / maxScroll).roundToInt()
        fun scrollAt(y: Int, grab: Int): Int =
            (((y - grab - top).toDouble() / (height - thumbHeight).coerceAtLeast(1)) * maxScroll).roundToInt().coerceIn(0, maxScroll)
        fun contains(px: Int, py: Int) = px in x - 2 until x + 5 && py in top until top + height
    }

    fun inventoryCell(containerSlot: Int): Cell? = when (containerSlot) {
        in 0 until HOTBAR_SIZE -> Cell(containerSlot * CELL, 3 * CELL + HOTBAR_GAP)
        in HOTBAR_SIZE until INVENTORY_SIZE -> Cell((containerSlot - HOTBAR_SIZE) % 9 * CELL, (containerSlot - HOTBAR_SIZE) / 9 * CELL)
        else -> null
    }

    fun contentTop(top: Int, screenHeight: Int, searchBar: HudRect?): Int {
        if (searchBar == null || searchBar.y + searchBar.height / 2 >= screenHeight / 2f) return top
        return maxOf(top, ceil(searchBar.bottom).toInt() + GAP)
    }

    fun contentBottom(screenHeight: Int, searchBar: HudRect?): Int {
        val bottom = screenHeight - SCREEN_EDGE
        if (searchBar == null || searchBar.y + searchBar.height / 2 < screenHeight / 2f) return bottom
        return minOf(bottom, floor(searchBar.y).toInt() - GAP)
    }

    fun columns(availableWidth: Int, maxColumns: Int): Int =
        ((availableWidth + GAP) / (PANEL_WIDTH + GAP)).coerceIn(1, maxColumns.coerceAtLeast(1))

    fun layout(pages: List<Pair<StoragePage, Int>>, left: Int, top: Int, columns: Int): Layout {
        require(columns > 0)
        val heights = IntArray(columns)
        val panels = pages.map { (page, rows) ->
            val column = heights.indices.minBy { heights[it] }
            val panel = Panel(page, left + column * (PANEL_WIDTH + GAP), top + heights[column], rows)
            heights[column] += panel.height + GAP
            panel
        }
        return Layout(panels, (heights.max() - GAP).coerceAtLeast(0))
    }
}

internal class StorageNavigation {
    private var destination: StoragePage? = null
    private var requestedAt = 0L

    fun pending(now: Long): StoragePage? = destination?.takeIf { now - requestedAt < 3000L }

    fun request(page: StoragePage, live: StoragePage?, carrying: Boolean, now: Long): Boolean {
        if (page == live || carrying || pending(now) != null) return false
        destination = page
        requestedAt = now
        return true
    }
}
