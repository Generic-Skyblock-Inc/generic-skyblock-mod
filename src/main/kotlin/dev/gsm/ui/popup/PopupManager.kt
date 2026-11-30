package dev.gsm.ui.popup

import dev.gsm.GsmMod
import dev.gsm.core.event.HudRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.features.general.PopupAlerts
import dev.gsm.ui.screen.GsmClickGuiScreen
import dev.gsm.ui.screen.GsmConfigScreen
import dev.gsm.ui.skija.SkijaFonts
import dev.gsm.ui.skija.SkijaNatives
import dev.gsm.ui.skija.SkijaSurface
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil.scaleAlpha
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.sounds.SoundEvent
import org.slf4j.LoggerFactory
import java.util.concurrent.TimeUnit
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

internal data class PopupRenderSignature(
    val entryId: Long,
    val box: UiRect,
    val pixelsPerUnit: Float,
    val themeAccent: Int,
    val fontIdentity: Any,
    val alpha: Float,
    val slideOffset: Float,
) {
    fun needsRaster(previous: PopupRenderSignature?): Boolean =
        alpha != 1f || slideOffset != 0f || fontIdentity !== previous?.fontIdentity || this != previous
}

object PopupManager {
    private const val MARGIN = 8f
    private const val BOTTOM_MARGIN = 32f
    private const val GAP = 5f
    private const val TEXT_INSET = 12f
    private const val TOAST_SLIDE = 18f
    private const val BANNER_SLIDE = 8f
    private const val SURFACE_PADDING = 2

    private val logger = LoggerFactory.getLogger(PopupManager::class.java)
    private val state = PopupState()
    private val surfaces = mutableListOf<PopupSurface>()
    private var subscriptions = emptyList<AutoCloseable>()
    private var useSkija = true

    fun toast(
        title: String, subtitle: String = "", accentColor: Int = UiTheme.accent,
        durationMs: Long = defaultDurationMs(), sound: SoundEvent? = null, tag: String? = null,
    ) = enqueue(PopupStyle.TOAST, title, subtitle, accentColor, durationMs, sound, tag)

    fun banner(
        title: String, subtitle: String = "", accentColor: Int = UiTheme.accent,
        durationMs: Long = defaultDurationMs(), sound: SoundEvent? = null, tag: String? = null,
    ) = enqueue(PopupStyle.BANNER, title, subtitle, accentColor, durationMs, sound, tag)

    fun clear() {
        Minecraft.getInstance().execute(state::clear)
    }

    internal fun register() {
        check(subscriptions.isEmpty())
        subscriptions = listOf(
            GsmMod.events.subscribe<HudRenderEvent> { event ->
                if (!isPreviewScreen(Minecraft.getInstance().gui.screen())) render(event.graphics)
            },
            GsmMod.events.subscribe<WorldChangeEvent>(priority = Int.MAX_VALUE) { clear() },
            GsmMod.events.subscribe<ServerDisconnectEvent>(priority = Int.MAX_VALUE) { clear() },
        )
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (isPreviewScreen(screen)) {
                ScreenEvents.afterExtract(screen).register { _, graphics, _, _, _ -> render(graphics, aboveScreen = true) }
            }
        }
    }

    internal fun close() {
        subscriptions.forEach(AutoCloseable::close)
        subscriptions = emptyList()
        state.clear()
        closeSurfaces()
    }

    private fun isPreviewScreen(screen: Screen?) = screen is GsmConfigScreen || screen is GsmClickGuiScreen

    private fun defaultDurationMs() = (PopupAlerts.durationSec.value * 1_000).toLong()

    private fun nowMs() = TimeUnit.NANOSECONDS.toMillis(System.nanoTime())

    private fun enqueue(
        style: PopupStyle, title: String, subtitle: String, accentColor: Int,
        durationMs: Long, sound: SoundEvent?, tag: String?,
    ) {
        require(durationMs > 0) { "Popup duration must be positive" }
        Minecraft.getInstance().execute {
            if (!PopupAlerts.enabled || !isStyleEnabled(style)) return@execute
            val now = nowMs()
            state.setToastLimit(PopupAlerts.maxToasts.value.roundToInt(), now)
            state.enqueue(style, title, subtitle, accentColor, now, durationMs, tag)
            val volume = PopupAlerts.soundVolume.value.toFloat()
            if (sound != null && PopupAlerts.soundEnabled.value && volume > 0f) {
                ClientFeedback.playSound(sound, volume = volume)
            }
        }
    }

    private fun isStyleEnabled(style: PopupStyle) = when (style) {
        PopupStyle.TOAST -> PopupAlerts.toastsEnabled.value
        PopupStyle.BANNER -> PopupAlerts.bannersEnabled.value
    }

    private fun render(graphics: GuiGraphicsExtractor, aboveScreen: Boolean = false) {
        if (!PopupAlerts.enabled) return
        val now = nowMs()
        state.setToastLimit(PopupAlerts.maxToasts.value.roundToInt(), now)
        val active = state.active(now)
        if (active.isEmpty()) return

        val scale = PopupAlerts.scale.value.toFloat()
        val placements = place(active, now, graphics.guiWidth() / scale, graphics.guiHeight() / scale, scale)
        if (placements.isEmpty()) return
        if (aboveScreen) graphics.nextStratum()

        val client = Minecraft.getInstance()
        if (useSkija && SkijaNatives.isReady) {
            try {
                val window = client.window
                val guiScale = window.guiScale
                if (window.width <= 0 || window.height <= 0 || guiScale <= 0) return
                val pixelsPerUnit = guiScale * scale
                val regions = placements.mapIndexed { index, popup -> renderRegion(index, popup, pixelsPerUnit) }
                for ((surface, left, top) in regions) {
                    surface.blit(graphics, left.toFloat() / guiScale, top.toFloat() / guiScale, guiScale)
                }
                return
            } catch (failure: RuntimeException) {
                disableSkija(failure)
            } catch (failure: LinkageError) {
                disableSkija(failure)
            }
        }
        val pose = graphics.pose()
        pose.pushMatrix()
        try {
            pose.scale(scale, scale)
            for (popup in placements) popup.drawFallback(graphics, client.font)
        } finally {
            pose.popMatrix()
        }
    }

    private data class RenderedRegion(val surface: SkijaSurface, val left: Int, val top: Int)

    private class PopupSurface(val surface: SkijaSurface) {
        var signature: PopupRenderSignature? = null
    }

    private fun renderRegion(index: Int, popup: Placement, pixelsPerUnit: Float): RenderedRegion {
        val box = popup.box
        val left = floor(box.x * pixelsPerUnit).toInt() - SURFACE_PADDING
        val top = floor(box.y * pixelsPerUnit).toInt() - SURFACE_PADDING
        val cached = surfaces.getOrNull(index) ?: PopupSurface(SkijaSurface("popup/$index")).also(surfaces::add)
        val signature = PopupRenderSignature(
            popup.entry.id, box, pixelsPerUnit, UiTheme.accent,
            SkijaFonts.entry(popup.titleSize, mono = false, strong = true), popup.alpha, popup.slideOffset,
        )
        if (signature.needsRaster(cached.signature)) {
            val width = ceil(box.w * pixelsPerUnit).toInt() + 2 * SURFACE_PADDING + 1
            val height = ceil(box.h * pixelsPerUnit).toInt() + 2 * SURFACE_PADDING + 1
            cached.surface.update(width, height) { canvas ->
                canvas.translate(-left.toFloat(), -top.toFloat())
                canvas.scale(pixelsPerUnit, pixelsPerUnit)
                popup.draw(UiDraw(canvas, 0f, 0f, pixelsPerUnit = pixelsPerUnit))
            }
            cached.signature = signature
        }
        return RenderedRegion(cached.surface, left, top)
    }

    private fun closeSurfaces() {
        surfaces.forEach { it.surface.close() }
        surfaces.clear()
    }

    private fun disableSkija(failure: Throwable) {
        useSkija = false
        try {
            closeSurfaces()
        } catch (cleanup: RuntimeException) {
            failure.addSuppressed(cleanup)
        } catch (cleanup: LinkageError) {
            failure.addSuppressed(cleanup)
        }
        logger.warn("Could not render GSM popups with Skija. Using Minecraft's HUD renderer.", failure)
    }

    private fun place(active: List<PopupEntry>, now: Long, width: Float, height: Float, scale: Float): List<Placement> {
        val availableWidth = width - 2 * MARGIN
        if (availableWidth <= 2 * TEXT_INSET) return emptyList()
        val newestFirst = active.asReversed().filter { isStyleEnabled(it.style) }
        val (banners, toasts) = newestFirst.partition { it.style == PopupStyle.BANNER }
        val bannerWidth = minOf(256f, availableWidth)
        val bannerX = (width - bannerWidth) / 2
        val bannerHeight = banners.sumOf { (cardHeight(it) + GAP).toDouble() }.toFloat()
        val bannerTop = (PopupAlerts.bannerYOffset.value.toFloat() / scale)
            .coerceAtMost((height - bannerHeight - MARGIN).coerceAtLeast(0f))
        val corner = ToastCorner.valueOf(PopupAlerts.toastCorner.value)
        val right = corner == ToastCorner.TOP_RIGHT || corner == ToastCorner.BOTTOM_RIGHT
        val bottom = corner == ToastCorner.BOTTOM_LEFT || corner == ToastCorner.BOTTOM_RIGHT
        val toastWidth = minOf(176f, availableWidth)
        val toastX = if (right) width - MARGIN - toastWidth else MARGIN

        return buildList {
            var bannerY = bannerTop
            for (entry in banners) {
                val cardHeight = cardHeight(entry)
                if (bannerY + cardHeight > height) break
                val alpha = entry.alpha(now)
                val slideOffset = 1f - alpha
                val y = bannerY - BANNER_SLIDE * slideOffset
                add(Placement(entry, UiRect(bannerX, y, bannerWidth, cardHeight), alpha, slideOffset))
                bannerY += cardHeight + GAP
            }
            val overlapsBanner = isNotEmpty() && toastX < bannerX + bannerWidth && toastX + toastWidth > bannerX
            val toastBottom = height - (if (bottom) BOTTOM_MARGIN else MARGIN)
            var nextEdge = if (bottom) toastBottom else MARGIN
            for (entry in toasts) {
                val cardHeight = cardHeight(entry)
                var y = if (bottom) nextEdge - cardHeight else nextEdge
                if (overlapsBanner && y < bannerY && y + cardHeight > bannerTop - BANNER_SLIDE) {
                    y = if (bottom) bannerTop - BANNER_SLIDE - GAP - cardHeight else bannerY
                }
                if (y < MARGIN || y + cardHeight > toastBottom) break
                val alpha = entry.alpha(now)
                val slideOffset = 1f - alpha
                val x = toastX + (if (right) TOAST_SLIDE else -TOAST_SLIDE) * slideOffset
                add(Placement(entry, UiRect(x, y, toastWidth, cardHeight), alpha, slideOffset))
                nextEdge = if (bottom) y - GAP else y + cardHeight + GAP
            }
        }
    }

    private fun cardHeight(entry: PopupEntry): Float {
        val titleHeight = if (entry.style == PopupStyle.BANNER) 30f else 25f
        return if (entry.subtitle.isBlank()) titleHeight else titleHeight + 12f
    }

    private class Placement(val entry: PopupEntry, val box: UiRect, val alpha: Float, val slideOffset: Float) {
        val titleSize = if (entry.style == PopupStyle.BANNER) UiTheme.modalTitleSize else UiTheme.bodySize
        private val hasSubtitle = entry.subtitle.isNotBlank()
        private val titleY = box.cy - if (hasSubtitle) 7f else 0f
        private val subtitleY = box.cy + 7f
        private val textX = box.x + TEXT_INSET
        private val textWidth = box.w - 2 * TEXT_INSET
        private val accent = UiRect(box.x + 4f, box.y + 5f, 2f, box.h - 10f)

        fun draw(draw: UiDraw) {
            draw.fill(box, scaleAlpha(UiTheme.popup, alpha), UiTheme.controlRadius)
            draw.border(box, scaleAlpha(UiTheme.outline, alpha))
            draw.fill(accent, scaleAlpha(entry.accentColor, alpha), 1f)
            draw.text(entry.title, textX, titleY, scaleAlpha(UiTheme.text, alpha), titleSize, maxWidth = textWidth, strong = true)
            if (hasSubtitle) {
                draw.text(entry.subtitle, textX, subtitleY, scaleAlpha(UiTheme.secondary, alpha), UiTheme.smallSize, maxWidth = textWidth)
            }
        }

        fun drawFallback(graphics: GuiGraphicsExtractor, font: Font) {
            graphics.fill(box.x.roundToInt(), box.y.roundToInt(), ceil(box.right).toInt(), ceil(box.bottom).toInt(), scaleAlpha(UiTheme.popup, alpha))
            graphics.fill(accent.x.roundToInt(), accent.y.roundToInt(), ceil(accent.right).toInt(), ceil(accent.bottom).toInt(), scaleAlpha(entry.accentColor, alpha))
            fun text(value: String, cy: Float, color: Int) {
                val shown = font.plainSubstrByWidth(value, textWidth.toInt())
                graphics.text(font, shown, textX.roundToInt(), (cy - font.lineHeight / 2f).roundToInt(), scaleAlpha(color, alpha), false)
            }
            text(entry.title, titleY, UiTheme.text)
            if (hasSubtitle) text(entry.subtitle, subtitleY, UiTheme.secondary)
        }
    }
}
