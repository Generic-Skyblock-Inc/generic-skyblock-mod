package dev.gsm.ui.hud

import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import kotlin.math.abs
import kotlin.math.round

data class HudSize(val width: Float, val height: Float) {
    init {
        require(width.isFinite() && height.isFinite() && width >= 0 && height >= 0)
    }
}

data class HudRect(val x: Float, val y: Float, val width: Float, val height: Float) {
    val right get() = x + width
    val bottom get() = y + height
}

data class HudSnap(val rect: HudRect, val guideX: Float?, val guideY: Float?)

object HudLayoutMath {
    fun resolve(bounds: HudBounds, content: HudSize, viewport: HudSize): HudRect =
        clamp(raw(bounds, content, viewport), viewport)

    fun move(bounds: HudBounds, content: HudSize, viewport: HudSize, x: Float, y: Float): HudBounds {
        val origin = raw(bounds.copy(x = 0f, y = 0f), content, viewport)
        val position = clamp(origin.copy(x = x, y = y), viewport)
        return bounds.copy(x = position.x - origin.x, y = position.y - origin.y)
    }

    fun reanchor(rect: HudRect, size: HudSize, scale: Float, viewport: HudSize): HudBounds {
        val position = clamp(rect, viewport)
        val column = anchorZone(position.x + position.width / 2, viewport.width)
        val row = anchorZone(position.y + position.height / 2, viewport.height)
        val anchor = when (row) {
            0 -> when (column) {
                0 -> HudAnchor.TOP_LEFT
                1 -> HudAnchor.TOP_CENTER
                else -> HudAnchor.TOP_RIGHT
            }
            1 -> when (column) {
                0 -> HudAnchor.CENTER_LEFT
                1 -> HudAnchor.CENTER
                else -> HudAnchor.CENTER_RIGHT
            }
            else -> when (column) {
                0 -> HudAnchor.BOTTOM_LEFT
                1 -> HudAnchor.BOTTOM_CENTER
                else -> HudAnchor.BOTTOM_RIGHT
            }
        }
        return HudBounds(
            x = position.x - (viewport.width - position.width) * (column / 2f),
            y = position.y - (viewport.height - position.height) * (row / 2f),
            scale = scale,
            width = size.width,
            height = size.height,
            anchor = anchor,
        )
    }

    fun clamp(rect: HudRect, viewport: HudSize): HudRect = rect.copy(
        x = rect.x.coerceIn(0f, (viewport.width - rect.width).coerceAtLeast(0f)),
        y = rect.y.coerceIn(0f, (viewport.height - rect.height).coerceAtLeast(0f)),
    )

    fun snap(
        rect: HudRect,
        viewport: HudSize,
        others: List<HudRect>,
        threshold: Float = 4f,
        margin: Float = 8f,
        grid: Float? = null,
    ): HudSnap {
        val base = clamp(rect, viewport)
        val x = alignment(base.x, base.width, viewport.width, others.map { it.x to it.right }, threshold, margin)
        val y = alignment(base.y, base.height, viewport.height, others.map { it.y to it.bottom }, threshold, margin)
        val snapped = base.copy(
            x = x?.let { base.x + it.delta } ?: grid?.let { round(base.x / it) * it } ?: base.x,
            y = y?.let { base.y + it.delta } ?: grid?.let { round(base.y / it) * it } ?: base.y,
        )
        return HudSnap(clamp(snapped, viewport), x?.guide, y?.guide)
    }

    private fun anchorZone(center: Float, extent: Float): Int = when {
        center < extent * .47f -> 0
        center > extent * .53f -> 2
        else -> 1
    }

    private fun raw(bounds: HudBounds, content: HudSize, viewport: HudSize): HudRect {
        val width = maxOf(bounds.width, content.width) * bounds.scale
        val height = maxOf(bounds.height, content.height) * bounds.scale
        val horizontal = when (bounds.anchor) {
            HudAnchor.TOP_LEFT, HudAnchor.CENTER_LEFT, HudAnchor.BOTTOM_LEFT -> 0f
            HudAnchor.TOP_CENTER, HudAnchor.CENTER, HudAnchor.BOTTOM_CENTER -> .5f
            HudAnchor.TOP_RIGHT, HudAnchor.CENTER_RIGHT, HudAnchor.BOTTOM_RIGHT -> 1f
        }
        val vertical = when (bounds.anchor) {
            HudAnchor.TOP_LEFT, HudAnchor.TOP_CENTER, HudAnchor.TOP_RIGHT -> 0f
            HudAnchor.CENTER_LEFT, HudAnchor.CENTER, HudAnchor.CENTER_RIGHT -> .5f
            HudAnchor.BOTTOM_LEFT, HudAnchor.BOTTOM_CENTER, HudAnchor.BOTTOM_RIGHT -> 1f
        }
        return HudRect((viewport.width - width) * horizontal + bounds.x,
            (viewport.height - height) * vertical + bounds.y, width, height)
    }

    private data class Alignment(val delta: Float, val guide: Float)

    private fun alignment(position: Float, size: Float, viewport: Float, edges: List<Pair<Float, Float>>,
                          threshold: Float, margin: Float): Alignment? {
        var best: Alignment? = null
        val limit = (viewport - size).coerceAtLeast(0f)
        fun offer(source: Float, target: Float) {
            val delta = target - source
            val newPosition = position + delta
            if (newPosition !in 0f..limit || abs(delta) > threshold) return
            if (best == null || abs(delta) < abs(checkNotNull(best).delta)) best = Alignment(delta, target)
        }
        offer(position + size / 2, viewport / 2)
        offer(position, margin)
        offer(position + size, viewport - margin)
        for ((start, end) in edges) {
            offer(position, start)
            offer(position, end)
            offer(position + size, start)
            offer(position + size, end)
        }
        return best
    }
}
