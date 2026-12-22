package dev.gsm.features.hud

internal class ServerTickMeter {
    private data class Sample(val gameTime: Long, val atMs: Long)

    private val samples = ArrayDeque<Sample>()

    fun record(gameTime: Long, nowMs: Long) {
        val last = samples.lastOrNull()
        if (last != null && (gameTime < last.gameTime || nowMs < last.atMs)) samples.clear()
        samples.addLast(Sample(gameTime, nowMs))
        while (samples.size > MAX_SAMPLES) samples.removeFirst()
    }

    fun tps(): Double? {
        if (samples.size < 2) return null
        val first = samples.first()
        val last = samples.last()
        val elapsed = last.atMs - first.atMs
        if (elapsed < MIN_SPAN_MS) return null
        return ((last.gameTime - first.gameTime) * 1000.0 / elapsed).coerceIn(0.0, MAX_TPS)
    }

    fun sinceLastUpdate(nowMs: Long): Long? = samples.lastOrNull()?.let { nowMs - it.atMs }

    fun reset() = samples.clear()

    private companion object {
        const val MAX_SAMPLES = 11
        const val MIN_SPAN_MS = 2_000L
        const val MAX_TPS = 20.0
    }
}
