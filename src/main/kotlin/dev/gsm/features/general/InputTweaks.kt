package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.util.nowMs
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent

internal object InputTweaks : Feature(
    "input_tweaks", "Input Tweaks", "small menu input fixes", Category.GENERAL,
) {
    private val saveCursor = toggle("save_cursor", "Keep cursor between menus", true)
    private val cursorWindow = slider("cursor_window", "Cursor memory (ms)", 500.0, 100.0..3000.0)
    private val middleClick = toggle("middle_click_fix", "Middle click fix", true).describedAs("lets middle click reach skyblock menus")
    private val scrollTooltips = toggle("scroll_tooltips", "Scrollable tooltips", true)
    private val tooltipScale = slider("tooltip_scale", "tooltip scale", 1.0, 0.5..1.5)
    private val cursor = CursorMemory()
    private val tooltip = TooltipScroll()

    init {
        listen<ContainerRenderEvent>(GsmMod.events) { event ->
            val slot = (event.screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`()
            tooltip.hover(slot?.takeIf { it.hasItem() }?.let { it.index to it.item.hoverName.string })
        }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen !is AbstractContainerScreen<*>) return@register
            ScreenMouseEvents.allowMouseScroll(screen).register { _, _, _, _, vertical ->
                !(enabled && scrollTooltips.value && tooltip.scroll(vertical, nowMs()))
            }
        }
    }

    @JvmStatic
    fun onMouseGrab(x: Double, y: Double, windowWidth: Int, windowHeight: Int, leavingContainer: Boolean) {
        if (enabled && saveCursor.value && leavingContainer) cursor.grabbed(x, y, windowWidth, windowHeight, nowMs())
        else cursor.forget()
    }

    @JvmStatic
    fun restoreCursor(windowWidth: Int, windowHeight: Int): DoubleArray? {
        val saved = cursor.released(windowWidth, windowHeight, nowMs(), cursorWindow.value.toLong()) ?: return null
        if (!enabled || !saveCursor.value) return null
        return doubleArrayOf(saved.first, saved.second)
    }

    @JvmStatic
    fun allowMiddleClick(screen: AbstractContainerScreen<*>): Boolean =
        enabled && middleClick.value && GsmMod.skyBlock.inSkyBlock && screen !is CreativeModeInventoryScreen &&
            screen.menu.carried.isEmpty

    @JvmStatic
    fun tooltipScale(): Float = if (enabled) tooltipScale.value.toFloat() else 1f

    @JvmStatic
    fun tooltipOffset(font: Font, lines: List<ClientTooltipComponent>, top: Int, screenHeight: Int): Int {
        if (!enabled || !scrollTooltips.value) return 0
        val height = lines.sumOf { it.getHeight(font) }
        return tooltip.rendered(top, height, screenHeight, nowMs())
    }
}
