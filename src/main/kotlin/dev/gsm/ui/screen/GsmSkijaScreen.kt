package dev.gsm.ui.screen

import dev.gsm.GsmMod
import dev.gsm.features.settings.GsmSettings
import dev.gsm.ui.skija.SkijaFonts
import dev.gsm.ui.skija.SkijaSurface
import dev.gsm.ui.skija.UiAnim
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiScale
import dev.gsm.ui.skija.UiTheme
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import org.slf4j.LoggerFactory
import java.io.IOException

internal fun <T> nextEditorControl(controls: List<T>, current: T?, backward: Boolean): T {
    val index = controls.indexOf(current)
    if (index < 0) return if (backward) controls.last() else controls.first()
    return controls[(index + if (backward) -1 else 1).mod(controls.size)]
}

abstract class GsmSkijaScreen internal constructor(title: String, protected val parent: Screen?) : Screen(Component.literal(title)) {
    private var previousFrame = 0L
    private var renderedScale: Float? = null
    private var inputRevision = 0L
    private var paintedAt = 0L
    private var animating = false
    protected open val settingDragActive get() = false
    protected open val backgroundScrim get() = UiTheme.scrim

    private data class PaintKey(
        val screen: GsmSkijaScreen, val scale: Float, val cursorX: Float, val cursorY: Float, val pressed: Boolean,
        val input: Long, val config: Long, val accent: Int, val fontGeneration: Long, val content: Any?,
    )

    final override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        val now = System.nanoTime()
        val seconds = UiAnim.seconds(previousFrame, now)
        previousFrame = now
        graphics.fill(0, 0, width, height, backgroundScrim)
        SkijaFonts.select(GsmSettings.menuFont)
        UiTheme.accent = GsmSettings.accent.value
        extractUnderUi(graphics)
        val window = minecraft.window
        val scale = renderedScale?.takeIf { settingDragActive } ?: uiScale()
        renderedScale = scale
        val cursorX = toUi(minecraft.mouseHandler.getScaledXPos(window))
        val cursorY = toUi(minecraft.mouseHandler.getScaledYPos(window))
        val pressed = minecraft.mouseHandler.isLeftPressed
        val key = if (animating || now - paintedAt >= IDLE_REFRESH_NANOS) null else PaintKey(
            this, scale, cursorX, cursorY, pressed, inputRevision, GsmMod.features.configRevision, UiTheme.accent,
            SkijaFonts.generation, contentKey(),
        )
        surface.render(graphics, scale, key) { canvas, bounds ->
            UiAnim.moving = false
            draw(UiDraw(canvas, cursorX, cursorY, pressed, scale, bounds = bounds), seconds)
            animating = UiAnim.moving
            paintedAt = now
        }
        extractOverUi(graphics, mouseX, mouseY, scale)
    }

    protected open fun uiScale(): Float = menuScale()

    protected open fun contentKey(): Any? = null

    protected fun menuScale(): Float =
        UiScale.forWindow(minecraft.window.width, minecraft.window.height) * GsmSettings.menuScale.value.toFloat()

    protected fun framedMenuScale(): Float =
        MenuCards.scale(minecraft.window.width, minecraft.window.height, menuScale())

    private val inputScale get() = renderedScale ?: uiScale()
    protected val uiWidth get() = minecraft.window.width / inputScale
    protected val uiHeight get() = minecraft.window.height / inputScale

    protected fun toUi(guiCoordinate: Double) = (guiCoordinate * minecraft.window.guiScale / inputScale).toFloat()

    final override fun extractBackground(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) = Unit
    final override fun isPauseScreen() = false

    protected open fun extractUnderUi(graphics: GuiGraphicsExtractor) = Unit

    protected open fun extractOverUi(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, scale: Float) = Unit

    internal abstract fun draw(draw: UiDraw, seconds: Float)

    protected open fun canClose(): Boolean = true

    override fun onClose() {
        if (canClose()) minecraft.gui.setScreen(parent)
    }

    override fun removed() {
        previousFrame = 0
        renderedScale = null
        paintedAt = 0
        animating = false
        minecraft.schedule {
            if (minecraft.gui.screen() !is GsmSkijaScreen) closeSurface()
        }
        super.removed()
    }

    private fun watchInput() {
        ScreenMouseEvents.afterMouseClick(this).register { _, _, consumed -> consumed.also { inputRevision++ } }
        ScreenMouseEvents.afterMouseRelease(this).register { _, _, consumed -> consumed.also { inputRevision++ } }
        ScreenMouseEvents.afterMouseDrag(this).register { _, _, _, _, consumed -> consumed.also { inputRevision++ } }
        ScreenMouseEvents.afterMouseScroll(this).register { _, _, _, _, _, consumed -> consumed.also { inputRevision++ } }
        ScreenKeyboardEvents.afterKeyPress(this).register { _, _ -> inputRevision++ }
        ScreenKeyboardEvents.afterKeyRelease(this).register { _, _ -> inputRevision++ }
        ScreenKeyboardEvents.afterCharType(this).register { _, _ -> inputRevision++ }
    }

    companion object {
        private const val IDLE_REFRESH_NANOS = 200_000_000L
        private val surface = SkijaSurface("screen")
        private val logger = LoggerFactory.getLogger(GsmSkijaScreen::class.java)

        init {
            ScreenEvents.AFTER_INIT.register { _, screen, _, _ -> (screen as? GsmSkijaScreen)?.watchInput() }
        }

        internal fun closeSurface() = surface.close()

        internal fun saveConfig(): Boolean = try {
            GsmMod.config.save()
        } catch (error: IOException) {
            logger.warn("Could not save GSM config", error)
            false
        }
    }
}
