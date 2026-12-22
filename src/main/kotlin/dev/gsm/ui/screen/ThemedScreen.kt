package dev.gsm.ui.screen

import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.UiTheme
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.AbstractButton
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.narration.NarrationElementOutput
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.InputWithModifiers
import net.minecraft.network.chat.Component

internal abstract class ThemedListScreen(title: String, private val parent: Screen?) : Screen(Component.literal(title)) {
    protected val margin get() = MARGIN
    protected val right get() = width - MARGIN
    protected val listTop get() = MARGIN * 2 + CONTROL_HEIGHT
    protected lateinit var search: ThemedField
        private set

    protected fun addSearch(hint: String, fieldWidth: Int = width - MARGIN * 2, onChange: () -> Unit) {
        val previous = if (::search.isInitialized) search.value else ""
        search = ThemedField(font, MARGIN, MARGIN, fieldWidth, CONTROL_HEIGHT, hint)
        search.setMaxLength(MAX_QUERY_LENGTH)
        search.value = previous
        search.setResponder { onChange() }
        addRenderableWidget(search)
        setInitialFocus(search)
    }

    override fun extractBackground(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        super.extractBackground(graphics, mouseX, mouseY, a)
        RoundedBoxes.outlined(graphics, PANEL_INSET, PANEL_INSET, width - PANEL_INSET, height - PANEL_INSET, UiTheme.panel, UiTheme.outline)
    }

    override fun onClose() = minecraft.gui.setScreen(parent)

    override fun isPauseScreen() = false

    companion object {
        private const val MARGIN = 10
        private const val PANEL_INSET = MARGIN / 2
        const val CONTROL_HEIGHT = 18
        private const val MAX_QUERY_LENGTH = 100
    }
}

internal class ThemedField(private val font: Font, x: Int, y: Int, width: Int, height: Int, private val hint: String) :
    EditBox(font, x + INSET, y + (height - font.lineHeight) / 2 + 1, width - INSET * 2, font.lineHeight, Component.literal(hint)) {
    private val left = x
    private val top = y
    private val boxWidth = width
    private val boxHeight = height

    init {
        setBordered(false)
        setTextColor(UiTheme.text)
        setTextShadow(false)
    }

    override fun isMouseOver(mouseX: Double, mouseY: Double) =
        visible && mouseX >= left && mouseX < left + boxWidth && mouseY >= top && mouseY < top + boxHeight

    override fun extractWidgetRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        val border = if (isFocused) UiTheme.accent else if (isMouseOver(mouseX.toDouble(), mouseY.toDouble())) UiTheme.edge else UiTheme.outline
        RoundedBoxes.outlined(graphics, left, top, left + boxWidth, top + boxHeight, UiTheme.input, border, RoundedBoxes.CONTROL_RADIUS)
        if (value.isEmpty()) graphics.text(font, hint, x, y, UiTheme.muted, false)
        super.extractWidgetRenderState(graphics, mouseX, mouseY, a)
    }

    private companion object {
        const val INSET = 5
    }
}

internal class ThemedButton(
    private val font: Font, x: Int, y: Int, width: Int, height: Int, label: String, private val detail: String? = null,
    private val press: (ThemedButton) -> Unit,
) : AbstractButton(x, y, width, height, Component.literal(label)) {
    override fun onPress(input: InputWithModifiers) = press(this)

    override fun extractContents(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        val fill = if (isHoveredOrFocused) UiTheme.hover else UiTheme.raised
        val border = if (isFocused) UiTheme.accent else if (isHovered) UiTheme.edge else UiTheme.outline
        RoundedBoxes.outlined(graphics, x, y, right, bottom, fill, border, RoundedBoxes.CONTROL_RADIUS)
        val textY = y + (height - font.lineHeight) / 2 + 1
        val room = width - PADDING * 2
        if (detail == null) {
            val shown = font.plainSubstrByWidth(message.string, room)
            graphics.text(font, shown, x + (width - font.width(shown)) / 2, textY, UiTheme.text, false)
            return
        }
        val detailWidth = font.width(detail)
        graphics.text(font, font.plainSubstrByWidth(message.string, room - detailWidth - PADDING), x + PADDING, textY, UiTheme.text, false)
        graphics.text(font, detail, right - PADDING - detailWidth, textY, UiTheme.muted, false)
    }

    override fun updateWidgetNarration(output: NarrationElementOutput) = defaultButtonNarrationText(output)

    private companion object {
        const val PADDING = 6
    }
}

internal fun drawCaption(graphics: GuiGraphicsExtractor, font: Font, centerX: Int, top: Int, vararg lines: Pair<String, Int>) {
    val half = lines.maxOf { font.width(it.first) } / 2 + CAPTION_PADDING
    val bottom = top + CAPTION_PADDING * 2 + lines.size * CAPTION_LINE - 3
    RoundedBoxes.outlined(graphics, centerX - half, top, centerX + half, bottom, UiTheme.panel, UiTheme.outline)
    lines.forEachIndexed { index, (text, color) ->
        graphics.text(font, text, centerX - font.width(text) / 2, top + CAPTION_PADDING + index * CAPTION_LINE, color, false)
    }
}

internal const val CAPTION_PADDING = 5
internal const val CAPTION_LINE = 11
