package dev.gsm.features.render

import net.minecraft.world.phys.Vec3

internal class TeleportCamera {
    private class Cast(var landing: Vec3?, val giveUpAt: Long, val forgetAt: Long)

    private val casts = ArrayDeque<Cast>()
    private var trail = Vec3.ZERO
    private var startedAt = 0L
    private var durationMs = 0L
    private var wrongGuesses = 0

    val canPredict: Boolean get() = wrongGuesses < MAX_WRONG_GUESSES
    val idle: Boolean get() = casts.isEmpty() && durationMs == 0L
    val landing: Vec3? get() = casts.lastOrNull { it.landing != null }?.landing

    fun cast(forgetAt: Long) {
        casts += Cast(null, forgetAt, forgetAt)
    }

    fun predict(eye: Vec3, landing: Vec3, now: Long, giveUpAt: Long, forgetAt: Long, glideMs: Long) {
        val shown = shown(eye, now)
        casts += Cast(landing, giveUpAt, forgetAt)
        glide(shown, landing, now, glideMs)
    }

    fun update(eye: Vec3, now: Long, glideMs: Long) {
        if (casts.any { it.landing != null && now > it.giveUpAt }) {
            wrongGuesses++
            val shown = shown(eye, now)
            casts.forEach { it.landing = null }
            glide(shown, eye, now, glideMs)
        }
        casts.removeAll { now > it.forgetAt }
        if (now - startedAt >= durationMs) durationMs = 0
    }

    fun shown(eye: Vec3, now: Long): Vec3 {
        val base = landing ?: eye
        val elapsed = now - startedAt
        if (elapsed >= durationMs) return base
        val left = 1.0 - elapsed.toDouble() / durationMs
        return base.add(trail.scale(left * left))
    }

    fun teleported(before: Vec3, after: Vec3, now: Long, glideMs: Long, clear: (Vec3, Vec3) -> Boolean) {
        if (casts.isEmpty()) return stop()
        val shown = shown(before, now)
        val held = landing
        val match = casts.indexOfFirst { cast -> cast.landing?.let { it.distanceTo(after) <= LANDING_TOLERANCE } == true }
        val answered = casts[match.coerceAtLeast(0)]
        repeat(match.coerceAtLeast(0) + 1) { casts.removeFirst() }
        if (match < 0 && answered.landing != null) {
            wrongGuesses++
            casts.forEach { it.landing = null }
        } else {
            wrongGuesses = 0
        }
        val base = landing ?: after
        if (held != null && held.distanceTo(base) < SAME_LANDING) return
        if (shown.distanceTo(base) <= MAX_DISTANCE && clear(shown, base)) glide(shown, base, now, glideMs) else durationMs = 0
    }

    fun reset() {
        stop()
        wrongGuesses = 0
    }

    private fun stop() {
        casts.clear()
        durationMs = 0
    }

    private fun glide(from: Vec3, to: Vec3, now: Long, glideMs: Long) {
        trail = from.subtract(to)
        startedAt = now
        durationMs = glideMs
    }

    private companion object {
        const val MAX_DISTANCE = 64.0
        const val LANDING_TOLERANCE = 1.5
        const val SAME_LANDING = 0.1
        const val MAX_WRONG_GUESSES = 3
    }
}
