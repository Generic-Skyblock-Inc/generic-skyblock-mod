package dev.gsm.ui.skija

import dev.gsm.ui.skija.gpu.SkijaGpu
import io.github.humbleui.skija.Canvas
import io.github.humbleui.skija.FilterBlurMode
import io.github.humbleui.skija.MaskFilter
import io.github.humbleui.skija.Paint
import io.github.humbleui.skija.PathBuilder
import io.github.humbleui.skija.PaintMode
import io.github.humbleui.skija.PaintStrokeCap
import io.github.humbleui.skija.PaintStrokeJoin
import io.github.humbleui.skija.Shader
import io.github.humbleui.types.Rect
import io.github.humbleui.types.RRect
import net.minecraft.client.Minecraft
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.round
import kotlin.math.roundToInt

internal data class UiRect(val x: Float, val y: Float, val w: Float, val h: Float) {
    val right get() = x + w
    val bottom get() = y + h
    val cx get() = x + w / 2
    val cy get() = y + h / 2
    val rect get() = Rect.makeXYWH(x, y, w, h)
    fun contains(px: Float, py: Float) = px >= x && px < right && py >= y && py < bottom
    fun intersects(other: UiRect) = w > 0 && h > 0 && other.w > 0 && other.h > 0 &&
        right > other.x && other.right > x && bottom > other.y && other.bottom > y
    fun scaled(factor: Float) = UiRect(x * factor, y * factor, w * factor, h * factor)
    fun inset(amount: Float) = UiRect(x + amount, y + amount, (w - amount * 2).coerceAtLeast(0f), (h - amount * 2).coerceAtLeast(0f))
}

internal fun Canvas.drawRoundedRect(rrect: RRect, paint: Paint) {
    if (!SkijaGpu.avoidInstancedRRects || paint.mode != PaintMode.FILL) {
        drawRRect(rrect, paint)
        return
    }
    val radii = rrect._radii.let { r ->
        when (r.size) {
            1 -> FloatArray(8) { r[0] }
            2 -> FloatArray(8) { r[it % 2] }
            4 -> FloatArray(8) { r[it / 2] }
            else -> r.copyOf()
        }
    }
    val w = rrect.right - rrect.left
    val h = rrect.bottom - rrect.top
    val fit = minOf(1f, w / (radii[0] + radii[2]).coerceAtLeast(1e-6f), w / (radii[4] + radii[6]).coerceAtLeast(1e-6f),
        h / (radii[1] + radii[7]).coerceAtLeast(1e-6f), h / (radii[3] + radii[5]).coerceAtLeast(1e-6f))
    if (fit < 1f) for (i in radii.indices) radii[i] *= fit
    val weight = .70710678f
    PathBuilder().use { builder ->
        builder.moveTo(rrect.left + radii[0], rrect.top).lineTo(rrect.right - radii[2], rrect.top)
            .conicTo(rrect.right, rrect.top, rrect.right, rrect.top + radii[3], weight)
            .lineTo(rrect.right, rrect.bottom - radii[5]).conicTo(rrect.right, rrect.bottom, rrect.right - radii[4], rrect.bottom, weight)
            .lineTo(rrect.left + radii[6], rrect.bottom).conicTo(rrect.left, rrect.bottom, rrect.left, rrect.bottom - radii[7], weight)
            .lineTo(rrect.left, rrect.top + radii[1]).conicTo(rrect.left, rrect.top, rrect.left + radii[0], rrect.top, weight)
            .closePath().snapshot()
    }.use { drawPath(it, paint) }
}

internal data class UiHint(val input: String, val effect: String)

internal class HoverSuppression {
    var suppressed = false
        private set

    fun <T> during(suppress: Boolean, block: () -> T): T {
        val previous = suppressed
        suppressed = previous || suppress
        try {
            return block()
        } finally {
            suppressed = previous
        }
    }
}

internal class UiDraw(
    val canvas: Canvas,
    val mouseX: Float,
    val mouseY: Float,
    val pressed: Boolean = false,
    private val pixelsPerUnit: Float = 1f,
    private val hover: HoverSuppression = HoverSuppression(),
    private val bounds: PaintBounds? = null,
) {
    private val paint = sharedPaint ?: Paint().setAntiAlias(true).also { sharedPaint = it }
    val hairline = floor(pixelsPerUnit).coerceAtLeast(1f) / pixelsPerUnit

    fun hovered(box: UiRect) = !hover.suppressed && box.contains(mouseX, mouseY)

    fun visible(box: UiRect) = !canvas.quickReject(box.rect)

    fun textInputArea(caretX: Float, box: UiRect) {
        val client: Minecraft? = Minecraft.getInstance()
        if (client == null) return
        val scale = pixelsPerUnit / client.window.guiScale.coerceAtLeast(1)
        val x = (caretX * scale).roundToInt()
        client.textInputManager().setTextInputArea(x, (box.y * scale).roundToInt(), x + 1, (box.bottom * scale).roundToInt())
    }

    fun <T> withHoverSuppressed(suppressed: Boolean, block: () -> T): T = hover.during(suppressed, block)

    fun scaled(factor: Float) = UiDraw(canvas, mouseX / factor, mouseY / factor, pressed, pixelsPerUnit * factor, hover, bounds)

    private fun painted(left: Float, top: Float, right: Float, bottom: Float, outset: Float = 0f) {
        bounds?.add(canvas, left - outset, top - outset, right + outset, bottom + outset)
    }

    private fun painted(box: UiRect, outset: Float = 0f) = painted(box.x, box.y, box.right, box.bottom, outset)

    private fun snap(value: Float) = round(value * pixelsPerUnit) / pixelsPerUnit

    private fun snap(box: UiRect): UiRect {
        val x = snap(box.x)
        val y = snap(box.y)
        return UiRect(x, y, snap(box.right) - x, snap(box.bottom) - y)
    }

    fun fill(box: UiRect, color: Int, radius: Float = 0f) {
        paint.color = color
        val edges = snap(box)
        painted(edges)
        if (radius > 0) canvas.drawRoundedRect(RRect.makeXYWH(edges.x, edges.y, edges.w, edges.h, radius), paint)
        else canvas.drawRect(edges.rect, paint)
    }

    fun border(box: UiRect, color: Int, radius: Float = UiTheme.controlRadius) {
        val edges = snap(box).inset(hairline / 2)
        painted(edges, hairline)
        paint.color = color
        paint.mode = PaintMode.STROKE
        paint.strokeWidth = hairline
        try {
            canvas.drawRoundedRect(RRect.makeXYWH(edges.x, edges.y, edges.w, edges.h, (radius - hairline / 2).coerceAtLeast(0f)), paint)
        } finally {
            paint.mode = PaintMode.FILL
        }
    }

    fun outlined(box: UiRect, color: Int, outline: Int, radius: Float = UiTheme.controlRadius) {
        val edges = snap(box)
        val inner = edges.inset(hairline)
        val innerRadius = (radius - hairline).coerceAtLeast(0f)
        if (color ushr 24 == 0xFF) {
            fill(edges, outline, radius)
            fill(inner, color, innerRadius)
        } else {
            fill(inner, color, innerRadius)
            border(edges, outline, radius)
        }
    }

    fun faded(box: UiRect, alpha: Float, block: () -> Unit) {
        if (alpha <= 0f) return
        if (alpha >= 1f) return block()
        val saveCount = canvas.saveCount
        canvas.saveLayerAlpha(box.rect, (alpha * 255).roundToInt())
        try {
            block()
        } finally {
            canvas.restoreToCount(saveCount)
        }
    }

    fun shadow(box: UiRect, radius: Float = UiTheme.panelRadius) {
        val blur = shadowBlur ?: MaskFilter.makeBlur(FilterBlurMode.NORMAL, SHADOW_SIGMA).also { shadowBlur = it }
        painted(box.x, box.y + SHADOW_OFFSET, box.right, box.bottom + SHADOW_OFFSET, SHADOW_SIGMA * 3)
        paint.color = SHADOW_COLOR
        paint.maskFilter = blur
        try {
            canvas.drawRoundedRect(RRect.makeXYWH(box.x, box.y + SHADOW_OFFSET, box.w, box.h, radius), paint)
        } finally {
            paint.maskFilter = null
        }
    }

    fun panel(box: UiRect, color: Int = UiTheme.popup, radius: Float = UiTheme.panelRadius) {
        outlined(box, color, UiTheme.outline, radius)
    }

    fun card(box: UiRect, color: Int = UiTheme.raised) {
        outlined(box, color, UiTheme.divider, UiTheme.cardRadius)
    }

    fun line(x1: Float, y1: Float, x2: Float, y2: Float, color: Int, width: Float = 1f, cap: PaintStrokeCap = PaintStrokeCap.BUTT) {
        painted(minOf(x1, x2), minOf(y1, y2), maxOf(x1, x2), maxOf(y1, y2), width)
        paint.color = color
        paint.strokeWidth = width
        paint.strokeCap = cap
        try {
            canvas.drawLine(x1, y1, x2, y2, paint)
        } finally {
            paint.strokeCap = PaintStrokeCap.BUTT
        }
    }

    fun divider(x1: Float, x2: Float, y: Float, color: Int = UiTheme.divider) {
        val edges = Rect.makeLTRB(snap(x1), snap(y), maxOf(snap(x1), snap(x2)), snap(y) + hairline)
        painted(edges.left, edges.top, edges.right, edges.bottom)
        paint.color = color
        canvas.drawRect(edges, paint)
    }

    fun rule(x: Float, y1: Float, y2: Float, color: Int = UiTheme.divider) {
        val edges = Rect.makeLTRB(snap(x), snap(y1), snap(x) + hairline, maxOf(snap(y1), snap(y2)))
        painted(edges.left, edges.top, edges.right, edges.bottom)
        paint.color = color
        canvas.drawRect(edges, paint)
    }

    fun circle(x: Float, y: Float, radius: Float, color: Int) {
        painted(x - radius, y - radius, x + radius, y + radius)
        paint.color = color
        canvas.drawCircle(x, y, radius, paint)
    }

    fun text(
        value: String,
        x: Float,
        cy: Float,
        color: Int = UiTheme.text,
        size: Float = UiTheme.bodySize,
        maxWidth: Float = Float.POSITIVE_INFINITY,
        mono: Boolean = false,
        strong: Boolean = false,
    ) {
        if (value.isEmpty() || maxWidth <= 0f) return
        val label = SkijaFonts.prepare(value, size, mono, strong)
        val shown = (if (maxWidth.isFinite()) label.fit(maxWidth) else label) ?: return
        drawLabel(shown, x, cy, color)
    }

    private fun drawLabel(label: SkijaFonts.PreparedLabel, x: Float, cy: Float, color: Int) {
        paint.color = color
        val size = label.size
        if (bounds != null) painted(x, cy - size, x + label.width, cy + size, size / 4)
        label.draw(canvas, x, cy, paint)
    }

    fun editText(value: String, x: Float, cy: Float, size: Float, mono: Boolean, width: Float) {
        paint.color = UiTheme.text
        if (bounds != null) painted(x, cy - size, x + width, cy + size, size / 4)
        val entry = SkijaFonts.entry(size, mono)
        canvas.drawString(value, x, cy - entry.baselineOffset, entry.font, paint)
    }

    fun textRight(value: String, right: Float, cy: Float, color: Int, size: Float = UiTheme.bodySize, mono: Boolean = false): Float {
        if (value.isEmpty()) return right
        val label = SkijaFonts.prepare(value, size, mono)
        val x = right - label.width
        drawLabel(label, x, cy, color)
        return x
    }

    fun title(value: String, x: Float, cy: Float, maxWidth: Float, size: Float = UiTheme.titleSize, color: Int = UiTheme.text) {
        if (value.isEmpty() || maxWidth <= 0f) return
        val label = SkijaFonts.prepare(value, size, strong = true)
        val fitted = if (label.width > maxWidth) (floor(size * maxWidth / label.width * 2) / 2).coerceAtLeast(10f) else size
        val fittedLabel = if (fitted == size) label else SkijaFonts.prepare(value, fitted, strong = true)
        val shown = (if (maxWidth.isFinite()) fittedLabel.fit(maxWidth) else fittedLabel) ?: return
        drawLabel(shown, x, cy, color)
    }

    fun centered(
        value: String, box: UiRect, color: Int = UiTheme.text, size: Float = UiTheme.bodySize,
        mono: Boolean = false, strong: Boolean = false,
    ) {
        val maxWidth = box.w - 8
        if (maxWidth <= 0f) return
        val shown = SkijaFonts.prepare(value, size, mono, strong).fit(maxWidth) ?: return
        drawLabel(shown, box.cx - shown.width / 2, box.cy, color)
    }

    fun hints(hints: List<UiHint>, cx: Float, cy: Float, maxWidth: Float) {
        val size = UiTheme.smallSize
        val inner = 5f
        val outer = 18f
        val padding = 12f
        fun width(hint: UiHint) = SkijaFonts.measureWidth(hint.input, size) + inner + SkijaFonts.measureWidth(hint.effect, size)
        fun width(shown: List<UiHint>) = shown.sumOf { width(it).toDouble() }.toFloat() + outer * (shown.size - 1)

        var shown = hints
        while (shown.isNotEmpty() && width(shown) + padding * 2 > maxWidth) shown = shown.dropLast(1)
        if (shown.isEmpty()) return
        val strip = UiRect(cx - width(shown) / 2 - padding, cy - HINT_HEIGHT / 2, width(shown) + padding * 2, HINT_HEIGHT)
        outlined(strip, UiTheme.frame, UiTheme.outline, strip.h / 2)
        var x = strip.x + padding
        for (hint in shown) {
            text(hint.input, x, cy, UiTheme.secondary, size)
            text(hint.effect, x + SkijaFonts.measureWidth(hint.input, size) + inner, cy, UiTheme.muted, size)
            x += width(hint) + outer
        }
    }

    fun tooltip(value: String, screen: UiRect) {
        val size = UiTheme.smallSize
        val area = screen.inset(6f)
        if (area.w <= TOOLTIP_PADDING * 2 || area.h < TOOLTIP_HEIGHT) return
        val width = minOf(SkijaFonts.measureWidth(value, size) + TOOLTIP_PADDING * 2, area.w)
        val below = mouseY + 16
        val above = mouseY - TOOLTIP_HEIGHT - 8
        val y = (if (below + TOOLTIP_HEIGHT <= area.bottom) below else above).coerceIn(area.y, area.bottom - TOOLTIP_HEIGHT)
        val x = (mouseX + 12).coerceIn(area.x, area.right - width)
        val box = UiRect(x, y, width, TOOLTIP_HEIGHT)
        panel(box, UiTheme.popup, UiTheme.controlRadius)
        text(value, box.x + TOOLTIP_PADDING, box.cy, UiTheme.secondary, size, width - TOOLTIP_PADDING * 2)
    }

    fun clipped(box: UiRect, radius: Float = 0f, block: () -> Unit) {
        canvas.save()
        try {
            if (radius > 0) canvas.clipRRect(RRect.makeXYWH(box.x, box.y, box.w, box.h, radius), true)
            else canvas.clipRect(box.rect)
            val drawInside = { withHoverSuppressed(!box.contains(mouseX, mouseY), block) }
            if (bounds == null) drawInside() else bounds.clipped(canvas, box.x, box.y, box.right, box.bottom, drawInside)
        } finally {
            canvas.restore()
        }
    }

    fun face(box: UiRect, active: Boolean = false) {
        val over = hovered(box)
        outlined(box, if (over && pressed) UiTheme.pressed else if (over) UiTheme.hover else UiTheme.input,
            if (active) UiTheme.accent else if (over) UiTheme.edge else UiTheme.outline)
    }

    fun button(box: UiRect, label: String, mono: Boolean = false, active: Boolean = false) {
        val over = hovered(box)
        outlined(box, if (over && pressed) UiTheme.pressed else if (over) UiTheme.selected else UiTheme.hover,
            if (active) UiTheme.accent else if (over) UiTheme.edge else UiTheme.outline)
        centered(label, box, if (over || active) UiTheme.text else UiTheme.secondary, if (mono) UiTheme.smallSize else UiTheme.bodySize, mono)
    }

    fun primaryButton(box: UiRect, label: String) {
        fill(box, UiTheme.accent, UiTheme.controlRadius)
        if (hovered(box)) fill(box, if (pressed) 0x30000000 else 0x20FFFFFF, UiTheme.controlRadius)
        centered(label, box, UiTheme.onAccent, strong = true)
    }

    fun field(box: UiRect, focused: Boolean) {
        outlined(box, UiTheme.input, if (focused) UiTheme.accent else if (hovered(box)) UiTheme.edge else UiTheme.outline)
    }

    fun rowHover(box: UiRect, highlighted: Boolean = false, radius: Float = UiTheme.controlRadius) {
        val over = hovered(box)
        if (over || highlighted) fill(box, if (over && pressed) UiTheme.pressed else UiTheme.hover, radius)
        if (highlighted) border(box, UiTheme.accent, radius)
    }

    fun icon(icon: UiIcon, cx: Float, cy: Float, color: Int, size: Float = UiIcons.SIZE) {
        val scale = size / UiIcons.GRID
        painted(cx - size / 2, cy - size / 2, cx + size / 2, cy + size / 2, icon.strokeWidth * scale)
        paint.color = color
        val m = canvas.localToDeviceAsMatrix33.mat
        if (size > 0f && m[0] > 0f && m[4] > 0f && m[1] == 0f && m[3] == 0f &&
            m[6] == 0f && m[7] == 0f && m[8] == 1f
        ) {
            val width = (size * m[0]).roundToInt()
            val height = (size * m[4]).roundToInt()
            if (width in 1..UiIcons.MAX_IMAGE_SIZE && height in 1..UiIcons.MAX_IMAGE_SIZE) {
                val x = (round(cx * m[0] + m[2] - width / 2f) - m[2]) / m[0]
                val y = (round(cy * m[4] + m[5] - height / 2f) - m[5]) / m[4]
                canvas.drawImageRect(
                    UiIcons.image(icon, width, height),
                    Rect.makeWH(width.toFloat(), height.toFloat()),
                    Rect.makeXYWH(x, y, width / m[0], height / m[4]),
                    io.github.humbleui.skija.SamplingMode.LINEAR, paint, true,
                )
                return
            }
        }
        paint.mode = icon.paintMode
        paint.strokeWidth = icon.strokeWidth
        paint.strokeCap = PaintStrokeCap.ROUND
        paint.strokeJoin = PaintStrokeJoin.ROUND
        canvas.save()
        try {
            canvas.translate(cx - size / 2, cy - size / 2)
            canvas.scale(scale, scale)
            canvas.drawPath(UiIcons.path(icon), paint)
        } finally {
            canvas.restore()
            paint.mode = PaintMode.FILL
            paint.strokeCap = PaintStrokeCap.BUTT
            paint.strokeJoin = PaintStrokeJoin.MITER
        }
    }

    fun close(box: UiRect) {
        val over = hovered(box)
        if (over) fill(box, if (pressed) UiTheme.pressed else UiTheme.selected, UiTheme.controlRadius)
        val color = if (over) UiTheme.text else UiTheme.secondary
        icon(UiIcon.CLOSE, box.cx, box.cy, color, 12f)
    }

    fun chevron(x: Float, y: Float, direction: Direction, color: Int = UiTheme.secondary) {
        val (dx, dy) = when (direction) {
            Direction.UP -> 0f to -1.75f
            Direction.DOWN -> 0f to 1.75f
            Direction.LEFT -> -1.75f to 0f
            Direction.RIGHT -> 1.75f to 0f
        }
        val (sx, sy) = if (dx == 0f) 3.5f to 0f else 0f to 3.5f
        line(x - dx - sx, y - dy - sy, x + dx, y + dy, color, 1.4f, PaintStrokeCap.ROUND)
        line(x + dx, y + dy, x - dx + sx, y - dy + sy, color, 1.4f, PaintStrokeCap.ROUND)
    }

    fun check(x: Float, y: Float, color: Int) {
        icon(UiIcon.CHECK, x, y, color, 12f)
    }

    fun checkbox(box: UiRect, checked: Boolean) {
        if (checked) {
            fill(box, UiTheme.accent, UiTheme.markRadius)
            check(box.cx, box.cy, UiTheme.onAccent)
        } else {
            outlined(box, UiTheme.input, if (hovered(box)) UiTheme.secondary else UiTheme.edge, UiTheme.markRadius)
        }
    }

    fun search(x: Float, y: Float, color: Int = UiTheme.secondary) {
        paint.color = color
        paint.mode = PaintMode.STROKE
        paint.strokeWidth = 1.2f
        painted(x - 4.6f, y - 4.6f, x + 2.6f, y + 2.6f, 1.2f)
        try {
            canvas.drawCircle(x - 1, y - 1, 3.6f, paint)
        } finally {
            paint.mode = PaintMode.FILL
        }
        line(x + 1.7f, y + 1.7f, x + 4.8f, y + 4.8f, color, 1.2f, PaintStrokeCap.ROUND)
    }

    fun toggle(box: UiRect, position: Float) {
        fun blend(from: Int, to: Int): Int = UiTheme.blend(from, to, position)

        fill(box, blend(UiTheme.outline, UiTheme.accent), box.h / 2)
        val knob = box.h / 2 - 3
        val travel = box.w - box.h
        circle(box.x + box.h / 2 + travel * position, box.cy, knob, blend(UiTheme.secondary, UiTheme.onAccent))
    }

    fun slider(box: UiRect, position: Float, active: Boolean = false) {
        val track = sliderTrack(box)
        if (track.w <= 0f) return
        fill(track, UiTheme.outline, 2f)
        fill(track.copy(w = track.w * position), UiTheme.accent, 2f)
        val x = track.x + track.w * position
        circle(x, box.cy, if (active) 7.5f else 6.5f, UiTheme.panel)
        circle(x, box.cy, if (active) 6f else 5f, UiTheme.text)
    }

    fun sliderTrack(box: UiRect) =
        UiRect(box.x + SLIDER_INSET, box.cy - 2f, (box.w - SLIDER_INSET * 2).coerceAtLeast(0f), 4f)

    fun swatch(box: UiRect, argb: Int, radius: Float = UiTheme.markRadius) {
        clipped(box, radius) {
            if (argb ushr 24 != 0xFF) checker(box)
            fill(box, argb)
        }
        border(box, 0x33FFFFFF, radius)
    }

    fun checker(box: UiRect, cell: Float = CHECKER_CELL) {
        fill(box, CHECKER_LIGHT)
        val columns = ceil(box.w / cell).toInt()
        val rows = ceil(box.h / cell).toInt()
        for (row in 0 until rows) for (column in (row % 2) until columns step 2) {
            val x = box.x + column * cell
            val y = box.y + row * cell
            fill(UiRect(x, y, minOf(cell, box.right - x), minOf(cell, box.bottom - y)), CHECKER_DARK)
        }
    }

    fun handle(x: Float, y: Float, radius: Float, argb: Int) {
        circle(x, y, radius + 1f, HANDLE_SHADOW)
        circle(x, y, radius, 0xFFFFFFFF.toInt())
        if (argb ushr 24 != 0xFF) {
            clipped(UiRect(x - radius + 2, y - radius + 2, radius * 2 - 4, radius * 2 - 4), radius - 2) {
                checker(UiRect(x - radius, y - radius, radius * 2, radius * 2), 3f)
            }
        }
        circle(x, y, radius - 2f, argb)
    }

    fun gradient(box: UiRect, colors: IntArray, vertical: Boolean = false, radius: Float = UiTheme.markRadius) {
        if (box.w <= 0 || box.h <= 0) return
        val endX = if (vertical) box.x else box.right
        val endY = if (vertical) box.bottom else box.y
        painted(box)
        Shader.makeLinearGradient(box.x, box.y, endX, endY, colors).use {
            paint.color = -1
            paint.shader = it
            try {
                canvas.drawRoundedRect(RRect.makeXYWH(box.x, box.y, box.w, box.h, radius), paint)
            } finally {
                paint.shader = null
            }
        }
    }

    companion object {
        const val CHECKER_CELL = 4f
        private const val CHECKER_LIGHT = 0xFF3A3D44.toInt()
        private const val CHECKER_DARK = 0xFF26282D.toInt()
        private const val HANDLE_SHADOW = 0x59000000
        const val SLIDER_INSET = 7f
        const val HINT_HEIGHT = 22f
        private const val TOOLTIP_HEIGHT = 26f
        private const val TOOLTIP_PADDING = 10f
        private const val SHADOW_SIGMA = 8f
        private const val SHADOW_OFFSET = 6f
        private const val SHADOW_COLOR = 0x66000000
        private var sharedPaint: Paint? = null
        private var shadowBlur: MaskFilter? = null

        fun closePaint() {
            sharedPaint?.close()
            sharedPaint = null
            shadowBlur?.close()
            shadowBlur = null
        }
    }
}

internal enum class Direction { UP, DOWN, LEFT, RIGHT }

internal object UiAnim {
    var moving = false

    fun seconds(previous: Long, now: Long) =
        if (previous == 0L) 0f else ((now - previous) / 1_000_000_000f).coerceAtLeast(0f)

    fun appear(since: Long, durationNanos: Long = POPUP_FADE_NANOS): Float {
        val progress = 1f - ((System.nanoTime() - since) / durationNanos.toFloat()).coerceIn(0f, 1f)
        if (progress > 0f) moving = true
        return 1f - progress * progress * progress
    }

    private const val POPUP_FADE_NANOS = 140_000_000L

    fun approach(value: Float, target: Float, seconds: Float, rate: Float = 18f): Float {
        if (abs(value - target) < .05f) return target
        moving = true
        return target + (value - target) * exp(-rate * seconds)
    }
}
