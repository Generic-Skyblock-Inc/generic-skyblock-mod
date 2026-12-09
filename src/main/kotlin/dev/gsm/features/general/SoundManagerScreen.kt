package dev.gsm.features.general

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.ui.screen.GsmSkijaScreen
import dev.gsm.ui.screen.MenuCards
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiHint
import dev.gsm.ui.skija.UiIcon
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiScroll
import dev.gsm.ui.skija.UiTextInput
import dev.gsm.ui.skija.UiTheme
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.core.registries.BuiltInRegistries
import kotlin.math.roundToInt

internal enum class SoundListTab(val label: String) { ALL("All"), RECENT("Recent"), CHANGED("Changed") }

internal sealed interface SoundListEntry

internal data class SoundGroup(val label: String, val count: Int) : SoundListEntry

internal data class SoundRow(val id: String, val volumePercent: Int, val configured: Boolean) : SoundListEntry {
    val prefix: Boolean get() = id.endsWith('*')
    val label: String get() = id.removePrefix("minecraft:")
    val labelInGroup: String get() = if (id.startsWith("minecraft:") && '.' in label) label.substringAfter('.') else label
}

internal object SoundListLogic {
    private val whitespace = Regex("""\s+""")

    fun rows(
        tab: SoundListTab,
        query: String,
        rules: List<SoundBlockerLogic.Rule>,
        recent: List<String>,
        registered: List<String>,
    ): List<SoundRow> {
        val exact = rules.filterNot { it.prefix }.associate { it.id to it.volumePercent }
        fun row(id: String) = SoundRow(
            id,
            SoundBlockerLogic.volumePercent(id, rules) ?: SoundBlockerLogic.UNCHANGED_VOLUME_PERCENT,
            id in exact,
        )
        val rows = when (tab) {
            SoundListTab.ALL -> registered.map(::row)
            SoundListTab.RECENT -> recent.map(::row)
            SoundListTab.CHANGED -> rules.map { SoundRow(if (it.prefix) "${it.id}*" else it.id, it.volumePercent, true) }
        }
        val tokens = query.trim().lowercase().split(whitespace).filter(String::isNotEmpty)
        return if (tokens.isEmpty()) rows else rows.filter { row -> tokens.all { it in row.id } }
    }

    fun grouped(rows: List<SoundRow>): List<SoundListEntry> {
        val counts = rows.groupingBy { groupLabel(it.id) }.eachCount()
        return buildList {
            var current: String? = null
            for (row in rows) {
                val group = groupLabel(row.id)
                if (group != current) {
                    add(SoundGroup(group, counts.getValue(group)))
                    current = group
                }
                add(row)
            }
        }
    }

    fun groupLabel(id: String): String {
        val namespace = id.substringBefore(':')
        val key = if (namespace == "minecraft") id.substringAfter(':').substringBefore('.') else namespace
        if (key == "ui") return "UI"
        return key.split('_').joinToString(" ") { word -> word.replaceFirstChar(Char::uppercaseChar) }
    }

    fun looksLikeId(typed: String): Boolean {
        val trimmed = typed.trim()
        if (trimmed.isEmpty() || trimmed.any(Char::isWhitespace)) return false
        if (SoundBlockerLogic.normalizeId(trimmed).substringAfter(':').isEmpty()) return false
        return trimmed.endsWith('*') || ':' in trimmed || '.' in trimmed
    }

    fun sliderPercent(ratio: Double): Int =
        (ratio.coerceIn(0.0, 1.0) * SoundBlockerLogic.MAX_VOLUME_PERCENT / SLIDER_STEP).roundToInt() * SLIDER_STEP

    private const val SLIDER_STEP = 5
}

internal class SoundManagerScreen(parent: Screen?) : GsmSkijaScreen("Sound Manager", parent) {
    private enum class RowPart { LINE, SLIDER, PLAY, MUTE, RESET }

    private sealed interface Target
    private data class TabTarget(val tab: SoundListTab) : Target
    private data class RowTarget(val part: RowPart, val row: SoundRow) : Target
    private data object SearchTarget : Target
    private data class Hit(val bounds: UiRect, val target: Target)
    private data class RowBoxes(val slider: UiRect, val value: UiRect, val play: UiRect, val mute: UiRect, val reset: UiRect)

    private val registered: List<String> = BuiltInRegistries.SOUND_EVENT.keySet().map { it.toString() }.sorted()
    private val search = UiTextInput().apply { active = true }
    private val scroll = UiScroll()
    private val pinnedHits = mutableListOf<Hit>()
    private val listHits = mutableListOf<Hit>()
    private var tab = SoundListTab.ALL
    private var entries: List<SoundListEntry> = emptyList()
    private var shownQuery = ""
    private var seenRecentVersion = -1L
    private var draggingId: String? = null
    private var sliderTrack = UiRect(0f, 0f, 0f, 0f)
    private var closeBox = sliderTrack
    private var searchBox = sliderTrack
    private var viewport = sliderTrack
    private var changed = false

    init {
        refresh()
    }

    override val settingDragActive get() = draggingId != null

    override fun uiScale() = framedMenuScale()

    private fun refresh() {
        seenRecentVersion = SoundBlocker.recentVersion
        shownQuery = search.value
        val rows = SoundListLogic.rows(tab, search.value, SoundBlocker.currentRules(), SoundBlocker.recentSounds(), registered)
        entries = if (tab == SoundListTab.ALL) SoundListLogic.grouped(rows) else rows
    }

    internal override fun draw(draw: UiDraw, seconds: Float) {
        val recentMoved = tab == SoundListTab.RECENT && seenRecentVersion != SoundBlocker.recentVersion && draggingId == null
        if (recentMoved || shownQuery != search.value) refresh()

        val screen = UiRect(0f, 0f, uiWidth, uiHeight)
        val frame = MenuCards.frame(screen)
        val header = frame.copy(h = HEADER_HEIGHT)
        val body = UiRect(frame.x, header.bottom, frame.w, (frame.bottom - header.bottom).coerceAtLeast(0f))

        draw.shadow(frame, UiTheme.frameRadius)
        draw.outlined(frame, UiTheme.panel, UiTheme.outline, UiTheme.frameRadius)
        draw.divider(frame.x, frame.right, header.bottom)
        draw.border(frame, UiTheme.outline, UiTheme.frameRadius)

        pinnedHits.clear()
        listHits.clear()
        drawHeader(draw, header)
        draw.clipped(body) { drawBody(draw, body, seconds) }
    }

    private fun drawHeader(draw: UiDraw, header: UiRect) {
        val left = header.x + PAD
        closeBox = MenuCards.closeBox(header)
        draw.close(closeBox)
        val count = SoundBlocker.currentRules().size
        val summary = if (count == 0) "" else "$count changed"
        MenuCards.title(draw, "Sound Manager", summary, left, header.cy, closeBox.x - 10f)
    }

    private fun drawBody(draw: UiDraw, body: UiRect, seconds: Float) {
        val left = body.x + PAD
        val right = body.right - maxOf(PAD, UiScroll.CONTENT_GUTTER)
        val width = (right - left).coerceAtLeast(0f)

        val bar = UiRect(left, body.y + TOP_PAD, width, UiTheme.controlHeight)
        val tabs = UiRect(bar.x, bar.y, TAB_WIDTH * SoundListTab.entries.size + TAB_INSET * 2, bar.h)
        drawTabs(draw, tabs)
        val searchWidth = minOf(SEARCH_WIDTH, (bar.right - tabs.right - GAP * 2).coerceAtLeast(0f))
        searchBox = UiRect(bar.right - searchWidth, bar.y, searchWidth, bar.h)
        search.draw(draw, searchBox, "search sounds", icon = true)
        pinnedHits += Hit(searchBox, SearchTarget)

        val listTop = bar.bottom + LIST_GAP
        val hintsY = body.bottom - FOOTER_HEIGHT / 2
        viewport = UiRect(body.x, listTop, body.w, (body.bottom - FOOTER_HEIGHT - listTop).coerceAtLeast(0f))
        val origin = listTop - scroll.layout(viewport, entries.size * ROW_STEP, seconds, trackInset = 4f)

        draw.clipped(viewport) {
            val first = ((listTop - origin) / ROW_STEP).toInt().coerceAtLeast(0)
            var index = first
            while (index < entries.size) {
                val y = origin + index * ROW_STEP
                if (y >= viewport.bottom) break
                when (val entry = entries[index]) {
                    is SoundGroup -> drawGroup(draw, entry, left, y, width)
                    is SoundRow -> drawRow(draw, entry, left, y, width)
                }
                index++
            }
        }
        scroll.draw(draw)
        if (entries.isEmpty()) draw.centered(emptyText(), viewport, UiTheme.muted)
        draw.hints(HINTS, body.cx, hintsY, width)
    }

    private fun drawTabs(draw: UiDraw, box: UiRect) {
        draw.outlined(box, UiTheme.input, UiTheme.outline)
        for ((index, entry) in SoundListTab.entries.withIndex()) {
            val segment = UiRect(box.x + TAB_INSET + index * TAB_WIDTH, box.y + TAB_INSET, TAB_WIDTH, box.h - TAB_INSET * 2)
            val selected = entry == tab
            if (selected) draw.fill(segment, UiTheme.selected, UiTheme.markRadius)
            else if (draw.hovered(segment)) draw.fill(segment, UiTheme.hover, UiTheme.markRadius)
            draw.centered(entry.label, segment, if (selected) UiTheme.text else UiTheme.secondary, UiTheme.smallSize, strong = selected)
            pinnedHits += Hit(segment, TabTarget(entry))
        }
    }

    private fun drawGroup(draw: UiDraw, group: SoundGroup, left: Float, y: Float, width: Float) {
        val cy = y + ROW_STEP - GROUP_LABEL_FROM_BOTTOM
        draw.text(group.label, left + LABEL_INSET, cy, UiTheme.secondary, UiTheme.smallSize, width / 2, strong = true)
        draw.textRight(group.count.toString(), left + width - LABEL_INSET, cy, UiTheme.muted, LABEL_SIZE, mono = true)
        draw.divider(left, left + width, y + ROW_STEP - 2f)
    }

    private fun drawRow(draw: UiDraw, row: SoundRow, left: Float, y: Float, width: Float) {
        val line = UiRect(left, y, width, ROW_HEIGHT)
        val boxes = rowBoxes(line)
        val muted = row.volumePercent == 0
        val dragging = draggingId == row.id
        val focused = dragging || (draggingId == null && draw.hovered(line))
        if (focused) draw.fill(line, UiTheme.raised, UiTheme.controlRadius)
        listHit(line, RowTarget(RowPart.LINE, row))

        val label = if (tab == SoundListTab.ALL) row.labelInGroup else row.label
        val labelColor = if (muted) UiTheme.muted else if (row.configured) UiTheme.text else UiTheme.secondary
        draw.text(label, line.x + LABEL_INSET, line.cy, labelColor, UiTheme.smallSize, boxes.slider.x - GAP - line.x - LABEL_INSET, mono = true)

        sliderTrack = draw.sliderTrack(boxes.slider)
        val unchangedX = sliderTrack.x + sliderTrack.w * SoundBlockerLogic.UNCHANGED_VOLUME_PERCENT / SoundBlockerLogic.MAX_VOLUME_PERCENT
        draw.fill(UiRect(unchangedX - 0.5f, sliderTrack.bottom + 3f, 1f, 3f), UiTheme.edge)
        draw.slider(boxes.slider, row.volumePercent / SoundBlockerLogic.MAX_VOLUME_PERCENT.toFloat(), active = dragging)
        listHit(boxes.slider, RowTarget(RowPart.SLIDER, row))

        val valueColor = if (muted) UiTheme.error else if (row.configured) UiTheme.text else UiTheme.muted
        draw.textRight(if (muted) "Muted" else "${row.volumePercent}%", boxes.value.right, line.cy, valueColor, LABEL_SIZE, mono = !muted)

        if (focused && !row.prefix) {
            draw.button(boxes.play, "Play")
            listHit(boxes.play, RowTarget(RowPart.PLAY, row))
        }
        if (focused || muted) {
            draw.button(boxes.mute, if (muted) "Unmute" else "Mute", active = muted)
            listHit(boxes.mute, RowTarget(RowPart.MUTE, row))
        }
        if (row.configured) {
            val over = draw.hovered(boxes.reset)
            if (over) draw.fill(boxes.reset, UiTheme.hover, UiTheme.controlRadius)
            draw.icon(UiIcon.RESET, boxes.reset.cx, boxes.reset.cy, if (over) UiTheme.text else UiTheme.secondary, RESET_ICON_SIZE)
            listHit(boxes.reset, RowTarget(RowPart.RESET, row))
        }
    }

    private fun rowBoxes(line: UiRect): RowBoxes {
        val controlY = line.y + (line.h - BUTTON_HEIGHT) / 2
        val reset = UiRect(line.right - RESET_SIZE - 3f, controlY, RESET_SIZE, BUTTON_HEIGHT)
        val mute = UiRect(reset.x - GAP - MUTE_WIDTH, controlY, MUTE_WIDTH, BUTTON_HEIGHT)
        val play = UiRect(mute.x - GAP - PLAY_WIDTH, controlY, PLAY_WIDTH, BUTTON_HEIGHT)
        val value = UiRect(play.x - VALUE_GAP - VALUE_WIDTH, line.y, VALUE_WIDTH, line.h)
        val sliderWidth = (line.w * SLIDER_SHARE).coerceIn(MIN_SLIDER_WIDTH, MAX_SLIDER_WIDTH)
        val slider = UiRect(value.x - sliderWidth, line.y, sliderWidth, line.h)
        return RowBoxes(slider, value, play, mute, reset)
    }

    private fun listHit(box: UiRect, target: Target) {
        if (viewport.intersects(box)) listHits += Hit(box, target)
    }

    private fun emptyText(): String = when {
        search.value.isNotBlank() -> "no sounds match \"${search.value.trim()}\""
        tab == SoundListTab.RECENT -> "no sounds played yet"
        tab == SoundListTab.CHANGED -> "no sounds changed yet"
        else -> "no sounds"
    }

    private fun select(next: SoundListTab) {
        if (tab == next) return
        tab = next
        scroll.reset()
        refresh()
    }

    private fun setVolume(id: String, percent: Int) {
        SoundBlocker.setSoundVolume(id, percent)
        changed = true
        refresh()
    }

    private fun reset(row: SoundRow) {
        if (!row.configured) return
        SoundBlocker.removeRule(row.id)
        changed = true
        refresh()
    }

    private fun drag(x: Float) {
        val id = draggingId ?: return
        if (sliderTrack.w <= 0f) return
        setVolume(id, SoundListLogic.sliderPercent(((x - sliderTrack.x) / sliderTrack.w).toDouble()))
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        val primary = event.button() == InputConstants.MOUSE_BUTTON_LEFT
        if (!primary && event.button() != InputConstants.MOUSE_BUTTON_RIGHT) return false
        val x = toUi(event.x())
        val y = toUi(event.y())
        if (primary && closeBox.contains(x, y)) {
            onClose()
            return true
        }
        if (primary && scroll.click(x, y)) return true
        val hit = pinnedHits.lastOrNull { it.bounds.contains(x, y) }
            ?: (if (viewport.contains(x, y)) listHits.lastOrNull { it.bounds.contains(x, y) } else null)
            ?: return false
        when (val target = hit.target) {
            SearchTarget -> if (primary) search.focus(x, UiTextInput.content(searchBox, icon = true))
            is TabTarget -> if (primary) select(target.tab)
            is RowTarget -> if (primary) activate(target, x) else reset(target.row)
        }
        return true
    }

    private fun activate(target: RowTarget, x: Float) {
        val row = target.row
        when (target.part) {
            RowPart.LINE -> Unit
            RowPart.SLIDER -> {
                draggingId = row.id
                drag(x)
            }
            RowPart.PLAY -> SoundBlocker.preview(row.id)
            RowPart.MUTE -> {
                SoundBlocker.toggleMute(row.id)
                changed = true
                refresh()
            }
            RowPart.RESET -> reset(row)
        }
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        if (draggingId != null) {
            drag(toUi(event.x()))
            return true
        }
        return scroll.drag(toUi(event.y()))
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        val dragged = draggingId != null
        draggingId = null
        return scroll.release() || dragged
    }

    override fun mouseScrolled(x: Double, y: Double, scrollX: Double, scrollY: Double): Boolean =
        scroll.wheel(toUi(x), toUi(y), scrollY)

    override fun keyPressed(event: KeyEvent): Boolean {
        if (event.isEscape) {
            onClose()
            return true
        }
        if (event.key() == InputConstants.KEY_TAB) {
            val step = if (event.hasShiftDown()) -1 else 1
            select(SoundListTab.entries[(tab.ordinal + step).mod(SoundListTab.entries.size)])
            return true
        }
        if (event.isConfirmation) {
            addTypedRule()
            return true
        }
        if (search.key(event)) {
            if (shownQuery != search.value) scroll.reset()
            return true
        }
        return super.keyPressed(event)
    }

    override fun charTyped(event: CharacterEvent): Boolean {
        if (!search.type(event)) return false
        scroll.reset()
        return true
    }

    private fun addTypedRule() {
        val typed = search.value.trim()
        if (!SoundListLogic.looksLikeId(typed)) return
        val normalized = SoundBlockerLogic.normalizeId(typed)
        val key = if (typed.endsWith('*')) "$normalized*" else normalized
        if (SoundBlocker.currentRules().any { (if (it.prefix) "${it.id}*" else it.id) == key }) return
        search.replace("")
        tab = SoundListTab.CHANGED
        scroll.reset()
        setVolume(typed, 0)
    }

    override fun removed() {
        draggingId = null
        scroll.release()
        if (changed) {
            saveConfig()
            changed = false
        }
        super.removed()
    }

    private companion object {
        val HINTS = listOf(
            UiHint("drag", "set volume"),
            UiHint("right click", "reset"),
            UiHint("tab", "switch list"),
            UiHint("enter", "add typed id or prefix*"),
        )

        const val HEADER_HEIGHT = 48f
        const val PAD = 18f
        const val TOP_PAD = 12f
        const val GAP = 6f
        const val LIST_GAP = 8f
        const val FOOTER_HEIGHT = 40f
        const val TAB_WIDTH = 78f
        const val TAB_INSET = 3f
        const val SEARCH_WIDTH = 260f
        const val ROW_HEIGHT = 30f
        const val ROW_STEP = 32f
        const val GROUP_LABEL_FROM_BOTTOM = 12f
        const val LABEL_INSET = 8f
        const val LABEL_SIZE = 11f
        const val BUTTON_HEIGHT = 22f
        const val PLAY_WIDTH = 46f
        const val MUTE_WIDTH = 62f
        const val RESET_SIZE = 22f
        const val RESET_ICON_SIZE = 13f
        const val VALUE_WIDTH = 44f
        const val VALUE_GAP = 12f
        const val SLIDER_SHARE = 0.28f
        const val MIN_SLIDER_WIDTH = 110f
        const val MAX_SLIDER_WIDTH = 240f
    }
}
