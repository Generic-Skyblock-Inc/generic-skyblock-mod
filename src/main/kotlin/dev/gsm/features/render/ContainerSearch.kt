package dev.gsm.features.render

import dev.gsm.GsmMod
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ColorUtil
import dev.gsm.util.InputUtil
import dev.gsm.util.dimSlot
import dev.gsm.util.highlightSlotAt
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import kotlin.math.roundToInt

internal object ContainerSearch : Feature(
    "container_search", "Container Search", "highlights items that match a search", Category.RENDER,
    defaultEnabled = true,
) {
    private val dimNonMatches = toggle("dim_non_matches", "Dim non-matches", true)
    private val searchLore = toggle("search_lore", "Search item lore", true)
    private val searchPlayerInventory = toggle("search_player_inventory", "Search player inventory", true)
    private val keepQueryAcrossScreens = toggle("keep_query_across_screens", "Keep search between screens")
    private val matchColor = color("match_color", "Match color", 0xFF72DDB3.toInt())
    private val dimAlpha = slider("dim_alpha", "Dim opacity", 0.62, 0.2..0.85)
    private val focusKey = keybind("focus_key", "Search key (with Ctrl)", "key.keyboard.f")
    private val state = ContainerSearchState { listener, focused ->
        Minecraft.getInstance().onTextInputFocusChange(listener, focused)
    }
    private var currentScreen: AbstractContainerScreen<*>? = null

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
    }

    override fun onDisable() = state.reset(keepQuery = false)

    @JvmStatic
    fun capturesInput(): Boolean = enabled && state.active && Minecraft.getInstance().gui.screen() === currentScreen

    private fun bindInput(screen: AbstractContainerScreen<*>) {
        if (screen !== currentScreen) {
            state.reset(keepQueryAcrossScreens.value)
            currentScreen = screen
        }
        ScreenEvents.remove(screen).register {
            if (screen === currentScreen) {
                state.reset(keepQueryAcrossScreens.value)
                currentScreen = null
            }
        }
        ScreenKeyboardEvents.allowCharType(screen).register { _, event ->
            if (!capturesInput()) return@register true
            if (event.isAllowedChatCharacter) state.appendText(event.codepointAsString())
            false
        }
    }

    private fun render(event: ContainerRenderEvent) {
        val position = event.screen as AbstractContainerScreenAccess
        val matchCount = if (state.query.isBlank()) 0 else renderMatches(event)
        renderSearchPill(event, position, matchCount)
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

    private fun renderSearchPill(event: ContainerRenderEvent, position: AbstractContainerScreenAccess, matchCount: Int) {
        val screen = event.screen
        val graphics = event.graphics
        val font = Minecraft.getInstance().font
        val panelLeft = position.`gsm$getLeftPos`()
        val panelTop = position.`gsm$getTopPos`()
        val badge = when {
            state.query.isNotBlank() -> if (matchCount == 1) "1 match" else "$matchCount matches"
            !state.active && focusKey.value.isNotEmpty() -> "Ctrl+${InputUtil.displayName(focusKey.value)}"
            else -> ""
        }
        val badgeWidth = if (badge.isEmpty()) 0 else font.width(badge) + 10
        var width = minOf(176, screen.width - 6)
        var left = (screen.width - width) / 2
        var top = screen.height - PILL_HEIGHT - 2
        val overlapsSlots = screen.menu.slots.any { slot ->
            slot.isActive && panelTop + slot.y + 16 > top &&
                panelLeft + slot.x < left + width && panelLeft + slot.x + 16 > left
        }
        if (overlapsSlots) {
            val headerRight = (panelLeft + position.`gsm$getImageWidth`() - 4).coerceIn(0, screen.width - 3)
            val minimumWidth = badgeWidth + 48
            val titleRight = panelLeft + font.width(screen.title) + 12
            val right = maxOf(headerRight, titleRight + minimumWidth).coerceAtMost(screen.width - 3)
            width = minOf(width, (right - titleRight).coerceAtLeast(minimumWidth), right - 3)
            left = right - width
            top = panelTop + 1
        }
        if (width < badgeWidth + 30) return

        if (state.active) graphics.fillPill(left - 1, top - 1, width + 2, PILL_HEIGHT + 2, UiTheme.accent(0x60))
        graphics.fillPill(left, top, width, PILL_HEIGHT, if (state.active) UiTheme.accent else UiTheme.edge)
        graphics.fillPill(left + 1, top + 1, width - 2, PILL_HEIGHT - 2, UiTheme.input)

        val iconX = left + 7
        val iconY = top + 4
        val iconColor = if (state.active) UiTheme.accent else UiTheme.secondary
        graphics.outline(iconX, iconY, 6, 6, iconColor)
        graphics.fill(iconX + 5, iconY + 5, iconX + 7, iconY + 7, iconColor)
        graphics.fill(iconX + 7, iconY + 7, iconX + 8, iconY + 8, iconColor)

        val badgeLeft = left + width - 4 - badgeWidth
        if (badge.isNotEmpty()) {
            graphics.fillPill(badgeLeft, top + 2, badgeWidth, PILL_HEIGHT - 4, UiTheme.raised)
            graphics.text(font, badge, badgeLeft + 5, top + 4, UiTheme.secondary, false)
        }
        val queryLeft = left + 20
        val queryWidth = (badgeLeft - queryLeft - 4).coerceAtLeast(0)
        val prompt = state.query.isEmpty()
        val label = if (prompt) "Search items" else state.query
        val visible = font.plainSubstrByWidth(label, queryWidth, state.active && !prompt)
        graphics.text(font, visible, queryLeft, top + 4, if (prompt) UiTheme.muted else UiTheme.text, false)
        if (state.active) {
            val caret = queryLeft + if (prompt) -2 else font.width(visible) + 1
            graphics.fill(caret, top + 3, caret + 1, top + 13, UiTheme.accent)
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

    private const val PILL_HEIGHT = 16
}
