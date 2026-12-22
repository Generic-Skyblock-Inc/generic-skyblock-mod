package dev.gsm.ui.popup

import dev.gsm.ui.skija.UiAnim
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.stripFormatting
import kotlin.math.ceil
import kotlin.math.floor

internal enum class PopupTextRole { TITLE, SUBTITLE }

internal interface PopupTypography {
    fun padX(style: PopupStyle): Float
    fun width(text: String, style: PopupStyle, role: PopupTextRole): Float
    fun height(style: PopupStyle, titleLines: Int, subtitleLines: Int): Float
}

internal class PopupMotion {
    private val positions = mutableMapOf<Any, Float>()

    fun resolveY(key: Any, targetY: Float, dtSeconds: Float): Float {
        val current = positions[key]
        val next = if (current == null || dtSeconds <= 0f) targetY else UiAnim.approach(current, targetY, dtSeconds, RATE)
        positions[key] = next
        return next
    }

    fun prune(activeKeys: Set<Any>) {
        positions.keys.retainAll(activeKeys)
    }

    fun clear() = positions.clear()

    private companion object {
        const val RATE = 18f
    }
}

internal data class PopupStyleMetrics(
    val centered: Boolean,
    val maxWidth: Float,
    val stackGap: Float,
    val slide: Float,
)

internal data class PopupPlacement(
    val entry: PopupEntry,
    val box: UiRect,
    val titleLines: List<String>,
    val subtitleLines: List<String>,
    val inline: Boolean,
    val alpha: Float,
) {
    val metrics: PopupStyleMetrics get() = PopupLayout.metrics(entry.style)
    val titleColor: Int get() = PopupLayout.readable(entry.accentColor or 0xFF000000.toInt())
}

internal data class PopupPlacements(val banners: List<PopupPlacement>, val toasts: List<PopupPlacement>)

internal object PopupLayout {
    const val EDGE_MARGIN = 7f
    const val BOTTOM_MARGIN = 28f
    const val MIN_WIDTH = 24f
    const val INLINE_GAP = 6f
    private const val DARK_LUMINANCE = 80
    private const val DARK_LIFT = .35f

    val TOAST = PopupStyleMetrics(centered = false, maxWidth = 240f, stackGap = 2f, slide = 10f)
    val BANNER = PopupStyleMetrics(centered = true, maxWidth = 240f, stackGap = 3f, slide = 5f)
    val TOAST_SLOT = PopupSlot(150f, SkijaPopupMetrics.TOAST.height(1, 0))
    val BANNER_SLOT = PopupSlot(120f, SkijaPopupMetrics.BANNER.height(1, 0))

    private val previews = mapOf(
        PopupStyle.TOAST to ("Toasts" to "stack from here"),
        PopupStyle.BANNER to ("Banners" to "show here"),
    )
    private const val MAX_LINES = 2
    private const val MIN_VISIBLE_ALPHA = 0.004f
    private val whitespace = Regex("\\s+")

    fun metrics(style: PopupStyle): PopupStyleMetrics = when (style) {
        PopupStyle.TOAST -> TOAST
        PopupStyle.BANNER -> BANNER
    }

    fun slot(style: PopupStyle): PopupSlot = when (style) {
        PopupStyle.TOAST -> TOAST_SLOT
        PopupStyle.BANNER -> BANNER_SLOT
    }

    fun readable(argb: Int): Int {
        val luminance = ((argb shr 16 and 0xFF) * 299 + (argb shr 8 and 0xFF) * 587 + (argb and 0xFF) * 114) / 1000
        return if (luminance < DARK_LUMINANCE) UiTheme.blend(argb, UiTheme.text, DARK_LIFT) else argb
    }

    fun cleanText(raw: String): String = stripFormatting(raw).replace(whitespace, " ").trim()

    fun wrapLines(text: String, maxWidth: Float, maxLines: Int = MAX_LINES, measure: (String) -> Float): List<String> {
        if (text.isEmpty() || maxWidth <= 0f || maxLines <= 0) return emptyList()
        if (measure(text) <= maxWidth) return listOf(text)
        if (maxLines == 1) return listOf(truncate(text, maxWidth, measure))
        val words = text.split(' ')
        val lines = mutableListOf<String>()
        var index = 0
        while (index < words.size && lines.size < maxLines - 1) {
            val first = words[index]
            if (measure(first) > maxWidth) {
                val splitAt = fitPrefix(first, maxWidth, measure)
                lines += first.substring(0, splitAt)
                val remainder = first.substring(splitAt)
                val rest = buildString {
                    if (remainder.isNotEmpty()) append(remainder)
                    for (i in index + 1 until words.size) {
                        if (isNotEmpty()) append(' ')
                        append(words[i])
                    }
                }
                if (rest.isNotEmpty()) lines += truncate(rest, maxWidth, measure)
                return lines
            }
            val current = StringBuilder(first)
            index++
            while (index < words.size) {
                val candidate = "$current ${words[index]}"
                if (measure(candidate) > maxWidth) break
                current.append(' ').append(words[index])
                index++
            }
            lines += current.toString()
        }
        if (index < words.size) {
            lines += truncate(words.subList(index, words.size).joinToString(" "), maxWidth, measure)
        }
        return lines
    }

    private fun truncate(text: String, maxWidth: Float, measure: (String) -> Float): String {
        if (measure(text) <= maxWidth) return text
        val ellipsis = "…"
        if (measure(ellipsis) > maxWidth) return ""
        val count = text.codePointCount(0, text.length)
        var low = 0
        var high = count
        while (low < high) {
            val mid = low + (high - low + 1) / 2
            val end = text.offsetByCodePoints(0, mid)
            if (measure(text.substring(0, end) + ellipsis) <= maxWidth) low = mid else high = mid - 1
        }
        return text.substring(0, text.offsetByCodePoints(0, low)) + ellipsis
    }

    private fun fitPrefix(word: String, maxWidth: Float, measure: (String) -> Float): Int {
        val count = word.codePointCount(0, word.length)
        if (count <= 1) return word.length
        var low = 1
        var high = count
        while (low < high) {
            val mid = low + (high - low + 1) / 2
            val end = word.offsetByCodePoints(0, mid)
            if (measure(word.substring(0, end)) <= maxWidth) low = mid else high = mid - 1
        }
        return word.offsetByCodePoints(0, low)
    }

    fun place(
        active: List<PopupEntry>,
        nowMs: Long,
        bannerAnchor: PopupAnchor,
        toastAnchor: PopupAnchor,
        typography: PopupTypography,
        motion: PopupMotion? = null,
        dtSeconds: Float = 0f,
        bannerToToast: Float = 1f,
    ): PopupPlacements {
        val newestFirst = active.asReversed()
        val (banners, toasts) = newestFirst.partition { it.style == PopupStyle.BANNER }
        val activeKeys = mutableSetOf<Any>()
        val settledBanners = mutableListOf<UiRect>()
        val stack = Stack(nowMs, typography, motion, dtSeconds, activeKeys)
        val bannerPlacements = stack.place(banners, bannerAnchor, PopupStyle.BANNER, emptyList(), settledBanners)
        val obstacles = settledBanners.map { it.scaled(bannerToToast) }
        val toastPlacements = stack.place(toasts, toastAnchor, PopupStyle.TOAST, obstacles, null)
        motion?.prune(activeKeys)
        return PopupPlacements(bannerPlacements, toastPlacements)
    }

    private class Stack(
        val nowMs: Long, val typography: PopupTypography, val motion: PopupMotion?, val dtSeconds: Float, val activeKeys: MutableSet<Any>,
    ) {
        fun place(
            entries: List<PopupEntry>, anchor: PopupAnchor, style: PopupStyle, obstacles: List<UiRect>, settled: MutableList<UiRect>?,
        ): List<PopupPlacement> {
            val metrics = metrics(style)
            val available = anchor.viewportW - 2 * EDGE_MARGIN
            if (available <= 2 * typography.padX(style)) return emptyList()
            val down = anchor.growth == StackGrowth.DOWN
            val ordered = if (down) obstacles.sortedBy { it.y } else obstacles.sortedByDescending { it.bottom }
            val side = anchor.entrySide
            val gap = metrics.stackGap
            var edge = anchor.firstEdge
            return buildList {
                for (entry in entries) {
                    val spec = measureCard(entry, available, typography)
                    val x = floor(anchor.x(spec.width))
                    var targetY = floor(anchor.top(edge, spec.height))
                    for (other in ordered) {
                        if (x < other.right + gap && x + spec.width > other.x - gap &&
                            targetY < other.bottom + gap && targetY + spec.height > other.y - gap
                        ) {
                            targetY = if (down) other.bottom + gap else other.y - gap - spec.height
                        }
                    }
                    if (!anchor.fits(targetY, spec.height)) continue
                    settled?.add(UiRect(x, targetY, spec.width, spec.height))
                    val alpha = entry.alpha(nowMs)
                    val offset = metrics.slide * entry.slideOffset(nowMs)
                    val y = (motion?.resolveY(entry.slotKey, targetY, dtSeconds) ?: targetY) + side.dy * offset
                    activeKeys += entry.slotKey
                    if (alpha > MIN_VISIBLE_ALPHA) add(spec.placement(UiRect(x + side.dx * offset, y, spec.width, spec.height), alpha))
                    edge = anchor.nextEdge(targetY, spec.height, gap)
                }
            }
        }
    }

    fun previewId(style: PopupStyle): Long = -1L - style.ordinal

    fun preview(style: PopupStyle, x: Float, y: Float, alpha: Float, typography: PopupTypography): PopupPlacement {
        val (title, subtitle) = previews.getValue(style)
        val slot = slot(style)
        val entry = PopupEntry(previewId(style), style, title, subtitle, UiTheme.text, 0L, 1L, null)
        val spec = measureCard(entry, slot.width, typography)
        return PopupPlacement(entry, UiRect(x, y, slot.width, spec.height), spec.titleLines, spec.subtitleLines, spec.inline, alpha)
    }

    private data class MeasuredCard(
        val entry: PopupEntry,
        val titleLines: List<String>,
        val subtitleLines: List<String>,
        val width: Float,
        val height: Float,
        val inline: Boolean,
    ) {
        fun placement(box: UiRect, alpha: Float) = PopupPlacement(entry, box, titleLines, subtitleLines, inline, alpha)
    }

    private fun measureCard(entry: PopupEntry, availableWidth: Float, typography: PopupTypography): MeasuredCard {
        val style = entry.style
        val maxW = metrics(style).maxWidth.coerceAtMost(availableWidth)
        val padX = typography.padX(style)
        val maxTextW = (maxW - 2 * padX).coerceAtLeast(1f)
        fun titleWidth(text: String) = typography.width(text, style, PopupTextRole.TITLE)
        fun subtitleWidth(text: String) = typography.width(text, style, PopupTextRole.SUBTITLE)
        val title = cleanText(entry.title).replaceFirstChar(Char::uppercaseChar)
        val subtitle = cleanText(entry.subtitle)
        val inlineW = ceil(titleWidth(title) + INLINE_GAP + subtitleWidth(subtitle)) + 2 * padX
        if (title.isNotEmpty() && subtitle.isNotEmpty() && inlineW <= maxW) {
            return MeasuredCard(entry, listOf(title), listOf(subtitle), inlineW, typography.height(style, 1, 0), inline = true)
        }
        val titleLines = wrapLines(title, maxTextW, MAX_LINES, ::titleWidth)
        val subtitleLines = wrapLines(subtitle, maxTextW, MAX_LINES, ::subtitleWidth)
        val textW = maxOf(titleLines.maxOfOrNull(::titleWidth) ?: 0f, subtitleLines.maxOfOrNull(::subtitleWidth) ?: 0f)
        val width = (ceil(textW) + 2 * padX).coerceIn(minOf(MIN_WIDTH, maxW), floor(maxW))
        return MeasuredCard(entry, titleLines, subtitleLines, width, typography.height(style, titleLines.size, subtitleLines.size), inline = false)
    }
}
