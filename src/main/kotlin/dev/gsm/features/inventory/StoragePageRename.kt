package dev.gsm.features.inventory

import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.UiTheme
import net.fabricmc.fabric.api.client.screen.v1.Screens
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.KeyEvent
import net.minecraft.network.chat.Component

internal class StoragePageRename(private val screen: Screen) {
    private val font = Minecraft.getInstance().font
    private val input = EditBox(font, 0, 0, FIELD_WIDTH, font.lineHeight, Component.literal("Page Name")).apply {
        setBordered(false)
        setMaxLength(StoragePage.MAX_NAME_LENGTH)
        setResponder { showDefault() }
    }
    private var editedProfile = 0
    var page: StoragePage? = null
        private set

    fun start(target: StoragePage) {
        finish(save = true)
        page = target
        editedProfile = StorageStore.profileVersion
        input.value = StorageStore.name(target).orEmpty()
        showDefault()
        Screens.getWidgets(screen).add(input)
        screen.setFocused(input)
    }

    fun finish(save: Boolean) {
        val target = page ?: return
        page = null
        if (screen.focused === input) screen.setFocused(null)
        Screens.getWidgets(screen).remove(input)
        if (save) StorageStore.rename(target, input.value, editedProfile)
    }

    fun claimPress(x: Int, y: Int): Boolean {
        if (page == null) return false
        if (input.isMouseOver(x.toDouble(), y.toDouble())) return true
        finish(save = true)
        return false
    }

    fun keyPressed(key: KeyEvent): Boolean {
        if (page == null || !input.isFocused) return false
        when {
            key.isConfirmation -> finish(save = true)
            key.isEscape -> finish(save = false)
            else -> input.keyPressed(key)
        }
        return true
    }

    fun draw(graphics: GuiGraphicsExtractor, layout: StorageLayout.Layout, viewport: StorageLayout.Viewport, scroll: Int, mouseX: Int, mouseY: Int) {
        val target = page ?: return
        val panel = layout.panels.firstOrNull { it.page == target }
        val y = if (panel == null) viewport.bottom else panel.y - scroll
        if (panel == null || y < viewport.top || y + StorageLayout.HEADER > viewport.bottom) {
            finish(save = true)
            return
        }
        RoundedBoxes.outlined(
            graphics, panel.x, y, panel.x + StorageLayout.PANEL_WIDTH, y + StorageLayout.HEADER, UiTheme.input, UiTheme.accent, RoundedBoxes.CONTROL_RADIUS,
        )
        input.setX(panel.gridX)
        input.setY(y + StorageLayout.HEADER_TEXT_INSET)
        input.extractRenderState(graphics, mouseX, mouseY, 0f)
    }

    private fun showDefault() {
        input.setSuggestion(page?.label?.lowercase()?.takeIf { input.value.isEmpty() })
    }

    private companion object {
        const val FIELD_WIDTH = StorageLayout.PANEL_WIDTH - 2 * StorageLayout.PADDING
    }
}
