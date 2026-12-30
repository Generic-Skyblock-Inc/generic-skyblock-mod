package dev.gsm.features.inventory

import com.google.gson.JsonElement as GsonElement
import com.google.gson.JsonParser
import com.mojang.serialization.JsonOps
import dev.gsm.CoreShutdown
import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.ui.hud.HudRect
import dev.gsm.util.ContainerPanelBounds
import dev.gsm.util.JsonFiles
import dev.gsm.util.SortedMapStore
import dev.gsm.util.cleanText
import dev.gsm.util.panelBounds
import dev.gsm.util.stripFormatting
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.HolderLookup
import net.minecraft.resources.RegistryOps
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.item.ItemStack
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.charset.CharacterCodingException
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.Executors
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
    val key: String get() = "${kind.fileKey}_$number"
    val fileName: String get() = "$key.json"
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
        const val MAX_NAME_LENGTH = 24
        private val enderChestTitle = Regex("""^Ender Chest.*\((\d+)/\d+\)$""", RegexOption.IGNORE_CASE)
        private val backpackTitle = Regex("""^.*Backpack.*\(Slot #(\d+)\)$""", RegexOption.IGNORE_CASE)

        val all: List<StoragePage> = Kind.entries.flatMap { kind -> (1..kind.pages).map { StoragePage(kind, it) } }

        fun fromTitle(title: String): StoragePage? {
            val clean = stripFormatting(title).trim()
            enderChestTitle.matchEntire(clean)?.let { return page(Kind.ENDER_CHEST, it) }
            backpackTitle.matchEntire(clean)?.let { return page(Kind.BACKPACK, it) }
            return null
        }

        fun cleanName(name: String): String? =
            cleanText(name).filterNot { it == '§' || it.isISOControl() }.take(MAX_NAME_LENGTH).trim().ifEmpty { null }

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

internal object StorageStore {
    class CachedPage(val title: String, val items: List<ItemStack>, var needsSave: Boolean = false) {
        val rows: Int get() = items.size / 9
    }

    private val logger = LoggerFactory.getLogger(StorageStore::class.java)
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "GSM Storage").apply { isDaemon = true }
    }
    private val profiles = StorageProfileSelector(keepChatPinOnWorldChange = true)
    private val cachedPages = HashMap<StoragePage, CachedPage>()
    private val pageNames = HashMap<StoragePage, String>()
    private var profileName: String? = null
    private var profile: Profile? = null
    private var cleared = false

    val pages: Map<StoragePage, CachedPage> get() = cachedPages
    var version = 0
        private set
    var profileVersion = 0
        private set

    fun register() {
        GsmMod.events.subscribe<ChatMessageEvent> { event ->
            if (!event.actionbar && GsmMod.skyBlock.onHypixel) profiles.chat(event.plain)?.let(::changeProfile)
        }
        GsmMod.events.subscribe<TabListUpdateEvent> { event -> profiles.tab(event.lines)?.let(::changeProfile) }
        GsmMod.events.subscribe<ClientTickEvent>(enabledCheck = ::capturesStorage) { prepare() }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            profiles.clear()
            changeProfile(null)
        }
        ScreenEvents.AFTER_INIT.register { client, screen, _, _ ->
            val menu = (screen as? AbstractContainerScreen<*>)?.menu as? ChestMenu ?: return@register
            val title = screen.title.string
            val page = StoragePage.fromTitle(title) ?: return@register
            val openedProfile = profileVersion.takeIf { profileName != null }
            ScreenEvents.remove(screen).register {
                if (capturesStorage() && GsmMod.skyBlock.inSkyBlock && (openedProfile == null || openedProfile == profileVersion)) {
                    capture(client, menu, title, page)
                }
            }
        }
        CoreShutdown.onStop { worker.close() }
    }

    private fun capturesStorage(): Boolean = StorageOverlay.enabled || ContainerPreview.capturesStorage

    private fun changeProfile(name: String?) {
        if (name != null && profileName == name) return
        profileName = name
        profile = null
        cleared = false
        cachedPages.clear()
        pageNames.clear()
        profileVersion++
        version++
        ContainerPreview.clearCompactors()
        StorageOverlay.resetAvailability()
    }

    fun prepare(): Boolean {
        if (worker.isShutdown) return false
        if (profile != null) return true
        val name = profileName ?: return false
        val client = Minecraft.getInstance()
        val uuid = client.player?.uuid ?: return false
        val ops = registryOps(client) ?: return false
        val target = Profile(GsmPaths.default, uuid, name)
        profile = target
        worker.execute {
            try {
                val names = loadNames(target)
                val loaded = target.load().mapValues { (page, stored) -> decode(page, stored, ops) }
                client.execute {
                    if (profile === target) {
                        names.forEach(pageNames::putIfAbsent)
                        if (!cleared) loaded.forEach(cachedPages::putIfAbsent)
                        version++
                    }
                }
            } catch (error: Exception) {
                if (error !is IOException && error !is SecurityException) throw error
                logger.warn("Could not read cached storage", error)
            }
        }
        return true
    }

    private fun loadNames(target: Profile): Map<StoragePage, String> = try {
        target.loadNames()
    } catch (error: Exception) {
        if (error !is IOException && error !is SecurityException && error !is IllegalArgumentException) throw error
        logger.warn("Could not read storage page names", error)
        emptyMap()
    }

    fun name(page: StoragePage): String? = pageNames[page]

    fun title(page: StoragePage): String = pageNames[page] ?: page.label

    fun rename(page: StoragePage, text: String, editedProfile: Int) {
        if (editedProfile != profileVersion || !prepare()) return
        val target = profile ?: return
        val name = StoragePage.cleanName(text)
        if (name == pageNames[page]) return
        if (name == null) pageNames -= page else pageNames[page] = name
        version++
        worker.execute {
            try {
                target.rename(page, name)
            } catch (error: Exception) {
                if (error !is IOException && error !is SecurityException) throw error
                logger.warn("Could not save the name of {}", page.label, error)
            }
        }
    }

    private fun decode(page: StoragePage, stored: StoredStoragePage, ops: RegistryOps<GsonElement>): CachedPage {
        val items = MutableList(stored.size) { ItemStack.EMPTY }
        val cached = CachedPage(stored.title, items)
        for ((slot, element) in stored.items) {
            ItemStack.CODEC.parse(ops, JsonParser.parseString(element.toString()))
                .resultOrPartial {
                    cached.needsSave = true
                    logger.warn("Could not decode slot {} of cached {}: {}", slot, page.label, it)
                }
                .ifPresent { items[slot] = it }
        }
        return cached
    }

    private fun capture(client: Minecraft, menu: ChestMenu, title: String, page: StoragePage) {
        val slots = menu.rowCount * 9
        val size = (slots - StoragePage.NAVIGATION_SLOTS).coerceAtMost(StoredStoragePage.MAX_SIZE)
        if (size <= 0 || (0 until slots).none { menu.slots[it].hasItem() } || !prepare()) return
        val target = profile ?: return
        val ops = registryOps(client) ?: return
        val previous = cachedPages[page]
        val cached = if (previous != null && previous.title == title && previous.items.size == size &&
            previous.items.indices.all { ItemStack.matches(previous.items[it], menu.slots[StoragePage.NAVIGATION_SLOTS + it].item) }
        ) {
            if (!previous.needsSave) return
            previous
        } else {
            val items = List(size) { menu.slots[StoragePage.NAVIGATION_SLOTS + it].item.copy() }
            CachedPage(title, items).also {
                cachedPages[page] = it
                version++
            }
        }
        cached.needsSave = false
        worker.execute {
            val saved = try {
                save(target, page, cached, ops)
            } catch (error: Exception) {
                if (error !is IOException && error !is SecurityException) throw error
                logger.warn("Could not save {}", page.label, error)
                false
            }
            if (!saved) client.execute { cached.needsSave = true }
        }
    }

    private fun save(target: Profile, page: StoragePage, cached: CachedPage, ops: RegistryOps<GsonElement>): Boolean {
        val encoded = buildMap {
            for ((index, stack) in cached.items.withIndex()) {
                if (stack.isEmpty) continue
                ItemStack.CODEC.encodeStart(ops, stack)
                    .resultOrPartial { logger.warn("Could not encode slot {} of {}: {}", index, page.label, it) }
                    .ifPresent { put(index, Json.parseToJsonElement(it.toString())) }
            }
        }
        if (encoded.isEmpty() && cached.items.any { !it.isEmpty }) return false
        target.save(page, StoredStoragePage(cached.title, cached.items.size, encoded))
        return true
    }

    private fun registryOps(client: Minecraft) =
        client.connection?.registryAccess()?.let { (it as HolderLookup.Provider).createSerializationContext(JsonOps.INSTANCE) }

    fun forgetEmpty(page: StoragePage) {
        val cached = cachedPages[page] ?: return
        if (cached.needsSave || cached.items.any { !it.isEmpty }) return
        val target = profile ?: return
        cachedPages -= page
        version++
        worker.execute {
            try {
                target.remove(page)
            } catch (error: Exception) {
                if (error !is IOException && error !is SecurityException) throw error
                logger.warn("Could not remove cached {}", page.label, error)
            }
        }
    }

    fun clear() {
        if (!prepare()) return
        val target = profile ?: return
        cleared = true
        cachedPages.clear()
        version++
        worker.execute {
            try {
                target.clear()
            } catch (error: Exception) {
                if (error !is IOException && error !is SecurityException) throw error
                logger.warn("Could not clear cached storage", error)
            }
        }
    }

    internal class Profile(resolveDirectory: () -> Path) {
        constructor(paths: GsmPaths, uuid: UUID, name: String) :
            this({ paths.profileDir(uuid.toString(), name, "storage") })

        private val directory by lazy(resolveDirectory)
        private val nameStore by lazy { SortedMapStore(directory.resolve("names.json"), "gsm-storage-", String.serializer(), Map<String, String>::isEmpty) }
        private var names = emptyMap<String, String>()
        private val unreadablePages = mutableMapOf<StoragePage, Exception>()
        private var loaded = false

        fun loadNames(): Map<StoragePage, String> {
            names = nameStore.load()
            return buildMap {
                for (page in StoragePage.all) names[page.key]?.let(StoragePage::cleanName)?.let { put(page, it) }
            }
        }

        fun rename(page: StoragePage, name: String?) {
            val next = if (name == null) names - page.key else names + (page.key to name)
            nameStore.save(next)
            names = next
        }

        fun load(): Map<StoragePage, StoredStoragePage> = buildMap {
            val directory = directory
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
                    logger.warn("Could not read cached {}", page.label, error)
                    null
                }
                if (stored != null) put(page, stored)
            }
            loaded = true
        }

        fun save(page: StoragePage, stored: StoredStoragePage) {
            if (!loaded) load()
            unreadablePages[page]?.let { throw IOException("reload ${page.fileName} before saving", it) }
            JsonFiles.writeAtomic(directory.resolve(page.fileName), "gsm-storage-", JsonFiles.prettyJson.encodeToString(stored))
        }

        fun remove(page: StoragePage) {
            if (!loaded) load()
            if (page in unreadablePages) return
            JsonFiles.writeOrDelete(directory.resolve(page.fileName), "gsm-storage-", null)
        }

        fun clear() = StoragePage.all.forEach(::remove)
    }
}

internal object StorageLayout {
    const val CELL = 18
    const val PADDING = 4
    const val HEADER = 12
    const val HEADER_TEXT_INSET = 3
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

        fun headerContains(px: Int, py: Int): Boolean = contains(px, py) && py < gridY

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

    data class Viewport(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val height: Int get() = bottom - top

        fun contains(x: Int, y: Int): Boolean = x in left until right && y in top until bottom

        fun scrollbar(contentHeight: Int): Scrollbar? =
            if (height <= 0 || contentHeight <= height) null else Scrollbar(right + 2, top, height, contentHeight)
    }

    class ScrollbarGrab {
        private var anchor: Int? = null

        fun press(bar: Scrollbar, y: Int, scroll: Int): Int {
            val offset = y - bar.thumbTop(scroll)
            val grabbed = if (offset in 0 until bar.thumbHeight) offset else bar.thumbHeight / 2
            anchor = grabbed
            return bar.scrollAt(y, grabbed)
        }

        fun drag(bar: Scrollbar?, y: Int): Int? = anchor?.let { bar?.scrollAt(y, it) }

        fun release() {
            anchor = null
        }
    }

    data class Scrollbar(val x: Int, val top: Int, val height: Int, val contentHeight: Int) {
        val maxScroll = contentHeight - height
        val thumbHeight = (height.toDouble() * height / contentHeight).roundToInt().coerceIn(minOf(8, height), height)
        fun thumbTop(scroll: Int) = top + ((height - thumbHeight).toDouble() * scroll / maxScroll).roundToInt()
        fun scrollAt(y: Int, grab: Int): Int =
            (((y - grab - top).toDouble() / (height - thumbHeight).coerceAtLeast(1)) * maxScroll).roundToInt().coerceIn(0, maxScroll)
        fun contains(px: Int, py: Int) = px in x - 2 until x + 5 && py in top until top + height
    }

    fun headerSpace(
        panel: Panel, scroll: Int, viewportTop: Int, viewportBottom: Int, titleWidth: Int, countWidth: Int,
    ): ContainerPanelBounds? {
        val top = panel.y - scroll + HEADER_TEXT_INSET
        val height = HEADER - HEADER_TEXT_INSET
        if (top < viewportTop || top + height > viewportBottom) return null
        val left = panel.gridX + titleWidth + GAP
        val right = panel.x + PANEL_WIDTH - PADDING - if (countWidth > 0) countWidth + GAP else 0
        return if (right > left) ContainerPanelBounds(left, top, right - left, height) else null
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

    fun cornerButton(screenWidth: Int, screenHeight: Int, width: Int, height: Int, searchBar: HudRect?): ContainerPanelBounds {
        val corner = ContainerPanelBounds(screenWidth - SCREEN_EDGE - width, screenHeight - SCREEN_EDGE - height, width, height)
        val bar = searchBar?.panelBounds() ?: return corner
        return if (bar.intersects(corner)) corner.copy(y = bar.y - GAP - height) else corner
    }

    fun viewport(screenWidth: Int, columns: Int, top: Int, bottom: Int): Viewport {
        val width = columns * (PANEL_WIDTH + GAP) - GAP
        val left = (screenWidth - width) / 2
        return Viewport(left, top, left + width, bottom.coerceAtLeast(top))
    }

    fun columns(availableWidth: Int, maxColumns: Int): Int =
        ((availableWidth + GAP) / (PANEL_WIDTH + GAP)).coerceIn(1, maxColumns.coerceAtLeast(1))

    fun layout(pages: List<Pair<StoragePage, Int>>, left: Int, top: Int, columns: Int): Layout {
        require(columns > 0)
        var rowTop = top
        val panels = pages.chunked(columns).flatMap { row ->
            val placed = row.mapIndexed { column, (page, rows) -> Panel(page, left + column * (PANEL_WIDTH + GAP), rowTop, rows) }
            rowTop += placed.maxOf { it.height } + GAP
            placed
        }
        return Layout(panels, (rowTop - top - GAP).coerceAtLeast(0))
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
