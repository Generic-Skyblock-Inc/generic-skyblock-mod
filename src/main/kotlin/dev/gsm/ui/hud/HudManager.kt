package dev.gsm.ui.hud

import dev.gsm.GsmMod
import dev.gsm.core.config.HudElementSetting
import dev.gsm.core.event.HudRenderEvent
import dev.gsm.core.feature.Feature
import dev.gsm.features.general.GsmSettings
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.locale.Language
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.FontDescription
import net.minecraft.resources.Identifier
import net.minecraft.util.ARGB
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

enum class HudFont(val label: String, internal val description: FontDescription) {
    MINECRAFT("Minecraft", FontDescription.DEFAULT),
    UNICODE("Unicode", FontDescription.Resource(Identifier.withDefaultNamespace("uniform"))),
}

internal data class HudStyle(val font: FontDescription, val shadow: Boolean, val background: Int) {
    fun component(text: String): Component = Component.literal(text).withStyle { it.withFont(font) }
}

internal data class MeasuredHudSpan(val text: Component, val x: Int, val y: Int, val color: Int)

internal data class HudTextMeasurement(val size: HudSize, val spans: List<MeasuredHudSpan>)

internal class HudTextMeasurementCache {
    internal class Entry(
        val content: HudContent, val style: HudStyle, val fontIdentity: Any, val language: Language,
        val measurement: HudTextMeasurement,
    )

    private var last: Entry? = null

    inline fun measure(
        content: HudContent, style: HudStyle, fontIdentity: Any, language: Language, widthOf: (Component) -> Int,
    ): HudTextMeasurement {
        val cached = last
        if (cached != null && cached.fontIdentity === fontIdentity && cached.language === language &&
            cached.style == style && cached.content == content
        ) return cached.measurement

        var widestLine = 0
        val spans = buildList {
            content.lines.forEachIndexed { index, line ->
                var x = HudText.PADDING
                val y = HudText.PADDING + index * HudText.LINE_HEIGHT
                for (span in line.spans) {
                    val text = style.component(span.text)
                    add(MeasuredHudSpan(text, x, y, span.color))
                    x += widthOf(text)
                }
                widestLine = maxOf(widestLine, x - HudText.PADDING)
            }
        }
        val height = (content.lines.size * HudText.LINE_HEIGHT - 1).coerceAtLeast(0)
        val size = content.customSize ?: HudSize(widestLine + HudText.PADDING * 2f, height + HudText.PADDING * 2f)
        return HudTextMeasurement(size, spans).also { last = Entry(content, style, fontIdentity, language, it) }
    }
}

object HudManager {
    private const val DIMMED_ALPHA = 0x70
    private val widgets = linkedMapOf<String, HudWidget>()
    private val textMeasurements = mutableMapOf<HudWidget, HudTextMeasurementCache>()
    internal val registeredWidgets: Collection<HudWidget> get() = widgets.values.toList()
    private var subscription: AutoCloseable? = null
    private var vanillaSidebarThisFrame: HudRect? = null
    private var reservedSidebar: HudRect? = null
    private val reservedRects = mutableMapOf<HudWidget, HudRect>()

    fun registerTextHud(feature: Feature, setting: HudElementSetting, linesProvider: () -> List<String>): HudWidget =
        registerTextHud(feature, setting, title = null, linesProvider = linesProvider)

    fun registerTextHud(
        feature: Feature,
        setting: HudElementSetting,
        title: String?,
        linesProvider: () -> List<String>,
    ): HudWidget =
        registerCustomHud(feature, setting) { preview ->
            val lines = when {
                !preview -> linesProvider()
                title == null -> setting.previewLines.ifEmpty { listOf(setting.name) }
                else -> setting.previewLines
            }
            if (!preview && lines.isEmpty()) null else HudText.lines(lines, title)
        }

    fun registerCustomHud(feature: Feature, setting: HudElementSetting, renderer: HudRenderer): HudWidget =
        add(HudWidget(feature, setting, HudLayoutRole.WIDGET, renderer))

    fun registerSidebarHud(feature: Feature, setting: HudElementSetting, renderer: HudRenderer): HudWidget =
        add(HudWidget(feature, setting, HudLayoutRole.SIDEBAR, renderer))

    private fun add(widget: HudWidget): HudWidget {
        val feature = widget.feature
        val setting = widget.setting
        require(setting in feature.settings) { "HUD setting ${setting.id} does not belong to ${feature.id}" }
        require(widgets.putIfAbsent(widget.id, widget) == null) { "HUD already registered for ${widget.id}" }
        return widget
    }

    internal fun register() {
        check(subscription == null)
        subscription = GsmMod.events.subscribe<HudRenderEvent>(handler = ::render)
    }

    internal fun close() {
        subscription?.close()
        subscription = null
        textMeasurements.clear()
        reservedRects.clear()
        reservedSidebar = null
        vanillaSidebarThisFrame = null
    }

    @JvmStatic
    fun recordVanillaSidebarFill(x0: Int, y0: Int, x1: Int, y1: Int) {
        val fill = HudRect(minOf(x0, x1).toFloat(), minOf(y0, y1).toFloat(), abs(x1 - x0).toFloat(), abs(y1 - y0).toFloat())
        vanillaSidebarThisFrame = vanillaSidebarThisFrame?.union(fill) ?: fill
    }

    internal fun arrange(placements: List<Placement>, viewport: HudSize, vanillaSidebar: HudRect?): List<Placement> {
        reservedSidebar = vanillaSidebar?.let { HudLayoutMath.reserve(reservedSidebar, it) }
        val reserved = placements.associate { it.widget to HudLayoutMath.reserve(reservedRects[it.widget], it.rect) }
        reservedRects.clear()
        reservedRects.putAll(reserved)
        val (sidebars, flowing) = placements.partition { it.widget.layoutRole == HudLayoutRole.SIDEBAR }
        val obstacles = listOfNotNull(reservedSidebar) + sidebars.map { reserved.getValue(it.widget) }
        val slots = flowing.map { HudLayoutSlot(reserved.getValue(it.widget), HudPush.awayFrom(it.widget.setting.bounds.anchor)) }
        val shifts = flowing.zip(HudLayoutMath.arrange(slots, obstacles, viewport)).associate { (placement, arranged) ->
            placement.widget to arranged.y - reserved.getValue(placement.widget).y
        }
        return placements.map { placement ->
            val shift = shifts[placement.widget] ?: 0f
            if (shift == 0f) placement else placement.copy(rect = placement.rect.copy(y = placement.rect.y + shift))
        }
    }

    internal data class Placement(
        val widget: HudWidget,
        val content: HudContent,
        val size: HudSize,
        val rect: HudRect,
        val scale: Float,
        private val measurement: HudTextMeasurement?,
    ) {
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
                    graphics.fill(0, 0, ceil(size.width).toInt(), ceil(size.height).toInt(), style.background)
                }
                for (span in checkNotNull(measurement).spans) {
                    val color = if (dimmed) ARGB.color(DIMMED_ALPHA, span.color) else span.color
                    graphics.text(font, span.text, span.x, span.y, color, style.shadow)
                }
            } finally {
                pose.popMatrix()
            }
        }
    }

    internal fun style() = HudStyle(
        font = GsmSettings.hudFont.description,
        shadow = GsmSettings.hudShadow.value,
        background = ARGB.color((GsmSettings.hudOpacity.value * 255).roundToInt(), 0),
    )

    internal fun placements(viewport: HudSize, preview: Boolean, style: HudStyle): List<Placement> {
        val font = Minecraft.getInstance().font
        val language = Language.getInstance()
        val island = GsmMod.skyBlock.island.takeIf { GsmMod.skyBlock.inSkyBlock }
        return widgets.values.mapNotNull { widget ->
            val feature = widget.feature
            if (!preview && (!feature.enabled || (feature.islands.isNotEmpty() && island !in feature.islands))) {
                return@mapNotNull null
            }
            val bounds = widget.setting.bounds
            val content = widget.renderer.prepare(preview) ?: run {
                if (!preview) return@mapNotNull null
                HudText.lines(widget.setting.previewLines.ifEmpty { listOf(widget.setting.name) })
            }
            val measurement = if (content.drawCustom == null || content.customSize == null) {
                textMeasurements.getOrPut(widget, ::HudTextMeasurementCache).measure(content, style, font, language, font::width)
            } else null
            val size = content.customSize ?: checkNotNull(measurement).size
            val layoutBounds = if (content.customSize == null) bounds else bounds.copy(width = size.width, height = size.height)
            Placement(widget, content, size, HudLayoutMath.resolve(layoutBounds, size, viewport), bounds.scale, measurement)
        }
    }

    private fun render(event: HudRenderEvent) {
        val vanillaSidebar = vanillaSidebarThisFrame
        vanillaSidebarThisFrame = null
        val client = Minecraft.getInstance()
        if (widgets.isEmpty() || client.gui.screen() is GsmHudEditorScreen) return
        val graphics = event.graphics
        val guiW = graphics.guiWidth()
        val guiH = graphics.guiHeight()
        if (guiW <= 0 || guiH <= 0) return
        val style = style()
        val viewport = HudSize(guiW.toFloat(), guiH.toFloat())
        for (placement in arrange(placements(viewport, preview = false, style), viewport, vanillaSidebar)) {
            placement.draw(graphics, client.font, style)
        }
    }
}
