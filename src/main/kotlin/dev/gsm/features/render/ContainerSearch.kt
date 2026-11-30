package dev.gsm.features.render

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.overlay.StorageOverlay
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudLayoutMath
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudRect
import dev.gsm.ui.hud.HudSize
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ColorUtil
import dev.gsm.util.InputUtil
import dev.gsm.util.dimSlot
import dev.gsm.util.highlightSlotAt
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import kotlin.math.roundToInt

internal object ContainerSearchBar {
    const val WIDTH = 176
    const val HEIGHT = 16
    val size = HudSize(WIDTH.toFloat(), HEIGHT.toFloat())
    val defaultBounds = HudBounds(y = -2f, anchor = HudAnchor.BOTTOM_CENTER)

    fun rect(bounds: HudBounds, viewport: HudSize): HudRect =
        HudLayoutMath.resolve(bounds.copy(width = size.width, height = size.height), size, viewport)
}

internal object ContainerSearch : Feature(
    "container_search", "Container Search", "highlights items that match a search", Category.RENDER,
    defaultEnabled = true,
) {
    private val dimNonMatches = toggle("dim_non_matches", "dim non matches", true)
    private val searchLore = toggle("search_lore", "search lore", true)
    private val searchPlayerInventory = toggle("search_player_inventory", "search player inventory", true)
    private val keepQueryAcrossScreens = toggle("keep_query_across_screens", "keep search between screens")
    private val matchColor = color("match_color", "match color", 0xFF72DDB3.toInt())
    private val dimAlpha = slider("dim_alpha", "dim opacity", 0.62, 0.2..0.85)
    private val focusKey = keybind("focus_key", "search key (with ctrl)", "key.keyboard.f")
    private val bar = hud("bar", "search bar", ContainerSearchBar.defaultBounds)
    private val state = ContainerSearchState(SearchFocus.containers) { listener, focused ->
        Minecraft.getInstance().onTextInputFocusChange(listener, focused)
    }
    private var currentScreen: AbstractContainerScreen<*>? = null
    private var shownBar: HudRect? = null
    private var pressedBar = false

    init {
        GsmMod.events.subscribe<ContainerRenderEvent>(priority = -110, enabledCheck = { enabled }, handler = ::render)
        GsmMod.events.subscribe<KeyPressEvent>(priority = 100, enabledCheck = { enabled }) { event ->
            val screen = currentScreen ?: return@subscribe
            if (Minecraft.getInstance().gui.screen() === screen) state.handleKey(event, focusKey.value)
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { state.reset(keepQuery = false) }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen is AbstractContainerScreen<*>) bindInput(screen)
        }
        HudManager.registerCustomHud(this, bar) { preview ->
            if (!preview) return@registerCustomHud null
            HudContent(emptyList(), ContainerSearchBar.size) { graphics, rect, scale, _ ->
                drawBar(graphics, rect, scale, query = "", active = false, badge = keyHint())
            }
        }
    }

    override fun onDisable() {
        state.reset(keepQuery = false)
        shownBar = null
        pressedBar = false
    }

    @JvmStatic
    fun capturesInput(): Boolean = enabled && state.active && Minecraft.getInstance().gui.screen() === currentScreen

    fun screenTakesText(): Boolean = capturesInput() || InputUtil.hasFocusedTextField(Minecraft.getInstance().gui.screen())

    internal fun claimClick(screen: AbstractContainerScreen<*>, x: Double, y: Double): Boolean {
        if (!enabled || screen !== currentScreen) return false
        val onBar = shownBar?.contains(x.toFloat(), y.toFloat()) == true
        pressedBar = onBar
        state.setFocused(onBar)
        return onBar
    }

    internal fun drawOverOverlay(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor) {
        if (!enabled || screen !== currentScreen) return
        graphics.nextStratum()
        drawBar(screen, graphics, matchCount = null)
    }

    private fun bindInput(screen: AbstractContainerScreen<*>) {
        if (screen !== currentScreen) {
            state.reset(keepQueryAcrossScreens.value)
            currentScreen = screen
        }
        ScreenEvents.remove(screen).register {
            if (screen === currentScreen) {
                state.reset(keepQueryAcrossScreens.value)
                currentScreen = null
                shownBar = null
                pressedBar = false
            }
        }
        ScreenEvents.beforeExtract(screen).register { _, _, _, _, _ -> if (screen === currentScreen) shownBar = null }
        ScreenMouseEvents.allowMouseClick(screen).register { _, event -> !claimClick(screen, event.x(), event.y()) }
        ScreenMouseEvents.allowMouseRelease(screen).register { _, _ -> !(screen === currentScreen && pressedBar) }
        ScreenKeyboardEvents.allowCharType(screen).register { _, event ->
            if (!capturesInput()) return@register true
            if (event.isAllowedChatCharacter) state.appendText(event.codepointAsString())
            false
        }
    }

    private fun render(event: ContainerRenderEvent) {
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

    private fun drawBar(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor, matchCount: Int?) {
        val bounds = bar.bounds
        val rect = ContainerSearchBar.rect(bounds, HudSize(screen.width.toFloat(), screen.height.toFloat()))
        shownBar = rect
        val badge = when {
            matchCount != null -> if (matchCount == 1) "1 match" else "$matchCount matches"
            state.active || StorageOverlay.showsStorage(screen) -> ""
            else -> keyHint()
        }
        drawBar(graphics, rect, bounds.scale, state.query, state.active, badge)
    }

    private fun keyHint(): String =
        focusKey.value.takeIf(String::isNotEmpty)?.let { "ctrl+${InputUtil.displayName(it).lowercase()}" }.orEmpty()

    private fun drawBar(graphics: GuiGraphicsExtractor, rect: HudRect, scale: Float, query: String, active: Boolean, badge: String) {
        val pose = graphics.pose()
        pose.pushMatrix()
        try {
            pose.translate(rect.x, rect.y)
            pose.scale(scale, scale)
            drawPill(graphics, query, active, badge)
        } finally {
            pose.popMatrix()
        }
    }

    private fun drawPill(graphics: GuiGraphicsExtractor, query: String, active: Boolean, badge: String) {
        val font = Minecraft.getInstance().font
        val width = ContainerSearchBar.WIDTH
        val height = ContainerSearchBar.HEIGHT
        if (active) graphics.fillPill(-1, -1, width + 2, height + 2, UiTheme.accent(0x60))
        graphics.fillPill(0, 0, width, height, if (active) UiTheme.accent else UiTheme.edge)
        graphics.fillPill(1, 1, width - 2, height - 2, UiTheme.input)

        val iconColor = if (active) UiTheme.accent else UiTheme.secondary
        graphics.outline(7, 4, 6, 6, iconColor)
        graphics.fill(12, 9, 14, 11, iconColor)
        graphics.fill(14, 11, 15, 12, iconColor)

        val badgeWidth = if (badge.isEmpty()) 0 else font.width(badge) + 10
        val badgeLeft = width - 4 - badgeWidth
        if (badge.isNotEmpty()) {
            graphics.fillPill(badgeLeft, 2, badgeWidth, height - 4, UiTheme.raised)
            graphics.text(font, badge, badgeLeft + 5, 4, UiTheme.secondary, false)
        }
        val queryLeft = 20
        val queryWidth = (badgeLeft - queryLeft - 4).coerceAtLeast(0)
        val prompt = query.isEmpty()
        val visible = font.plainSubstrByWidth(if (prompt) "search items" else query, queryWidth, active && !prompt)
        graphics.text(font, visible, queryLeft, 4, if (prompt) UiTheme.muted else UiTheme.text, false)
        if (active) {
            val caret = queryLeft + if (prompt) -2 else font.width(visible) + 1
            graphics.fill(caret, 3, caret + 1, 13, UiTheme.accent)
        }
    }

    private fun GuiGraphicsExtractor.fillPill(left: Int, top: Int, width: Int, height: Int, color: Int) {
        val right = left + width
        val bottom = top + height
        fill(left + 3, top, right - 3, top + 1, color)
        fill(left + 1, top + 1, right - 1, top + 3, color)
        fill(left, top + 3, right, bottom - 3, color)
        fill(left + 1, bottom - 3, right - 1, bottom - 1, color)
        fill(left + 3, bottom - 1, right - 3, bottom, color)
    }
}
