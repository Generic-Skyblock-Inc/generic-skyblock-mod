package dev.gsm.features.dungeons

import dev.gsm.util.stripFormatting

internal enum class InvincibilitySource(val label: String, val itemId: String, val invincibilityMs: Long, val cooldownMs: Long) {
    BONZO("Bonzo's Mask", "BONZO_MASK", 3_000, 180_000),
    FRAGGED_BONZO("⚚ Bonzo's Mask", "STARRED_BONZO_MASK", 3_000, 180_000),
    SPIRIT("Spirit Mask", "SPIRIT_MASK", 3_000, 30_000),
    PHOENIX("Phoenix Pet", "PHOENIX;7", 4_000, 60_000),
}

internal class InvincibilityTracker {
    data class Remaining(val invincibilityMs: Long, val cooldownMs: Long)

    private data class Proc(val at: Long, val cooldownMs: Long)

    private val procs = mutableMapOf<InvincibilitySource, Proc>()
    private val readyNotified = mutableSetOf<InvincibilitySource>()

    fun observe(raw: String, now: Long, bonzoLore: (InvincibilitySource) -> List<String> = { emptyList() }): InvincibilitySource? {
        val line = stripFormatting(raw).trim()
        val source = when (line) {
            "Second Wind Activated! Your Spirit Mask saved your life!" -> InvincibilitySource.SPIRIT
            "Your Phoenix Pet saved you from certain death!" -> InvincibilitySource.PHOENIX
            else -> {
                val match = bonzoProc.matchEntire(line) ?: return null
                if (match.groups[1] == null) InvincibilitySource.BONZO else InvincibilitySource.FRAGGED_BONZO
            }
        }
        val loreCooldown = when (source) {
            InvincibilitySource.BONZO, InvincibilitySource.FRAGGED_BONZO -> bonzoLore(source).firstNotNullOfOrNull { row ->
                val match = cooldownLore.matchEntire(stripFormatting(row).trim()) ?: return@firstNotNullOfOrNull null
                val millis = match.groupValues[1].toDoubleOrNull()?.times(1_000) ?: return@firstNotNullOfOrNull null
                millis.takeIf { it >= 1 && it < Long.MAX_VALUE }?.toLong()
            }
            else -> null
        }
        procs[source] = Proc(now, loreCooldown ?: source.cooldownMs)
        readyNotified.remove(source)
        return source
    }

    fun pollReady(now: Long): List<InvincibilitySource> = buildList {
        for ((source, proc) in procs) {
            if (source in readyNotified) continue
            if (now - proc.at >= proc.cooldownMs) {
                readyNotified += source
                add(source)
            }
        }
    }

    fun remaining(source: InvincibilitySource, now: Long): Remaining? {
        val proc = procs[source] ?: return null
        val elapsed = (now - proc.at).coerceAtLeast(0)
        return Remaining(
            (source.invincibilityMs - elapsed).coerceAtLeast(0),
            (proc.cooldownMs - elapsed).coerceAtLeast(0),
        )
    }

    fun visibleRemaining(source: InvincibilitySource, now: Long, hideWhenIdle: Boolean): Remaining? =
        remaining(source, now)?.takeIf { !hideWhenIdle || it.invincibilityMs > 0 || it.cooldownMs > 0 }

    fun clear() {
        procs.clear()
        readyNotified.clear()
    }

    private companion object {
        val bonzoProc = Regex("""Your (?:(.) )?Bonzo's Mask saved your life!""")
        val cooldownLore = Regex("""Cooldown: ([\d.]+)s""")
    }
}
