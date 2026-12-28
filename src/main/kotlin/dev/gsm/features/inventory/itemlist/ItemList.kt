package dev.gsm.features.inventory.itemlist

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.data.AvgBinWindow
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.NeuItem
import dev.gsm.core.repo.NeuRepo
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.inventory.ContainerSearch
import dev.gsm.features.inventory.PetExtrasLogic
import dev.gsm.features.inventory.WikiLookupLogic
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ContainerOverlays
import dev.gsm.util.InputUtil
import dev.gsm.util.JsonFiles
import dev.gsm.util.OverlayPresses
import dev.gsm.util.occupiedOverlayBounds
import dev.gsm.util.reserveOverlayBounds
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import org.slf4j.LoggerFactory
import java.io.IOException
import java.net.URI
import java.nio.file.Path
import kotlin.math.floor
import kotlin.math.roundToInt

private enum class ItemListKey { TOGGLE, RECIPE, USAGE, FAVOURITE }

internal class ItemFavouritesStore(resolvePath: () -> Path) {
    constructor(path: Path) : this({ path })

    private val path by lazy(resolvePath)

    var favourites: Set<String> = emptySet()
        private set

    fun load() {
        favourites = JsonFiles.readRecoverable(path) { content, _ ->
            JsonFiles.prettyJson.decodeFromString<Set<String>>(content).filterTo(LinkedHashSet(), String::isNotBlank)
        }.orEmpty()
    }

    fun toggle(id: String): Boolean {
        require(id.isNotBlank())
        val next = if (id in favourites) favourites - id else favourites + id
        val content = next.takeIf { it.isNotEmpty() }?.let { JsonFiles.prettyJson.encodeToString(it.sorted()) }
        JsonFiles.writeOrDelete(path, "gsm-item-favourites-", content)
        favourites = next
        return id in favourites
    }
}

internal data class ItemLookup(val query: String, val bazaarProduct: String?, val wikiPage: URI? = null) {
    val marketCommand get() = if (bazaarProduct == null) "ahs $query" else "bz $query"

    companion object {
        fun from(item: NeuItem, products: Map<String, *>) =
            ItemLookup(WikiLookupLogic.query(item), ItemListLogic.bazaarProduct(item, products), item.wikiPage)

        fun from(metadata: SkyBlockItemUtil.Metadata, index: NeuRepoIndex?, products: Map<String, *>): ItemLookup? {
            val item = metadata.marketId?.let { index?.item(it) }
            if (item != null) return from(item, products)
            val query = WikiLookupLogic.query(metadata.id, metadata.marketId, metadata.displayName) ?: return null
            return ItemLookup(query, metadata.marketId?.takeIf { it in products })
        }
    }
}

@GsmFeature
internal object ItemList : Feature(
    "item_list", "Item List", "browse recipes and usages, drag its left edge to resize", Category.INVENTORY,
    defaultEnabled = true,
) {
    private val toggleKey = group("Keybinds") { keybind("toggle_key", "Toggle List Key", "key.keyboard.o") }
    private val recipeKey = group("Keybinds") { keybind("recipe_key", "Recipe Key", "key.keyboard.r") }
    private val usageKey = group("Keybinds") { keybind("usage_key", "Usage Key", "key.keyboard.u") }
    private val favouriteKey = group("Keybinds") { keybind("favourite_key", "Favourite Key", "key.keyboard.f") }
    private val maxColumns = group("Layout & Search") {
        slider("columns", "Max Columns", 14.0, ItemListLogic.MIN_COLUMNS.toDouble()..ItemListLogic.MAX_COLUMNS.toDouble())
    }
    private val sort = group("Layout & Search") { dropdown("sort", "Sort", ItemSort.entries.map { it.label }, ItemSort.NAME.label) }
    private val reverseSort = group("Layout & Search") { toggle("reverse_sort", "Reverse Sort") }
    private val searchLore = group("Layout & Search") { toggle("search_lore", "Search Lore", true) }

    private val logger = LoggerFactory.getLogger(ItemList::class.java)
    private val lazyFavouritesStore = lazy {
        ItemFavouritesStore {
            GsmPaths.default.let { it.resolveFile(it.itemFavouritesFile) }
        }.also(::loadFavourites)
    }
    private val favouritesStore by lazyFavouritesStore
    private var favouritesWritable = true
    private var hidden = false
    private var shownOn: AbstractContainerScreen<*>? = null
    private var boundScreen: AbstractContainerScreen<*>? = null
    private var renderListener: AutoCloseable? = null
    private var keyListener: AutoCloseable? = null
    private var tickListener: AutoCloseable? = null

    private val panelState = lazy {
        ItemListPanel(
            maxColumns = { maxColumns.value.roundToInt() },
            setColumns = { maxColumns.value = it.toDouble() },
            sort = { ItemSort.entries.firstOrNull { it.label == sort.value } ?: ItemSort.NAME },
            setSort = { sort.value = it.label },
            reversed = { reverseSort.value },
            setReversed = { reverseSort.value = it },
            prices = ::sortPrices,
            searchLore = { searchLore.value },
            favourites = { favouritesStore.favourites },
            externalSearch = ContainerSearch::sharedState,
        )
    }
    val panel by panelState

    val showsList: Boolean get() = enabled && !hidden

    init {
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (boundScreen === screen) boundScreen = null
        }
    }

    override fun onEnable() {
        renderListener = listen<ContainerRenderEvent>(GsmMod.events, priority = -150, handler = ::render)
        keyListener = listen<KeyPressEvent>(GsmMod.events, priority = 110, handler = ::keyPressed)
        tickListener = listen<ClientTickEvent>(GsmMod.events) {
            if (showsList && GsmMod.skyBlock.inSkyBlock) NeuRepo.index?.let(panel::prepare)
        }
    }

    override fun onDisable() {
        renderListener?.close()
        keyListener?.close()
        tickListener?.close()
        renderListener = null
        keyListener = null
        tickListener = null
        shownOn = null
        hidePanel()
    }

    private var averageBins = SortPrices(-1, emptyMap())

    private fun sortPrices(sort: ItemSort): SortPrices = when (sort) {
        ItemSort.NAME, ItemSort.RARITY -> SortPrices.NONE
        ItemSort.LOWEST_BIN -> GsmMod.prices.currentSnapshot().let { SortPrices(it.snapshotVersion, it.lowestBin) }
        ItemSort.AVG_BIN -> {
            val version = GsmMod.prices.binHistoryVersion
            if (averageBins.version != version) averageBins = SortPrices(version, GsmMod.prices.averageLowestBins(AvgBinWindow.SEVEN_DAYS))
            averageBins
        }
    }

    fun hidePanel() {
        if (panelState.isInitialized()) panel.hide()
    }

    fun handleKey(
        event: KeyEvent,
        listShown: Boolean,
        allowToggle: Boolean = true,
        allowFavourite: Boolean = true,
        hoveredItem: (Int, Int) -> String?,
        open: (RecipeQuery) -> Unit,
    ): Boolean {
        val action = key(event) ?: return false
        val client = Minecraft.getInstance()
        val x = floor(client.mouseHandler.getScaledXPos(client.window)).toInt()
        val y = floor(client.mouseHandler.getScaledYPos(client.window)).toInt()
        val sidebarItem = if (listShown) panel.itemAt(x, y) else null
        when (action) {
            ItemListKey.TOGGLE -> {
                if (!allowToggle) return false
                hidden = !hidden
                if (hidden) hidePanel()
            }
            ItemListKey.RECIPE, ItemListKey.USAGE -> {
                val id = sidebarItem ?: hoveredItem(x, y) ?: return false
                open(RecipeQuery(id, if (action == ItemListKey.RECIPE) RecipeMode.RECIPES else RecipeMode.USAGES))
            }
            ItemListKey.FAVOURITE -> {
                val id = sidebarItem ?: if (allowFavourite) hoveredItem(x, y) else null
                if (id == null) return false
                toggleFavourite(id)
            }
        }
        return true
    }

    fun openRecipes(query: RecipeQuery, from: Screen, open: (NeuRepoIndex, RecipeQuery) -> Unit = { index, it ->
        Minecraft.getInstance().gui.setScreen(RecipeScreen(index, it, from))
    }) {
        val index = NeuRepo.index ?: return ClientFeedback.sendActionbar("item repo is still loading")
        val item = index.item(query.itemId)
        val itemPage = query.mode == RecipeMode.RECIPES && item != null
        if (!itemPage && RecipeLookup.find(index, query).isEmpty()) {
            ClientFeedback.sendActionbar("no ${query.mode.label} for ${RepoItemStacks.displayName(index, query.itemId)}")
            return
        }
        open(index, query)
    }

    private fun key(event: KeyEvent): ItemListKey? = when {
        event.hasControlDown() || event.hasAltDown() -> null
        InputUtil.matchesKey(toggleKey.value, event) -> ItemListKey.TOGGLE
        InputUtil.matchesKey(recipeKey.value, event) -> ItemListKey.RECIPE
        InputUtil.matchesKey(usageKey.value, event) -> ItemListKey.USAGE
        InputUtil.matchesKey(favouriteKey.value, event) || InputUtil.matchesKey("key.keyboard.a", event) -> ItemListKey.FAVOURITE
        else -> null
    }

    fun actionHint(): Component {
        val hints = listOf(recipeKey to "recipes", usageKey to "usages", favouriteKey to "favourite").mapNotNull { (key, action) ->
            InputUtil.displayName(key.value).takeUnless { it.equals("none", ignoreCase = true) }?.let { "$it: $action" }
        }
        return Component.literal(hints.joinToString(", ")).withStyle(ChatFormatting.DARK_GRAY)
    }

    private fun toggleFavourite(id: String) {
        val store = favouritesStore
        if (!favouritesWritable) return
        try {
            store.toggle(id)
        } catch (error: IOException) {
            logger.warn("Could not save item list favourites", error)
        }
    }

    fun reloadFavourites() {
        if (lazyFavouritesStore.isInitialized()) loadFavourites(favouritesStore)
    }

    private fun loadFavourites(store: ItemFavouritesStore) {
        try {
            store.load()
            favouritesWritable = true
        } catch (error: IOException) {
            favouritesWritable = false
            logger.warn("Could not read item list favourites, not saving them until they load", error)
        } catch (error: IllegalArgumentException) {
            logger.warn("Item list favourites were corrupt, starting fresh", error)
        }
    }

    private fun shows(screen: AbstractContainerScreen<*>): Boolean =
        showsList && GsmMod.skyBlock.inSkyBlock && screen === shownOn && !ContainerOverlays.isCovered(screen)

    private fun render(event: ContainerRenderEvent) {
        val screen = event.screen
        if (!showsList || !GsmMod.skyBlock.inSkyBlock || ContainerOverlays.isCovered(screen)) {
            if (shownOn === screen) {
                shownOn = null
                panel.hide()
            }
            return
        }
        if (boundScreen !== screen) bind(screen)
        val position = screen as AbstractContainerScreenAccess
        val containerRight = position.`gsm$getLeftPos`() + position.`gsm$getImageWidth`()
        panel.render(event.graphics, screen.width, screen.height, containerRight, event.mouseX, event.mouseY, occupied = occupiedOverlayBounds(screen))
        panel.bounds?.let { reserveOverlayBounds(screen, it) }
        shownOn = screen
    }

    private fun bind(screen: AbstractContainerScreen<*>) {
        boundScreen = screen
        ScreenEvents.remove(screen).register {
            if (boundScreen === screen) boundScreen = null
            if (shownOn === screen) {
                shownOn = null
                panel.hide()
            }
        }
        val presses = OverlayPresses()
        ScreenMouseEvents.allowMouseClick(screen).register { _, event ->
            !enabled || !presses.press(event.button(), claimsClick(screen, event))
        }
        ScreenMouseEvents.allowMouseDrag(screen).register { _, event, _, _ ->
            if (!presses.owns(event.button())) return@register true
            if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) panel.drag(event.x().toInt())
            false
        }
        ScreenMouseEvents.allowMouseRelease(screen).register { _, event ->
            if (!presses.release(event.button())) return@register true
            if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) panel.release()
            false
        }
        ScreenMouseEvents.allowMouseScroll(screen).register { _, mouseX, mouseY, _, vertical ->
            !shows(screen) || !panel.scroll(mouseX.toInt(), mouseY.toInt(), vertical)
        }
        ScreenKeyboardEvents.allowCharType(screen).register { _, event ->
            if (!shows(screen) || !panel.search.active || InputUtil.hasFocusedTextField(screen)) return@register true
            if (event.isAllowedChatCharacter) panel.type(event.codepointAsString())
            false
        }
    }

    private fun claimsClick(screen: AbstractContainerScreen<*>, event: MouseButtonEvent): Boolean {
        if (!shows(screen)) return false
        val x = event.x().toInt()
        val y = event.y().toInt()
        val button = event.overlayButton() ?: return panel.contains(x, y)
        return when (val result = panel.click(x, y, button, !ContainerSearch.capturesInput())) {
            PanelClick.Ignored -> false
            PanelClick.Handled -> {
                if (panel.search.active && InputUtil.hasFocusedTextField(screen)) screen.setFocused(null)
                true
            }
            is PanelClick.Open -> {
                openRecipes(result.query, screen)
                true
            }
        }
    }

    private fun keyPressed(event: KeyPressEvent) {
        if (!enabled || event.consumed) return
        val current = Minecraft.getInstance().gui.screen()
        if (current is RecipeScreen && showsList && panel.search.active) {
            panel.search.handleKey(event, "")
            return
        }
        val screen = current as? AbstractContainerScreen<*> ?: return
        if (!GsmMod.skyBlock.inSkyBlock || ContainerSearch.capturesInput() || InputUtil.hasFocusedTextField(screen)) return
        val listShown = shows(screen)
        if (listShown) {
            panel.search.handleKey(event, "")
            if (event.consumed) return
            if (event.key.isEscape && panel.closeMenus()) {
                event.consume()
                return
            }
        }
        val covered = ContainerOverlays.isCovered(screen)
        val allowFavourite = !PetExtrasLogic.isPetsMenu(screen.title.string)
        val handled = handleKey(event.key, listShown, !covered, allowFavourite, { x, y ->
            val stack = hoveredStack(screen, x, y)
            val index = NeuRepo.index
            if (stack == null || index == null) null else SkyBlockItemUtil.metadata(stack).let { RecipeLookup.resolve(index, it.marketId, it.id) }
        }) { openRecipes(it, screen) }
        if (handled) event.consume()
    }

    fun hoveredLookup(): ItemLookup? {
        val client = Minecraft.getInstance()
        val x = floor(client.mouseHandler.getScaledXPos(client.window)).toInt()
        val y = floor(client.mouseHandler.getScaledYPos(client.window)).toInt()
        val products = GsmMod.prices.currentSnapshot().bazaar
        val screen = client.gui.screen()
        if (screen is RecipeScreen) return screen.itemAt(x, y)?.let { ItemLookup.from(it, products) }
        if (screen !is AbstractContainerScreen<*>) return null
        if (shows(screen) && panel.contains(x, y)) {
            return panel.itemAt(x, y)?.let { NeuRepo.index?.item(it) }?.let { ItemLookup.from(it, products) }
        }
        val stack = hoveredStack(screen, x, y) ?: return null
        return ItemLookup.from(SkyBlockItemUtil.metadata(stack), NeuRepo.index, products)
    }

    internal fun hoveredStack(screen: AbstractContainerScreen<*>, mouseX: Int, mouseY: Int): ItemStack? {
        if (ContainerOverlays.isCovered(screen)) return ContainerOverlays.lastHoveredStack(screen)
        if (occupiedOverlayBounds(screen).any { it.contains(mouseX, mouseY) }) return null
        val slot = (screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`() ?: return null
        if (!slot.isActive || !slot.hasItem()) return null
        val x = slotScreenX(screen, slot)
        val y = slotScreenY(screen, slot)
        if (mouseX !in x - 1 until x + 17 || mouseY !in y - 1 until y + 17) return null
        return slot.item
    }
}
