package dev.gsm.features.general.profileviewer

import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiTheme
import net.minecraft.world.item.ItemStack

internal data class StripStat(
    val label: String,
    val value: String,
    val color: Int = UiTheme.text,
    val destination: ProfileDestination? = null,
)

internal data class CardRow(
    val label: String,
    val value: String,
    val color: Int = UiTheme.text,
    val icon: ItemStack? = null,
    val progress: Double? = null,
    val tooltip: String? = null,
)

internal class CardColumn(val x: Float, val w: Float, private val top: Float) {
    var bottom: Float = top
        private set

    fun place(h: Float): UiRect {
        val y = if (bottom > top) bottom + ProfileCards.GAP else bottom
        return UiRect(x, y, w, h).also { bottom = it.bottom }
    }
}

internal object ProfileCards {
    const val GAP = 10f
    const val HEADER = 34f
    const val PAD = 12f
    private const val STRIP_HEIGHT = 46f
    private const val ROW_HEIGHT = 22f
    private const val PROGRESS_ROW_HEIGHT = 30f

    fun strip(ctx: ProfilePageContext, y: Float, stats: List<StripStat>): Float {
        val draw = ctx.draw
        val strip = UiRect(ctx.content.x, y, ctx.content.w, STRIP_HEIGHT)
        draw.outlined(strip, UiTheme.raised, UiTheme.divider, UiTheme.cardRadius)
        val cellW = strip.w / stats.size
        stats.forEachIndexed { index, stat ->
            val cell = UiRect(strip.x + index * cellW, strip.y, cellW, strip.h)
            if (index > 0) draw.rule(cell.x, strip.y + 10f, strip.bottom - 10f)
            if (stat.destination != null) {
                if (hovered(ctx, cell)) draw.fill(cell.inset(3f), UiTheme.hover, UiTheme.controlRadius)
                ctx.registerHit(cell) { ctx.onOpen(stat.destination) }
            }
            ProfilePages.drawSummaryStat(draw, cell, stat.label, stat.value, stat.color)
        }
        return strip.bottom + GAP
    }

    fun card(ctx: ProfilePageContext, box: UiRect, title: String, trailing: String = "") {
        val draw = ctx.draw
        draw.outlined(box, UiTheme.raised, UiTheme.divider, UiTheme.cardRadius)
        draw.text(title, box.x + PAD, box.y + 17f, UiTheme.secondary, 12f, strong = true)
        if (trailing.isNotEmpty()) draw.textRight(trailing, box.right - PAD, box.y + 17f, UiTheme.muted, 11f)
        draw.divider(box.x + 10f, box.right - 10f, box.y + 28f, UiTheme.divider)
    }

    fun rows(ctx: ProfilePageContext, column: CardColumn, title: String, rows: List<CardRow>, trailing: String = "") {
        if (rows.isEmpty()) return
        val box = column.place(HEADER + rows.sumOf { rowHeight(it).toDouble() }.toFloat() + 7f)
        card(ctx, box, title, trailing)
        var y = box.y + HEADER
        for (row in rows) {
            val height = rowHeight(row)
            row(ctx, UiRect(box.x + PAD, y, box.w - PAD * 2f, height), row)
            y += height
        }
    }

    fun hovered(ctx: ProfilePageContext, box: UiRect): Boolean =
        ctx.draw.hovered(box) && ctx.clip.contains(ctx.draw.mouseX, ctx.draw.mouseY)

    private fun rowHeight(row: CardRow): Float = if (row.progress != null) PROGRESS_ROW_HEIGHT else ROW_HEIGHT

    private fun row(ctx: ProfilePageContext, box: UiRect, row: CardRow) {
        val draw = ctx.draw
        var x = box.x
        if (row.icon != null) {
            ctx.overlay.item(row.icon, UiRect(x, box.cy - 8f, 16f, 16f), iconSize = 16f, clip = ctx.clip)
            x += 24f
        }
        val cy = if (row.progress != null) box.y + 11f else box.cy
        val valueLeft = draw.textRight(row.value, box.right, cy, row.color, 12f, mono = true)
        draw.text(row.label, x, cy, UiTheme.text, 12f, maxWidth = (valueLeft - x - 8f).coerceAtLeast(0f))
        if (row.progress != null) {
            ProfileDraw.progressBar(draw, UiRect(x, box.y + 21f, box.right - x, 4f), row.progress, UiTheme.accent, row.progress >= 1.0)
        }
        if (row.tooltip != null && hovered(ctx, box)) ctx.overlay.skijaTooltip = row.tooltip
    }
}
