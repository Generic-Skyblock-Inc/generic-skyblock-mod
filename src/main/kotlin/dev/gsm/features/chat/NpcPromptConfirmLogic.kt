package dev.gsm.features.chat

import dev.gsm.util.ClientFeedback
import dev.gsm.util.stripFormatting

internal object NpcPromptConfirmLogic {
    const val EXPIRY_MS = 30_000L
    private const val PROMPT_PREFIX = "/chatprompt "

    data class PromptCommand(val id: String, val option: String, val command: String) {
        val isYes: Boolean get() = option == "YES"
    }

    fun parseCommand(command: String): PromptCommand? {
        if (!command.startsWith(PROMPT_PREFIX)) return null
        if (command.any(::isInvalidChar)) return null
        val trimmed = command.trimEnd()
        val body = trimmed.removePrefix(PROMPT_PREFIX)
        val split = body.indexOf(' ')
        if (split <= 0) return null
        val id = body.substring(0, split)
        val option = body.substring(split + 1).trim()
        if (option.isEmpty()) return null
        return PromptCommand(id, option, trimmed)
    }

    fun acceptCommand(clickCommands: List<String>): String? =
        clickCommands.firstNotNullOfOrNull { parseCommand(it)?.takeIf(PromptCommand::isYes)?.command }

    private fun isInvalidChar(char: Char): Boolean = char == '§' || char.isISOControl() || char == '\u2028' || char == '\u2029'
}

internal class NpcPromptState(private val expiryMs: Long = NpcPromptConfirmLogic.EXPIRY_MS) {
    private data class Pending(val prompt: NpcPromptConfirmLogic.PromptCommand, val expiresAtMs: Long)

    private var pending: Pending? = null

    fun hasPending(nowMs: Long): Boolean {
        val current = pending ?: return false
        if (nowMs > current.expiresAtMs) {
            pending = null
            return false
        }
        return true
    }

    fun onSystemMessage(plain: String, clickCommands: List<String>, nowMs: Long): Boolean {
        if (stripFormatting(plain).trimStart().startsWith(ClientFeedback.CHAT_PREFIX)) return false
        val prompt = clickCommands.firstNotNullOfOrNull { NpcPromptConfirmLogic.parseCommand(it)?.takeIf(NpcPromptConfirmLogic.PromptCommand::isYes) }
            ?: return false
        pending = Pending(prompt, nowMs + expiryMs)
        return true
    }

    fun takeAcceptCommand(nowMs: Long): String? {
        val current = pending ?: return null
        pending = null
        if (nowMs > current.expiresAtMs) return null
        return current.prompt.command
    }

    fun onPromptAnswered(command: String): Boolean {
        val normalized = if (command.startsWith('/')) command else "/$command"
        val parsed = NpcPromptConfirmLogic.parseCommand(normalized) ?: return false
        val current = pending ?: return false
        if (current.prompt.id == parsed.id) {
            pending = null
            return true
        }
        return false
    }

    fun clear() {
        pending = null
    }
}
