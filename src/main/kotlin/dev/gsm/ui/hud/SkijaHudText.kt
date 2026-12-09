package dev.gsm.ui.hud

import com.google.gson.JsonParser
import com.mojang.blaze3d.font.GlyphProvider
import com.mojang.serialization.JsonOps
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.SkijaFonts
import dev.gsm.ui.skija.SkijaSurface
import dev.gsm.ui.skija.UiFont
import dev.gsm.ui.skija.drawRoundedRect
import io.github.humbleui.skija.BlendMode
import io.github.humbleui.skija.Canvas
import io.github.humbleui.skija.ColorFilter
import io.github.humbleui.skija.Font as SkijaFont
import io.github.humbleui.skija.FontEdging
import io.github.humbleui.skija.FontHinting
import io.github.humbleui.skija.FontMgr
import io.github.humbleui.skija.FontStyle
import io.github.humbleui.skija.Image
import io.github.humbleui.skija.ImageInfo
import io.github.humbleui.skija.Paint
import io.github.humbleui.skija.PaintMode
import io.github.humbleui.skija.SamplingMode
import io.github.humbleui.skija.Surface
import io.github.humbleui.types.RRect
import io.github.humbleui.types.Rect
import it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap
import net.fabricmc.fabric.api.resource.v1.ResourceLoader
import net.fabricmc.fabric.api.resource.v1.reloader.ResourceReloaderKeys
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.font.FontOption
import net.minecraft.client.gui.font.providers.BitmapProvider
import net.minecraft.client.gui.font.providers.GlyphProviderDefinition
import net.minecraft.client.gui.font.providers.UnihexProvider
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.FontDescription
import net.minecraft.resources.Identifier
import net.minecraft.server.packs.PackType
import net.minecraft.server.packs.resources.ResourceManager
import net.minecraft.server.packs.resources.ResourceManagerReloadListener
import net.minecraft.util.ARGB
import net.minecraft.util.FormattedCharSequence
import org.slf4j.LoggerFactory
import kotlin.math.ceil
import kotlin.math.floor

internal object SkijaHudText {
    private const val VECTOR_FONT_SIZE = 9f
    private const val VECTOR_SHADOW_OFFSET = 1f

    private val logger = LoggerFactory.getLogger(SkijaHudText::class.java)
    private const val PLACEMENT_PADDING = 4f
    private const val SURFACE_GRANULARITY = 32

    private val scoreboardSurface = SkijaSurface("scoreboard_text")
    private val providerList = GlyphProviderDefinition.Conditional.CODEC.listOf()
    private var generation = 0L
    private var atlas: Atlas? = null
    private val layers = HashMap<HudWidget, PlacedLayer>()
    private var layerSerial = 0
    private var scoreboardKey: Any? = null

    private data class FontKey(val id: Identifier, val options: Set<FontOption>, val generation: Long)
    private data class FallbackKey(val codepoint: Int, val bold: Boolean)
    private class FallbackEntry(val font: SkijaFont, val baselineOffset: Float)

    private val vectorFallbacks = mutableMapOf<FallbackKey, FallbackEntry?>()

    private val unihexGlyph = Class.forName("net.minecraft.client.gui.font.providers.UnihexProvider\$Glyph")
    private val unihexParts = unihexGlyph.recordComponents.associate { it.name to it.accessor.apply { isAccessible = true } }

    private class Glyph(val image: Image, val source: Rect, val width: Float, val height: Float, val top: Float, val offset: Float)

    private class Atlas(
        val key: FontKey, val image: Image?, private val sheetGlyphs: Map<Int, Glyph>,
        private val unihexDefinitions: List<UnihexProvider.Definition>, private val resources: ResourceManager,
    ) : AutoCloseable {
        val advances = Int2FloatOpenHashMap()
        private val unihexGlyphs = Int2ObjectOpenHashMap<Glyph?>()
        private val unihex: List<GlyphProvider> by lazy {
            unihexDefinitions.mapNotNull { definition ->
                try {
                    definition.unpack().left().orElse(null)?.load(resources)
                } catch (failure: Exception) {
                    logger.debug("Could not load HUD unihex glyphs", failure)
                    null
                }
            }
        }

        fun glyph(codepoint: Int): Glyph? {
            sheetGlyphs[codepoint]?.let { return it }
            if (unihexDefinitions.isEmpty()) return null
            if (unihexGlyphs.containsKey(codepoint)) return unihexGlyphs.get(codepoint)
            return rasterize(codepoint).also { unihexGlyphs.put(codepoint, it) }
        }

        private fun rasterize(codepoint: Int): Glyph? {
            val glyph = unihex.firstNotNullOfOrNull { it.getGlyph(codepoint) } ?: return null
            if (glyph.javaClass != unihexGlyph) return null
            val contents = unihexParts.getValue("contents").invoke(glyph) as UnihexProvider.LineData
            val left = unihexParts.getValue("left").invoke(glyph) as Int
            val width = unihexParts.getValue("right").invoke(glyph) as Int - left + 1
            if (width <= 0) return null
            val pixels = ByteArray(width * 16 * 4)
            for (row in 0 until 16) {
                val line = contents.line(row)
                for (column in 0 until width) {
                    if (line ushr (31 - left - column) and 1 != 0) pixels.fill(-1, (row * width + column) * 4, (row * width + column + 1) * 4)
                }
            }
            val image = Image.makeRasterFromBytes(ImageInfo.makeN32Premul(width, 16), pixels, width * 4L)
            return Glyph(image, Rect.makeWH(width.toFloat(), 16f), width / 2f, 8f, 0f, .5f)
        }

        override fun close() {
            image?.close()
            unihexGlyphs.values.forEach { it?.image?.close() }
            if (unihexDefinitions.isNotEmpty()) unihex.forEach(GlyphProvider::close)
        }
    }

    private data class LayerKey(
        val width: Int, val height: Int, val guiScale: Int, val style: HudStyle, val font: Font, val generation: Long,
    )

    private data class Entry(val placement: HudManager.Placement, val dimmed: Boolean) {
        fun matches(current: HudManager.Placement, preview: Boolean): Boolean =
            placement.widget === current.widget &&
                (placement.content === current.content || placement.content == current.content) &&
                placement.measurement === current.measurement && placement.rect == current.rect &&
                placement.scale == current.scale && dimmed == (preview && !current.widget.feature.enabled)
    }

    private class PlacedLayer(val surface: SkijaSurface) {
        var key: LayerKey? = null
        var entry: Entry? = null
        var x = 0
        var y = 0
        var used = false
    }

    private data class ScoreboardRenderKey(
        val width: Int, val height: Int, val pixelWidth: Int, val pixelHeight: Int, val guiScale: Int,
        val scale: Float, val menuFont: UiFont, val shadow: Boolean, val background: Int?, val outline: Int?,
        val dimmed: Boolean, val spans: List<ScoreboardSpan>,
    )

    internal data class ScoreboardSpan(val text: Component, val x: Float, val y: Float, val color: Int)

    fun register(invalidateMeasurements: () -> Unit) {
        val id = Identifier.fromNamespaceAndPath("gsm", "hud_text")
        val loader = ResourceLoader.get(PackType.CLIENT_RESOURCES)
        loader.registerReloadListener(id, ResourceManagerReloadListener {
            generation++
            close()
            invalidateMeasurements()
        })
        loader.addListenerOrdering(ResourceReloaderKeys.Client.FONTS, id)
    }

    fun measureVectorWidth(component: Component, menuFont: UiFont): Float {
        SkijaFonts.select(menuFont)
        var width = 0f
        forEachVectorRun(component, -1) { text, font, _, _, _, _, _ ->
            width += font?.measureTextWidth(text) ?: (text.codePointCount(0, text.length) * 4f)
        }
        return width
    }

    fun render(
        graphics: GuiGraphicsExtractor, font: Font, style: HudStyle, placements: List<HudManager.Placement>, preview: Boolean,
    ) {
        val client = Minecraft.getInstance()
        val window = client.window
        if (window.width <= 0 || window.height <= 0 || window.guiScale <= 0) return

        val key = LayerKey(window.width, window.height, window.guiScale, style, font, generation)
        val guiScale = key.guiScale.toFloat()
        layers.values.forEach { it.used = false }
        var glyphs: Atlas? = null
        for (placement in placements) {
            val layer = layers.getOrPut(placement.widget) { PlacedLayer(SkijaSurface("hud_text/${layerSerial++}")) }
            layer.used = true
            val dimmed = preview && !placement.widget.feature.enabled
            if (layer.key != key || layer.entry?.matches(placement, preview) != true) {
                val rect = placement.rect
                val padding = PLACEMENT_PADDING * placement.scale * guiScale
                val left = floor(rect.x * guiScale - padding).toInt()
                val top = floor(rect.y * guiScale - padding).toInt()
                val width = ceil((rect.x + rect.width) * guiScale + padding).toInt() - left
                val height = ceil((rect.y + rect.height) * guiScale + padding).toInt() - top
                if (width <= 0 || height <= 0) continue
                layer.key = null
                if (style.usesVectorFont) {
                    SkijaFonts.select(style.menuFont)
                    layer.surface.update(width, height, SURFACE_GRANULARITY) { canvas ->
                        canvas.translate(-left.toFloat(), -top.toFloat())
                        canvas.scale(guiScale, guiScale)
                        VectorPainter(canvas).use { it.draw(placement, style, dimmed) }
                    }
                } else {
                    val atlasGlyphs = glyphs ?: glyphAtlas(client.resourceManager, style).also { glyphs = it }
                    layer.surface.update(width, height, SURFACE_GRANULARITY) { canvas ->
                        canvas.translate(-left.toFloat(), -top.toFloat())
                        canvas.scale(guiScale, guiScale)
                        Painter(canvas, font, atlasGlyphs).use { it.draw(placement, style, dimmed) }
                    }
                }
                layer.key = key
                layer.entry = Entry(placement, dimmed)
                layer.x = left
                layer.y = top
            }
            layer.surface.blit(graphics, layer.x / guiScale, layer.y / guiScale, key.guiScale)
        }
        val iterator = layers.values.iterator()
        while (iterator.hasNext()) {
            val layer = iterator.next()
            if (layer.used) continue
            iterator.remove()
            layer.surface.close()
        }
    }

    private fun glyphAtlas(resources: ResourceManager, style: HudStyle): Atlas {
        val options = buildSet {
            if (style.forceUnicode) add(FontOption.UNIFORM)
            if (style.japaneseGlyphVariants) add(FontOption.JAPANESE_VARIANTS)
        }
        val fontKey = FontKey((style.font as FontDescription.Resource).id, options, generation)
        return atlas?.takeIf { it.key == fontKey } ?: buildAtlas(resources, fontKey).also {
            atlas?.close()
            atlas = it
        }
    }

    fun renderScoreboard(
        graphics: GuiGraphicsExtractor, rect: HudRect, scale: Float, width: Int, height: Int,
        background: Int?, outline: Int?, spans: List<ScoreboardSpan>, style: HudStyle, dimmed: Boolean,
    ) {
        val window = Minecraft.getInstance().window
        val guiScale = window.guiScale
        val pixelWidth = ceil(rect.width * guiScale).toInt()
        val pixelHeight = ceil(rect.height * guiScale).toInt()
        if (pixelWidth <= 0 || pixelHeight <= 0 || guiScale <= 0) return

        val key = ScoreboardRenderKey(
            width, height, pixelWidth, pixelHeight, guiScale, scale, style.menuFont, style.shadow,
            background.takeUnless { dimmed }, outline, dimmed, spans,
        )
        if (scoreboardKey != key) {
            SkijaFonts.select(style.menuFont)
            scoreboardSurface.update(pixelWidth, pixelHeight) { canvas ->
                canvas.scale(guiScale * scale, guiScale * scale)
                VectorPainter(canvas).use { painter ->
                    painter.drawBox(width.toFloat(), height.toFloat(), background.takeUnless { dimmed }, outline)
                    for (span in spans) {
                        painter.drawSpan(span.text, span.x, span.y, span.color, style.shadow)
                    }
                }
            }
            scoreboardKey = key
        }
        scoreboardSurface.blit(graphics, rect.x, rect.y, guiScale)
    }

    fun clearLayer() {
        layers.values.forEach { it.surface.close() }
        layers.clear()
        scoreboardKey = null
        scoreboardSurface.close()
    }

    fun close() {
        clearLayer()
        atlas?.close()
        atlas = null
        vectorFallbacks.values.forEach { it?.font?.close() }
        vectorFallbacks.clear()
    }

    private fun vectorFallback(codepoint: Int, bold: Boolean): FallbackEntry? =
        vectorFallbacks.getOrPut(FallbackKey(codepoint, bold)) {
            val style = if (bold) FontStyle.BOLD else FontStyle.NORMAL
            val typeface = FontMgr.getDefault().matchFamilyStyleCharacter(null, style, emptyArray(), codepoint)
                ?: return@getOrPut null
            typeface.use {
                val font = SkijaFont(it, VECTOR_FONT_SIZE)
                    .setEdging(FontEdging.ANTI_ALIAS)
                    .setSubpixel(true)
                    .setMetricsLinear(true)
                    .setHinting(FontHinting.NONE)
                val metrics = font.metrics
                FallbackEntry(font, (metrics.ascent + metrics.descent + metrics.leading) / 2f)
            }
        }

    private fun forEachVectorRun(
        component: Component, baseColor: Int,
        action: (text: String, font: SkijaFont?, baselineOffset: Float, color: Int, italic: Boolean, underlined: Boolean, strikethrough: Boolean) -> Unit,
    ) {
        val buffer = StringBuilder()
        var runColor = baseColor
        var runBold = false
        var runItalic = false
        var runUnderlined = false
        var runStrikethrough = false
        var hasRun = false

        fun flush() {
            if (buffer.isEmpty()) return
            val entry = SkijaFonts.entry(VECTOR_FONT_SIZE, mono = false, strong = runBold)
            action(buffer.toString(), entry.font, entry.baselineOffset, runColor, runItalic, runUnderlined, runStrikethrough)
            buffer.setLength(0)
        }

        component.visualOrderText.accept { _, format, codepoint ->
            val color = format.color?.let { ARGB.color(ARGB.alpha(baseColor), it.value) } ?: baseColor
            val display = if (format.isObfuscated && !Character.isWhitespace(codepoint)) '*'.code else codepoint
            val bold = format.isBold
            val italic = format.isItalic
            val underlined = format.isUnderlined
            val strikethrough = format.isStrikethrough

            val primary = SkijaFonts.entry(VECTOR_FONT_SIZE, mono = false, strong = bold)
            val isSpace = Character.isWhitespace(display) || Character.isSpaceChar(display)
            val inPrimary = isSpace || primary.font.getUTF32Glyph(display).toInt() != 0
            if (!inPrimary) {
                flush()
                val fallback = vectorFallback(display, bold)
                action(
                    Character.toString(display),
                    fallback?.font,
                    fallback?.baselineOffset ?: primary.baselineOffset,
                    color, italic, underlined, strikethrough,
                )
                return@accept true
            }
            if (hasRun && (color != runColor || bold != runBold || italic != runItalic ||
                    underlined != runUnderlined || strikethrough != runStrikethrough)
            ) {
                flush()
            }
            runColor = color
            runBold = bold
            runItalic = italic
            runUnderlined = underlined
            runStrikethrough = strikethrough
            hasRun = true
            buffer.appendCodePoint(display)
            true
        }
        flush()
    }

    private class VectorPainter(val canvas: Canvas) : AutoCloseable {
        private val paint = Paint().apply { isAntiAlias = true }

        fun draw(placement: HudManager.Placement, style: HudStyle, dimmed: Boolean) {
            val rect = placement.rect
            val scale = placement.scale
            canvas.save()
            try {
                canvas.translate(rect.x, rect.y)
                canvas.scale(scale, scale)
                if (ARGB.alpha(style.background) > 0 && !dimmed) {
                    paint.mode = PaintMode.FILL
                    paint.color = style.background
                    canvas.drawRoundedRect(roundedBox(ceil(rect.width / scale), ceil(rect.height / scale)), paint)
                }
                for (span in checkNotNull(placement.measurement).spans) {
                    val base = placement.textColor(span.color, dimmed)
                    if (ARGB.alpha(base) == 0) continue
                    drawSpan(span.text, span.x, span.y, base, style.shadow)
                }
            } finally {
                canvas.restore()
            }
        }

        fun drawBox(width: Float, height: Float, background: Int?, outline: Int?) {
            if (background != null) {
                paint.mode = PaintMode.FILL
                paint.color = background
                canvas.drawRoundedRect(roundedBox(width, height), paint)
            }
            if (outline != null) {
                paint.mode = PaintMode.STROKE
                paint.strokeWidth = 1f
                paint.color = outline
                canvas.drawRoundedRect(roundedBox((width - 1f).coerceAtLeast(0f), (height - 1f).coerceAtLeast(0f), .5f), paint)
                paint.mode = PaintMode.FILL
            }
        }

        fun drawSpan(component: Component, startX: Float, y: Float, baseColor: Int, shadow: Boolean) {
            var x = startX
            forEachVectorRun(component, baseColor) { text, font, baselineOffset, color, italic, underlined, strikethrough ->
                val width = font?.measureTextWidth(text) ?: (text.codePointCount(0, text.length) * 4f)
                val baseline = y + 4.5f - baselineOffset
                if (font == null) {
                    paint.mode = PaintMode.FILL
                    paint.color = color
                    canvas.drawRect(Rect.makeXYWH(x, y + 1f, width, 7f), paint)
                } else {
                    paint.mode = PaintMode.FILL
                    if (italic) {
                        canvas.save()
                        canvas.translate(x, baseline)
                        canvas.skew(-.22f, 0f)
                        try {
                            if (shadow) {
                                paint.color = ARGB.scaleRGB(color, .25f)
                                canvas.drawString(text, VECTOR_SHADOW_OFFSET, VECTOR_SHADOW_OFFSET, font, paint)
                            }
                            paint.color = color
                            canvas.drawString(text, 0f, 0f, font, paint)
                        } finally {
                            canvas.restore()
                        }
                    } else {
                        if (shadow) {
                            paint.color = ARGB.scaleRGB(color, .25f)
                            canvas.drawString(text, x + VECTOR_SHADOW_OFFSET, baseline + VECTOR_SHADOW_OFFSET, font, paint)
                        }
                        paint.color = color
                        canvas.drawString(text, x, baseline, font, paint)
                    }
                }
                if (underlined) drawRule(x, x + width, y + 8.5f, color, shadow)
                if (strikethrough) drawRule(x, x + width, y + 4.5f, color, shadow)
                x += width
            }
        }

        private fun drawRule(left: Float, right: Float, y: Float, color: Int, shadow: Boolean) {
            paint.mode = PaintMode.FILL
            if (shadow) {
                paint.color = ARGB.scaleRGB(color, .25f)
                canvas.drawRect(Rect.makeLTRB(left + VECTOR_SHADOW_OFFSET, y + VECTOR_SHADOW_OFFSET, right + VECTOR_SHADOW_OFFSET, y + .8f + VECTOR_SHADOW_OFFSET), paint)
            }
            paint.color = color
            canvas.drawRect(Rect.makeLTRB(left, y, right, y + .8f), paint)
        }

        override fun close() {
            paint.close()
        }
    }

    private fun glyphProviders(
        resources: ResourceManager, id: Identifier, options: Set<FontOption>, visiting: MutableSet<Identifier>,
    ): List<GlyphProviderDefinition> {
        if (!visiting.add(id)) return emptyList()
        val definitionId = id.withPath { "font/$it.json" }
        val providers = buildList {
            for (resource in resources.getResourceStack(definitionId).asReversed()) {
                val definitions = try {
                    val json = resource.openAsReader().use(JsonParser::parseReader).asJsonObject
                    providerList.parse(JsonOps.INSTANCE, json.get("providers")).orThrow
                } catch (failure: Exception) {
                    logger.debug("Could not read HUD bitmap providers from {}", definitionId, failure)
                    continue
                }
                for (conditional in definitions) {
                    if (!conditional.filter().apply(options)) continue
                    val definition = conditional.definition()
                    if (definition is BitmapProvider.Definition || definition is UnihexProvider.Definition) {
                        add(definition)
                    } else {
                        definition.unpack().right().ifPresent { reference ->
                            addAll(glyphProviders(resources, reference.id, options, visiting))
                        }
                    }
                }
            }
        }
        visiting.remove(id)
        return providers
    }

    private fun buildAtlas(resources: ResourceManager, key: FontKey): Atlas {
        val sheets = linkedMapOf<Identifier, Image>()
        try {
            val definitions = glyphProviders(resources, key.id, key.options, mutableSetOf())
            val providers = definitions.filterIsInstance<BitmapProvider.Definition>()
            val unihex = definitions.filterIsInstance<UnihexProvider.Definition>()
            for (provider in providers) {
                val file = provider.file().withPath { "textures/$it" }
                if (file in sheets) continue
                val resource = resources.getResource(file).orElse(null) ?: continue
                try {
                    sheets[file] = resource.open().use { Image.makeDeferredFromEncodedBytes(it.readAllBytes()) }
                } catch (failure: Exception) {
                    logger.debug("Could not read HUD glyph sheet {}", file, failure)
                }
            }
            if (sheets.isEmpty()) return Atlas(key, null, emptyMap(), unihex, resources)
            val glyphs = mutableMapOf<Int, Glyph>()
            val offsets = mutableMapOf<Identifier, Int>()
            Surface.makeRasterN32Premul(sheets.values.maxOf { it.width }, sheets.values.sumOf { it.height }).use { packed ->
                packed.canvas.clear(0)
                var offset = 0
                for ((id, image) in sheets) {
                    offsets[id] = offset
                    packed.canvas.drawImage(image, 0f, offset.toFloat())
                    offset += image.height
                }
                val packedImage = packed.makeImageSnapshot()
                for (provider in providers) {
                    val file = provider.file().withPath { "textures/$it" }
                    val image = sheets[file] ?: continue
                    val grid = provider.codepointGrid()
                    val cellWidth = image.width / grid.first().size
                    val cellHeight = image.height / grid.size
                    if (cellWidth == 0 || cellHeight == 0) continue
                    val top = 7f - provider.ascent()
                    val height = provider.height().toFloat()
                    val width = cellWidth * (height / cellHeight)
                    val imageY = offsets.getValue(file)
                    for ((row, codepoints) in grid.withIndex()) {
                        for ((column, codepoint) in codepoints.withIndex()) {
                            if (codepoint == 0 || codepoint in glyphs) continue
                            val source = Rect.makeXYWH(
                                (column * cellWidth).toFloat(), (imageY + row * cellHeight).toFloat(),
                                cellWidth.toFloat(), cellHeight.toFloat(),
                            )
                            glyphs[codepoint] = Glyph(packedImage, source, width, height, top, 1f)
                        }
                    }
                }
                return Atlas(key, packedImage, glyphs, unihex, resources)
            }
        } finally {
            sheets.values.forEach(Image::close)
        }
    }

    private class Painter(val canvas: Canvas, val font: Font, val atlas: Atlas) : AutoCloseable {
        private val solid = Paint()
        private val backdrop = Paint().apply { isAntiAlias = true }
        private val inks = mutableMapOf<Int, Paint>()
        private val fallbackFonts = mutableMapOf<Int, SkijaFont?>()

        fun draw(placement: HudManager.Placement, style: HudStyle, dimmed: Boolean) {
            val rect = placement.rect
            val scale = placement.scale
            canvas.save()
            try {
                canvas.translate(rect.x, rect.y)
                canvas.scale(scale, scale)
                if (ARGB.alpha(style.background) > 0 && !dimmed) {
                    backdrop.color = style.background
                    canvas.drawRoundedRect(roundedBox(ceil(rect.width / scale), ceil(rect.height / scale)), backdrop)
                }
                for (span in checkNotNull(placement.measurement).spans) {
                    val base = placement.textColor(span.color, dimmed)
                    if (ARGB.alpha(base) == 0) continue
                    var x = span.x.toFloat()
                    val y = span.y.toFloat()
                    span.text.visualOrderText.accept { index, format, codepoint ->
                        val color = format.color?.let { ARGB.color(ARGB.alpha(base), it.value) } ?: base
                        val advanceKey = codepoint * 2 + if (format.isBold) 1 else 0
                        val advance = if (atlas.advances.containsKey(advanceKey)) atlas.advances.get(advanceKey) else {
                            font.splitter.stringWidth(FormattedCharSequence.codepoint(codepoint, format))
                                .also { atlas.advances.put(advanceKey, it) }
                        }
                        val display = if (format.isObfuscated && !Character.isWhitespace(codepoint)) '*'.code else codepoint
                        val glyph = atlas.glyph(display)
                        val offset = glyph?.offset ?: 1f
                        val boldOffset = if (format.isBold) offset else 0f
                        if (style.shadow) {
                            drawGlyph(glyph, display, x + offset, y + offset, ARGB.scaleRGB(color, .25f), boldOffset, format.isItalic)
                        }
                        drawGlyph(glyph, display, x, y, color, boldOffset, format.isItalic)
                        if (format.isUnderlined || format.isStrikethrough) {
                            val left = x - if (index == 0) 2f else 1f
                            if (format.isUnderlined) drawRule(left, x + advance, y + 8f, color, style.shadow)
                            if (format.isStrikethrough) drawRule(left, x + advance, y + 3.5f, color, style.shadow)
                        }
                        x += advance
                        true
                    }
                }
            } finally {
                canvas.restore()
            }
        }

        private fun drawGlyph(glyph: Glyph?, codepoint: Int, x: Float, y: Float, color: Int, boldOffset: Float, italic: Boolean) {
            if (Character.isWhitespace(codepoint) || Character.isSpaceChar(codepoint) || Character.isISOControl(codepoint)) return
            if (glyph == null) {
                if (codepoint !in fallbackFonts) {
                    fallbackFonts[codepoint] = FontMgr.getDefault().matchFamilyStyleCharacter(null, FontStyle.NORMAL, emptyArray(), codepoint)
                        ?.use { SkijaFont(it, 9f) }
                }
                solid.color = color
                val fallback = fallbackFonts[codepoint]
                if (fallback == null) {
                    canvas.drawRect(Rect.makeXYWH(x, y, 4f, 7f), solid)
                } else {
                    fallback.skewX = if (italic) -.25f else 0f
                    fallback.isEmboldened = boldOffset != 0f
                    canvas.drawString(Character.toString(codepoint), x, y + 7f, fallback, solid)
                }
                return
            }
            val ink = inks.getOrPut(color) {
                Paint().also { paint -> ColorFilter.makeBlend(color, BlendMode.MODULATE).use { paint.colorFilter = it } }
            }
            val targetX: Float
            val targetY: Float
            if (italic) {
                canvas.save()
                canvas.translate(x + 1f, y)
                canvas.skew(-.25f, 0f)
                targetX = 0f
                targetY = glyph.top
            } else {
                targetX = x
                targetY = y + glyph.top
            }
            try {
                val dest = Rect.makeXYWH(targetX, targetY, glyph.width, glyph.height)
                canvas.drawImageRect(glyph.image, glyph.source, dest, SamplingMode.DEFAULT, ink, true)
                if (boldOffset != 0f) {
                    val bold = Rect.makeXYWH(targetX + boldOffset, targetY, glyph.width, glyph.height)
                    canvas.drawImageRect(glyph.image, glyph.source, bold, SamplingMode.DEFAULT, ink, true)
                }
            } finally {
                if (italic) canvas.restore()
            }
        }

        private fun drawRule(left: Float, right: Float, y: Float, color: Int, shadow: Boolean) {
            if (shadow) {
                solid.color = ARGB.scaleRGB(color, .25f)
                canvas.drawRect(Rect.makeLTRB(left + 1f, y + 1f, right + 1f, y + 2f), solid)
            }
            solid.color = color
            canvas.drawRect(Rect.makeLTRB(left, y, right, y + 1f), solid)
        }

        override fun close() {
            solid.close()
            backdrop.close()
            inks.values.forEach(Paint::close)
            fallbackFonts.values.forEach { it?.close() }
        }
    }
}

private fun roundedBox(width: Float, height: Float, inset: Float = 0f): RRect =
    RRect.makeXYWH(inset, inset, width, height, (RoundedBoxes.PANEL_RADIUS - inset).coerceIn(0f, minOf(width, height) / 2))
