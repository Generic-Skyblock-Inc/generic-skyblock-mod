package dev.gsm.ui.hud

import com.google.gson.JsonParser
import com.mojang.blaze3d.font.GlyphProvider
import com.mojang.serialization.JsonOps
import dev.gsm.ui.skija.SkijaSurface
import io.github.humbleui.skija.BlendMode
import io.github.humbleui.skija.Canvas
import io.github.humbleui.skija.ColorFilter
import io.github.humbleui.skija.Font as SkijaFont
import io.github.humbleui.skija.FontMgr
import io.github.humbleui.skija.FontStyle
import io.github.humbleui.skija.Image
import io.github.humbleui.skija.ImageInfo
import io.github.humbleui.skija.Paint
import io.github.humbleui.skija.SamplingMode
import io.github.humbleui.skija.Surface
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
import net.minecraft.network.chat.FontDescription
import net.minecraft.resources.Identifier
import net.minecraft.server.packs.PackType
import net.minecraft.server.packs.resources.ResourceManager
import net.minecraft.server.packs.resources.ResourceManagerReloadListener
import net.minecraft.util.ARGB
import net.minecraft.util.FormattedCharSequence
import org.slf4j.LoggerFactory
import kotlin.math.ceil

internal object SkijaHudText {
    private val logger = LoggerFactory.getLogger(SkijaHudText::class.java)
    private val surface = SkijaSurface("hud_text")
    private val providerList = GlyphProviderDefinition.Conditional.CODEC.listOf()
    private var generation = 0L
    private var atlas: Atlas? = null
    private var frame: Frame? = null

    private data class FontKey(val id: Identifier, val options: Set<FontOption>, val generation: Long)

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
            placement.widget === current.widget && placement.content === current.content &&
                placement.measurement === current.measurement && placement.rect == current.rect &&
                placement.scale == current.scale && dimmed == (preview && !current.widget.feature.enabled)
    }

    private data class Frame(val key: LayerKey, val entries: List<Entry>)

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

    fun render(
        graphics: GuiGraphicsExtractor, font: Font, style: HudStyle, placements: List<HudManager.Placement>, preview: Boolean,
    ) {
        val client = Minecraft.getInstance()
        val window = client.window
        if (placements.isEmpty() || window.width <= 0 || window.height <= 0 || window.guiScale <= 0) return

        val key = LayerKey(window.width, window.height, window.guiScale, style, font, generation)
        val previous = frame
        if (previous == null || previous.key != key || previous.entries.size != placements.size ||
            placements.indices.any { !previous.entries[it].matches(placements[it], preview) }
        ) {
            val options = buildSet {
                if (style.forceUnicode) add(FontOption.UNIFORM)
                if (style.japaneseGlyphVariants) add(FontOption.JAPANESE_VARIANTS)
            }
            val fontKey = FontKey((style.font as FontDescription.Resource).id, options, generation)
            val glyphs = atlas?.takeIf { it.key == fontKey } ?: buildAtlas(client.resourceManager, fontKey).also {
                atlas?.close()
                atlas = it
            }
            val entries = placements.map { Entry(it, preview && !it.widget.feature.enabled) }
            surface.update(key.width, key.height) { canvas ->
                canvas.scale(key.guiScale.toFloat(), key.guiScale.toFloat())
                Painter(canvas, font, glyphs).use { painter ->
                    for ((placement, dimmed) in entries) painter.draw(placement, style, dimmed)
                }
            }
            frame = Frame(key, entries)
        }
        surface.blit(graphics, 0f, 0f, key.guiScale)
    }

    fun clearLayer() {
        frame = null
        surface.close()
    }

    fun close() {
        clearLayer()
        atlas?.close()
        atlas = null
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
                    solid.color = style.background
                    canvas.drawRect(Rect.makeWH(ceil(rect.width / scale), ceil(rect.height / scale)), solid)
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
            inks.values.forEach(Paint::close)
            fallbackFonts.values.forEach { it?.close() }
        }
    }
}
