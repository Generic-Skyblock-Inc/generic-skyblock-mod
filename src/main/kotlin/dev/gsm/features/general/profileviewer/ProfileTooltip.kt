package dev.gsm.features.general.profileviewer

import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ColorUtil
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.world.item.ItemStack
import kotlin.math.floor

internal object ProfileTooltip {
    private const val PAD_X = 7
    private const val PAD_Y = 6
    private const val LINE_H = 10
    private const val TITLE_GAP = 2
    private const val CURSOR_OFFSET = 10f
    private const val MARGIN = 6f
    private const val BG = 0xF2101218.toInt()
    private const val OUTER = 0xCC06070A.toInt()

    fun extract(
        graphics: GuiGraphicsExtractor,
        stack: ItemStack,
        mouseX: Int,
        mouseY: Int,
        uiScale: Float,
        guiScale: Int,
    ) {
        if (stack.isEmpty) return
        val client = Minecraft.getInstance()
        val font = client.font
        val lines = try {
            Screen.getTooltipFromItem(client, stack)
        } catch (_: RuntimeException) {
            return
        }
        if (lines.isEmpty()) return

        var contentW = 0
        for (line in lines) {
            val w = font.width(line)
            if (w > contentW) contentW = w
        }
        val contentH = lines.size * LINE_H + if (lines.size > 1) TITLE_GAP else 0
        val boxW = contentW + PAD_X * 2
        val boxH = contentH + PAD_Y * 2

        val screenW = client.window.guiScaledWidth.toFloat()
        val screenH = client.window.guiScaledHeight.toFloat()
        val tipScale = computeScale(boxW, boxH, screenW, screenH, uiScale, guiScale)

        val scaledW = boxW * tipScale
        val scaledH = boxH * tipScale
        var x = mouseX + CURSOR_OFFSET
        if (x + scaledW > screenW - MARGIN) x = mouseX - CURSOR_OFFSET - scaledW
        x = x.coerceIn(MARGIN, (screenW - MARGIN - scaledW).coerceAtLeast(MARGIN))
        val y = (mouseY - 8f).coerceIn(MARGIN, (screenH - MARGIN - scaledH).coerceAtLeast(MARGIN))

        val rarity = SkyBlockItemUtil.metadata(stack).rarity
        val borderColor = ProfileColors.rarity(rarity)?.let { ColorUtil.withAlpha(it, 0xA8) } ?: UiTheme.outline

        graphics.nextStratum()
        val pose = graphics.pose()
        pose.pushMatrix()
        try {
            pose.translate(floor(x), floor(y))
            pose.scale(tipScale, tipScale)
            graphics.fill(-1, -1, boxW + 1, boxH + 1, OUTER)
            graphics.fill(0, 0, boxW, boxH, borderColor)
            graphics.fill(1, 1, boxW - 1, boxH - 1, BG)
            var ly = PAD_Y
            lines.forEachIndexed { index, component ->
                graphics.text(font, component, PAD_X, ly, 0xFFFFFFFF.toInt(), true)
                ly += LINE_H + if (index == 0) TITLE_GAP else 0
            }
        } finally {
            pose.popMatrix()
        }
    }

    internal fun computeScale(boxW: Int, boxH: Int, screenW: Float, screenH: Float, uiScale: Float, guiScale: Int): Float {
        val guiPerUi = uiScale / guiScale.coerceAtLeast(1)
        var tipScale = (guiPerUi * 1.05f).coerceIn(0.45f, 1.25f)
        val availH = (screenH - MARGIN * 2f).coerceAtLeast(40f)
        val availW = (screenW - MARGIN * 2f).coerceAtLeast(60f)
        if (boxH * tipScale > availH) tipScale = (availH / boxH).coerceAtLeast(0.35f)
        if (boxW * tipScale > availW) tipScale = minOf(tipScale, (availW / boxW).coerceAtLeast(0.35f))
        return tipScale
    }
}
