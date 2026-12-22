package dev.gsm.ui.popup

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.HudRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.features.settings.PopupAlerts
import dev.gsm.ui.skija.UiAnim
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ClientFeedback
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.sounds.SoundEvent
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

object PopupManager {
    private val state = PopupState()
    private val motion = PopupMotion()
    private var subscriptions = emptyList<AutoCloseable>()
    private var screenHookRegistered = false
    private var lastFrameNanos = 0L
    private const val DEFAULT_PITCH = 1.2f

    fun toast(
        title: String, subtitle: String = "", accentColor: Int = UiTheme.text,
        durationMs: Long = defaultDurationMs(), sound: SoundEvent? = null, tag: String? = null,
    ) = enqueue(PopupStyle.TOAST, title, subtitle, accentColor, durationMs, sound, DEFAULT_PITCH, tag, urgent = false)

    fun banner(
        title: String, subtitle: String = "", accentColor: Int = UiTheme.text,
        durationMs: Long = defaultDurationMs(), sound: SoundEvent? = null, tag: String? = null,
        urgent: Boolean = false, pitch: Float = DEFAULT_PITCH,
    ) = enqueue(PopupStyle.BANNER, title, subtitle, accentColor, durationMs, sound, pitch, tag, urgent)

    fun clear() {
        Minecraft.getInstance().execute {
            state.clear()
            motion.clear()
            SkijaPopups.retain(emptySet())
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
        SkijaPopups.close()
        lastFrameNanos = 0L
    }

    private fun defaultDurationMs() = (PopupAlerts.durationSec.value * 1_000).toLong()

    private fun nowMs() = TimeUnit.NANOSECONDS.toMillis(System.nanoTime())

    private fun enqueue(
        style: PopupStyle, title: String, subtitle: String, accentColor: Int,
        durationMs: Long, sound: SoundEvent?, pitch: Float, tag: String?, urgent: Boolean,
    ) {
        require(durationMs > 0) { "Popup duration must be positive" }
        Minecraft.getInstance().execute {
            if (subscriptions.isEmpty() || !PopupAlerts.enabled || !isStyleEnabled(style)) return@execute
            val now = nowMs()
            state.setToastLimit(PopupAlerts.maxToasts.value.roundToInt(), now)
            state.enqueue(style, title, subtitle, accentColor, now, durationMs, tag, urgent) {
                val volume = PopupAlerts.soundVolume.value.toFloat()
                if (sound != null && PopupAlerts.soundEnabled.value && volume > 0f) {
                    ClientFeedback.playSound(sound, volume, pitch)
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
            SkijaPopups.retain(emptySet())
            lastFrameNanos = 0L
            return emptyList()
        }
        state.discardInactive(now, ::isStyleEnabled)
        state.setToastLimit(PopupAlerts.maxToasts.value.roundToInt(), now)
        val entries = state.active(now)
        SkijaPopups.retain(entries.mapTo(mutableSetOf(), PopupEntry::id))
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
        if (window.width <= 0 || window.height <= 0 || window.guiScale <= 0) return

        val dt = UiAnim.seconds(lastFrameNanos, nowNanos).coerceAtMost(0.1f)
        lastFrameNanos = nowNanos

        val guiPerUnit = PopupHud.tooltipGuiPerUnit()
        val toastBounds = PopupHud.shownBounds(PopupAlerts.toastPosition.bounds, PopupLayout.TOAST_SLOT, window, guiPerUnit)
        val bannerBounds = PopupHud.shownBounds(PopupAlerts.bannerPosition.bounds, PopupLayout.BANNER_SLOT, window, guiPerUnit)
        val bannerAnchor = PopupHud.anchor(bannerBounds, PopupLayout.BANNER_SLOT, window, guiPerUnit)
        val toastAnchor = PopupHud.anchor(toastBounds, PopupLayout.TOAST_SLOT, window, guiPerUnit)
        val bannerToToast = bannerBounds.scale / toastBounds.scale
        val bannerGuiPerUnit = guiPerUnit * bannerBounds.scale
        val toastGuiPerUnit = guiPerUnit * toastBounds.scale

        if (SkijaPopups.available) {
            try {
                SkijaPopups.selectFont()
                val placements = PopupLayout.place(active, now, bannerAnchor, toastAnchor, SkijaPopups.typography, motion, dt, bannerToToast)
                if (placements.banners.isEmpty() && placements.toasts.isEmpty()) return
                if (aboveScreen) graphics.nextStratum()
                SkijaPopups.draw(graphics, placements.banners, bannerGuiPerUnit)
                SkijaPopups.draw(graphics, placements.toasts, toastGuiPerUnit)
                return
            } catch (failure: RuntimeException) {
                SkijaPopups.disable(failure)
            } catch (failure: LinkageError) {
                SkijaPopups.disable(failure)
            }
        }

        val placements = PopupLayout.place(active, now, bannerAnchor, toastAnchor, TooltipTypography.of(client.font), motion, dt, bannerToToast)
        if (placements.banners.isEmpty() && placements.toasts.isEmpty()) return
        if (aboveScreen) graphics.nextStratum()
        TooltipPopups.draw(graphics, placements.banners, bannerGuiPerUnit, client.font)
        TooltipPopups.draw(graphics, placements.toasts, toastGuiPerUnit, client.font)
    }

    internal fun drawPreview(style: PopupStyle, graphics: GuiGraphicsExtractor, rect: UiRect, alpha: Float) {
        if (rect.w <= 0f) return
        val guiPerUnit = rect.w / PopupLayout.slot(style).width
        val x = rect.x / guiPerUnit
        val y = rect.y / guiPerUnit
        if (SkijaPopups.available) {
            try {
                SkijaPopups.selectFont()
                SkijaPopups.drawPreview(graphics, PopupLayout.preview(style, x, y, alpha, SkijaPopups.typography), guiPerUnit)
                return
            } catch (failure: RuntimeException) {
                SkijaPopups.disable(failure)
            } catch (failure: LinkageError) {
                SkijaPopups.disable(failure)
            }
        }
        val font = Minecraft.getInstance().font
        TooltipPopups.draw(graphics, listOf(PopupLayout.preview(style, x, y, alpha, TooltipTypography.of(font))), guiPerUnit, font)
    }
}
