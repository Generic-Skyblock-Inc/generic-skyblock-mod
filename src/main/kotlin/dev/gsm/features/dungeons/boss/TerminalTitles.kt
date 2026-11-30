package dev.gsm.features.dungeons.boss

import dev.gsm.util.stripFormatting

internal data class TerminalTitle(val player: String, val action: String, val kind: String, val current: Int, val total: Int)

internal object TerminalTitles {
    const val DEFAULT_FORMAT = "&6{name} &8[&c{current}&8/&a{total}&8]"
    val kinds = listOf("terminal", "lever", "device")
    private val pattern = Regex("""^(.{1,16}) (activated|completed) a (terminal|lever|device)! \((\d)/(\d)\)$""")
    private val colorCode = Regex("&([0-9a-fk-orA-FK-OR])")

    fun parse(text: String): TerminalTitle? {
        val (player, action, kind, current, total) = pattern.matchEntire(stripFormatting(text).trim())?.destructured ?: return null
        return TerminalTitle(player, action, kind, current.toInt(), total.toInt())
    }

    fun format(template: String, title: TerminalTitle): String =
        template.replace("{name}", title.player)
            .replace("{action}", title.action)
            .replace("{type}", title.kind)
            .replace("{current}", title.current.toString())
            .replace("{total}", title.total.toString())
            .replace(colorCode, "§$1")
}
