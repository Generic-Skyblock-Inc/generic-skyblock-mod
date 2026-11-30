package dev.gsm.ui.popup

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.HudRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.features.general.GsmSettings
import dev.gsm.features.general.PopupAlerts
import dev.gsm.ui.skija.SkijaFonts
import dev.gsm.ui.skija.SkijaNatives
import dev.gsm.ui.skija.SkijaSurface
import dev.gsm.ui.skija.UiAnim
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiScale
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ClientFeedback
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.sounds.SoundEvent
import org.slf4j.LoggerFactory
import java.util.concurrent.TimeUnit
import kotlin.math.ceil
import kotlin.math.round
import kotlin.math.roundToInt

object PopupManager {
    private val logger = LoggerFactory.getLogger(PopupManager::class.java)
    private val state = PopupState()
    private val motion = PopupMotion()
    private val surfaces = mutableMapOf<Long, PopupSurface>()
    private var subscriptions = emptyList<AutoCloseable>()
    private var screenHookRegistered = false
    private var useSkija = true
    private var lastFrameNanos = 0L

    fun toast(
        title: String, subtitle: String = "", accentColor: Int = GsmSettings.accent.value,
        durationMs: Long = defaultDurationMs(), sound: SoundEvent? = null, tag: String? = null,
    ) = enqueue(PopupStyle.TOAST, title, subtitle, accentColor, durationMs, sound, tag)

    fun banner(
        title: String, subtitle: String = "", accentColor: Int = GsmSettings.accent.value,
        durationMs: Long = defaultDurationMs(), sound: SoundEvent? = null, tag: String? = null,
    ) = enqueue(PopupStyle.BANNER, title, subtitle, accentColor, durationMs, sound, tag)

    fun clear() {
        Minecraft.getInstance().execute {
            state.clear()
            motion.clear()
            closeSurfaces()
            lastFrameNanos = 0L
        }
    }

    internal fun register() {
        check(subscriptions.isEmpty())
        subscriptions = listOf(
            GsmMod.events.subscribe<HudRenderEvent> { event ->
                if (Minecraft.getInstance().gui.screen() == null) render(event.graphics)
            },
            GsmMod.events.subscribe<ClientTickEvent> { active(nowMs()) },
            GsmMod.events.subscribe<WorldChangeEvent>(priority = Int.MAX_VALUE) { clear() },
            GsmMod.events.subscribe<ServerDisconnectEvent>(priority = Int.MAX_VALUE) { clear() },
        )
        if (!screenHookRegistered) {
            screenHookRegistered = true
            ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
                ScreenEvents.afterExtract(screen).register { _, graphics, _, _, _ ->
                    if (subscriptions.isNotEmpty()) render(graphics, aboveScreen = true)
                }
            }
        }
    }

    internal fun close() {
        subscriptions.forEach(AutoCloseable::close)
        subscriptions = emptyList()
        state.clear()
        motion.clear()
        closeSurfaces()
        PopupLayout.closeResources()
        lastFrameNanos = 0L
        useSkija = true
    }

    private fun defaultDurationMs() = (PopupAlerts.durationSec.value * 1_000).toLong()

    private fun nowMs() = TimeUnit.NANOSECONDS.toMillis(System.nanoTime())

    private fun enqueue(
        style: PopupStyle, title: String, subtitle: String, accentColor: Int,
        durationMs: Long, sound: SoundEvent?, tag: String?,
    ) {
        require(durationMs > 0) { "Popup duration must be positive" }
        Minecraft.getInstance().execute {
            if (subscriptions.isEmpty() || !PopupAlerts.enabled || !isStyleEnabled(style)) return@execute
            val now = nowMs()
            state.setToastLimit(PopupAlerts.maxToasts.value.roundToInt(), now)
            state.enqueue(style, title, subtitle, accentColor, now, durationMs, tag) {
                val volume = PopupAlerts.soundVolume.value.toFloat()
                if (sound != null && PopupAlerts.soundEnabled.value && volume > 0f) {
                    ClientFeedback.playSound(sound, volume = volume)
                }
            }
        }
    }

    private fun isStyleEnabled(style: PopupStyle) = when (style) {
        PopupStyle.TOAST -> PopupAlerts.toastsEnabled.value
        PopupStyle.BANNER -> PopupAlerts.bannersEnabled.value
    }

    private fun active(now: Long): List<PopupEntry> {
        if (!PopupAlerts.enabled) {
            state.clear()
            motion.clear()
            closeSurfaces()
            lastFrameNanos = 0L
            return emptyList()
        }
        state.discardInactive(now, ::isStyleEnabled)
        state.setToastLimit(PopupAlerts.maxToasts.value.roundToInt(), now)
        val entries = state.active(now)
        closeSurfaces(entries.mapTo(mutableSetOf(), PopupEntry::id))
        motion.prune(entries.mapTo(mutableSetOf(), PopupEntry::slotKey))
        if (entries.isEmpty()) {
            motion.clear()
            lastFrameNanos = 0L
        }
        return entries
    }

    private fun render(graphics: GuiGraphicsExtractor, aboveScreen: Boolean = false) {
        val nowNanos = System.nanoTime()
        val now = TimeUnit.NANOSECONDS.toMillis(nowNanos)
        val active = active(now)
        if (active.isEmpty()) return

        val client = Minecraft.getInstance()
        val window = client.window
        val guiScale = window.guiScale
        if (window.width <= 0 || window.height <= 0 || guiScale <= 0) return

        val dt = UiAnim.seconds(lastFrameNanos, nowNanos).coerceAtMost(0.1f)
        lastFrameNanos = nowNanos

        val pixelsPerUnit = UiScale.forWindow(window.width, window.height) * PopupAlerts.scale.value.toFloat()
        val viewportW = window.width / pixelsPerUnit
        val viewportH = window.height / pixelsPerUnit
        val corner = ToastCorner.parse(PopupAlerts.toastCorner.value)
        val bannerYOffset = PopupAlerts.bannerYOffset.value.toFloat()

        if (useSkija && SkijaNatives.isReady) {
            try {
                SkijaFonts.select(GsmSettings.menuFont)
                UiTheme.accent = GsmSettings.accent.value
                val skijaMeasurer = PopupTextMeasurer { text, size, strong -> SkijaFonts.measureWidth(text, size, strong = strong) }
                val placements = PopupLayout.place(active, now, viewportW, viewportH, corner, bannerYOffset, skijaMeasurer, motion, dt)
                closeSurfaces(placements.mapTo(mutableSetOf()) { it.entry.id })
                if (placements.isEmpty()) return
                if (aboveScreen) graphics.nextStratum()
                val regions = placements.map { renderRegion(it, pixelsPerUnit) }
                for ((surface, leftPx, topPx) in regions) {
                    surface.blit(graphics, leftPx / guiScale, topPx / guiScale, guiScale)
                }
                return
            } catch (failure: RuntimeException) {
                disableSkija(failure)
            } catch (failure: LinkageError) {
                disableSkija(failure)
            }
        }

        val fallbackMeasurer = PopupTextMeasurer { text, size, _ -> client.font.width(text) * (size / 9f) }
        val placements = PopupLayout.place(active, now, viewportW, viewportH, corner, bannerYOffset, fallbackMeasurer, motion, dt)
        if (placements.isEmpty()) return
        if (aboveScreen) graphics.nextStratum()

        val guiFactor = pixelsPerUnit / guiScale
        val pose = graphics.pose()
        pose.pushMatrix()
        try {
            pose.scale(guiFactor, guiFactor)
            for (popup in placements) popup.drawFallback(graphics, client.font)
        } finally {
            pose.popMatrix()
        }
    }

    private data class RenderedRegion(val surface: SkijaSurface, val leftPx: Float, val topPx: Float)

    private class PopupSurface(val surface: SkijaSurface) {
        var signature: PopupRenderSignature? = null
    }

    private fun renderRegion(popup: PopupPlacement, pixelsPerUnit: Float): RenderedRegion {
        val box = popup.box
        val padLeftPx = ceil(PopupLayout.SHADOW_PAD_X * pixelsPerUnit).toInt()
        val padTopPx = ceil(PopupLayout.SHADOW_PAD_TOP * pixelsPerUnit).toInt()
        val padRightPx = padLeftPx
        val padBottomPx = ceil(PopupLayout.SHADOW_PAD_BOTTOM * pixelsPerUnit).toInt()
        val id = popup.entry.id
        val cached = surfaces.getOrPut(id) { PopupSurface(SkijaSurface("popup/$id")) }
        val signature = PopupRenderSignature(
            entryId = id,
            width = box.w,
            height = box.h,
            pixelsPerUnit = pixelsPerUnit,
            themeAccent = UiTheme.accent,
            fontIdentity = SkijaFonts.entry(popup.titleSize, mono = false, strong = true),
            alphaStep = popup.alphaStep,
            progressPixels = popup.progressPixels(pixelsPerUnit),
        )
        if (signature.needsRaster(cached.signature)) {
            val width = ceil(box.w * pixelsPerUnit).toInt() + padLeftPx + padRightPx
            val height = ceil(box.h * pixelsPerUnit).toInt() + padTopPx + padBottomPx
            cached.surface.update(width, height) { canvas ->
                canvas.translate(padLeftPx.toFloat(), padTopPx.toFloat())
                canvas.scale(pixelsPerUnit, pixelsPerUnit)
                popup.drawCard(UiDraw(canvas, 0f, 0f, pixelsPerUnit = pixelsPerUnit))
            }
            cached.signature = signature
        }
        val leftPx = round(box.x * pixelsPerUnit) - padLeftPx
        val topPx = round(box.y * pixelsPerUnit) - padTopPx
        return RenderedRegion(cached.surface, leftPx, topPx)
    }

    private fun closeSurfaces(keep: Set<Long> = emptySet()) {
        val iterator = surfaces.iterator()
        while (iterator.hasNext()) {
            val (id, popup) = iterator.next()
            if (id in keep) continue
            iterator.remove()
            popup.surface.close()
        }
    }

    private fun disableSkija(failure: Throwable) {
        useSkija = false
        try {
            closeSurfaces()
            PopupLayout.closeResources()
        } catch (cleanup: RuntimeException) {
            failure.addSuppressed(cleanup)
        } catch (cleanup: LinkageError) {
            failure.addSuppressed(cleanup)
        }
        logger.warn("Could not render GSM popups with Skija. Using Minecraft's HUD renderer.", failure)
    }
}
