package dev.gsm.ui.popup

import dev.gsm.features.settings.GsmSettings
import dev.gsm.ui.skija.SkijaFonts
import dev.gsm.ui.skija.SkijaNatives
import dev.gsm.ui.skija.SkijaSurface
import dev.gsm.util.ColorUtil.scaleAlpha
import dev.gsm.util.ColorUtil.withAlpha
import io.github.humbleui.skija.Canvas
import io.github.humbleui.skija.FilterBlurMode
import io.github.humbleui.skija.MaskFilter
import io.github.humbleui.skija.Paint
import io.github.humbleui.skija.PaintMode
import io.github.humbleui.skija.Shader
import io.github.humbleui.types.RRect
import io.github.humbleui.types.Rect
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import org.slf4j.LoggerFactory
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

internal data class SkijaPopupMetrics(
    val titleSize: Float,
    val subtitleSize: Float,
    val padX: Float,
    val capTop: Float,
    val titleAdvance: Float,
    val subtitleAdvance: Float,
    val bottom: Float,
) {
    fun baselines(titleLines: Int, subtitleLines: Int): List<Float> = buildList {
        var baseline = capTop + titleSize * CAP_HEIGHT
        add(baseline)
        repeat(titleLines - 1) {
            baseline += titleAdvance
            add(baseline)
        }
        repeat(subtitleLines) {
            baseline += subtitleAdvance
            add(baseline)
        }
    }

    fun height(titleLines: Int, subtitleLines: Int): Float = (baselines(titleLines, subtitleLines).last() + bottom).roundToInt().toFloat()

    fun size(role: PopupTextRole) = if (role == PopupTextRole.TITLE) titleSize else subtitleSize

    companion object {
        const val CAP_HEIGHT = .727f
        val TOAST = SkijaPopupMetrics(titleSize = 10.5f, subtitleSize = 9.5f, padX = 6f, capTop = 4f, titleAdvance = 12f, subtitleAdvance = 10f, bottom = 4.5f)
        val BANNER = SkijaPopupMetrics(titleSize = 13f, subtitleSize = 10f, padX = 8f, capTop = 4.5f, titleAdvance = 14f, subtitleAdvance = 11f, bottom = 5f)

        fun of(style: PopupStyle) = when (style) {
            PopupStyle.TOAST -> TOAST
            PopupStyle.BANNER -> BANNER
        }
    }
}

internal class SkijaTypography(private val measure: (String, Float, Boolean) -> Float) : PopupTypography {
    override fun padX(style: PopupStyle) = SkijaPopupMetrics.of(style).padX

    override fun width(text: String, style: PopupStyle, role: PopupTextRole) =
        measure(text, SkijaPopupMetrics.of(style).size(role), role == PopupTextRole.TITLE)

    override fun height(style: PopupStyle, titleLines: Int, subtitleLines: Int) =
        SkijaPopupMetrics.of(style).height(titleLines.coerceAtLeast(1), subtitleLines)
}

internal data class PopupTextSpan(val text: String, val value: Boolean)

internal object PopupValueSpans {
    private const val NUMBER = """[+-]?\d(?:[\d,./:]*\d)?%?"""
    private const val UNIT = "[smkMb]"
    private const val AMOUNT = """$NUMBER(?:$UNIT(?:\d(?:[\d,.]*\d)?$UNIT)*)?"""
    private val value = Regex("""(?<![\p{L}\d])(?:\($AMOUNT\)|$AMOUNT)(?![\p{L}\d])""")

    fun spans(text: String): List<PopupTextSpan> = buildList {
        var index = 0
        for (match in value.findAll(text)) {
            if (match.range.first > index) add(PopupTextSpan(text.substring(index, match.range.first), value = false))
            add(PopupTextSpan(match.value, value = true))
            index = match.range.last + 1
        }
        if (index < text.length) add(PopupTextSpan(text.substring(index), value = false))
    }
}

internal data class PixelRect(val x: Int, val y: Int, val w: Int, val h: Int) {
    val right get() = x + w
    val bottom get() = y + h
}

internal data class PopupFrame(val width: Int, val height: Int, val line: Int, val radius: Float, val margin: Int, val timerInset: Int) {
    fun timer(remainingFraction: Float, centered: Boolean): PixelRect? {
        val track = width - 2 * timerInset
        val filled = (track * remainingFraction.coerceIn(0f, 1f)).roundToInt()
        if (track <= 0 || filled <= 0) return null
        val left = timerInset + if (centered) (track - filled) / 2 else 0
        return PixelRect(left, height - 2 * line, filled, line)
    }

    companion object {
        const val RADIUS = 3.5f
        const val SHADOW_REACH = 3f
        const val TIMER_SIDE_GAP = 1f

        fun of(boxW: Float, boxH: Float, pixelsPerUnit: Float): PopupFrame {
            require(pixelsPerUnit > 0f)
            val line = floor(pixelsPerUnit).toInt().coerceAtLeast(1)
            return PopupFrame(
                width = (boxW * pixelsPerUnit).roundToInt().coerceAtLeast(2 * line + 1),
                height = (boxH * pixelsPerUnit).roundToInt().coerceAtLeast(2 * line + 1),
                line = line,
                radius = RADIUS * pixelsPerUnit,
                margin = ceil(SHADOW_REACH * pixelsPerUnit).toInt(),
                timerInset = line + (TIMER_SIDE_GAP * pixelsPerUnit).roundToInt(),
            )
        }
    }
}

internal object SkijaPopups {
    private const val BACKGROUND = 0xF00F0E13.toInt()
    private const val BORDER_TOP_ALPHA = .45f
    private const val BORDER_BOTTOM_ALPHA = .12f
    private const val TIMER_ALPHA = .85f
    private const val SUBTITLE = 0xFFA6A6AE.toInt()
    private const val VALUE = 0xFFF2F2F2.toInt()
    private const val SHADOW = 0x59000000
    private const val SHADOW_SIGMA = .75f
    private const val SHADOW_OFFSET = 1f

    private val logger = LoggerFactory.getLogger(SkijaPopups::class.java)
    private val live = mutableMapOf<Long, CachedCard>()
    private val previews = mutableMapOf<PopupStyle, CachedCard>()
    private var enabled = true

    val typography = SkijaTypography { text, size, strong -> SkijaFonts.measureWidth(text, size, strong = strong) }

    val available: Boolean get() = enabled && SkijaNatives.isReady

    private data class Signature(
        val entry: PopupEntry,
        val titleLines: List<String>,
        val subtitleLines: List<String>,
        val frame: PopupFrame,
        val pixelsPerUnit: Float,
        val alphaStep: Int,
        val fontGeneration: Long,
    )

    private class CachedCard(val surface: SkijaSurface) {
        var signature: Signature? = null
    }

    fun selectFont() = SkijaFonts.select(GsmSettings.menuFont)

    fun draw(graphics: GuiGraphicsExtractor, placements: List<PopupPlacement>, guiPerUnit: Float) {
        for (popup in placements) {
            val id = popup.entry.id
            draw(graphics, popup, guiPerUnit, live.getOrPut(id) { CachedCard(SkijaSurface("popup/$id")) })
        }
    }

    fun drawPreview(graphics: GuiGraphicsExtractor, popup: PopupPlacement, guiPerUnit: Float) {
        val style = popup.entry.style
        draw(graphics, popup, guiPerUnit, previews.getOrPut(style) { CachedCard(SkijaSurface("popup/preview_${style.name.lowercase()}")) })
    }

    fun retain(ids: Set<Long>) {
        val iterator = live.iterator()
        while (iterator.hasNext()) {
            val (id, card) = iterator.next()
            if (id in ids) continue
            iterator.remove()
            card.surface.close()
        }
    }

    fun close() {
        retain(emptySet())
        previews.values.forEach { it.surface.close() }
        previews.clear()
    }

    fun disable(failure: Throwable) {
        enabled = false
        try {
            close()
        } catch (cleanup: RuntimeException) {
            failure.addSuppressed(cleanup)
        } catch (cleanup: LinkageError) {
            failure.addSuppressed(cleanup)
        }
        logger.warn("Could not render GSM popups with Skija. Using Minecraft's tooltip renderer.", failure)
    }

    private fun draw(graphics: GuiGraphicsExtractor, popup: PopupPlacement, guiPerUnit: Float, card: CachedCard) {
        val guiScale = Minecraft.getInstance().window.guiScale
        if (guiScale <= 0 || guiPerUnit <= 0f) return
        val pixelsPerUnit = guiPerUnit * guiScale
        val frame = PopupFrame.of(popup.box.w, popup.box.h, pixelsPerUnit)
        val signature = Signature(
            popup.entry, popup.titleLines, popup.subtitleLines, frame, pixelsPerUnit,
            (popup.alpha * 255f).roundToInt(), SkijaFonts.generation,
        )
        val margin = frame.margin
        if (signature != card.signature) {
            card.surface.update(frame.width + 2 * margin, frame.height + 2 * margin) { canvas ->
                canvas.translate(margin.toFloat(), margin.toFloat())
                paint(canvas, popup, frame, pixelsPerUnit)
            }
            card.signature = signature
        }
        val left = (popup.box.x * pixelsPerUnit).roundToInt()
        val top = (popup.box.y * pixelsPerUnit).roundToInt()
        card.surface.blit(graphics, (left - margin).toFloat() / guiScale, (top - margin).toFloat() / guiScale, guiScale)
        val timer = frame.timer(popup.remainingFraction, popup.metrics.centered) ?: return
        val pose = graphics.pose()
        pose.pushMatrix()
        try {
            pose.translate(left.toFloat() / guiScale, top.toFloat() / guiScale)
            pose.scale(1f / guiScale, 1f / guiScale)
            graphics.fill(timer.x, timer.y, timer.right, timer.bottom, scaleAlpha(withAlpha(popup.titleColor, TIMER_ALPHA), popup.alpha))
        } finally {
            pose.popMatrix()
        }
    }

    private fun paint(canvas: Canvas, popup: PopupPlacement, frame: PopupFrame, pixelsPerUnit: Float) {
        val alpha = (popup.alpha * 255f).roundToInt().coerceIn(0, 255)
        if (alpha == 0) return
        val width = frame.width.toFloat()
        val height = frame.height.toFloat()
        val margin = frame.margin.toFloat()
        if (alpha < 255) canvas.saveLayerAlpha(Rect.makeLTRB(-margin, -margin, width + margin, height + margin), alpha)
        Paint().setAntiAlias(true).use { paint ->
            val shadowOffset = (SHADOW_OFFSET * pixelsPerUnit).roundToInt().toFloat()
            MaskFilter.makeBlur(FilterBlurMode.NORMAL, SHADOW_SIGMA * pixelsPerUnit).use { blur ->
                paint.color = SHADOW
                paint.maskFilter = blur
                canvas.drawRRect(RRect.makeXYWH(0f, shadowOffset, width, height, frame.radius), paint)
                paint.maskFilter = null
            }
            paint.color = BACKGROUND
            canvas.drawRRect(RRect.makeXYWH(0f, 0f, width, height, frame.radius), paint)

            val accent = popup.titleColor
            val line = frame.line.toFloat()
            val border = intArrayOf(withAlpha(accent, BORDER_TOP_ALPHA), withAlpha(accent, BORDER_BOTTOM_ALPHA))
            Shader.makeLinearGradient(0f, 0f, 0f, height, border).use { shader ->
                paint.color = -1
                paint.shader = shader
                paint.mode = PaintMode.STROKE
                paint.strokeWidth = line
                canvas.drawRRect(RRect.makeXYWH(line / 2, line / 2, width - line, height - line, frame.radius - line / 2), paint)
                paint.shader = null
                paint.mode = PaintMode.FILL
            }
            paintText(canvas, paint, popup, frame, pixelsPerUnit)
        }
    }

    private fun paintText(canvas: Canvas, paint: Paint, popup: PopupPlacement, frame: PopupFrame, pixelsPerUnit: Float) {
        val style = popup.entry.style
        val metrics = SkijaPopupMetrics.of(style)
        val centered = popup.metrics.centered
        val baselines = metrics.baselines(popup.titleLines.size.coerceAtLeast(1), popup.subtitleLines.size)
        val titleSize = metrics.titleSize * pixelsPerUnit
        val subtitleSize = metrics.subtitleSize * pixelsPerUnit
        val padX = (metrics.padX * pixelsPerUnit).roundToInt().toFloat()
        fun left(lineWidth: Float) = if (centered) floor((frame.width - lineWidth) / 2f) else padX
        fun baseline(index: Int) = (baselines[index] * pixelsPerUnit).roundToInt().toFloat()

        popup.titleLines.forEachIndexed { index, line ->
            val width = SkijaFonts.measureWidth(line, titleSize, strong = true)
            drawText(canvas, paint, line, left(width), baseline(index), titleSize, strong = true, popup.titleColor)
        }
        val firstSubtitle = popup.titleLines.size.coerceAtLeast(1)
        popup.subtitleLines.forEachIndexed { index, line ->
            val spans = PopupValueSpans.spans(line)
            val widths = spans.map { SkijaFonts.measureWidth(it.text, subtitleSize) }
            var x = left(widths.sum())
            spans.forEachIndexed { spanIndex, span ->
                drawText(canvas, paint, span.text, x, baseline(firstSubtitle + index), subtitleSize, strong = false, if (span.value) VALUE else SUBTITLE)
                x += widths[spanIndex]
            }
        }
    }

    private fun drawText(canvas: Canvas, paint: Paint, text: String, x: Float, baseline: Float, size: Float, strong: Boolean, color: Int) {
        if (text.isEmpty()) return
        paint.color = color
        val offset = SkijaFonts.entry(size, mono = false, strong = strong).baselineOffset
        SkijaFonts.prepare(text, size, strong = strong).draw(canvas, x, baseline + offset, paint)
    }
}
