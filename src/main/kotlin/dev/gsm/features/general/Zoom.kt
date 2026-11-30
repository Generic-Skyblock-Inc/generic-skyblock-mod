package dev.gsm.features.general

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import net.minecraft.client.Minecraft
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

internal object Zoom : Feature("zoom", "zoom", "hold a key to zoom in", Category.GENERAL) {
    private val key = keybind("key", "zoom key", "key.keyboard.c")
    private val strength = slider("strength", "zoom amount", ZoomLogic.DEFAULT_ZOOM, ZoomLogic.MIN_ZOOM..ZoomLogic.MAX_ZOOM)
    private val scrollAdjust = toggle("scroll_adjust", "scroll to adjust", true)
    private val smooth = toggle("smooth", "smooth zoom", true)
    private val cinematic = toggle("cinematic_camera", "cinematic camera while zoomed", true)
    private val zoom = ZoomLogic()
    private var lastFrameNanos = 0L
    private var forcedSmoothCamera = false

    override fun onDisable() {
        zoom.reset()
        lastFrameNanos = 0L
        restoreCamera()
    }

    @JvmStatic
    fun modifyFov(fov: Float): Float {
        if (!enabled) return fov
        val now = System.nanoTime()
        val elapsedSeconds = if (lastFrameNanos == 0L) 0.0 else (now - lastFrameNanos) / NANOS_PER_SECOND
        lastFrameNanos = now
        val held = keyHeld()
        zoom.update(held, strength.value, elapsedSeconds.coerceIn(0.0, MAX_FRAME_SECONDS), smooth.value)
        updateCamera(held)
        return (fov / zoom.current).toFloat()
    }

    @JvmStatic
    fun consumeScroll(vertical: Double): Boolean {
        if (!enabled || !scrollAdjust.value || vertical == 0.0 || !keyHeld()) return false
        zoom.scroll(zoomIn = vertical > 0)
        return true
    }

    private fun updateCamera(held: Boolean) {
        val options = Minecraft.getInstance().options
        if (held && cinematic.value && !options.smoothCamera) {
            options.smoothCamera = true
            forcedSmoothCamera = true
        } else if (!held && forcedSmoothCamera) {
            restoreCamera()
        }
    }

    private fun restoreCamera() {
        if (!forcedSmoothCamera) return
        forcedSmoothCamera = false
        Minecraft.getInstance().options.smoothCamera = false
    }

    private fun keyHeld(): Boolean {
        if (Minecraft.getInstance().gui.screen() != null) return false
        val binding = key.value
        if (binding.isEmpty()) return false
        val input = InputConstants.getKey(binding)
        return input.type != InputConstants.Type.MOUSE && isKeyDown(input.value)
    }

    private fun isKeyDown(code: Int): Boolean =
        //? if >=26.3 {
        /*InputConstants.isKeyDown(code)
        *///?} else {
        InputConstants.isKeyDown(Minecraft.getInstance().window, code)
        //?}

    private const val NANOS_PER_SECOND = 1_000_000_000.0
    private const val MAX_FRAME_SECONDS = 0.25
}

internal class ZoomLogic {
    var current = 1.0
        private set
    private var held = false
    private var target = 1.0

    fun update(keyHeld: Boolean, startZoom: Double, elapsedSeconds: Double, smooth: Boolean) {
        if (keyHeld && !held) target = startZoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        held = keyHeld
        val goal = if (keyHeld) target else 1.0
        current = if (smooth) approach(current, goal, elapsedSeconds) else goal
    }

    fun scroll(zoomIn: Boolean) {
        if (!held) return
        target = (if (zoomIn) target * SCROLL_STEP else target / SCROLL_STEP).coerceIn(MIN_ZOOM, MAX_ZOOM)
    }

    fun reset() {
        current = 1.0
        held = false
        target = 1.0
    }

    private fun approach(from: Double, to: Double, elapsedSeconds: Double): Double {
        val blend = 1 - exp(-SPEED * elapsedSeconds)
        val next = exp(ln(from) + (ln(to) - ln(from)) * blend)
        return if (abs(ln(next) - ln(to)) < SNAP) to else next
    }

    companion object {
        const val MIN_ZOOM = 1.0
        const val MAX_ZOOM = 50.0
        const val DEFAULT_ZOOM = 4.0
        const val SCROLL_STEP = 1.25
        private const val SPEED = 14.0
        private const val SNAP = 0.002
    }
}
