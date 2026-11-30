package dev.gsm.features.fishing

import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting

internal sealed interface BobberCue {
    data object Waiting : BobberCue
    data class Approaching(val seconds: Double) : BobberCue
    data object Bite : BobberCue

    companion object {
        private val countdown = Regex("""\d+(?:\.\d+)?""")
        private const val BITE = "!!!"

        fun parse(nametag: String): BobberCue? {
            val text = stripFormatting(nametag).trim()
            if (text == BITE) return Bite
            if (!countdown.matches(text)) return null
            return text.toDoubleOrNull()?.takeIf(Double::isFinite)?.let(::Approaching)
        }
    }
}

internal class BobberWatch {
    data class State(val castAt: Long, val landedAt: Long?, val cue: BobberCue)

    data class Update(val cast: Boolean, val bite: Boolean)

    private var hookId: Int? = null
    private var castAt = 0L
    private var landedAt: Long? = null
    private var cue: BobberCue = BobberCue.Waiting
    private var biteSeen = false

    val state: State? get() = hookId?.let { State(castAt, landedAt, cue) }

    fun landed(now: Long) {
        if (hookId != null && landedAt == null) landedAt = now
    }

    fun update(hook: Int?, nametag: BobberCue?, now: Long): Update {
        if (hook == null) {
            clear()
            return Update(cast = false, bite = false)
        }
        val cast = hook != hookId
        if (cast) {
            hookId = hook
            castAt = now
            landedAt = null
            biteSeen = false
        }
        val bite = nametag == BobberCue.Bite && !biteSeen
        if (nametag != null) biteSeen = nametag == BobberCue.Bite
        cue = nametag ?: BobberCue.Waiting
        return Update(cast, bite)
    }

    fun clear() {
        hookId = null
        landedAt = null
        cue = BobberCue.Waiting
        biteSeen = false
    }
}

internal data class Bait(val name: String, val remaining: Int) {
    companion object {
        private val remainingLine = Regex("""Bait Remaining: ([\d,]+)""")

        fun read(name: String, lore: List<String>): Bait? {
            val cleanName = stripFormatting(name).trim()
            if (!cleanName.endsWith(" Bait") && !cleanName.startsWith("Obfuscated")) return null
            val remaining = lore.firstNotNullOfOrNull { remainingLine.matchEntire(stripFormatting(it).trim()) }
                ?.groupValues?.get(1)?.let(SkyBlockNumbers::parseGroupedInt) ?: return null
            return Bait(cleanName, remaining)
        }
    }
}

internal class BaitWatch {
    sealed interface Warning {
        data object NoBait : Warning
        data class Changed(val from: String, val to: String) : Warning
    }

    private var holdingSince: Long? = null
    private var lastBait: Bait? = null
    private var noBaitWarned = false
    private val recentChanges = mutableMapOf<Set<String>, Long>()

    var current: Bait? = null
        private set

    fun knowsBait(now: Long): Boolean =
        current != null || holdingSince?.let { now - it >= SETTLE_MILLIS } == true

    fun observe(holdingRod: Boolean, bait: Bait?, now: Long): Warning? {
        if (!holdingRod) {
            holdingSince = null
            current = null
            return null
        }
        if (holdingSince == null) holdingSince = now
        current = bait
        if (bait == null) return null
        noBaitWarned = false
        val previous = lastBait
        lastBait = bait
        if (previous == null || previous.name == bait.name) return null
        recentChanges.values.removeAll { now - it >= CHANGE_REPEAT_MILLIS }
        val pair = setOf(previous.name, bait.name)
        if (pair in recentChanges) return null
        recentChanges[pair] = now
        return Warning.Changed(previous.name, bait.name)
    }

    fun cast(now: Long): Warning? {
        if (current != null || !knowsBait(now) || noBaitWarned) return null
        noBaitWarned = true
        return Warning.NoBait
    }

    fun clear() {
        holdingSince = null
        lastBait = null
        current = null
        noBaitWarned = false
        recentChanges.clear()
    }

    private companion object {
        const val SETTLE_MILLIS = 1_500L
        const val CHANGE_REPEAT_MILLIS = 60_000L
    }
}
