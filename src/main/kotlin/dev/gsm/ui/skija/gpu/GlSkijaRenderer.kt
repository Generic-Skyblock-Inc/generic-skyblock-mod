package dev.gsm.ui.skija.gpu

import io.github.humbleui.skija.BackendRenderTarget
import io.github.humbleui.skija.Canvas
import io.github.humbleui.skija.ColorType
import io.github.humbleui.skija.DirectContext
import io.github.humbleui.skija.Surface
import io.github.humbleui.skija.SurfaceOrigin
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
import org.lwjgl.opengl.GL40C
import org.lwjgl.opengl.GL43C
import org.lwjgl.system.MemoryStack

internal class GlSkijaRenderer : AutoCloseable {
    private var context: DirectContext? = null
    private var target: GlTarget? = null

    fun render(textureId: Int, width: Int, height: Int, draw: (Canvas) -> Unit) {
        require(width > 0 && height > 0) { "Render target must not be empty: ${width}x$height" }
        val saved = GlStateSnapshot.capture()
        try {
            val skia = context ?: DirectContext.makeGL().also { context = it }
            GlStateSnapshot.neutralize()
            skia.resetGLAll()
            val current = targetFor(skia, textureId, width, height)
            val canvas = current.surface.canvas
            canvas.clear(0)
            canvas.save()
            try {
                draw(canvas)
            } finally {
                canvas.restore()
            }
            skia.flushAndSubmit(current.surface, false)
        } finally {
            saved.restore()
        }
    }

    private fun targetFor(skia: DirectContext, textureId: Int, width: Int, height: Int): GlTarget =
        target?.takeIf { it.textureId == textureId && it.width == width && it.height == height } ?: run {
            target?.close()
            target = null
            GlTarget.create(skia, textureId, width, height).also { target = it }
        }

    override fun close() {
        val skia = context
        val saved = if (skia != null || target != null) GlStateSnapshot.capture() else null
        try {
            target?.close()
            target = null
            skia?.close()
            context = null
        } finally {
            saved?.restore()
        }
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
            surface.close()
            renderTarget.close()
            GL30C.glDeleteFramebuffers(framebuffer)
            GL30C.glDeleteRenderbuffers(stencil)
        }

        companion object {
            fun create(skia: DirectContext, textureId: Int, width: Int, height: Int): GlTarget {
                val framebuffer = GL30C.glGenFramebuffers()
                val stencil = GL30C.glGenRenderbuffers()
                try {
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
                    } catch (failure: RuntimeException) {
                        renderTarget.close()
                        throw failure
                    }
                    return GlTarget(textureId, width, height, framebuffer, stencil, renderTarget, surface)
                } catch (failure: RuntimeException) {
                    GL30C.glDeleteFramebuffers(framebuffer)
                    GL30C.glDeleteRenderbuffers(stencil)
                    throw failure
                }
            }

            private const val STENCIL_BITS = 8
        }
    }
}

private class GlStateSnapshot private constructor(
    private val drawFramebuffer: Int,
    private val readFramebuffer: Int,
    private val renderbuffer: Int,
    private val program: Int,
    private val vertexArray: Int,
    private val elementBuffer: Int,
    private val bufferBindings: IntArray,
    private val activeTexture: Int,
    private val textures2d: IntArray,
    private val samplers: IntArray,
    private val enabled: BooleanArray,
    private val blendEnabled: BooleanArray,
    private val blendFuncs: IntArray,
    private val blendEquations: IntArray,
    private val blendColor: FloatArray,
    private val colorMasks: BooleanArray,
    private val clearColor: FloatArray,
    private val clearStencil: Int,
    private val clearDepth: Double,
    private val viewport: IntArray,
    private val scissorBox: IntArray,
    private val depthMask: Boolean,
    private val depthFunc: Int,
    private val cullFace: Int,
    private val frontFace: Int,
    private val polygonOffset: FloatArray,
    private val logicOp: Int,
    private val stencilFront: IntArray,
    private val stencilBack: IntArray,
    private val polygonMode: Int,
    private val primitiveRestartIndex: Int,
    private val pixelStore: IntArray,
) {
    fun restore() {
        GL30C.glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, drawFramebuffer)
        GL30C.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, readFramebuffer)
        GL30C.glBindRenderbuffer(GL30C.GL_RENDERBUFFER, renderbuffer)
        GL20C.glUseProgram(program)
        GL30C.glBindVertexArray(vertexArray)
        GL15C.glBindBuffer(GL15C.GL_ELEMENT_ARRAY_BUFFER, elementBuffer)
        bufferTargets.forEachIndexed { index, target -> GL15C.glBindBuffer(target.target, bufferBindings[index]) }
        for (unit in textures2d.indices) {
            GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + unit)
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, textures2d[unit])
            GL33C.glBindSampler(unit, samplers[unit])
        }
        GL13C.glActiveTexture(activeTexture)
        trackedCapabilities().forEachIndexed { index, cap -> setEnabled(cap, enabled[index]) }
        for (buffer in blendEnabled.indices) {
            if (blendEnabled[buffer]) GL30C.glEnablei(GL11C.GL_BLEND, buffer) else GL30C.glDisablei(GL11C.GL_BLEND, buffer)
            val mask = buffer * 4
            GL30C.glColorMaski(buffer, colorMasks[mask], colorMasks[mask + 1], colorMasks[mask + 2], colorMasks[mask + 3])
        }
        if (indexedBlend()) {
            for (buffer in 0 until blendFuncs.size / 4) {
                val func = buffer * 4
                GL40C.glBlendFuncSeparatei(buffer, blendFuncs[func], blendFuncs[func + 1], blendFuncs[func + 2], blendFuncs[func + 3])
                GL40C.glBlendEquationSeparatei(buffer, blendEquations[buffer * 2], blendEquations[buffer * 2 + 1])
            }
        } else {
            GL14C.glBlendFuncSeparate(blendFuncs[0], blendFuncs[1], blendFuncs[2], blendFuncs[3])
            GL20C.glBlendEquationSeparate(blendEquations[0], blendEquations[1])
        }
        GL14C.glBlendColor(blendColor[0], blendColor[1], blendColor[2], blendColor[3])
        GL11C.glClearColor(clearColor[0], clearColor[1], clearColor[2], clearColor[3])
        GL11C.glClearStencil(clearStencil)
        GL11C.glClearDepth(clearDepth)
        GL11C.glViewport(viewport[0], viewport[1], viewport[2], viewport[3])
        GL11C.glScissor(scissorBox[0], scissorBox[1], scissorBox[2], scissorBox[3])
        GL11C.glDepthMask(depthMask)
        GL11C.glDepthFunc(depthFunc)
        GL11C.glCullFace(cullFace)
        GL11C.glFrontFace(frontFace)
        GL11C.glPolygonOffset(polygonOffset[0], polygonOffset[1])
        GL11C.glLogicOp(logicOp)
        restoreStencil(GL11C.GL_FRONT, stencilFront)
        restoreStencil(GL11C.GL_BACK, stencilBack)
        GL11C.glPolygonMode(GL11C.GL_FRONT_AND_BACK, polygonMode)
        GL31C.glPrimitiveRestartIndex(primitiveRestartIndex)
        pixelStoreParameters.forEachIndexed { index, parameter -> GL11C.glPixelStorei(parameter, pixelStore[index]) }
    }

    private fun restoreStencil(face: Int, state: IntArray) {
        GL20C.glStencilFuncSeparate(face, state[0], state[1], state[2])
        GL20C.glStencilOpSeparate(face, state[3], state[4], state[5])
        GL20C.glStencilMaskSeparate(face, state[6])
    }

    private enum class BufferTarget(val target: Int, val binding: Int) {
        ARRAY(GL15C.GL_ARRAY_BUFFER, GL15C.GL_ARRAY_BUFFER_BINDING),
        PIXEL_PACK(GL21C.GL_PIXEL_PACK_BUFFER, GL21C.GL_PIXEL_PACK_BUFFER_BINDING),
        PIXEL_UNPACK(GL21C.GL_PIXEL_UNPACK_BUFFER, GL21C.GL_PIXEL_UNPACK_BUFFER_BINDING),
        UNIFORM(GL31C.GL_UNIFORM_BUFFER, GL31C.GL_UNIFORM_BUFFER_BINDING),
        COPY_READ(GL31C.GL_COPY_READ_BUFFER, GL31C.GL_COPY_READ_BUFFER),
        COPY_WRITE(GL31C.GL_COPY_WRITE_BUFFER, GL31C.GL_COPY_WRITE_BUFFER),
        TEXTURE(GL31C.GL_TEXTURE_BUFFER, GL31C.GL_TEXTURE_BUFFER),
        TRANSFORM_FEEDBACK(GL30C.GL_TRANSFORM_FEEDBACK_BUFFER, GL30C.GL_TRANSFORM_FEEDBACK_BUFFER_BINDING),
    }

    companion object {
        private val bufferTargets = BufferTarget.entries

        private val capabilities = intArrayOf(
            GL11C.GL_SCISSOR_TEST, GL11C.GL_DEPTH_TEST, GL11C.GL_CULL_FACE, GL11C.GL_STENCIL_TEST, GL11C.GL_DITHER,
            GL11C.GL_POLYGON_OFFSET_FILL, GL11C.GL_POLYGON_OFFSET_LINE, GL11C.GL_POLYGON_OFFSET_POINT, GL11C.GL_COLOR_LOGIC_OP,
            GL30C.GL_FRAMEBUFFER_SRGB, GL13C.GL_MULTISAMPLE, GL13C.GL_SAMPLE_ALPHA_TO_COVERAGE, GL13C.GL_SAMPLE_ALPHA_TO_ONE,
            GL13C.GL_SAMPLE_COVERAGE, GL32C.GL_SAMPLE_MASK, GL32C.GL_DEPTH_CLAMP, GL31C.GL_PRIMITIVE_RESTART,
            GL32C.GL_PROGRAM_POINT_SIZE, GL11C.GL_LINE_SMOOTH, GL11C.GL_POLYGON_SMOOTH, GL30C.GL_RASTERIZER_DISCARD,
            GL32C.GL_TEXTURE_CUBE_MAP_SEAMLESS,
        )

        private val pixelStoreParameters = intArrayOf(
            GL11C.GL_UNPACK_ALIGNMENT, GL11C.GL_UNPACK_ROW_LENGTH, GL11C.GL_UNPACK_SKIP_PIXELS, GL11C.GL_UNPACK_SKIP_ROWS,
            GL12C.GL_UNPACK_IMAGE_HEIGHT, GL12C.GL_UNPACK_SKIP_IMAGES, GL11C.GL_UNPACK_SWAP_BYTES, GL11C.GL_UNPACK_LSB_FIRST,
            GL11C.GL_PACK_ALIGNMENT, GL11C.GL_PACK_ROW_LENGTH, GL11C.GL_PACK_SKIP_PIXELS, GL11C.GL_PACK_SKIP_ROWS,
            GL12C.GL_PACK_IMAGE_HEIGHT, GL12C.GL_PACK_SKIP_IMAGES, GL11C.GL_PACK_SWAP_BYTES, GL11C.GL_PACK_LSB_FIRST,
        )

        private const val MAX_TRACKED_UNITS = 32

        private fun indexedBlend() = GL.getCapabilities().OpenGL40

        private fun trackedCapabilities(): IntArray =
            if (GL.getCapabilities().OpenGL43) capabilities + GL43C.GL_PRIMITIVE_RESTART_FIXED_INDEX else capabilities

        private fun setEnabled(cap: Int, enabled: Boolean) {
            if (enabled) GL11C.glEnable(cap) else GL11C.glDisable(cap)
        }

        private fun stencil(face: Int): IntArray = if (face == GL11C.GL_FRONT) {
            intArrayOf(
                GL11C.glGetInteger(GL11C.GL_STENCIL_FUNC), GL11C.glGetInteger(GL11C.GL_STENCIL_REF),
                GL11C.glGetInteger(GL11C.GL_STENCIL_VALUE_MASK), GL11C.glGetInteger(GL11C.GL_STENCIL_FAIL),
                GL11C.glGetInteger(GL11C.GL_STENCIL_PASS_DEPTH_FAIL), GL11C.glGetInteger(GL11C.GL_STENCIL_PASS_DEPTH_PASS),
                GL11C.glGetInteger(GL11C.GL_STENCIL_WRITEMASK),
            )
        } else {
            intArrayOf(
                GL11C.glGetInteger(GL20C.GL_STENCIL_BACK_FUNC), GL11C.glGetInteger(GL20C.GL_STENCIL_BACK_REF),
                GL11C.glGetInteger(GL20C.GL_STENCIL_BACK_VALUE_MASK), GL11C.glGetInteger(GL20C.GL_STENCIL_BACK_FAIL),
                GL11C.glGetInteger(GL20C.GL_STENCIL_BACK_PASS_DEPTH_FAIL), GL11C.glGetInteger(GL20C.GL_STENCIL_BACK_PASS_DEPTH_PASS),
                GL11C.glGetInteger(GL20C.GL_STENCIL_BACK_WRITEMASK),
            )
        }

        fun neutralize() {
            trackedCapabilities().forEach(GL11C::glDisable)
            GL11C.glEnable(GL11C.GL_DITHER)
            GL11C.glEnable(GL13C.GL_MULTISAMPLE)
            for (buffer in 0 until GL11C.glGetInteger(GL20C.GL_MAX_DRAW_BUFFERS)) {
                GL30C.glDisablei(GL11C.GL_BLEND, buffer)
                GL30C.glColorMaski(buffer, true, true, true, true)
            }
            GL11C.glDepthMask(true)
            GL11C.glPolygonMode(GL11C.GL_FRONT_AND_BACK, GL11C.GL_FILL)
            GL11C.glFrontFace(GL11C.GL_CCW)
            GL11C.glStencilMask(-1)
            GL15C.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, 0)
            GL15C.glBindBuffer(GL21C.GL_PIXEL_PACK_BUFFER, 0)
            pixelStoreParameters.forEach { parameter ->
                val default = if (parameter == GL11C.GL_UNPACK_ALIGNMENT || parameter == GL11C.GL_PACK_ALIGNMENT) 4 else 0
                GL11C.glPixelStorei(parameter, default)
            }
        }

        fun capture(): GlStateSnapshot {
            val activeTexture = GL11C.glGetInteger(GL13C.GL_ACTIVE_TEXTURE)
            val units = minOf(GL11C.glGetInteger(GL20C.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS), MAX_TRACKED_UNITS)
            val textures2d = IntArray(units)
            val samplers = IntArray(units)
            for (unit in 0 until units) {
                GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + unit)
                textures2d[unit] = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D)
                samplers[unit] = GL11C.glGetInteger(GL33C.GL_SAMPLER_BINDING)
            }
            GL13C.glActiveTexture(activeTexture)

            val drawBuffers = GL11C.glGetInteger(GL20C.GL_MAX_DRAW_BUFFERS)
            val blendEnabled = BooleanArray(drawBuffers) { GL30C.glIsEnabledi(GL11C.GL_BLEND, it) }
            val colorMasks = BooleanArray(drawBuffers * 4)
            MemoryStack.stackPush().use { stack ->
                val mask = stack.malloc(4)
                for (buffer in 0 until drawBuffers) {
                    GL30C.glGetBooleani_v(GL11C.GL_COLOR_WRITEMASK, buffer, mask)
                    for (channel in 0 until 4) colorMasks[buffer * 4 + channel] = mask.get(channel).toInt() != 0
                }
            }
            val funcBuffers = if (indexedBlend()) drawBuffers else 1
            val blendFuncs = IntArray(funcBuffers * 4)
            val blendEquations = IntArray(funcBuffers * 2)
            for (buffer in 0 until funcBuffers) {
                fun query(name: Int) = if (indexedBlend()) GL30C.glGetIntegeri(name, buffer) else GL11C.glGetInteger(name)
                blendFuncs[buffer * 4] = query(GL14C.GL_BLEND_SRC_RGB)
                blendFuncs[buffer * 4 + 1] = query(GL14C.GL_BLEND_DST_RGB)
                blendFuncs[buffer * 4 + 2] = query(GL14C.GL_BLEND_SRC_ALPHA)
                blendFuncs[buffer * 4 + 3] = query(GL14C.GL_BLEND_DST_ALPHA)
                blendEquations[buffer * 2] = query(GL20C.GL_BLEND_EQUATION_RGB)
                blendEquations[buffer * 2 + 1] = query(GL20C.GL_BLEND_EQUATION_ALPHA)
            }

            return GlStateSnapshot(
                drawFramebuffer = GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING),
                readFramebuffer = GL11C.glGetInteger(GL30C.GL_READ_FRAMEBUFFER_BINDING),
                renderbuffer = GL11C.glGetInteger(GL30C.GL_RENDERBUFFER_BINDING),
                program = GL11C.glGetInteger(GL20C.GL_CURRENT_PROGRAM),
                vertexArray = GL11C.glGetInteger(GL30C.GL_VERTEX_ARRAY_BINDING),
                elementBuffer = GL11C.glGetInteger(GL15C.GL_ELEMENT_ARRAY_BUFFER_BINDING),
                bufferBindings = IntArray(bufferTargets.size) { GL11C.glGetInteger(bufferTargets[it].binding) },
                activeTexture = activeTexture,
                textures2d = textures2d,
                samplers = samplers,
                enabled = trackedCapabilities().let { caps -> BooleanArray(caps.size) { GL11C.glIsEnabled(caps[it]) } },
                blendEnabled = blendEnabled,
                blendFuncs = blendFuncs,
                blendEquations = blendEquations,
                blendColor = FloatArray(4).also { GL11C.glGetFloatv(GL14C.GL_BLEND_COLOR, it) },
                colorMasks = colorMasks,
                clearColor = FloatArray(4).also { GL11C.glGetFloatv(GL11C.GL_COLOR_CLEAR_VALUE, it) },
                clearStencil = GL11C.glGetInteger(GL11C.GL_STENCIL_CLEAR_VALUE),
                clearDepth = GL11C.glGetDouble(GL11C.GL_DEPTH_CLEAR_VALUE),
                viewport = IntArray(4).also { GL11C.glGetIntegerv(GL11C.GL_VIEWPORT, it) },
                scissorBox = IntArray(4).also { GL11C.glGetIntegerv(GL11C.GL_SCISSOR_BOX, it) },
                depthMask = GL11C.glGetBoolean(GL11C.GL_DEPTH_WRITEMASK),
                depthFunc = GL11C.glGetInteger(GL11C.GL_DEPTH_FUNC),
                cullFace = GL11C.glGetInteger(GL11C.GL_CULL_FACE_MODE),
                frontFace = GL11C.glGetInteger(GL11C.GL_FRONT_FACE),
                polygonOffset = floatArrayOf(GL11C.glGetFloat(GL11C.GL_POLYGON_OFFSET_FACTOR), GL11C.glGetFloat(GL11C.GL_POLYGON_OFFSET_UNITS)),
                logicOp = GL11C.glGetInteger(GL11C.GL_LOGIC_OP_MODE),
                stencilFront = stencil(GL11C.GL_FRONT),
                stencilBack = stencil(GL11C.GL_BACK),
                polygonMode = IntArray(2).also { GL11C.glGetIntegerv(GL11C.GL_POLYGON_MODE, it) }[0],
                primitiveRestartIndex = GL11C.glGetInteger(GL31C.GL_PRIMITIVE_RESTART_INDEX),
                pixelStore = IntArray(pixelStoreParameters.size) { GL11C.glGetInteger(pixelStoreParameters[it]) },
            )
        }
    }
}
