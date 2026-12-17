package dev.gsm.util

import net.minecraft.ChatFormatting
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.FormattedText
import net.minecraft.network.chat.Style
import net.minecraft.network.chat.TextColor
import java.util.Optional

object LegacyText {
    private val colorCodes: Map<Int, Char> = "0123456789abcdef".mapNotNull { code -> rgb(code)?.let { it to code } }.toMap()

    fun rgb(code: Char): Int? = ChatFormatting.getByCode(code)?.let(TextColor::fromLegacyFormat)?.value

    fun of(
        component: Component,
        resetUncolored: Boolean = false,
        bold: Boolean = false,
        strikethrough: Boolean = false,
        emptySegments: Boolean = true,
    ): String = buildString {
        component.visit(FormattedText.StyledContentConsumer<Unit> { style, text ->
            if (emptySegments || text.isNotEmpty()) {
                val color = style.color?.value?.let(colorCodes::get)
                if (color != null) append('§').append(color) else if (resetUncolored) append("§r")
                if (strikethrough && style.isStrikethrough) append("§m")
                if (bold && style.isBold) append("§l")
                append(text)
            }
            Optional.empty()
        }, Style.EMPTY)
    }
}
