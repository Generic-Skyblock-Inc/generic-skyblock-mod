package dev.gsm.ui.screen

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.core.config.ColorSetting
import dev.gsm.features.render.IslandModes
import dev.gsm.features.render.SavedWaypoint
import dev.gsm.features.render.WaypointFormat
import dev.gsm.features.render.WaypointFormats
import dev.gsm.features.render.WaypointGroup
import dev.gsm.features.render.WaypointGroupBook
import dev.gsm.features.render.WaypointLibrary
import dev.gsm.features.render.WaypointParser
import dev.gsm.features.render.Waypoints
import dev.gsm.ui.skija.ColorPickerPopup
import dev.gsm.ui.skija.Direction
import dev.gsm.ui.skija.DropdownPopup
import dev.gsm.ui.skija.SkijaFonts
import dev.gsm.ui.skija.UiAnim
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiScroll
import dev.gsm.ui.skija.UiTextInput
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.nowMs
import kotlinx.serialization.builtins.serializer
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent

internal interface WaypointsHost {
    val library: WaypointLibrary
    val island: String?
    val position: WaypointParser.Position?
    var clipboard: String
    val now: Long
    val temporary: List<WaypointParser.Waypoint>
    fun removeTemporary(waypoint: WaypointParser.Waypoint)
}

private object GameWaypointsHost : WaypointsHost {
    override val library get() = Waypoints.library
    override val island get() = Waypoints.currentIsland()
    override val position
        get() = Minecraft.getInstance().player?.blockPosition()
            ?.let { WaypointParser.Position(it.x, it.y, it.z) }?.takeIf { it.valid }
    override var clipboard: String
        get() = Minecraft.getInstance().keyboardHandler.clipboard
        set(value) {
            Minecraft.getInstance().keyboardHandler.clipboard = value
        }
    override val now get() = nowMs()
    override val temporary get() = Waypoints.active()

    override fun removeTemporary(waypoint: WaypointParser.Waypoint) {
        Waypoints.remove(waypoint)
    }
}

internal class WaypointsScreen(
    parent: Screen?,
    private val host: WaypointsHost = GameWaypointsHost,
) : GsmSkijaScreen("Waypoints", parent) {
    private enum class Axis(val label: String) { X("x"), Y("y"), Z("z") }
    private data class GroupKey(val island: String, val name: String)
    private sealed interface Field {
        val group: GroupKey
    }
    private data class GroupName(override val group: GroupKey) : Field
    private data class PointName(override val group: GroupKey, val index: Int) : Field
    private data class Coordinate(override val group: GroupKey, val index: Int, val axis: Axis) : Field
    private data class Radius(override val group: GroupKey, val index: Int) : Field
    private class Editing(val field: Field, val input: UiTextInput)
    private data class Hit(
        val bounds: UiRect, val clip: UiRect?, val field: Field?, val rightClick: (() -> Unit)? = null, val activate: (Float) -> Unit,
    )
    private data class Status(val text: String, val failed: Boolean)
    private class Undo(val groups: List<WaypointGroup>)
    private class ColorEdit(val group: GroupKey, val point: Int?, val setting: ColorSetting, val picker: ColorPickerPopup)
    private data class Renamed(val from: GroupKey, val to: GroupKey)
    private data class PointBoxes(
        val shown: UiRect, val number: UiRect, val swatch: UiRect, val name: UiRect, val x: UiRect, val y: UiRect, val z: UiRect,
        val radius: UiRect, val label: UiRect, val up: UiRect, val down: UiRect, val delete: UiRect,
    )

    internal var island: String = host.island ?: host.library.groups.firstOrNull()?.island ?: IslandModes.all.first()
        private set
    private val expanded = HashSet<GroupKey>()
    private val toggles = HashMap<GroupKey, Float>()
    private val hits = mutableListOf<Hit>()
    private val islandScroll = UiScroll()
    private val groupScroll = UiScroll()
    private var editing: Editing? = null
    private var reveal: Field? = null
    private var renamed: Renamed? = null
    private var status: Status? = null
    private var undo: Undo? = null
    private var tooltip: String? = null
    private var format = WaypointFormat.SKYTILS
    private var formatMenu: DropdownPopup? = null
    private var formatAnchor: UiRect? = null
    private var formatBox: UiRect? = null
    private var colorEdit: ColorEdit? = null
    private var colorAnchor: UiRect? = null
    private var colorBox: UiRect? = null
    private var colorDrag: ((Float, Float) -> Unit)? = null
    private var islandViewport = UiRect(0f, 0f, 0f, 0f)
    private var groupViewport = islandViewport

    internal val statusText: String? get() = status?.text

    override fun uiScale() = framedMenuScale()

    internal override fun draw(draw: UiDraw, seconds: Float) = draw(draw, seconds, UiRect(0f, 0f, uiWidth, uiHeight))

    internal fun draw(draw: UiDraw, seconds: Float, screen: UiRect) {
        val frame = MenuCards.frame(screen)
        val header = frame.copy(h = HEADER_HEIGHT)
        val body = UiRect(frame.x, header.bottom, frame.w, (frame.bottom - header.bottom).coerceAtLeast(0f))
        val sidebarWidth = minOf(SIDEBAR_WIDTH, body.w * .3f)
        val sidebar = UiRect(body.x, body.y, sidebarWidth, body.h)
        val pane = UiRect(sidebar.right, body.y, body.w - sidebarWidth, body.h)

        draw.shadow(frame, UiTheme.frameRadius)
        draw.outlined(frame, UiTheme.panel, UiTheme.outline, UiTheme.frameRadius)
        draw.divider(frame.x, frame.right, header.bottom)
        draw.rule(sidebar.right, body.y, body.bottom)
        draw.border(frame, UiTheme.outline, UiTheme.frameRadius)

        hits.clear()
        tooltip = null
        renamed = null
        formatAnchor = null
        colorAnchor = null

        draw.withHoverSuppressed(formatMenu != null || colorEdit != null) {
            drawHeader(draw, header)
            draw.clipped(sidebar) { drawIslands(draw, sidebar, seconds) }
            draw.clipped(pane) { drawGroups(draw, pane, seconds) }
        }
        drawPopups(draw, screen)
        tooltip?.let { draw.tooltip(it, screen) }
    }

    private fun drawHeader(draw: UiDraw, header: UiRect) {
        val left = header.x + PAD
        val closeBox = MenuCards.closeBox(header)
        draw.close(closeBox)
        press(closeBox) { onClose() }
        var right = closeBox.x - GAP
        if (undo != null) {
            val box = button(draw, "Undo", right, header.cy)
            press(box, action = ::undoLast)
            right = box.x - GAP
        }
        draw.title("Waypoints", left, header.cy, (right - left).coerceAtLeast(0f))
        val titleWidth = SkijaFonts.measureWidth("Waypoints", UiTheme.titleSize, strong = true)
        status?.let {
            val x = left + titleWidth + 14f
            draw.text(it.text, x, header.cy + 2.5f, if (it.failed) UiTheme.error else UiTheme.secondary, UiTheme.smallSize, right - x)
        }
    }

    private fun drawIslands(draw: UiDraw, sidebar: UiRect, seconds: Float) {
        val counts = host.library.groups.groupingBy { it.island }.eachCount()
        val here = host.island
        val order = IslandModes.all.sortedBy {
            when {
                it == here -> 0
                it in counts -> 1
                else -> 2
            }
        }
        val listTop = sidebar.y + TOP_PAD
        islandViewport = UiRect(sidebar.x, listTop, sidebar.w, (sidebar.bottom - 10f - listTop).coerceAtLeast(0f))
        val origin = listTop - islandScroll.layout(islandViewport, order.size * ISLAND_ROW, seconds, trackInset = 4f)
        draw.clipped(islandViewport) {
            for ((index, mode) in order.withIndex()) {
                val row = UiRect(sidebar.x + 8f, origin + index * ISLAND_ROW, sidebar.w - 16f - UiScroll.CONTENT_GUTTER / 2, ISLAND_ROW - 2f)
                if (!islandViewport.intersects(row)) continue
                val count = counts[mode] ?: 0
                val selected = mode == island
                if (selected) draw.fill(row, UiTheme.selected, UiTheme.controlRadius) else draw.rowHover(row)
                val color = if (selected) UiTheme.text else if (count > 0 || mode == here) UiTheme.secondary else UiTheme.muted
                val nameRight = if (count > 0) draw.textRight(count.toString(), row.right - 10f, row.cy, UiTheme.muted, UiTheme.smallSize) - 8f else row.right - 10f
                if (mode == here) draw.circle(row.x + 9f, row.cy, 2.5f, UiTheme.accent)
                draw.text(IslandModes.displayName(mode), row.x + 18f, row.cy, color, maxWidth = nameRight - row.x - 18f, strong = selected)
                if (mode == here && draw.hovered(row)) tooltip = "You are here"
                press(row, islandViewport) { select(mode) }
            }
        }
        islandScroll.draw(draw)
    }

    private fun drawGroups(draw: UiDraw, pane: UiRect, seconds: Float) {
        val left = pane.x + PAD
        val right = pane.right - maxOf(PAD, UiScroll.CONTENT_GUTTER)
        val width = (right - left).coerceAtLeast(0f)
        val groups = host.library.on(island)
        val temporary = if (island == host.island) host.temporary else emptyList()

        val toolbar = UiRect(left, pane.y + TOP_PAD, width, UiTheme.controlHeight)
        drawToolbar(draw, toolbar, groups)

        val listTop = toolbar.bottom + 10f
        groupViewport = UiRect(pane.x, listTop, pane.w, (pane.bottom - 10f - listTop).coerceAtLeast(0f))
        if (groups.isEmpty() && temporary.isEmpty()) {
            val middle = UiRect(left, groupViewport.y, width, groupViewport.h)
            draw.centered("no groups on ${IslandModes.displayName(island)}", middle.copy(h = middle.h - 20f), UiTheme.secondary)
            draw.centered(
                "make a new group or import one from your clipboard", middle.copy(y = middle.y + 20f, h = middle.h - 20f),
                UiTheme.muted, UiTheme.smallSize,
            )
            groupScroll.layout(groupViewport, 0f, seconds)
            return
        }
        val temporaryHeight = if (temporary.isEmpty()) 0f else temporaryHeight(temporary.size) + CARD_GAP
        val contentHeight = temporaryHeight + groups.sumOf { (cardHeight(it) + CARD_GAP).toDouble() }.toFloat() + 4f
        val origin = listTop - groupScroll.layout(groupViewport, contentHeight, seconds, trackInset = 4f)
        draw.clipped(groupViewport) {
            if (temporary.isNotEmpty()) drawTemporary(draw, temporary, UiRect(left, origin, width, temporaryHeight - CARD_GAP))
            var y = origin + temporaryHeight
            for (group in groups) {
                val height = cardHeight(group)
                val card = UiRect(left, y, width, height)
                revealIn(group, card, origin)
                if (groupViewport.intersects(card)) drawCard(draw, group, card, seconds)
                y += height + CARD_GAP
            }
        }
        groupScroll.draw(draw)
    }

    private fun drawToolbar(draw: UiDraw, toolbar: UiRect, groups: List<WaypointGroup>) {
        var right = toolbar.right
        val copyAll = button(draw, "Copy All", right, toolbar.cy)
        if (draw.hovered(copyAll)) tooltip = "Copies every group on this island as ${format.id}"
        press(copyAll) { copy(host.library.on(island)) }
        right = copyAll.x - GAP

        val formatLabel = formatLabel(format)
        val formatWidth = SkijaFonts.measureWidth(formatLabel, UiTheme.bodySize) + 40f
        val formatTrigger = UiRect(right - formatWidth, toolbar.y, formatWidth, toolbar.h)
        draw.face(formatTrigger, formatMenu != null)
        draw.text(formatLabel, formatTrigger.x + 10f, formatTrigger.cy, UiTheme.secondary, maxWidth = formatTrigger.w - 30f)
        draw.chevron(formatTrigger.right - 13f, formatTrigger.cy, Direction.DOWN)
        if (draw.hovered(formatTrigger)) tooltip = "Format used when copying"
        formatAnchor = formatTrigger
        press(formatTrigger, action = ::toggleFormatMenu)
        right = formatTrigger.x - GAP

        val import = button(draw, "Import from Clipboard", right, toolbar.cy)
        if (draw.hovered(import)) tooltip = "Takes skyblocker, skytils, firmament and coleweight waypoints, ctrl v works too"
        press(import, action = ::importClipboard)
        right = import.x - GAP

        val create = button(draw, "New Group", right, toolbar.cy, primary = true)
        press(create, action = ::createGroup)
        right = create.x - 12f

        val points = groups.sumOf { it.waypoints.size }
        draw.text(IslandModes.displayName(island), toolbar.x + 2f, toolbar.cy, maxWidth = right - toolbar.x - 2f, strong = true)
        val nameWidth = SkijaFonts.measureWidth(IslandModes.displayName(island), UiTheme.bodySize, strong = true)
        val summaryX = toolbar.x + nameWidth + 12f
        if (groups.isNotEmpty()) {
            draw.text("${counted(groups.size, "group")}, ${counted(points, "waypoint")}", summaryX, toolbar.cy + .5f, UiTheme.muted, UiTheme.smallSize, right - summaryX)
        }
    }

    private fun drawCard(draw: UiDraw, group: WaypointGroup, card: UiRect, seconds: Float) {
        val key = key(group)
        val open = key in expanded
        val head = card.copy(h = CARD_HEAD)
        draw.outlined(card, UiTheme.raised, UiTheme.divider, UiTheme.cardRadius)
        press(head, groupViewport) { toggleExpanded(key) }

        val chevron = UiRect(head.x + 4f, head.y, 26f, head.h)
        draw.chevron(chevron.cx, chevron.cy, if (open) Direction.DOWN else Direction.RIGHT, if (draw.hovered(head)) UiTheme.text else UiTheme.secondary)

        val toggleBox = UiRect(chevron.right + 2f, head.cy - UiTheme.toggleHeight / 2, UiTheme.toggleWidth, UiTheme.toggleHeight)
        val target = if (group.enabled) 1f else 0f
        val position = UiAnim.approach(toggles[key] ?: target, target, seconds)
        toggles[key] = position
        draw.toggle(toggleBox, position)
        if (draw.hovered(toggleBox)) tooltip = if (group.enabled) "Shown in the world" else "Hidden"
        press(toggleBox, groupViewport) { change(key) { it.copy(enabled = !it.enabled) } }

        val swatch = UiRect(toggleBox.right + 10f, head.cy - 9f, 18f, 18f)
        val editingColor = colorEdit?.takeIf { it.group == key && it.point == null }
        draw.swatch(swatch, (editingColor?.setting?.value ?: group.color) or OPAQUE)
        if (editingColor != null) colorAnchor = swatch.copy(w = COLOR_POPUP_WIDTH)
        if (draw.hovered(swatch)) tooltip = "Group color"
        press(swatch, groupViewport) { toggleColorPicker(key, null) }

        val delete = UiRect(head.right - 8f - ICON_BUTTON, head.cy - ICON_BUTTON / 2, ICON_BUTTON, ICON_BUTTON)
        draw.close(delete)
        if (draw.hovered(delete)) tooltip = "Delete group"
        press(delete, groupViewport) { deleteGroup(key) }

        val copy = button(draw, "Copy", delete.x - GAP, head.cy, SMALL_BUTTON)
        if (draw.hovered(copy)) tooltip = "Copies this group as ${format.id}"
        press(copy, groupViewport) { group(key)?.let { copy(listOf(it)) } }

        val routeWidth = SkijaFonts.measureWidth("Route", UiTheme.smallSize) + 30f
        val route = UiRect(copy.x - GAP - routeWidth, head.cy - SMALL_BUTTON / 2, routeWidth, SMALL_BUTTON)
        draw.rowHover(route)
        draw.checkbox(UiRect(route.x + 5f, route.cy - 7f, 14f, 14f), group.ordered)
        draw.text("Route", route.x + 24f, route.cy, if (group.ordered) UiTheme.text else UiTheme.secondary, UiTheme.smallSize)
        if (draw.hovered(route)) tooltip = "Shows one waypoint at a time, in order"
        press(route, groupViewport) { change(key) { it.copy(ordered = !it.ordered) } }

        val countRight = route.x - 10f
        val shownCount = group.shownWaypoints.size
        val count = counted(group.waypoints.size, "waypoint")
        draw.textRight(if (shownCount == group.waypoints.size) count else "$shownCount/$count", countRight, head.cy, UiTheme.muted, UiTheme.smallSize)

        val nameLeft = swatch.right + 10f
        val name = UiRect(nameLeft, head.cy - FIELD_HEIGHT / 2, (countRight - COUNT_WIDTH - nameLeft).coerceAtLeast(0f), FIELD_HEIGHT)
        drawField(draw, GroupName(key), name, group.name, "group name", strong = true)

        if (!open) return
        val inner = UiRect(card.x + CARD_PAD, head.bottom, card.w - CARD_PAD * 2, card.h - head.h)
        draw.divider(card.x, card.right, head.bottom)
        val columns = pointBoxes(inner.x, 0f, inner.w, group.ordered)
        val labelY = inner.y + 6f + COLUMN_HEAD / 2
        if (group.waypoints.isNotEmpty()) {
            draw.text("Name", columns.name.x + 4f, labelY, UiTheme.muted, LABEL_SIZE)
            draw.text("X", columns.x.x + 4f, labelY, UiTheme.muted, LABEL_SIZE)
            draw.text("Y", columns.y.x + 4f, labelY, UiTheme.muted, LABEL_SIZE)
            draw.text("Z", columns.z.x + 4f, labelY, UiTheme.muted, LABEL_SIZE)
            draw.text("Radius", columns.radius.x + 4f, labelY, UiTheme.muted, LABEL_SIZE)
            draw.text("Label", columns.label.x, labelY, UiTheme.muted, LABEL_SIZE)
            val allShown = shownCount == group.waypoints.size
            val all = columns.shown.copy(y = labelY - CHECKBOX / 2)
            draw.checkbox(all, allShown)
            if (draw.hovered(all)) tooltip = if (allShown) "Turn all off" else "Turn all on"
            press(all, groupViewport) { change(key) { it.withEveryPoint(!allShown) } }
        }
        val rowsTop = inner.y + 6f + COLUMN_HEAD + 2f
        for ((index, point) in group.waypoints.withIndex()) {
            val y = rowsTop + index * (POINT_ROW + POINT_GAP)
            if (y > groupViewport.bottom) break
            if (y + POINT_ROW < groupViewport.y) continue
            drawPoint(draw, key, group, index, point, pointBoxes(inner.x, y, inner.w, group.ordered))
        }
        val addY = rowsTop + group.waypoints.size * (POINT_ROW + POINT_GAP) + 2f
        val standingHere = host.island == group.island && host.position != null
        val add = button(draw, if (standingHere) "Add My Position" else "Add Waypoint", 0f, addY + SMALL_BUTTON / 2, SMALL_BUTTON, left = inner.x)
        if (draw.hovered(add) && !standingHere) tooltip = "Adds a waypoint to fill in, go to this island to add where you stand"
        press(add, groupViewport) { addPoint(key) }
    }

    private fun drawTemporary(draw: UiDraw, temporary: List<WaypointParser.Waypoint>, card: UiRect) {
        val head = card.copy(h = CARD_HEAD)
        draw.outlined(card, UiTheme.raised, UiTheme.divider, UiTheme.cardRadius)
        draw.divider(card.x, card.right, head.bottom)

        val clear = button(draw, "Clear", head.right - CARD_PAD, head.cy, SMALL_BUTTON)
        press(clear, groupViewport, action = ::clearTemporary)
        val save = button(draw, "Save as Group", clear.x - GAP, head.cy, SMALL_BUTTON)
        if (draw.hovered(save)) tooltip = "Keeps these waypoints as a saved group"
        press(save, groupViewport, action = ::saveTemporary)

        val titleX = head.x + CARD_PAD + 4f
        draw.text("Temporary", titleX, head.cy, maxWidth = save.x - GAP - titleX, strong = true)
        val summaryX = titleX + SkijaFonts.measureWidth("Temporary", UiTheme.bodySize, strong = true) + 12f
        draw.text(
            "${counted(temporary.size, "waypoint")} from chat and /gsm wp here", summaryX, head.cy + .5f,
            UiTheme.muted, UiTheme.smallSize, save.x - GAP - summaryX,
        )

        val now = host.now
        val left = card.x + CARD_PAD
        val right = card.right - CARD_PAD
        for ((index, waypoint) in temporary.withIndex()) {
            val row = UiRect(left, head.bottom + TEMPORARY_PAD + index * (POINT_ROW + POINT_GAP), right - left, POINT_ROW)
            if (row.y > groupViewport.bottom) break
            if (row.bottom < groupViewport.y) continue
            val delete = UiRect(row.right - ICON_BUTTON, row.cy - ICON_BUTTON / 2, ICON_BUTTON, ICON_BUTTON)
            draw.close(delete)
            press(delete, groupViewport) { removeTemporary(waypoint) }
            val lifetime = waypoint.expiresAt?.let { "${((it - now).coerceAtLeast(0) + 999) / 1000}s left" }.orEmpty()
            val lifetimeLeft = draw.textRight(lifetime, delete.x - GAP - 4f, row.cy, UiTheme.muted, UiTheme.smallSize)
            val positionLeft = draw.textRight(waypoint.position.toString(), lifetimeLeft - 12f, row.cy, UiTheme.secondary, FIELD_SIZE, mono = true)
            draw.textRight((index + 1).toString(), row.x + NUMBER_WIDTH - 6f, row.cy, UiTheme.muted, UiTheme.smallSize, mono = true)
            val nameX = row.x + NUMBER_WIDTH + 4f
            draw.text(waypoint.name, nameX, row.cy, UiTheme.text, FIELD_SIZE, positionLeft - 12f - nameX)
        }
    }

    private fun temporaryHeight(count: Int) = CARD_HEAD + TEMPORARY_PAD + count * (POINT_ROW + POINT_GAP) + TEMPORARY_PAD - POINT_GAP

    private fun drawPoint(draw: UiDraw, key: GroupKey, group: WaypointGroup, index: Int, point: SavedWaypoint, boxes: PointBoxes) {
        draw.checkbox(boxes.shown, point.enabled)
        if (draw.hovered(boxes.shown)) tooltip = if (point.enabled) "Shown in the world" else "Hidden"
        press(boxes.shown, groupViewport) { changePoint(key, index) { it.copy(enabled = !it.enabled) } }

        val dimmed = !point.enabled && editing?.field !in pointFields(key, index)
        val fields = UiRect(boxes.number.x, boxes.number.y, boxes.label.right - boxes.number.x, POINT_ROW)
        draw.faded(fields, if (dimmed) EditorRowActions.DIMMED else 1f) {
            draw.textRight((index + 1).toString(), boxes.number.right - 6f, boxes.number.cy, UiTheme.muted, UiTheme.smallSize, mono = true)
            drawPointSwatch(draw, key, group, index, point, boxes.swatch)
            drawField(draw, PointName(key, index), boxes.name, point.name.orEmpty(), if (group.ordered) "no name" else group.name)
            drawField(draw, Coordinate(key, index, Axis.X), boxes.x, point.x.toString(), "", mono = true)
            drawField(draw, Coordinate(key, index, Axis.Y), boxes.y, point.y.toString(), "", mono = true)
            drawField(draw, Coordinate(key, index, Axis.Z), boxes.z, point.z.toString(), "", mono = true)
            drawField(draw, Radius(key, index), boxes.radius, radiusText(point), "none", mono = true)
            draw.checkbox(boxes.label, point.showLabel)
        }
        if (draw.hovered(boxes.radius)) tooltip = "Ring around the point in blocks, marks an area"
        if (draw.hovered(boxes.label)) tooltip = "Shows the name in the world"
        press(boxes.label, groupViewport) { changePoint(key, index) { it.copy(showLabel = !it.showLabel) } }
        if (group.ordered) {
            moveButton(draw, boxes.up, Direction.UP, index > 0) { change(key) { it.withPointMoved(index, index - 1) } }
            moveButton(draw, boxes.down, Direction.DOWN, index < group.waypoints.lastIndex) { change(key) { it.withPointMoved(index, index + 1) } }
        }
        draw.close(boxes.delete)
        press(boxes.delete, groupViewport) { deletePoint(key, index) }
    }

    private fun drawPointSwatch(draw: UiDraw, key: GroupKey, group: WaypointGroup, index: Int, point: SavedWaypoint, box: UiRect) {
        val editingColor = colorEdit?.takeIf { it.group == key && it.point == index }
        draw.swatch(box, (editingColor?.setting?.value ?: group.colorOf(point)) or OPAQUE)
        if (editingColor != null) colorAnchor = box.copy(w = COLOR_POPUP_WIDTH)
        if (draw.hovered(box)) tooltip = if (point.color == null) "Uses the group color" else "Own color, right click for the group color"
        press(box, groupViewport, rightClick = { changePoint(key, index) { it.copy(color = null) } }) { toggleColorPicker(key, index) }
    }

    private fun moveButton(draw: UiDraw, box: UiRect, direction: Direction, possible: Boolean, move: () -> Unit) {
        if (!possible) {
            draw.chevron(box.cx, box.cy, direction, UiTheme.outline)
            return
        }
        val over = draw.hovered(box)
        if (over) draw.fill(box, if (draw.pressed) UiTheme.pressed else UiTheme.selected, UiTheme.controlRadius)
        draw.chevron(box.cx, box.cy, direction, if (over) UiTheme.text else UiTheme.secondary)
        if (over) tooltip = if (direction == Direction.UP) "Earlier in the route" else "Later in the route"
        press(box, groupViewport, action = move)
    }

    private fun drawField(
        draw: UiDraw, field: Field, box: UiRect, value: String, placeholder: String,
        mono: Boolean = false, strong: Boolean = false,
    ) {
        val current = editing?.takeIf { it.field == field }
        if (current != null) {
            current.input.draw(draw, box, placeholder, mono = mono, size = FIELD_SIZE)
        } else {
            if (draw.hovered(box)) draw.field(box, false) else draw.outlined(box, UiTheme.input, UiTheme.divider)
            val content = UiTextInput.content(box, mono = mono, size = FIELD_SIZE)
            if (value.isEmpty()) draw.text(placeholder, content.x, content.cy, UiTheme.muted, FIELD_SIZE, content.w, mono)
            else draw.text(value, content.x, content.cy, UiTheme.text, FIELD_SIZE, content.w, mono, strong)
        }
        if (groupViewport.intersects(box)) {
            hits += Hit(box, groupViewport, field) { x -> startEditing(field, UiTextInput.content(box, mono = mono, size = FIELD_SIZE), x, mono) }
        }
    }

    private fun drawPopups(draw: UiDraw, screen: UiRect) {
        formatBox = null
        colorBox = null
        formatMenu?.let { menu ->
            val anchor = formatAnchor
            if (anchor == null) formatMenu = null else formatBox = menu.draw(draw, anchor, screen, minWidth = 130f)
        }
        colorEdit?.let { edit ->
            val anchor = colorAnchor
            if (anchor == null || !groupViewport.intersects(anchor)) dismissColor() else colorBox = edit.picker.draw(draw, anchor, screen)
        }
    }

    private fun button(
        draw: UiDraw, label: String, right: Float, cy: Float, height: Float = UiTheme.controlHeight,
        primary: Boolean = false, left: Float? = null,
    ): UiRect {
        val size = if (height < UiTheme.controlHeight) UiTheme.smallSize else UiTheme.bodySize
        val width = SkijaFonts.measureWidth(label, size, strong = primary) + 24f
        val box = UiRect(left ?: (right - width), cy - height / 2, width, height)
        if (primary) draw.primaryButton(box, label) else if (height < UiTheme.controlHeight) smallButton(draw, box, label) else draw.button(box, label)
        return box
    }

    private fun smallButton(draw: UiDraw, box: UiRect, label: String) {
        val over = draw.hovered(box)
        draw.outlined(box, if (over && draw.pressed) UiTheme.pressed else if (over) UiTheme.selected else UiTheme.hover, if (over) UiTheme.edge else UiTheme.outline)
        draw.centered(label, box, if (over) UiTheme.text else UiTheme.secondary, UiTheme.smallSize)
    }

    private fun pointBoxes(left: Float, y: Float, width: Float, ordered: Boolean): PointBoxes {
        val delete = UiRect(left + width - ICON_BUTTON, y + (POINT_ROW - ICON_BUTTON) / 2, ICON_BUTTON, ICON_BUTTON)
        val moveWidth = if (ordered) MOVE_BUTTON else 0f
        val down = UiRect(delete.x - 2f - moveWidth, delete.y, moveWidth, ICON_BUTTON)
        val up = UiRect(down.x - moveWidth, delete.y, moveWidth, ICON_BUTTON)
        val shown = UiRect(left, y + (POINT_ROW - CHECKBOX) / 2, CHECKBOX, CHECKBOX)
        val number = UiRect(shown.right, y, NUMBER_WIDTH, POINT_ROW)
        val swatch = UiRect(number.right, y + (POINT_ROW - POINT_SWATCH) / 2, POINT_SWATCH, POINT_SWATCH)
        val label = UiRect(up.x - LABEL_WIDTH, shown.y, CHECKBOX, CHECKBOX)
        val radius = UiRect(label.x - GAP * 2 - RADIUS_WIDTH, y, RADIUS_WIDTH, POINT_ROW)
        val fieldsRight = radius.x - GAP
        val z = UiRect(fieldsRight - COORDINATE_WIDTH, y, COORDINATE_WIDTH, POINT_ROW)
        val yBox = UiRect(z.x - GAP - COORDINATE_WIDTH, y, COORDINATE_WIDTH, POINT_ROW)
        val x = UiRect(yBox.x - GAP - COORDINATE_WIDTH, y, COORDINATE_WIDTH, POINT_ROW)
        val nameLeft = swatch.right + GAP + 2f
        val name = UiRect(nameLeft, y, (x.x - GAP - nameLeft).coerceAtLeast(0f), POINT_ROW)
        return PointBoxes(shown, number, swatch, name, x, yBox, z, radius, label, up, down, delete)
    }

    private fun cardHeight(group: WaypointGroup): Float {
        if (key(group) !in expanded) return CARD_HEAD
        return CARD_HEAD + 6f + COLUMN_HEAD + 2f + group.waypoints.size * (POINT_ROW + POINT_GAP) + 2f + SMALL_BUTTON + CARD_PAD
    }

    private fun revealIn(group: WaypointGroup, card: UiRect, origin: Float) {
        val target = reveal?.takeIf { it.group == key(group) } ?: return
        reveal = null
        val top = card.y - origin
        val offset = when (target) {
            is GroupName -> 0f
            is PointName -> pointOffset(target.index)
            is Coordinate -> pointOffset(target.index)
            is Radius -> pointOffset(target.index)
        }
        val height = if (target is GroupName) CARD_HEAD else POINT_ROW
        groupScroll.reveal(top + offset - CARD_GAP, top + offset + height + CARD_GAP)
    }

    private fun pointOffset(index: Int) = CARD_HEAD + 6f + COLUMN_HEAD + 2f + index * (POINT_ROW + POINT_GAP)

    private fun press(box: UiRect, clip: UiRect? = null, rightClick: (() -> Unit)? = null, action: () -> Unit) {
        if (clip == null || clip.intersects(box)) hits += Hit(box, clip, null, rightClick) { action() }
    }

    private fun pointFields(key: GroupKey, index: Int): List<Field> =
        listOf(PointName(key, index)) + Axis.entries.map { Coordinate(key, index, it) } + Radius(key, index)

    private fun radiusText(point: SavedWaypoint) = if (point.radius > 0) point.radius.toString() else ""

    private fun key(group: WaypointGroup) = GroupKey(group.island, group.name)

    private fun resolve(key: GroupKey): GroupKey = renamed?.takeIf { it.from == key }?.to ?: key

    private fun resolve(field: Field): Field = when (field) {
        is GroupName -> field.copy(group = resolve(field.group))
        is PointName -> field.copy(group = resolve(field.group))
        is Coordinate -> field.copy(group = resolve(field.group))
        is Radius -> field.copy(group = resolve(field.group))
    }

    private fun group(key: GroupKey): WaypointGroup? {
        val current = resolve(key)
        return host.library.on(current.island).firstOrNull { it.name == current.name }
    }

    private fun counted(count: Int, noun: String) = if (count == 1) "1 $noun" else "$count ${noun}s"

    private fun formatLabel(format: WaypointFormat) = format.id.replaceFirstChar(Char::uppercase)

    private fun <T> edit(keepUndo: Boolean = false, change: (WaypointGroupBook) -> T): T? {
        val result = try {
            host.library.edit(change)
        } catch (error: IllegalArgumentException) {
            status = Status(error.message ?: "that didnt work", failed = true)
            return null
        } catch (error: IllegalStateException) {
            status = Status(error.message ?: "couldnt save waypoints", failed = true)
            return null
        }
        status = null
        if (!keepUndo) undo = null
        return result
    }

    private fun change(key: GroupKey, change: (WaypointGroup) -> WaypointGroup) {
        val current = resolve(key)
        edit { it.change(current.island, current.name, change) }
    }

    private fun changePoint(key: GroupKey, index: Int, change: (SavedWaypoint) -> SavedWaypoint) = change(key) { group ->
        group.waypoints.getOrNull(index)?.let { group.withPoint(index, change(it)) } ?: group
    }

    private fun select(mode: String) {
        if (island == mode) return
        dismissPopups()
        island = mode
        groupScroll.reset()
    }

    private fun toggleExpanded(key: GroupKey) {
        val current = resolve(key)
        if (!expanded.remove(current)) expanded += current
    }

    private fun createGroup() {
        val created = edit { it.create(island, "Group") } ?: return
        val key = key(created)
        expanded += key
        startEditing(GroupName(key))
    }

    private fun deleteGroup(key: GroupKey) {
        val current = resolve(key)
        val before = host.library.groups
        val removed = edit(keepUndo = true) { it.remove(current.island, current.name) } ?: return
        expanded -= current
        toggles -= current
        undo = Undo(before)
        status = Status("deleted ${removed.name}", failed = false)
    }

    private fun deletePoint(key: GroupKey, index: Int) {
        val group = group(key) ?: return
        if (index !in group.waypoints.indices) return
        val before = host.library.groups
        edit(keepUndo = true) { it.change(group.island, group.name) { current -> current.withoutPoint(index) } } ?: return
        undo = Undo(before)
        status = Status("removed waypoint ${index + 1} from ${group.name}", failed = false)
    }

    private fun addPoint(key: GroupKey) {
        val group = group(key) ?: return
        val standing = host.position?.takeIf { host.island == group.island }
        val position = standing ?: group.waypoints.lastOrNull()?.position ?: WaypointParser.Position(0, DEFAULT_Y, 0)
        edit { it.change(group.island, group.name) { current -> current.withPoint(SavedWaypoint(position.x, position.y, position.z)) } } ?: return
        val added = key(group)
        expanded += added
        startEditing(if (standing != null) PointName(added, group.waypoints.size) else Coordinate(added, group.waypoints.size, Axis.X))
    }

    private fun removeTemporary(waypoint: WaypointParser.Waypoint) {
        host.removeTemporary(waypoint)
        status = Status("removed ${waypoint.name}", failed = false)
    }

    private fun clearTemporary() {
        host.temporary.forEach(host::removeTemporary)
        status = Status("temporary waypoints cleared", failed = false)
    }

    private fun saveTemporary() {
        val here = host.island ?: return
        val temporary = host.temporary
        if (temporary.isEmpty()) return
        val points = temporary.map { SavedWaypoint(it.position.x, it.position.y, it.position.z, it.label ?: it.sender) }
        val saved = edit { book ->
            val created = book.create(here, "Waypoints")
            book.change(here, created.name) { it.copy(waypoints = points) } ?: created
        } ?: return
        temporary.forEach(host::removeTemporary)
        val key = key(saved)
        expanded += key
        startEditing(GroupName(key))
    }

    private fun undoLast() {
        val saved = undo ?: return
        edit { it.restore(saved.groups) } ?: return
        status = Status("restored", failed = false)
    }

    private fun copy(groups: List<WaypointGroup>) {
        val filled = groups.filter { it.waypoints.isNotEmpty() }
        if (filled.isEmpty()) {
            status = Status("nothing to copy", failed = true)
            return
        }
        host.clipboard = WaypointFormats.encode(format, filled)
        status = Status("copied ${counted(filled.sumOf { it.waypoints.size }, "waypoint")} as ${format.id}", failed = false)
    }

    private fun importClipboard() {
        val imported = try {
            host.library.import(host.clipboard, island)
        } catch (error: IllegalArgumentException) {
            status = Status(error.message ?: "invalid waypoints", failed = true)
            return
        } catch (error: IllegalStateException) {
            status = Status(error.message ?: "couldnt import waypoints", failed = true)
            return
        }
        undo = null
        status = Status(WaypointLibrary.importSummary(imported), failed = false)
        if (imported.none { it.island == island }) imported.firstOrNull()?.let { select(it.island) }
    }

    private fun toggleFormatMenu() {
        dismissColor()
        formatMenu = if (formatMenu != null) null else DropdownPopup(WaypointFormat.entries.map(::formatLabel)) { formatLabel(format) }
    }

    private fun chooseFormat(label: String) {
        WaypointFormat.entries.firstOrNull { formatLabel(it) == label }?.let { format = it }
        formatMenu = null
    }

    private fun toggleColorPicker(key: GroupKey, point: Int?) {
        val current = resolve(key)
        val open = colorEdit?.let { it.group == current && it.point == point } == true
        dismissPopups()
        if (open) return
        val group = group(current) ?: return
        val color = if (point == null) group.color else group.colorOf(group.waypoints.getOrNull(point) ?: return)
        val setting = ColorSetting("group_color", "Group Color", null, color or OPAQUE, Int.serializer(), alpha = false)
        colorEdit = ColorEdit(current, point, setting, ColorPickerPopup(setting) {})
    }

    private fun dismissColor() {
        val edit = colorEdit ?: return
        colorEdit = null
        colorDrag = null
        edit.picker.dismiss()
        val color = edit.setting.value or OPAQUE
        val group = group(edit.group) ?: return
        if (edit.point == null) {
            if (group.color != color) change(edit.group) { it.copy(color = color) }
        } else if (group.waypoints.getOrNull(edit.point)?.let { group.colorOf(it) or OPAQUE } != color) {
            changePoint(edit.group, edit.point) { it.copy(color = color.takeIf { own -> own != group.color or OPAQUE }) }
        }
    }

    private fun dismissPopups() {
        formatMenu = null
        dismissColor()
    }

    private fun value(field: Field): String? {
        val group = group(field.group) ?: return null
        return when (field) {
            is GroupName -> group.name
            is PointName -> group.waypoints.getOrNull(field.index)?.let { it.name.orEmpty() }
            is Coordinate -> group.waypoints.getOrNull(field.index)?.let {
                when (field.axis) {
                    Axis.X -> it.x
                    Axis.Y -> it.y
                    Axis.Z -> it.z
                }.toString()
            }
            is Radius -> group.waypoints.getOrNull(field.index)?.let(::radiusText)
        }
    }

    private fun startEditing(target: Field, content: UiRect? = null, x: Float = 0f, mono: Boolean = false) {
        val current = editing
        if (current != null && current.field == target && content != null) {
            current.input.focus(x, content, mono, FIELD_SIZE)
            return
        }
        commitEditing()
        val field = resolve(target)
        val input = UiTextInput(value(field) ?: return)
        if (content != null) input.focus(x, content, mono, FIELD_SIZE) else {
            input.selectAll()
            reveal = field
        }
        editing = Editing(field, input)
    }

    private fun commitEditing(): Boolean {
        val current = editing ?: return true
        editing = null
        current.input.active = false
        val text = current.input.value
        val group = group(current.field.group) ?: return true
        return when (val field = current.field) {
            is GroupName -> {
                if (WaypointGroup.cleanName(text) == group.name) return true
                val updated = edit { it.rename(group.island, group.name, text) } ?: return false
                rekey(field.group, key(updated))
                true
            }
            is PointName -> {
                val point = group.waypoints.getOrNull(field.index) ?: return true
                edit { it.change(group.island, group.name) { g -> g.withPoint(field.index, point.copy(name = WaypointParser.cleanLabel(text))) } } != null
            }
            is Coordinate -> {
                val point = group.waypoints.getOrNull(field.index) ?: return true
                val number = text.trim().toIntOrNull()
                if (number == null) {
                    status = Status("${field.axis.label} must be a whole number", failed = true)
                    return false
                }
                val moved = when (field.axis) {
                    Axis.X -> point.copy(x = number)
                    Axis.Y -> point.copy(y = number)
                    Axis.Z -> point.copy(z = number)
                }
                if (!moved.position.valid) {
                    status = Status("${field.axis.label} is out of range", failed = true)
                    return false
                }
                edit { it.change(group.island, group.name) { g -> g.withPoint(field.index, moved) } } != null
            }
            is Radius -> {
                val point = group.waypoints.getOrNull(field.index) ?: return true
                val radius = text.trim().ifEmpty { "0" }.toIntOrNull()
                if (radius == null || radius !in 0..SavedWaypoint.MAX_RADIUS) {
                    status = Status("radius can be 0 to ${SavedWaypoint.MAX_RADIUS}", failed = true)
                    return false
                }
                edit { it.change(group.island, group.name) { g -> g.withPoint(field.index, point.copy(radius = radius)) } } != null
            }
        }
    }

    private fun cancelEditing() {
        editing?.input?.active = false
        editing = null
    }

    private fun rekey(from: GroupKey, to: GroupKey) {
        if (from == to) return
        renamed = Renamed(from, to)
        if (expanded.remove(from)) expanded += to
        toggles.remove(from)?.let { toggles[to] = it }
    }

    private fun moveFocus(backward: Boolean) {
        val current = editing?.field
        if (!commitEditing()) return
        val fields = buildList {
            for (group in host.library.on(island)) {
                val key = key(group)
                add(GroupName(key))
                if (key !in expanded) continue
                for (index in group.waypoints.indices) addAll(pointFields(key, index))
            }
        }
        if (fields.isEmpty()) return
        startEditing(nextEditorControl(fields, current?.let(::resolve), backward))
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        val x = toUi(event.x())
        val y = toUi(event.y())
        return click(x, y, event.button())
    }

    internal fun click(x: Float, y: Float, button: Int = InputConstants.MOUSE_BUTTON_LEFT): Boolean {
        val left = button == InputConstants.MOUSE_BUTTON_LEFT
        formatMenu?.let { menu ->
            val option = if (left && formatBox?.contains(x, y) == true) menu.optionAt(x, y) else null
            if (option != null) chooseFormat(option) else if (formatBox?.contains(x, y) != true) formatMenu = null
            return true
        }
        colorEdit?.let { edit ->
            if (left && colorBox?.contains(x, y) == true) {
                edit.picker.click(x, y) { drag ->
                    colorDrag = drag
                    drag(x, y)
                }
            } else dismissColor()
            return true
        }
        if (!left) {
            val rightClick = if (button == InputConstants.MOUSE_BUTTON_RIGHT) hitAt(x, y)?.rightClick else null
            rightClick?.invoke()
            return rightClick != null
        }
        if (islandScroll.click(x, y) || groupScroll.click(x, y)) {
            commitEditing()
            return true
        }
        val hit = hitAt(x, y)
        if (hit?.field == null || hit.field != editing?.field) commitEditing()
        hit?.activate?.invoke(x)
        return true
    }

    private fun hitAt(x: Float, y: Float) = hits.lastOrNull { it.bounds.contains(x, y) && (it.clip == null || it.clip.contains(x, y)) }

    override fun mouseScrolled(x: Double, y: Double, scrollX: Double, scrollY: Double): Boolean {
        val ux = toUi(x)
        val uy = toUi(y)
        formatMenu?.let {
            if (formatBox?.contains(ux, uy) == true) it.scroll(scrollY)
            return true
        }
        if (colorEdit != null) return true
        return islandScroll.wheel(ux, uy, scrollY) || groupScroll.wheel(ux, uy, scrollY)
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        colorDrag?.let {
            it(toUi(event.x()), toUi(event.y()))
            return true
        }
        val y = toUi(event.y())
        return islandScroll.drag(y) || groupScroll.drag(y)
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        if (colorDrag != null) {
            colorDrag = null
            return true
        }
        val island = islandScroll.release()
        return groupScroll.release() || island
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        formatMenu?.let { menu ->
            when {
                event.isEscape -> formatMenu = null
                event.isConfirmation -> chooseFormat(menu.focusedOption)
                event.key() == InputConstants.KEY_UP -> menu.move(-1)
                event.key() == InputConstants.KEY_DOWN -> menu.move(1)
            }
            return true
        }
        colorEdit?.let { edit ->
            if (edit.picker.editingHex) edit.picker.key(event) else if (event.isEscape || event.isConfirmation) dismissColor()
            return true
        }
        if (event.key() == InputConstants.KEY_TAB) {
            moveFocus(event.hasShiftDown())
            return true
        }
        val current = editing
        if (current == null) {
            if (event.isPaste) {
                importClipboard()
                return true
            }
            return super.keyPressed(event)
        }
        when {
            event.isEscape -> cancelEditing()
            event.isConfirmation -> commitEditing()
            else -> current.input.key(event)
        }
        return true
    }

    override fun charTyped(event: CharacterEvent): Boolean {
        colorEdit?.let { return it.picker.type(event) }
        val current = editing ?: return false
        if (current.field is Coordinate && !event.codepointAsString().all { it.isDigit() || it == '-' }) return true
        if (current.field is Radius && !event.codepointAsString().all(Char::isDigit)) return true
        current.input.type(event)
        return true
    }

    public override fun canClose(): Boolean {
        dismissPopups()
        return commitEditing()
    }

    override fun removed() {
        cancelEditing()
        islandScroll.release()
        groupScroll.release()
        super.removed()
    }

    private companion object {
        const val OPAQUE = 0xFF000000.toInt()
        const val HEADER_HEIGHT = 48f
        const val PAD = 18f
        const val TOP_PAD = 12f
        const val GAP = 6f
        const val SIDEBAR_WIDTH = 200f
        const val ISLAND_ROW = 30f
        const val CARD_HEAD = 44f
        const val CARD_GAP = 8f
        const val CARD_PAD = 10f
        const val COLUMN_HEAD = 15f
        const val POINT_ROW = 26f
        const val POINT_GAP = 4f
        const val FIELD_HEIGHT = 28f
        const val FIELD_SIZE = 12f
        const val LABEL_SIZE = 11f
        const val NUMBER_WIDTH = 30f
        const val COORDINATE_WIDTH = 74f
        const val RADIUS_WIDTH = 58f
        const val LABEL_WIDTH = 34f
        const val CHECKBOX = 14f
        const val POINT_SWATCH = 16f
        const val COUNT_WIDTH = 104f
        const val COLOR_POPUP_WIDTH = 216f
        const val ICON_BUTTON = 24f
        const val MOVE_BUTTON = 22f
        const val SMALL_BUTTON = 24f
        const val TEMPORARY_PAD = 8f
        const val DEFAULT_Y = 64
    }
}
