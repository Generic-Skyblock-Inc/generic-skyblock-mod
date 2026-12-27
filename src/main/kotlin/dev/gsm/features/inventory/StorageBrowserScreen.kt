package dev.gsm.features.inventory

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.ui.screen.CAPTION_LINE
import dev.gsm.ui.screen.CAPTION_PADDING
import dev.gsm.ui.screen.drawCaption
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ContainerOverlays
import dev.gsm.util.nowMs
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack
import kotlin.math.floor

internal class StorageBrowserScreen : Screen(Component.literal("Saved Storage")) {
    private val navigation = StorageNavigation()
    private val rename = StoragePageRename(this)
    private val grab = StorageLayout.ScrollbarGrab()
    private var viewport = StorageLayout.Viewport(0, 0, 0, 0)
    private var layout = StorageLayout.Layout(emptyList(), 0)
    private var scroll = 0
    private val scrollbar get() = viewport.scrollbar(layout.contentHeight)

    override fun init() = rename.finish(save = true)

    override fun removed() {
        rename.finish(save = true)
        super.removed()
    }

    override fun isPauseScreen(): Boolean = false

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        if (!StorageOverlay.enabled) {
            onClose()
            return
        }
        val found = StorageOverlay.savedMatches()
        val pages = StorageOverlay.savedPages().filter { found == null || found.count(it) > 0 }
        val bar = ContainerSearch.recipeBarRect(this)
        val top = StorageLayout.contentTop(ContainerOverlays.MARGIN, height, bar)
        val columns = StorageOverlay.pageColumns(width)
        viewport = StorageLayout.viewport(width, columns, top + HEADING_HEIGHT, StorageLayout.contentBottom(height, bar))
        layout = StorageLayout.layout(pages.map { it to StorageStore.pages.getValue(it).rows }, viewport.left, viewport.top, columns)
        scroll = scroll.coerceIn(0, scrollbar?.maxScroll ?: 0)

        drawCaption(
            graphics, font, width / 2, top,
            title.string to UiTheme.text, "contents from your last visit, click a page to open it" to UiTheme.secondary,
        )
        val hovered = drawPages(graphics, found, mouseX, mouseY)
        rename.draw(graphics, layout, viewport, scroll, mouseX, mouseY)
        scrollbar?.let { StorageOverlay.drawScrollbar(graphics, it, scroll) }
        if (pages.isEmpty()) {
            val message = if (found == null) "nothing saved yet, open your storage pages once" else "no matches"
            drawCaption(graphics, font, width / 2, height / 2 - CAPTION_PADDING, message to UiTheme.secondary)
        }
        graphics.nextStratum()
        ContainerSearch.drawOverRecipe(this, graphics, emptyList(), found?.total)
        when {
            hovered != null -> graphics.setTooltipForNextFrame(font, hovered, mouseX, mouseY)
            rename.page == null && panelAt(mouseX, mouseY)?.headerContains(mouseX, mouseY + scroll) == true -> StorageOverlay.drawRenameTip(graphics, mouseX, mouseY)
        }
    }

    private fun drawPages(graphics: GuiGraphicsExtractor, found: StorageSearchMatches<StoragePage>?, mouseX: Int, mouseY: Int): ItemStack? {
        val pending = navigation.pending(nowMs())
        val hoveredPanel = panelAt(mouseX, mouseY)
        var hovered: ItemStack? = null
        val pose = graphics.pose()
        graphics.enableScissor(viewport.left, viewport.top, viewport.right, viewport.bottom)
        pose.pushMatrix()
        try {
            pose.translate(0f, -scroll.toFloat())
            for (panel in layout.panels) {
                val y = panel.y - scroll
                if (y > viewport.bottom || y + panel.height < viewport.top) continue
                StorageOverlay.drawPanel(
                    graphics, panel, StorageStore.pages[panel.page], live = false, ready = false, pending = panel.page == pending,
                    found, hovered = panel === hoveredPanel, mouseX, mouseY + scroll,
                )?.let { hovered = it }
            }
        } finally {
            pose.popMatrix()
            graphics.disableScissor()
        }
        return hovered
    }

    private fun panelAt(x: Int, y: Int): StorageLayout.Panel? =
        if (viewport.contains(x, y)) layout.panels.firstOrNull { it.contains(x, y + scroll) } else null

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        val x = floor(event.x()).toInt()
        val y = floor(event.y()).toInt()
        if (rename.claimPress(x, y)) return super.mouseClicked(event, doubleClick)
        val bar = scrollbar
        val panel = panelAt(x, y)
        when (event.button()) {
            InputConstants.MOUSE_BUTTON_LEFT -> when {
                bar != null && bar.contains(x, y) -> scroll = grab.press(bar, y, scroll)
                panel != null -> open(panel.page)
            }
            InputConstants.MOUSE_BUTTON_RIGHT -> if (panel != null && panel.headerContains(x, y + scroll)) rename.start(panel.page)
        }
        return true
    }

    private fun open(page: StoragePage) {
        if (!GsmMod.skyBlock.inSkyBlock || !navigation.request(page, live = null, carrying = false, nowMs())) return
        InputTweaks.onMenuRequested()
        ClientFeedback.sendServerCommand(page.command)
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        val dragged = grab.drag(scrollbar, floor(event.y()).toInt()) ?: return super.mouseDragged(event, dx, dy)
        scroll = dragged
        return true
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        grab.release()
        return super.mouseReleased(event)
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
        scrollbar?.let { scroll = StorageOverlay.scrolled(scroll, scrollY, it) }
        return true
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        if (ContainerSearch.capturesInput() || rename.keyPressed(event)) return true
        if (minecraft.options.keyInventory.matches(event)) {
            onClose()
            return true
        }
        return super.keyPressed(event)
    }

    override fun charTyped(event: CharacterEvent): Boolean = ContainerSearch.capturesInput() || super.charTyped(event)

    private companion object {
        const val HEADING_HEIGHT = 2 * CAPTION_LINE + 2 * CAPTION_PADDING + StorageLayout.GAP
    }
}
