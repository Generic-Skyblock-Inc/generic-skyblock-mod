package dev.gsm.ui.skija

import io.github.humbleui.skija.Canvas
import kotlin.math.ceil
import kotlin.math.floor

internal data class PixelRegion(val x: Int, val y: Int, val width: Int, val height: Int)

private data class DeviceRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val empty get() = left >= right || top >= bottom

    fun intersect(other: DeviceRect) = DeviceRect(
        maxOf(left, other.left), maxOf(top, other.top), minOf(right, other.right), minOf(bottom, other.bottom),
    )
}

internal class PaintBounds {
    private var left = Float.POSITIVE_INFINITY
    private var top = Float.POSITIVE_INFINITY
    private var right = Float.NEGATIVE_INFINITY
    private var bottom = Float.NEGATIVE_INFINITY
    private val clips = ArrayDeque<DeviceRect>()

    fun add(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float) {
        val device = clipToCurrent(toDevice(canvas, left, top, right, bottom))
        if (device.empty) return
        this.left = minOf(this.left, device.left)
        this.top = minOf(this.top, device.top)
        this.right = maxOf(this.right, device.right)
        this.bottom = maxOf(this.bottom, device.bottom)
    }

    fun <T> clipped(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, block: () -> T): T {
        clips.addLast(clipToCurrent(toDevice(canvas, left, top, right, bottom)))
        try {
            return block()
        } finally {
            clips.removeLast()
        }
    }

    fun region(width: Int, height: Int): PixelRegion? {
        val x = floor(left - EDGE_MARGIN).toInt().coerceAtLeast(0)
        val y = floor(top - EDGE_MARGIN).toInt().coerceAtLeast(0)
        val endX = ceil(right + EDGE_MARGIN).toInt().coerceAtMost(width)
        val endY = ceil(bottom + EDGE_MARGIN).toInt().coerceAtMost(height)
        return if (endX > x && endY > y) PixelRegion(x, y, endX - x, endY - y) else null
    }

    private fun clipToCurrent(device: DeviceRect) = clips.lastOrNull()?.intersect(device) ?: device

    private fun toDevice(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float): DeviceRect {
        val m = canvas.localToDeviceAsMatrix33.mat
        val xs = floatArrayOf(left, right, left, right)
        val ys = floatArrayOf(top, top, bottom, bottom)
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (corner in 0 until 4) {
            val x = m[0] * xs[corner] + m[1] * ys[corner] + m[2]
            val y = m[3] * xs[corner] + m[4] * ys[corner] + m[5]
            minX = minOf(minX, x)
            minY = minOf(minY, y)
            maxX = maxOf(maxX, x)
            maxY = maxOf(maxY, y)
        }
        return DeviceRect(minX, minY, maxX, maxY)
    }

    private companion object {
        const val EDGE_MARGIN = 2f
    }
}
