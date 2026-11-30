package dev.gsm.features.render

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
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.general.itemlist.RecipeScreen
import dev.gsm.features.overlay.ContainerOverlays
import dev.gsm.features.overlay.OverlayPresses
import dev.gsm.features.overlay.StorageOverlay
import dev.gsm.features.overlay.StoragePage
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudLayoutMath
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudRect
import dev.gsm.ui.hud.HudSize
import dev.gsm.ui.skija.SkijaFonts
import dev.gsm.ui.skija.SkijaNatives
import dev.gsm.ui.skija.SkijaSurface
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ColorUtil
import dev.gsm.util.ContainerPanelBounds
import dev.gsm.util.InputUtil
import dev.gsm.util.containerBounds
import dev.gsm.util.occupiedOverlayBounds
import dev.gsm.util.placeUnoccupiedPanel
import dev.gsm.util.reserveOverlayBounds
import dev.gsm.util.dimSlot
import dev.gsm.util.highlightSlotAt
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.item.ItemStack
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

internal object ContainerSearchBar {
    const val WIDTH = 176
    const val HEIGHT = 16
    val size = HudSize(WIDTH.toFloat(), HEIGHT.toFloat())
    val defaultBounds = HudBounds(y = -2f, anchor = HudAnchor.BOTTOM_CENTER)

    fun rect(bounds: HudBounds, viewport: HudSize): HudRect =
        HudLayoutMath.resolve(bounds.copy(width = size.width, height = size.height), size, viewport)

    fun bounds(rect: HudRect): ContainerPanelBounds {
        val left = floor(rect.x).toInt()
        val top = floor(rect.y).toInt()
        return ContainerPanelBounds(left, top, ceil(rect.right).toInt() - left, ceil(rect.bottom).toInt() - top)
    }

    fun place(preferred: HudRect, width: Int, height: Int, occupied: List<ContainerPanelBounds>): HudRect? {
        val rect = bounds(preferred)
        val placed = placeUnoccupiedPanel(rect, ContainerPanelBounds(0, 0, width, height), occupied) ?: return null
        return preferred.copy(x = preferred.x + (placed.x - rect.x), y = preferred.y + (placed.y - rect.y))
    }
}

internal object StorageSearchCarry {
    fun isStorage(title: String): Boolean = StoragePage.fromTitle(title) != null || StoragePage.isStorageMenu(title)

    fun keepsQuery(keepAcrossScreens: Boolean, leftStorage: Boolean, openedTitle: String): Boolean =
        keepAcrossScreens || leftStorage && isStorage(openedTitle)
}

internal object ContainerSearch : Feature(
    "container_search", "container search", "search inventory and item list", Category.RENDER,
    defaultEnabled = true,
) {
    private const val UNITS_PER_GUI = UiTheme.controlHeight / ContainerSearchBar.HEIGHT
    private const val SURFACE_PADDING = 2f
    private const val FOCUS_RING = 2.5f

    private val dimNonMatches = toggle("dim_non_matches", "dim non matches", true)
    private val searchLore = toggle("search_lore", "search lore", true)
    private val searchPlayerInventory = toggle("search_player_inventory", "search player inventory", true)
    private val keepQueryAcrossScreens = toggle("keep_query_across_screens", "keep search between screens")
    private val matchColor = color("match_color", "match color", 0xFF72DDB3.toInt())
    private val dimAlpha = slider("dim_alpha", "dim opacity", 0.62, 0.2..0.85)
    private val focusKey = keybind("focus_key", "search key", "key.keyboard.f").describedAs("hold ctrl")
    private val bar = hud("bar", "search bar", ContainerSearchBar.defaultBounds)
    private val state = ContainerSearchState(SearchFocus.containers) { listener, focused ->
        Minecraft.getInstance().onTextInputFocusChange(listener, focused)
    }
    private val surface = SkijaSurface("container-search")
    private var raster: BarRaster? = null
    private var currentScreen: Screen? = null
    private var shownBar: HudRect? = null
    private var leftStorage = false
    private var keepQueryForRecipe = false

    private data class BarLook(
        val query: String, val active: Boolean, val badge: String, val caret: Int = 0,
        val selectionStart: Int = 0, val selectionEnd: Int = 0,
    )

    private data class BarRaster(
        val look: BarLook, val pixelWidth: Int, val pixelHeight: Int, val pixelsPerGui: Float, val accent: Int,
        val body: SkijaFonts.FontEntry, val small: SkijaFonts.FontEntry,
    )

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
            state.handleKey(event, focusKey.value, takeFocus = true)
        }
        GsmMod.events.subscribe<ClientTickEvent> { event -> if (leftStorage || keepQueryForRecipe) dropCarriedQueryAfterClose(event.client) }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            state.reset(keepQuery = false)
            leftStorage = false
            keepQueryForRecipe = false
        }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen is AbstractContainerScreen<*> || screen is RecipeScreen) bindInput(screen)
        }
        HudManager.registerCustomHud(this, bar) { preview ->
            if (!preview || !SkijaNatives.isReady) return@registerCustomHud null
            HudContent(emptyList(), ContainerSearchBar.size) { graphics, rect, scale, _ ->
                drawBar(graphics, rect, scale, BarLook(query = "", active = false, badge = keyHint()))
            }
        }
        ClientLifecycleEvents.CLIENT_STOPPING.register { surface.close() }
    }

    override fun onDisable() {
        state.reset(keepQuery = false)
        shownBar = null
        leftStorage = false
        keepQueryForRecipe = false
        raster = null
        surface.close()
    }

    @JvmStatic
    fun capturesInput(): Boolean = enabled && state.active && shownBar != null && Minecraft.getInstance().gui.screen() === currentScreen

    fun screenTakesText(): Boolean = SearchFocus.containers.hasOwner || InputUtil.hasFocusedTextField(Minecraft.getInstance().gui.screen())

    internal val query: String get() = if (enabled) state.query else ""

    internal val searchesLore: Boolean get() = searchLore.value

    internal fun sharedState(): ContainerSearchState? = if (enabled && SkijaNatives.isReady) state else null

    internal fun keepQueryForNextScreen() {
        keepQueryForRecipe = true
    }

    internal fun matches(stack: ItemStack): Boolean {
        val item = SkyBlockItemUtil.metadata(stack)
        return state.matches(item.displayName, item.lore, item.rarity, searchLore.value)
    }

    internal fun storageBarRect(screen: AbstractContainerScreen<*>): HudRect? {
        if (!enabled || !SkijaNatives.isReady) return null
        val preferred = ContainerSearchBar.rect(bar.bounds, viewport(screen))
        val header = ContainerPanelBounds(0, 0, screen.width, ContainerOverlays.TOP_BAR)
        return ContainerSearchBar.place(preferred, screen.width, screen.height, listOf(header))
    }

    internal fun recipeBarRect(screen: Screen, occupied: List<ContainerPanelBounds> = emptyList()): HudRect? {
        if (!enabled || !SkijaNatives.isReady) return null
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
        val badge = when {
            matchCount != null -> if (matchCount == 1) "1 match" else "$matchCount matches"
            state.active -> ""
            else -> keyHint()
        }
        val look = BarLook(state.query, state.active, badge, state.caret, state.selectionStart, state.selectionEnd)
        if (!drawBar(graphics, rect, bar.bounds.scale, look)) {
            state.setFocused(false)
            return null
        }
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

    private fun bindInput(screen: Screen) {
        if (screen !== currentScreen) {
            val keep = keepQueryForRecipe || when (screen) {
                is AbstractContainerScreen<*> -> StorageSearchCarry.keepsQuery(keepQueryAcrossScreens.value, leftStorage, screen.title.string)
                else -> keepQueryAcrossScreens.value
            }
            state.reset(keep)
            leftStorage = false
            keepQueryForRecipe = false
            currentScreen = screen
        }
        ScreenEvents.remove(screen).register {
            if (screen === currentScreen) {
                leftStorage = screen is AbstractContainerScreen<*> && StorageSearchCarry.isStorage(screen.title.string)
                state.reset(keepQueryAcrossScreens.value || leftStorage || keepQueryForRecipe)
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

    private fun dropCarriedQueryAfterClose(client: Minecraft) {
        val screen = client.gui.screen()
        if (screen is AbstractContainerScreen<*> || screen is RecipeScreen) return
        leftStorage = false
        keepQueryForRecipe = false
        if (!keepQueryAcrossScreens.value) state.reset(keepQuery = false)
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
        val badge = when {
            matchCount != null -> if (matchCount == 1) "1 match" else "$matchCount matches"
            state.active -> ""
            else -> keyHint()
        }
        val look = BarLook(state.query, state.active, badge, state.caret, state.selectionStart, state.selectionEnd)
        if (drawBar(graphics, rect, bounds.scale, look)) {
            shownBar = rect
            reserveOverlayBounds(screen, ContainerSearchBar.bounds(rect))
        } else {
            state.setFocused(false)
        }
    }

    private fun keyHint(): String =
        focusKey.value.takeIf(String::isNotEmpty)?.let { "ctrl+${InputUtil.displayName(it).lowercase()}" }.orEmpty()

    private fun drawBar(graphics: GuiGraphicsExtractor, rect: HudRect, scale: Float, look: BarLook): Boolean {
        if (!SkijaNatives.isReady) return false
        val window = Minecraft.getInstance().window
        val guiScale = window.guiScale
        val pixelsPerGui = guiScale * scale
        if (pixelsPerGui <= 0 || !pixelsPerGui.isFinite() || window.width <= 0 || window.height <= 0) return false
        val pixelWidth = ceil((ContainerSearchBar.WIDTH + 2 * SURFACE_PADDING) * pixelsPerGui).toInt().coerceIn(1, window.width)
        val pixelHeight = ceil((ContainerSearchBar.HEIGHT + 2 * SURFACE_PADDING) * pixelsPerGui).toInt().coerceIn(1, window.height)
        val next = BarRaster(
            look, pixelWidth, pixelHeight, pixelsPerGui, UiTheme.accent,
            SkijaFonts.entry(UiTheme.bodySize, mono = false), SkijaFonts.entry(UiTheme.smallSize, mono = false),
        )
        if (next != raster) {
            surface.update(pixelWidth, pixelHeight) { canvas ->
                canvas.scale(pixelsPerGui, pixelsPerGui)
                canvas.translate(SURFACE_PADDING, SURFACE_PADDING)
                canvas.scale(1 / UNITS_PER_GUI, 1 / UNITS_PER_GUI)
                drawPill(UiDraw(canvas, 0f, 0f, pixelsPerUnit = pixelsPerGui / UNITS_PER_GUI), look)
            }
            raster = next
        }
        val padding = SURFACE_PADDING * scale
        surface.blit(graphics, snapToPixel(rect.x - padding, guiScale), snapToPixel(rect.y - padding, guiScale), guiScale)
        return true
    }

    private fun snapToPixel(value: Float, guiScale: Int): Float = (value * guiScale).roundToInt().toFloat() / guiScale

    private fun drawPill(draw: UiDraw, look: BarLook) {
        val box = UiRect(0f, 0f, ContainerSearchBar.WIDTH * UNITS_PER_GUI, UiTheme.controlHeight)
        val radius = box.h / 2
        if (look.active) draw.fill(box.inset(-FOCUS_RING), UiTheme.accent(0x40), radius + FOCUS_RING)
        draw.fill(box, UiTheme.input, radius)
        draw.border(box, if (look.active) UiTheme.accent else UiTheme.outline, radius)
        draw.search(box.x + 16, box.cy, if (look.active) UiTheme.accent else UiTheme.secondary)

        var contentRight = box.right - 12
        if (look.badge.isNotEmpty()) {
            val badgeWidth = SkijaFonts.measureWidth(look.badge, UiTheme.smallSize) + 16
            val badge = UiRect(box.right - 5 - badgeWidth, box.y + 5, badgeWidth, box.h - 10)
            draw.fill(badge, UiTheme.raised, badge.h / 2)
            draw.text(look.badge, badge.x + 8, badge.cy, UiTheme.secondary, UiTheme.smallSize)
            contentRight = badge.x - 6
        }
        val content = UiRect(box.x + 30, box.y, (contentRight - box.x - 30).coerceAtLeast(0f), box.h)
        if (look.query.isEmpty()) {
            draw.text("search items", content.x, content.cy, UiTheme.muted, maxWidth = content.w)
            if (look.active) drawCaret(draw, content.x - 1, content.cy)
            return
        }
        fun advance(at: Int) = SkijaFonts.measureWidth(look.query.substring(0, at), UiTheme.bodySize)
        val caretX = if (look.active) advance(look.caret) else 0f
        val shift = (caretX - content.w + 2).coerceAtLeast(0f)
        draw.clipped(content) {
            if (look.active && look.selectionStart < look.selectionEnd) {
                val start = advance(look.selectionStart)
                val end = advance(look.selectionEnd)
                draw.fill(UiRect(content.x + start - shift, content.cy - 8, end - start, 16f), UiTheme.pressed)
            }
            draw.text(look.query, content.x - shift, content.cy, maxWidth = if (look.active) Float.POSITIVE_INFINITY else content.w)
            if (look.active) drawCaret(draw, content.x - shift + caretX, content.cy)
        }
    }

    private fun drawCaret(draw: UiDraw, x: Float, cy: Float) {
        draw.fill(UiRect(x, cy - 7, 1.5f, 14f), UiTheme.accent)
    }
}
