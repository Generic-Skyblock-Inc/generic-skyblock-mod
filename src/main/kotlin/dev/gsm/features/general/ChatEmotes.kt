package dev.gsm.features.general

import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents

@GsmFeature
internal object ChatEmotes : Feature(
    "chat_emotes", "Chat Emotes", ":yes: :star: :shrug: and the other mvp++ emotes", Category.CHAT,
) {
    init {
        ClientSendMessageEvents.MODIFY_CHAT.register { message -> if (enabled) ChatEmotesLogic.replace(message) else message }
        ClientSendMessageEvents.MODIFY_COMMAND.register { command ->
            if (enabled) ChatEmotesLogic.replaceInCommand(command) else command
        }
    }
}

internal object ChatEmotesLogic {
    private val emotes = mapOf(
        ":star:" to "✮", ":yes:" to "✔", ":no:" to "✖", ":java:" to "☕", ":arrow:" to "➜",
        ":shrug:" to "¯\\_(ツ)_/¯", ":tableflip:" to "(╯°□°）╯︵ ┻━┻", ":totem:" to "☉_☉", ":typing:" to "✎...",
        ":maths:" to "√(π+x)=L", ":snail:" to "@'-'", ":thinking:" to "(0.o?)", ":gimme:" to "༼つ◕_◕༽つ",
        ":wizard:" to "('-')⊃━☆ﾟ.*･｡ﾟ", ":pvp:" to "⚔", ":peace:" to "✌", ":puffer:" to "<('O')>",
        ":yey:" to "ヽ (◕◡◕) ﾉ", ":cat:" to "= ＾● ⋏ ●＾ =", ":dab:" to "<o/", ":dj:" to "ヽ(⌐■_■)ノ♬",
        ":snow:" to "☃", ":sloth:" to "(・⊝・)", ":cute:" to "(✿◠‿◠)", ":dog:" to "(ᵔᴥᵔ)", ":skull:" to "☠",
    )
    private val token = Regex(emotes.keys.joinToString("|", transform = Regex::escape))
    private val chatCommands = setOf("pc", "gc", "ac", "cc", "oc", "msg", "w", "tell", "r", "reply")

    fun replace(message: String): String = token.replace(message) { emotes.getValue(it.value) }

    fun replaceInCommand(command: String): String {
        val name = command.substringBefore(' ')
        if (name.lowercase() !in chatCommands || ' ' !in command) return command
        return name + " " + replace(command.substringAfter(' '))
    }
}
