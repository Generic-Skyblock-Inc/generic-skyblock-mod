package dev.gsm.ui.screen

import dev.gsm.ui.skija.UiAnim
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiScroll
import kotlin.math.abs

internal class ReorderLayout(private val extents: List<Float>, private val gap: Float) {
    private val starts = extents.runningFold(0f) { start, extent -> start + extent + gap }

    fun leading(from: Int, moved: Float): Float =
        (starts[from] + moved).coerceIn(0f, starts.last() - gap - extents[from])

    fun target(from: Int, moved: Float): Int {
        val leading = leading(from, moved)
        val trailing = leading + extents[from]
        val passed = (from + 1..extents.lastIndex).count { trailing > middle(it) }
        return if (passed > 0) from + passed else from - (0 until from).count { leading < middle(it) }
    }

    fun shift(index: Int, from: Int, to: Int): Float = when (index) {
        from -> if (to > from) starts[to] + extents[to] - extents[from] - starts[from] else starts[to] - starts[from]
        in from + 1..to -> -extents[from] - gap
        in to until from -> extents[from] + gap
        else -> 0f
    }

    private fun middle(index: Int) = starts[index] + extents[index] / 2
}

internal class ReorderDrag {
    data class Move(val key: String, val onto: String)

    private var keys = emptyList<String>()
    private var layout = ReorderLayout(emptyList(), 0f)
    private var origin = 0f
    private var held: String? = null
    private var pressedAt = 0f
    private var pressedOrigin = 0f
    private var cursor = 0f
    private val slides = HashMap<String, Float>()

    var lifted: String? = null
        private set

    private val moved get() = cursor - origin - (pressedAt - pressedOrigin)

    fun press(key: String, at: Float) {
        cancel()
        held = key
        pressedAt = at
        pressedOrigin = origin
        cursor = at
    }

    fun move(at: Float): Boolean {
        if (held == null) return false
        cursor = at
        if (lifted == null && abs(at - pressedAt) >= LIFT_DISTANCE && keys.size > 1) lifted = held
        return true
    }

    fun arrange(keys: List<String>, extents: List<Float>, gap: Float, origin: Float, seconds: Float) {
        this.keys = keys
        this.origin = origin
        layout = ReorderLayout(extents, gap)
        if (held != null && held !in keys) cancel()
        slides.keys.retainAll(keys.toSet())
        val from = keys.indexOf(lifted)
        val to = if (from >= 0) layout.target(from, moved) else -1
        keys.forEachIndexed { index, key ->
            val rest = if (from >= 0) layout.shift(index, from, to) else 0f
            val slide = if (index == from) layout.leading(from, moved) - layout.leading(from, 0f)
            else UiAnim.approach(slides[key] ?: 0f, rest, seconds)
            if (slide == 0f) slides.remove(key) else slides[key] = slide
        }
    }

    fun offset(key: String): Float = slides[key] ?: 0f

    fun edgeScroll(scroll: UiScroll, viewport: UiRect) {
        if (lifted == null) return
        val step = edgeScrollStep(cursor, viewport.y, viewport.bottom)
        if (step < 0f) scroll.reveal(scroll.offset + step, scroll.offset + step)
        else if (step > 0f) scroll.reveal(scroll.offset + viewport.h + step, scroll.offset + viewport.h + step)
    }

    fun drop(): Move? {
        val from = keys.indexOf(lifted)
        val to = if (from >= 0) layout.target(from, moved) else from
        cancel()
        return if (to == from) null else place(from, to)
    }

    fun nudge(key: String, step: Int): Move? {
        val from = keys.indexOf(key)
        val to = from + step
        return if (from < 0 || to !in keys.indices) null else place(from, to)
    }

    fun cancel() {
        held = null
        lifted = null
    }

    private fun place(from: Int, to: Int): Move {
        val move = Move(keys[from], keys[to])
        keys.forEachIndexed { index, key -> slides[key] = offset(key) - layout.shift(index, from, to) }
        keys = keys.toMutableList().apply { add(to, removeAt(from)) }
        return move
    }

    private companion object {
        const val LIFT_DISTANCE = 4f
    }
}

internal fun edgeScrollStep(cursor: Float, top: Float, bottom: Float): Float {
    val zone = minOf(EDGE_ZONE, (bottom - top) / 3)
    if (zone <= 0f) return 0f
    val above = ((top + zone - cursor) / zone).coerceIn(0f, 1f)
    val below = ((cursor - bottom + zone) / zone).coerceIn(0f, 1f)
    return (below - above) * EDGE_STEP
}

private const val EDGE_ZONE = 32f
private const val EDGE_STEP = 26f
