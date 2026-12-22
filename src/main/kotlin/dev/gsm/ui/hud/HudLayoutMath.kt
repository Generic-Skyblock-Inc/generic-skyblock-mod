package dev.gsm.ui.hud

import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.skyblock.SkyBlockIsland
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

    fun intersects(other: HudRect): Boolean =
        x < other.right && other.x < right && y < other.bottom && other.y < bottom

    fun contains(other: HudRect): Boolean =
        other.x >= x && other.right <= right && other.y >= y && other.bottom <= bottom

    fun contains(pointX: Float, pointY: Float): Boolean =
        pointX >= x && pointX < right && pointY >= y && pointY < bottom

    fun union(other: HudRect): HudRect {
        val left = minOf(x, other.x)
        val top = minOf(y, other.y)
        return HudRect(left, top, maxOf(right, other.right) - left, maxOf(bottom, other.bottom) - top)
    }
}

enum class HudPush {
    DOWN, UP;

    val opposite: HudPush get() = if (this == DOWN) UP else DOWN

    companion object {
        fun awayFrom(anchor: HudAnchor): HudPush = when (anchor) {
            HudAnchor.BOTTOM_LEFT, HudAnchor.BOTTOM_CENTER, HudAnchor.BOTTOM_RIGHT -> UP
            else -> DOWN
        }
    }
}

data class HudOccupant(val rect: HudRect, val islands: Set<SkyBlockIsland> = emptySet(), val vanilla: Boolean = false) {
    fun blocks(slot: HudLayoutSlot): Boolean = sharesScreenWith(slot.islands) && !(vanilla && slot.mayCoverVanilla)

    fun sharesScreenWith(otherIslands: Set<SkyBlockIsland>): Boolean =
        islands.isEmpty() || otherIslands.isEmpty() || islands.any(otherIslands::contains)
}

data class HudLayoutSlot(
    val rect: HudRect, val push: HudPush, val islands: Set<SkyBlockIsland> = emptySet(), val mayCoverVanilla: Boolean = false,
)

data class HudSnap(val rect: HudRect, val guideX: Float?, val guideY: Float?)

object HudLayoutMath {
    const val WIDGET_GAP = 4f
    const val RESERVE_SLACK = 12f
    private const val CHAT_BOTTOM_MARGIN = 40f
    private const val CHAT_SIDE_PADDING = 12f
    private const val HOTBAR_WIDTH = 182f
    private const val HOTBAR_HEIGHT = 68f
    private const val CROSSHAIR_SIZE = 15f

    fun chatZone(viewport: HudSize, width: Float, height: Float, scale: Float): HudRect =
        HudRect(0f, viewport.height - CHAT_BOTTOM_MARGIN - height * scale, width + CHAT_SIDE_PADDING * scale, height * scale)

    fun hotbarZone(viewport: HudSize): HudRect =
        HudRect((viewport.width - HOTBAR_WIDTH) / 2, viewport.height - HOTBAR_HEIGHT, HOTBAR_WIDTH, HOTBAR_HEIGHT)

    fun crosshairZone(viewport: HudSize): HudRect =
        HudRect((viewport.width - CROSSHAIR_SIZE) / 2, (viewport.height - CROSSHAIR_SIZE) / 2, CROSSHAIR_SIZE, CROSSHAIR_SIZE)

    fun arrange(slots: List<HudLayoutSlot>, obstacles: List<HudRect>, viewport: HudSize, gap: Float = WIDGET_GAP): List<HudRect> =
        arrange(slots, obstacles.map { HudOccupant(it) }, viewport, gap, priority = { 0 }, mayShiftColumns = { false })

    internal fun arrange(
        slots: List<HudLayoutSlot>, obstacles: List<HudOccupant>, viewport: HudSize, gap: Float,
        priority: (Int) -> Int, mayShiftColumns: (Int) -> Boolean,
    ): List<HudRect> {
        val taken = obstacles.toMutableList()
        val arranged = arrayOfNulls<HudRect>(slots.size)
        val order = slots.indices.sortedWith(compareBy(priority, { edgeDistance(slots[it], viewport) }, { it }))
        for (index in order) {
            val slot = slots[index]
            val start = clamp(slot.rect, viewport)
            val blockers = taken.filter { it.blocks(slot) }.map { it.rect }
            val rect = freeSpot(start, slot.push, blockers, viewport, gap)
                ?: freeSpot(start, slot.push.opposite, blockers, viewport, gap)
                ?: (if (mayShiftColumns(index)) nextColumn(start, slot.push, blockers, viewport, gap) else null)
                ?: start
            arranged[index] = rect
            taken += HudOccupant(rect, slot.islands)
        }
        return arranged.map(::checkNotNull)
    }

    private fun nextColumn(start: HudRect, push: HudPush, taken: List<HudRect>, viewport: HudSize, gap: Float): HudRect? {
        val limit = viewport.width - start.width
        val columns = taken.flatMap { listOf(it.x - gap - start.width, it.right + gap) }
            .filter { it in 0f..limit && it != start.x }.distinct().sortedBy { abs(it - start.x) }
        for (x in columns) {
            val candidate = start.copy(x = x)
            val free = freeSpot(candidate, push, taken, viewport, gap)
                ?: freeSpot(candidate, push.opposite, taken, viewport, gap)
            if (free != null) return free
        }
        return null
    }

    fun reserve(previous: HudRect?, measured: HudRect, slack: Float = RESERVE_SLACK): HudRect =
        if (previous != null && previous.contains(measured) &&
            previous.width - measured.width <= slack && previous.height - measured.height <= slack
        ) previous else measured

    private fun edgeDistance(slot: HudLayoutSlot, viewport: HudSize): Float = when (slot.push) {
        HudPush.DOWN -> slot.rect.y
        HudPush.UP -> viewport.height - slot.rect.bottom
    }

    private fun freeSpot(start: HudRect, push: HudPush, taken: List<HudRect>, viewport: HudSize, gap: Float): HudRect? {
        var rect = start
        while (true) {
            val blockers = taken.filter(rect::intersects)
            if (blockers.isEmpty()) return rect
            val y = when (push) {
                HudPush.DOWN -> blockers.minOf { it.bottom } + gap
                HudPush.UP -> blockers.maxOf { it.y } - gap - rect.height
            }
            if (y !in 0f..(viewport.height - rect.height) || y == rect.y) return null
            rect = rect.copy(y = y)
        }
    }

    fun scaled(bounds: HudBounds, content: HudSize, viewport: HudSize, hudScale: Float): HudBounds {
        if (hudScale == 1f) return bounds
        val scale = bounds.scale * hudScale
        if (hudScale < 1f) return bounds.copy(scale = scale)
        val fit = minOf(viewport.width / maxOf(bounds.width, content.width), viewport.height / maxOf(bounds.height, content.height))
        return bounds.copy(scale = minOf(scale, maxOf(fit, bounds.scale)))
    }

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
        val x = if (rect.x == base.x) alignment(base.x, base.width, viewport.width, others.map { it.x to it.right }, threshold, margin) else null
        val y = if (rect.y == base.y) alignment(base.y, base.height, viewport.height, others.map { it.y to it.bottom }, threshold, margin) else null
        val step = grid?.takeIf { it.isFinite() && it > 0f }
        val snapped = base.copy(
            x = x?.let { base.x + it.delta } ?: step?.takeIf { rect.x == base.x }?.let { round(base.x / it) * it } ?: base.x,
            y = y?.let { base.y + it.delta } ?: step?.takeIf { rect.y == base.y }?.let { round(base.y / it) * it } ?: base.y,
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
