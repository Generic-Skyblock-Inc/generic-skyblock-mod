package dev.gsm.ui.skija

import io.github.humbleui.skija.Data
import io.github.humbleui.skija.Font
import io.github.humbleui.skija.FontEdging
import io.github.humbleui.skija.FontHinting
import io.github.humbleui.skija.FontMgr
import io.github.humbleui.skija.FontMetrics
import io.github.humbleui.skija.FontStyle
import io.github.humbleui.skija.FontVariation
import io.github.humbleui.skija.Typeface

enum class UiFont(val label: String) { INTER("Inter"), SYSTEM("System"), MONOSPACE("Monospace") }

object SkijaFonts : AutoCloseable {
    internal data class FontEntry(val font: Font, val metrics: FontMetrics)
    private data class FaceKey(val mono: Boolean, val strong: Boolean)
    private data class FontKey(val face: FaceKey, val size: Float)

    private const val SANS_PATH = "/assets/gsm/fonts/sans.ttf"
    private const val MONO_PATH = "/assets/gsm/fonts/mono.ttf"
    private const val WEIGHT_AXIS = "wght"
    private const val STRONG_WEIGHT = 620f
    private val systemFamilies = arrayOf("Segoe UI", "SF Pro Text", "Helvetica Neue", "Noto Sans", "DejaVu Sans")
    private val faces = mutableMapOf<FaceKey, Typeface>()
    private val fonts = mutableMapOf<FontKey, FontEntry>()
    private var textFont = UiFont.INTER

    fun select(font: UiFont) {
        if (font == textFont) return
        close()
        textFont = font
    }

    fun font(size: Float, mono: Boolean = false): Font = entry(size, mono).font

    internal fun entry(size: Float, mono: Boolean, strong: Boolean = false): FontEntry {
        val key = FontKey(FaceKey(mono, strong), size)
        return fonts.getOrPut(key) {
            val regular = faces.getOrPut(FaceKey(mono, strong = false)) { regularFace(mono) }
            val weighted = strong && regular.variationAxes.orEmpty().any { it?.tag == WEIGHT_AXIS }
            val face = if (weighted) faces.getOrPut(key.face) { regular.makeClone(FontVariation(WEIGHT_AXIS, STRONG_WEIGHT)) } else regular
            val font = Font(face, size)
                .setEdging(FontEdging.ANTI_ALIAS)
                .setSubpixel(true)
                .setMetricsLinear(true)
                .setHinting(FontHinting.NONE)
                .setEmboldened(strong && !weighted)
            FontEntry(font, font.metrics)
        }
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
        entry(size, mono, strong).font.measureTextWidth(text)

    fun truncate(text: String, maxWidth: Float, size: Float, mono: Boolean = false, strong: Boolean = false): String {
        if (maxWidth <= 0f) return ""
        if (measureWidth(text, size, mono, strong) <= maxWidth) return text
        val ellipsis = "…"
        if (measureWidth(ellipsis, size, mono, strong) > maxWidth) return ""
        var lower = 0
        var upper = text.codePointCount(0, text.length)
        while (lower < upper) {
            val middle = lower + (upper - lower + 1) / 2
            val end = text.offsetByCodePoints(0, middle)
            val candidate = text.substring(0, end) + ellipsis
            if (measureWidth(candidate, size, mono, strong) <= maxWidth) lower = middle else upper = middle - 1
        }
        return text.substring(0, text.offsetByCodePoints(0, lower)) + ellipsis
    }

    override fun close() {
        fonts.values.forEach { it.font.close() }
        fonts.clear()
        faces.values.forEach(Typeface::close)
        faces.clear()
    }
}
