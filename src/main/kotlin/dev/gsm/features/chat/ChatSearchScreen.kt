package dev.gsm.features.chat

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.roundedFill
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import java.time.format.DateTimeFormatter

internal fun chatPassageOffset(text: String, query: String, visibleLength: Int): Int {
    val terms = query.split(' ').filter(String::isNotBlank)
    for (term in terms) {
        val start = text.indexOf(term, ignoreCase = true)
        if (start >= 0 && start + term.length > visibleLength) return start
    }
    return 0
}

internal fun chatScrollPosition(position: Double, delta: Double, limit: Int): Double =
    (position - delta * 3).coerceIn(0.0, limit.toDouble())

internal class ChatSearchScreen(private val parent: Screen?) : Screen(Component.literal("chat search")) {
    private lateinit var input: EditBox
    private var results: List<ChatHistory.Entry> = emptyList()
    private var position = 0.0
    private val scroll get() = position.toInt()
    private var selected = 0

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
        position = 0.0
        selected = 0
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
            if (scroll + row == selected || (mouseY in y until y + ROW_HEIGHT && mouseX in MARGIN until right)) {
                graphics.roundedFill(MARGIN, y, right, y + ROW_HEIGHT, HOVER, RoundedBoxes.CONTROL_RADIUS)
            }
            val stamp = TIME.format(entry.time)
            graphics.text(font, stamp, MARGIN + 2, y + 1, MUTED, false)
            val textX = MARGIN + 4 + font.width(stamp)
            val available = (right - textX - 2).coerceAtLeast(1)
            val firstLine = font.split(entry.message, available).firstOrNull() ?: continue
            var visibleLength = 0
            firstLine.accept { _, _, codepoint ->
                visibleLength += Character.charCount(codepoint)
                true
            }
            val offset = chatPassageOffset(entry.plain, input.value, visibleLength)
            if (offset == 0) {
                graphics.text(font, firstLine, textX, y + 1, TEXT, false)
            } else {
                val snippet = font.plainSubstrByWidth(entry.plain.substring(offset).substringBefore('\n'), available)
                graphics.text(font, snippet, textX, y + 1, TEXT, false)
            }
        }
        val status = if (results.isEmpty()) "no matches" else "${results.size} of ${ChatTools.history.size}, enter or right click to copy"
        graphics.text(font, status, MARGIN, statusY, MUTED, false)
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        val row = rowAt(event.x(), event.y())
        if (row != null && event.button() in setOf(InputConstants.MOUSE_BUTTON_LEFT, InputConstants.MOUSE_BUTTON_RIGHT)) {
            selected = row
            if (event.button() == InputConstants.MOUSE_BUTTON_RIGHT) ChatTools.copy(results[row].message)
            return true
        }
        return super.mouseClicked(event, doubleClick)
    }

    override fun mouseScrolled(x: Double, y: Double, scrollX: Double, scrollY: Double): Boolean {
        val maxScroll = (results.size - visibleRows).coerceAtLeast(0)
        position = chatScrollPosition(position, scrollY, maxScroll)
        if (results.isNotEmpty() && visibleRows > 0) selected = selected.coerceIn(scroll, minOf(results.lastIndex, scroll + visibleRows - 1))
        return true
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        if (results.isEmpty()) return super.keyPressed(event)
        when {
            event.key() == InputConstants.KEY_UP || event.key() == InputConstants.KEY_DOWN -> {
                selected = (selected + if (event.key() == InputConstants.KEY_UP) -1 else 1).coerceIn(results.indices)
                position = scroll.coerceIn((selected - visibleRows + 1).coerceIn(0, selected), selected).toDouble()
            }
            event.isConfirmation || (event.hasControlDown() && event.key() == InputConstants.KEY_C) -> ChatTools.copy(results[selected].message)
            else -> return super.keyPressed(event)
        }
        return true
    }

    override fun onClose() {
        minecraft.gui.setScreen(parent)
    }

    override fun isPauseScreen() = false

    private fun rowAt(x: Double, y: Double): Int? {
        if (x < MARGIN || x >= width - MARGIN || y < listTop) return null
        val row = ((y - listTop) / ROW_HEIGHT).toInt()
        if (row >= visibleRows) return null
        return (scroll + row).takeIf { it in results.indices }
    }

    private companion object {
        const val MARGIN = 8
        const val INPUT_HEIGHT = 18
        const val ROW_HEIGHT = 11
        const val MAX_QUERY_LENGTH = 100
        const val TEXT = 0xFFFFFFFF.toInt()
        const val MUTED = 0xFF888888.toInt()
        const val HOVER = 0x40FFFFFF
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
    }
}
