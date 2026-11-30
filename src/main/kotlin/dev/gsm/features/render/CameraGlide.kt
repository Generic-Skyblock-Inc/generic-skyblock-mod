package dev.gsm.features.render

import kotlin.math.sqrt

internal class CameraGlide {
    private var offsetX = 0.0
    private var offsetY = 0.0
    private var offsetZ = 0.0
    private var startedAt = 0L
    private var durationMs = 0L

    val active: Boolean get() = durationMs > 0

    fun start(dx: Double, dy: Double, dz: Double, now: Long, durationMs: Long, maxDistance: Double): Boolean {
        val distance = sqrt(dx * dx + dy * dy + dz * dz)
        if (durationMs <= 0 || !distance.isFinite() || distance < MIN_DISTANCE || distance > maxDistance) {
            stop()
            return false
        }
        offsetX = dx
        offsetY = dy
        offsetZ = dz
        startedAt = now
        this.durationMs = durationMs
        return true
    }

    fun remaining(now: Long): Double {
        if (durationMs <= 0) return 0.0
        val progress = (now - startedAt).toDouble() / durationMs
        if (progress >= 1.0 || progress < 0.0) {
            stop()
            return 0.0
        }
        val left = 1.0 - progress
        return left * left
    }

    fun offsetX(remaining: Double) = offsetX * remaining
    fun offsetY(remaining: Double) = offsetY * remaining
    fun offsetZ(remaining: Double) = offsetZ * remaining

    fun stop() {
        durationMs = 0
        offsetX = 0.0
        offsetY = 0.0
        offsetZ = 0.0
    }

    private companion object {
        const val MIN_DISTANCE = 0.5
    }
}
