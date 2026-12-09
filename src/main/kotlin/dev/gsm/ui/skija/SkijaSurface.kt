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
import net.minecraft.util.ARGB
import kotlin.math.roundToInt

internal class SkijaSurface(name: String) : AutoCloseable {
    private val id = Identifier.fromNamespaceAndPath("gsm", "skija/$name")
    private var target: GpuUiTexture? = null
    private var lastUpdate: ((Canvas) -> Unit)? = null
    private var contentW = 0
    private var contentH = 0
    private var granularity = 1
    private var renderedKey: Any? = null
    private var renderedRegion: PixelRegion? = null

    fun render(graphics: GuiGraphicsExtractor, scale: Float, key: Any? = null, draw: (Canvas, PaintBounds) -> Unit) {
        val window = Minecraft.getInstance().window
        val pixelW = window.width
        val pixelH = window.height
        val guiScale = window.guiScale
        if (pixelW <= 0 || pixelH <= 0 || guiScale <= 0) return

        val previous = target
        if (key == null || key != renderedKey || previous == null || !previous.isUsable() ||
            contentW != pixelW || contentH != pixelH
        ) {
            renderedKey = null
            var shown: PixelRegion? = null
            paint(pixelW, pixelH, 1) { canvas ->
                val bounds = PaintBounds()
                canvas.scale(scale, scale)
                draw(canvas, bounds)
                shown = bounds.region(pixelW, pixelH)
            }
            renderedRegion = shown
            renderedKey = key
        }
        val current = target ?: return
        renderedRegion?.let { blit(graphics, current, it, 0f, 0f, guiScale, 1f) }
    }

    fun update(pixelW: Int, pixelH: Int, granularity: Int = 1, draw: (Canvas) -> Unit) {
        paint(pixelW, pixelH, granularity, draw)
        lastUpdate = draw
    }

    fun blit(graphics: GuiGraphicsExtractor, x: Float, y: Float, guiScale: Int, alpha: Float = 1f) {
        if (!checkNotNull(target).isUsable()) update(contentW, contentH, granularity, checkNotNull(lastUpdate))
        blit(graphics, checkNotNull(target), PixelRegion(0, 0, contentW, contentH), x, y, guiScale, alpha)
    }

    private fun paint(pixelW: Int, pixelH: Int, granularity: Int, draw: (Canvas) -> Unit) {
        require(pixelW > 0 && pixelH > 0 && granularity > 0)
        contentW = pixelW
        contentH = pixelH
        this.granularity = granularity
        val gpu = SkijaGpu.backend()
        if (gpu != null) {
            var drawFailed = false
            try {
                gpu.render(targetFor(pixelW, pixelH, granularity, UiTextureMode.RENDER_TARGET), SkijaGpu.extractingGui) { canvas ->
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
        paintRaster(targetFor(pixelW, pixelH, granularity, UiTextureMode.RASTER_UPLOAD), draw)
    }

    private fun fallBackToCpu(failure: Throwable) {
        SkijaGpu.disable(failure)
        close()
    }

    private fun blit(
        graphics: GuiGraphicsExtractor, current: GpuUiTexture, region: PixelRegion, x: Float, y: Float, guiScale: Int, alpha: Float,
    ) {
        val level = (alpha * 255f).roundToInt().coerceIn(0, 255)
        if (level == 0) return
        val pose = graphics.pose()
        pose.pushMatrix()
        try {
            pose.translate(x, y)
            pose.scale(1f / guiScale, 1f / guiScale)
            graphics.blit(RenderPipelines.GUI_TEXTURED_PREMULTIPLIED_ALPHA, id, region.x, region.y, region.x.toFloat(), region.y.toFloat(),
                region.width, region.height, current.width, current.height, ARGB.color(level, level, level, level))
        } finally {
            pose.popMatrix()
        }
    }

    private fun targetFor(width: Int, height: Int, granularity: Int, mode: UiTextureMode): GpuUiTexture {
        val capacityW = roundUp(width, granularity)
        val capacityH = roundUp(height, granularity)
        return target?.takeIf {
            it.width in width until capacityW + granularity && it.height in height until capacityH + granularity &&
                it.mode == mode && it.isUsable()
        } ?: register(GpuUiTexture(id.toString(), capacityW, capacityH, mode))
    }

    private fun roundUp(value: Int, granularity: Int) = (value + granularity - 1) / granularity * granularity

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
        renderedKey = null
        renderedRegion = null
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
