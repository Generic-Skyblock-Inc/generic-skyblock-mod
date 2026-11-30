package dev.gsm.features.render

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
import dev.gsm.util.InputUtil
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
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.item.ItemStack
import kotlin.math.ceil
import kotlin.math.roundToInt

internal object ContainerSearchBar {
    const val WIDTH = 176
    const val HEIGHT = 16
    val size = HudSize(WIDTH.toFloat(), HEIGHT.toFloat())
    val defaultBounds = HudBounds(y = -2f, anchor = HudAnchor.BOTTOM_CENTER)

    fun rect(bounds: HudBounds, viewport: HudSize): HudRect =
        HudLayoutMath.resolve(bounds.copy(width = size.width, height = size.height), size, viewport)
}

internal object StorageSearchCarry {
    fun isStorage(title: String): Boolean = StoragePage.fromTitle(title) != null || StoragePage.isStorageMenu(title)

    fun keepsQuery(keepAcrossScreens: Boolean, leftStorage: Boolean, openedTitle: String): Boolean =
        keepAcrossScreens || leftStorage && isStorage(openedTitle)
}

internal object ContainerSearch : Feature(
    "container_search", "container search", "highlight matching items", Category.RENDER,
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
    private var currentScreen: AbstractContainerScreen<*>? = null
    private var shownBar: HudRect? = null
    private var leftStorage = false

    private data class BarLook(val query: String, val active: Boolean, val badge: String)

    private data class BarRaster(
        val look: BarLook, val pixelWidth: Int, val pixelHeight: Int, val pixelsPerGui: Float, val accent: Int,
        val body: SkijaFonts.FontEntry, val small: SkijaFonts.FontEntry,
    )

    init {
        GsmMod.events.subscribe<ContainerRenderEvent>(priority = -110, enabledCheck = { enabled }, handler = ::render)
        GsmMod.events.subscribe<KeyPressEvent>(priority = 100, enabledCheck = { enabled }) { event ->
            val screen = currentScreen ?: return@subscribe
            if (Minecraft.getInstance().gui.screen() !== screen || shownBar == null || InputUtil.hasFocusedTextField(screen)) return@subscribe
            state.handleKey(event, focusKey.value)
        }
        GsmMod.events.subscribe<ClientTickEvent> { event -> if (leftStorage) dropStorageQueryAfterClose(event.client) }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            state.reset(keepQuery = false)
            leftStorage = false
        }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen is AbstractContainerScreen<*>) bindInput(screen)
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
        raster = null
        surface.close()
    }

    @JvmStatic
    fun capturesInput(): Boolean = enabled && state.active && shownBar != null && Minecraft.getInstance().gui.screen() === currentScreen

    fun screenTakesText(): Boolean = capturesInput() || InputUtil.hasFocusedTextField(Minecraft.getInstance().gui.screen())

    internal val query: String get() = if (enabled) state.query else ""

    internal val searchesLore: Boolean get() = searchLore.value

    internal fun matches(stack: ItemStack): Boolean {
        val item = SkyBlockItemUtil.metadata(stack)
        return state.matches(item.displayName, item.lore, item.rarity, searchLore.value)
    }

    internal fun barRect(screen: AbstractContainerScreen<*>): HudRect? =
        if (enabled && SkijaNatives.isReady) ContainerSearchBar.rect(bar.bounds, viewport(screen)) else null

    internal fun claimClick(screen: AbstractContainerScreen<*>, x: Double, y: Double): Boolean {
        if (!enabled || screen !== currentScreen) return false
        val onBar = shownBar?.contains(x.toFloat(), y.toFloat()) == true
        state.setFocused(onBar)
        if (onBar && InputUtil.hasFocusedTextField(screen)) screen.setFocused(null)
        return onBar
    }

    internal fun drawOverStorage(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor, matchCount: Int?) {
        if (enabled && screen === currentScreen) drawBar(screen, graphics, matchCount)
    }

    private fun bindInput(screen: AbstractContainerScreen<*>) {
        if (screen !== currentScreen) {
            state.reset(StorageSearchCarry.keepsQuery(keepQueryAcrossScreens.value, leftStorage, screen.title.string))
            leftStorage = false
            currentScreen = screen
        }
        ScreenEvents.remove(screen).register {
            if (screen === currentScreen) {
                leftStorage = StorageSearchCarry.isStorage(screen.title.string)
                state.reset(keepQueryAcrossScreens.value || leftStorage)
                currentScreen = null
                shownBar = null
            }
        }
        ScreenEvents.beforeExtract(screen).register { _, _, _, _, _ -> if (screen === currentScreen) shownBar = null }
        val presses = OverlayPresses()
        ScreenMouseEvents.allowMouseClick(screen).register { _, event ->
            if (StorageOverlay.showsStorage(screen)) return@register true
            !presses.press(event.button(), claimClick(screen, event.x(), event.y()))
        }
        ScreenMouseEvents.allowMouseRelease(screen).register { _, event -> !presses.release(event.button()) }
        ScreenMouseEvents.allowMouseDrag(screen).register { _, event, _, _ -> !presses.owns(event.button()) }
        ScreenKeyboardEvents.allowCharType(screen).register { _, event ->
            if (!capturesInput() || InputUtil.hasFocusedTextField(screen)) return@register true
            if (event.isAllowedChatCharacter) state.appendText(event.codepointAsString())
            false
        }
    }

    private fun dropStorageQueryAfterClose(client: Minecraft) {
        if (client.gui.screen() is AbstractContainerScreen<*>) return
        leftStorage = false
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

    private fun viewport(screen: AbstractContainerScreen<*>) = HudSize(screen.width.toFloat(), screen.height.toFloat())

    private fun drawBar(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor, matchCount: Int?) {
        val bounds = bar.bounds
        val rect = ContainerSearchBar.rect(bounds, viewport(screen))
        val badge = when {
            matchCount != null -> if (matchCount == 1) "1 match" else "$matchCount matches"
            state.active -> ""
            else -> keyHint()
        }
        if (drawBar(graphics, rect, bounds.scale, BarLook(state.query, state.active, badge))) shownBar = rect
        else if (state.active) state.setFocused(false)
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
        val width = SkijaFonts.measureWidth(look.query, UiTheme.bodySize)
        val shift = if (look.active) (width - content.w + 2).coerceAtLeast(0f) else 0f
        draw.clipped(content) {
            draw.text(look.query, content.x - shift, content.cy, maxWidth = if (look.active) Float.POSITIVE_INFINITY else content.w)
        }
        if (look.active) drawCaret(draw, content.x - shift + width + 1, content.cy)
    }

    private fun drawCaret(draw: UiDraw, x: Float, cy: Float) {
        draw.fill(UiRect(x, cy - 7, 1.5f, 14f), UiTheme.accent)
    }
}
