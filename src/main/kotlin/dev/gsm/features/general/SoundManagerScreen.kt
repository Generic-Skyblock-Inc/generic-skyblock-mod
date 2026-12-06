package dev.gsm.features.general

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.roundedFill
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import kotlin.math.roundToInt

internal class SoundManagerScreen(private val parent: Screen?) : Screen(Component.literal("sound manager")) {
    private data class Row(val id: String, val volume: Int, val configured: Boolean)

    private lateinit var search: EditBox
    private var rows: List<Row> = emptyList()
    private var scroll = 0.0
    private var draggingId: String? = null

    override fun init() {
        val previous = if (::search.isInitialized) search.value else ""
        search = EditBox(font, MARGIN, MARGIN, width - MARGIN * 2, INPUT_HEIGHT, Component.literal("search sounds"))
        search.setMaxLength(120)
        search.setHint(Component.literal("search sound ids or type id to add"))
        search.value = previous
        search.setResponder { refresh() }
        addRenderableWidget(search)
        setInitialFocus(search)
        refresh()
    }

    private fun refresh() {
        val query = search.value.trim().lowercase()
        val configured = SoundBlocker.currentRules()
        val configuredIds = configured.filterNot { it.prefix }.mapTo(HashSet()) { it.id }
        val combined = buildList {
            for (rule in configured) add(Row(if (rule.prefix) "${rule.id}*" else rule.id, rule.volumePercent, true))
            for (recent in SoundBlocker.recentSounds()) {
                if (recent !in configuredIds) add(Row(recent, 100, false))
            }
        }
        rows = if (query.isEmpty()) combined else combined.filter { query in it.id.lowercase() }
        val maxScroll = (rows.size - visibleRows).coerceAtLeast(0)
        scroll = scroll.coerceIn(0.0, maxScroll.toDouble())
    }

    private val listTop: Int get() = MARGIN * 2 + INPUT_HEIGHT
    private val statusY: Int get() = height - MARGIN - font.lineHeight
    private val visibleRows: Int get() = ((statusY - listTop - 4) / ROW_HEIGHT).coerceAtLeast(1)
    private val sliderRight: Int get() = width - MARGIN - REMOVE_WIDTH - 6
    private val sliderLeft: Int get() = (sliderRight - SLIDER_WIDTH).coerceAtLeast(MARGIN + 120)

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, delta: Float) {
        super.extractRenderState(graphics, mouseX, mouseY, delta)
        val right = width - MARGIN
        val start = scroll.toInt()
        val shown = rows.drop(start).take(visibleRows)
        for ((index, row) in shown.withIndex()) {
            val y = listTop + index * ROW_HEIGHT
            val hovered = mouseY in y until y + ROW_HEIGHT - 2 && mouseX in MARGIN until right
            graphics.roundedFill(MARGIN, y, right, y + ROW_HEIGHT - 2, if (hovered) ROW_HOVER else ROW_BG, RoundedBoxes.CONTROL_RADIUS)
            val label = font.plainSubstrByWidth(row.id, (sliderLeft - MARGIN - 10).coerceAtLeast(40))
            graphics.text(font, label, MARGIN + 6, y + 6, if (row.configured) TEXT else MUTED, false)

            val trackY = y + ROW_HEIGHT / 2 - 2
            val trackBg = if (row.configured && row.volume == 0) MUTED_BAR else TRACK_BG
            graphics.roundedFill(sliderLeft, trackY, sliderRight, trackY + 4, trackBg, 2f)
            val filled = ((sliderRight - sliderLeft) * (row.volume / 100f)).roundToInt()
            if (filled > 0) {
                graphics.roundedFill(sliderLeft, trackY, sliderLeft + filled, trackY + 4, ACTIVE_BAR, 2f)
            }
            val pct = "${row.volume}%"
            graphics.text(font, pct, sliderRight - font.width(pct), y + 1, TEXT, false)

            val btnX = sliderRight + 6
            val btnLabel = if (row.configured) "x" else "+"
            graphics.roundedFill(btnX, y + 2, btnX + REMOVE_WIDTH, y + ROW_HEIGHT - 4, BTN_BG, RoundedBoxes.CONTROL_RADIUS)
            graphics.text(font, btnLabel, btnX + (REMOVE_WIDTH - font.width(btnLabel)) / 2, y + 6, TEXT, false)
        }
        val status = "${SoundBlocker.currentRules().size} rules, ${SoundBlocker.recentSounds().size} recent sounds, drag bar to set volume"
        graphics.text(font, status, MARGIN, statusY, MUTED, false)
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (super.mouseClicked(event, doubleClick)) return true
        val row = rowAt(event.y()) ?: return false
        val x = event.x()
        if (x >= sliderLeft && x <= sliderRight) {
            draggingId = row.id
            applySlider(row.id, x)
            return true
        }
        val btnX = sliderRight + 6
        if (x >= btnX && x <= btnX + REMOVE_WIDTH) {
            if (row.configured) SoundBlocker.removeRule(row.id) else SoundBlocker.setSoundVolume(row.id, 0)
            refresh()
            return true
        }
        return false
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        val id = draggingId ?: return super.mouseDragged(event, dx, dy)
        applySlider(id, event.x())
        return true
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        draggingId = null
        return super.mouseReleased(event)
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, horizontal: Double, vertical: Double): Boolean {
        val maxScroll = (rows.size - visibleRows).coerceAtLeast(0)
        scroll = (scroll - vertical * 2.0).coerceIn(0.0, maxScroll.toDouble())
        return true
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        if (event.key == InputConstants.KEY_ESCAPE) {
            onClose()
            return true
        }
        if ((event.key == InputConstants.KEY_RETURN || event.key == InputConstants.KEY_NUMPADENTER) && search.isFocused) {
            val typed = search.value.trim()
            val normalized = SoundBlockerLogic.normalizeId(typed)
            val key = if (typed.endsWith('*')) "$normalized*" else normalized
            if (normalized.isNotEmpty() && rows.none { it.id == key }) {
                SoundBlocker.setSoundVolume(typed, 0)
                search.value = ""
                refresh()
                return true
            }
        }
        return super.keyPressed(event)
    }

    override fun onClose() {
        minecraft.gui.setScreen(parent)
    }

    private fun rowAt(mouseY: Double): Row? {
        if (mouseY < listTop || mouseY >= statusY) return null
        val index = scroll.toInt() + ((mouseY - listTop) / ROW_HEIGHT).toInt()
        return rows.getOrNull(index)
    }

    private fun applySlider(id: String, mouseX: Double) {
        val ratio = ((mouseX - sliderLeft) / (sliderRight - sliderLeft).coerceAtLeast(1)).coerceIn(0.0, 1.0)
        val percent = (ratio * 20.0).roundToInt() * 5
        SoundBlocker.setSoundVolume(id, percent)
        refresh()
    }

    private companion object {
        const val MARGIN = 14
        const val INPUT_HEIGHT = 18
        const val ROW_HEIGHT = 22
        const val SLIDER_WIDTH = 110
        const val REMOVE_WIDTH = 18
        const val ROW_BG = 0x5514181F
        const val ROW_HOVER = 0x88202834.toInt()
        const val TRACK_BG = 0x99283140.toInt()
        const val ACTIVE_BAR = 0xFF72DDB3.toInt()
        const val MUTED_BAR = 0xFFE86A6A.toInt()
        const val BTN_BG = 0x992D3645.toInt()
        const val TEXT = 0xFFFFFFFF.toInt()
        const val MUTED = 0xFFA5AEBC.toInt()
    }
}
