package dev.gsm.ui.popup

import dev.gsm.ui.skija.UiAnim
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ColorUtil.scaleAlpha
import dev.gsm.util.stripFormatting
import io.github.humbleui.skija.Canvas
import io.github.humbleui.skija.FilterBlurMode
import io.github.humbleui.skija.MaskFilter
import io.github.humbleui.skija.Paint
import io.github.humbleui.types.RRect
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import kotlin.math.ceil
import kotlin.math.roundToInt

internal fun interface PopupTextMeasurer {
    fun measure(text: String, size: Float, strong: Boolean): Float
}

internal data class PopupRenderSignature(
    val entryId: Long,
    val width: Float,
    val height: Float,
    val pixelsPerUnit: Float,
    val themeAccent: Int,
    val fontIdentity: Any,
    val alphaStep: Int,
    val progressPixels: Int,
) {
    fun needsRaster(previous: PopupRenderSignature?): Boolean =
        fontIdentity !== previous?.fontIdentity || this != previous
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

internal data class PopupPlacement(
    val entry: PopupEntry,
    val box: UiRect,
    val titleLines: List<String>,
    val subtitleLines: List<String>,
    val alpha: Float,
    val remainingFraction: Float,
    val titleSize: Float,
    val subtitleSize: Float,
) {
    val opaqueAccent: Int get() = entry.accentColor or 0xFF000000.toInt()
    val alphaStep: Int get() = (alpha * 255f).roundToInt().coerceIn(0, 255)

    fun progressPixels(pixelsPerUnit: Float): Int =
        (remainingFraction * box.w * pixelsPerUnit).roundToInt().coerceAtLeast(0)

    fun drawCard(draw: UiDraw) {
        val card = UiRect(0f, 0f, box.w, box.h)
        val radius = UiTheme.cardRadius
        PopupLayout.drawShadow(draw.canvas, card, radius, alpha)
        draw.fill(card, scaleAlpha(UiTheme.panel, alpha), radius)
        val fillW = card.w * remainingFraction
        if (fillW > 0.5f) {
            draw.clipped(card, radius) {
                draw.fill(
                    UiRect(0f, card.h - PopupLayout.PROGRESS_HEIGHT, fillW, PopupLayout.PROGRESS_HEIGHT),
                    scaleAlpha(opaqueAccent, alpha),
                )
            }
        }
        draw.border(card, scaleAlpha(UiTheme.outline, alpha), radius)
        drawContent(draw, card)
    }

    private fun drawContent(draw: UiDraw, card: UiRect) {
        val titleColor = scaleAlpha(UiTheme.text, alpha)
        val subColor = scaleAlpha(UiTheme.muted, alpha)
        if (entry.style == PopupStyle.TOAST) {
            val textX = PopupLayout.TOAST_PAD_X
            val textW = (card.w - PopupLayout.TOAST_PAD_X * 2f).coerceAtLeast(1f)
            var lineTop = PopupLayout.TOAST_PAD_TOP
            for (line in titleLines) {
                draw.text(line, textX, lineTop + PopupLayout.TOAST_TITLE_LINE / 2f, titleColor, titleSize, maxWidth = textW, strong = true)
                lineTop += PopupLayout.TOAST_TITLE_LINE
            }
            if (subtitleLines.isNotEmpty()) {
                lineTop += PopupLayout.TITLE_SUB_GAP
                for (line in subtitleLines) {
                    draw.text(line, textX, lineTop + PopupLayout.TOAST_SUB_LINE / 2f, subColor, subtitleSize, maxWidth = textW)
                    lineTop += PopupLayout.TOAST_SUB_LINE
                }
            }
        } else {
            val innerW = (card.w - PopupLayout.BANNER_PAD_X * 2f).coerceAtLeast(1f)
            val textBox = UiRect(PopupLayout.BANNER_PAD_X, 0f, innerW, 0f)
            var lineTop = PopupLayout.BANNER_PAD_TOP
            for (line in titleLines) {
                draw.centered(line, textBox.copy(y = lineTop, h = PopupLayout.BANNER_TITLE_LINE), titleColor, titleSize, strong = true)
                lineTop += PopupLayout.BANNER_TITLE_LINE
            }
            if (subtitleLines.isNotEmpty()) {
                lineTop += PopupLayout.TITLE_SUB_GAP
                for (line in subtitleLines) {
                    draw.centered(line, textBox.copy(y = lineTop, h = PopupLayout.BANNER_SUB_LINE), subColor, subtitleSize)
                    lineTop += PopupLayout.BANNER_SUB_LINE
                }
            }
        }
    }

    fun drawFallback(graphics: GuiGraphicsExtractor, font: Font) {
        val x0 = box.x.roundToInt()
        val y0 = box.y.roundToInt()
        val x1 = ceil(box.right).toInt()
        val y1 = ceil(box.bottom).toInt()
        graphics.fill(x0, y0, x1, y1, scaleAlpha(UiTheme.panel, alpha))
        val fillRight = x0 + ((x1 - x0) * remainingFraction).roundToInt()
        if (fillRight > x0) {
            graphics.fill(x0, (y1 - 2).coerceAtLeast(y0), fillRight, y1, scaleAlpha(opaqueAccent, alpha))
        }

        val padX = if (entry.style == PopupStyle.TOAST) PopupLayout.TOAST_PAD_X else PopupLayout.BANNER_PAD_X
        val padTop = if (entry.style == PopupStyle.TOAST) PopupLayout.TOAST_PAD_TOP else PopupLayout.BANNER_PAD_TOP
        val titleLine = if (entry.style == PopupStyle.TOAST) PopupLayout.TOAST_TITLE_LINE else PopupLayout.BANNER_TITLE_LINE
        val subLine = if (entry.style == PopupStyle.TOAST) PopupLayout.TOAST_SUB_LINE else PopupLayout.BANNER_SUB_LINE
        val textW = (box.w - padX * 2f).toInt().coerceAtLeast(1)

        fun drawLine(value: String, cy: Float, color: Int) {
            val shown = font.plainSubstrByWidth(value, textW)
            val drawX = if (entry.style == PopupStyle.BANNER) {
                (box.cx - font.width(shown) / 2f).roundToInt()
            } else {
                (box.x + padX).roundToInt()
            }
            graphics.text(font, shown, drawX, (cy - font.lineHeight / 2f).roundToInt(), scaleAlpha(color, alpha), false)
        }

        var lineTop = box.y + padTop
        for (line in titleLines) {
            drawLine(line, lineTop + titleLine / 2f, UiTheme.text)
            lineTop += titleLine
        }
        if (subtitleLines.isNotEmpty()) {
            lineTop += PopupLayout.TITLE_SUB_GAP
            for (line in subtitleLines) {
                drawLine(line, lineTop + subLine / 2f, UiTheme.muted)
                lineTop += subLine
            }
        }
    }
}

internal object PopupLayout {
    const val EDGE_MARGIN = 14f
    const val BOTTOM_MARGIN = 56f
    const val STACK_GAP = 8f
    const val TOAST_WIDTH = 248f
    const val BANNER_MIN_WIDTH = 220f
    const val BANNER_MAX_WIDTH = 380f
    const val TOAST_SLIDE = 24f
    const val BANNER_SLIDE = 10f
    const val SHADOW_PAD_X = 24f
    const val SHADOW_PAD_TOP = 18f
    const val SHADOW_PAD_BOTTOM = 30f
    const val PROGRESS_HEIGHT = 2f
    const val TOAST_PAD_X = 14f
    const val TOAST_PAD_TOP = 10f
    const val TOAST_PAD_BOTTOM = 11f
    const val TOAST_TITLE_LINE = 17f
    const val TOAST_SUB_LINE = 16f
    const val BANNER_PAD_X = 18f
    const val BANNER_PAD_TOP = 11f
    const val BANNER_PAD_BOTTOM = 11f
    const val BANNER_TITLE_LINE = 19f
    const val BANNER_SUB_LINE = 15f
    const val TITLE_SUB_GAP = 2f
    private const val MAX_SUBTITLE_LINES = 2
    private const val MIN_VISIBLE_ALPHA = 0.004f
    private const val SHADOW_SIGMA = 8f
    private const val SHADOW_OFFSET = 6f
    private const val SHADOW_COLOR = 0x66000000
    private val whitespace = Regex("\\s+")

    private var shadowPaint: Paint? = null
    private var shadowBlur: MaskFilter? = null

    fun cleanText(raw: String): String = stripFormatting(raw).replace(whitespace, " ").trim()

    fun wrapLines(text: String, maxWidth: Float, maxLines: Int = MAX_SUBTITLE_LINES, measure: (String) -> Float): List<String> {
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
        viewportW: Float,
        viewportH: Float,
        corner: ToastCorner,
        bannerYOffset: Float,
        measurer: PopupTextMeasurer,
        motion: PopupMotion? = null,
        dtSeconds: Float = 0f,
    ): List<PopupPlacement> {
        val availableWidth = viewportW - 2 * EDGE_MARGIN
        if (availableWidth <= TOAST_PAD_X * 2f) return emptyList()

        val newestFirst = active.asReversed()
        val (banners, toasts) = newestFirst.partition { it.style == PopupStyle.BANNER }
        val bannerSpecs = banners.map { measureCard(it, availableWidth, measurer) }
        val toastSpecs = toasts.map { measureCard(it, availableWidth, measurer) }

        val totalBannerHeight = (bannerSpecs.sumOf { (it.height + STACK_GAP).toDouble() }.toFloat() - STACK_GAP).coerceAtLeast(0f)
        val bannerTop = bannerYOffset.coerceIn(EDGE_MARGIN, (viewportH - totalBannerHeight - EDGE_MARGIN).coerceAtLeast(EDGE_MARGIN))

        val right = corner == ToastCorner.TOP_RIGHT || corner == ToastCorner.BOTTOM_RIGHT
        val bottom = corner == ToastCorner.BOTTOM_LEFT || corner == ToastCorner.BOTTOM_RIGHT
        val settledBannerBoxes = mutableListOf<UiRect>()
        val activeKeys = mutableSetOf<Any>()

        val result = buildList {
            var targetBannerY = bannerTop
            for (spec in bannerSpecs) {
                if (targetBannerY + spec.height > viewportH - EDGE_MARGIN) break
                val entry = spec.entry
                val alpha = entry.alpha(nowMs)
                val slideOffset = entry.slideOffset(nowMs)
                val x = (viewportW - spec.width) / 2f
                val animatedY = motion?.resolveY(entry.slotKey, targetBannerY, dtSeconds) ?: targetBannerY
                activeKeys += entry.slotKey
                val y = (animatedY - BANNER_SLIDE * slideOffset).coerceAtLeast(EDGE_MARGIN)
                settledBannerBoxes += UiRect(x, targetBannerY, spec.width, spec.height)
                if (alpha > MIN_VISIBLE_ALPHA) {
                    add(
                        PopupPlacement(
                            entry, UiRect(x, y, spec.width, spec.height), spec.titleLines, spec.subtitleLines,
                            alpha, entry.remainingFraction(nowMs), spec.titleSize, spec.subtitleSize,
                        ),
                    )
                }
                targetBannerY += spec.height + STACK_GAP
            }

            val toastBottom = viewportH - (if (bottom) BOTTOM_MARGIN else EDGE_MARGIN)
            var nextEdge = if (bottom) toastBottom else EDGE_MARGIN
            for (spec in toastSpecs) {
                val entry = spec.entry
                val settledX = if (right) viewportW - EDGE_MARGIN - spec.width else EDGE_MARGIN
                var targetY = if (bottom) nextEdge - spec.height else nextEdge
                for (banner in if (bottom) settledBannerBoxes.asReversed() else settledBannerBoxes) {
                    if (settledX < banner.right + STACK_GAP && settledX + spec.width > banner.x - STACK_GAP &&
                        targetY < banner.bottom + STACK_GAP && targetY + spec.height > banner.y - STACK_GAP
                    ) {
                        targetY = if (bottom) banner.y - STACK_GAP - spec.height else banner.bottom + STACK_GAP
                    }
                }
                if (targetY < EDGE_MARGIN || targetY + spec.height > toastBottom) continue
                val alpha = entry.alpha(nowMs)
                val slideOffset = entry.slideOffset(nowMs)
                val x = settledX + (if (right) TOAST_SLIDE else -TOAST_SLIDE) * slideOffset
                val y = motion?.resolveY(entry.slotKey, targetY, dtSeconds) ?: targetY
                activeKeys += entry.slotKey
                if (alpha > MIN_VISIBLE_ALPHA) {
                    add(
                        PopupPlacement(
                            entry, UiRect(x, y, spec.width, spec.height), spec.titleLines, spec.subtitleLines,
                            alpha, entry.remainingFraction(nowMs), spec.titleSize, spec.subtitleSize,
                        ),
                    )
                }
                nextEdge = if (bottom) targetY - STACK_GAP else targetY + spec.height + STACK_GAP
            }
        }
        motion?.prune(activeKeys)
        return result
    }

    private data class MeasuredCard(
        val entry: PopupEntry,
        val titleLines: List<String>,
        val subtitleLines: List<String>,
        val width: Float,
        val height: Float,
        val titleSize: Float,
        val subtitleSize: Float,
    )

    private fun measureCard(entry: PopupEntry, availableWidth: Float, measurer: PopupTextMeasurer): MeasuredCard {
        val title = cleanText(entry.title)
        val subtitle = cleanText(entry.subtitle)
        val isToast = entry.style == PopupStyle.TOAST
        val padTop = if (isToast) TOAST_PAD_TOP else BANNER_PAD_TOP
        val padBottom = if (isToast) TOAST_PAD_BOTTOM else BANNER_PAD_BOTTOM
        val titleSize = if (isToast) UiTheme.bodySize else 15f
        val subtitleSize = UiTheme.smallSize
        val titleLine = if (isToast) TOAST_TITLE_LINE else BANNER_TITLE_LINE
        val subLine = if (isToast) TOAST_SUB_LINE else BANNER_SUB_LINE

        val width: Float
        val titleLines: List<String>
        val subtitleLines: List<String>
        if (isToast) {
            width = minOf(TOAST_WIDTH, availableWidth)
            val maxTextW = (width - TOAST_PAD_X * 2f).coerceAtLeast(1f)
            titleLines = wrapLines(title, maxTextW, MAX_SUBTITLE_LINES) { measurer.measure(it, titleSize, true) }
            subtitleLines = wrapLines(subtitle, maxTextW, MAX_SUBTITLE_LINES) { measurer.measure(it, subtitleSize, false) }
        } else {
            val minW = minOf(BANNER_MIN_WIDTH, availableWidth)
            val maxW = minOf(BANNER_MAX_WIDTH, availableWidth)
            val maxTextW = (maxW - BANNER_PAD_X * 2f).coerceAtLeast(1f)
            titleLines = wrapLines(title, maxTextW, MAX_SUBTITLE_LINES) { measurer.measure(it, titleSize, true) }
            subtitleLines = wrapLines(subtitle, maxTextW, MAX_SUBTITLE_LINES) { measurer.measure(it, subtitleSize, false) }
            val titleW = titleLines.maxOfOrNull { measurer.measure(it, titleSize, true) } ?: 0f
            val subtitleW = subtitleLines.maxOfOrNull { measurer.measure(it, subtitleSize, false) } ?: 0f
            width = (BANNER_PAD_X * 2f + maxOf(titleW, subtitleW)).coerceIn(minW, maxW)
        }
        val titleCount = titleLines.size.coerceAtLeast(1)
        val contentH = titleCount * titleLine + if (subtitleLines.isEmpty()) 0f else TITLE_SUB_GAP + subtitleLines.size * subLine
        val height = padTop + contentH + padBottom
        return MeasuredCard(entry, titleLines, subtitleLines, width, height, titleSize, subtitleSize)
    }

    internal fun drawShadow(canvas: Canvas, box: UiRect, radius: Float, alpha: Float) {
        val paint = shadowPaint ?: Paint().setAntiAlias(true).also { shadowPaint = it }
        val blur = shadowBlur ?: MaskFilter.makeBlur(FilterBlurMode.NORMAL, SHADOW_SIGMA).also { shadowBlur = it }
        paint.color = scaleAlpha(SHADOW_COLOR, alpha)
        paint.maskFilter = blur
        canvas.drawRRect(RRect.makeXYWH(box.x, box.y + SHADOW_OFFSET, box.w, box.h, radius), paint)
    }

    internal fun closeResources() {
        shadowPaint?.close()
        shadowPaint = null
        shadowBlur?.close()
        shadowBlur = null
    }
}
