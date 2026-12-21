package dev.gsm.features.general

import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import net.minecraft.client.Minecraft

@GsmFeature
internal object StreamerMode : Feature("streamer_mode", "Streamer Mode", "hides your name and lobby id", Category.GENERAL) {
    private val hideName = toggle("hide_name", "Hide Your Name", true)
    private val alias = text("alias", "Shown Instead of Your Name", "you", hideName::value)
    private val hideLobby = toggle("hide_lobby", "Hide Lobby ID", true)

    @JvmStatic
    fun replace(text: String): String {
        if (!enabled || text.isEmpty()) return text
        val name = if (hideName.value) Minecraft.getInstance().user.name else ""
        return StreamerText.replace(text, name, alias.value, hideLobby.value)
    }
}

internal object StreamerText {
    private val lobby = Regex("""(?:(?<=§[0-9a-fk-orA-FK-OR])|(?<![A-Za-z0-9]))(?:mini|mega|m|M)\d{1,4}[A-Z]{1,3}(?![A-Za-z0-9])""")
    private const val HIDDEN_LOBBY = "hidden"

    fun replace(text: String, name: String, alias: String, hideLobby: Boolean): String {
        var result = text
        if (name.length >= 3 && alias != name && result.contains(name, ignoreCase = true)) {
            result = result.replace(name, alias, ignoreCase = true)
        }
        if (hideLobby && result.any(Char::isDigit) && (result.contains('m') || result.contains('M'))) {
            result = lobby.replace(result, HIDDEN_LOBBY)
        }
        return result
    }
}
