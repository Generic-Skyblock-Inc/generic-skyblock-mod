package dev.gsm.features.general.itemlist

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.repo.NeuRepo
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.overlay.OverlayPresses
import dev.gsm.features.overlay.StorageOverlay
import dev.gsm.features.render.ContainerSearch
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.util.ClientFeedback
import dev.gsm.util.InputUtil
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.gui.screens.inventory.InventoryScreen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import org.slf4j.LoggerFactory
import java.io.IOException
import kotlin.math.roundToInt

private enum class ItemListKey { TOGGLE, RECIPE, USAGE, FAVOURITE }

internal object ItemList : Feature(
    "item_list", "item list", "browse recipes and usages", Category.GENERAL,
    defaultEnabled = true,
) {
    private val toggleKey = keybind("toggle_key", "toggle list key", "key.keyboard.o")
    private val recipeKey = keybind("recipe_key", "recipe key", "key.keyboard.r")
    private val usageKey = keybind("usage_key", "usage key", "key.keyboard.u")
    private val favouriteKey = keybind("favourite_key", "favourite key", "key.keyboard.f")
    private val maxColumns = slider("columns", "max columns", 9.0, 3.0..20.0)
    private val sort = dropdown("sort", "sort", ItemSort.entries.map { it.label }, ItemSort.NAME.label)
    private val searchLore = toggle("search_lore", "search lore")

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

    private val panelState = lazy {
        ItemListPanel(
            maxColumns = { maxColumns.value.roundToInt() },
            sort = { ItemSort.entries.firstOrNull { it.label == sort.value } ?: ItemSort.NAME },
            searchLore = { searchLore.value },
            favourites = { favouritesStore.favourites },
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
        renderListener = listen<ContainerRenderEvent>(GsmMod.events, handler = ::render)
        keyListener = listen<KeyPressEvent>(GsmMod.events, priority = 110, handler = ::keyPressed)
    }

    override fun onDisable() {
        renderListener?.close()
        keyListener?.close()
        renderListener = null
        keyListener = null
        shownOn = null
        hidePanel()
    }

    fun hidePanel() {
        if (panelState.isInitialized()) panel.hide()
    }

    fun handleKey(event: KeyEvent, listShown: Boolean, hoveredItem: (Int, Int) -> String?, open: (RecipeQuery) -> Unit): Boolean {
        val action = key(event) ?: return false
        val client = Minecraft.getInstance()
        val x = client.mouseHandler.getScaledXPos(client.window).toInt()
        val y = client.mouseHandler.getScaledYPos(client.window).toInt()
        val sidebarItem = if (listShown) panel.itemAt(x, y) else null
        when (action) {
            ItemListKey.TOGGLE -> {
                hidden = !hidden
                if (hidden) hidePanel()
            }
            ItemListKey.RECIPE, ItemListKey.USAGE -> {
                val id = sidebarItem ?: hoveredItem(x, y) ?: return false
                open(RecipeQuery(id, if (action == ItemListKey.RECIPE) RecipeMode.RECIPES else RecipeMode.USAGES))
            }
            ItemListKey.FAVOURITE -> toggleFavourite(sidebarItem ?: return false)
        }
        return true
    }

    fun hasRecipes(index: NeuRepoIndex, query: RecipeQuery): Boolean {
        if (RecipeLookup.find(index, query).isNotEmpty()) return true
        ClientFeedback.sendActionbar("no ${query.mode.label} for ${RepoItemStacks.displayName(index, query.itemId)}")
        return false
    }

    private fun key(event: KeyEvent): ItemListKey? = when {
        event.hasControlDown() || event.hasAltDown() -> null
        InputUtil.matchesKey(toggleKey.value, event) -> ItemListKey.TOGGLE
        InputUtil.matchesKey(recipeKey.value, event) -> ItemListKey.RECIPE
        InputUtil.matchesKey(usageKey.value, event) -> ItemListKey.USAGE
        InputUtil.matchesKey(favouriteKey.value, event) -> ItemListKey.FAVOURITE
        else -> null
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

    private fun openRecipes(query: RecipeQuery, from: AbstractContainerScreen<*>) {
        val index = NeuRepo.index ?: return ClientFeedback.sendActionbar("item repo is still loading")
        if (!hasRecipes(index, query)) return
        val parent: Screen? = from.takeIf { it is InventoryScreen }
        Minecraft.getInstance().gui.setScreen(RecipeScreen(index, query, parent))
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
        showsList && GsmMod.skyBlock.inSkyBlock && screen === shownOn

    private fun render(event: ContainerRenderEvent) {
        val screen = event.screen
        if (!showsList || !GsmMod.skyBlock.inSkyBlock || StorageOverlay.hidesBackground(screen)) {
            if (shownOn === screen) {
                shownOn = null
                panel.hide()
            }
            return
        }
        if (boundScreen !== screen) bind(screen)
        val position = screen as AbstractContainerScreenAccess
        val containerRight = position.`gsm$getLeftPos`() + position.`gsm$getImageWidth`()
        panel.render(event.graphics, screen.width, screen.height, containerRight, event.mouseX, event.mouseY)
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
        ScreenMouseEvents.allowMouseRelease(screen).register { _, event -> !enabled || !presses.release(event.button()) }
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
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return
        if (!GsmMod.skyBlock.inSkyBlock || ContainerSearch.screenTakesText()) return
        val listShown = shows(screen)
        if (listShown) {
            panel.search.handleKey(event, "")
            if (event.consumed) return
        }
        val handled = handleKey(event.key, listShown, { x, y -> hoveredSlotItem(screen, x, y) }) { openRecipes(it, screen) }
        if (handled) event.consume()
    }

    private fun hoveredSlotItem(screen: AbstractContainerScreen<*>, mouseX: Int, mouseY: Int): String? {
        if (StorageOverlay.hidesBackground(screen) && !StorageOverlay.showsLivePage(screen)) return null
        val slot = (screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`() ?: return null
        if (!slot.isActive || !slot.hasItem()) return null
        val x = slotScreenX(screen, slot)
        val y = slotScreenY(screen, slot)
        if (mouseX !in x - 1 until x + 17 || mouseY !in y - 1 until y + 17) return null
        val index = NeuRepo.index ?: return null
        val metadata = SkyBlockItemUtil.metadata(slot.item)
        return RecipeLookup.resolve(index, metadata.marketId, metadata.id)
    }
}
