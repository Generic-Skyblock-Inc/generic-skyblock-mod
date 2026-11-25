package dev.gsm.ui.skija

import dev.gsm.ui.skija.gpu.GpuUiTexture
import dev.gsm.ui.skija.gpu.SkijaGpu
import io.github.humbleui.skija.Canvas
import io.github.humbleui.skija.ColorAlphaType
import io.github.humbleui.skija.ColorType
import io.github.humbleui.skija.ImageInfo
import io.github.humbleui.skija.Surface
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.renderer.texture.AbstractTexture
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.resources.Identifier

internal class SkijaSurface(name: String) : AutoCloseable {
    private val id = Identifier.fromNamespaceAndPath("gsm", "skija/$name")
    private var target: Target? = null
    private var shown: PixelRegion? = null

    fun render(graphics: GuiGraphicsExtractor, scale: Float, draw: (Canvas, PaintBounds) -> Unit) {
        val window = Minecraft.getInstance().window
        val pixelW = window.width
        val pixelH = window.height
        val guiScale = window.guiScale
        if (pixelW <= 0 || pixelH <= 0 || guiScale <= 0) return

        val bounds = PaintBounds()
        paint(pixelW, pixelH) { canvas ->
            canvas.scale(scale, scale)
            draw(canvas, bounds)
        }
        shown = bounds.region(pixelW, pixelH)
        val current = target ?: return
        shown?.let { blit(graphics, current, it, 0f, 0f, guiScale) }
    }

    fun update(pixelW: Int, pixelH: Int, draw: (Canvas) -> Unit) = paint(pixelW, pixelH, draw)

    fun blit(graphics: GuiGraphicsExtractor, x: Float, y: Float, guiScale: Int) {
        val current = checkNotNull(target)
        blit(graphics, current, PixelRegion(0, 0, current.width, current.height), x, y, guiScale)
    }

    private fun paint(pixelW: Int, pixelH: Int, draw: (Canvas) -> Unit) {
        val gpu = SkijaGpu.backend()
        if (gpu != null) {
            try {
                gpu.render(gpuTarget(pixelW, pixelH).texture, draw)
                return
            } catch (failure: RuntimeException) {
                fallBackToCpu(failure)
            } catch (failure: LinkageError) {
                fallBackToCpu(failure)
            }
        }
        cpuTarget(pixelW, pixelH).paint(draw)
    }

    private fun fallBackToCpu(failure: Throwable) {
        SkijaGpu.disable(failure)
        close()
    }

    private fun blit(graphics: GuiGraphicsExtractor, current: Target, region: PixelRegion, x: Float, y: Float, guiScale: Int) {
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

    private fun cpuTarget(pixelW: Int, pixelH: Int): CpuTarget =
        (target as? CpuTarget)?.takeIf { it.width == pixelW && it.height == pixelH } ?: register(CpuTarget(pixelW, pixelH, id))

    private fun gpuTarget(pixelW: Int, pixelH: Int): GpuTarget =
        (target as? GpuTarget)?.takeIf { it.width == pixelW && it.height == pixelH } ?: register(GpuTarget(GpuUiTexture(id.toString(), pixelW, pixelH)))

    private fun <T : Target> register(created: T): T {
        close()
        Minecraft.getInstance().textureManager.register(id, created.texture)
        target = created
        return created
    }

    override fun close() {
        shown = null
        target ?: return
        target = null
        Minecraft.getInstance().textureManager.release(id)
    }

    private sealed interface Target {
        val texture: AbstractTexture
        val width: Int
        val height: Int
    }

    private class GpuTarget(override val texture: GpuUiTexture) : Target {
        override val width get() = texture.width
        override val height get() = texture.height
    }

    private class CpuTarget(override val width: Int, override val height: Int, id: Identifier) : Target {
        override val texture = DynamicTexture(id.toString(), width, height, false)

        fun paint(draw: (Canvas) -> Unit) {
            val info = ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.PREMUL)
            val pixels = checkNotNull(texture.pixels).pointer
            checkNotNull(Surface.makeRasterDirect(info, pixels, width * 4L)) { "Cannot wrap texture pixels for Skija" }.use { surface ->
                val canvas = surface.canvas
                canvas.clear(0)
                canvas.save()
                try {
                    draw(canvas)
                } finally {
                    canvas.restore()
                }
            }
            texture.upload()
        }
    }
}
