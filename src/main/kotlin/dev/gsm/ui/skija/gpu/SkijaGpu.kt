package dev.gsm.ui.skija.gpu

//? if >=26.3 {
/*import com.mojang.renderpearl.api.GpuFormat
import com.mojang.renderpearl.api.textures.FilterMode
import com.mojang.renderpearl.api.textures.GpuTexture
import com.mojang.renderpearl.backend.opengl.GlTexture
import com.mojang.renderpearl.backend.vulkan.VulkanDevice
import com.mojang.renderpearl.backend.vulkan.VulkanGpuTexture
*///?} else {
import com.mojang.blaze3d.GpuFormat
import com.mojang.blaze3d.opengl.GlTexture
import com.mojang.blaze3d.textures.FilterMode
import com.mojang.blaze3d.textures.GpuTexture
import com.mojang.blaze3d.vulkan.VulkanDevice
import com.mojang.blaze3d.vulkan.VulkanGpuTexture
//?}
import com.mojang.blaze3d.GpuDeviceLossException
import com.mojang.blaze3d.platform.NativeImage
import com.mojang.blaze3d.systems.GpuDevice
import com.mojang.blaze3d.systems.RenderSystem
import io.github.humbleui.skija.Canvas
import net.minecraft.client.renderer.texture.AbstractTexture
import org.lwjgl.opengl.GL
import org.lwjgl.opengl.GL11C
import org.slf4j.LoggerFactory

internal enum class UiTextureMode { RENDER_TARGET, RASTER_UPLOAD }

internal class GpuUiTexture(
    label: String, val width: Int, val height: Int, val mode: UiTextureMode = UiTextureMode.RENDER_TARGET,
) : AbstractTexture() {
    private val device = RenderSystem.getDevice()
    var rasterPixels: NativeImage? = null
        private set

    init {
        val usage = when (mode) {
            UiTextureMode.RENDER_TARGET -> BASE_USAGE or GpuTexture.USAGE_COPY_SRC or GpuTexture.USAGE_RENDER_ATTACHMENT
            UiTextureMode.RASTER_UPLOAD -> BASE_USAGE
        }
        try {
            val created = device.createTexture(label, usage, GpuFormat.RGBA8_UNORM, width, height, 1, 1)
            texture = created
            textureView = device.createTextureView(created)
            sampler = RenderSystem.getSamplerCache().getRepeat(FilterMode.NEAREST)
            if (mode == UiTextureMode.RASTER_UPLOAD) rasterPixels = NativeImage(width, height, false)
            SkijaGpu.track(this)
        } catch (failure: Throwable) {
            try {
                close()
            } catch (cleanup: Throwable) {
                failure.addSuppressed(cleanup)
            }
            throw failure
        }
    }

    fun isUsable(): Boolean =
        device === RenderSystem.tryGetDevice() && texture?.isClosed == false &&
            (mode == UiTextureMode.RASTER_UPLOAD || SkijaGpu.canUseRenderTarget())

    fun uploadRaster() {
        device.createCommandEncoder().writeToTexture(getTexture(), checkNotNull(rasterPixels))
    }

    override fun close() {
        val pixels = rasterPixels
        rasterPixels = null
        pixels.use {
            SkijaGpu.untrack(this)
            if (device === RenderSystem.tryGetDevice()) {
                try {
                    if (mode == UiTextureMode.RENDER_TARGET) texture?.let(SkijaGpu::releaseTarget)
                } finally {
                    super.close()
                }
            }
        }
    }

    private companion object {
        const val BASE_USAGE = GpuTexture.USAGE_COPY_DST or GpuTexture.USAGE_TEXTURE_BINDING
    }
}

internal sealed interface GpuSkijaBackend {
    fun render(target: GpuUiTexture, batch: Boolean, draw: (Canvas) -> Unit)
    fun finishBatch()
    fun close(abandon: Boolean)
}

private class GlBackend : GpuSkijaBackend {
    private val renderer = GlSkijaRenderer<GlTexture>()
    override fun render(target: GpuUiTexture, batch: Boolean, draw: (Canvas) -> Unit) {
        val texture = target.texture as GlTexture
        renderer.render(texture, texture.glId(), target.width, target.height, batch, draw)
    }

    override fun finishBatch() = renderer.flushBatch()

    fun releaseTarget(texture: GlTexture) = renderer.releaseTarget(texture)

    override fun close(abandon: Boolean) = if (abandon) renderer.abandon() else renderer.close()
}

private class VulkanBackend(device: VulkanDevice) : GpuSkijaBackend {
    private val renderer = VulkanSkijaRenderer.forBackend(device)

    override fun render(target: GpuUiTexture, batch: Boolean, draw: (Canvas) -> Unit) =
        renderer.render(target.texture as VulkanGpuTexture, batch, draw)

    override fun finishBatch() = renderer.submit()

    fun releaseTarget(texture: VulkanGpuTexture) = renderer.releaseTarget(texture)

    override fun close(abandon: Boolean) = renderer.close(abandon)
}

internal object SkijaGpu {
    private sealed interface State {
        data object Unprobed : State
        data class Active(val backend: GpuSkijaBackend) : State
        data object Unavailable : State
    }

    private val logger = LoggerFactory.getLogger(SkijaGpu::class.java)
    private var state: State = State.Unprobed
    private var device: GpuDevice? = null
    @Volatile private var lostDevice: GpuDevice? = null
    private val textures = mutableSetOf<GpuUiTexture>()
    var extractingGui = false
        private set
    var avoidInstancedRRects = false
        private set

    fun backend(): GpuSkijaBackend? {
        RenderSystem.assertOnRenderThread()
        val live = RenderSystem.getDevice()
        if (device !== live) {
            releaseDevice(abandon = true)
            device = live
            if (lostDevice !== live) lostDevice = null
        }
        checkDevice()
        val current = state
        if (current is State.Active) return current.backend
        if (current is State.Unavailable) return null
        return try {
            probe(live)?.also { state = State.Active(it) } ?: run {
                state = State.Unavailable
                null
            }
        } catch (failure: GpuDeviceLossException) {
            throw failure
        } catch (failure: RuntimeException) {
            disable(failure)
            null
        } catch (failure: LinkageError) {
            disable(failure)
            null
        }
    }

    @JvmStatic
    fun extractGui(extract: Runnable) {
        if (!RenderSystem.isOnRenderThread() || extractingGui) {
            extract.run()
            return
        }
        extractingGui = true
        var failure: Throwable? = null
        try {
            extract.run()
        } catch (error: Throwable) {
            failure = error
            throw error
        } finally {
            extractingGui = false
            try {
                finishGuiBatch()
            } catch (cleanup: Throwable) {
                if (failure == null) throw cleanup
                failure.addSuppressed(cleanup)
            }
        }
    }

    private fun finishGuiBatch() {
        checkDevice()
        val backend = (state as? State.Active)?.backend ?: return
        try {
            backend.finishBatch()
        } catch (failure: GpuDeviceLossException) {
            closeBackend(State.Unavailable, abandon = true)?.let(failure::addSuppressed)
            throw failure
        } catch (failure: RuntimeException) {
            disable(failure)
        } catch (failure: LinkageError) {
            disable(failure)
        }
    }

    @JvmStatic
    fun deviceLost() {
        lostDevice = RenderSystem.tryGetDevice()
    }

    private fun checkDevice() {
        if (device != null && device === lostDevice) {
            val failure = GpuDeviceLossException("The UI graphics device was lost")
            closeBackend(State.Unavailable, abandon = true)?.let(failure::addSuppressed)
            throw failure
        }
    }

    @JvmStatic
    fun closeDevice(closing: Any) {
        if (device !== closing) return
        RenderSystem.assertOnRenderThread()
        releaseDevice(abandon = device === lostDevice)
    }

    fun disable(failure: Throwable) {
        RenderSystem.assertOnRenderThread()
        closeBackend(State.Unavailable, abandon = device === lostDevice)?.let(failure::addSuppressed)
        logger.warn("GPU UI rendering failed, falling back to CPU rendering", failure)
    }

    fun close() {
        RenderSystem.assertOnRenderThread()
        releaseDevice(abandon = device === lostDevice)
    }

    fun track(texture: GpuUiTexture) {
        textures.add(texture)
    }

    fun untrack(texture: GpuUiTexture) {
        textures.remove(texture)
    }

    fun canUseRenderTarget() = state is State.Active && device !== lostDevice

    fun releaseTarget(texture: GpuTexture) {
        RenderSystem.assertOnRenderThread()
        val backend = (state as? State.Active)?.backend ?: return
        if (device === lostDevice) {
            closeBackend(State.Unavailable, abandon = true)?.let { logger.warn("Could not release GPU UI renderer", it) }
            return
        }
        when (backend) {
            is GlBackend -> (texture as? GlTexture)?.let(backend::releaseTarget)
            is VulkanBackend -> (texture as? VulkanGpuTexture)?.let(backend::releaseTarget)
        }
    }

    private fun releaseDevice(abandon: Boolean) {
        closeBackend(State.Unprobed, abandon)?.let { logger.warn("Could not release GPU UI renderer", it) }
        for (texture in textures.toList()) {
            runCatching { texture.close() }.onFailure { logger.warn("Could not release GPU UI texture", it) }
        }
        device = null
    }

    private fun closeBackend(next: State, abandon: Boolean): Throwable? {
        val current = state as? State.Active
        state = next
        if (current == null) return null
        return try {
            current.backend.close(abandon)
            null
        } catch (failure: RuntimeException) {
            failure
        } catch (failure: LinkageError) {
            failure
        }
    }

    private fun probe(device: GpuDevice): GpuSkijaBackend? {
        avoidInstancedRRects = false
        return when (val name = device.deviceInfo.backendName()) {
            "OpenGL" -> {
                avoidInstancedRRects = java.lang.Boolean.getBoolean("gsm.noInstancedRRects") ||
                    (GL11C.glGetString(GL11C.GL_VENDOR)?.contains("Intel") == true && !GL.getCapabilities().OpenGL43)
                if (avoidInstancedRRects) logger.info("Drawing GPU UI rounded rectangles as paths on this OpenGL driver")
                GlBackend()
            }
            "Vulkan" -> VulkanBackend(backendOf(device) as? VulkanDevice ?: error("Vulkan backend is not a VulkanDevice"))
            else -> {
                logger.info("GPU UI rendering not supported on the {} backend, using CPU rendering", name)
                null
            }
        }
    }

    private fun backendOf(device: Any): Any {
        var type: Class<*>? = device.javaClass
        while (type != null) {
            val field = type.declaredFields.firstOrNull { it.name == "backend" }
            if (field != null) return checkNotNull(field.apply { isAccessible = true }.get(device)) { "GPU device has no backend" }
            type = type.superclass
        }
        error("GPU device ${device.javaClass.name} has no backend field")
    }
}
