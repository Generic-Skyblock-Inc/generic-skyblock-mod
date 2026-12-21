package dev.gsm.features.inventory

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.inventory.itemlist.RecipeScreen
import dev.gsm.util.OverlayPresses
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudLayoutMath
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudRect
import dev.gsm.ui.hud.HudSize
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ColorUtil
import dev.gsm.util.ContainerPanelBounds
import dev.gsm.util.InputUtil
import dev.gsm.util.SkyBlockCalculator
import dev.gsm.util.containerBounds
import dev.gsm.util.occupiedOverlayBounds
import dev.gsm.util.panelBounds
import dev.gsm.util.placeUnoccupiedPanel
import dev.gsm.util.reserveOverlayBounds
import dev.gsm.util.dimSlot
import dev.gsm.util.highlightSlotAt
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.item.ItemStack
import kotlin.math.floor
import kotlin.math.roundToInt

internal object ContainerSearchBar {
    const val WIDTH = StorageLayout.PANEL_WIDTH
    const val HEIGHT = 16
    val size = HudSize(WIDTH.toFloat(), HEIGHT.toFloat())
    val defaultBounds = HudBounds(y = -2f, anchor = HudAnchor.BOTTOM_CENTER)

    fun rect(bounds: HudBounds, viewport: HudSize): HudRect =
        HudLayoutMath.resolve(bounds.copy(width = size.width, height = size.height), size, viewport)

    fun bounds(rect: HudRect): ContainerPanelBounds = rect.panelBounds()

    fun place(preferred: HudRect, width: Int, height: Int, occupied: List<ContainerPanelBounds>): HudRect? {
        val rect = bounds(preferred)
        val placed = placeUnoccupiedPanel(rect, ContainerPanelBounds(0, 0, width, height), occupied) ?: return null
        return preferred.copy(x = preferred.x + (placed.x - rect.x), y = preferred.y + (placed.y - rect.y))
    }
}

@GsmFeature
internal object ContainerSearch : Feature(
    "container_search", "Container Search", "search inventory and item list", Category.INVENTORY,
    defaultEnabled = true,
) {
    private val bar = group("Search Bar") { hud("bar", "Search Bar", ContainerSearchBar.defaultBounds) }
    private val focusKey = group("Search Bar") { keybind("focus_key", "Search Key", "key.keyboard.f").describedAs("hold ctrl") }
    private val keepQueryAcrossScreens = group("Search Bar") { toggle("keep_query_across_screens", "Keep Search Between Screens") }
    private val searchLore = group("Matching") { toggle("search_lore", "Search Lore", true) }
    private val searchPlayerInventory = group("Matching") { toggle("search_player_inventory", "Search Player Inventory", true) }
    private val matchColor = group("Highlight") { color("match_color", "Match Color", 0xFF72DDB3.toInt()) }
    private val dimNonMatches = group("Highlight") { toggle("dim_non_matches", "Dim Non Matches", true) }
    private val dimAlpha = group("Highlight") { slider("dim_alpha", "Dim Opacity", 0.62, 0.2..0.85, visibleWhen = { dimNonMatches.value }) }
    private val state = ContainerSearchState(SearchFocus.containers) { listener, focused ->
        Minecraft.getInstance().onTextInputFocusChange(listener, focused)
    }
    private var currentScreen: Screen? = null
    private var shownBar: HudRect? = null

    init {
        GsmMod.events.subscribe<ContainerRenderEvent>(priority = -130, enabledCheck = { enabled }, handler = ::render)
        GsmMod.events.subscribe<KeyPressEvent>(priority = 120, enabledCheck = { enabled }) { event ->
            val screen = currentScreen ?: return@subscribe
            if (event.consumed || Minecraft.getInstance().gui.screen() !== screen || shownBar == null) return@subscribe
            if (InputUtil.hasFocusedTextField(screen)) {
                if (!event.key.hasControlDown() || !InputUtil.matchesKey(focusKey.value, event.key)) return@subscribe
                screen.setFocused(null)
                state.setFocused(false)
            }
            if (state.active && (event.key.key == InputConstants.KEY_RETURN || event.key.key == InputConstants.KEY_NUMPADENTER)) {
                val math = mathResult(state.query)
                if (math != null) {
                    Minecraft.getInstance().keyboardHandler.clipboard = math
                    event.consumeWithText()
                    return@subscribe
                }
            }
            state.handleKey(event, focusKey.value, takeFocus = true)
        }
        GsmMod.events.subscribe<ClientTickEvent> { event ->
            if (!searchesIn(event.client.gui.screen())) state.reset(keepQueryAcrossScreens.value)
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { state.reset(keepQuery = false) }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (searchesIn(screen)) bindInput(screen)
        }
        HudManager.registerCustomHud(this, bar) { preview ->
            if (!preview) return@registerCustomHud null
            HudContent(emptyList(), ContainerSearchBar.size) { graphics, rect, scale, _ ->
                drawBar(graphics, rect, scale, SearchFieldLook(query = "", active = false, badge = keyHint()))
            }
        }
    }

    override fun onDisable() {
        state.reset(keepQuery = false)
        shownBar = null
    }

    @JvmStatic
    fun capturesInput(): Boolean = enabled && state.active && shownBar != null && Minecraft.getInstance().gui.screen() === currentScreen

    fun screenTakesText(): Boolean = SearchFocus.containers.hasOwner || InputUtil.hasFocusedTextField(Minecraft.getInstance().gui.screen())

    internal val query: String get() = if (enabled) state.query else ""

    internal val searchesLore: Boolean get() = searchLore.value

    internal fun sharedState(): ContainerSearchState? = if (enabled) state else null

    internal fun matches(stack: ItemStack): Boolean {
        val item = SkyBlockItemUtil.metadata(stack)
        return state.matches(item.displayName, item.lore, item.rarity, searchLore.value)
    }

    internal fun storageBarRect(screen: AbstractContainerScreen<*>): HudRect? {
        if (!enabled) return null
        val preferred = ContainerSearchBar.rect(bar.bounds, viewport(screen))
        return ContainerSearchBar.place(preferred, screen.width, screen.height, emptyList())
    }

    internal fun recipeBarRect(screen: Screen, occupied: List<ContainerPanelBounds> = emptyList()): HudRect? {
        if (!enabled) return null
        val preferred = ContainerSearchBar.rect(bar.bounds, viewport(screen))
        return ContainerSearchBar.place(preferred, screen.width, screen.height, occupied)
    }

    internal fun drawOverRecipe(
        screen: Screen, graphics: GuiGraphicsExtractor, occupied: List<ContainerPanelBounds>, matchCount: Int?,
    ): ContainerPanelBounds? {
        if (!enabled || screen !== currentScreen) return null
        val rect = recipeBarRect(screen, occupied) ?: run {
            state.setFocused(false)
            return null
        }
        val math = mathBadge(state.query)
        val badge = when {
            math != null -> math
            matchCount != null -> if (matchCount == 1) "1 match" else "$matchCount matches"
            state.active -> ""
            else -> keyHint()
        }
        drawBar(graphics, rect, bar.bounds.scale, SearchFieldLook(state, badge))
        shownBar = rect
        return ContainerSearchBar.bounds(rect)
    }

    internal fun claimClick(screen: Screen, x: Double, y: Double, button: Int = InputConstants.MOUSE_BUTTON_LEFT): Boolean {
        if (!enabled || screen !== currentScreen) return false
        val onBar = shownBar?.contains(x.toFloat(), y.toFloat()) == true
        if (onBar) {
            if (InputUtil.hasFocusedTextField(screen)) screen.setFocused(null)
            if (button == InputConstants.MOUSE_BUTTON_RIGHT) {
                state.clear()
                return true
            }
        }
        state.setFocused(onBar)
        return onBar
    }

    internal fun drawOverStorage(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor, matchCount: Int?) {
        if (enabled && screen === currentScreen) drawBar(screen, graphics, matchCount)
    }

    private fun searchesIn(screen: Screen?): Boolean = screen is AbstractContainerScreen<*> || screen is RecipeScreen

    private fun bindInput(screen: Screen) {
        currentScreen = screen
        ScreenEvents.remove(screen).register {
            if (screen === currentScreen) {
                currentScreen = null
                shownBar = null
            }
        }
        ScreenEvents.beforeExtract(screen).register { _, _, _, _, _ -> if (screen === currentScreen) shownBar = null }
        ScreenEvents.afterExtract(screen).register { _, _, _, _, _ ->
            if (screen === currentScreen && shownBar == null) state.setFocused(false)
        }
        val presses = OverlayPresses()
        ScreenMouseEvents.allowMouseClick(screen).register { _, event ->
            if (screen is AbstractContainerScreen<*> && StorageOverlay.showsStorage(screen)) return@register true
            !presses.press(event.button(), claimClick(screen, event.x(), event.y(), event.button()))
        }
        ScreenMouseEvents.allowMouseRelease(screen).register { _, event -> !presses.release(event.button()) }
        ScreenMouseEvents.allowMouseDrag(screen).register { _, event, _, _ -> !presses.owns(event.button()) }
        ScreenKeyboardEvents.allowCharType(screen).register { _, event ->
            if (!capturesInput() || InputUtil.hasFocusedTextField(screen)) return@register true
            if (event.isAllowedChatCharacter) state.appendText(event.codepointAsString())
            false
        }
    }

    private fun render(event: ContainerRenderEvent) {
        if (StorageOverlay.hidesBackground(event.screen)) return
        val matchCount = if (state.query.isBlank()) null else renderMatches(event)
        drawBar(event.screen, event.graphics, matchCount)
    }

    private fun renderMatches(event: ContainerRenderEvent): Int {
        val playerInventory = Minecraft.getInstance().player?.inventory
        val color = matchColor.value
        val borderAlpha = ColorUtil.alpha(color)
        val fillAlpha = (borderAlpha * 0.18).roundToInt()
        val dim = (dimAlpha.value * 255).roundToInt()
        val includeInventory = searchPlayerInventory.value
        val includeLore = searchLore.value
        val dimOthers = dimNonMatches.value
        var matchCount = 0
        for (slot in event.screen.menu.slots) {
            if (!slot.isActive || !slot.hasItem()) continue
            if (!includeInventory && slot.container === playerInventory) continue
            val item = SkyBlockItemUtil.metadata(slot.item)
            if (state.matchesSlot(slot.index, item, includeLore)) {
                matchCount++
                highlightSlotAt(
                    event.graphics, slotScreenX(event.screen, slot), slotScreenY(event.screen, slot),
                    color, fillAlpha = fillAlpha, borderAlpha = borderAlpha,
                )
            } else if (dimOthers) {
                event.dimSlot(slot, dim)
            }
        }
        return matchCount
    }

    private fun viewport(screen: Screen) = HudSize(screen.width.toFloat(), screen.height.toFloat())

    private fun drawBar(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor, matchCount: Int?) {
        val bounds = bar.bounds
        val placed = if (StorageOverlay.showsStorage(screen)) storageBarRect(screen) else {
            val preferred = ContainerSearchBar.rect(bounds, viewport(screen))
            val occupied = occupiedOverlayBounds(screen)
            ContainerSearchBar.place(preferred, screen.width, screen.height, occupied + containerBounds(screen))
                ?: ContainerSearchBar.place(preferred, screen.width, screen.height, occupied + screen.menu.slots.filter { it.isActive }.map {
                    ContainerPanelBounds(slotScreenX(screen, it) - 1, slotScreenY(screen, it) - 1, 18, 18)
                })
        }
        val rect = placed ?: run {
            state.setFocused(false)
            return
        }
        val math = mathBadge(state.query)
        val badge = when {
            math != null -> math
            matchCount != null -> if (matchCount == 1) "1 match" else "$matchCount matches"
            state.active -> ""
            else -> keyHint()
        }
        drawBar(graphics, rect, bounds.scale, SearchFieldLook(state, badge))
        shownBar = rect
        reserveOverlayBounds(screen, ContainerSearchBar.bounds(rect))
    }

    private fun keyHint(): String =
        focusKey.value.takeIf(String::isNotEmpty)?.let { "ctrl+${InputUtil.displayName(it).lowercase()}" }.orEmpty()

    internal fun mathResult(query: String): String? {
        val raw = query.trim()
        if (raw.isEmpty()) return null
        val expr = if (raw.startsWith('=')) raw.substring(1).trim() else raw
        if (expr.isEmpty()) return null
        if (!raw.startsWith('=') && expr.none { it in "+-*/^%" }) return null
        val value = SkyBlockCalculator.evaluate(expr).getOrNull()?.takeIf(Double::isFinite) ?: return null
        return SkyBlockCalculator.formatResult(value)
    }

    private fun mathBadge(query: String): String? = mathResult(query)?.let { "= $it" }

    private fun drawBar(graphics: GuiGraphicsExtractor, rect: HudRect, scale: Float, look: SearchFieldLook) {
        val pose = graphics.pose()
        pose.pushMatrix()
        try {
            pose.translate(floor(rect.x), floor(rect.y))
            pose.scale(scale, scale)
            SearchField.draw(
                graphics, 0, 0, ContainerSearchBar.WIDTH, ContainerSearchBar.HEIGHT, look,
                UiTheme.panel, UiTheme.outline, RoundedBoxes.PANEL_RADIUS, StorageLayout.PADDING,
            )
        } finally {
            pose.popMatrix()
        }
    }
}
