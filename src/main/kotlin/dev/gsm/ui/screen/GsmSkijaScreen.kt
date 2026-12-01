package dev.gsm.ui.screen

import dev.gsm.GsmMod
import dev.gsm.core.feature.Feature
import dev.gsm.features.general.GsmSettings
import dev.gsm.ui.skija.SkijaFonts
import dev.gsm.ui.skija.SkijaSurface
import dev.gsm.ui.skija.UiAnim
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiScale
import dev.gsm.ui.skija.UiTheme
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
    protected open val settingDragActive get() = false
    protected open val backgroundScrim get() = UiTheme.scrim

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
        surface.render(graphics, scale) { canvas, bounds ->
            draw(UiDraw(canvas, cursorX, cursorY, minecraft.mouseHandler.isLeftPressed, scale, bounds = bounds), seconds)
        }
    }

    protected open fun uiScale(): Float = menuScale()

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

    internal abstract fun draw(draw: UiDraw, seconds: Float)

    protected open fun canClose(): Boolean = true

    override fun onClose() {
        if (canClose()) minecraft.gui.setScreen(parent)
    }

    protected fun applyUiMode() {
        if (GsmSettings.usesClickGui != (this is GsmClickGuiScreen)) {
            minecraft.gui.setScreen(menuScreen(parent))
        }
    }

    override fun removed() {
        previousFrame = 0
        renderedScale = null
        minecraft.schedule {
            if (minecraft.gui.screen() !is GsmSkijaScreen) closeSurface()
        }
        super.removed()
    }

    companion object {
        private val surface = SkijaSurface("screen")
        private val logger = LoggerFactory.getLogger(GsmSkijaScreen::class.java)

        internal fun closeSurface() = surface.close()

        internal fun menuScreen(parent: Screen?, focus: Feature? = null, query: String = ""): GsmSkijaScreen =
            if (GsmSettings.usesClickGui) GsmClickGuiScreen(parent, null, focus, query) else GsmConfigScreen(parent, focus, query)

        internal fun saveConfig(): Boolean = try {
            GsmMod.config.save()
        } catch (error: IOException) {
            logger.warn("Could not save GSM config", error)
            false
        }
    }
}
