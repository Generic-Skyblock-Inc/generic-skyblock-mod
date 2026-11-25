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
import com.mojang.blaze3d.systems.RenderSystem
import io.github.humbleui.skija.Canvas
import net.minecraft.client.renderer.texture.AbstractTexture
import org.slf4j.LoggerFactory

internal class GpuUiTexture(label: String, val width: Int, val height: Int) : AbstractTexture() {
    init {
        val device = RenderSystem.getDevice()
        val created = device.createTexture(label, USAGE, GpuFormat.RGBA8_UNORM, width, height, 1, 1)
        texture = created
        textureView = device.createTextureView(created)
        sampler = RenderSystem.getSamplerCache().getRepeat(FilterMode.NEAREST)
    }

    private companion object {
        const val USAGE = GpuTexture.USAGE_COPY_DST or GpuTexture.USAGE_COPY_SRC or
            GpuTexture.USAGE_TEXTURE_BINDING or GpuTexture.USAGE_RENDER_ATTACHMENT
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

    val activeBackendName: String? get() = (state as? State.Active)?.backend?.name

    fun backend(): GpuSkijaBackend? {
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
        logger.warn("GPU UI rendering failed, falling back to CPU rendering", failure)
        closeBackend()
        state = State.Unavailable
    }

    fun close() {
        closeBackend()
        state = State.Unprobed
    }

    private fun closeBackend() {
        val current = state as? State.Active ?: return
        state = State.Unprobed
        try {
            current.backend.close()
        } catch (failure: RuntimeException) {
            logger.warn("Could not release GPU UI renderer", failure)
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
