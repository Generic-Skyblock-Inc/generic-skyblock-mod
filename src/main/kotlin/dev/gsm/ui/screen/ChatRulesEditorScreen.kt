package dev.gsm.ui.screen

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.features.chat.ChatRule
import dev.gsm.features.chat.ChatRuleCodec
import dev.gsm.features.chat.ChatRules
import dev.gsm.features.chat.ChatRulesLogic
import dev.gsm.features.chat.RuleAction
import dev.gsm.features.chat.RuleMatch
import dev.gsm.ui.skija.Direction
import dev.gsm.ui.skija.SkijaFonts
import dev.gsm.ui.skija.UiAnim
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiIcon
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiScroll
import dev.gsm.ui.skija.UiTextInput
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.LegacyText
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent

internal class ChatRulesEditorScreen(
    parent: Screen?,
    load: () -> List<ChatRule> = { ChatRules.rules },
    private val write: (List<ChatRule>) -> Boolean = {
        ChatRules.rules = it
        saveConfig()
    },
) : GsmSkijaScreen("Chat Rules", parent) {
    private enum class Field { MATCH, TEXT, SAMPLE }
    private class Hit(val box: UiRect, val run: (Float) -> Unit)

    private val rules = load().toMutableList()
    private var saved = rules.toList()
    private var selected = 0
    private var unsaved = false
    private var status: String? = null
    private var featureToggle: Float? = null
    private val inputs = Field.entries.associateWith { UiTextInput() }
    private var focused: Field? = null
    private var testedWith: Pair<ChatRule, String>? = null
    private var tested: ChatRulesLogic.Preview = ChatRulesLogic.Preview.NoMatch

    private val listScroll = UiScroll()
    private val ruleScroll = UiScroll()
    private val pinnedHits = mutableListOf<Hit>()
    private val listHits = mutableListOf<Hit>()
    private val ruleHits = mutableListOf<Hit>()
    private var listViewport = UiRect(0f, 0f, 0f, 0f)
    private var ruleViewport = listViewport
    private var ruleHeight = 0f

    init {
        select(0)
    }

    override fun uiScale() = framedMenuScale()

    internal override fun draw(draw: UiDraw, seconds: Float) = draw(draw, seconds, UiRect(0f, 0f, uiWidth, uiHeight))

    internal fun draw(draw: UiDraw, seconds: Float, screen: UiRect) {
        val frame = MenuCards.frame(screen)
        val header = frame.copy(h = HEADER_HEIGHT)
        val body = UiRect(frame.x, header.bottom, frame.w, (frame.bottom - header.bottom).coerceAtLeast(0f))
        val listWidth = (body.w * LIST_SHARE).coerceIn(minOf(MIN_LIST_WIDTH, body.w * 0.45f), MAX_LIST_WIDTH)
        val list = body.copy(w = listWidth)
        val pane = UiRect(list.right, body.y, (body.right - list.right).coerceAtLeast(0f), body.h)

        draw.shadow(frame, UiTheme.frameRadius)
        draw.outlined(frame, UiTheme.panel, UiTheme.outline, UiTheme.frameRadius)
        draw.divider(frame.x, frame.right, header.bottom)
        draw.rule(list.right, body.y, body.bottom)
        draw.border(frame, UiTheme.outline, UiTheme.frameRadius)

        pinnedHits.clear()
        listHits.clear()
        ruleHits.clear()
        drawHeader(draw, header, seconds)
        draw.clipped(list) { drawList(draw, list, seconds) }
        draw.clipped(pane) { drawRule(draw, pane, seconds) }
    }

    private fun drawHeader(draw: UiDraw, header: UiRect, seconds: Float) {
        val left = header.x + PAD
        val closeBox = MenuCards.closeBox(header)
        draw.close(closeBox)
        pinnedHits += Hit(closeBox) { onClose() }

        val toggle = UiRect(
            closeBox.x - 14f - UiTheme.toggleWidth, header.cy - UiTheme.toggleHeight / 2f, UiTheme.toggleWidth, UiTheme.toggleHeight,
        )
        val toggleHit = UiRect(toggle.x - 56f, header.y + 8f, toggle.w + 60f, header.h - 16f)
        draw.rowHover(toggleHit)
        draw.text("Enabled", toggleHit.x + 6f, header.cy, UiTheme.secondary, UiTheme.smallSize)
        val target = if (ChatRules.enabled) 1f else 0f
        val position = UiAnim.approach(featureToggle ?: target, target, seconds)
        featureToggle = position
        draw.toggle(toggle, position)
        pinnedHits += Hit(toggleHit) {
            ChatRules.enabled = !ChatRules.enabled
            saveConfig()
        }

        val titleWidth = (toggleHit.x - 12f - left).coerceAtLeast(0f)
        draw.title("Chat Rules", left, header.cy, titleWidth)
        status?.let { draw.text(it, left, header.bottom - 7f, UiTheme.error, UiTheme.smallSize, titleWidth) }
    }

    private fun drawList(draw: UiDraw, pane: UiRect, seconds: Float) {
        val left = pane.x + PAD
        val width = (pane.right - maxOf(10f, UiScroll.CONTENT_GUTTER) - left).coerceAtLeast(0f)
        val add = UiRect(left + width - ADD_WIDTH, pane.y + 10f, ADD_WIDTH, 26f)
        draw.text("Rules", left + 2f, add.cy, UiTheme.secondary, UiTheme.smallSize, (add.x - left - 6f).coerceAtLeast(0f), strong = true)
        draw.button(add, "+ New")
        pinnedHits += Hit(add) { insert(ChatRule(), rules.size) }

        val top = add.bottom + 8f
        listViewport = UiRect(pane.x, top, pane.w, (pane.bottom - 8f - top).coerceAtLeast(0f))
        val origin = top - listScroll.layout(listViewport, rules.size * (ROW_HEIGHT + ROW_GAP), seconds, trackInset = 4f)
        draw.clipped(listViewport) {
            if (rules.isEmpty()) draw.text("no rules yet", left + 2f, top + 12f, UiTheme.muted, UiTheme.smallSize, width)
            for (index in rules.indices) {
                val row = UiRect(left, origin + index * (ROW_HEIGHT + ROW_GAP), width, ROW_HEIGHT)
                if (listViewport.intersects(row)) drawRow(draw, index, row)
            }
        }
        listScroll.draw(draw)
    }

    private fun drawRow(draw: UiDraw, index: Int, row: UiRect) {
        val rule = rules[index]
        val current = index == selected
        draw.outlined(
            row, if (current) UiTheme.selected else if (draw.hovered(row)) UiTheme.hover else UiTheme.raised,
            if (current) UiTheme.accent else UiTheme.divider, UiTheme.cardRadius,
        )
        listHit(row) { select(index) }

        val check = UiRect(row.x + 10f, row.cy - 7f, 14f, 14f)
        draw.checkbox(check, rule.enabled)
        listHit(UiRect(row.x, row.y, check.right + 6f - row.x, row.h)) { replace(index, rule.copy(enabled = !rule.enabled)) }

        val delete = UiRect(row.right - 6f - ROW_BUTTON, row.cy - ROW_BUTTON / 2f, ROW_BUTTON, ROW_BUTTON)
        val down = delete.copy(x = delete.x - 1f - ROW_BUTTON)
        val up = down.copy(x = down.x - 1f - ROW_BUTTON)
        for (box in listOf(up, down, delete)) if (draw.hovered(box)) draw.fill(box, UiTheme.pressed, UiTheme.markRadius)
        val canMoveUp = index > 0
        val canMoveDown = index < rules.lastIndex
        draw.chevron(up.cx, up.cy, Direction.UP, if (canMoveUp) UiTheme.secondary else UiTheme.outline)
        draw.chevron(down.cx, down.cy, Direction.DOWN, if (canMoveDown) UiTheme.secondary else UiTheme.outline)
        draw.icon(UiIcon.CLOSE, delete.cx, delete.cy, if (draw.hovered(delete)) UiTheme.error else UiTheme.muted, 10f)
        listHit(up) { if (canMoveUp) move(index, index - 1) }
        listHit(down) { if (canMoveDown) move(index, index + 1) }
        listHit(delete) { delete(index) }

        val textX = check.right + 10f
        val textWidth = (up.x - 4f - textX).coerceAtLeast(0f)
        val named = rule.match.isNotBlank()
        val titleColor = if (!rule.enabled || !named) UiTheme.muted else UiTheme.text
        draw.text(if (named) rule.match else "empty rule", textX, row.y + 15f, titleColor, UiTheme.bodySize, textWidth, strong = current)
        draw.text("${rule.mode.label}, ${rule.action.label}", textX, row.y + 31f, UiTheme.muted, LABEL_SIZE, textWidth)
    }

    private fun drawRule(draw: UiDraw, pane: UiRect, seconds: Float) {
        val left = pane.x + PAD
        val width = (pane.right - maxOf(PAD, UiScroll.CONTENT_GUTTER) - left).coerceAtLeast(0f)
        ruleViewport = pane
        val rule = rules.getOrNull(selected) ?: return
        val origin = pane.y + 12f - ruleScroll.layout(pane, ruleHeight, seconds, trackInset = 4f)
        var y = origin

        val duplicate = UiRect(left + width - DUPLICATE_WIDTH, y - 3f, DUPLICATE_WIDTH, 22f)
        y = section(draw, "Match", left, y, width)
        draw.button(duplicate, "Duplicate")
        ruleHit(duplicate) { insert(rule, selected + 1) }
        y = choices(draw, RuleMatch.entries.map(RuleMatch::label), rule.mode.ordinal, UiRect(left, y, width, FIELD_HEIGHT)) { picked ->
            update { it.copy(mode = RuleMatch.entries[picked]) }
        }
        val regex = rule.mode == RuleMatch.REGEX
        y = field(draw, Field.MATCH, UiRect(left, y, width, FIELD_HEIGHT), if (regex) "e.g. ^You received (.+)" else "text in the message", regex)
        val result = preview(rule)
        if (result is ChatRulesLogic.Preview.Invalid) y = note(draw, result.reason, left, y, width, UiTheme.error)
        y = checkbox(draw, UiRect(left, y, minOf(width, CHECKBOX_WIDTH), ROW_CHECK_HEIGHT), "Match Case", rule.matchCase) {
            update { it.copy(matchCase = !it.matchCase) }
        }

        y = section(draw, "Action", left, y + SECTION_GAP, width)
        y = choices(draw, RuleAction.entries.map(RuleAction::label), rule.action.ordinal, UiRect(left, y, width, FIELD_HEIGHT)) { picked ->
            update { it.copy(action = RuleAction.entries[picked]) }
        }
        if (rule.action == RuleAction.REPLACE) {
            y = field(draw, Field.TEXT, UiRect(left, y, width, FIELD_HEIGHT), "new message, blank hides it")
            y = note(draw, if (regex) "& for colors, \$1 for groups" else "& for colors", left, y, width)
        }
        if (rule.action == RuleAction.ALERT) {
            y = field(draw, Field.TEXT, UiRect(left, y, width, FIELD_HEIGHT), "title, blank shows the match text")
            y = note(draw, "& for colors", left, y, width)
            y = checkbox(draw, UiRect(left, y, minOf(width, CHECKBOX_WIDTH), ROW_CHECK_HEIGHT), "Play Sound", rule.sound) {
                update { it.copy(sound = !it.sound) }
            }
        }

        y = section(draw, "Test", left, y + SECTION_GAP, width)
        y = field(draw, Field.SAMPLE, UiRect(left, y, width, FIELD_HEIGHT), "paste a chat line")
        if (inputs.getValue(Field.SAMPLE).value.isNotEmpty()) y = drawResult(draw, result, left, y, width)
        ruleHeight = y - origin + 24f
        ruleScroll.draw(draw)
    }

    private fun drawResult(draw: UiDraw, result: ChatRulesLogic.Preview, left: Float, y: Float, width: Float): Float {
        val (label, text) = when (result) {
            ChatRulesLogic.Preview.NoMatch -> "no match" to ""
            ChatRulesLogic.Preview.TooSlow -> "this regex is too slow, it would get paused" to ""
            ChatRulesLogic.Preview.Hidden -> "hidden" to ""
            is ChatRulesLogic.Preview.Replaced -> "shows" to result.text
            is ChatRulesLogic.Preview.Alerted -> (if (result.sound) "title and sound" else "title") to result.title
            is ChatRulesLogic.Preview.Invalid -> "invalid regex" to ""
        }
        val box = UiRect(left, y, width, FIELD_HEIGHT)
        draw.outlined(box, UiTheme.frame, UiTheme.divider)
        val problem = result is ChatRulesLogic.Preview.Invalid || result == ChatRulesLogic.Preview.TooSlow
        draw.text(label, box.x + 10f, box.cy, if (problem) UiTheme.error else UiTheme.secondary, UiTheme.smallSize, box.w - 20f)
        val textX = box.x + 20f + SkijaFonts.measureWidth(label, UiTheme.smallSize)
        drawColored(draw, text, textX, box.cy, box.right - 10f)
        return box.bottom + FIELD_GAP
    }

    private fun drawColored(draw: UiDraw, text: String, left: Float, cy: Float, right: Float) {
        var x = left
        var color = UiTheme.text
        var strong = false
        text.split('§').forEachIndexed { index, part ->
            val code = part.firstOrNull()?.lowercaseChar()?.takeIf { index > 0 }
            val rgb = code?.let(LegacyText::rgb)
            when {
                rgb != null -> {
                    color = OPAQUE or rgb
                    strong = false
                }
                code == 'l' -> strong = true
                code == 'r' -> {
                    color = UiTheme.text
                    strong = false
                }
            }
            val shown = if (code == null) part else part.drop(1)
            draw.text(shown, x, cy, color, UiTheme.smallSize, (right - x).coerceAtLeast(0f), strong = strong)
            x += SkijaFonts.measureWidth(shown, UiTheme.smallSize, strong = strong)
        }
    }

    private fun section(draw: UiDraw, title: String, left: Float, y: Float, width: Float): Float {
        draw.text(title, left + 2f, y + 8f, UiTheme.text, UiTheme.bodySize, width, strong = true)
        draw.divider(left, left + width, y + 22f)
        return y + 30f
    }

    private fun note(draw: UiDraw, text: String, left: Float, y: Float, width: Float, color: Int = UiTheme.muted): Float {
        draw.text(text, left + 2f, y + 3f, color, LABEL_SIZE, width)
        return y + 16f
    }

    private fun field(draw: UiDraw, field: Field, box: UiRect, placeholder: String, mono: Boolean = false): Float {
        inputs.getValue(field).draw(draw, box, placeholder, mono = mono)
        ruleHit(box) { x ->
            if (focused != field) blur()
            focused = field
            inputs.getValue(field).focus(x, UiTextInput.content(box, mono = mono), mono = mono)
        }
        return box.bottom + FIELD_GAP
    }

    private fun checkbox(draw: UiDraw, box: UiRect, label: String, checked: Boolean, toggle: () -> Unit): Float {
        draw.rowHover(box)
        draw.checkbox(UiRect(box.x + 4f, box.cy - 7f, 14f, 14f), checked)
        draw.text(label, box.x + 24f, box.cy, if (checked) UiTheme.text else UiTheme.secondary, UiTheme.smallSize, box.w - 28f)
        ruleHit(box) { toggle() }
        return box.bottom + 4f
    }

    private fun choices(draw: UiDraw, labels: List<String>, active: Int, box: UiRect, pick: (Int) -> Unit): Float {
        draw.outlined(box, UiTheme.frame, UiTheme.outline)
        val chipWidth = (box.w - 4f) / labels.size
        labels.forEachIndexed { index, label ->
            val chip = UiRect(box.x + 2f + index * chipWidth, box.y + 2f, chipWidth, box.h - 4f)
            val on = index == active
            if (on) draw.fill(chip, UiTheme.accent, UiTheme.controlRadius - 1f)
            else if (draw.hovered(chip)) draw.fill(chip, UiTheme.hover, UiTheme.controlRadius - 1f)
            val color = if (on) UiTheme.onAccent else if (draw.hovered(chip)) UiTheme.text else UiTheme.secondary
            draw.centered(label, chip, color, UiTheme.smallSize, strong = on)
            ruleHit(chip) { pick(index) }
        }
        return box.bottom + FIELD_GAP
    }

    private fun preview(rule: ChatRule): ChatRulesLogic.Preview {
        val test = rule to inputs.getValue(Field.SAMPLE).value
        if (test != testedWith) {
            testedWith = test
            tested = ChatRulesLogic.preview(rule, test.second)
        }
        return tested
    }

    private fun listHit(box: UiRect, run: () -> Unit) {
        if (listViewport.intersects(box)) listHits += Hit(box) { run() }
    }

    private fun ruleHit(box: UiRect, run: (Float) -> Unit) {
        if (ruleViewport.intersects(box)) ruleHits += Hit(box, run)
    }

    private fun forgetRowHits() {
        listHits.clear()
        ruleHits.clear()
    }

    private fun select(index: Int) {
        blur()
        selected = index.coerceIn(0, rules.lastIndex.coerceAtLeast(0))
        val rule = rules.getOrNull(selected) ?: return
        inputs.getValue(Field.MATCH).replace(rule.match)
        inputs.getValue(Field.TEXT).replace(rule.text)
    }

    private fun insert(rule: ChatRule, at: Int) {
        if (rules.size >= ChatRuleCodec.MAX_RULES) {
            status = "${ChatRuleCodec.MAX_RULES} rules max"
            return
        }
        blur()
        forgetRowHits()
        rules.add(at, rule)
        select(at)
        persist()
        listScroll.reveal(at * (ROW_HEIGHT + ROW_GAP), (at + 1) * (ROW_HEIGHT + ROW_GAP))
        if (rule.isBlank) focus(Field.MATCH)
    }

    private fun delete(index: Int) {
        blur()
        forgetRowHits()
        rules.removeAt(index)
        select(if (index < selected) selected - 1 else selected)
        status = null
        persist()
    }

    private fun move(from: Int, to: Int) {
        blur()
        forgetRowHits()
        rules.add(to, rules.removeAt(from))
        select(if (selected == from) to else if (selected == to) from else selected)
        persist()
    }

    private fun update(change: (ChatRule) -> ChatRule) {
        blur()
        replace(selected, change(rules[selected]))
    }

    private fun replace(index: Int, rule: ChatRule) {
        rules[index] = rule
        persist()
    }

    private fun focus(field: Field) {
        blur()
        focused = field
        inputs.getValue(field).selectAll()
    }

    private fun blur() {
        val field = focused ?: return
        focused = null
        inputs.getValue(field).active = false
        persist()
    }

    private fun typed() {
        val rule = rules.getOrNull(selected) ?: return
        rules[selected] = rule.copy(match = inputs.getValue(Field.MATCH).value, text = inputs.getValue(Field.TEXT).value)
    }

    private fun persist() {
        val kept = rules.filterNot(ChatRule::isBlank)
        if (kept == saved && !unsaved) return
        saved = kept
        unsaved = !write(kept)
        status = if (unsaved) "could not save settings" else null
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return super.mouseClicked(event, doubleClick)
        return click(toUi(event.x()), toUi(event.y()))
    }

    internal fun click(x: Float, y: Float): Boolean {
        if (listScroll.click(x, y) || ruleScroll.click(x, y)) return true
        val hit = pinnedHits.lastOrNull { it.box.contains(x, y) }
            ?: listHits.takeIf { listViewport.contains(x, y) }?.lastOrNull { it.box.contains(x, y) }
            ?: ruleHits.takeIf { ruleViewport.contains(x, y) }?.lastOrNull { it.box.contains(x, y) }
        if (hit == null) blur() else hit.run(x)
        return true
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        val y = toUi(event.y())
        return listScroll.drag(y) || ruleScroll.drag(y) || super.mouseDragged(event, dx, dy)
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        listScroll.release()
        ruleScroll.release()
        return super.mouseReleased(event)
    }

    override fun mouseScrolled(x: Double, y: Double, scrollX: Double, scrollY: Double): Boolean =
        listScroll.wheel(toUi(x), toUi(y), scrollY) || ruleScroll.wheel(toUi(x), toUi(y), scrollY)

    override fun keyPressed(event: KeyEvent): Boolean {
        if (event.key() == InputConstants.KEY_TAB) {
            val shown = Field.entries.filter { it != Field.TEXT || rules.getOrNull(selected)?.action != RuleAction.HIDE }
            if (rules.isNotEmpty()) focus(nextEditorControl(shown, focused, event.hasShiftDown()))
            return true
        }
        val field = focused ?: return super.keyPressed(event)
        when {
            event.isEscape || event.isConfirmation -> blur()
            inputs.getValue(field).key(event) -> typed()
        }
        return true
    }

    override fun charTyped(event: CharacterEvent): Boolean {
        val field = focused ?: return false
        if (inputs.getValue(field).type(event)) typed()
        return true
    }

    override fun canClose(): Boolean {
        blur()
        persist()
        return true
    }

    override fun removed() {
        blur()
        super.removed()
    }

    private companion object {
        const val HEADER_HEIGHT = 48f
        const val PAD = 16f
        const val LIST_SHARE = 0.36f
        const val MIN_LIST_WIDTH = 230f
        const val MAX_LIST_WIDTH = 340f
        const val ADD_WIDTH = 62f
        const val DUPLICATE_WIDTH = 74f
        const val ROW_HEIGHT = 44f
        const val ROW_GAP = 6f
        const val ROW_BUTTON = 20f
        const val FIELD_HEIGHT = 28f
        const val FIELD_GAP = 8f
        const val ROW_CHECK_HEIGHT = 24f
        const val CHECKBOX_WIDTH = 140f
        const val SECTION_GAP = 10f
        const val LABEL_SIZE = 11f
        const val OPAQUE = 0xFF000000.toInt()
    }
}
