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
import com.mojang.blaze3d.platform.NativeImage
import com.mojang.blaze3d.systems.RenderSystem
import io.github.humbleui.skija.Canvas
import net.minecraft.client.renderer.texture.AbstractTexture
import org.slf4j.LoggerFactory

internal enum class UiTextureMode { RENDER_TARGET, RASTER_UPLOAD }

internal class GpuUiTexture(
    label: String, val width: Int, val height: Int, val mode: UiTextureMode = UiTextureMode.RENDER_TARGET,
) : AbstractTexture() {
    private var glTextureId: Int? = null
    var rasterPixels: NativeImage? = null
        private set

    init {
        val device = RenderSystem.getDevice()
        val usage = when (mode) {
            UiTextureMode.RENDER_TARGET -> BASE_USAGE or GpuTexture.USAGE_COPY_SRC or GpuTexture.USAGE_RENDER_ATTACHMENT
            UiTextureMode.RASTER_UPLOAD -> BASE_USAGE
        }
        try {
            val created = device.createTexture(label, usage, GpuFormat.RGBA8_UNORM, width, height, 1, 1)
            texture = created
            textureView = device.createTextureView(created)
            sampler = RenderSystem.getSamplerCache().getRepeat(FilterMode.NEAREST)
            when (mode) {
                UiTextureMode.RENDER_TARGET -> glTextureId = (created as? GlTexture)?.glId()
                UiTextureMode.RASTER_UPLOAD -> rasterPixels = NativeImage(width, height, false)
            }
        } catch (failure: Throwable) {
            try {
                close()
            } catch (cleanup: Throwable) {
                failure.addSuppressed(cleanup)
            }
            throw failure
        }
    }

    fun uploadRaster() {
        RenderSystem.getDevice().createCommandEncoder().writeToTexture(getTexture(), checkNotNull(rasterPixels))
    }

    override fun close() {
        val id = glTextureId
        glTextureId = null
        val pixels = rasterPixels
        rasterPixels = null
        pixels.use {
            try {
                if (id != null) SkijaGpu.releaseGlTarget(id)
            } finally {
                super.close()
            }
        }
    }

    private companion object {
        const val BASE_USAGE = GpuTexture.USAGE_COPY_DST or GpuTexture.USAGE_TEXTURE_BINDING
    }
}

internal sealed interface GpuSkijaBackend : AutoCloseable {
    val name: String
    fun render(target: GpuUiTexture, draw: (Canvas) -> Unit)
}

private class GlBackend : GpuSkijaBackend {
    private val renderer = GlSkijaRenderer()
    override val name = "OpenGL"

    override fun render(target: GpuUiTexture, draw: (Canvas) -> Unit) =
        renderer.render((target.texture as GlTexture).glId(), target.width, target.height, draw)

    fun releaseTarget(textureId: Int) = renderer.releaseTarget(textureId)

    override fun close() = renderer.close()
}

private class VulkanBackend(handles: VulkanHandles) : GpuSkijaBackend {
    private val renderer = VulkanSkijaRenderer(handles)
    override val name = "Vulkan"

    override fun render(target: GpuUiTexture, draw: (Canvas) -> Unit) =
        renderer.render((target.texture as VulkanGpuTexture).vkImage(), target.width, target.height, draw)

    override fun close() = renderer.close()
}

internal object SkijaGpu {
    private sealed interface State {
        data object Unprobed : State
        data class Active(val backend: GpuSkijaBackend) : State
        data object Unavailable : State
    }

    private val logger = LoggerFactory.getLogger(SkijaGpu::class.java)
    private var state: State = State.Unprobed

    fun backend(): GpuSkijaBackend? {
        RenderSystem.assertOnRenderThread()
        val current = state
        if (current is State.Active) return current.backend
        if (current is State.Unavailable) return null
        return try {
            probe()?.also { state = State.Active(it) } ?: run {
                state = State.Unavailable
                null
            }
        } catch (failure: RuntimeException) {
            disable(failure)
            null
        } catch (failure: LinkageError) {
            disable(failure)
            null
        }
    }

    fun disable(failure: Throwable) {
        RenderSystem.assertOnRenderThread()
        closeBackend(State.Unavailable)?.let(failure::addSuppressed)
        logger.warn("GPU UI rendering failed, falling back to CPU rendering", failure)
    }

    fun close() {
        RenderSystem.assertOnRenderThread()
        closeBackend(State.Unprobed)?.let { logger.warn("Could not release GPU UI renderer", it) }
    }

    fun releaseGlTarget(textureId: Int) {
        RenderSystem.assertOnRenderThread()
        ((state as? State.Active)?.backend as? GlBackend)?.releaseTarget(textureId)
    }

    private fun closeBackend(next: State): Throwable? {
        val current = state as? State.Active
        state = next
        if (current == null) return null
        return try {
            current.backend.close()
            null
        } catch (failure: RuntimeException) {
            failure
        } catch (failure: LinkageError) {
            failure
        }
    }

    private fun probe(): GpuSkijaBackend? {
        val device = RenderSystem.getDevice()
        return when (val name = device.deviceInfo.backendName()) {
            "OpenGL" -> GlBackend()
            "Vulkan" -> VulkanBackend(vulkanHandles(device))
            else -> {
                logger.info("GPU UI rendering not supported on the {} backend, using CPU rendering", name)
                null
            }
        }
    }

    private fun vulkanHandles(device: Any): VulkanHandles {
        val vulkan = backendOf(device) as? VulkanDevice ?: error("Vulkan backend is not a VulkanDevice")
        val instance = vulkan.instance().vkInstance()
        val queue = vulkan.graphicsQueue()
        return VulkanHandles(instance, vulkan.vkDevice(), queue.vkQueue(), queue.queueFamilyIndex(), instance.capabilities.apiVersion)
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
