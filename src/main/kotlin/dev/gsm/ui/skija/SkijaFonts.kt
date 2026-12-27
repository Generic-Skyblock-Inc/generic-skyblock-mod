package dev.gsm.ui.skija

import dev.gsm.features.general.StreamerMode
import io.github.humbleui.skija.Canvas
import io.github.humbleui.skija.Data
import io.github.humbleui.skija.Font
import io.github.humbleui.skija.FontEdging
import io.github.humbleui.skija.FontHinting
import io.github.humbleui.skija.FontMgr
import io.github.humbleui.skija.FontMetrics
import io.github.humbleui.skija.FontStyle
import io.github.humbleui.skija.FontVariation
import io.github.humbleui.skija.Paint
import io.github.humbleui.skija.TextBlob
import io.github.humbleui.skija.Typeface

enum class UiFont(val label: String) { INTER("Inter"), SYSTEM("System"), MONOSPACE("Monospace") }

object SkijaFonts : AutoCloseable {
    internal class FontEntry(val font: Font, metrics: FontMetrics) {
        val baselineOffset = (metrics.ascent + metrics.descent + metrics.leading) / 2
        val ellipsisWidth by lazy(LazyThreadSafetyMode.NONE) { font.measureTextWidth(ELLIPSIS) }
    }

    internal data class FontKey(val size: Float, val mono: Boolean, val strong: Boolean) {
        val usesPathMetrics get() = size > SKIA_PATH_METRICS_THRESHOLD
    }

    internal class PreparedLabel(
        private val text: String,
        private val key: FontKey,
        private val baselineOffset: Float,
        private val glyphs: ShortArray,
        private val positions: FloatArray,
        val width: Float,
    ) {
        private var blob: TextBlob? = null
        val size get() = key.size

        fun fit(maxWidth: Float): PreparedLabel? {
            if (maxWidth <= 0f) return null
            if (width <= maxWidth) return takeIf { text.isNotEmpty() }
            val shown = truncate(maxWidth)
            return if (shown.isEmpty()) null else prepare(shown, key)
        }

        fun truncate(maxWidth: Float): String {
            if (width <= maxWidth) return text
            val entry = entry(key)
            val ellipsisWidth = entry.ellipsisWidth
            if (ellipsisWidth > maxWidth) return ""
            var lower = 0
            var upper = glyphs.size
            while (lower < upper) {
                val middle = lower + (upper - lower + 1) / 2
                val candidateWidth = if (key.usesPathMetrics) {
                    entry.font.measureTextWidth(text.substring(0, text.offsetByCodePoints(0, middle)) + ELLIPSIS)
                } else {
                    val prefixWidth = if (middle == glyphs.size) width else positions[middle]
                    prefixWidth + ellipsisWidth
                }
                if (candidateWidth <= maxWidth) lower = middle else upper = middle - 1
            }
            return text.substring(0, text.offsetByCodePoints(0, lower)) + ELLIPSIS
        }

        fun draw(canvas: Canvas, x: Float, cy: Float, paint: Paint) {
            val baseline = cy - baselineOffset
            if (key.usesPathMetrics) {
                canvas.drawString(text, x, baseline, entry(key).font, paint)
                return
            }
            if (glyphs.isEmpty()) return
            val cached = blob
            if (cached != null) {
                canvas.drawTextBlob(cached, x, baseline, paint)
                return
            }
            val prepared = TextBlob.makeFromPosH(glyphs, positions, 0f, entry(key).font)
            if (text.length <= MAX_CACHED_TEXT_LENGTH) {
                blob = prepared
                canvas.drawTextBlob(prepared, x, baseline, paint)
            } else {
                prepared.use { canvas.drawTextBlob(it, x, baseline, paint) }
            }
        }

        fun closeBlob() {
            blob?.close()
            blob = null
        }
    }

    private data class FaceKey(val mono: Boolean, val strong: Boolean)
    private data class LabelKey(val generation: Long, val font: FontKey, val text: String)

    private const val MAX_FONTS = 128
    private const val MAX_LABELS = 1024
    private const val MAX_CACHED_TEXT_LENGTH = 256
    private const val SKIA_PATH_METRICS_THRESHOLD = 256f
    private const val ELLIPSIS = "…"
    private const val SANS_PATH = "/assets/gsm/fonts/sans.ttf"
    private const val MONO_PATH = "/assets/gsm/fonts/mono.ttf"
    private const val WEIGHT_AXIS = "wght"
    private const val STRONG_WEIGHT = 620f
    private val systemFamilies = arrayOf("Segoe UI", "SF Pro Text", "Helvetica Neue", "Noto Sans", "DejaVu Sans")
    private val faces = mutableMapOf<FaceKey, Typeface>()
    private val fonts = object : LinkedHashMap<FontKey, FontEntry>(16, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<FontKey, FontEntry>): Boolean {
            if (size <= MAX_FONTS) return false
            eldest.value.font.close()
            return true
        }
    }
    private val labels = object : LinkedHashMap<LabelKey, PreparedLabel>(16, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<LabelKey, PreparedLabel>): Boolean {
            if (size <= MAX_LABELS) return false
            eldest.value.closeBlob()
            return true
        }
    }
    private var textFont = UiFont.INTER
    internal var generation = 0L
        private set

    fun select(font: UiFont) {
        if (font == textFont) return
        close()
        textFont = font
        generation++
    }

    fun font(size: Float, mono: Boolean = false): Font = entry(size, mono).font

    internal fun entry(size: Float, mono: Boolean, strong: Boolean = false): FontEntry = entry(FontKey(size, mono, strong))

    private fun entry(key: FontKey): FontEntry =
        fonts.getOrPut(key) {
            val regular = faces.getOrPut(FaceKey(key.mono, strong = false)) { regularFace(key.mono) }
            val weighted = key.strong && regular.variationAxes.orEmpty().any { it?.tag == WEIGHT_AXIS }
            val face = if (weighted) {
                faces.getOrPut(FaceKey(key.mono, strong = true)) { regular.makeClone(FontVariation(WEIGHT_AXIS, STRONG_WEIGHT)) }
            } else regular
            val font = Font(face, key.size)
                .setEdging(FontEdging.ANTI_ALIAS)
                .setSubpixel(true)
                .setMetricsLinear(true)
                .setHinting(FontHinting.NONE)
                .setEmboldened(key.strong && !weighted)
            FontEntry(font, font.metrics)
        }

    internal fun prepare(text: String, size: Float, mono: Boolean = false, strong: Boolean = false): PreparedLabel =
        prepare(StreamerMode.replace(text), FontKey(size, mono, strong))

    private fun prepare(text: String, key: FontKey): PreparedLabel {
        if (text.length > MAX_CACHED_TEXT_LENGTH) return prepareUncached(text, key)
        return labels.getOrPut(LabelKey(generation, key, text)) { prepareUncached(text, key) }
    }

    private fun prepareUncached(text: String, key: FontKey): PreparedLabel {
        val entry = entry(key)
        val glyphs = entry.font.getStringGlyphs(text)
        val positions = if (key.usesPathMetrics || glyphs.isEmpty()) FloatArray(0) else entry.font.getWidths(glyphs)
        var width = 0f
        for (i in positions.indices) {
            val advance = positions[i]
            positions[i] = width
            width += advance
        }
        if (key.usesPathMetrics) width = entry.font.measureTextWidth(text)
        return PreparedLabel(text, key, entry.baselineOffset, glyphs, positions, width)
    }

    private fun regularFace(mono: Boolean): Typeface = when {
        mono || textFont == UiFont.MONOSPACE -> bundled(MONO_PATH)
        textFont == UiFont.SYSTEM -> FontMgr.getDefault().matchFamiliesStyle(systemFamilies, FontStyle.NORMAL) ?: bundled(SANS_PATH)
        else -> bundled(SANS_PATH)
    }

    private fun bundled(path: String): Typeface {
        val bytes = checkNotNull(javaClass.getResourceAsStream(path)) { "Missing font $path" }.use { it.readBytes() }
        return Data.makeFromBytes(bytes).use { checkNotNull(FontMgr.getDefault().makeFromData(it)) { "Invalid font $path" } }
    }

    fun measureWidth(text: String, size: Float, mono: Boolean = false, strong: Boolean = false): Float =
        prepare(text, size, mono, strong).width

    internal fun measureEditWidth(text: String, size: Float, mono: Boolean): Float =
        entry(size, mono).font.measureTextWidth(text)

    fun truncate(text: String, maxWidth: Float, size: Float, mono: Boolean = false, strong: Boolean = false): String {
        if (maxWidth <= 0f) return ""
        return prepare(text, size, mono, strong).truncate(maxWidth)
    }

    override fun close() {
        labels.values.forEach(PreparedLabel::closeBlob)
        labels.clear()
        fonts.values.forEach { it.font.close() }
        fonts.clear()
        faces.values.forEach(Typeface::close)
        faces.clear()
    }
}
