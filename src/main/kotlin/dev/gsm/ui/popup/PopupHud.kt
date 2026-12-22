package dev.gsm.ui.popup

import com.mojang.blaze3d.platform.Window
import dev.gsm.core.config.HudBounds
import dev.gsm.core.config.HudElementSetting
import dev.gsm.core.feature.Feature
import dev.gsm.features.settings.PopupAlerts
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudLayoutMath
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSize
import dev.gsm.ui.hud.HudWidget
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiScale
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor

internal enum class StackGrowth { DOWN, UP }

internal enum class StackAlign { LEFT, CENTER, RIGHT }

internal enum class EntrySide(val dx: Float, val dy: Float) {
    LEFT(-1f, 0f), RIGHT(1f, 0f), TOP(0f, -1f), BOTTOM(0f, 1f)
}

internal data class PopupAnchor(val box: UiRect, val viewportW: Float, val viewportH: Float) {
    val growth: StackGrowth = if (box.cy <= viewportH / 2f) StackGrowth.DOWN else StackGrowth.UP

    val align: StackAlign = when {
        box.cx < viewportW * CENTER_ZONE_START -> StackAlign.LEFT
        box.cx > viewportW * CENTER_ZONE_END -> StackAlign.RIGHT
        else -> StackAlign.CENTER
    }

    val entrySide: EntrySide = run {
        val toLeft = box.cx < viewportW / 2f
        val horizontalGap = if (toLeft) box.x else viewportW - box.right
        val verticalGap = if (growth == StackGrowth.DOWN) box.y else viewportH - box.bottom
        when {
            horizontalGap <= verticalGap + SIDE_TIE_SLACK -> if (toLeft) EntrySide.LEFT else EntrySide.RIGHT
            growth == StackGrowth.DOWN -> EntrySide.TOP
            else -> EntrySide.BOTTOM
        }
    }

    val firstEdge: Float get() = if (growth == StackGrowth.DOWN) box.y else box.bottom

    fun x(width: Float): Float = when (align) {
        StackAlign.LEFT -> box.x
        StackAlign.CENTER -> box.cx - width / 2f
        StackAlign.RIGHT -> box.right - width
    }.coerceIn(0f, (viewportW - width).coerceAtLeast(0f))

    fun top(edge: Float, height: Float): Float = if (growth == StackGrowth.DOWN) edge else edge - height

    fun nextEdge(top: Float, height: Float, gap: Float): Float =
        if (growth == StackGrowth.DOWN) top + height + gap else top - gap

    fun fits(top: Float, height: Float): Boolean = top >= 0f && top + height <= viewportH

    private companion object {
        const val CENTER_ZONE_START = .47f
        const val CENTER_ZONE_END = .53f
        const val SIDE_TIE_SLACK = 1f
    }
}

internal data class PopupSlot(val width: Float, val height: Float) {
    fun guiSize(guiPerUnit: Float) = HudSize(width * guiPerUnit, height * guiPerUnit)

    fun anchor(bounds: HudBounds, guiPerUnit: Float, viewport: HudSize): PopupAnchor {
        val size = guiSize(guiPerUnit)
        val rect = HudLayoutMath.resolve(bounds.copy(width = size.width, height = size.height), size, viewport)
        val unitsPerGui = 1f / (guiPerUnit * bounds.scale)
        return PopupAnchor(
            UiRect(rect.x, rect.y, rect.width, rect.height).scaled(unitsPerGui),
            viewport.width * unitsPerGui, viewport.height * unitsPerGui,
        )
    }
}

internal object PopupHud {
    const val REFERENCE_GUI_PER_UNIT = .5f
    private const val DIMMED_ALPHA = .45f

    fun guiPerUnit(window: Window): Float =
        UiScale.forWindow(window.width, window.height) * PopupAlerts.scale.value.toFloat() / window.guiScale.coerceAtLeast(1)

    fun tooltipGuiPerUnit(): Float = PopupAlerts.scale.value.toFloat()

    fun anchor(bounds: HudBounds, slot: PopupSlot, window: Window, guiPerUnit: Float = guiPerUnit(window)): PopupAnchor =
        slot.anchor(bounds, guiPerUnit, HudSize(window.guiScaledWidth.toFloat(), window.guiScaledHeight.toFloat()))

    fun shownBounds(bounds: HudBounds, slot: PopupSlot, window: Window, guiPerUnit: Float): HudBounds {
        val size = slot.guiSize(guiPerUnit)
        val viewport = HudSize(window.guiScaledWidth.toFloat(), window.guiScaledHeight.toFloat())
        return HudManager.shownBounds(bounds.copy(width = size.width, height = size.height), size, viewport)
    }

    fun register(
        feature: Feature, setting: HudElementSetting, slot: PopupSlot,
        drawPreview: (GuiGraphicsExtractor, UiRect, Float) -> Unit,
        guiPerUnit: () -> Float = { guiPerUnit(Minecraft.getInstance().window) },
    ): HudWidget = HudManager.registerOverlayHud(feature, setting) { preview ->
        if (!preview) return@registerOverlayHud null
        HudContent(emptyList(), slot.guiSize(guiPerUnit())) { graphics, rect, _, dimmed ->
            drawPreview(graphics, UiRect(rect.x, rect.y, rect.width, rect.height), if (dimmed) DIMMED_ALPHA else 1f)
        }
    }
}
