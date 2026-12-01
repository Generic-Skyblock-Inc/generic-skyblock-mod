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
import java.nio.ByteBuffer
import java.util.IdentityHashMap

internal class GlSkijaRenderer<T : Any> : AutoCloseable {
    private var context: DirectContext? = null
    private val targets = IdentityHashMap<T, GlTarget>()

    fun render(texture: T, textureId: Int, width: Int, height: Int, draw: (Canvas) -> Unit) {
        require(width > 0 && height > 0) { "Render target must not be empty: ${width}x$height" }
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

    private fun targetFor(skia: DirectContext, texture: T, textureId: Int, width: Int, height: Int): GlTarget =
        targets[texture]?.takeIf { it.textureId == textureId && it.width == width && it.height == height } ?: run {
            targets.remove(texture)?.close()
            GlTarget.create(skia, textureId, width, height).also { targets[texture] = it }
        }

    fun releaseTarget(texture: T) {
        if (texture !in targets) return
        val saved = GlStateSnapshot.capture()
        try {
            targets.remove(texture)?.close()
        } finally {
            saved.restore()
        }
    }

    fun abandon() {
        val skia = context
        context = null
        skia.use {
            it?.abandon()
            releaseTargets(GlTarget::releaseSkija)
        }
    }

    override fun close() {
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

private class GlStateSnapshot private constructor(
    private val objects: BoundObjects,
    private val textures: TextureBindings,
    private val capabilities: Map<Int, Boolean>,
    private val blending: BlendingState,
    private val clearValues: ClearValues,
    private val raster: RasterState,
    private val stencilFaces: List<StencilFaceState>,
    private val pixelStore: Map<Int, Int>,
) {
    fun restore() {
        objects.apply()
        textures.apply()
        capabilities.forEach { (capability, enabled) -> setEnabled(capability, enabled) }
        blending.apply()
        clearValues.apply()
        raster.apply()
        stencilFaces.forEach(StencilFaceState::apply)
        pixelStore.forEach { (parameter, value) -> GL11C.glPixelStorei(parameter, value) }
    }

    companion object {
        private val trackedCapabilities = intArrayOf(
            GL11C.GL_SCISSOR_TEST, GL11C.GL_DEPTH_TEST, GL11C.GL_CULL_FACE, GL11C.GL_STENCIL_TEST, GL11C.GL_DITHER,
            GL11C.GL_POLYGON_OFFSET_FILL, GL11C.GL_POLYGON_OFFSET_LINE, GL11C.GL_POLYGON_OFFSET_POINT, GL11C.GL_COLOR_LOGIC_OP,
            GL30C.GL_FRAMEBUFFER_SRGB, GL13C.GL_MULTISAMPLE, GL13C.GL_SAMPLE_ALPHA_TO_COVERAGE, GL13C.GL_SAMPLE_ALPHA_TO_ONE,
            GL13C.GL_SAMPLE_COVERAGE, GL32C.GL_SAMPLE_MASK, GL32C.GL_DEPTH_CLAMP, GL31C.GL_PRIMITIVE_RESTART,
            GL32C.GL_PROGRAM_POINT_SIZE, GL11C.GL_LINE_SMOOTH, GL11C.GL_POLYGON_SMOOTH, GL30C.GL_RASTERIZER_DISCARD,
            GL32C.GL_TEXTURE_CUBE_MAP_SEAMLESS,
        )

        private val pixelStoreDefaults = linkedMapOf(
            GL11C.GL_UNPACK_ALIGNMENT to 4, GL11C.GL_UNPACK_ROW_LENGTH to 0, GL11C.GL_UNPACK_SKIP_PIXELS to 0,
            GL11C.GL_UNPACK_SKIP_ROWS to 0, GL12C.GL_UNPACK_IMAGE_HEIGHT to 0, GL12C.GL_UNPACK_SKIP_IMAGES to 0,
            GL11C.GL_UNPACK_SWAP_BYTES to 0, GL11C.GL_UNPACK_LSB_FIRST to 0,
            GL11C.GL_PACK_ALIGNMENT to 4, GL11C.GL_PACK_ROW_LENGTH to 0, GL11C.GL_PACK_SKIP_PIXELS to 0,
            GL11C.GL_PACK_SKIP_ROWS to 0, GL12C.GL_PACK_IMAGE_HEIGHT to 0, GL12C.GL_PACK_SKIP_IMAGES to 0,
            GL11C.GL_PACK_SWAP_BYTES to 0, GL11C.GL_PACK_LSB_FIRST to 0,
        )

        private fun capabilitiesForContext(): IntArray =
            if (GL.getCapabilities().OpenGL43) trackedCapabilities + GL43C.GL_PRIMITIVE_RESTART_FIXED_INDEX else trackedCapabilities

        fun neutralize() {
            capabilitiesForContext().forEach(GL11C::glDisable)
            GL11C.glEnable(GL11C.GL_DITHER)
            GL11C.glEnable(GL13C.GL_MULTISAMPLE)
            for (buffer in 0 until drawBufferCount()) {
                GL30C.glDisablei(GL11C.GL_BLEND, buffer)
                GL30C.glColorMaski(buffer, true, true, true, true)
            }
            GL11C.glDepthMask(true)
            GL11C.glPolygonMode(GL11C.GL_FRONT_AND_BACK, GL11C.GL_FILL)
            GL11C.glFrontFace(GL11C.GL_CCW)
            GL11C.glStencilMask(-1)
            GL15C.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, 0)
            GL15C.glBindBuffer(GL21C.GL_PIXEL_PACK_BUFFER, 0)
            pixelStoreDefaults.forEach { (parameter, value) -> GL11C.glPixelStorei(parameter, value) }
        }

        fun capture(): GlStateSnapshot = GlStateSnapshot(
            objects = BoundObjects.read(),
            textures = TextureBindings.read(),
            capabilities = capabilitiesForContext().associateWith(GL11C::glIsEnabled),
            blending = BlendingState.read(),
            clearValues = ClearValues.read(),
            raster = RasterState.read(),
            stencilFaces = StencilFace.entries.map(StencilFaceState::read),
            pixelStore = pixelStoreDefaults.keys.associateWith(GL11C::glGetInteger),
        )
    }
}

private fun setEnabled(capability: Int, enabled: Boolean) {
    if (enabled) GL11C.glEnable(capability) else GL11C.glDisable(capability)
}

private fun drawBufferCount(): Int = GL11C.glGetInteger(GL20C.GL_MAX_DRAW_BUFFERS)

private fun supportsIndexedBlend(): Boolean = GL.getCapabilities().OpenGL40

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

private class BoundObjects(
    val drawFramebuffer: Int,
    val readFramebuffer: Int,
    val renderbuffer: Int,
    val program: Int,
    val vertexArray: Int,
    val elementBuffer: Int,
    val buffers: Map<BufferTarget, Int>,
) {
    fun apply() {
        GL30C.glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, drawFramebuffer)
        GL30C.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, readFramebuffer)
        GL30C.glBindRenderbuffer(GL30C.GL_RENDERBUFFER, renderbuffer)
        GL20C.glUseProgram(program)
        GL30C.glBindVertexArray(vertexArray)
        if (vertexArray != 0) GL15C.glBindBuffer(GL15C.GL_ELEMENT_ARRAY_BUFFER, elementBuffer)
        buffers.forEach { (target, buffer) -> GL15C.glBindBuffer(target.target, buffer) }
    }

    companion object {
        fun read() = BoundObjects(
            drawFramebuffer = GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING),
            readFramebuffer = GL11C.glGetInteger(GL30C.GL_READ_FRAMEBUFFER_BINDING),
            renderbuffer = GL11C.glGetInteger(GL30C.GL_RENDERBUFFER_BINDING),
            program = GL11C.glGetInteger(GL20C.GL_CURRENT_PROGRAM),
            vertexArray = GL11C.glGetInteger(GL30C.GL_VERTEX_ARRAY_BINDING),
            elementBuffer = GL11C.glGetInteger(GL15C.GL_ELEMENT_ARRAY_BUFFER_BINDING),
            buffers = BufferTarget.entries.associateWith { GL11C.glGetInteger(it.binding) },
        )
    }
}

private class TextureUnitBinding(val unit: Int, val texture2d: Int, val sampler: Int) {
    fun apply() {
        GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + unit)
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, texture2d)
        GL33C.glBindSampler(unit, sampler)
    }

    companion object {
        fun read(unit: Int): TextureUnitBinding {
            GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + unit)
            return TextureUnitBinding(
                unit = unit,
                texture2d = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D),
                sampler = GL11C.glGetInteger(GL33C.GL_SAMPLER_BINDING),
            )
        }
    }
}

private class TextureBindings(val activeTexture: Int, val units: List<TextureUnitBinding>) {
    fun apply() {
        units.forEach(TextureUnitBinding::apply)
        GL13C.glActiveTexture(activeTexture)
    }

    companion object {
        private const val MAX_TRACKED_UNITS = 32

        fun read(): TextureBindings {
            val activeTexture = GL11C.glGetInteger(GL13C.GL_ACTIVE_TEXTURE)
            val unitCount = minOf(GL11C.glGetInteger(GL20C.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS), MAX_TRACKED_UNITS)
            return try {
                TextureBindings(activeTexture, List(unitCount, TextureUnitBinding::read))
            } finally {
                GL13C.glActiveTexture(activeTexture)
            }
        }
    }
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
    fun applyTo(drawBuffer: Int) {
        GL40C.glBlendFuncSeparatei(drawBuffer, sourceRgb, destinationRgb, sourceAlpha, destinationAlpha)
        GL40C.glBlendEquationSeparatei(drawBuffer, equationRgb, equationAlpha)
    }

    fun applyToAllBuffers() {
        GL14C.glBlendFuncSeparate(sourceRgb, destinationRgb, sourceAlpha, destinationAlpha)
        GL20C.glBlendEquationSeparate(equationRgb, equationAlpha)
    }

    companion object {
        fun read(query: (Int) -> Int) = BlendFunction(
            sourceRgb = query(GL14C.GL_BLEND_SRC_RGB),
            destinationRgb = query(GL14C.GL_BLEND_DST_RGB),
            sourceAlpha = query(GL14C.GL_BLEND_SRC_ALPHA),
            destinationAlpha = query(GL14C.GL_BLEND_DST_ALPHA),
            equationRgb = query(GL20C.GL_BLEND_EQUATION_RGB),
            equationAlpha = query(GL20C.GL_BLEND_EQUATION_ALPHA),
        )
    }
}

private sealed interface BlendFunctions {
    fun apply()

    class PerDrawBuffer(val functions: List<BlendFunction>) : BlendFunctions {
        override fun apply() = functions.forEachIndexed { buffer, function -> function.applyTo(buffer) }
    }

    class Shared(val function: BlendFunction) : BlendFunctions {
        override fun apply() = function.applyToAllBuffers()
    }

    companion object {
        fun read(drawBuffers: Int): BlendFunctions =
            if (supportsIndexedBlend()) {
                PerDrawBuffer(List(drawBuffers) { buffer -> BlendFunction.read { GL30C.glGetIntegeri(it, buffer) } })
            } else {
                Shared(BlendFunction.read { GL11C.glGetInteger(it) })
            }
    }
}

private class BlendingState(
    val outputs: List<DrawBufferOutput>,
    val functions: BlendFunctions,
    val constantColor: FloatArray,
) {
    fun apply() {
        outputs.forEach(DrawBufferOutput::apply)
        functions.apply()
        GL14C.glBlendColor(constantColor[0], constantColor[1], constantColor[2], constantColor[3])
    }

    companion object {
        fun read(): BlendingState {
            val drawBuffers = drawBufferCount()
            val outputs = MemoryStack.stackPush().use { stack ->
                val scratch = stack.malloc(4)
                List(drawBuffers) { DrawBufferOutput.read(it, scratch) }
            }
            return BlendingState(
                outputs = outputs,
                functions = BlendFunctions.read(drawBuffers),
                constantColor = FloatArray(4).also { GL11C.glGetFloatv(GL14C.GL_BLEND_COLOR, it) },
            )
        }
    }
}

private class ClearValues(val color: FloatArray, val stencil: Int, val depth: Double) {
    fun apply() {
        GL11C.glClearColor(color[0], color[1], color[2], color[3])
        GL11C.glClearStencil(stencil)
        GL11C.glClearDepth(depth)
    }

    companion object {
        fun read() = ClearValues(
            color = FloatArray(4).also { GL11C.glGetFloatv(GL11C.GL_COLOR_CLEAR_VALUE, it) },
            stencil = GL11C.glGetInteger(GL11C.GL_STENCIL_CLEAR_VALUE),
            depth = GL11C.glGetDouble(GL11C.GL_DEPTH_CLEAR_VALUE),
        )
    }
}

private class RasterState(
    val viewport: IntArray,
    val scissorBox: IntArray,
    val depthWrite: Boolean,
    val depthFunction: Int,
    val cullFace: Int,
    val frontFace: Int,
    val polygonOffsetFactor: Float,
    val polygonOffsetUnits: Float,
    val logicOp: Int,
    val polygonMode: Int,
    val primitiveRestartIndex: Int,
) {
    fun apply() {
        GL11C.glViewport(viewport[0], viewport[1], viewport[2], viewport[3])
        GL11C.glScissor(scissorBox[0], scissorBox[1], scissorBox[2], scissorBox[3])
        GL11C.glDepthMask(depthWrite)
        GL11C.glDepthFunc(depthFunction)
        GL11C.glCullFace(cullFace)
        GL11C.glFrontFace(frontFace)
        GL11C.glPolygonOffset(polygonOffsetFactor, polygonOffsetUnits)
        GL11C.glLogicOp(logicOp)
        GL11C.glPolygonMode(GL11C.GL_FRONT_AND_BACK, polygonMode)
        GL31C.glPrimitiveRestartIndex(primitiveRestartIndex)
    }

    companion object {
        fun read() = RasterState(
            viewport = IntArray(4).also { GL11C.glGetIntegerv(GL11C.GL_VIEWPORT, it) },
            scissorBox = IntArray(4).also { GL11C.glGetIntegerv(GL11C.GL_SCISSOR_BOX, it) },
            depthWrite = GL11C.glGetBoolean(GL11C.GL_DEPTH_WRITEMASK),
            depthFunction = GL11C.glGetInteger(GL11C.GL_DEPTH_FUNC),
            cullFace = GL11C.glGetInteger(GL11C.GL_CULL_FACE_MODE),
            frontFace = GL11C.glGetInteger(GL11C.GL_FRONT_FACE),
            polygonOffsetFactor = GL11C.glGetFloat(GL11C.GL_POLYGON_OFFSET_FACTOR),
            polygonOffsetUnits = GL11C.glGetFloat(GL11C.GL_POLYGON_OFFSET_UNITS),
            logicOp = GL11C.glGetInteger(GL11C.GL_LOGIC_OP_MODE),
            polygonMode = IntArray(2).also { GL11C.glGetIntegerv(GL11C.GL_POLYGON_MODE, it) }[0],
            primitiveRestartIndex = GL11C.glGetInteger(GL31C.GL_PRIMITIVE_RESTART_INDEX),
        )
    }
}

private enum class StencilFace(
    val face: Int,
    val functionQuery: Int,
    val referenceQuery: Int,
    val readMaskQuery: Int,
    val stencilFailQuery: Int,
    val depthFailQuery: Int,
    val depthPassQuery: Int,
    val writeMaskQuery: Int,
) {
    FRONT(
        GL11C.GL_FRONT, GL11C.GL_STENCIL_FUNC, GL11C.GL_STENCIL_REF, GL11C.GL_STENCIL_VALUE_MASK,
        GL11C.GL_STENCIL_FAIL, GL11C.GL_STENCIL_PASS_DEPTH_FAIL, GL11C.GL_STENCIL_PASS_DEPTH_PASS, GL11C.GL_STENCIL_WRITEMASK,
    ),
    BACK(
        GL11C.GL_BACK, GL20C.GL_STENCIL_BACK_FUNC, GL20C.GL_STENCIL_BACK_REF, GL20C.GL_STENCIL_BACK_VALUE_MASK,
        GL20C.GL_STENCIL_BACK_FAIL, GL20C.GL_STENCIL_BACK_PASS_DEPTH_FAIL, GL20C.GL_STENCIL_BACK_PASS_DEPTH_PASS, GL20C.GL_STENCIL_BACK_WRITEMASK,
    ),
}

private class StencilFaceState(
    val face: StencilFace,
    val function: Int,
    val reference: Int,
    val readMask: Int,
    val onStencilFail: Int,
    val onDepthFail: Int,
    val onDepthPass: Int,
    val writeMask: Int,
) {
    fun apply() {
        GL20C.glStencilFuncSeparate(face.face, function, reference, readMask)
        GL20C.glStencilOpSeparate(face.face, onStencilFail, onDepthFail, onDepthPass)
        GL20C.glStencilMaskSeparate(face.face, writeMask)
    }

    companion object {
        fun read(face: StencilFace) = StencilFaceState(
            face = face,
            function = GL11C.glGetInteger(face.functionQuery),
            reference = GL11C.glGetInteger(face.referenceQuery),
            readMask = GL11C.glGetInteger(face.readMaskQuery),
            onStencilFail = GL11C.glGetInteger(face.stencilFailQuery),
            onDepthFail = GL11C.glGetInteger(face.depthFailQuery),
            onDepthPass = GL11C.glGetInteger(face.depthPassQuery),
            writeMask = GL11C.glGetInteger(face.writeMaskQuery),
        )
    }
}
