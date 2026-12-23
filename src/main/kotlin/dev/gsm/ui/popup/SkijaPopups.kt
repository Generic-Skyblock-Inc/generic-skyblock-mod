package dev.gsm.ui.popup

import dev.gsm.features.settings.GsmSettings
import dev.gsm.ui.skija.SkijaFonts
import dev.gsm.ui.skija.SkijaNatives
import dev.gsm.ui.skija.SkijaSurface
import dev.gsm.ui.skija.UiTheme
import dev.gsm.ui.skija.drawRoundedRect
import dev.gsm.util.ColorUtil.withAlpha
import io.github.humbleui.skija.Canvas
import io.github.humbleui.skija.Paint
import io.github.humbleui.types.RRect
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import org.slf4j.LoggerFactory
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
        val TOAST = SkijaPopupMetrics(titleSize = 9.5f, subtitleSize = 9f, padX = 6f, capTop = 4.5f, titleAdvance = 11f, subtitleAdvance = 10.5f, bottom = 4.5f)
        val BANNER = SkijaPopupMetrics(titleSize = 11.5f, subtitleSize = 9.5f, padX = 8f, capTop = 5f, titleAdvance = 13f, subtitleAdvance = 11.5f, bottom = 5f)

        fun centeredBaseline(boxHeight: Int, textSize: Float): Float = ((boxHeight + textSize * CAP_HEIGHT) / 2f).roundToInt().toFloat()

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

internal data class PopupFrame(val width: Int, val height: Int, val radius: Float) {
    companion object {
        const val RADIUS = 4f

        fun of(boxW: Float, boxH: Float, pixelsPerUnit: Float): PopupFrame {
            require(pixelsPerUnit > 0f)
            return PopupFrame(
                width = (boxW * pixelsPerUnit).roundToInt().coerceAtLeast(1),
                height = (boxH * pixelsPerUnit).roundToInt().coerceAtLeast(1),
                radius = RADIUS * pixelsPerUnit,
            )
        }
    }
}

internal object SkijaPopups {
    private const val BACKGROUND_ALPHA = .9f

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
        val signature = Signature(popup.entry, popup.titleLines, popup.subtitleLines, frame, pixelsPerUnit, SkijaFonts.generation)
        if (signature != card.signature) {
            card.surface.update(frame.width, frame.height) { canvas -> paint(canvas, popup, frame, pixelsPerUnit) }
            card.signature = signature
        }
        val left = (popup.box.x * pixelsPerUnit).roundToInt()
        val top = (popup.box.y * pixelsPerUnit).roundToInt()
        card.surface.blit(graphics, left.toFloat() / guiScale, top.toFloat() / guiScale, guiScale, popup.alpha)
    }

    private fun paint(canvas: Canvas, popup: PopupPlacement, frame: PopupFrame, pixelsPerUnit: Float) {
        Paint().setAntiAlias(true).use { paint ->
            paint.color = withAlpha(UiTheme.panel, BACKGROUND_ALPHA)
            canvas.drawRoundedRect(RRect.makeXYWH(0f, 0f, frame.width.toFloat(), frame.height.toFloat(), frame.radius), paint)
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
        fun centeredBaseline(size: Float) = SkijaPopupMetrics.centeredBaseline(frame.height, size)
        fun baseline(index: Int) = (baselines[index] * pixelsPerUnit).roundToInt().toFloat()

        fun drawSubtitle(line: String, start: Float, baseline: Float) {
            var x = start
            for (span in PopupValueSpans.spans(line)) {
                drawText(canvas, paint, span.text, x, baseline, subtitleSize, strong = false, if (span.value) UiTheme.text else UiTheme.secondary)
                x += SkijaFonts.measureWidth(span.text, subtitleSize)
            }
        }

        if (popup.inline) {
            val title = popup.titleLines.single()
            val subtitle = popup.subtitleLines.single()
            val offset = SkijaFonts.measureWidth(title, titleSize, strong = true) + PopupLayout.INLINE_GAP * pixelsPerUnit
            val x = left(offset + SkijaFonts.measureWidth(subtitle, subtitleSize))
            drawText(canvas, paint, title, x, centeredBaseline(titleSize), titleSize, strong = true, popup.titleColor)
            drawSubtitle(subtitle, x + offset, centeredBaseline(subtitleSize))
            return
        }
        popup.titleLines.forEachIndexed { index, line ->
            val width = SkijaFonts.measureWidth(line, titleSize, strong = true)
            val lineBaseline = if (baselines.size == 1) centeredBaseline(titleSize) else baseline(index)
            drawText(canvas, paint, line, left(width), lineBaseline, titleSize, strong = true, popup.titleColor)
        }
        val firstSubtitle = popup.titleLines.size.coerceAtLeast(1)
        popup.subtitleLines.forEachIndexed { index, line ->
            drawSubtitle(line, left(SkijaFonts.measureWidth(line, subtitleSize)), baseline(firstSubtitle + index))
        }
    }

    private fun drawText(canvas: Canvas, paint: Paint, text: String, x: Float, baseline: Float, size: Float, strong: Boolean, color: Int) {
        if (text.isEmpty()) return
        paint.color = color
        val offset = SkijaFonts.entry(size, mono = false, strong = strong).baselineOffset
        SkijaFonts.prepare(text, size, strong = strong).draw(canvas, x, baseline + offset, paint)
    }
}
