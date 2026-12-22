package dev.gsm.ui.screen

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.command.ShortcutRegistry
import dev.gsm.command.ShortcutRegistry.Group
import dev.gsm.features.general.AliasDraft
import dev.gsm.features.general.AliasDrafts
import dev.gsm.features.general.CommandAliases
import dev.gsm.features.general.DraftProblem
import dev.gsm.features.general.Shortcuts
import dev.gsm.ui.skija.Direction
import dev.gsm.ui.skija.SkijaFonts
import dev.gsm.ui.skija.UiAnim
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiScroll
import dev.gsm.ui.skija.UiTextInput
import dev.gsm.ui.skija.UiTheme
import io.github.humbleui.skija.PaintStrokeCap
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import org.slf4j.LoggerFactory
import java.io.IOException
import java.util.Locale
import kotlin.math.ceil

internal data class AliasSplitLayout(
    val header: UiRect,
    val leftPane: UiRect,
    val rightPane: UiRect,
)

internal fun aliasSplitLayout(frame: UiRect): AliasSplitLayout {
    val header = frame.copy(h = ALIAS_HEADER_HEIGHT)
    val body = UiRect(frame.x, header.bottom, frame.w, (frame.h - ALIAS_HEADER_HEIGHT).coerceAtLeast(0f))
    val leftWidth = (body.w * LEFT_PANE_SHARE).coerceIn(minOf(MIN_LEFT_PANE, body.w * 0.55f), MAX_LEFT_PANE)
    val leftPane = UiRect(body.x, body.y, leftWidth, body.h)
    val rightPane = UiRect(leftPane.right, body.y, (body.right - leftPane.right).coerceAtLeast(0f), body.h)
    return AliasSplitLayout(header, leftPane, rightPane)
}

internal fun filterDefaultGroups(
    groups: Map<Group, List<Pair<String, ShortcutRegistry.Shortcut>>>,
    query: String,
): List<Pair<Group, List<Pair<String, ShortcutRegistry.Shortcut>>>> {
    val needle = query.trim().lowercase(Locale.ROOT)
    if (needle.isEmpty()) return groups.entries.map { it.key to it.value }
    return groups.entries.mapNotNull { (group, entries) ->
        val matches = if (defaultGroupName(group).lowercase(Locale.ROOT).contains(needle)) {
            entries
        } else {
            entries.filter { (name, shortcut) ->
                name.contains(needle) ||
                    defaultShortLabel(shortcut).lowercase(Locale.ROOT).contains(needle) ||
                    shortcut.command.lowercase(Locale.ROOT).contains(needle)
            }
        }
        matches.takeIf { it.isNotEmpty() }?.let { group to it }
    }
}

internal fun defaultGroupName(group: Group): String = when (group) {
    Group.INSTANCE -> "Instances"
    Group.WARP -> "Warps"
    Group.PARTY -> "Party"
    Group.MENU -> "Menus"
}

internal fun defaultShortLabel(shortcut: ShortcutRegistry.Shortcut): String = when (shortcut.group) {
    Group.INSTANCE -> instanceShortLabel(shortcut.command.removePrefix("joininstance "))
    Group.WARP -> titleCaseWords(shortcut.command.removePrefix("warp ").replace('_', ' '))
    Group.PARTY -> partyShortLabels[shortcut.command] ?: titleCaseWords(shortcut.command)
    Group.MENU -> titleCaseWords(shortcut.command)
}

private val floorNames = listOf("ONE", "TWO", "THREE", "FOUR", "FIVE", "SIX", "SEVEN")
private val partyShortLabels = mapOf(
    "party transfer" to "Transfer",
    "party settings allinvite" to "Allinvite",
    "pc !dt" to "Downtime",
)

private fun instanceShortLabel(instance: String): String = when {
    instance == "CATACOMBS_ENTRANCE" -> "Entrance"
    instance.startsWith("MASTER_CATACOMBS_FLOOR_") -> "Master ${floorNames.indexOf(instance.substringAfterLast('_')) + 1}"
    instance.startsWith("CATACOMBS_FLOOR_") -> "Floor ${floorNames.indexOf(instance.substringAfterLast('_')) + 1}"
    instance.startsWith("KUUDRA_") -> "Kuudra ${titleCaseWords(instance.removePrefix("KUUDRA_").lowercase(Locale.ROOT))}"
    else -> titleCaseWords(instance.lowercase(Locale.ROOT).replace('_', ' '))
}

private fun titleCaseWords(text: String): String =
    text.split(' ').joinToString(" ") { word -> word.replaceFirstChar { it.uppercaseChar() } }

private const val ALIAS_HEADER_HEIGHT = 48f
private const val LEFT_PANE_SHARE = 0.565f
private const val MIN_LEFT_PANE = 280f
private const val MAX_LEFT_PANE = 520f

internal class AliasEditorScreen(parent: Screen?, store: ShortcutRegistry = CommandAliases.aliases) : GsmSkijaScreen("Command Aliases", parent) {
    private enum class Field { NAME, COMMAND }
    private class Inputs(val name: UiTextInput, val command: UiTextInput) {
        fun of(field: Field) = if (field == Field.NAME) name else command
    }
    private data class Focus(val draft: AliasDraft, val field: Field)
    private enum class Part { NAME, COMMAND, TOGGLE, DELETE, ALIASES, DEFAULTS, FILTER, GROUP, GROUP_TOGGLE, SHORTCUT, CLOSE }
    private data class Control(val part: Part, val draft: AliasDraft? = null, val group: Group? = null, val shortcut: String? = null)
    private var control: Control? = null
    private var revealRight = false
    private var unsavedToggle: Control? = null
    private data class Hit(val bounds: UiRect, val activate: (Float) -> Unit)

    private val drafts = AliasDrafts(store)
    private val inputs = HashMap<AliasDraft, Inputs>()
    private val filterInput = UiTextInput()
    private val leftScroll = UiScroll()
    private val rightScroll = UiScroll()
    private val pinnedHits = mutableListOf<Hit>()
    private val leftHits = mutableListOf<Hit>()
    private val rightHits = mutableListOf<Hit>()
    private val toggles = mutableMapOf<String, Float>()
    private val expandedGroups = mutableSetOf(Group.WARP)
    private var focus: Focus? = null
    private var reveal: AliasDraft? = null
    private var status: String? = null
    private var tooltip: String? = null
    private var closeBox = UiRect(0f, 0f, 0f, 0f)
    private var leftViewport = closeBox
    private var rightViewport = closeBox

    init {
        storeAction("could not read aliases") { drafts.load() }
    }

    override fun uiScale() = framedMenuScale()

    internal override fun draw(draw: UiDraw, seconds: Float) = draw(draw, seconds, UiRect(0f, 0f, uiWidth, uiHeight))

    internal fun draw(draw: UiDraw, seconds: Float, screen: UiRect) {
        keepTrailingRow()
        val frame = MenuCards.frame(screen)
        val layout = aliasSplitLayout(frame)
        val overridden = overriddenDefaults()

        draw.shadow(frame, UiTheme.frameRadius)
        draw.outlined(frame, UiTheme.panel, UiTheme.outline, UiTheme.frameRadius)
        draw.clipped(frame.inset(draw.hairline), UiTheme.frameRadius - draw.hairline) {
            draw.fill(layout.rightPane, UiTheme.frame)
        }
        draw.divider(frame.x, frame.right, layout.header.bottom)
        draw.rule(layout.rightPane.x, layout.rightPane.y, layout.rightPane.bottom)
        draw.border(frame, UiTheme.outline, UiTheme.frameRadius)

        pinnedHits.clear()
        leftHits.clear()
        rightHits.clear()
        tooltip = null

        drawHeader(draw, layout.header)
        draw.clipped(layout.leftPane) { drawLeftPane(draw, layout.leftPane, seconds) }
        draw.clipped(layout.rightPane) { drawRightPane(draw, layout.rightPane, overridden, seconds) }
        tooltip?.let { draw.tooltip(it, screen) }
    }

    private fun drawHeader(draw: UiDraw, header: UiRect) {
        val left = header.x + PANE_LEFT_PAD
        closeBox = MenuCards.closeBox(header)
        draw.close(closeBox)
        mark(draw, Control(Part.CLOSE), closeBox)
        draw.title("Command Aliases", left, header.cy, (closeBox.x - 10 - left).coerceAtLeast(0f))
        status?.let { draw.text(it, left, header.bottom - 7, UiTheme.error, UiTheme.smallSize, closeBox.x - left) }
    }

    private fun drawLeftPane(draw: UiDraw, pane: UiRect, seconds: Float) {
        val contentLeft = pane.x + PANE_LEFT_PAD
        val contentRight = pane.right - maxOf(PANE_RIGHT_PAD, UiScroll.CONTENT_GUTTER)
        val contentWidth = (contentRight - contentLeft).coerceAtLeast(0f)

        val headBox = UiRect(contentLeft, pane.y + PANE_TOP_PAD, contentWidth, PANE_HEAD_HEIGHT)
        drawPaneHeader(draw, headBox, "Your Aliases", CommandAliases.enabled, Part.ALIASES, seconds)

        val nameW = nameFieldWidth(contentWidth)
        val cmdX = contentLeft + nameW + ARROW_WIDTH
        val colHeadY = headBox.bottom + 6f
        draw.text("Alias", contentLeft + 4f, colHeadY + COL_HEAD_HEIGHT / 2, UiTheme.muted, LABEL_SIZE, nameW - 4f)
        val commandWidth = contentRight - cmdX - EditorRowActions.WIDTH
        draw.text("Command", cmdX + 4f, colHeadY + COL_HEAD_HEIGHT / 2, UiTheme.muted, LABEL_SIZE, commandWidth - 4f)

        val listTop = colHeadY + COL_HEAD_HEIGHT + 4f
        leftViewport = UiRect(pane.x, listTop, pane.w, (pane.bottom - 10f - listTop).coerceAtLeast(0f))
        val rows = drafts.drafts
        val contentHeight = aliasListHeight(rows) + 4f
        val origin = listTop - leftScroll.layout(leftViewport, contentHeight, seconds, trackInset = 4f)

        draw.clipped(leftViewport) {
            var y = origin
            for (draft in rows.toList()) {
                val isTrailing = draft === rows.last()
                val problem = rowProblem(draft)
                val blockHeight = ROW_HEIGHT + if (problem != null) ERROR_GAP + ERROR_HEIGHT else 0f
                if (reveal === draft) {
                    val top = y - origin
                    leftScroll.reveal(top - ROW_GAP, top + blockHeight + ROW_GAP)
                    reveal = null
                }
                if (leftViewport.intersects(UiRect(contentLeft, y, contentWidth, blockHeight))) {
                    drawAliasRow(draw, draft, contentLeft, y, contentWidth, nameW, isTrailing, problem, seconds)
                }
                y += blockHeight + ROW_GAP
            }
        }
        leftScroll.draw(draw)
    }

    private fun drawAliasRow(
        draw: UiDraw,
        draft: AliasDraft,
        left: Float,
        y: Float,
        width: Float,
        nameW: Float,
        isTrailing: Boolean,
        problem: DraftProblem?,
        seconds: Float,
    ) {
        val fields = inputsFor(draft)
        val actions = EditorRowActions(UiRect(left, y, width, ROW_HEIGHT))
        val nameBox = UiRect(left, y, nameW, ROW_HEIGHT)
        val arrowBox = UiRect(nameBox.right, y, ARROW_WIDTH, ROW_HEIGHT)
        val cmdX = arrowBox.right
        val cmdW = (left + width - EditorRowActions.WIDTH - cmdX).coerceAtLeast(0f)
        val cmdBox = UiRect(cmdX, y, cmdW, ROW_HEIGHT)

        val nameQuiet = isTrailing && fields.name.value.isEmpty()
        val cmdQuiet = isTrailing && fields.command.value.isEmpty()
        val dimmed = !draft.enabled && focus?.draft !== draft
        draw.faded(UiRect(left, y, cmdBox.right - left, ROW_HEIGHT), if (dimmed) EditorRowActions.DIMMED else 1f) {
            fields.name.draw(
                draw,
                nameBox,
                if (isTrailing) "new alias" else "alias",
                mono = true,
                prefix = "/",
                size = FIELD_FONT_SIZE,
                quiet = nameQuiet,
            )
            drawArrow(draw, arrowBox, if (isTrailing) UiTheme.outline else UiTheme.muted)
            fields.command.draw(
                draw,
                cmdBox,
                "command",
                mono = true,
                size = FIELD_FONT_SIZE,
                quiet = cmdQuiet,
            )
        }

        val badField = when (problem) {
            DraftProblem.BAD_NAME, DraftProblem.DUPLICATE -> nameBox
            DraftProblem.NO_COMMAND -> cmdBox
            null -> null
        }
        if (badField != null && problem != null) {
            draw.fill(badField, ERROR_TINT, UiTheme.controlRadius)
            draw.border(badField, UiTheme.error)
            if (draw.hovered(badField)) tooltip = reason(problem)
            draw.text(
                reason(problem),
                left + 4f,
                y + ROW_HEIGHT + ERROR_GAP + ERROR_HEIGHT / 2,
                UiTheme.error,
                LABEL_SIZE,
                width - 4f,
            )
        }

        mark(draw, Control(Part.NAME, draft), nameBox)
        mark(draw, Control(Part.COMMAND, draft), cmdBox)
        leftHit(nameBox) { x -> focusField(draft, Field.NAME, x, nameBox) }
        leftHit(cmdBox) { x -> focusField(draft, Field.COMMAND, x, cmdBox) }
        if (isTrailing) return
        draw.toggle(actions.toggle, animate("alias:${System.identityHashCode(draft)}", draft.enabled, seconds))
        draw.close(actions.delete)
        if (draw.hovered(actions.toggle)) tooltip = if (draft.enabled) "On" else "Off"
        for ((part, box) in listOf(Part.TOGGLE to actions.toggle, Part.DELETE to actions.delete)) {
            val button = Control(part, draft)
            mark(draw, button, box)
            leftHit(box) { activate(button) }
        }
    }

    private fun drawArrow(draw: UiDraw, box: UiRect, color: Int) {
        val cx = box.cx
        val cy = box.cy
        draw.line(cx - 4f, cy, cx + 3.5f, cy, color, 1.3f, PaintStrokeCap.ROUND)
        draw.line(cx + 0.8f, cy - 2.8f, cx + 3.8f, cy, color, 1.3f, PaintStrokeCap.ROUND)
        draw.line(cx + 0.8f, cy + 2.8f, cx + 3.8f, cy, color, 1.3f, PaintStrokeCap.ROUND)
    }

    private fun drawRightPane(draw: UiDraw, pane: UiRect, overridden: Set<String>, seconds: Float) {
        val pad = RIGHT_PANE_PAD
        val innerLeft = pane.x + pad
        val headWidth = (pane.w - pad * 2).coerceAtLeast(0f)

        val headBox = UiRect(innerLeft, pane.y + PANE_TOP_PAD, headWidth, PANE_HEAD_HEIGHT)
        drawPaneHeader(draw, headBox, "Defaults", Shortcuts.enabled, Part.DEFAULTS, seconds)

        val filterBox = UiRect(innerLeft, headBox.bottom + 8f, headWidth, FILTER_HEIGHT)
        filterInput.draw(draw, filterBox, "filter defaults", icon = true, size = UiTheme.smallSize)
        mark(draw, Control(Part.FILTER), filterBox)
        pinnedHits += Hit(filterBox) { x -> focusFilter(x, filterBox) }

        val listTop = filterBox.bottom + 8f
        rightViewport = UiRect(pane.x, listTop, pane.w, (pane.bottom - 10f - listTop).coerceAtLeast(0f))
        val listRight = pane.right - maxOf(pad, UiScroll.CONTENT_GUTTER)
        val listWidth = (listRight - innerLeft).coerceAtLeast(0f)

        val filtering = filterInput.value.isNotBlank()
        val groups = filterDefaultGroups(defaultsByGroup, filterInput.value)
        val cols = if (listWidth >= DEFAULT_TWO_COL_MIN) 2 else 1
        val contentHeight = defaultsContentHeight(groups, cols, filtering) + 4f
        val origin = listTop - rightScroll.layout(rightViewport, contentHeight, seconds, trackInset = 4f)

        draw.clipped(rightViewport) {
            if (groups.isEmpty()) {
                draw.text("no defaults match", innerLeft + 4f, origin + 14f, UiTheme.muted, UiTheme.smallSize, listWidth)
                return@clipped
            }
            var y = origin
            for ((group, entries) in groups) {
                val expanded = filtering || group in expandedGroups
                val groupHeight = groupBoxHeight(entries.size, cols, expanded)
                val box = UiRect(innerLeft, y, listWidth, groupHeight)
                val selected = control
                if (revealRight && selected?.group == group) {
                    val index = entries.indexOfFirst { it.first == selected.shortcut }
                    val top = y - origin + if (index < 0) 0f else GROUP_HEADER_HEIGHT + 1f + index / cols * (DEFAULT_CARD_H + DEFAULT_GRID_GAP)
                    rightScroll.reveal(top, top + if (index < 0) GROUP_HEADER_HEIGHT else DEFAULT_CARD_H)
                    revealRight = false
                }
                if (rightViewport.intersects(box)) {
                    drawDefaultGroup(draw, group, entries, box, cols, expanded, filtering, overridden, seconds)
                }
                y += groupHeight + GROUP_GAP
            }
        }
        rightScroll.draw(draw)
    }

    private fun drawDefaultGroup(
        draw: UiDraw,
        group: Group,
        entries: List<Pair<String, ShortcutRegistry.Shortcut>>,
        box: UiRect,
        cols: Int,
        expanded: Boolean,
        filtering: Boolean,
        overridden: Set<String>,
        seconds: Float,
    ) {
        draw.outlined(box, UiTheme.panel, UiTheme.divider, UiTheme.cardRadius)

        val head = box.copy(h = GROUP_HEADER_HEIGHT)
        val toggleBox = UiRect(head.right - 10f - MINI_TOGGLE_W, head.cy - MINI_TOGGLE_H / 2, MINI_TOGGLE_W, MINI_TOGGLE_H)
        val toggleHit = UiRect(toggleBox.x - 6f, head.y, MINI_TOGGLE_W + 16f, head.h)
        val expandHit = UiRect(head.x, head.y, (toggleHit.x - head.x).coerceAtLeast(0f), head.h)

        if (!filtering && draw.hovered(expandHit)) {
            draw.fill(head, if (draw.pressed) UiTheme.pressed else UiTheme.hover, UiTheme.cardRadius)
        }
        draw.chevron(head.x + 13f, head.cy, if (expanded) Direction.DOWN else Direction.RIGHT, if (expanded) UiTheme.secondary else UiTheme.muted)

        val name = defaultGroupName(group)
        val nameX = head.x + 24f
        draw.text(name, nameX, head.cy, if (expanded) UiTheme.text else UiTheme.secondary, UiTheme.smallSize,
            maxWidth = toggleHit.x - nameX - 4f, strong = true)
        val countX = nameX + SkijaFonts.measureWidth(name, UiTheme.smallSize, strong = true) + 7f
        val activeCount = entries.count { (alias, _) -> Shortcuts.isDefaultOn(alias) && alias !in overridden }
        val countMax = (toggleHit.x - countX - 4f).coerceAtLeast(0f)
        draw.text("$activeCount/${entries.size}", countX, head.cy + 0.5f, UiTheme.muted, 10.5f, countMax, mono = true)

        val groupOn = Shortcuts.isGroupOn(group)
        draw.toggle(toggleBox, animate("group:${group.name}", groupOn, seconds))
        if (!Shortcuts.enabled) draw.fill(toggleBox, groupDimmedToggle, toggleBox.h / 2)

        mark(draw, Control(Part.GROUP_TOGGLE, group = group), toggleHit)
        if (!filtering) mark(draw, Control(Part.GROUP, group = group), expandHit)
        rightHit(toggleHit) {
            activate(Control(Part.GROUP_TOGGLE, group = group))
        }
        if (!filtering) {
            rightHit(expandHit) {
                activate(Control(Part.GROUP, group = group))
            }
        }

        if (!expanded) return

        val gridLeft = box.x + GROUP_INNER_PAD
        val gridWidth = (box.w - GROUP_INNER_PAD * 2).coerceAtLeast(0f)
        val cellWidth = (gridWidth - DEFAULT_GRID_GAP * (cols - 1)) / cols
        val gridTop = head.bottom + 1f
        val groupLive = Shortcuts.enabled && groupOn

        for ((index, entry) in entries.withIndex()) {
            val (alias, shortcut) = entry
            val cell = UiRect(
                gridLeft + (index % cols) * (cellWidth + DEFAULT_GRID_GAP),
                gridTop + (index / cols) * (DEFAULT_CARD_H + DEFAULT_GRID_GAP),
                cellWidth,
                DEFAULT_CARD_H,
            )
            if (rightViewport.intersects(cell)) {
                drawDefaultItem(draw, alias, shortcut, cell, groupLive, alias in overridden, seconds)
            }
        }
    }

    private fun drawDefaultItem(
        draw: UiDraw,
        name: String,
        shortcut: ShortcutRegistry.Shortcut,
        card: UiRect,
        groupLive: Boolean,
        overridden: Boolean,
        seconds: Float,
    ) {
        val on = Shortcuts.isDefaultOn(name)
        val over = !overridden && draw.hovered(card)
        val bg = when {
            overridden -> OVERRIDDEN_BG
            over && draw.pressed -> UiTheme.pressed
            over -> UiTheme.hover
            else -> UiTheme.raised
        }
        draw.outlined(card, bg, if (overridden) UiTheme.accent(0x4D) else UiTheme.divider, UiTheme.controlRadius)

        val textRight: Float
        if (overridden) {
            val badgeText = "Custom"
            val badgeW = SkijaFonts.measureWidth(badgeText, BADGE_SIZE, strong = true) + 10f
            val badge = UiRect(card.right - 7f - badgeW, card.cy - BADGE_H / 2, badgeW, BADGE_H)
            draw.fill(badge, UiTheme.accent(0x26), UiTheme.markRadius)
            draw.centered(badgeText, badge, UiTheme.accent, BADGE_SIZE, strong = true)
            textRight = badge.x - 5f
        } else {
            val toggle = UiRect(card.right - 8f - MINI_TOGGLE_W, card.cy - MINI_TOGGLE_H / 2, MINI_TOGGLE_W, MINI_TOGGLE_H)
            draw.toggle(toggle, animate("default:$name", on, seconds))
            if (!groupLive) draw.fill(toggle, itemDimmedToggle, toggle.h / 2)
            textRight = toggle.x - 6f
        }

        val textLeft = card.x + 8f
        val textWidth = (textRight - textLeft).coerceAtLeast(0f)
        val titleColor = if (groupLive && on && !overridden) UiTheme.text else UiTheme.secondary
        draw.text("/$name", textLeft, card.y + 13.5f, titleColor, 11.5f, textWidth, mono = true, strong = true)
        draw.text(defaultShortLabel(shortcut), textLeft, card.y + 26.5f, UiTheme.muted, 10f, textWidth)

        if (draw.hovered(card)) {
            tooltip = "/${shortcut.command}"
        }
        if (overridden) return
        val button = Control(Part.SHORTCUT, group = shortcut.group, shortcut = name)
        mark(draw, button, card)
        rightHit(card) {
            activate(button)
        }
    }

    private fun drawPaneHeader(
        draw: UiDraw,
        box: UiRect,
        label: String,
        on: Boolean,
        part: Part,
        seconds: Float,
    ) {
        val toggleBox = UiRect(box.right - PANE_TOGGLE_W, box.cy - PANE_TOGGLE_H / 2, PANE_TOGGLE_W, PANE_TOGGLE_H)
        draw.rowHover(box)
        draw.text(label, box.x + 4f, box.cy, UiTheme.secondary, UiTheme.smallSize, toggleBox.x - box.x - 12f, strong = true)
        draw.toggle(toggleBox, animate(part.name, on, seconds))
        val button = Control(part)
        mark(draw, button, box)
        pinnedHits += Hit(box) { activate(button) }
    }

    private fun overriddenDefaults(): Set<String> =
        if (CommandAliases.enabled) drafts.drafts.mapNotNullTo(HashSet()) { draft -> draft.saved?.takeIf { it.enabled }?.name } else emptySet()

    private fun rowProblem(draft: AliasDraft): DraftProblem? =
        if (focus?.draft === draft) null else drafts.problem(draft)

    private fun aliasListHeight(rows: List<AliasDraft>): Float {
        if (rows.isEmpty()) return 0f
        var height = 0f
        for (draft in rows) {
            height += ROW_HEIGHT + if (rowProblem(draft) != null) ERROR_GAP + ERROR_HEIGHT else 0f
            height += ROW_GAP
        }
        return height - ROW_GAP
    }

    private fun defaultsContentHeight(
        groups: List<Pair<Group, List<Pair<String, ShortcutRegistry.Shortcut>>>>,
        cols: Int,
        filtering: Boolean,
    ): Float {
        if (groups.isEmpty()) return 28f
        var height = 0f
        for ((group, entries) in groups) {
            height += groupBoxHeight(entries.size, cols, filtering || group in expandedGroups) + GROUP_GAP
        }
        return height - GROUP_GAP
    }

    private fun groupBoxHeight(count: Int, cols: Int, expanded: Boolean): Float {
        if (!expanded) return GROUP_HEADER_HEIGHT
        val rows = ceil(count / cols.toFloat()).toInt().coerceAtLeast(1)
        return GROUP_HEADER_HEIGHT + 1f + rows * DEFAULT_CARD_H + (rows - 1) * DEFAULT_GRID_GAP + GROUP_INNER_PAD
    }

    private fun nameFieldWidth(rowWidth: Float): Float {
        val fieldsWidth = (rowWidth - ARROW_WIDTH - EditorRowActions.WIDTH).coerceAtLeast(0f)
        return (rowWidth * 0.285f).coerceIn(minOf(92f, fieldsWidth * 0.45f), minOf(136f, fieldsWidth * 0.55f))
    }

    private fun animate(key: String, on: Boolean, seconds: Float): Float {
        val target = if (on) 1f else 0f
        val position = UiAnim.approach(toggles[key] ?: target, target, seconds)
        toggles[key] = position
        return position
    }

    private fun leftHit(box: UiRect, activate: (Float) -> Unit) {
        if (leftViewport.intersects(box)) leftHits += Hit(box, activate)
    }

    private fun rightHit(box: UiRect, activate: (Float) -> Unit) {
        if (rightViewport.intersects(box)) rightHits += Hit(box, activate)
    }

    private fun isBlankNew(draft: AliasDraft) = draft.saved == null && draft.name.isBlank() && draft.command.isBlank()

    private fun keepTrailingRow() {
        val rows = drafts.drafts
        for (draft in rows.toList()) {
            if (draft !== rows.last() && isBlankNew(draft) && focus?.draft !== draft) {
                drafts.delete(draft)
                inputs.remove(draft)
            }
        }
        if (rows.lastOrNull()?.let(::isBlankNew) != true) drafts.add()
    }

    private fun inputsFor(draft: AliasDraft): Inputs =
        inputs.getOrPut(draft) { Inputs(UiTextInput(draft.name), UiTextInput(draft.command)) }

    private fun focusField(draft: AliasDraft, field: Field, x: Float, box: UiRect) {
        control = Control(if (field == Field.NAME) Part.NAME else Part.COMMAND, draft)
        filterInput.active = false
        val current = focus
        if (current == null || current.draft !== draft || current.field != field) {
            blurDraft()
            focus = Focus(draft, field)
        }
        val prefix = if (field == Field.NAME) "/" else ""
        val content = UiTextInput.content(box, prefix = prefix, mono = true, size = FIELD_FONT_SIZE)
        inputsFor(draft).of(field).focus(x, content, mono = true, size = FIELD_FONT_SIZE)
    }

    private fun focusStart(draft: AliasDraft, field: Field) {
        control = Control(if (field == Field.NAME) Part.NAME else Part.COMMAND, draft)
        filterInput.active = false
        val input = inputsFor(draft).of(field)
        focus = Focus(draft, field)
        input.active = true
        reveal = draft
    }

    private fun focusFilter(x: Float, box: UiRect) {
        blurDraft()
        control = Control(Part.FILTER)
        filterInput.focus(x, UiTextInput.content(box, icon = true, size = UiTheme.smallSize), size = UiTheme.smallSize)
    }

    private fun blurAll() {
        filterInput.active = false
        blurDraft()
    }

    private fun blurDraft() {
        val current = focus ?: return
        focus = null
        inputsFor(current.draft).of(current.field).active = false
        commit(current.draft)
    }

    private fun commit(draft: AliasDraft): Boolean {
        if (draft !in drafts.drafts) return true
        return storeAction("could not save aliases") {
            if (drafts.commit(draft)) {
                val fields = inputsFor(draft)
                if (fields.name.value != draft.name) fields.name.replace(draft.name)
                if (fields.command.value != draft.command) fields.command.replace(draft.command)
            }
        }
    }

    private fun sync(draft: AliasDraft) {
        val fields = inputsFor(draft)
        draft.name = fields.name.value
        draft.command = fields.command.value
    }

    private fun deleteAlias(draft: AliasDraft) {
        filterInput.active = false
        val current = focus
        if (current?.draft === draft) {
            inputsFor(draft).of(current.field).active = false
            focus = null
        } else {
            blurDraft()
        }
        storeAction("could not save aliases") {
            drafts.delete(draft)
            inputs.remove(draft)
        }
    }

    private fun mark(draw: UiDraw, target: Control, box: UiRect) {
        if (control == target) draw.border(box, UiTheme.accent)
    }

    private fun moveFocus(backward: Boolean) {
        keepTrailingRow()
        val controls = buildList {
            for (draft in drafts.drafts) {
                add(Control(Part.NAME, draft))
                add(Control(Part.COMMAND, draft))
                if (!isBlankNew(draft)) listOf(Part.TOGGLE, Part.DELETE).forEach { add(Control(it, draft)) }
            }
            add(Control(Part.ALIASES))
            add(Control(Part.DEFAULTS))
            add(Control(Part.FILTER))
            val filtering = filterInput.value.isNotBlank()
            val overridden = overriddenDefaults()
            for ((group, entries) in filterDefaultGroups(defaultsByGroup, filterInput.value)) {
                if (!filtering) add(Control(Part.GROUP, group = group))
                add(Control(Part.GROUP_TOGGLE, group = group))
                if (filtering || group in expandedGroups) {
                    for ((alias, _) in entries) if (alias !in overridden) add(Control(Part.SHORTCUT, group = group, shortcut = alias))
                }
            }
            add(Control(Part.CLOSE))
        }
        val next = nextEditorControl(controls, control, backward)
        blurAll()
        control = next
        reveal = next.draft
        revealRight = next.group != null
        when (next.part) {
            Part.NAME -> focusStart(checkNotNull(next.draft), Field.NAME)
            Part.COMMAND -> focusStart(checkNotNull(next.draft), Field.COMMAND)
            Part.FILTER -> filterInput.active = true
            else -> Unit
        }
    }

    private fun activate(target: Control) {
        if (target.part != Part.DELETE && target.part != Part.CLOSE) blurAll()
        control = target
        when (target.part) {
            Part.CLOSE -> onClose()
            Part.TOGGLE -> {
                val draft = checkNotNull(target.draft)
                draft.enabled = !draft.enabled
                commit(draft)
            }
            Part.DELETE -> {
                deleteAlias(checkNotNull(target.draft))
                if (target.draft !in drafts.drafts) control = null
            }
            Part.ALIASES -> {
                CommandAliases.enabled = !CommandAliases.enabled
                saveToggle(target)
            }
            Part.DEFAULTS -> {
                Shortcuts.enabled = !Shortcuts.enabled
                saveToggle(target)
            }
            Part.GROUP -> {
                val group = checkNotNull(target.group)
                if (!expandedGroups.add(group)) expandedGroups.remove(group)
                rightHits.clear()
            }
            Part.GROUP_TOGGLE -> {
                val group = checkNotNull(target.group)
                Shortcuts.setGroupOn(group, !Shortcuts.isGroupOn(group))
                saveToggle(target)
            }
            Part.SHORTCUT -> {
                val alias = checkNotNull(target.shortcut)
                Shortcuts.setDefaultOn(alias, !Shortcuts.isDefaultOn(alias))
                saveToggle(target)
            }
            Part.NAME -> focusStart(checkNotNull(target.draft), Field.NAME)
            Part.COMMAND -> focusStart(checkNotNull(target.draft), Field.COMMAND)
            Part.FILTER -> filterInput.active = true
        }
    }

    private fun saveToggle(target: Control): Boolean {
        val ok = saveConfig()
        unsavedToggle = if (ok) null else target
        status = if (ok) null else "could not save settings"
        return ok
    }

    private fun reason(problem: DraftProblem): String = when (problem) {
        DraftProblem.BAD_NAME -> "name can only use a-z 0-9 _ -"
        DraftProblem.NO_COMMAND -> "needs a command"
        DraftProblem.DUPLICATE -> "name already used"
    }

    private inline fun storeAction(failure: String, action: () -> Unit): Boolean =
        try {
            action()
            status = null
            true
        } catch (error: IOException) {
            logger.warn("Alias editor: $failure", error)
            status = failure
            false
        } catch (error: IllegalArgumentException) {
            logger.warn("Alias editor: $failure", error)
            status = failure
            false
        }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        control = null
        val x = toUi(event.x())
        val y = toUi(event.y())
        if (closeBox.contains(x, y)) {
            onClose()
            return true
        }
        if (leftScroll.click(x, y) || rightScroll.click(x, y)) {
            blurAll()
            return true
        }
        val hit = pinnedHits.lastOrNull { it.bounds.contains(x, y) }
            ?: (if (leftViewport.contains(x, y)) leftHits.lastOrNull { it.bounds.contains(x, y) } else null)
            ?: (if (rightViewport.contains(x, y)) rightHits.lastOrNull { it.bounds.contains(x, y) } else null)
        if (hit == null) {
            blurAll()
            return false
        }
        hit.activate(x)
        return true
    }

    override fun mouseScrolled(x: Double, y: Double, scrollX: Double, scrollY: Double): Boolean {
        val px = toUi(x)
        val py = toUi(y)
        return leftScroll.wheel(px, py, scrollY) || rightScroll.wheel(px, py, scrollY)
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        val y = toUi(event.y())
        return leftScroll.drag(y) || rightScroll.drag(y)
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        val left = leftScroll.release()
        val right = rightScroll.release()
        return left || right
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        if (event.key() == InputConstants.KEY_TAB) {
            moveFocus(event.hasShiftDown())
            return true
        }
        if (focus == null && !filterInput.active && control != null && event.isConfirmation) {
            activate(checkNotNull(control))
            return true
        }
        if (filterInput.active) {
            if (event.isEscape) {
                if (filterInput.value.isNotEmpty()) {
                    filterInput.replace("")
                    filterChanged()
                } else {
                    filterInput.active = false
                }
                return true
            }
            if (event.isConfirmation) {
                filterInput.active = false
                return true
            }
            val before = filterInput.value
            if (filterInput.key(event)) {
                if (before != filterInput.value) filterChanged()
            }
            return true
        }
        val current = focus ?: return super.keyPressed(event)
        val input = inputsFor(current.draft).of(current.field)
        when {
            event.isEscape -> onClose()
            event.isConfirmation -> blurDraft()
            input.key(event) -> sync(current.draft)
        }
        return true
    }

    override fun charTyped(event: CharacterEvent): Boolean {
        if (filterInput.active) {
            if (filterInput.type(event)) filterChanged()
            return true
        }
        val current = focus ?: return false
        if (inputsFor(current.draft).of(current.field).type(event)) sync(current.draft)
        return true
    }

    private fun filterChanged() {
        rightHits.clear()
        rightScroll.reset()
    }

    public override fun canClose(): Boolean {
        for (draft in drafts.drafts.filterNot(::isBlankNew)) {
            val problem = drafts.problem(draft)
            if (problem != null || !commit(draft)) {
                val field = when (problem) {
                    DraftProblem.NO_COMMAND -> Field.COMMAND
                    DraftProblem.BAD_NAME, DraftProblem.DUPLICATE -> Field.NAME
                    null -> focus?.takeIf { it.draft === draft }?.field ?: Field.NAME
                }
                focus?.let { inputsFor(it.draft).of(it.field).active = false }
                focusStart(draft, field)
                if (problem != null) status = reason(problem)
                return false
            }
        }
        val toggle = unsavedToggle ?: return true
        if (saveToggle(toggle)) return true
        focus?.let { inputsFor(it.draft).of(it.field).active = false }
        focus = null
        filterInput.active = false
        control = toggle
        revealRight = toggle.group != null
        return false
    }

    override fun removed() {
        focus?.let { inputsFor(it.draft).of(it.field).active = false }
        filterInput.active = false
        reveal = null
        leftScroll.release()
        rightScroll.release()
        super.removed()
    }

    private companion object {
        val logger = LoggerFactory.getLogger(AliasEditorScreen::class.java)
        val defaultsByGroup = ShortcutRegistry.builtIns.entries.groupBy({ it.value.group }, { it.key to it.value }).toSortedMap()
        val itemDimmedToggle = UiTheme.raised and 0x00FFFFFF or (0xA0 shl 24)
        val groupDimmedToggle = UiTheme.panel and 0x00FFFFFF or (0xA0 shl 24)
        val OVERRIDDEN_BG = 0x8C1A1C20.toInt()
        val ERROR_TINT = 0x12F2938C

        const val PANE_LEFT_PAD = 18f
        const val PANE_RIGHT_PAD = 14f
        const val RIGHT_PANE_PAD = 14f
        const val PANE_TOP_PAD = 12f
        const val PANE_HEAD_HEIGHT = 20f
        const val COL_HEAD_HEIGHT = 15f
        const val ROW_HEIGHT = 30f
        const val ROW_GAP = 7f
        const val ARROW_WIDTH = 18f
        const val ERROR_GAP = 3f
        const val ERROR_HEIGHT = 13f
        const val FIELD_FONT_SIZE = 12f
        const val LABEL_SIZE = 11f
        const val PANE_TOGGLE_W = 32f
        const val PANE_TOGGLE_H = 17f
        const val FILTER_HEIGHT = 27f
        const val GROUP_HEADER_HEIGHT = 28f
        const val GROUP_GAP = 6f
        const val GROUP_INNER_PAD = 8f
        const val DEFAULT_GRID_GAP = 5f
        const val DEFAULT_CARD_H = 38f
        const val DEFAULT_TWO_COL_MIN = 240f
        const val MINI_TOGGLE_W = 26f
        const val MINI_TOGGLE_H = 14f
        const val BADGE_SIZE = 9.5f
        const val BADGE_H = 16f
    }
}
