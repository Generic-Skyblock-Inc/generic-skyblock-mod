package dev.gsm.features.dungeons.tracker

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.features.dungeons.DungeonFloor
import dev.gsm.features.dungeons.tracker.DungeonRunTracker.History
import dev.gsm.features.dungeons.tracker.RunHistoryModel.Detail
import dev.gsm.features.dungeons.tracker.RunHistoryModel.Filter
import dev.gsm.features.dungeons.tracker.RunHistoryModel.LootLine
import dev.gsm.features.dungeons.tracker.RunHistoryModel.LootWorth
import dev.gsm.features.dungeons.tracker.RunHistoryModel.MeterGain
import dev.gsm.features.dungeons.tracker.RunHistoryModel.Outcome
import dev.gsm.features.dungeons.tracker.RunHistoryModel.Row
import dev.gsm.features.dungeons.tracker.RunHistoryModel.Source
import dev.gsm.features.dungeons.tracker.RunHistoryModel.Summary
import dev.gsm.features.dungeons.tracker.RunHistoryModel.View
import dev.gsm.features.dungeons.tracker.RunTrackerLogic.Options
import dev.gsm.features.dungeons.tracker.RunTrackerLogic.Totals
import dev.gsm.features.general.profileviewer.ProfileDraw
import dev.gsm.features.general.profileviewer.ProfileOverlayQueue
import dev.gsm.features.general.profileviewer.ProfilePlayerModel
import dev.gsm.ui.screen.GsmSkijaScreen
import dev.gsm.ui.screen.MenuCards
import dev.gsm.ui.skija.Direction
import dev.gsm.ui.skija.DropdownPopup
import dev.gsm.ui.skija.SkijaFonts
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiIcon
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiScroll
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ColorUtil
import dev.gsm.util.ShortTimeUnit
import dev.gsm.util.formatCoins
import dev.gsm.util.formatDecimal
import dev.gsm.util.formatDuration
import dev.gsm.util.formatInteger
import dev.gsm.util.formatShortDurationToMinutes
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import java.time.ZoneId

internal class RunHistoryScreen(
    parent: Screen?,
    private val history: () -> History = DungeonRunTracker::history,
    private val deleteRun: (Long) -> Unit = DungeonRunTracker::deleteRun,
) : GsmSkijaScreen("Run History", parent) {
    private sealed interface Selection {
        data object AllRuns : Selection
        data class Run(val startedAt: Long) : Selection
    }

    private sealed interface Target {
        data object Close : Target
        data object FloorMenu : Target
        data class Range(val range: RunRange) : Target
        data class Select(val selection: Selection) : Target
        data class Delete(val startedAt: Long) : Target
    }

    private sealed interface Mark {
        data object Coins : Mark
        data class Item(val id: String?) : Mark
        data class Chest(val type: String) : Mark
    }

    private sealed interface Line {
        val height: Float
    }

    private class TableRow(
        val mark: Mark,
        val name: String,
        val nameColor: Int,
        val note: String? = null,
        val heading: Boolean = false,
        val indent: Float = 0f,
        val spaceAbove: Float = 0f,
        val qty: String = "",
        val each: String = "",
        val total: String = "",
        val totalColor: Int = UiTheme.text,
    ) : Line {
        override val height get() = spaceAbove + TABLE_ROW
    }

    private class Notice(val title: String, val hint: String) : Line {
        override val height get() = NOTICE_HEIGHT
    }

    private class Hit(val box: UiRect, val clip: UiRect?, val target: Target)
    private data class ViewKey(val revision: Int, val options: Options, val sessionStartedAt: Long, val filter: Filter, val selection: Selection)
    private class Open(val row: Row, val detail: Detail)
    private class Built(val key: ViewKey, val at: Long, val view: View, val options: Options, val open: Open?)

    private val runScroll = UiScroll()
    private val lootScroll = UiScroll()
    private val hits = ArrayList<Hit>()
    private val icons = ProfileOverlayQueue()
    private val iconModels = ProfilePlayerModel()
    private val looks = LootLooks()
    private var filter = history().let { Filter(RunHistoryModel.defaultRange(it.entries, it.sessionStartedAt), floor = null) }
    private var selection: Selection = Selection.AllRuns
    private var deleteArmed = false
    private var built: Built? = null
    private var floorMenu: DropdownPopup? = null
    private var floorButton = NOWHERE
    private var floorMenuBox = NOWHERE

    override fun uiScale() = framedMenuScale()

    private fun current(): Built {
        val recorded = history()
        val now = System.currentTimeMillis()
        val key = ViewKey(recorded.revision, recorded.options, recorded.sessionStartedAt, filter, selection)
        built?.takeIf { it.key == key && now - it.at in 0 until REBUILD_MS }?.let { return it }
        val source = Source(recorded.entries, recorded.options, recorded.sessionStartedAt, recorded.price)
        val view = RunHistoryModel.build(source, filter, now, ZoneId.systemDefault())
        val open = (selection as? Selection.Run)?.let { view.row(it.startedAt) }
            ?.let { Open(it, RunHistoryModel.detail(it, recorded.options.countMeter, recorded.price)) }
        filter = view.filter
        if (open == null) show(Selection.AllRuns)
        return Built(key.copy(filter = filter, selection = selection), now, view, recorded.options, open).also { built = it }
    }

    internal override fun draw(draw: UiDraw, seconds: Float) {
        val shown = current()
        val screen = UiRect(0f, 0f, uiWidth, uiHeight)
        val frame = MenuCards.frame(screen)
        val header = frame.copy(h = HEADER_HEIGHT)
        val content = UiRect(frame.x + PAD, header.bottom, (frame.w - PAD * 2).coerceAtLeast(0f), (frame.h - HEADER_HEIGHT).coerceAtLeast(0f))

        draw.shadow(frame, UiTheme.frameRadius)
        draw.outlined(frame, UiTheme.panel, UiTheme.outline, UiTheme.frameRadius)
        draw.divider(frame.x, frame.right, header.bottom)
        draw.border(frame, UiTheme.outline, UiTheme.frameRadius)

        hits.clear()
        icons.reset()
        floorButton = NOWHERE
        floorMenuBox = NOWHERE
        val menu = floorMenu
        draw.withHoverSuppressed(menu != null) {
            drawHeader(draw, header, shown.view)
            if (shown.view.recorded == 0) {
                drawNotice(draw, content, "No Runs Yet", "finish a dungeon run with the tracker on and it shows up here", UiIcon.DUNGEONS)
                runScroll.layout(NOWHERE, 0f, seconds)
                lootScroll.layout(NOWHERE, 0f, seconds)
            } else {
                val tiles = UiRect(content.x, content.y + SECTION_GAP, content.w, TILE_HEIGHT)
                val panesTop = tiles.bottom + PANE_GAP
                val panesHeight = (frame.bottom - BOTTOM_PAD - panesTop).coerceAtLeast(0f)
                val listWidth = minOf(LIST_WIDTH, content.w * LIST_SHARE)
                val list = UiRect(content.x, panesTop, listWidth, panesHeight)
                val loot = UiRect(list.right + PANE_GAP, panesTop, (content.right - list.right - PANE_GAP).coerceAtLeast(0f), panesHeight)
                drawTiles(draw, tiles, shown)
                drawRuns(draw, list, shown, seconds)
                val open = shown.open
                if (open == null) drawSummary(draw, loot, shown.view, seconds) else drawRun(draw, loot, open, seconds)
            }
        }
        if (menu != null && floorButton.w > 0f) {
            floorMenuBox = menu.draw(draw, floorButton, screen, minWidth = FLOOR_BUTTON_WIDTH)
            icons.occlusions += floorMenuBox
        } else {
            floorMenu = null
        }
    }

    override fun extractOverUi(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, scale: Float) {
        icons.extract(graphics, iconModels, mouseX, mouseY, scale)
    }

    private fun drawHeader(draw: UiDraw, header: UiRect, view: View) {
        val closeBox = MenuCards.closeBox(header)
        draw.close(closeBox)
        hits += Hit(closeBox, null, Target.Close)
        var right = closeBox.x - CONTROL_GAP
        val left = header.x + PAD
        if (view.recorded == 0) {
            draw.title(TITLE, left, header.cy, right - left)
            return
        }
        if (view.floors.size > 1) {
            val box = UiRect(right - FLOOR_BUTTON_WIDTH, header.cy - CONTROL_HEIGHT / 2, FLOOR_BUTTON_WIDTH, CONTROL_HEIGHT)
            val open = floorMenu != null
            val over = draw.hovered(box)
            draw.outlined(
                box,
                if (over) UiTheme.hover else UiTheme.raised,
                if (open) UiTheme.accent else if (over) UiTheme.edge else UiTheme.outline,
            )
            draw.text(view.filter.floor?.name ?: ALL_FLOORS, box.x + 10f, box.cy, UiTheme.text, UiTheme.smallSize, box.w - 32f)
            draw.chevron(box.right - 13f, box.cy, if (open) Direction.UP else Direction.DOWN, if (over) UiTheme.text else UiTheme.secondary)
            hits += Hit(box, null, Target.FloorMenu)
            floorButton = box
            right = box.x - CONTROL_GAP
        }
        right = drawRanges(draw, right, header.cy, view.filter.range) - CONTROL_GAP
        val recorded = if (view.recorded == 1) "1 run recorded" else "${formatInteger(view.recorded)} runs recorded"
        MenuCards.title(draw, TITLE, recorded, left, header.cy, right)
    }

    private fun drawRanges(draw: UiDraw, right: Float, cy: Float, active: RunRange): Float {
        val widths = RunRange.entries.map { SkijaFonts.measureWidth(it.label, UiTheme.smallSize, strong = true) + SEGMENT_PAD * 2 }
        val track = UiRect(right - widths.sum() - SEGMENT_INSET * 2, cy - CONTROL_HEIGHT / 2, widths.sum() + SEGMENT_INSET * 2, CONTROL_HEIGHT)
        draw.outlined(track, UiTheme.input, UiTheme.outline)
        var x = track.x + SEGMENT_INSET
        RunRange.entries.forEachIndexed { index, range ->
            val box = UiRect(x, track.y + SEGMENT_INSET, widths[index], track.h - SEGMENT_INSET * 2)
            val on = range == active
            val over = draw.hovered(box)
            if (on) draw.fill(box, UiTheme.accent, UiTheme.markRadius) else if (over) draw.fill(box, UiTheme.hover, UiTheme.markRadius)
            draw.centered(
                range.label, box, if (on) UiTheme.onAccent else if (over) UiTheme.text else UiTheme.secondary, UiTheme.smallSize, strong = on,
            )
            hits += Hit(box, null, Target.Range(range))
            x += widths[index]
        }
        return track.x
    }

    private fun drawTiles(draw: UiDraw, area: UiRect, shown: Built) {
        val totals = shown.view.totals
        val summary = shown.view.summary
        val unit = (area.w - TILE_GAP * 4) / (HERO_WEIGHT + 4)
        var x = area.x
        fun next(weight: Float) = UiRect(x, area.y, unit * weight, area.h).also { x = it.right + TILE_GAP }

        drawRateTile(draw, next(HERO_WEIGHT), totals)
        val chests = if (summary.chests == 1) "1 chest" else "${formatInteger(summary.chests)} chests"
        drawTile(
            draw, next(1f), "Profit", formatCoins(totals.profit), RunHistoryPalette.coins(totals.profit, UiTheme.text),
            if (summary.chests == 0) "no chests opened" else "$chests, ${formatCoins(summary.chestCost)} spent", "est".takeIf { totals.estimated },
        )
        val average = totals.averageRunMs?.let { "avg ${formatDuration(it)}" } ?: "nothing in this range"
        drawTile(
            draw, next(1f), "Runs", formatInteger(totals.runs), UiTheme.text,
            if (totals.unclaimed > 0) "$average, ${totals.unclaimed} unclaimed" else average,
        )
        drawTile(
            draw, next(1f), "Time", shortTime(totals.timeMs), UiTheme.text,
            when {
                !shown.options.countDowntime -> "downtime not counted"
                totals.downtimeMs > 0 -> "${shortTime(totals.downtimeMs)} downtime"
                else -> "no downtime"
            },
        )
        drawMeterTile(draw, next(1f), shown.options, totals, summary)
    }

    private fun drawRateTile(draw: UiDraw, box: UiRect, totals: Totals) {
        val rate = totals.perHour
        val tint = if (rate == null) UiTheme.muted else RunHistoryPalette.coins(rate, UiTheme.text)
        draw.outlined(box, ColorUtil.withAlpha(tint, HERO_FILL_ALPHA), ColorUtil.withAlpha(tint, HERO_EDGE_ALPHA), UiTheme.cardRadius)
        val x = box.x + TILE_PAD
        val width = box.w - TILE_PAD * 2
        draw.text("Per Hour", x, box.y + TILE_LABEL_Y, UiTheme.secondary, UiTheme.smallSize, width)
        draw.text(rate?.let(::formatCoins) ?: "-", x, box.y + TILE_VALUE_Y, tint, HERO_VALUE_SIZE, width, strong = true)
        val note = if (rate == null) "not enough time yet" else "over ${shortTime(totals.timeMs)}"
        draw.text(note, x, box.y + TILE_NOTE_Y, UiTheme.muted, NOTE_SIZE, width)
    }

    private fun drawTile(draw: UiDraw, box: UiRect, label: String, value: String, valueColor: Int, note: String, tag: String? = null) {
        draw.card(box)
        val x = box.x + TILE_PAD
        val width = box.w - TILE_PAD * 2
        draw.text(label, x, box.y + TILE_LABEL_Y, UiTheme.muted, UiTheme.smallSize, width)
        draw.text(value, x, box.y + TILE_VALUE_Y, valueColor, TILE_VALUE_SIZE, width, strong = true)
        if (tag != null) {
            val tagX = x + SkijaFonts.measureWidth(value, TILE_VALUE_SIZE, strong = true) + 6f
            draw.text(tag, tagX, box.y + TILE_VALUE_Y + 2f, UiTheme.muted, NOTE_SIZE, box.right - TILE_PAD - tagX)
        }
        draw.text(note, x, box.y + TILE_NOTE_Y, UiTheme.muted, NOTE_SIZE, width)
    }

    private fun drawMeterTile(draw: UiDraw, box: UiRect, options: Options, totals: Totals, summary: Summary) {
        val gain = summary.meters.firstOrNull()
        if (gain == null) {
            drawTile(draw, box, "RNG Meter", "-", UiTheme.muted, if (options.countMeter) "nothing earned" else "not counted")
            return
        }
        val color = looks.color(gain.itemId)
        drawTile(draw, box, "RNG Meter", formatCoins(totals.meterProfit), RunHistoryPalette.coins(totals.meterProfit, UiTheme.text), "")
        val x = box.x + TILE_PAD
        val right = box.right - TILE_PAD
        val shareLeft = textEnd(draw, percent(gain.fraction), right, box.y + TILE_NOTE_Y, UiTheme.secondary, NOTE_SIZE)
        draw.text(gain.item, x, box.y + TILE_NOTE_Y, color, NOTE_SIZE, shareLeft - 8f - x)
        ProfileDraw.progressBar(draw, UiRect(x, box.bottom - METER_BAR_BOTTOM, right - x, METER_BAR_HEIGHT), gain.fraction, color)
    }

    private fun drawRuns(draw: UiDraw, pane: UiRect, shown: Built, seconds: Float) {
        draw.card(pane)
        val view = shown.view
        val head = UiRect(pane.x + ROW_INSET, pane.y + ROW_INSET, pane.w - ROW_INSET * 2, PANE_HEAD - ROW_INSET * 2)
        val allSelected = selection == Selection.AllRuns
        drawRowBackdrop(draw, head, allSelected)
        hits += Hit(head, null, Target.Select(Selection.AllRuns))
        val labelX = head.x + ROW_PAD + 2f
        draw.text("All Runs", labelX, head.cy, UiTheme.text, UiTheme.bodySize, strong = true)
        val countX = labelX + SkijaFonts.measureWidth("All Runs", UiTheme.bodySize, strong = true) + 8f
        draw.text(formatInteger(view.totals.runs), countX, head.cy, UiTheme.muted, UiTheme.smallSize)
        textEnd(
            draw, formatCoins(view.totals.profit), head.right - ROW_PAD, head.cy, RunHistoryPalette.coins(view.totals.profit, UiTheme.secondary),
            UiTheme.bodySize, strong = true,
        )

        val listTop = pane.y + PANE_HEAD
        draw.divider(pane.x + draw.hairline, pane.right - draw.hairline, listTop)
        val viewport = UiRect(pane.x, listTop + draw.hairline, pane.w, (pane.bottom - draw.hairline * 2 - listTop).coerceAtLeast(0f))
        val days = view.days
        if (days.isEmpty()) {
            drawNotice(draw, viewport, "No Runs Here", "nothing in this range, try a wider one")
            runScroll.layout(viewport, 0f, seconds)
            return
        }
        val contentHeight = days.sumOf { (DAY_HEAD + it.rows.size * RUN_ROW).toDouble() }.toFloat() + LIST_END_PAD
        val origin = viewport.y - runScroll.layout(viewport, contentHeight, seconds, trackInset = 4f)
        draw.clipped(viewport) {
            var y = origin
            for (day in days) {
                if (y + DAY_HEAD > viewport.y && y < viewport.bottom) drawDay(draw, day, UiRect(head.x, y, head.w, DAY_HEAD))
                y += DAY_HEAD
                for (row in day.rows) {
                    if (y + RUN_ROW > viewport.y && y < viewport.bottom) drawRunRow(draw, row, UiRect(head.x, y, head.w, RUN_ROW), viewport)
                    y += RUN_ROW
                }
            }
        }
        runScroll.draw(draw)
    }

    private fun drawRowBackdrop(draw: UiDraw, box: UiRect, selected: Boolean) {
        if (selected) {
            draw.fill(box, UiTheme.accent(SELECTED_FILL_ALPHA), UiTheme.controlRadius)
        } else {
            draw.rowHover(box)
        }
    }

    private fun drawDay(draw: UiDraw, day: RunHistoryModel.Day, box: UiRect) {
        val cy = box.y + DAY_TEXT_Y
        draw.text(day.label, box.x + ROW_PAD, cy, UiTheme.secondary, UiTheme.smallSize, strong = true)
        val profit = day.totals.profit
        val profitLeft = draw.textRight(formatCoins(profit), box.right - ROW_PAD, cy, RunHistoryPalette.coins(profit, UiTheme.muted), UiTheme.smallSize)
        val runs = day.rows.size
        draw.textRight(if (runs == 1) "1 run" else "$runs runs", profitLeft - 10f, cy, UiTheme.muted, UiTheme.smallSize)
    }

    private fun drawRunRow(draw: UiDraw, row: Row, block: UiRect, viewport: UiRect) {
        val run = row.run
        val box = UiRect(block.x, block.y + 1f, block.w, block.h - 2f)
        drawRowBackdrop(draw, box, selection == Selection.Run(run.startedAt))
        hits += Hit(box, viewport, Target.Select(Selection.Run(run.startedAt)))

        val failed = row.outcome == Outcome.Failed
        val cy = box.cy
        drawFloorBadge(draw, box.x + COLUMN_BADGE, cy, run.floor, muted = failed)
        draw.text(row.timeOfDay, box.x + COLUMN_STARTED, cy, UiTheme.muted, UiTheme.smallSize)
        drawGrade(draw, box.x + COLUMN_GRADE, cy, run.grade, muted = failed)
        draw.text(run.score.toString(), box.x + COLUMN_SCORE, cy, UiTheme.muted, UiTheme.smallSize)
        draw.text(formatDuration(run.durationMs), box.x + COLUMN_DURATION, cy, if (failed) UiTheme.muted else UiTheme.secondary)

        val pay = row.pay
        val valueRight = box.right - ROW_PAD
        val payLeft = if (pay == null) draw.textRight("-", valueRight, cy, UiTheme.muted) else {
            val tint = RunHistoryPalette.coins(pay.coins, UiTheme.secondary)
            val coinsLeft = textEnd(draw, formatCoins(pay.coins), valueRight, cy, tint, UiTheme.bodySize, strong = true)
            if (pay.estimated) draw.textRight("est", coinsLeft - 5f, cy + .5f, UiTheme.muted, NOTE_SIZE) else coinsLeft
        }
        val chestsX = box.x + COLUMN_CHESTS
        val chestsWidth = payLeft - 8f - chestsX
        when (val outcome = row.outcome) {
            is Outcome.Opened -> outcome.chests.forEachIndexed { index, type ->
                drawChestMark(draw, chestsX + index * (CHEST_MARK + CHEST_MARK_GAP) + CHEST_MARK / 2, cy, type)
            }
            Outcome.Unclaimed -> draw.text("unclaimed", chestsX, cy, RunHistoryPalette.UNCLAIMED, NOTE_SIZE, chestsWidth)
            Outcome.Failed -> draw.text("failed", chestsX, cy, UiTheme.muted, NOTE_SIZE, chestsWidth)
        }
    }

    private fun drawFloorBadge(draw: UiDraw, x: Float, cy: Float, floor: DungeonFloor, muted: Boolean = false): UiRect {
        val color = if (muted) UiTheme.muted else RunHistoryPalette.floor(floor)
        val box = UiRect(x, cy - BADGE_HEIGHT / 2, BADGE_WIDTH, BADGE_HEIGHT)
        draw.outlined(box, ColorUtil.withAlpha(color, BADGE_FILL_ALPHA), ColorUtil.withAlpha(color, BADGE_EDGE_ALPHA), BADGE_RADIUS)
        draw.centered(floor.name, box, color, NOTE_SIZE, strong = true)
        return box
    }

    private fun drawGrade(draw: UiDraw, x: Float, cy: Float, grade: String, muted: Boolean) {
        val color = if (muted) UiTheme.muted else RunHistoryPalette.grade(grade)
        val box = UiRect(x, cy - BADGE_HEIGHT / 2, GRADE_WIDTH, BADGE_HEIGHT)
        if (!muted && RunHistoryPalette.isTopGrade(grade)) {
            draw.outlined(box, ColorUtil.withAlpha(color, BADGE_FILL_ALPHA), ColorUtil.withAlpha(color, BADGE_EDGE_ALPHA), BADGE_RADIUS)
        }
        draw.centered(grade, box.copy(x = box.x - 4f, w = box.w + 8f), color, UiTheme.smallSize, strong = true)
    }

    private fun drawChestMark(draw: UiDraw, cx: Float, cy: Float, type: String) {
        val color = RunHistoryPalette.chest(type)
        draw.fill(UiRect(cx - CHEST_MARK / 2, cy - CHEST_MARK / 2, CHEST_MARK, CHEST_MARK), color, CHEST_MARK_RADIUS)
    }

    private fun drawSummary(draw: UiDraw, pane: UiRect, view: View, seconds: Float) {
        draw.card(pane)
        val summary = view.summary
        val left = pane.x + TABLE_PAD
        draw.text("Loot Summary", left, pane.y + HEAD_TITLE_Y, UiTheme.text, HEAD_TITLE_SIZE, strong = true)
        val runs = if (view.totals.runs == 1) "1 run" else "${formatInteger(view.totals.runs)} runs"
        val chests = if (summary.chests == 1) "1 chest opened" else "${formatInteger(summary.chests)} chests opened"
        draw.text("$runs, $chests", left, pane.y + HEAD_FACTS_Y, UiTheme.muted, UiTheme.smallSize, pane.w - TABLE_PAD * 2)

        val lines = summaryLines(summary)
        if (lines.isEmpty()) {
            val body = UiRect(pane.x, pane.y + PANE_HEAD, pane.w, (pane.h - PANE_HEAD).coerceAtLeast(0f))
            draw.divider(pane.x + draw.hairline, pane.right - draw.hairline, body.y)
            if (view.days.isEmpty()) drawNotice(draw, body, "No Loot", "loot from the listed runs adds up here")
            else drawNotice(draw, body, "No Loot Yet", "open a reward chest and its loot shows up here")
            lootScroll.layout(body, 0f, seconds)
            return
        }
        val profit = view.totals.profit
        drawTable(
            draw, pane, lines, "Total", formatCoins(profit), RunHistoryPalette.coins(profit, UiTheme.text),
            "some prices missing".takeIf { view.totals.estimated }, seconds,
        )
    }

    private fun summaryLines(summary: Summary): List<Line> = buildList {
        summary.loot.forEach { add(lootRow(it, indent = 0f)) }
        if (summary.chests > 0) {
            add(TableRow(
                Mark.Coins, "Chest Costs", UiTheme.secondary, note = "estimated".takeIf { summary.costEstimated }, spaceAbove = SECTION_SPACE,
                qty = formatInteger(summary.chests), total = costText(summary.chestCost), totalColor = costColor(summary.chestCost),
            ))
        }
        summary.meters.forEachIndexed { index, gain ->
            add(meterRow(gain, "${gain.item}, ${percent(gain.fraction)} of a drop", if (index == 0 && summary.chests == 0) SECTION_SPACE else 0f))
        }
    }

    private fun drawRun(draw: UiDraw, pane: UiRect, open: Open, seconds: Float) {
        draw.card(pane)
        val row = open.row
        val run = row.run
        val left = pane.x + TABLE_PAD
        val titleY = pane.y + HEAD_TITLE_Y

        val label = if (deleteArmed) "Confirm Delete" else "Delete"
        val buttonWidth = SkijaFonts.measureWidth(label, UiTheme.smallSize) + 24f
        val button = UiRect(pane.right - TABLE_PAD - buttonWidth, pane.y + (PANE_HEAD - DELETE_HEIGHT) / 2, buttonWidth, DELETE_HEIGHT)
        val over = draw.hovered(button)
        draw.outlined(
            button,
            if (over && draw.pressed) UiTheme.pressed else if (over) UiTheme.selected else UiTheme.hover,
            if (deleteArmed) UiTheme.error else if (over) UiTheme.edge else UiTheme.outline,
        )
        draw.centered(label, button, if (deleteArmed) UiTheme.error else if (over) UiTheme.text else UiTheme.secondary, UiTheme.smallSize)
        hits += Hit(button, null, Target.Delete(run.startedAt))

        val badge = drawFloorBadge(draw, left, titleY, run.floor)
        val title = RunHistoryPalette.floorTitle(run.floor)
        val titleX = badge.right + 8f
        draw.text(title, titleX, titleY, UiTheme.text, HEAD_TITLE_SIZE, button.x - 12f - titleX, strong = true)
        var tagX = titleX + SkijaFonts.measureWidth(title, HEAD_TITLE_SIZE, strong = true) + 10f
        fun tag(text: String, color: Int) {
            if (tagX + SkijaFonts.measureWidth(text, TAG_SIZE, strong = true) + 12f > button.x - 12f) return
            tagX = ProfileDraw.pill(draw, tagX, titleY, text, color, size = TAG_SIZE, strong = true).right + 6f
        }
        tag("${run.grade} ${run.score}", if (row.outcome == Outcome.Failed) UiTheme.muted else RunHistoryPalette.grade(run.grade))
        when (row.outcome) {
            Outcome.Failed -> tag("Failed", RunHistoryPalette.LOSS)
            Outcome.Unclaimed -> tag("Unclaimed", RunHistoryPalette.UNCLAIMED)
            is Outcome.Opened -> Unit
        }

        var factX = left
        val factsRight = button.x - 12f
        fun fact(name: String, value: String) {
            val nameWidth = SkijaFonts.measureWidth(name, UiTheme.smallSize)
            val valueWidth = SkijaFonts.measureWidth(value, UiTheme.smallSize)
            if (factX + nameWidth + 5f + valueWidth > factsRight) return
            draw.text(name, factX, pane.y + HEAD_FACTS_Y, UiTheme.muted, UiTheme.smallSize)
            draw.text(value, factX + nameWidth + 5f, pane.y + HEAD_FACTS_Y, UiTheme.secondary, UiTheme.smallSize)
            factX += nameWidth + 5f + valueWidth + FACT_GAP
        }
        fact("Started", "${row.day} ${row.timeOfDay}")
        fact("Time", formatDuration(run.durationMs))
        if (open.detail.downtimeMs > 0) fact("Downtime Before", shortTime(open.detail.downtimeMs))

        val pay = row.pay
        drawTable(
            draw, pane, runLines(row, open.detail), "Run Profit", pay?.coins?.let(::formatCoins) ?: "-",
            pay?.let { RunHistoryPalette.coins(it.coins, UiTheme.text) } ?: UiTheme.muted,
            "some prices missing".takeIf { pay?.estimated == true }, seconds,
        )
    }

    private fun runLines(row: Row, detail: Detail): List<Line> = buildList {
        when (row.outcome) {
            Outcome.Failed -> add(Notice("Run Failed", "nothing to claim from this one"))
            Outcome.Unclaimed -> add(Notice("Chests Not Claimed", "open them at croesus and the loot shows up here"))
            is Outcome.Opened -> Unit
        }
        detail.chests.forEachIndexed { index, chest ->
            add(TableRow(
                Mark.Chest(chest.type), "${chest.type} Chest", UiTheme.text, heading = true, spaceAbove = if (index == 0) 0f else SECTION_SPACE,
                total = formatCoins(chest.profit), totalColor = RunHistoryPalette.coins(chest.profit, UiTheme.secondary),
            ))
            chest.loot.forEach { add(lootRow(it, CHEST_INDENT)) }
            add(TableRow(
                Mark.Coins, "Chest Cost", UiTheme.muted, note = "estimated".takeIf { chest.costEstimated }, indent = CHEST_INDENT,
                total = costText(chest.cost), totalColor = costColor(chest.cost),
            ))
        }
        detail.meter?.let { gain ->
            val score = "${gain.item}, ${formatInteger(gain.score)} of ${formatInteger(gain.required)} score"
            add(meterRow(gain, score, if (detail.chests.isEmpty()) 0f else SECTION_SPACE))
        }
    }

    private fun lootRow(line: LootLine, indent: Float): TableRow {
        val qty = formatInteger(line.count)
        val mark = Mark.Item(line.id)
        val color = looks.color(line.id)
        return when (val worth = line.worth) {
            is LootWorth.Priced -> TableRow(
                mark, line.name, color, indent = indent, qty = qty, each = line.each?.let(::formatCoins).orEmpty(), total = formatCoins(worth.coins),
            )
            LootWorth.Unpriced -> TableRow(mark, line.name, color, note = "no price", indent = indent, qty = qty, total = "?", totalColor = UiTheme.muted)
            LootWorth.CountedByMeter -> TableRow(
                mark, line.name, color, note = "paid by the rng meter", indent = indent, qty = qty, total = "covered", totalColor = UiTheme.muted,
            )
        }
    }

    private fun meterRow(gain: MeterGain, note: String, spaceAbove: Float): TableRow {
        val coins = gain.coins
        return TableRow(
            Mark.Item(gain.itemId), "RNG Meter", UiTheme.text, note = note, heading = true, spaceAbove = spaceAbove,
            total = coins?.let(::formatCoins) ?: "?", totalColor = coins?.let { RunHistoryPalette.coins(it, UiTheme.secondary) } ?: UiTheme.muted,
        )
    }

    private fun drawTable(
        draw: UiDraw, pane: UiRect, lines: List<Line>, totalLabel: String, total: String, totalColor: Int, totalNote: String?, seconds: Float,
    ) {
        val left = pane.x + TABLE_PAD
        val right = pane.right - TABLE_PAD
        val columns = UiRect(pane.x, pane.y + PANE_HEAD, pane.w, COLUMN_HEAD)
        draw.divider(pane.x + draw.hairline, pane.right - draw.hairline, columns.y)
        draw.text("Item", left, columns.cy, UiTheme.muted, NOTE_SIZE)
        draw.textRight("Qty", right - COLUMN_QTY, columns.cy, UiTheme.muted, NOTE_SIZE)
        draw.textRight("Each", right - COLUMN_EACH, columns.cy, UiTheme.muted, NOTE_SIZE)
        draw.textRight("Total", right, columns.cy, UiTheme.muted, NOTE_SIZE)
        draw.divider(pane.x + draw.hairline, pane.right - draw.hairline, columns.bottom)

        val footer = UiRect(pane.x, pane.bottom - FOOTER_HEIGHT, pane.w, FOOTER_HEIGHT)
        draw.divider(pane.x + draw.hairline, pane.right - draw.hairline, footer.y)
        draw.text(totalLabel, left, footer.cy, UiTheme.secondary, UiTheme.bodySize, strong = true)
        val totalLeft = textEnd(draw, total, right, footer.cy, totalColor, FOOTER_VALUE_SIZE, strong = true)
        if (totalNote != null) draw.textRight(totalNote, totalLeft - 10f, footer.cy + 1f, UiTheme.muted, NOTE_SIZE)

        val body = UiRect(pane.x, columns.bottom + draw.hairline, pane.w, (footer.y - columns.bottom - draw.hairline).coerceAtLeast(0f))
        val contentHeight = lines.sumOf { it.height.toDouble() }.toFloat() + TABLE_END_PAD * 2
        var y = body.y + TABLE_END_PAD - lootScroll.layout(body, contentHeight, seconds, trackInset = 4f)
        draw.clipped(body) {
            for (line in lines) {
                if (y + line.height > body.y && y < body.bottom) when (line) {
                    is TableRow -> drawTableRow(draw, line, UiRect(left, y + line.spaceAbove, right - left, TABLE_ROW), body)
                    is Notice -> drawNotice(draw, UiRect(left, y, right - left, line.height), line.title, line.hint)
                }
                y += line.height
            }
        }
        lootScroll.draw(draw)
    }

    private fun drawTableRow(draw: UiDraw, row: TableRow, box: UiRect, clip: UiRect) {
        val cy = box.cy
        val band = UiRect(clip.x + ROW_INSET, box.y, clip.w - ROW_INSET * 2, box.h)
        if (draw.hovered(band)) draw.fill(band, UiTheme.hover, UiTheme.controlRadius)
        val markBox = UiRect(box.x + row.indent, cy - ICON_BOX / 2, ICON_BOX, ICON_BOX)
        when (val mark = row.mark) {
            Mark.Coins -> icons.item(looks.coins, markBox, ICON_SIZE, clip)
            is Mark.Chest -> drawChestMark(draw, markBox.cx, cy, mark.type)
            is Mark.Item -> {
                val icon = looks.icon(mark.id)
                if (icon != null) icons.item(icon, markBox, ICON_SIZE, clip) else {
                    val tint = ColorUtil.withAlpha(looks.color(mark.id), ICON_FALLBACK_ALPHA)
                    draw.fill(markBox.inset(ICON_FALLBACK_INSET), tint, CHEST_MARK_RADIUS)
                }
            }
        }
        val totalLeft = textEnd(draw, row.total, box.right, cy, row.totalColor, UiTheme.bodySize, strong = row.heading)
        draw.textRight(row.each, box.right - COLUMN_EACH, cy, UiTheme.muted)
        draw.textRight(row.qty, box.right - COLUMN_QTY, cy, UiTheme.secondary)
        val nameX = markBox.right + ICON_GAP
        val nameRight = if (row.qty.isEmpty() && row.each.isEmpty()) totalLeft - 12f else box.right - COLUMN_QTY - COLUMN_GUTTER
        draw.text(row.name, nameX, cy, row.nameColor, UiTheme.bodySize, nameRight - nameX, strong = row.heading)
        row.note?.let {
            val noteX = nameX + SkijaFonts.measureWidth(row.name, UiTheme.bodySize, strong = row.heading) + 8f
            draw.text(it, noteX, cy + .5f, UiTheme.muted, NOTE_SIZE, nameRight - noteX)
        }
    }

    private fun drawNotice(draw: UiDraw, area: UiRect, title: String, hint: String, icon: UiIcon? = null) {
        if (icon != null) draw.icon(icon, area.cx, area.cy - NOTICE_LINE / 2 - NOTICE_ICON, UiTheme.edge, NOTICE_ICON)
        draw.centered(title, area.copy(y = area.y - NOTICE_LINE / 2), UiTheme.secondary, UiTheme.bodySize, strong = true)
        draw.centered(hint, area.copy(y = area.y + NOTICE_LINE / 2), UiTheme.muted, UiTheme.smallSize)
    }

    private fun textEnd(draw: UiDraw, value: String, right: Float, cy: Float, color: Int, size: Float, strong: Boolean = false): Float {
        if (value.isEmpty()) return right
        val x = right - SkijaFonts.measureWidth(value, size, strong = strong)
        draw.text(value, x, cy, color, size, strong = strong)
        return x
    }

    private fun costText(cost: Double): String = if (cost == 0.0) "free" else formatCoins(-cost)

    private fun costColor(cost: Double): Int = if (cost == 0.0) UiTheme.muted else RunHistoryPalette.LOSS

    private fun percent(fraction: Double): String = "${formatDecimal(fraction * 100, 2)}%"

    private fun shortTime(millis: Long): String = formatShortDurationToMinutes(millis, ShortTimeUnit.HOURS)

    private fun show(next: Selection) {
        if (next == selection) return
        selection = next
        deleteArmed = false
        lootScroll.reset()
    }

    private fun select(next: Filter) {
        if (next == filter) return
        filter = next
        show(Selection.AllRuns)
        runScroll.reset()
        lootScroll.reset()
    }

    private fun toggleFloorMenu(floors: List<DungeonFloor>) {
        floorMenu = if (floorMenu != null) null else DropdownPopup(listOf(ALL_FLOORS) + floors.map(DungeonFloor::name)) { filter.floor?.name ?: ALL_FLOORS }
    }

    private fun pickFloor(option: String) {
        select(filter.copy(floor = DungeonFloor.entries.firstOrNull { it.name == option }))
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        val x = toUi(event.x())
        val y = toUi(event.y())
        val menu = floorMenu
        if (menu != null) {
            floorMenu = null
            if (floorMenuBox.contains(x, y)) menu.optionAt(x, y)?.let(::pickFloor)
            return true
        }
        if (runScroll.click(x, y) || lootScroll.click(x, y)) return true
        val hit = hits.lastOrNull { it.box.contains(x, y) && (it.clip == null || it.clip.contains(x, y)) }
        val armed = deleteArmed
        deleteArmed = false
        when (val target = hit?.target ?: return false) {
            Target.Close -> onClose()
            Target.FloorMenu -> toggleFloorMenu(built?.view?.floors.orEmpty())
            is Target.Range -> select(filter.copy(range = target.range))
            is Target.Select -> show(target.selection)
            is Target.Delete -> if (armed && !doubleClick) {
                deleteRun(target.startedAt)
                show(Selection.AllRuns)
            } else deleteArmed = true
        }
        return true
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        val menu = floorMenu ?: return super.keyPressed(event)
        when {
            event.isEscape -> floorMenu = null
            event.key() == InputConstants.KEY_UP -> menu.move(-1)
            event.key() == InputConstants.KEY_DOWN -> menu.move(1)
            event.isConfirmation -> {
                floorMenu = null
                pickFloor(menu.focusedOption)
            }
            else -> return false
        }
        return true
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean =
        event.button() == InputConstants.MOUSE_BUTTON_LEFT && (runScroll.drag(toUi(event.y())) || lootScroll.drag(toUi(event.y())))

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        val released = runScroll.release()
        return lootScroll.release() || released
    }

    override fun mouseScrolled(x: Double, y: Double, scrollX: Double, scrollY: Double): Boolean {
        val uiX = toUi(x)
        val uiY = toUi(y)
        val menu = floorMenu
        if (menu != null) {
            if (floorMenuBox.contains(uiX, uiY)) menu.scroll(scrollY)
            return true
        }
        return runScroll.wheel(uiX, uiY, scrollY) || lootScroll.wheel(uiX, uiY, scrollY)
    }

    override fun removed() {
        runScroll.release()
        lootScroll.release()
        super.removed()
    }

    private companion object {
        const val TITLE = "Run History"
        const val ALL_FLOORS = "All Floors"
        val NOWHERE = UiRect(0f, 0f, 0f, 0f)

        const val REBUILD_MS = 1_000L
        const val HEADER_HEIGHT = 52f
        const val PAD = 20f
        const val SECTION_GAP = 14f
        const val PANE_GAP = 12f
        const val BOTTOM_PAD = 18f

        const val CONTROL_HEIGHT = 28f
        const val CONTROL_GAP = 10f
        const val FLOOR_BUTTON_WIDTH = 108f
        const val SEGMENT_PAD = 11f
        const val SEGMENT_INSET = 2f

        const val TILE_HEIGHT = 76f
        const val TILE_GAP = 10f
        const val TILE_PAD = 14f
        const val TILE_LABEL_Y = 17f
        const val TILE_VALUE_Y = 39f
        const val TILE_NOTE_Y = 60f
        const val TILE_VALUE_SIZE = 18f
        const val HERO_WEIGHT = 1.3f
        const val HERO_VALUE_SIZE = 24f
        const val HERO_FILL_ALPHA = 0x18
        const val HERO_EDGE_ALPHA = 0x58
        const val METER_BAR_BOTTOM = 7f
        const val METER_BAR_HEIGHT = 3f
        const val NOTE_SIZE = 11f

        const val LIST_WIDTH = 352f
        const val LIST_SHARE = .4f
        const val PANE_HEAD = 56f
        const val ROW_INSET = 6f
        const val ROW_PAD = 10f
        const val RUN_ROW = 34f
        const val DAY_HEAD = 28f
        const val DAY_TEXT_Y = 17f
        const val LIST_END_PAD = 6f
        const val SELECTED_FILL_ALPHA = 0x2C

        const val COLUMN_BADGE = 10f
        const val COLUMN_STARTED = 48f
        const val COLUMN_GRADE = 88f
        const val COLUMN_SCORE = 120f
        const val COLUMN_DURATION = 152f
        const val COLUMN_CHESTS = 200f
        const val BADGE_WIDTH = 30f
        const val BADGE_HEIGHT = 18f
        const val BADGE_RADIUS = 5f
        const val BADGE_FILL_ALPHA = 0x26
        const val BADGE_EDGE_ALPHA = 0x66
        const val GRADE_WIDTH = 26f
        const val CHEST_MARK = 10f
        const val CHEST_MARK_GAP = 4f
        const val CHEST_MARK_RADIUS = 3f

        const val TABLE_PAD = 18f
        const val HEAD_TITLE_Y = 21f
        const val HEAD_FACTS_Y = 40f
        const val HEAD_TITLE_SIZE = 15f
        const val TAG_SIZE = 11f
        const val FACT_GAP = 16f
        const val DELETE_HEIGHT = 26f
        const val COLUMN_HEAD = 26f
        const val COLUMN_EACH = 96f
        const val COLUMN_QTY = 192f
        const val COLUMN_GUTTER = 44f
        const val TABLE_ROW = 30f
        const val TABLE_END_PAD = 4f
        const val SECTION_SPACE = 10f
        const val CHEST_INDENT = 14f
        const val ICON_BOX = 18f
        const val ICON_SIZE = 16f
        const val ICON_GAP = 8f
        const val ICON_FALLBACK_INSET = 4f
        const val ICON_FALLBACK_ALPHA = 0xB0
        const val FOOTER_HEIGHT = 44f
        const val FOOTER_VALUE_SIZE = 16f
        const val NOTICE_HEIGHT = 84f
        const val NOTICE_LINE = 20f
        const val NOTICE_ICON = 30f
    }
}
