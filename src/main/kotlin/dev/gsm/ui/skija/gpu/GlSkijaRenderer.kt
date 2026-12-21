package dev.gsm.ui.skija.gpu

import io.github.humbleui.skija.BackendRenderTarget
import io.github.humbleui.skija.Canvas
import io.github.humbleui.skija.ColorType
import io.github.humbleui.skija.DirectContext
import io.github.humbleui.skija.Picture
import io.github.humbleui.skija.PictureRecorder
import io.github.humbleui.skija.Surface
import io.github.humbleui.skija.SurfaceOrigin
import io.github.humbleui.types.Rect
import org.lwjgl.opengl.GL
import org.lwjgl.opengl.GL11C
import org.lwjgl.opengl.GL12C
import org.lwjgl.opengl.GL13C
import org.lwjgl.opengl.GL14C
import org.lwjgl.opengl.GL15C
import org.lwjgl.opengl.GL20C
import org.lwjgl.opengl.GL21C
import org.lwjgl.opengl.GL30C
import org.lwjgl.opengl.GL31C
import org.lwjgl.opengl.GL32C
import org.lwjgl.opengl.GL33C
import org.lwjgl.opengl.GL43C
import org.lwjgl.system.MemoryStack
import java.nio.ByteBuffer
import java.util.IdentityHashMap

internal class GlSkijaRenderer<T : Any> : AutoCloseable {
    private var context: DirectContext? = null
    private val targets = IdentityHashMap<T, GlTarget>()
    private val deferred = IdentityHashMap<T, DeferredDraw>()

    fun render(texture: T, textureId: Int, width: Int, height: Int, batch: Boolean = false, draw: (Canvas) -> Unit) {
        require(width > 0 && height > 0) { "Render target must not be empty: ${width}x$height" }
        if (batch) {
            val picture = PictureRecorder().use { recorder ->
                val canvas = recorder.beginRecording(Rect.makeWH(width.toFloat(), height.toFloat()))
                draw(canvas)
                recorder.finishRecordingAsPicture()
            }
            deferred.put(texture, DeferredDraw(textureId, width, height, picture))?.close()
            return
        }
        val saved = GlStateSnapshot.capture()
        try {
            val skia = context ?: DirectContext.makeGL().also { context = it }
            GlStateSnapshot.neutralize()
            skia.resetGLAll()
            val current = targetFor(skia, texture, textureId, width, height)
            val canvas = current.surface.canvas
            canvas.clear(0)
            val saveCount = canvas.saveCount
            canvas.save()
            try {
                draw(canvas)
            } finally {
                canvas.restoreToCount(saveCount)
            }
            skia.flushAndSubmit(current.surface, false)
        } finally {
            saved.restore()
        }
    }

    fun flushBatch() {
        if (deferred.isEmpty()) return
        val draws = deferred.toList()
        deferred.clear()
        try {
            val saved = GlStateSnapshot.capture()
            try {
                val skia = context ?: DirectContext.makeGL().also { context = it }
                GlStateSnapshot.neutralize()
                skia.resetGLAll()
                for ((texture, pending) in draws) {
                    val canvas = targetFor(skia, texture, pending.textureId, pending.width, pending.height).surface.canvas
                    canvas.clear(0)
                    canvas.drawPicture(pending.picture)
                }
                skia.flushAndSubmit(false)
            } finally {
                saved.restore()
            }
        } finally {
            draws.forEach { it.second.close() }
        }
    }

    private fun discardDeferred() {
        deferred.values.forEach(DeferredDraw::close)
        deferred.clear()
    }

    private fun targetFor(skia: DirectContext, texture: T, textureId: Int, width: Int, height: Int): GlTarget =
        targets[texture]?.takeIf { it.textureId == textureId && it.width == width && it.height == height } ?: run {
            targets.remove(texture)?.close()
            GlTarget.create(skia, textureId, width, height).also { targets[texture] = it }
        }

    fun releaseTarget(texture: T) {
        deferred.remove(texture)?.close()
        if (texture !in targets) return
        val saved = GlStateSnapshot.capture()
        try {
            targets.remove(texture)?.close()
        } finally {
            saved.restore()
        }
    }

    fun abandon() {
        discardDeferred()
        val skia = context
        context = null
        skia.use {
            it?.abandon()
            releaseTargets(GlTarget::releaseSkija)
        }
    }

    override fun close() {
        discardDeferred()
        val skia = context
        val saved = if (skia != null || targets.isNotEmpty()) GlStateSnapshot.capture() else null
        context = null
        try {
            skia.use { releaseTargets(GlTarget::close) }
        } finally {
            saved?.restore()
        }
    }

    private fun releaseTargets(release: (GlTarget) -> Unit) {
        val iterator = targets.values.iterator()
        var failure: Throwable? = null
        while (iterator.hasNext()) {
            val target = iterator.next()
            iterator.remove()
            try {
                release(target)
            } catch (error: Throwable) {
                if (failure == null) failure = error
                else if (failure !== error) failure.addSuppressed(error)
            }
        }
        failure?.let { throw it }
    }

    private class DeferredDraw(val textureId: Int, val width: Int, val height: Int, val picture: Picture) : AutoCloseable {
        override fun close() = picture.close()
    }

    private class GlTarget(
        val textureId: Int,
        val width: Int,
        val height: Int,
        private val framebuffer: Int,
        private val stencil: Int,
        private val renderTarget: BackendRenderTarget,
        val surface: Surface,
    ) : AutoCloseable {
        override fun close() {
            try {
                releaseSkija()
            } finally {
                deleteAttachments(framebuffer, stencil)
            }
        }

        fun releaseSkija() = renderTarget.use { surface.close() }

        companion object {
            fun create(skia: DirectContext, textureId: Int, width: Int, height: Int): GlTarget {
                val framebuffer = GL30C.glGenFramebuffers()
                var stencil = 0
                var ready = false
                try {
                    stencil = GL30C.glGenRenderbuffers()
                    GL30C.glBindRenderbuffer(GL30C.GL_RENDERBUFFER, stencil)
                    GL30C.glRenderbufferStorage(GL30C.GL_RENDERBUFFER, GL30C.GL_STENCIL_INDEX8, width, height)
                    GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer)
                    GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D, textureId, 0)
                    GL30C.glFramebufferRenderbuffer(GL30C.GL_FRAMEBUFFER, GL30C.GL_STENCIL_ATTACHMENT, GL30C.GL_RENDERBUFFER, stencil)
                    val status = GL30C.glCheckFramebufferStatus(GL30C.GL_FRAMEBUFFER)
                    check(status == GL30C.GL_FRAMEBUFFER_COMPLETE) { "Skija framebuffer incomplete: 0x${status.toString(16)}" }
                    val renderTarget = BackendRenderTarget.makeGL(width, height, 0, STENCIL_BITS, framebuffer, GL11C.GL_RGBA8)
                    val surface = try {
                        checkNotNull(Surface.wrapBackendRenderTarget(skia, renderTarget, SurfaceOrigin.TOP_LEFT, ColorType.RGBA_8888, null)) {
                            "Skija cannot wrap GL texture $textureId"
                        }
                    } catch (failure: Throwable) {
                        try {
                            renderTarget.close()
                        } catch (cleanup: Throwable) {
                            failure.addSuppressed(cleanup)
                        }
                        throw failure
                    }
                    return GlTarget(textureId, width, height, framebuffer, stencil, renderTarget, surface).also { ready = true }
                } finally {
                    if (!ready) deleteAttachments(framebuffer, stencil)
                }
            }

            private fun deleteAttachments(framebuffer: Int, stencil: Int) {
                try {
                    GL30C.glDeleteFramebuffers(framebuffer)
                } finally {
                    if (stencil != 0) GL30C.glDeleteRenderbuffers(stencil)
                }
            }

            private const val STENCIL_BITS = 8
        }
    }
}

internal class GlStateSnapshot private constructor(
    private val drawFramebuffer: Int,
    private val readFramebuffer: Int,
    private val viewport: IntArray,
    private val scissorBox: IntArray,
    private val program: Int,
    private val vertexArray: Int,
    private val activeTexture: Int,
    private val textures: IntArray,
    private val outputs: List<DrawBufferOutput>,
    private val blendFunction: BlendFunction,
    private val capabilities: BooleanArray,
    private val depthWrite: Boolean,
) {
    fun restore() {
        GL30C.glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, drawFramebuffer)
        GL30C.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, readFramebuffer)
        GL11C.glViewport(viewport[0], viewport[1], viewport[2], viewport[3])
        GL11C.glScissor(scissorBox[0], scissorBox[1], scissorBox[2], scissorBox[3])
        GL30C.glBindRenderbuffer(GL30C.GL_RENDERBUFFER, 0)
        GL20C.glUseProgram(program)
        GL30C.glBindVertexArray(vertexArray)
        unboundBuffers.forEach { GL15C.glBindBuffer(it, 0) }
        textures.forEachIndexed { unit, texture ->
            GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + unit)
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, texture)
            GL33C.glBindSampler(unit, 0)
        }
        GL13C.glActiveTexture(activeTexture)
        outputs.forEach(DrawBufferOutput::apply)
        blendFunction.apply()
        GL14C.glBlendColor(0f, 0f, 0f, 0f)
        trackedCapabilities.forEachIndexed { index, capability -> setEnabled(capability, capabilities[index]) }
        GL11C.glDepthMask(depthWrite)
        resetUntrackedState()
    }

    companion object {
        private const val TRACKED_TEXTURE_UNITS = 12
        private const val TRACKED_DRAW_BUFFERS = 8

        private val trackedCapabilities = intArrayOf(
            GL11C.GL_SCISSOR_TEST, GL11C.GL_DEPTH_TEST, GL11C.GL_CULL_FACE, GL11C.GL_POLYGON_OFFSET_FILL, GL11C.GL_COLOR_LOGIC_OP,
        )

        private val disabledByDefault = intArrayOf(
            GL11C.GL_STENCIL_TEST, GL11C.GL_POLYGON_OFFSET_LINE, GL11C.GL_POLYGON_OFFSET_POINT, GL30C.GL_FRAMEBUFFER_SRGB,
            GL13C.GL_SAMPLE_ALPHA_TO_COVERAGE, GL13C.GL_SAMPLE_ALPHA_TO_ONE, GL13C.GL_SAMPLE_COVERAGE, GL32C.GL_SAMPLE_MASK,
            GL32C.GL_DEPTH_CLAMP, GL31C.GL_PRIMITIVE_RESTART, GL11C.GL_LINE_SMOOTH, GL11C.GL_POLYGON_SMOOTH, GL30C.GL_RASTERIZER_DISCARD,
        )

        private val enabledByDefault = intArrayOf(GL11C.GL_DITHER, GL13C.GL_MULTISAMPLE)

        private val enabledByMinecraft = intArrayOf(GL32C.GL_TEXTURE_CUBE_MAP_SEAMLESS, GL32C.GL_PROGRAM_POINT_SIZE)

        private val unboundBuffers = intArrayOf(
            GL15C.GL_ARRAY_BUFFER, GL21C.GL_PIXEL_PACK_BUFFER, GL21C.GL_PIXEL_UNPACK_BUFFER, GL31C.GL_UNIFORM_BUFFER,
            GL31C.GL_COPY_READ_BUFFER, GL31C.GL_COPY_WRITE_BUFFER, GL31C.GL_TEXTURE_BUFFER, GL30C.GL_TRANSFORM_FEEDBACK_BUFFER,
        )

        private val pixelStoreDefaults = linkedMapOf(
            GL11C.GL_UNPACK_ALIGNMENT to 4, GL11C.GL_UNPACK_ROW_LENGTH to 0, GL11C.GL_UNPACK_SKIP_PIXELS to 0,
            GL11C.GL_UNPACK_SKIP_ROWS to 0, GL12C.GL_UNPACK_IMAGE_HEIGHT to 0, GL12C.GL_UNPACK_SKIP_IMAGES to 0,
            GL11C.GL_UNPACK_SWAP_BYTES to 0, GL11C.GL_UNPACK_LSB_FIRST to 0,
            GL11C.GL_PACK_ALIGNMENT to 4, GL11C.GL_PACK_ROW_LENGTH to 0, GL11C.GL_PACK_SKIP_PIXELS to 0,
            GL11C.GL_PACK_SKIP_ROWS to 0, GL12C.GL_PACK_IMAGE_HEIGHT to 0, GL12C.GL_PACK_SKIP_IMAGES to 0,
            GL11C.GL_PACK_SWAP_BYTES to 0, GL11C.GL_PACK_LSB_FIRST to 0,
        )

        private fun primitiveRestartFixedIndex(): Boolean = GL.getCapabilities().OpenGL43

        fun neutralize() {
            trackedCapabilities.forEach(GL11C::glDisable)
            disabledByDefault.forEach(GL11C::glDisable)
            enabledByMinecraft.forEach(GL11C::glDisable)
            if (primitiveRestartFixedIndex()) GL11C.glDisable(GL43C.GL_PRIMITIVE_RESTART_FIXED_INDEX)
            enabledByDefault.forEach(GL11C::glEnable)
            GL11C.glDisable(GL11C.GL_BLEND)
            GL11C.glColorMask(true, true, true, true)
            GL11C.glDepthMask(true)
            GL11C.glPolygonMode(GL11C.GL_FRONT_AND_BACK, GL11C.GL_FILL)
            GL11C.glFrontFace(GL11C.GL_CCW)
            GL11C.glStencilMask(-1)
            GL15C.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, 0)
            GL15C.glBindBuffer(GL21C.GL_PIXEL_PACK_BUFFER, 0)
            pixelStoreDefaults.forEach { (parameter, value) -> GL11C.glPixelStorei(parameter, value) }
        }

        private fun resetUntrackedState() {
            disabledByDefault.forEach(GL11C::glDisable)
            if (primitiveRestartFixedIndex()) GL11C.glDisable(GL43C.GL_PRIMITIVE_RESTART_FIXED_INDEX)
            enabledByDefault.forEach(GL11C::glEnable)
            enabledByMinecraft.forEach(GL11C::glEnable)
            GL11C.glPolygonMode(GL11C.GL_FRONT_AND_BACK, GL11C.GL_FILL)
            GL11C.glFrontFace(GL11C.GL_CCW)
            GL11C.glLineWidth(1f)
            GL11C.glClearColor(0f, 0f, 0f, 0f)
            GL11C.glClearStencil(0)
            GL20C.glStencilFuncSeparate(GL11C.GL_FRONT_AND_BACK, GL11C.GL_ALWAYS, 0, -1)
            GL20C.glStencilOpSeparate(GL11C.GL_FRONT_AND_BACK, GL11C.GL_KEEP, GL11C.GL_KEEP, GL11C.GL_KEEP)
            GL11C.glStencilMask(-1)
            pixelStoreDefaults.forEach { (parameter, value) -> GL11C.glPixelStorei(parameter, value) }
        }

        fun capture(): GlStateSnapshot {
            val activeTexture = GL11C.glGetInteger(GL13C.GL_ACTIVE_TEXTURE)
            val textures = try {
                IntArray(TRACKED_TEXTURE_UNITS) { unit ->
                    GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + unit)
                    GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D)
                }
            } finally {
                GL13C.glActiveTexture(activeTexture)
            }
            return GlStateSnapshot(
                drawFramebuffer = GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING),
                readFramebuffer = GL11C.glGetInteger(GL30C.GL_READ_FRAMEBUFFER_BINDING),
                viewport = IntArray(4).also { GL11C.glGetIntegerv(GL11C.GL_VIEWPORT, it) },
                scissorBox = IntArray(4).also { GL11C.glGetIntegerv(GL11C.GL_SCISSOR_BOX, it) },
                program = GL11C.glGetInteger(GL20C.GL_CURRENT_PROGRAM),
                vertexArray = GL11C.glGetInteger(GL30C.GL_VERTEX_ARRAY_BINDING),
                activeTexture = activeTexture,
                textures = textures,
                outputs = MemoryStack.stackPush().use { stack ->
                    val scratch = stack.malloc(4)
                    List(TRACKED_DRAW_BUFFERS) { DrawBufferOutput.read(it, scratch) }
                },
                blendFunction = BlendFunction.read(),
                capabilities = BooleanArray(trackedCapabilities.size) { GL11C.glIsEnabled(trackedCapabilities[it]) },
                depthWrite = GL11C.glGetBoolean(GL11C.GL_DEPTH_WRITEMASK),
            )
        }
    }
}

private fun setEnabled(capability: Int, enabled: Boolean) {
    if (enabled) GL11C.glEnable(capability) else GL11C.glDisable(capability)
}

private class DrawBufferOutput(
    val index: Int,
    val blendEnabled: Boolean,
    val writeRed: Boolean,
    val writeGreen: Boolean,
    val writeBlue: Boolean,
    val writeAlpha: Boolean,
) {
    fun apply() {
        if (blendEnabled) GL30C.glEnablei(GL11C.GL_BLEND, index) else GL30C.glDisablei(GL11C.GL_BLEND, index)
        GL30C.glColorMaski(index, writeRed, writeGreen, writeBlue, writeAlpha)
    }

    companion object {
        fun read(index: Int, scratch: ByteBuffer): DrawBufferOutput {
            GL30C.glGetBooleani_v(GL11C.GL_COLOR_WRITEMASK, index, scratch)
            return DrawBufferOutput(
                index = index,
                blendEnabled = GL30C.glIsEnabledi(GL11C.GL_BLEND, index),
                writeRed = scratch.get(0).toInt() != 0,
                writeGreen = scratch.get(1).toInt() != 0,
                writeBlue = scratch.get(2).toInt() != 0,
                writeAlpha = scratch.get(3).toInt() != 0,
            )
        }
    }
}

private class BlendFunction(
    val sourceRgb: Int,
    val destinationRgb: Int,
    val sourceAlpha: Int,
    val destinationAlpha: Int,
    val equationRgb: Int,
    val equationAlpha: Int,
) {
    fun apply() {
        GL14C.glBlendFuncSeparate(sourceRgb, destinationRgb, sourceAlpha, destinationAlpha)
        GL20C.glBlendEquationSeparate(equationRgb, equationAlpha)
    }

    companion object {
        fun read() = BlendFunction(
            sourceRgb = GL11C.glGetInteger(GL14C.GL_BLEND_SRC_RGB),
            destinationRgb = GL11C.glGetInteger(GL14C.GL_BLEND_DST_RGB),
            sourceAlpha = GL11C.glGetInteger(GL14C.GL_BLEND_SRC_ALPHA),
            destinationAlpha = GL11C.glGetInteger(GL14C.GL_BLEND_DST_ALPHA),
            equationRgb = GL11C.glGetInteger(GL20C.GL_BLEND_EQUATION_RGB),
            equationAlpha = GL11C.glGetInteger(GL20C.GL_BLEND_EQUATION_ALPHA),
        )
    }
}
