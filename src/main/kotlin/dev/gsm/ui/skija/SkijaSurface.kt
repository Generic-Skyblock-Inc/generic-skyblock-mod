package dev.gsm.ui.skija

import com.mojang.blaze3d.GpuDeviceLossException
import dev.gsm.ui.skija.gpu.GpuUiTexture
import dev.gsm.ui.skija.gpu.SkijaGpu
import dev.gsm.ui.skija.gpu.UiTextureMode
import io.github.humbleui.skija.Canvas
import io.github.humbleui.skija.ColorAlphaType
import io.github.humbleui.skija.ColorType
import io.github.humbleui.skija.ImageInfo
import io.github.humbleui.skija.Surface
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.resources.Identifier

internal class SkijaSurface(name: String) : AutoCloseable {
    private val id = Identifier.fromNamespaceAndPath("gsm", "skija/$name")
    private var target: GpuUiTexture? = null
    private var lastUpdate: ((Canvas) -> Unit)? = null

    fun render(graphics: GuiGraphicsExtractor, scale: Float, draw: (Canvas, PaintBounds) -> Unit) {
        val window = Minecraft.getInstance().window
        val pixelW = window.width
        val pixelH = window.height
        val guiScale = window.guiScale
        if (pixelW <= 0 || pixelH <= 0 || guiScale <= 0) return

        var shown: PixelRegion? = null
        paint(pixelW, pixelH) { canvas ->
            val bounds = PaintBounds()
            canvas.scale(scale, scale)
            draw(canvas, bounds)
            shown = bounds.region(pixelW, pixelH)
        }
        val current = target ?: return
        shown?.let { blit(graphics, current, it, 0f, 0f, guiScale) }
    }

    fun update(pixelW: Int, pixelH: Int, draw: (Canvas) -> Unit) {
        paint(pixelW, pixelH, draw)
        lastUpdate = draw
    }

    fun blit(graphics: GuiGraphicsExtractor, x: Float, y: Float, guiScale: Int) {
        val previous = checkNotNull(target)
        if (!previous.isUsable()) update(previous.width, previous.height, checkNotNull(lastUpdate))
        val current = checkNotNull(target)
        blit(graphics, current, PixelRegion(0, 0, current.width, current.height), x, y, guiScale)
    }

    private fun paint(pixelW: Int, pixelH: Int, draw: (Canvas) -> Unit) {
        require(pixelW > 0 && pixelH > 0)
        val gpu = SkijaGpu.backend()
        if (gpu != null) {
            var drawFailed = false
            try {
                gpu.render(targetFor(pixelW, pixelH, UiTextureMode.RENDER_TARGET), SkijaGpu.extractingGui) { canvas ->
                    try {
                        draw(canvas)
                    } catch (failure: Throwable) {
                        drawFailed = true
                        throw failure
                    }
                }
                return
            } catch (failure: Throwable) {
                if (drawFailed || failure is GpuDeviceLossException || (failure !is RuntimeException && failure !is LinkageError)) throw failure
                fallBackToCpu(failure)
            }
        }
        paintRaster(targetFor(pixelW, pixelH, UiTextureMode.RASTER_UPLOAD), draw)
    }

    private fun fallBackToCpu(failure: Throwable) {
        SkijaGpu.disable(failure)
        close()
    }

    private fun blit(graphics: GuiGraphicsExtractor, current: GpuUiTexture, region: PixelRegion, x: Float, y: Float, guiScale: Int) {
        val pose = graphics.pose()
        pose.pushMatrix()
        try {
            pose.translate(x, y)
            pose.scale(1f / guiScale, 1f / guiScale)
            graphics.blit(RenderPipelines.GUI_TEXTURED_PREMULTIPLIED_ALPHA, id, region.x, region.y, region.x.toFloat(), region.y.toFloat(),
                region.width, region.height, current.width, current.height)
        } finally {
            pose.popMatrix()
        }
    }

    private fun targetFor(width: Int, height: Int, mode: UiTextureMode): GpuUiTexture =
        target?.takeIf { it.width == width && it.height == height && it.mode == mode && it.isUsable() }
            ?: register(GpuUiTexture(id.toString(), width, height, mode))

    private fun register(created: GpuUiTexture): GpuUiTexture {
        try {
            Minecraft.getInstance().textureManager.register(id, created)
        } catch (failure: Throwable) {
            try {
                created.close()
            } catch (cleanup: Throwable) {
                failure.addSuppressed(cleanup)
            }
            throw failure
        }
        target = created
        return created
    }

    override fun close() {
        lastUpdate = null
        target ?: return
        target = null
        Minecraft.getInstance().textureManager.release(id)
    }

    private fun paintRaster(texture: GpuUiTexture, draw: (Canvas) -> Unit) {
        val info = ImageInfo(texture.width, texture.height, ColorType.RGBA_8888, ColorAlphaType.PREMUL)
        val pixels = checkNotNull(texture.rasterPixels).pointer
        checkNotNull(Surface.wrapPixels(info, pixels, texture.width * 4L)) { "Cannot wrap texture pixels for Skija" }.use { surface ->
            val canvas = surface.canvas
            canvas.clear(0)
            val saveCount = canvas.saveCount
            canvas.save()
            try {
                draw(canvas)
            } finally {
                canvas.restoreToCount(saveCount)
            }
        }
        texture.uploadRaster()
    }
}
