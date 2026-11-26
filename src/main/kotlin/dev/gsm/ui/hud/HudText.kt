package dev.gsm.ui.hud

import net.minecraft.client.gui.GuiGraphicsExtractor

data class HudSpan(val text: String, val color: Int)

data class HudLine(val spans: List<HudSpan>)

data class HudContent(
    val lines: List<HudLine>,
    internal val customSize: HudSize? = null,
    internal val drawCustom: ((GuiGraphicsExtractor, HudRect, Float, Boolean) -> Unit)? = null,
) {
    fun size(textWidth: (String) -> Int): HudSize {
        customSize?.let { return it }
        val width = lines.maxOfOrNull { line -> line.spans.sumOf { textWidth(it.text) } } ?: 0
        val height = (lines.size * HudText.LINE_HEIGHT - 1).coerceAtLeast(0)
        return HudSize(width + HudText.PADDING * 2f, height + HudText.PADDING * 2f)
    }
}

object HudText {
    const val LINE_HEIGHT = 10
    const val PADDING = 2
    const val WHITE = 0xFFFFFFFF.toInt()
    const val GRAY = 0xFFAAAAAA.toInt()
    const val RED = 0xFFFF5555.toInt()
    const val GREEN = 0xFF55FF55.toInt()
    const val AQUA = 0xFF55FFFF.toInt()
    const val YELLOW = 0xFFFFFF55.toInt()
    private const val BOLD = "§l"
    private const val LABEL_SEPARATOR = ": "
    private const val ROW_GAP = "   "

    fun lines(lines: List<String>, title: String? = null, titleColor: Int = AQUA): HudContent =
        HudContent(buildList {
            if (title != null) add(HudLine(listOf(HudSpan(BOLD + title, titleColor))))
            lines.forEach { add(labelled(it)) }
        })

    fun value(label: String, value: String, valueColor: Int): HudContent =
        HudContent(listOf(HudLine(listOf(HudSpan(label + LABEL_SEPARATOR, GRAY), HudSpan(value, valueColor)))))

    fun row(items: List<HudSpan>): HudContent =
        HudContent(listOf(HudLine(items.flatMapIndexed { index, item ->
            if (index == 0) listOf(item) else listOf(HudSpan(ROW_GAP, WHITE), item)
        })))

    internal fun labelled(line: String): HudLine {
        val split = line.indexOf(LABEL_SEPARATOR)
        if (split <= 0) return HudLine(listOf(HudSpan(line, WHITE)))
        val labelEnd = split + LABEL_SEPARATOR.length
        return HudLine(listOf(HudSpan(line.substring(0, labelEnd), GRAY), HudSpan(line.substring(labelEnd), YELLOW)))
    }
}
