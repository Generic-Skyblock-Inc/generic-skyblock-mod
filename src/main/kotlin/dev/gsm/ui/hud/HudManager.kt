package dev.gsm.ui.hud

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.config.HudElementSetting
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.HudRenderEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.settings.GsmSettings
import dev.gsm.features.inventory.StorageOverlay
import dev.gsm.ui.skija.SkijaNatives
import dev.gsm.ui.skija.UiFont
import dev.gsm.ui.skija.UiTheme
import dev.gsm.ui.skija.roundedFill
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.ChatComponent
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.locale.Language
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.FontDescription
import net.minecraft.resources.Identifier
import net.minecraft.util.ARGB
import net.minecraft.world.entity.player.ChatVisiblity
import net.minecraft.world.item.ItemStack
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

enum class HudFont(val label: String, internal val description: FontDescription) {
    MINECRAFT("Minecraft", FontDescription.DEFAULT),
    UNICODE("Unicode", FontDescription.Resource(Identifier.withDefaultNamespace("uniform"))),
}

internal data class HudStyle(
    val hudFont: HudFont, val menuFont: UiFont, val font: FontDescription, val shadow: Boolean, val background: Int,
    val forceUnicode: Boolean, val japaneseGlyphVariants: Boolean,
) {
    val usesVectorFont: Boolean get() = hudFont == HudFont.UNICODE && SkijaNatives.isReady
    fun component(text: String): Component = Component.literal(text).withStyle { it.withFont(font) }
}

internal data class MeasuredHudSpan(val text: Component, val x: Float, val y: Float, val color: Int)

internal data class MeasuredHudIcon(val stack: ItemStack, val x: Float, val y: Float)

internal data class HudTextMeasurement(val size: HudSize, val spans: List<MeasuredHudSpan>, val icons: List<MeasuredHudIcon>)

internal class HudTextMeasurementCache {
    internal class Entry(
        var content: HudContent, val style: HudStyle, val fontIdentity: Any, val language: Language,
        val alignRight: Boolean, val measurement: HudTextMeasurement,
    )

    private var last: Entry? = null

    inline fun measure(
        content: HudContent, style: HudStyle, fontIdentity: Any, language: Language,
        alignRight: Boolean = false, widthOf: (Component) -> Float,
    ): HudTextMeasurement {
        val cached = last
        if (cached != null && cached.fontIdentity === fontIdentity && cached.language === language &&
            cached.style == style && cached.alignRight == alignRight &&
            (cached.content === content || cached.content == content)
        ) {
            cached.content = content
            return cached.measurement
        }

        var widestLine = 0f
        val lineWidths = FloatArray(content.lines.size)
        val rawSpans = ArrayList<Pair<Int, MeasuredHudSpan>>()
        val rawIcons = ArrayList<Pair<Int, MeasuredHudIcon>>()
        content.lines.forEachIndexed { index, line ->
            var x = (HudText.PADDING + content.textInset).toFloat()
            val y = (HudText.PADDING + index * HudText.LINE_HEIGHT).toFloat()
            line.icon?.let { rawIcons += index to MeasuredHudIcon(it, HudText.PADDING.toFloat(), y - 1f) }
            for (span in line.spans) {
                val text = style.component(span.text)
                rawSpans += index to MeasuredHudSpan(text, x, y, UiTheme.readable(span.color))
                x += widthOf(text)
            }
            val lineWidth = x - HudText.PADDING
            lineWidths[index] = lineWidth
            widestLine = maxOf(widestLine, lineWidth)
        }
        val totalWidth = ceil(widestLine)
        val shifts = lineWidths.map { if (alignRight) (totalWidth - it).coerceAtLeast(0f) else 0f }
        val spans = rawSpans.map { (index, span) -> span.copy(x = span.x + shifts[index]) }
        val icons = rawIcons.map { (index, icon) -> icon.copy(x = icon.x + shifts[index]) }
        val height = (content.lines.size * HudText.LINE_HEIGHT - 1).coerceAtLeast(0)
        val size = content.customSize ?: HudSize(totalWidth + HudText.PADDING * 2f, height + HudText.PADDING * 2f)
        return HudTextMeasurement(size, spans, icons).also { last = Entry(content, style, fontIdentity, language, alignRight, it) }
    }
}

object HudManager {
    private const val DIMMED_ALPHA = 0x55
    private const val ITEM_SIZE = 16f
    private val widgets = linkedMapOf<String, HudWidget>()
    private val textMeasurements = mutableMapOf<HudWidget, HudTextMeasurementCache>()
    internal val registeredWidgets: Collection<HudWidget> get() = widgets.values.toList()
    private var subscriptions = emptyList<AutoCloseable>()
    private val preparedContent = mutableMapOf<HudWidget, HudContent?>()
    private val preparedPreviews = mutableMapOf<HudWidget, HudContent>()
    private var contentContext: ContentContext? = null
    private var lastLayout: LayoutResult? = null
    private var vanillaSidebarThisFrame: HudRect? = null
    private var reservedViewport: HudSize? = null
    private var reservedSidebar: HudRect? = null
    private val reservedRects = mutableMapOf<HudWidget, ReservedPlacement>()

    private data class ReservedPlacement(val bounds: HudBounds, val rect: HudRect)

    private data class ContentContext(
        val configRevision: Long, val style: HudStyle, val font: Font, val language: Language,
        val viewport: HudSize, val guiScale: Int, val width: Int, val height: Int,
    )

    private data class LayoutContext(
        val viewport: HudSize, val guiScale: Int, val sidebar: HudRect?, val vanilla: List<HudRect>, val pinned: HudElementSetting?,
        val preview: Boolean,
    )

    private data class LayoutItem(val widget: HudWidget, val bounds: HudBounds, val rect: HudRect, val enabled: Boolean) {
        fun matches(placement: Placement): Boolean =
            widget === placement.widget && bounds == placement.bounds && rect == placement.rect && enabled == widget.shown
    }

    private data class LayoutResult(val context: LayoutContext, val items: List<LayoutItem>, val rects: List<HudRect>)

    fun registerLineHud(
        feature: Feature,
        setting: HudElementSetting,
        title: String? = null,
        everyFrame: Boolean = false,
        islands: Set<SkyBlockIsland> = feature.islands,
        preview: () -> List<HudLine>,
        lines: () -> List<HudLine>,
    ): HudWidget = registerCustomHud(feature, setting, everyFrame, islands) { isPreview ->
        val shown = if (isPreview) preview() else lines()
        if (!isPreview && shown.isEmpty()) null else HudContent(listOfNotNull(title?.let(HudText::title)) + shown)
    }

    fun registerCustomHud(feature: Feature, setting: HudElementSetting, renderer: HudRenderer): HudWidget =
        registerCustomHud(feature, setting, everyFrame = false, renderer = renderer)

    fun registerCustomHud(
        feature: Feature, setting: HudElementSetting, everyFrame: Boolean = false, islands: Set<SkyBlockIsland> = feature.islands,
        renderer: HudRenderer,
    ): HudWidget = add(HudWidget(feature, setting, HudLayoutRole.WIDGET, renderer, everyFrame, islands))

    fun registerSidebarHud(feature: Feature, setting: HudElementSetting, renderer: HudRenderer): HudWidget =
        add(HudWidget(feature, setting, HudLayoutRole.SIDEBAR, renderer, everyFrame = true))

    fun registerOverlayHud(feature: Feature, setting: HudElementSetting, renderer: HudRenderer): HudWidget =
        add(HudWidget(feature, setting, HudLayoutRole.OVERLAY, renderer, everyFrame = false))

    private fun add(widget: HudWidget): HudWidget {
        val feature = widget.feature
        val setting = widget.setting
        require(feature.settings.any { it === setting }) { "HUD setting ${setting.id} does not belong to ${feature.id}" }
        require(feature.islands.isEmpty() || (widget.islands.isNotEmpty() && feature.islands.containsAll(widget.islands))) {
            "HUD ${widget.id} shows on ${widget.islands} outside its feature islands ${feature.islands}"
        }
        require(widgets.putIfAbsent(widget.id, widget) == null) { "HUD already registered for ${widget.id}" }
        return widget
    }

    internal fun register() {
        check(subscriptions.isEmpty())
        SkijaHudText.register {
            clearPreparedContent()
            textMeasurements.clear()
        }
        subscriptions = listOf(
            GsmMod.events.subscribe<HudRenderEvent>(handler = ::render),
            GsmMod.events.subscribe<ClientTickEvent> { clearPreparedContent() },
            GsmMod.events.subscribe<WorldChangeEvent> { clearPreparedContent() },
        )
    }

    private fun clearPreparedContent() {
        preparedContent.clear()
        preparedPreviews.clear()
    }

    internal fun close() {
        subscriptions.forEach(AutoCloseable::close)
        subscriptions = emptyList()
        SkijaHudText.close()
        clearPreparedContent()
        contentContext = null
        textMeasurements.clear()
        lastLayout = null
        reservedRects.clear()
        reservedViewport = null
        reservedSidebar = null
        vanillaSidebarThisFrame = null
    }

    @JvmStatic
    fun recordVanillaSidebarFill(x0: Int, y0: Int, x1: Int, y1: Int) {
        val fill = HudRect(minOf(x0, x1).toFloat(), minOf(y0, y1).toFloat(), abs(x1 - x0).toFloat(), abs(y1 - y0).toFloat())
        vanillaSidebarThisFrame = vanillaSidebarThisFrame?.union(fill) ?: fill
    }

    internal fun vanillaZones(viewport: HudSize): List<HudRect> {
        val options = Minecraft.getInstance().options
        val chat = if (options.chatVisibility().get() == ChatVisiblity.HIDDEN) null else {
            val scale = options.chatScale().get().toFloat()
            HudLayoutMath.chatZone(
                viewport, ChatComponent.getWidth(options.chatWidth().get()).toFloat(),
                ChatComponent.getHeight(options.chatHeightUnfocused().get()).toFloat(), scale,
            )
        }
        return listOfNotNull(chat, HudLayoutMath.hotbarZone(viewport), HudLayoutMath.crosshairZone(viewport))
    }

    private fun arrange(
        placements: MutableList<Placement>, viewport: HudSize, guiScale: Int, vanillaSidebar: HudRect?, vanilla: List<HudRect>,
    ): List<Placement> = arrangeCached(placements, viewport, guiScale, vanillaSidebar, vanilla, pinned = null, preview = false)

    internal fun arrangePreview(
        placements: MutableList<Placement>, viewport: HudSize, guiScale: Int, pinned: HudElementSetting?,
        vanilla: List<HudRect> = emptyList(),
    ): List<Placement> = arrangeCached(placements, viewport, guiScale, vanillaSidebar = null, vanilla, pinned, preview = true)

    private fun arrangeCached(
        placements: MutableList<Placement>, viewport: HudSize, guiScale: Int, vanillaSidebar: HudRect?, vanilla: List<HudRect>,
        pinned: HudElementSetting?, preview: Boolean,
    ): List<Placement> {
        val context = LayoutContext(viewport, guiScale, vanillaSidebar, vanilla, pinned, preview)
        val cached = lastLayout
        val rects = if (cached != null && cached.context == context && cached.items.size == placements.size &&
            placements.indices.all { cached.items[it].matches(placements[it]) }
        ) {
            cached.rects
        } else {
            val resolved = if (preview) {
                resolveLayout(placements, viewport, vanillaSidebar, vanilla, pinned) { it.rect }
            } else {
                arrangeWithReservations(placements, viewport, vanillaSidebar, vanilla)
            }
            val items = placements.map { LayoutItem(it.widget, it.bounds, it.rect, it.widget.shown) }
            lastLayout = LayoutResult(context, items, resolved)
            resolved
        }
        for (index in placements.indices) {
            val placement = placements[index]
            val rect = rects[index]
            if (rect != placement.rect) placements[index] = placement.copy(rect = rect)
        }
        return placements
    }

    private fun arrangeWithReservations(
        placements: List<Placement>, viewport: HudSize, vanillaSidebar: HudRect?, vanilla: List<HudRect>,
    ): List<HudRect> {
        if (reservedViewport != viewport) {
            reservedViewport = viewport
            reservedSidebar = null
            reservedRects.clear()
        }
        reservedSidebar = vanillaSidebar?.let { HudLayoutMath.reserve(reservedSidebar, it) }
        val reserved = placements.associate { placement ->
            val previous = reservedRects[placement.widget]?.takeIf { it.bounds == placement.bounds }
            placement.widget to ReservedPlacement(placement.bounds, HudLayoutMath.reserve(previous?.rect, placement.rect))
        }
        reservedRects.clear()
        reservedRects.putAll(reserved)
        return resolveLayout(placements, viewport, reservedSidebar, vanilla, pinned = null) { reserved.getValue(it.widget).rect }
    }

    private fun resolveLayout(
        placements: List<Placement>, viewport: HudSize, sidebar: HudRect?, vanilla: List<HudRect>,
        pinned: HudElementSetting?, reserved: (Placement) -> HudRect,
    ): List<HudRect> {
        val (fixed, flowing) = placements.filter { it.widget.layoutRole != HudLayoutRole.OVERLAY }.partition {
            it.widget.setting === pinned || it.bounds != it.widget.setting.defaultValue ||
                (it.widget.layoutRole == HudLayoutRole.SIDEBAR && it.widget.shown)
        }
        val obstacles = listOfNotNull(sidebar?.let { HudOccupant(it) }) + vanilla.map { HudOccupant(it, vanilla = true) } +
            fixed.map { HudOccupant(reserved(it), it.widget.islands) }
        val slots = flowing.map {
            val anchor = it.bounds.anchor
            HudLayoutSlot(reserved(it), HudPush.awayFrom(anchor), it.widget.islands, mayCoverVanilla = anchor == HudAnchor.BOTTOM_CENTER)
        }
        val arranged = HudLayoutMath.arrange(slots, obstacles, viewport, HudLayoutMath.WIDGET_GAP,
            priority = { index -> if (flowing[index].widget.shown) 0 else 1 },
            mayShiftColumns = { true },
        )
        val shifted = flowing.indices.associate { index ->
            val placement = flowing[index]
            val start = slots[index].rect
            val end = arranged[index]
            placement.widget to HudLayoutMath.clamp(placement.rect.copy(
                x = placement.rect.x + (end.x - start.x), y = placement.rect.y + (end.y - start.y),
            ), viewport)
        }
        return placements.map { shifted[it.widget] ?: it.rect }
    }

    internal data class Placement(
        val widget: HudWidget,
        val content: HudContent,
        val size: HudSize,
        val rect: HudRect,
        val scale: Float,
        val measurement: HudTextMeasurement?,
        val bounds: HudBounds = widget.setting.bounds,
    ) {
        fun layoutBounds(bounds: HudBounds, viewport: HudSize): HudBounds =
            shownBounds(if (content.customSize == null) bounds else bounds.copy(width = size.width, height = size.height), size, viewport)

        fun textColor(color: Int, dimmed: Boolean): Int =
            if (dimmed) ARGB.color(ARGB.alpha(color) * DIMMED_ALPHA / 255, color) else color

        fun draw(graphics: GuiGraphicsExtractor, font: Font, style: HudStyle, dimmed: Boolean = false) {
            content.drawCustom?.let { draw ->
                draw(graphics, rect, scale, dimmed)
                return
            }
            val pose = graphics.pose()
            pose.pushMatrix()
            try {
                pose.translate(rect.x, rect.y)
                pose.scale(scale, scale)
                if (ARGB.alpha(style.background) > 0 && !dimmed) {
                    graphics.roundedFill(0, 0, ceil(rect.width / scale).toInt(), ceil(rect.height / scale).toInt(), style.background)
                }
                for (span in checkNotNull(measurement).spans) {
                    graphics.text(font, span.text, span.x.roundToInt(), span.y.roundToInt(), textColor(span.color, dimmed), style.shadow)
                }
            } finally {
                pose.popMatrix()
            }
        }

        fun drawIcons(graphics: GuiGraphicsExtractor) {
            val icons = measurement?.icons.orEmpty()
            if (icons.isEmpty() || content.drawCustom != null) return
            val pose = graphics.pose()
            for (icon in icons) {
                pose.pushMatrix()
                try {
                    pose.translate(rect.x + icon.x * scale, rect.y + icon.y * scale)
                    pose.scale(scale * HudText.ICON_SIZE / ITEM_SIZE)
                    graphics.item(icon.stack, 0, 0)
                } finally {
                    pose.popMatrix()
                }
            }
        }
    }

    internal fun shownBounds(bounds: HudBounds, content: HudSize, viewport: HudSize): HudBounds =
        HudLayoutMath.scaled(bounds, content, viewport, GsmSettings.hudScale.value.toFloat())

    internal fun style(): HudStyle {
        val options = Minecraft.getInstance().options
        val hudFont = GsmSettings.hudFont
        return HudStyle(
            hudFont = hudFont,
            menuFont = GsmSettings.menuFont,
            font = hudFont.description,
            shadow = HudText.keepsShadow(GsmSettings.hudShadow.value, GsmSettings.hudOpacity.value),
            background = ARGB.color((GsmSettings.hudOpacity.value * 255).roundToInt(), 0),
            forceUnicode = options.forceUnicodeFont().get(),
            japaneseGlyphVariants = options.japaneseGlyphVariants().get(),
        )
    }

    internal fun placements(
        viewport: HudSize, preview: Boolean, style: HudStyle, enabledOnly: Boolean = false, worldFilter: HudWorld? = null,
        pinned: HudElementSetting? = null,
    ): MutableList<Placement> {
        val client = Minecraft.getInstance()
        val font = client.font
        val language = Language.getInstance()
        val window = client.window
        val context = ContentContext(
            GsmMod.features.configRevision, style, font, language, viewport, window.guiScale, window.width, window.height,
        )
        if (contentContext != context) {
            clearPreparedContent()
            contentContext = context
        }
        val island = GsmMod.skyBlock.island.takeIf { GsmMod.skyBlock.inSkyBlock }
        val widthOf: (Component) -> Float = if (style.usesVectorFont) {
            { SkijaHudText.measureVectorWidth(it, style.menuFont) }
        } else {
            { font.width(it).toFloat() }
        }
        return widgets.values.mapNotNullTo(ArrayList()) { widget ->
            if (preview && widget.setting !== pinned && !widget.matchesEditorFilters(enabledOnly, worldFilter)) return@mapNotNullTo null
            if (!preview && (!widget.shown || (widget.islands.isNotEmpty() && island !in widget.islands))) {
                preparedContent.remove(widget)
                return@mapNotNullTo null
            }
            val bounds = widget.setting.bounds
            val content = when {
                preview -> preparedPreviews.getOrPut(widget) {
                    widget.renderer.prepare(true)
                        ?: HudText.lines(widget.setting.previewLines.ifEmpty { listOf(widget.setting.name) })
                }
                widget.everyFrame -> widget.renderer.prepare(false)
                widget in preparedContent -> preparedContent[widget]
                else -> widget.renderer.prepare(false).also { preparedContent[widget] = it }
            } ?: return@mapNotNullTo null
            val measurement = if (content.drawCustom == null || content.customSize == null) {
                val rightAnchored = bounds.anchor == HudAnchor.TOP_RIGHT || bounds.anchor == HudAnchor.CENTER_RIGHT ||
                    bounds.anchor == HudAnchor.BOTTOM_RIGHT
                textMeasurements.getOrPut(widget, ::HudTextMeasurementCache)
                    .measure(content, style, font, language, alignRight = rightAnchored, widthOf = widthOf)
            } else null
            val size = content.customSize ?: checkNotNull(measurement).size
            val layoutBounds = shownBounds(
                if (content.customSize == null) bounds else bounds.copy(width = size.width, height = size.height), size, viewport,
            )
            Placement(widget, content, size, HudLayoutMath.resolve(layoutBounds, size, viewport), layoutBounds.scale, measurement, bounds)
        }
    }

    internal data class DrawBatches(val atlas: List<Placement>, val native: List<Placement>)

    internal fun partitionDrawBatches(
        placements: List<Placement>, selected: Placement? = null, useSkijaText: Boolean = true, vectorFont: Boolean = false,
    ): DrawBatches {
        val ordered = if (selected == null) placements else placements.filter { it !== selected } + selected
        if (!useSkijaText) return DrawBatches(emptyList(), ordered)
        val promoteSelected = !vectorFont && selected != null && selected.usesSkijaText(vectorFont) &&
            ordered.any { it !== selected && !it.usesSkijaText(vectorFont) && it.rect.intersects(selected.rect) }
        val (atlas, native) = ordered.partition { it.usesSkijaText(vectorFont) && !(promoteSelected && it === selected) }
        return DrawBatches(atlas, native)
    }

    internal fun drawPlacements(
        graphics: GuiGraphicsExtractor, placements: List<Placement>, font: Font, style: HudStyle,
        preview: Boolean = false, selected: Placement? = null,
    ) {
        val trial = (GsmSettings.skijaHudText.value || style.usesVectorFont) && SkijaNatives.isReady
        val batches = partitionDrawBatches(placements, selected, useSkijaText = trial, vectorFont = style.usesVectorFont)
        val isDimmed: (Placement) -> Boolean = { placement ->
            preview && if (selected != null) placement !== selected else !placement.widget.shown
        }
        if (trial) {
            SkijaHudText.render(graphics, font, style, batches.atlas, isDimmed)
        } else {
            SkijaHudText.clearLayer()
        }
        for (placement in batches.native) {
            placement.draw(graphics, font, style, dimmed = isDimmed(placement))
        }
        for (placement in placements) placement.drawIcons(graphics)
    }

    private fun Placement.usesSkijaText(vectorFont: Boolean): Boolean =
        content.drawCustom == null && (vectorFont || !widget.everyFrame)

    private fun render(event: HudRenderEvent) {
        val vanillaSidebar = vanillaSidebarThisFrame
        vanillaSidebarThisFrame = null
        val client = Minecraft.getInstance()
        val screen = client.gui.screen()
        if (widgets.isEmpty() || screen is GsmHudEditorScreen) return
        if (screen is AbstractContainerScreen<*> && StorageOverlay.hidesBackground(screen)) return
        val graphics = event.graphics
        val guiW = graphics.guiWidth()
        val guiH = graphics.guiHeight()
        if (guiW <= 0 || guiH <= 0) return
        val style = style()
        val viewport = HudSize(guiW.toFloat(), guiH.toFloat())
        val placements = arrange(placements(viewport, preview = false, style), viewport, client.window.guiScale, vanillaSidebar, vanillaZones(viewport))
        drawPlacements(graphics, placements, client.font, style)
    }
}
