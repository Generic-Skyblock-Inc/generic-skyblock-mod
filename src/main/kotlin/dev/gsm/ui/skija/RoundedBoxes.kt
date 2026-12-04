package dev.gsm.ui.skija

import com.mojang.blaze3d.platform.NativeImage
import io.github.humbleui.skija.Bitmap
import io.github.humbleui.skija.ColorAlphaType
import io.github.humbleui.skija.ColorType
import io.github.humbleui.skija.ImageInfo
import io.github.humbleui.skija.Paint
import io.github.humbleui.skija.PaintMode
import io.github.humbleui.skija.Surface
import io.github.humbleui.types.RRect
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.resources.Identifier
import kotlin.math.abs
import kotlin.math.roundToInt

object RoundedBoxes {
    const val PANEL_RADIUS = 3f
    const val CONTROL_RADIUS = 2f

    private data class CornerKey(val radius: Int, val stroke: Int)

    private val corners = mutableMapOf<CornerKey, Identifier>()

    fun fill(graphics: GuiGraphicsExtractor, x0: Int, y0: Int, x1: Int, y1: Int, color: Int, radius: Float = PANEL_RADIUS) {
        val left = minOf(x0, x1)
        val top = minOf(y0, y1)
        val right = maxOf(x0, x1)
        val bottom = maxOf(y0, y1)
        if (right == left || bottom == top || color ushr 24 == 0) return
        if (!SkijaNatives.isReady || radius <= 0f) {
            graphics.fill(left, top, right, bottom, color)
            return
        }
        inPixels(graphics) { scale ->
            val box = PixelBox(left * scale, top * scale, right * scale, bottom * scale)
            val r = box.cornerRadius(radius * scale)
            if (r == 0) {
                graphics.fill(box.left, box.top, box.right, box.bottom, color)
                return@inPixels
            }
            drawCorners(graphics, box, r, corner(r, 0), color)
            graphics.fill(box.left + r, box.top, box.right - r, box.bottom, color)
            graphics.fill(box.left, box.top + r, box.left + r, box.bottom - r, color)
            graphics.fill(box.right - r, box.top + r, box.right, box.bottom - r, color)
        }
    }

    fun outline(graphics: GuiGraphicsExtractor, x: Int, y: Int, width: Int, height: Int, color: Int, radius: Float = PANEL_RADIUS) {
        if (width <= 0 || height <= 0 || color ushr 24 == 0) return
        if (!SkijaNatives.isReady || radius <= 0f) {
            graphics.outline(x, y, width, height, color)
            return
        }
        inPixels(graphics) { scale ->
            val box = PixelBox(x * scale, y * scale, (x + width) * scale, (y + height) * scale)
            val r = box.cornerRadius(radius * scale)
            val stroke = scale.coerceAtMost(r)
            if (r == 0) {
                graphics.outline(box.left, box.top, box.right - box.left, box.bottom - box.top, color)
                return@inPixels
            }
            drawCorners(graphics, box, r, corner(r, stroke), color)
            graphics.fill(box.left + r, box.top, box.right - r, box.top + stroke, color)
            graphics.fill(box.left + r, box.bottom - stroke, box.right - r, box.bottom, color)
            graphics.fill(box.left, box.top + r, box.left + stroke, box.bottom - r, color)
            graphics.fill(box.right - stroke, box.top + r, box.right, box.bottom - r, color)
        }
    }

    fun outlined(
        graphics: GuiGraphicsExtractor, x0: Int, y0: Int, x1: Int, y1: Int, fill: Int, border: Int, radius: Float = PANEL_RADIUS,
    ) {
        fill(graphics, x0, y0, x1, y1, fill, radius)
        outline(graphics, minOf(x0, x1), minOf(y0, y1), abs(x1 - x0), abs(y1 - y0), border, radius)
    }

    private data class PixelBox(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        fun cornerRadius(wanted: Float): Int = minOf(wanted.roundToInt(), (right - left) / 2, (bottom - top) / 2).coerceAtLeast(0)
    }

    private inline fun inPixels(graphics: GuiGraphicsExtractor, draw: (scale: Int) -> Unit) {
        val scale = Minecraft.getInstance().window.guiScale.coerceAtLeast(1)
        val pose = graphics.pose()
        pose.pushMatrix()
        try {
            pose.scale(1f / scale, 1f / scale)
            draw(scale)
        } finally {
            pose.popMatrix()
        }
    }

    private fun drawCorners(graphics: GuiGraphicsExtractor, box: PixelBox, r: Int, texture: Identifier, color: Int) {
        val size = r * 2
        fun quarter(x: Int, y: Int, u: Int, v: Int) =
            graphics.blit(RenderPipelines.GUI_TEXTURED, texture, x, y, u.toFloat(), v.toFloat(), r, r, size, size, color)
        quarter(box.left, box.top, 0, 0)
        quarter(box.right - r, box.top, r, 0)
        quarter(box.left, box.bottom - r, 0, r)
        quarter(box.right - r, box.bottom - r, r, r)
    }

    private fun corner(radius: Int, stroke: Int): Identifier = corners.getOrPut(CornerKey(radius, stroke)) {
        val size = radius * 2
        val coverage = rasterizeCorner(size, radius.toFloat(), stroke.toFloat())
        val image = NativeImage(size, size, false)
        for (y in 0 until size) for (x in 0 until size) {
            val alpha = coverage[y * size + x].toInt() and 0xFF
            image.setPixel(x, y, alpha shl 24 or 0xFFFFFF)
        }
        val id = Identifier.fromNamespaceAndPath("gsm", "rounded_box/r${radius}_s$stroke")
        Minecraft.getInstance().textureManager.register(id, DynamicTexture({ id.toString() }, image))
        id
    }

    private fun rasterizeCorner(size: Int, radius: Float, stroke: Float): ByteArray {
        val info = ImageInfo(size, size, ColorType.ALPHA_8, ColorAlphaType.PREMUL)
        return Surface.makeRaster(info).use { surface ->
            val canvas = surface.canvas
            canvas.clear(0)
            Paint().use { paint ->
                paint.isAntiAlias = true
                if (stroke > 0f) {
                    paint.mode = PaintMode.STROKE
                    paint.strokeWidth = stroke
                    val inset = stroke / 2
                    canvas.drawRRect(RRect.makeXYWH(inset, inset, size - stroke, size - stroke, radius - inset), paint)
                } else {
                    canvas.drawRRect(RRect.makeXYWH(0f, 0f, size.toFloat(), size.toFloat(), radius), paint)
                }
            }
            Bitmap().use { bitmap ->
                check(bitmap.allocPixels(info) && surface.readPixels(bitmap, 0, 0)) { "Cannot read rounded corner pixels" }
                checkNotNull(bitmap.readPixels()) { "Cannot read rounded corner pixels" }
            }
        }
    }
}

fun GuiGraphicsExtractor.roundedFill(x0: Int, y0: Int, x1: Int, y1: Int, color: Int, radius: Float = RoundedBoxes.PANEL_RADIUS) =
    RoundedBoxes.fill(this, x0, y0, x1, y1, color, radius)

fun GuiGraphicsExtractor.roundedOutline(x: Int, y: Int, width: Int, height: Int, color: Int, radius: Float = RoundedBoxes.PANEL_RADIUS) =
    RoundedBoxes.outline(this, x, y, width, height, color, radius)
