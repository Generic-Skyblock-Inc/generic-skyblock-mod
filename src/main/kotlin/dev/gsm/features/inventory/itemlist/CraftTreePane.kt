package dev.gsm.features.inventory.itemlist

import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.features.inventory.crafthelper.CraftHelper
import dev.gsm.features.inventory.crafthelper.CraftNode
import dev.gsm.features.inventory.crafthelper.CraftSummary
import dev.gsm.features.inventory.crafthelper.CraftTreeRows
import dev.gsm.features.inventory.crafthelper.TrackedCraft
import dev.gsm.features.inventory.crafthelper.TreeRow
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.UiTheme
import dev.gsm.ui.skija.roundedFill
import dev.gsm.util.OverlayButton
import dev.gsm.util.formatCoins
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor

internal class CraftTreePane(private val index: NeuRepoIndex, private val font: Font, private val entry: RecipeHistory.Entry) {
    private val itemId get() = entry.query.itemId
    private class Line(val row: TreeRow, val x: Int, val count: String, val countX: Int, val name: String)

    private enum class Control { TRACK, LESS, MORE }

    private var left = 0
    private var top = 0
    private var right = 0
    private var bottom = 0
    private var amount = CraftHelper.tracked?.takeIf { it.itemId == itemId }?.amount ?: entry.amount ?: 1L
    private var amountLabel = ""
    private var amountX = 0
    private var costLabel = ""
    private var controls: List<RecipeButton<Control>> = emptyList()
    private var lines: List<Line> = emptyList()
    private val expanded get() = entry.expanded
    private var scroll by entry::treeScroll
    private var revision = -1L
    private lateinit var summary: CraftSummary

    private val rowsTop: Int get() = top + RecipeButton.HEIGHT + font.lineHeight + 6
    private val visibleRows: Int get() = ((bottom - rowsTop) / ROW).coerceAtLeast(0)

    fun layout(left: Int, top: Int, right: Int, bottom: Int) {
        this.left = left
        this.top = top
        this.right = right
        this.bottom = bottom
        refresh()
    }

    fun render(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        if (revision != CraftHelper.revision) refresh()
        if (top + RecipeButton.HEIGHT > bottom) return
        for (control in controls) control.draw(graphics, font, mouseX, mouseY)
        graphics.text(font, amountLabel, amountX, top + 3, UiTheme.text, false)
        if (top + RecipeButton.HEIGHT + font.lineHeight + 2 <= bottom) {
            graphics.text(font, costLabel, left, top + RecipeButton.HEIGHT + 2, UiTheme.secondary, false)
        }
        val hovered = lineAt(mouseX, mouseY)
        for (offset in 0 until minOf(visibleRows, lines.size - scroll)) {
            val line = lines[scroll + offset]
            val y = rowsTop + offset * ROW
            if (line === hovered) graphics.roundedFill(left, y, right, y + ROW, UiTheme.hover, RoundedBoxes.CONTROL_RADIUS)
            if (line.row.expandable) graphics.text(font, if (line.row.key in expanded) "-" else "+", line.x + 1, y + 5, UiTheme.secondary, false)
            graphics.item(RepoItemStacks.stack(index, line.row.node.itemId), line.x + 8, y + 1)
            graphics.text(font, line.count, line.countX, y + 5, countColor(line.row.node), false)
            graphics.text(font, line.name, line.x + 27, y + 5, UiTheme.text, false)
        }
        hovered?.row?.node?.let { node ->
            graphics.setComponentTooltipForNextFrame(font, RepoItemStacks.tooltip(index, node.itemId, node.needed.toDouble()) + ItemList.actionHint(), mouseX, mouseY)
        }
    }

    fun click(mouseX: Int, mouseY: Int, button: OverlayButton): RecipeQuery? {
        val control = controls.firstOrNull { it.contains(mouseX, mouseY) }?.action
        if (control != null && top + RecipeButton.HEIGHT <= bottom) {
            if (button != OverlayButton.LEFT) return null
            when (control) {
                Control.TRACK -> toggleTracked()
                Control.LESS -> changeAmount(-1)
                Control.MORE -> changeAmount(1)
            }
            return null
        }
        val line = lineAt(mouseX, mouseY) ?: return null
        val row = line.row
        if (button == OverlayButton.LEFT && row.expandable && mouseX in line.x until line.x + 8) {
            if (!expanded.remove(row.key)) expanded += row.key
            layoutRows()
            return null
        }
        return RecipeQuery(row.node.itemId, RecipeMode.clickedWith(button))
    }

    fun itemAt(mouseX: Int, mouseY: Int): String? = lineAt(mouseX, mouseY)?.row?.node?.itemId

    fun scroll(step: Int) {
        scroll = (scroll + step).coerceIn(0, maxScroll())
    }

    private fun refresh() {
        revision = CraftHelper.revision
        summary = CraftHelper.summarize(index, itemId, amount)
        amountLabel = "x$amount"
        costLabel = "cost ${formatCoins(summary.total)}" + if (summary.unpriced > 0) " +${summary.unpriced}?" else ""
        layoutControls()
        layoutRows()
    }

    private fun layoutRows() {
        lines = CraftTreeRows.flatten(summary.root, expanded).map { row ->
            val x = left + minOf(row.depth * INDENT, (right - left) / 3)
            val owned = row.node.owned.coerceAtMost(row.node.needed)
            val exact = "$owned/${row.node.needed}"
            val count = if (font.width(exact) <= (right - left) / 2) exact else
                "${formatCoins(owned.toDouble())}/${formatCoins(row.node.needed.toDouble())}"
            val countX = right - 2 - font.width(count)
            val name = RepoItemStacks.displayName(index, row.node.itemId)
            Line(row, x, count, countX, font.plainSubstrByWidth(name, (countX - x - 31).coerceAtLeast(0)))
        }
        scroll = scroll.coerceIn(0, maxScroll())
    }

    private fun layoutControls() {
        val trackLabel = if (tracked()) "untrack" else "track"
        val track = RecipeButton(Control.TRACK, left, top, font.width(trackLabel) + 8, trackLabel)
        amountX = track.x + track.width + 4
        val lessX = amountX + font.width(amountLabel) + 4
        controls = listOf(
            track,
            RecipeButton(Control.LESS, lessX, top, RecipeButton.HEIGHT, "-"),
            RecipeButton(Control.MORE, lessX + RecipeButton.HEIGHT + 2, top, RecipeButton.HEIGHT, "+"),
        )
    }

    private fun tracked(): Boolean = CraftHelper.tracked?.itemId == itemId

    private fun toggleTracked() {
        if (tracked()) CraftHelper.untrack() else CraftHelper.track(itemId, amount)
        layoutControls()
    }

    private fun changeAmount(direction: Int) {
        val step = if (Minecraft.getInstance().hasShiftDown()) SHIFT_STEP else 1L
        val next = (amount + direction * step).coerceIn(1L, TrackedCraft.MAX_AMOUNT)
        if (next == amount) return
        if (tracked() && !CraftHelper.track(itemId, next)) return
        amount = next
        entry.amount = next
        refresh()
    }

    private fun lineAt(mouseX: Int, mouseY: Int): Line? {
        if (mouseX !in left until right || mouseY < rowsTop) return null
        val offset = (mouseY - rowsTop) / ROW
        if (offset >= visibleRows) return null
        return lines.getOrNull(scroll + offset)
    }

    private fun maxScroll(): Int = (lines.size - visibleRows).coerceAtLeast(0)

    private fun countColor(node: CraftNode): Int = when {
        node.have -> HudText.GREEN
        node.craftable -> HudText.YELLOW
        else -> UiTheme.error
    }

    private companion object {
        const val ROW = 18
        const val INDENT = 8
        const val SHIFT_STEP = 10L
    }
}
