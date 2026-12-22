package dev.gsm.features.chat

import dev.gsm.core.config.GsmPaths
import dev.gsm.features.general.CommandAliases
import dev.gsm.util.JsonFiles
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.components.ChatComponent
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

internal object SentMessages {
    private val logger = LoggerFactory.getLogger(SentMessages::class.java)
    private val folder: Path get() = GsmPaths.default.miscDir.resolve("sent-messages")
    private var keeping = false

    @JvmStatic
    fun sent(line: String) {
        if (!ChatTools.keepsSentMessages() || !SentMessageLogic.keeps(line, CommandAliases::expand)) return
        attempt("save") { store().add(line) }
    }

    @JvmStatic
    fun restore(chat: ChatComponent) {
        if (!ChatTools.keepsSentMessages()) return
        val saved = attempt("read") { store().load() }.orEmpty()
        val merged = SentMessageLogic.merge(chat.recentChat, saved).takeLast(ChatTools.historyLength(ChatTools.VANILLA_HISTORY))
        chat.recentChat.clear()
        chat.recentChat.addAll(merged)
    }

    fun launched(chat: ChatComponent) {
        keeping = ChatTools.keepsSentMessages()
        if (keeping) restore(chat) else deleteAll()
    }

    fun sync() {
        val keep = ChatTools.keepsSentMessages()
        if (keeping && !keep) deleteAll()
        keeping = keep
    }

    private fun store() = SentMessageStore(folder.resolve("${Minecraft.getInstance().user.profileId}.json"))

    private fun deleteAll() {
        attempt("delete") { SentMessageStore.deleteAll(folder) }
    }

    private fun <T> attempt(action: String, run: () -> T): T? = try {
        run()
    } catch (error: IOException) {
        logger.warn("Could not {} sent messages", action, error)
        null
    }
}

internal class SentMessageStore(private val path: Path) {
    fun load(): List<String> {
        if (!Files.exists(path)) return emptyList()
        return try {
            JsonFiles.compactJson.decodeFromString(lines, Files.readString(path)).filter { SentMessageLogic.keeps(it) }.takeLast(MAX_SAVED)
        } catch (_: SerializationException) {
            emptyList()
        }
    }

    fun add(line: String) {
        val saved = load()
        if (saved.lastOrNull() == line) return
        JsonFiles.writeAtomic(path, "gsm-sent-", JsonFiles.compactJson.encodeToString(lines, (saved + line).takeLast(MAX_SAVED)))
    }

    companion object {
        const val MAX_SAVED = 500
        private val lines = ListSerializer(String.serializer())

        fun deleteAll(folder: Path) {
            if (!Files.isDirectory(folder)) return
            Files.newDirectoryStream(folder, "*.json").use { files -> files.forEach(Files::deleteIfExists) }
        }
    }
}

internal object SentMessageLogic {
    private val secretCommand = Regex(
        """^/?(?:[\w.-]+:)?(?:(?:login|register|reg|unregister|changepass(?:word)?|changepw|password|auth|authenticate|2fa|otp|totp|pin|verify|verification|captcha|code|token|link|activate|gsm\s+config)\b|l\s+\S)""",
        RegexOption.IGNORE_CASE,
    )
    private val secretText = Regex("""\bGSM\d*:\S|\bpassword\b|\bapi[ _-]?key\b""", RegexOption.IGNORE_CASE)

    private val loneCode = Regex("""\d[\d\s-]{2,}\d""")

    fun keeps(line: String, expand: (String) -> String? = { null }): Boolean {
        val text = line.trim()
        if (text.isEmpty() || isSecret(text)) return false
        return !text.startsWith('/') || expand(text.drop(1))?.let(::isSecret) != true
    }

    private fun isSecret(text: String): Boolean =
        secretCommand.containsMatchIn(text) || secretText.containsMatchIn(text) || loneCode.matches(text)

    fun merge(recent: Collection<String>, saved: List<String>): List<String> {
        val known = saved.toHashSet()
        return recent.filterNot(known::contains) + saved
    }
}
