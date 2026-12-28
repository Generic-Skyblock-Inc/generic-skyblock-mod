package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.ui.hud.HudItems
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.formatInteger
import kotlin.math.roundToInt

internal object SeaCreatureTracker {
    private val counts = SeaCreatureCounts()

    fun record(creature: String, quantity: Int) = counts.record(creature, quantity)

    fun reset() = counts.reset()

    fun lines(maxRows: Int, showShare: Boolean): List<HudLine> {
        if (!GsmMod.skyBlock.inSkyBlock) return emptyList()
        val total = counts.total
        if (total == 0L) return emptyList()
        return counts.rows().take(maxRows).map { rowLine(it, showShare) } + totalLine(total)
    }

    fun previewLines(showShare: Boolean): List<HudLine> = listOf(
        rowLine(SeaCreatureCounts.Row("Sea Walker", 12, 0.4), showShare),
        rowLine(SeaCreatureCounts.Row("Night Squid", 9, 0.3), showShare),
        rowLine(SeaCreatureCounts.Row("Sea Guardian", 9, 0.3), showShare),
        totalLine(30),
    )

    private fun rowLine(row: SeaCreatureCounts.Row, showShare: Boolean): HudLine {
        val line = HudItems.line(row.creature, formatInteger(row.count), id = HudItems.seaCreatureId(row.creature))
        if (!showShare) return line
        return line + HudSpan(" (${(row.share * 100).roundToInt()}%)", HudText.MUTED)
    }

    private fun totalLine(total: Long): HudLine = HudText.line("Total", formatInteger(total), HudText.AQUA)
}

internal class SeaCreatureCounts {
    data class Row(val creature: String, val count: Long, val share: Double)

    private val counts = linkedMapOf<String, Long>()

    val total: Long get() = counts.values.sum()

    fun record(creature: String, quantity: Int) {
        if (quantity <= 0) return
        counts[creature] = (counts[creature] ?: 0L) + quantity
    }

    fun rows(): List<Row> {
        val total = total.takeIf { it > 0 } ?: return emptyList()
        return counts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key })
            .map { Row(it.key, it.value, it.value.toDouble() / total) }
    }

    fun reset() = counts.clear()
}
