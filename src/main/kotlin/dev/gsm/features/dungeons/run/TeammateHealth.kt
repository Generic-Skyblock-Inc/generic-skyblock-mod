package dev.gsm.features.dungeons.run

import net.minecraft.ChatFormatting
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.FormattedText
import net.minecraft.network.chat.Style
import net.minecraft.network.chat.TextColor
import java.util.Optional

internal object LegacyText {
    private val codes: Map<Int, String> = ChatFormatting.entries
        .mapNotNull { format -> TextColor.fromLegacyFormat(format)?.let { it.value to format.toString() } }
        .toMap()

    fun of(component: Component): String = buildString {
        component.visit(FormattedText.StyledContentConsumer<Unit> { style, text ->
            if (text.isNotEmpty()) {
                style.color?.let { codes[it.value] }?.let(::append)
                if (style.isBold) append(ChatFormatting.BOLD)
                append(text)
            }
            Optional.empty()
        }, Style.EMPTY)
    }
}

internal data class TeammateHealth(val name: String, val health: String, val low: Boolean)

internal object TeammateHealthParser {
    private const val LOW_COLOR = 'c'
    private val row = Regex("""^(?:§.)*\[\w] (?:§.)*(\w{2,16}) §([0-9a-f])(?:§.)*([\d,.]+[kM]?)(?:§.)*❤""")

    fun parse(legacyLine: String): TeammateHealth? {
        val (name, color, health) = row.find(legacyLine.trim())?.destructured ?: return null
        return TeammateHealth(name, health, color.single() == LOW_COLOR)
    }
}

internal class LowHealthWatcher {
    private val low = mutableSetOf<String>()

    fun observe(teammates: List<TeammateHealth>, self: String): List<TeammateHealth> {
        val nowLow = teammates.filter { it.low && !it.name.equals(self, ignoreCase = true) }
        val names = nowLow.mapTo(mutableSetOf()) { it.name.lowercase() }
        val alerts = nowLow.filter { it.name.lowercase() !in low }
        low.retainAll(names)
        low.addAll(names)
        return alerts
    }

    fun clear() = low.clear()
}
