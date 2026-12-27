package dev.gsm.features.render

import dev.gsm.ui.skija.SkijaFonts
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiTheme
import net.minecraft.ChatFormatting
import net.minecraft.network.chat.Component

internal object CompactDamagePreview {
    const val HEIGHT = 84f
    private const val INSET = 4f
    private const val HEADER_HEIGHT = 20f
    private const val ROW_HEIGHT = 28f
    private const val DAMAGE_SIZE = 16f
    private const val COLUMN_GAP = 24f
    private const val MAX_DIGITS = 6
    private const val CRIT_STAR = '✧'
    private val critDigits =
        listOf(ChatFormatting.WHITE, ChatFormatting.YELLOW, ChatFormatting.GOLD, ChatFormatting.RED, ChatFormatting.RED, ChatFormatting.WHITE)

    val normalHit: Component = Component.literal("48,273").withStyle(ChatFormatting.GRAY)
    val criticalHit: Component = crit("1,234,567")

    fun after(before: Component, digits: Int): Component = CompactDamageLogic.compact(before, digits) ?: before

    fun draw(draw: UiDraw, area: UiRect, digits: Int) {
        val rows = listOf("Normal" to normalHit, "Crit" to criticalHit)
        val labelWidth = rows.maxOf { (label, _) -> SkijaFonts.measureWidth(label, UiTheme.bodySize) }
        val widest = maxOf(width(criticalHit), width(after(criticalHit, MAX_DIGITS)))
        val scale = ((area.w - labelWidth - COLUMN_GAP * 2) / 2 / widest).coerceIn(0f, 1f)
        val beforeRight = area.right - widest * scale - COLUMN_GAP
        val headerY = area.y + INSET + HEADER_HEIGHT / 2
        draw.textRight("Before", beforeRight, headerY, UiTheme.muted, UiTheme.smallSize)
        draw.textRight("After", area.right, headerY, UiTheme.muted, UiTheme.smallSize)
        rows.forEachIndexed { index, (label, before) ->
            val cy = area.y + INSET + HEADER_HEIGHT + ROW_HEIGHT * (index + .5f)
            draw.text(label, area.x, cy, UiTheme.secondary)
            drawDamage(draw, before, beforeRight, cy, DAMAGE_SIZE * scale)
            drawDamage(draw, after(before, digits), area.right, cy, DAMAGE_SIZE * scale)
        }
    }

    private fun drawDamage(draw: UiDraw, damage: Component, right: Float, cy: Float, size: Float) {
        val styled = StyledText.of(damage)
        var x = right - styled.text.map { width(it, size) }.sum()
        styled.text.forEachIndexed { index, char ->
            val color = (styled.styleAt(index).color?.value ?: 0xFFFFFF) or 0xFF000000.toInt()
            draw.text(char.toString(), x, cy, color, size, mono = char == CRIT_STAR, strong = true)
            x += width(char, size)
        }
    }

    private fun width(damage: Component) = damage.string.map { width(it, DAMAGE_SIZE) }.sum()

    private fun width(char: Char, size: Float) =
        SkijaFonts.measureWidth(char.toString(), size, mono = char == CRIT_STAR, strong = true)

    private fun crit(amount: String): Component {
        val star = Component.literal(CRIT_STAR.toString()).withStyle(ChatFormatting.WHITE)
        val result = Component.empty().append(star)
        var digit = 0
        for (char in amount) {
            val color = if (char == ',') ChatFormatting.GRAY else critDigits[digit++ % critDigits.size]
            result.append(Component.literal(char.toString()).withStyle(color))
        }
        return result.append(star)
    }
}
