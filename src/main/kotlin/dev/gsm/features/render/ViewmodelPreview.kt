package dev.gsm.features.render

import com.mojang.blaze3d.systems.RenderSystem
import dev.gsm.CoreShutdown
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiTheme
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.navigation.ScreenRectangle
import net.minecraft.client.gui.render.TextureSetup
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.renderer.state.gui.BlitRenderState
import net.minecraft.client.renderer.state.gui.GuiRenderState
import net.minecraft.client.renderer.state.gui.pip.PictureInPictureRenderState
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.util.ARGB
import net.minecraft.util.Util
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import kotlin.math.ceil
import kotlin.math.floor
//? if >=26.3 {
/*import com.mojang.renderpearl.api.textures.FilterMode
import com.mojang.renderpearl.api.textures.GpuTexture
import com.mojang.renderpearl.api.textures.GpuTextureView
*///?} else {
import com.mojang.blaze3d.textures.FilterMode
import com.mojang.blaze3d.textures.GpuTexture
import com.mojang.blaze3d.textures.GpuTextureView
//?}

internal object ViewmodelPreview {
    private enum class Sample(val label: String, val item: Item?) {
        HELD("Held", null),
        SWORD("Sword", Items.DIAMOND_SWORD),
        BOW("Bow", Items.BOW),
        ROD("Rod", Items.FISHING_ROD),
    }

    private class Button(val box: UiRect, val press: () -> Unit)

    private data class Picture(
        val left: Int, val top: Int, val right: Int, val bottom: Int, val scissor: ScreenRectangle?,
    ) : PictureInPictureRenderState {
        override fun x0() = left
        override fun x1() = right
        override fun y0() = top
        override fun y1() = bottom
        override fun scale() = 1f
        override fun scissorArea() = scissor
        override fun bounds() = PictureInPictureRenderState.getBounds(left, top, right, bottom, scissor)
    }

    private var shownOn: Screen? = null
    private var sample = Sample.HELD
    private var swinging = true
    private var blocking = false
    private var buttons = emptyList<Button>()
    private var frame: GpuTexture? = null
    private var frameView: GpuTextureView? = null

    init {
        CoreShutdown.onStop(::closeFrame)
    }

    fun showOn(screen: Screen?) {
        shownOn = screen
    }

    @JvmStatic
    fun showing(): Boolean {
        val screen = shownOn ?: return false
        if (Minecraft.getInstance().gui.screen() === screen) return true
        shownOn = null
        closeFrame()
        return false
    }

    @JvmStatic
    fun stack(held: ItemStack): ItemStack {
        val item = sample.item?.let(BuiltInRegistries.ITEM::wrapAsHolder) ?: return held
        return if (item.areComponentsBound()) ItemStack(item) else held
    }

    @JvmStatic
    fun attack(): Float =
        if (swinging) ViewmodelLogic.previewSwing(Util.getMillis(), Viewmodel.swingDuration(VANILLA_SWING_TICKS)) else 0f

    @JvmStatic
    fun submitHand(submit: Runnable) = Viewmodel.drawPreview(blocking, submit::run)

    fun drawWell(draw: UiDraw, area: UiRect, guiUnit: Float): UiRect {
        val pictureHeight = area.h - BUTTON_HEIGHT - GAP
        val pictureWidth = minOf(area.w, pictureHeight * screenAspect() / VIEW_HEIGHT)
        val left = ceil((area.cx - pictureWidth / 2) / guiUnit) * guiUnit
        val top = ceil(area.y / guiUnit) * guiUnit
        val picture = UiRect(left, top, floor(pictureWidth / guiUnit) * guiUnit, floor(pictureHeight / guiUnit) * guiUnit)
        draw.fill(picture.inset(-draw.hairline), UiTheme.outline)

        val canBlock = Viewmodel.canSwordBlock(stack(Minecraft.getInstance().player?.mainHandItem ?: ItemStack.EMPTY))
        val width = minOf(BUTTON_WIDTH, (picture.w - GAP * 5) / 6)
        val shown = mutableListOf<Button>()
        var x = picture.x
        fun button(label: String, active: Boolean, press: () -> Unit) {
            val box = UiRect(x, picture.bottom + GAP, width, BUTTON_HEIGHT)
            draw.button(box, label, active = active)
            shown += Button(box, press)
            x += width + GAP
        }
        Sample.entries.forEach { entry -> button(entry.label, entry == sample) { sample = entry } }
        button("Swing", swinging) { swinging = !swinging }
        if (canBlock) button("Block", blocking) { blocking = !blocking }
        buttons = shown
        if (!Viewmodel.active()) {
            draw.text("turn it on to see changes", x + GAP, picture.bottom + GAP + BUTTON_HEIGHT / 2, UiTheme.muted, UiTheme.smallSize, area.right - x - GAP)
        }
        return picture
    }

    fun click(x: Float, y: Float): Boolean {
        val button = buttons.firstOrNull { it.box.contains(x, y) } ?: return false
        button.press()
        return true
    }

    fun drawPicture(graphics: GuiGraphicsExtractor, left: Int, top: Int, right: Int, bottom: Int) {
        val sky = Minecraft.getInstance().gameRenderer.gameRenderState().levelRenderState.cameraRenderState.fogData.color
        graphics.fill(left, top, right, bottom, ARGB.colorFromFloat(1f, sky.x, sky.y, sky.z))
        graphics.guiRenderState.addPicturesInPictureState(Picture(left, top, right, bottom, graphics.scissorStack.peek()))
    }

    @JvmStatic
    fun prepare(picture: PictureInPictureRenderState, gui: GuiRenderState) {
        if (picture !is Picture) return
        val view = copyGameFrame() ?: return
        val visible = ViewmodelLogic.previewCrop((picture.right - picture.left) / (picture.bottom - picture.top).toFloat(), screenAspect())
        gui.addBlitToCurrentLayer(
            BlitRenderState(
                RenderPipelines.GUI_OPAQUE_TEXTURED_BACKGROUND,
                TextureSetup.singleTexture(view, RenderSystem.getSamplerCache().getRepeat(FilterMode.LINEAR)),
                picture.pose(), picture.left, picture.top, picture.right, picture.bottom,
                0f, 1f, visible, 0f, -1, picture.scissor, null,
            ),
        )
    }

    private fun copyGameFrame(): GpuTextureView? {
        val game = Minecraft.getInstance().gameRenderer.mainRenderTarget().colorTexture ?: return null
        val width = game.getWidth(0)
        val height = game.getHeight(0)
        val device = RenderSystem.getDevice()
        val target = frame?.takeIf { it.getWidth(0) == width && it.getHeight(0) == height && it.format == game.format } ?: run {
            closeFrame()
            val usage = GpuTexture.USAGE_COPY_DST or GpuTexture.USAGE_TEXTURE_BINDING
            device.createTexture("gsm viewmodel preview", usage, game.format, width, height, 1, 1).also {
                frame = it
                frameView = device.createTextureView(it)
            }
        }
        device.createCommandEncoder().copyTextureToTexture(game, target, 0, 0, 0, 0, 0, width, height)
        return frameView
    }

    private fun closeFrame() {
        frameView?.close()
        frame?.close()
        frameView = null
        frame = null
    }

    private fun screenAspect(): Float {
        val window = Minecraft.getInstance().window
        return window.width / window.height.coerceAtLeast(1).toFloat()
    }

    const val VANILLA_SWING_TICKS = 6
    private const val VIEW_HEIGHT = 0.72f
    private const val GAP = 6f
    private const val BUTTON_WIDTH = 60f
    private const val BUTTON_HEIGHT = 26f
}
