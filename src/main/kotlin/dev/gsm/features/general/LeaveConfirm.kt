package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.util.ClientFeedback
import java.util.Locale

@GsmFeature
internal object LeaveConfirm : Feature(
    "leave_confirm", "Leave Confirmation", "makes you type guild leave and coop commands twice", Category.GENERAL,
    defaultEnabled = true,
) {
    private val guarded = multiSelect("guarded", "Guarded Commands", LeaveConfirmLogic.Guard.entries.map { it.label },
        LeaveConfirmLogic.Guard.entries.mapTo(mutableSetOf()) { it.label })
    private val confirmations = RepeatConfirmation(CONFIRM_WINDOW_MS)

    fun blocks(command: String, now: Long): Boolean {
        if (!enabled || !GsmMod.skyBlock.onHypixel) return false
        val guard = LeaveConfirmLogic.guard(command) ?: return false
        if (guard.label !in guarded.value) return false
        if (confirmations.confirm(LeaveConfirmLogic.normalize(command), now)) return false
        ClientFeedback.sendClientMessage("stopped /${LeaveConfirmLogic.normalize(command)}, run it again within 10s to confirm")
        return true
    }

    override fun onDisable() = confirmations.reset()

    private const val CONFIRM_WINDOW_MS = 10_000L
}

internal object LeaveConfirmLogic {
    enum class Guard(val label: String, val commands: Set<String>, val needsTarget: Boolean) {
        GUILD_LEAVE("guild leave", setOf("g leave", "guild leave"), false),
        GUILD_DISBAND("guild disband", setOf("g disband", "guild disband"), false),
        COOP_KICK("coop kick", setOf("coopkick"), true),
        COOP_ADD("coop add", setOf("coopadd"), true),
    }

    private val spaces = Regex("""\s+""")

    fun normalize(command: String): String = command.trim().removePrefix("/").trim().replace(spaces, " ").lowercase(Locale.ROOT)

    fun guard(command: String): Guard? {
        val clean = normalize(command)
        return Guard.entries.firstOrNull { guard ->
            guard.commands.any { name ->
                if (guard.needsTarget) clean.startsWith("$name ") else clean == name || clean.startsWith("$name ")
            }
        }
    }
}

internal class RepeatConfirmation(private val windowMs: Long) {
    private var pending: String? = null
    private var expiresAt = 0L

    fun confirm(key: String, now: Long): Boolean {
        if (pending == key && now <= expiresAt) {
            reset()
            return true
        }
        pending = key
        expiresAt = now + windowMs
        return false
    }

    fun reset() {
        pending = null
        expiresAt = 0L
    }
}
