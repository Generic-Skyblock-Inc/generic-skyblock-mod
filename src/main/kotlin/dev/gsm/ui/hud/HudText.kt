package dev.gsm.ui.hud

import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.MutableComponent

data class HudSpan(val text: String, val color: Int)

data class HudLine(val spans: List<HudSpan>) {
    val text: String get() = spans.joinToString("") { it.text }
}

fun HudLine.component(): MutableComponent =
    spans.fold(Component.empty()) { line, span -> line.append(Component.literal(span.text).withColor(span.color and 0xFFFFFF)) }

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
    const val DARK_RED = 0xFFAA0000.toInt()
    const val GREEN = 0xFF55FF55.toInt()
    const val AQUA = 0xFF55FFFF.toInt()
    const val DARK_AQUA = 0xFF00AAAA.toInt()
    const val GOLD = 0xFFFFAA00.toInt()
    const val YELLOW = 0xFFFFFF55.toInt()

    const val TITLE = 0xFF55FFFF.toInt()
    const val LABEL = 0xFFAAAAAA.toInt()
    const val VALUE = 0xFFFFFFFF.toInt()
    const val MUTED = 0xFF8C8C8C.toInt()
    const val GOOD = 0xFF55FF55.toInt()
    const val WARN = 0xFFFFE04D.toInt()
    const val BAD = 0xFFFF5F5F.toInt()
    const val COINS = 0xFFFFAA00.toInt()

    internal const val MIN_UNSHADOWED_BACKGROUND_OPACITY = 0.75
    private const val BOLD = "§l"
    private const val LABEL_SEPARATOR = ": "
    private const val ROW_GAP = "   "

    fun keepsShadow(shadowSetting: Boolean, backgroundOpacity: Double): Boolean =
        shadowSetting || backgroundOpacity < MIN_UNSHADOWED_BACKGROUND_OPACITY

    fun title(text: String, color: Int = TITLE): HudLine = HudLine(listOf(HudSpan(BOLD + text, color)))

    fun lines(lines: List<String>, title: String? = null): HudContent =
        HudContent(buildList {
            if (title != null) add(title(title))
            lines.forEach { add(labelled(it)) }
        })

    fun value(label: String, value: String, valueColor: Int): HudContent = HudContent(listOf(line(label, value, valueColor)))

    fun line(label: String, value: String, valueColor: Int = VALUE): HudLine =
        HudLine(listOf(HudSpan(label + LABEL_SEPARATOR, LABEL), HudSpan(value, valueColor)))

    fun progressColor(done: Int, total: Int): Int = if (done >= total) GOOD else WARN

    fun text(text: String, color: Int): HudLine = HudLine(listOf(HudSpan(text, color)))

    fun row(items: List<HudSpan>): HudContent =
        HudContent(listOf(HudLine(items.flatMapIndexed { index, item ->
            if (index == 0) listOf(item) else listOf(HudSpan(ROW_GAP, VALUE), item)
        })))

    internal fun labelled(line: String): HudLine {
        val split = line.indexOf(LABEL_SEPARATOR)
        if (split <= 0) return HudLine(listOf(HudSpan(line, VALUE)))
        val labelEnd = split + LABEL_SEPARATOR.length
        return HudLine(listOf(HudSpan(line.substring(0, labelEnd), LABEL), HudSpan(line.substring(labelEnd), VALUE)))
    }
}
