package dev.gsm.features.general.itemlist

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.repo.NeuRepo
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.overlay.OverlayButton
import dev.gsm.features.overlay.OverlayPresses
import dev.gsm.features.overlay.StorageOverlay
import dev.gsm.features.render.ContainerSearch
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.util.ClientFeedback
import dev.gsm.util.InputUtil
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.gui.screens.inventory.InventoryScreen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import org.slf4j.LoggerFactory
import java.io.IOException
import kotlin.math.roundToInt

internal enum class ItemListKey { TOGGLE, RECIPE, USAGE, FAVOURITE }

internal object ItemList : Feature(
    "item_list", "Item List", "repo item browser beside inventories with recipes and usages", Category.GENERAL,
    defaultEnabled = true,
) {
    private val toggleKey = keybind("toggle_key", "Toggle key", "key.keyboard.o")
    private val recipeKey = keybind("recipe_key", "Recipe key", "key.keyboard.r")
    private val usageKey = keybind("usage_key", "Usage key", "key.keyboard.u")
    private val favouriteKey = keybind("favourite_key", "Favourite key", "key.keyboard.f")
    private val maxColumns = slider("columns", "Max columns", 9.0, 3.0..20.0)
    private val sort = dropdown("sort", "Sort", ItemSort.entries.map { it.label }, ItemSort.NAME.label)
    private val searchLore = toggle("search_lore", "Search lore")

    private val logger = LoggerFactory.getLogger(ItemList::class.java)
    private val favouritesStore by lazy {
        ItemFavouritesStore(FabricLoader.getInstance().configDir.resolve("gsm/item-favourites.json")).also(::loadFavourites)
    }
    private var favouritesWritable = true
    private var hidden = false
    private var shownOn: AbstractContainerScreen<*>? = null

    val panel = ItemListPanel(
        maxColumns = { maxColumns.value.roundToInt() },
        sort = { ItemSort.entries.firstOrNull { it.label == sort.value } ?: ItemSort.NAME },
        searchLore = { searchLore.value },
        favourites = { favouritesStore.favourites },
    )

    val showsList: Boolean get() = enabled && !hidden

    init {
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::render)
        listen<KeyPressEvent>(GsmMod.events, priority = 110, handler = ::keyPressed)
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen is AbstractContainerScreen<*>) bind(screen)
        }
    }

    override fun onDisable() {
        shownOn = null
        panel.hide()
    }

    fun key(event: KeyEvent): ItemListKey? = when {
        InputUtil.matchesKey(toggleKey.value, event) -> ItemListKey.TOGGLE
        InputUtil.matchesKey(recipeKey.value, event) -> ItemListKey.RECIPE
        InputUtil.matchesKey(usageKey.value, event) -> ItemListKey.USAGE
        InputUtil.matchesKey(favouriteKey.value, event) -> ItemListKey.FAVOURITE
        else -> null
    }

    fun toggleHidden() {
        hidden = !hidden
        if (hidden) panel.hide()
    }

    fun toggleFavourite(id: String) {
        val store = favouritesStore
        if (!favouritesWritable) return
        try {
            store.toggle(id)
        } catch (error: IOException) {
            logger.warn("Could not save item list favourites", error)
        }
    }

    fun openRecipes(query: RecipeQuery, parent: Screen?): Boolean {
        val index = NeuRepo.index
        if (index == null) {
            ClientFeedback.sendActionbar("item repo is still loading")
            return false
        }
        if (RecipeLookup.find(index, query).isEmpty()) {
            ClientFeedback.sendActionbar("no ${query.mode.label} for ${RepoItemStacks.displayName(index, query.itemId)}")
            return false
        }
        Minecraft.getInstance().gui.setScreen(RecipeScreen(index, query, parent))
        return true
    }

    private fun loadFavourites(store: ItemFavouritesStore) {
        try {
            store.load()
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
        if (hidden || StorageOverlay.hidesBackground(screen)) {
            if (shownOn === screen) {
                shownOn = null
                panel.hide()
            }
            return
        }
        val position = screen as AbstractContainerScreenAccess
        val containerRight = position.`gsm$getLeftPos`() + position.`gsm$getImageWidth`()
        panel.render(event.graphics, screen.width, screen.height, containerRight, event.mouseX, event.mouseY)
        shownOn = screen
    }

    private fun bind(screen: AbstractContainerScreen<*>) {
        ScreenEvents.remove(screen).register {
            if (shownOn === screen) {
                shownOn = null
                panel.hide()
            }
        }
        val presses = OverlayPresses()
        ScreenMouseEvents.allowMouseClick(screen).register { _, event ->
            !presses.press(event.button(), claimsClick(screen, event))
        }
        ScreenMouseEvents.allowMouseRelease(screen).register { _, event -> !presses.release(event.button()) }
        ScreenMouseEvents.allowMouseScroll(screen).register { _, mouseX, mouseY, _, vertical ->
            !shows(screen) || !panel.scroll(mouseX.roundToInt(), mouseY.roundToInt(), vertical)
        }
        ScreenKeyboardEvents.allowCharType(screen).register { _, event ->
            if (!shows(screen) || !panel.search.active) return@register true
            if (event.isAllowedChatCharacter) panel.type(event.codepointAsString())
            false
        }
    }

    private fun claimsClick(screen: AbstractContainerScreen<*>, event: MouseButtonEvent): Boolean {
        if (!shows(screen)) return false
        val x = event.x().roundToInt()
        val y = event.y().roundToInt()
        val button = when (event.button()) {
            InputConstants.MOUSE_BUTTON_LEFT -> OverlayButton.LEFT
            InputConstants.MOUSE_BUTTON_RIGHT -> OverlayButton.RIGHT
            else -> return panel.contains(x, y)
        }
        return when (val result = panel.click(x, y, button, !ContainerSearch.capturesInput())) {
            PanelClick.Ignored -> false
            PanelClick.Handled -> true
            is PanelClick.Open -> {
                openRecipes(result.query, screen.takeIf { it is InventoryScreen })
                true
            }
        }
    }

    private fun keyPressed(event: KeyPressEvent) {
        if (event.consumed) return
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return
        if (ContainerSearch.capturesInput()) return
        val listShown = shows(screen)
        if (listShown) {
            panel.search.handleKey(event, "")
            if (event.consumed) return
        }
        if (ContainerSearch.screenTakesText()) return
        when (key(event.key)) {
            ItemListKey.TOGGLE -> {
                toggleHidden()
                event.consume()
            }
            ItemListKey.RECIPE -> openHovered(screen, listShown, RecipeMode.RECIPES, event)
            ItemListKey.USAGE -> openHovered(screen, listShown, RecipeMode.USAGES, event)
            ItemListKey.FAVOURITE -> {
                val id = panel.hoveredItem.takeIf { listShown } ?: return
                toggleFavourite(id)
                event.consume()
            }
            null -> Unit
        }
    }

    private fun openHovered(screen: AbstractContainerScreen<*>, listShown: Boolean, mode: RecipeMode, event: KeyPressEvent) {
        val id = panel.hoveredItem.takeIf { listShown } ?: hoveredSlotItem(screen) ?: return
        event.consume()
        openRecipes(RecipeQuery(id, mode), screen.takeIf { it is InventoryScreen })
    }

    private fun hoveredSlotItem(screen: AbstractContainerScreen<*>): String? {
        val slot = (screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`() ?: return null
        if (!slot.hasItem()) return null
        val index = NeuRepo.index ?: return null
        val metadata = SkyBlockItemUtil.metadata(slot.item)
        return RecipeLookup.resolve(index, metadata.marketId, metadata.id)
    }
}
