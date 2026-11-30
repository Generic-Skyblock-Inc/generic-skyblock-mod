package dev.gsm.features.general

import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import java.time.format.DateTimeFormatter

internal class ChatSearchScreen(private val parent: Screen?) : Screen(Component.literal("chat search")) {
    private lateinit var input: EditBox
    private var results: List<ChatHistory.Entry> = emptyList()
    private var scroll = 0

    override fun init() {
        val previous = if (::input.isInitialized) input.value else ""
        input = EditBox(font, MARGIN, MARGIN, width - MARGIN * 2, INPUT_HEIGHT, Component.literal("search"))
        input.setMaxLength(MAX_QUERY_LENGTH)
        input.setHint(Component.literal("search chat"))
        input.value = previous
        input.setResponder(::refresh)
        addRenderableWidget(input)
        setInitialFocus(input)
        refresh(previous)
    }

    private fun refresh(query: String) {
        results = ChatTools.history.search(query)
        scroll = 0
    }

    private val listTop: Int get() = MARGIN * 2 + INPUT_HEIGHT
    private val statusY: Int get() = height - MARGIN - font.lineHeight
    private val visibleRows: Int get() = ((statusY - listTop - 2) / ROW_HEIGHT).coerceAtLeast(0)

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        super.extractRenderState(graphics, mouseX, mouseY, a)
        val right = width - MARGIN
        val shown = results.drop(scroll).take(visibleRows)
        for ((row, entry) in shown.withIndex()) {
            val y = listTop + row * ROW_HEIGHT
            if (mouseY in y until y + ROW_HEIGHT && mouseX in MARGIN until right) {
                graphics.fill(MARGIN, y, right, y + ROW_HEIGHT, HOVER)
            }
            val stamp = TIME.format(entry.time)
            graphics.text(font, stamp, MARGIN + 2, y + 1, MUTED, false)
            val textX = MARGIN + 4 + font.width(stamp)
            font.split(entry.message, right - textX - 2).firstOrNull()?.let { graphics.text(font, it, textX, y + 1, TEXT, false) }
        }
        val status = if (results.isEmpty()) "no matches" else "${results.size} of ${ChatTools.history.size} · right click copies"
        graphics.text(font, status, MARGIN, statusY, MUTED, false)
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (event.button() == InputConstants.MOUSE_BUTTON_RIGHT) {
            entryAt(event.x(), event.y())?.let {
                ChatTools.copy(it.plain)
                return true
            }
        }
        return super.mouseClicked(event, doubleClick)
    }

    override fun mouseScrolled(x: Double, y: Double, scrollX: Double, scrollY: Double): Boolean {
        val maxScroll = (results.size - visibleRows).coerceAtLeast(0)
        scroll = (scroll - scrollY.toInt() * SCROLL_ROWS).coerceIn(0, maxScroll)
        return true
    }

    override fun onClose() {
        minecraft.gui.setScreen(parent)
    }

    override fun isPauseScreen() = false

    private fun entryAt(x: Double, y: Double): ChatHistory.Entry? {
        if (x < MARGIN || x >= width - MARGIN || y < listTop) return null
        val row = ((y - listTop) / ROW_HEIGHT).toInt()
        if (row >= visibleRows) return null
        return results.getOrNull(scroll + row)
    }

    private companion object {
        const val MARGIN = 8
        const val INPUT_HEIGHT = 18
        const val ROW_HEIGHT = 11
        const val SCROLL_ROWS = 3
        const val MAX_QUERY_LENGTH = 100
        const val TEXT = 0xFFFFFFFF.toInt()
        const val MUTED = 0xFF888888.toInt()
        const val HOVER = 0x40FFFFFF
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
    }
}
