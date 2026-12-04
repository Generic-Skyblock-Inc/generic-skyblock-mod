package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

@GsmFeature
internal object SeaCreatureTracker : Feature(
    "sea_creature_tracker", "Sea Creature Tracker", "counts sea creatures caught this session", Category.FISHING,
) {
    private val countDoubleHooks = toggle("count_double_hooks", "Count Double Hooks Twice", true)
    private val showShare = toggle("show_share", "Show Percentages", true)
    private val maxRows = slider("max_rows", "Rows Shown", 10.0, 1.0..40.0)
    private val display = hud("tracker", "Sea Creatures", HudBounds(x = 8f, y = 8f), listOf(
        "Sea Walker: 12 (40%)", "Night Squid: 9 (30%)", "Sea Guardian: 9 (30%)", "Total: 30",
    ))
    private val counts = SeaCreatureCounts()
    private val numbers = NumberFormat.getIntegerInstance(Locale.US)

    init {
        action("reset_session", "Reset Session", counts::reset)
        listen<FishingCatch>(GsmMod.events) { catch ->
            counts.record(catch.creature, if (countDoubleHooks.value) catch.quantity else 1)
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { counts.reset() }
        HudManager.registerLineHud(this, display, preview = ::previewLines, lines = ::lines)
    }

    private fun lines(): List<HudLine> {
        if (!GsmMod.skyBlock.inSkyBlock) return emptyList()
        val total = counts.total
        if (total == 0L) return emptyList()
        return counts.rows().take(maxRows.value.roundToInt()).map(::rowLine) + totalLine(total)
    }

    private fun previewLines(): List<HudLine> = listOf(
        rowLine(SeaCreatureCounts.Row("Sea Walker", 12, 0.4)),
        rowLine(SeaCreatureCounts.Row("Night Squid", 9, 0.3)),
        rowLine(SeaCreatureCounts.Row("Sea Guardian", 9, 0.3)),
        totalLine(30),
    )

    private fun rowLine(row: SeaCreatureCounts.Row): HudLine {
        val line = HudText.line(row.creature, numbers.format(row.count))
        if (!showShare.value) return line
        return HudLine(line.spans + HudSpan(" (${(row.share * 100).roundToInt()}%)", HudText.MUTED))
    }

    private fun totalLine(total: Long): HudLine = HudText.line("total", numbers.format(total), HudText.AQUA)

    override fun onDisable() = counts.reset()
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
