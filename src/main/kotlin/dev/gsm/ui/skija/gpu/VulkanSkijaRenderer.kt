package dev.gsm.ui.skija.gpu

import com.mojang.blaze3d.GpuDeviceLossException
import com.mojang.blaze3d.vulkan.VulkanConst
import com.mojang.blaze3d.vulkan.VulkanDevice
import com.mojang.blaze3d.vulkan.VulkanGpuTexture
import io.github.humbleui.skija.BackendRenderTarget
import io.github.humbleui.skija.Canvas
import io.github.humbleui.skija.ColorType
import io.github.humbleui.skija.DirectContext
import io.github.humbleui.skija.Surface
import io.github.humbleui.skija.SurfaceOrigin
import org.lwjgl.system.MemoryStack
import org.lwjgl.vulkan.VK
import org.lwjgl.vulkan.VK10
import org.lwjgl.vulkan.VkCommandBuffer
import org.lwjgl.vulkan.VkCommandBufferAllocateInfo
import org.lwjgl.vulkan.VkCommandBufferBeginInfo
import org.lwjgl.vulkan.VkCommandPoolCreateInfo
import org.lwjgl.vulkan.VkDevice
import org.lwjgl.vulkan.VkFenceCreateInfo
import org.lwjgl.vulkan.VkImageMemoryBarrier
import org.lwjgl.vulkan.VkInstance
import org.lwjgl.vulkan.VkQueue
import org.lwjgl.vulkan.VkSubmitInfo
import java.util.IdentityHashMap

internal data class VulkanHandles(
    val instance: VkInstance,
    val device: VkDevice,
    val queue: VkQueue,
    val queueFamilyIndex: Int,
    val apiVersion: Int,
)

internal data class VulkanRenderTexture(
    val image: Long, val width: Int, val height: Int, val format: Int, val usage: Int, val mipLevels: Int, val layers: Int,
)

internal class VulkanSkijaRenderer<T : Any>(
    private val handles: VulkanHandles,
    private val describeTexture: (T) -> VulkanRenderTexture,
    private val submitTextureInitialization: () -> Unit,
) : AutoCloseable {
    private var context: DirectContext? = null
    private val targets = IdentityHashMap<T, Target>()
    private val pending = linkedSetOf<Target>()
    private var initPending = false
    private var commandPool = VK10.VK_NULL_HANDLE
    private val slots = mutableListOf<Slot>()
    private var nextSlot = 0

    fun render(texture: T, batch: Boolean, draw: (Canvas) -> Unit) {
        val skia = context ?: createContext().also { context = it }
        val current = targets[texture] ?: createTarget(skia, texture)
        if (current in pending) submit()
        val canvas = current.surface.canvas
        pending += current
        val saveCount = canvas.saveCount
        canvas.save()
        var failure: Throwable? = null
        try {
            canvas.clear(0)
            draw(canvas)
        } catch (error: Throwable) {
            failure = error
            throw error
        } finally {
            canvas.restoreToCount(saveCount)
            try {
                if (!batch && failure !is GpuDeviceLossException) submit()
            } catch (cleanup: Throwable) {
                if (failure == null) throw cleanup
                failure.addSuppressed(cleanup)
            }
        }
    }

    private fun createTarget(skia: DirectContext, texture: T): Target {
        val info = describeTexture(texture)
        require(info.width > 0 && info.height > 0) { "Render target must not be empty: ${info.width}x${info.height}" }
        val renderTarget = BackendRenderTarget.makeVulkan(
            info.width, info.height, info.image, VK10.VK_IMAGE_TILING_OPTIMAL, VK10.VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
            info.format, info.usage, 1, info.mipLevels,
        )
        val surface = try {
            checkNotNull(Surface.wrapBackendRenderTarget(skia, renderTarget, SurfaceOrigin.TOP_LEFT, ColorType.RGBA_8888, null)) {
                "Skija cannot wrap Vulkan image ${info.image}"
            }
        } catch (failure: Throwable) {
            renderTarget.close()
            throw failure
        }
        initPending = true
        return Target(info, renderTarget, surface)
            .also { targets[texture] = it }
    }

    fun releaseTarget(texture: T) {
        val current = targets[texture] ?: return
        try {
            if (current in pending) submit()
        } finally {
            targets.remove(texture)
            current.close()
        }
    }

    fun submit() {
        if (pending.isEmpty()) return
        val skia = checkNotNull(context)
        try {
            if (initPending) {
                submitTextureInitialization()
                initPending = false
            }
            val slot = acquireSlot()
            submitBarriers(slot.before, Transition.BEFORE_SKIA, VK10.VK_NULL_HANDLE)
            var failure: Throwable? = null
            try {
                skia.flush()
                if (!skia.submit(false)) {
                    vkCheck(VK10.vkQueueWaitIdle(handles.queue), "vkQueueWaitIdle")
                    error("Skija could not submit Vulkan UI commands")
                }
            } catch (error: Throwable) {
                failure = error
                throw error
            } finally {
                try {
                    if (failure !is GpuDeviceLossException) submitBarriers(slot.after, Transition.AFTER_SKIA, slot.fence)
                } catch (cleanup: Throwable) {
                    if (failure == null) throw cleanup
                    failure.addSuppressed(cleanup)
                }
            }
        } finally {
            pending.clear()
        }
    }

    private fun createContext(): DirectContext {
        val instanceProcAddr = VK.getFunctionProvider().getFunctionAddress("vkGetInstanceProcAddr")
        val deviceProcAddr = VK.getFunctionProvider().getFunctionAddress("vkGetDeviceProcAddr")
        check(instanceProcAddr != 0L && deviceProcAddr != 0L) { "Vulkan loader entry points are unavailable" }
        return DirectContext.makeVulkan(
            handles.instance.address(), handles.device.physicalDevice.address(), handles.device.address(),
            handles.queue.address(), handles.queueFamilyIndex, instanceProcAddr, deviceProcAddr, handles.apiVersion,
        )
    }

    private fun acquireSlot(): Slot {
        if (commandPool == VK10.VK_NULL_HANDLE) createSlots()
        val slot = slots[nextSlot]
        nextSlot = (nextSlot + 1) % slots.size
        val device = handles.device
        vkCheck(VK10.vkWaitForFences(device, slot.fence, true, FENCE_TIMEOUT_NANOS), "vkWaitForFences")
        return slot
    }

    private fun createSlots() {
        val device = handles.device
        MemoryStack.stackPush().use { stack ->
            val poolInfo = VkCommandPoolCreateInfo.calloc(stack)
                .`sType$Default`()
                .flags(VK10.VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT or VK10.VK_COMMAND_POOL_CREATE_TRANSIENT_BIT)
                .queueFamilyIndex(handles.queueFamilyIndex)
            val pool = stack.mallocLong(1)
            vkCheck(VK10.vkCreateCommandPool(device, poolInfo, null, pool), "vkCreateCommandPool")
            val created = pool.get(0)
            try {
                val allocateInfo = VkCommandBufferAllocateInfo.calloc(stack)
                    .`sType$Default`()
                    .commandPool(created)
                    .level(VK10.VK_COMMAND_BUFFER_LEVEL_PRIMARY)
                    .commandBufferCount(SLOT_COUNT * 2)
                val buffers = stack.mallocPointer(SLOT_COUNT * 2)
                vkCheck(VK10.vkAllocateCommandBuffers(device, allocateInfo, buffers), "vkAllocateCommandBuffers")

                val fenceInfo = VkFenceCreateInfo.calloc(stack).`sType$Default`().flags(VK10.VK_FENCE_CREATE_SIGNALED_BIT)
                val fence = stack.mallocLong(1)
                for (index in 0 until SLOT_COUNT) {
                    val before = VkCommandBuffer(buffers.get(index * 2), device)
                    val after = VkCommandBuffer(buffers.get(index * 2 + 1), device)
                    vkCheck(VK10.vkCreateFence(device, fenceInfo, null, fence), "vkCreateFence")
                    slots += Slot(before, after, fence.get(0))
                }
                commandPool = created
            } finally {
                if (commandPool == VK10.VK_NULL_HANDLE) destroySlots(created)
            }
        }
    }

    private fun submitBarriers(commandBuffer: VkCommandBuffer, transition: Transition, fence: Long) {
        MemoryStack.stackPush().use { stack ->
            vkCheck(VK10.vkResetCommandBuffer(commandBuffer, 0), "vkResetCommandBuffer")
            val begin = VkCommandBufferBeginInfo.calloc(stack)
                .`sType$Default`()
                .flags(VK10.VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT)
            vkCheck(VK10.vkBeginCommandBuffer(commandBuffer, begin), "vkBeginCommandBuffer")
            val barriers = VkImageMemoryBarrier.calloc(pending.size, stack)
            pending.forEachIndexed { index, target ->
                barriers[index]
                    .`sType$Default`()
                    .srcAccessMask(transition.srcAccess)
                    .dstAccessMask(transition.dstAccess)
                    .oldLayout(transition.oldLayout)
                    .newLayout(transition.newLayout)
                    .srcQueueFamilyIndex(VK10.VK_QUEUE_FAMILY_IGNORED)
                    .dstQueueFamilyIndex(VK10.VK_QUEUE_FAMILY_IGNORED)
                    .image(target.info.image)
                    .subresourceRange()
                    .aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(0)
                    .levelCount(target.info.mipLevels)
                    .baseArrayLayer(0)
                    .layerCount(target.info.layers)
            }
            VK10.vkCmdPipelineBarrier(commandBuffer, transition.srcStage, transition.dstStage, 0, null, null, barriers)
            vkCheck(VK10.vkEndCommandBuffer(commandBuffer), "vkEndCommandBuffer")
            val submit = VkSubmitInfo.calloc(stack)
                .`sType$Default`()
                .pCommandBuffers(stack.pointers(commandBuffer))
            if (fence != VK10.VK_NULL_HANDLE) vkCheck(VK10.vkResetFences(handles.device, fence), "vkResetFences")
            vkCheck(VK10.vkQueueSubmit(handles.queue, submit, fence), "vkQueueSubmit")
        }
    }

    override fun close() = close(abandon = false)

    fun close(abandon: Boolean) {
        val skia = context
        if (skia == null && commandPool == VK10.VK_NULL_HANDLE) return
        try {
            if (!abandon) submit()
        } finally {
            val pool = commandPool
            val waited = VK10.vkQueueWaitIdle(handles.queue)
            pending.clear()
            context = null
            commandPool = VK10.VK_NULL_HANDLE
            try {
                skia.use {
                    if (abandon || waited != VK10.VK_SUCCESS) it?.abandon()
                    targets.values.forEach { target -> target.close() }
                    targets.clear()
                }
            } finally {
                destroySlots(pool)
            }
            if (waited != VK10.VK_ERROR_DEVICE_LOST) vkCheck(waited, "vkQueueWaitIdle")
        }
    }

    private fun destroySlots(pool: Long) {
        val device = handles.device
        for (slot in slots) VK10.vkDestroyFence(device, slot.fence, null)
        slots.clear()
        nextSlot = 0
        if (pool != VK10.VK_NULL_HANDLE) VK10.vkDestroyCommandPool(device, pool, null)
    }

    private class Slot(val before: VkCommandBuffer, val after: VkCommandBuffer, val fence: Long)

    private class Target(
        val info: VulkanRenderTexture,
        val renderTarget: BackendRenderTarget, val surface: Surface,
    ) : AutoCloseable {
        override fun close() = renderTarget.use { surface.close() }
    }

    private enum class Transition(
        val oldLayout: Int,
        val newLayout: Int,
        val srcStage: Int,
        val srcAccess: Int,
        val dstStage: Int,
        val dstAccess: Int,
    ) {
        BEFORE_SKIA(
            VK10.VK_IMAGE_LAYOUT_GENERAL, VK10.VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
            VK10.VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK10.VK_ACCESS_MEMORY_WRITE_BIT,
            VK10.VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT,
            VK10.VK_ACCESS_COLOR_ATTACHMENT_READ_BIT or VK10.VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT,
        ),
        AFTER_SKIA(
            VK10.VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, VK10.VK_IMAGE_LAYOUT_GENERAL,
            VK10.VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, VK10.VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT,
            VK10.VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK10.VK_ACCESS_MEMORY_READ_BIT or VK10.VK_ACCESS_MEMORY_WRITE_BIT,
        ),
    }

    companion object {
        fun forBackend(backend: VulkanDevice): VulkanSkijaRenderer<VulkanGpuTexture> {
            val instance = backend.instance().vkInstance()
            val queue = backend.graphicsQueue()
            val handles = VulkanHandles(instance, backend.vkDevice(), queue.vkQueue(), queue.queueFamilyIndex(), instance.capabilities.apiVersion)
            return VulkanSkijaRenderer(handles, describeTexture = { texture ->
                val format = texture.format
                VulkanRenderTexture(
                    texture.vkImage(), texture.getWidth(0), texture.getHeight(0), VulkanConst.toVk(format),
                    VulkanConst.textureUsageToVk(texture.usage(), format), texture.mipLevels, texture.depthOrLayers,
                )
            }, submitTextureInitialization = { backend.createCommandEncoder().submit() })
        }

        private const val SLOT_COUNT = 3
        private const val FENCE_TIMEOUT_NANOS = 5_000_000_000L
        private fun vkCheck(result: Int, call: String) {
            if (result == VK10.VK_ERROR_DEVICE_LOST) throw GpuDeviceLossException("$call failed: Vulkan device lost")
            check(result == VK10.VK_SUCCESS) { "$call failed with VkResult $result" }
        }
    }
}
