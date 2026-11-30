package dev.gsm.features.overlay.scoreboard

import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText

internal enum class ScoreboardAlign(val label: String) { LEFT("left"), CENTER("center"), RIGHT("right") }

internal data class ScoreboardFrame(val padding: Int, val titleAlign: ScoreboardAlign, val lineAlign: ScoreboardAlign)

internal object ScoreboardLayout {
    data class PlacedSpan(val span: HudSpan, val x: Int, val y: Int)

    data class Layout(val width: Int, val height: Int, val spans: List<PlacedSpan>)

    fun layout(rows: List<ScoreboardRow>, frame: ScoreboardFrame, widthOf: (String) -> Int): Layout {
        val widths = rows.map { row -> row.spans.map { widthOf(it.text) } }
        val inner = widths.maxOfOrNull { it.sum() } ?: 0
        val spans = buildList {
            rows.forEachIndexed { index, row ->
                val rowWidth = widths[index].sum()
                val align = if (row.title) frame.titleAlign else frame.lineAlign
                var x = frame.padding + when (align) {
                    ScoreboardAlign.LEFT -> 0
                    ScoreboardAlign.CENTER -> (inner - rowWidth) / 2
                    ScoreboardAlign.RIGHT -> inner - rowWidth
                }
                val y = frame.padding + index * HudText.LINE_HEIGHT
                row.spans.forEachIndexed { spanIndex, span ->
                    add(PlacedSpan(span, x, y))
                    x += widths[index][spanIndex]
                }
            }
        }
        val textHeight = (rows.size * HudText.LINE_HEIGHT - 1).coerceAtLeast(0)
        return Layout(inner + frame.padding * 2, textHeight + frame.padding * 2, spans)
    }
}
