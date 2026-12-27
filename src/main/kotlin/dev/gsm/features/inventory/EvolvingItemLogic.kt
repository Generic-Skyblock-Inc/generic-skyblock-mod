package dev.gsm.features.inventory

import dev.gsm.features.general.RepeatConfirmation
import dev.gsm.util.stripFormatting

internal enum class EvolvingUseAction {
    ALLOW,
    BLOCK_AND_WARN,
    BLOCK_SILENT,
}

internal object EvolvingItemLogic {
    private val consumeText = Regex("""\bconsume\b""", RegexOption.IGNORE_CASE)
    private val evolvesText = Regex("""\bat which point (?:the item|it) (?:evolves|matures)\b""", RegexOption.IGNORE_CASE)

    fun isUnevolvedConsumable(id: String?, lore: List<String>): Boolean {
        if (id.isNullOrBlank() || lore.isEmpty()) return false
        val joined = lore.asSequence()
            .map { stripFormatting(it).trim() }
            .filter(String::isNotEmpty)
            .joinToString(" ")
        return consumeText.containsMatchIn(joined) && evolvesText.containsMatchIn(joined)
    }

    fun itemKey(id: String, uuid: String?, slot: Int): String = uuid ?: "$slot:$id"
}

internal class EvolvingUseGuard(windowMs: Long) {
    private val confirmation = RepeatConfirmation(windowMs)
    private var tick = 0L
    private var blockedKey: String? = null
    private var blockedAtTick = Long.MIN_VALUE
    private var allowedKey: String? = null
    private var allowedAtTick = Long.MIN_VALUE
    var awaitingRelease = false
        private set

    fun onTick(useKeyDown: Boolean) {
        tick++
        if (!useKeyDown) awaitingRelease = false
    }

    fun onUseKeyReleased() {
        awaitingRelease = false
    }

    fun tryUse(key: String, now: Long, useKeyDown: Boolean): EvolvingUseAction {
        if (allowedKey == key && allowedAtTick == tick) return EvolvingUseAction.ALLOW
        if (blockedKey == key && blockedAtTick == tick) return EvolvingUseAction.BLOCK_SILENT
        if (awaitingRelease) return EvolvingUseAction.BLOCK_SILENT
        if (confirmation.confirm(key, now)) {
            blockedKey = null
            blockedAtTick = Long.MIN_VALUE
            allowedKey = key
            allowedAtTick = tick
            awaitingRelease = useKeyDown
            return EvolvingUseAction.ALLOW
        }
        allowedKey = null
        allowedAtTick = Long.MIN_VALUE
        blockedKey = key
        blockedAtTick = tick
        awaitingRelease = useKeyDown
        return EvolvingUseAction.BLOCK_AND_WARN
    }

    fun reset() {
        confirmation.reset()
        blockedKey = null
        blockedAtTick = Long.MIN_VALUE
        allowedKey = null
        allowedAtTick = Long.MIN_VALUE
        awaitingRelease = false
    }
}
