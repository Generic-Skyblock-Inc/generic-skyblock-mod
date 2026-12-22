package dev.gsm.ui.popup

import dev.gsm.util.ColorUtil.scaleAlpha
import net.minecraft.ChatFormatting
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import kotlin.math.floor
import kotlin.math.roundToInt

internal data class TooltipLine(val text: String, val left: Float, val top: Float, val bold: Boolean, val color: Int)

internal class TooltipTypography(private val measure: (String, Boolean) -> Float) : PopupTypography {
    override fun padX(style: PopupStyle) = TooltipPopups.PAD_X

    override fun width(text: String, style: PopupStyle, role: PopupTextRole) = measure(text, TooltipPopups.bold(style, role))

    override fun height(style: PopupStyle, titleLines: Int, subtitleLines: Int): Float {
        val lines = titleLines.coerceAtLeast(1) + subtitleLines
        val gap = if (subtitleLines == 0) 0f else TooltipPopups.titleGap(style)
        return TooltipPopups.PAD_TOP + (lines - 1) * TooltipPopups.LINE_HEIGHT + gap + TooltipPopups.FONT_HEIGHT + TooltipPopups.PAD_BOTTOM
    }

    companion object {
        fun of(font: Font) = TooltipTypography { text, bold -> font.width(TooltipPopups.component(text, bold)).toFloat() }
    }
}

internal object TooltipPopups {
    const val PAD_X = 4f
    const val PAD_TOP = 4f
    const val PAD_BOTTOM = 2f
    const val LINE_HEIGHT = 10f
    const val FONT_HEIGHT = 9f
    const val SUBTITLE_COLOR = 0xFFAAAAAA.toInt()
    private const val BANNER_TITLE_GAP = 1f

    fun bold(style: PopupStyle, role: PopupTextRole) = style == PopupStyle.BANNER && role == PopupTextRole.TITLE

    fun titleGap(style: PopupStyle) = if (style == PopupStyle.BANNER) BANNER_TITLE_GAP else 0f

    fun component(text: String, bold: Boolean): Component =
        if (bold) Component.literal(text).withStyle(ChatFormatting.BOLD) else Component.literal(text)

    fun lines(popup: PopupPlacement, measure: (String, Boolean) -> Float): List<TooltipLine> = buildList {
        val style = popup.entry.style
        val boldTitle = bold(style, PopupTextRole.TITLE)
        fun left(width: Float) = if (popup.metrics.centered) floor((popup.box.w - width) / 2f) else PAD_X
        if (popup.inline) {
            val title = popup.titleLines.single()
            val subtitle = popup.subtitleLines.single()
            val offset = measure(title, boldTitle) + PopupLayout.INLINE_GAP
            val x = left(offset + measure(subtitle, false))
            add(TooltipLine(title, x, PAD_TOP, boldTitle, popup.titleColor))
            add(TooltipLine(subtitle, x + offset, PAD_TOP, false, SUBTITLE_COLOR))
            return@buildList
        }
        var top = PAD_TOP
        for (line in popup.titleLines) {
            add(TooltipLine(line, left(measure(line, boldTitle)), top, boldTitle, popup.titleColor))
            top += LINE_HEIGHT
        }
        top += titleGap(style)
        for (line in popup.subtitleLines) {
            add(TooltipLine(line, left(measure(line, false)), top, false, SUBTITLE_COLOR))
            top += LINE_HEIGHT
        }
    }

    fun draw(graphics: GuiGraphicsExtractor, placements: List<PopupPlacement>, guiPerUnit: Float, font: Font) {
        if (placements.isEmpty()) return
        val pose = graphics.pose()
        pose.pushMatrix()
        try {
            pose.scale(guiPerUnit, guiPerUnit)
            for (popup in placements) draw(graphics, font, popup)
        } finally {
            pose.popMatrix()
        }
    }

    private fun draw(graphics: GuiGraphicsExtractor, font: Font, popup: PopupPlacement) {
        val box = popup.box
        val alpha = popup.alpha
        val pose = graphics.pose()
        pose.pushMatrix()
        try {
            pose.translate(box.x, box.y)
            TooltipFrame.draw(graphics, box.w.roundToInt(), box.h.roundToInt(), alpha)
            for (line in lines(popup) { text, bold -> font.width(component(text, bold)).toFloat() }) {
                graphics.text(font, component(line.text, line.bold), line.left.roundToInt(), line.top.roundToInt(), scaleAlpha(line.color, alpha), true)
            }
        } finally {
            pose.popMatrix()
        }
    }

    private object TooltipFrame {
        private val BACKGROUND = Identifier.withDefaultNamespace("tooltip/background")
        private val FRAME = Identifier.withDefaultNamespace("tooltip/frame")
        private const val SPRITE_MARGIN = 8

        fun draw(graphics: GuiGraphicsExtractor, width: Int, height: Int, alpha: Float) {
            val x = -SPRITE_MARGIN
            val y = -SPRITE_MARGIN
            val w = width + 2 * SPRITE_MARGIN
            val h = height + 2 * SPRITE_MARGIN
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, BACKGROUND, x, y, w, h, alpha)
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, FRAME, x, y, w, h, alpha)
        }
    }
}
