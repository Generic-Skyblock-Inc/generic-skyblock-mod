package dev.gsm.features.render

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.ui.screen.GsmSkijaScreen
import dev.gsm.ui.screen.MenuCards
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiHint
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiScroll
import dev.gsm.ui.skija.UiTextInput
import dev.gsm.ui.skija.UiTheme
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.core.registries.BuiltInRegistries

internal class ParticlePickerScreen(
    parent: Screen?,
    registered: Collection<String> = BuiltInRegistries.PARTICLE_TYPE.keySet().map { it.toShortString() },
    private val load: () -> HiddenParticles = { NoRender.hiddenParticles },
    private val apply: (HiddenParticles) -> Unit = { NoRender.hiddenParticles = it },
) : GsmSkijaScreen("Particles", parent) {
    private class Hit(val box: UiRect, val run: (Float) -> Unit)

    private val rows = NoRenderParticles.rows(registered)
    private val search = UiTextInput()
    private val scroll = UiScroll()
    private val pinnedHits = mutableListOf<Hit>()
    private val listHits = mutableListOf<Hit>()
    private var viewport = UiRect(0f, 0f, 0f, 0f)
    private var changed = false

    override fun uiScale() = framedMenuScale()

    override fun init() {
        super.init()
        search.active = true
    }

    private fun shownRows(): List<ParticleRow> = NoRenderParticles.search(rows, search.value)

    internal override fun draw(draw: UiDraw, seconds: Float) = draw(draw, seconds, UiRect(0f, 0f, uiWidth, uiHeight))

    internal fun draw(draw: UiDraw, seconds: Float, screen: UiRect) {
        val frame = MenuCards.frame(screen)
        val header = frame.copy(h = HEADER_HEIGHT)
        val body = UiRect(frame.x, header.bottom, frame.w, (frame.bottom - header.bottom).coerceAtLeast(0f))
        val hidden = load().ids

        draw.shadow(frame, UiTheme.frameRadius)
        draw.outlined(frame, UiTheme.panel, UiTheme.outline, UiTheme.frameRadius)
        draw.divider(frame.x, frame.right, header.bottom)
        draw.border(frame, UiTheme.outline, UiTheme.frameRadius)

        pinnedHits.clear()
        listHits.clear()
        val closeBox = MenuCards.closeBox(header)
        draw.close(closeBox)
        pinnedHits += Hit(closeBox) { onClose() }
        val count = rows.count { it.id in hidden }
        MenuCards.title(draw, "Particles", if (count == 0) "" else "$count hidden", header.x + PAD, header.cy, closeBox.x - 10f)
        draw.clipped(body) { drawBody(draw, body, hidden, seconds) }
    }

    private fun drawBody(draw: UiDraw, body: UiRect, hidden: Set<String>, seconds: Float) {
        val left = body.x + PAD
        val width = (body.right - maxOf(PAD, UiScroll.CONTENT_GUTTER) - left).coerceAtLeast(0f)
        val shown = shownRows()

        val all = UiRect(left, body.y + TOP_PAD, BUTTON_WIDTH, UiTheme.controlHeight)
        val none = all.copy(x = all.right + GAP)
        draw.button(all, "All")
        draw.button(none, "None")
        pinnedHits += Hit(all) { set(shownRows(), hide = true) }
        pinnedHits += Hit(none) { set(shownRows(), hide = false) }
        val searchWidth = minOf(SEARCH_WIDTH, (left + width - none.right - GAP * 2).coerceAtLeast(0f))
        val searchBox = UiRect(left + width - searchWidth, all.y, searchWidth, all.h)
        search.draw(draw, searchBox, "search particles", icon = true)
        pinnedHits += Hit(searchBox) { x -> search.focus(x, UiTextInput.content(searchBox, icon = true)) }

        val top = all.bottom + LIST_GAP
        viewport = UiRect(body.x, top, body.w, (body.bottom - FOOTER_HEIGHT - top).coerceAtLeast(0f))
        val columns = (width / MIN_COLUMN_WIDTH).toInt().coerceIn(1, MAX_COLUMNS)
        val columnWidth = (width - GAP * (columns - 1)) / columns
        val lines = (shown.size + columns - 1) / columns
        val origin = top - scroll.layout(viewport, lines * ROW_HEIGHT, seconds, trackInset = 4f)
        draw.clipped(viewport) {
            shown.forEachIndexed { index, row ->
                val box = UiRect(left + index % columns * (columnWidth + GAP), origin + index / columns * ROW_HEIGHT, columnWidth, ROW_HEIGHT)
                if (viewport.intersects(box)) drawRow(draw, row, box, row.id in hidden)
            }
        }
        scroll.draw(draw)
        if (shown.isEmpty()) draw.centered("no particles match \"${search.value.trim()}\"", viewport, UiTheme.muted)
        draw.hints(HINTS, body.cx, body.bottom - FOOTER_HEIGHT / 2, width)
    }

    private fun drawRow(draw: UiDraw, row: ParticleRow, box: UiRect, hidden: Boolean) {
        draw.rowHover(box)
        draw.checkbox(UiRect(box.x + 6f, box.cy - 7f, 14f, 14f), hidden)
        draw.text(row.label, box.x + 28f, box.cy, if (hidden) UiTheme.text else UiTheme.secondary, UiTheme.smallSize, box.w - 34f)
        listHits += Hit(box) { set(listOf(row), !hidden) }
    }

    private fun set(particles: List<ParticleRow>, hide: Boolean) {
        val ids = particles.map(ParticleRow::id).toSet()
        val before = load()
        val next = if (hide) before.hide(ids) else if (particles.size == rows.size) HiddenParticles.NONE else before.show(ids)
        if (next == before) return
        apply(next)
        changed = true
    }

    internal fun click(x: Float, y: Float): Boolean {
        if (scroll.click(x, y)) return true
        val hit = pinnedHits.lastOrNull { it.box.contains(x, y) }
            ?: (if (viewport.contains(x, y)) listHits.lastOrNull { it.box.contains(x, y) } else null)
            ?: return false
        hit.run(x)
        return true
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean =
        event.button() == InputConstants.MOUSE_BUTTON_LEFT && click(toUi(event.x()), toUi(event.y()))

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean =
        event.button() == InputConstants.MOUSE_BUTTON_LEFT && scroll.drag(toUi(event.y()))

    override fun mouseReleased(event: MouseButtonEvent): Boolean =
        event.button() == InputConstants.MOUSE_BUTTON_LEFT && scroll.release()

    override fun mouseScrolled(x: Double, y: Double, scrollX: Double, scrollY: Double): Boolean =
        scroll.wheel(toUi(x), toUi(y), scrollY)

    override fun keyPressed(event: KeyEvent): Boolean {
        if (event.isEscape) {
            onClose()
            return true
        }
        val before = search.value
        if (search.key(event)) {
            if (before != search.value) scroll.reset()
            return true
        }
        return super.keyPressed(event)
    }

    override fun charTyped(event: CharacterEvent): Boolean {
        if (!search.type(event)) return false
        scroll.reset()
        return true
    }

    override fun removed() {
        scroll.release()
        if (changed) {
            saveConfig()
            changed = false
        }
        super.removed()
    }

    private companion object {
        val HINTS = listOf(UiHint("click", "hide or show"), UiHint("type", "search"), UiHint("esc", "close"))

        const val HEADER_HEIGHT = 48f
        const val PAD = 18f
        const val TOP_PAD = 12f
        const val GAP = 6f
        const val LIST_GAP = 8f
        const val FOOTER_HEIGHT = 40f
        const val BUTTON_WIDTH = 64f
        const val SEARCH_WIDTH = 260f
        const val ROW_HEIGHT = 28f
        const val MIN_COLUMN_WIDTH = 230f
        const val MAX_COLUMNS = 3
    }
}
