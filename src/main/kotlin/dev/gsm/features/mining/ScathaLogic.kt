package dev.gsm.features.mining

import dev.gsm.util.stripFormatting
import java.util.EnumMap

internal object ScathaLogic {
    enum class WormKind(val label: String) { WORM("worm"), SCATHA("scatha") }

    private val nameplate = Regex("""\[Lv\d+]\h.*?\b(Stoneworm|Worm|Scatha)\h+[\d,.]+[kM]?(?:/[\d,.]+[kM]?)?❤""")
    private val petDrop = Regex("""PET DROP! Scatha(?: \(\+\d+%? ?✯ Magic Find\))?""")

    fun isSpawnMessage(raw: String): Boolean = clean(raw) == "You hear the sound of something approaching..."

    fun isScathaPetDrop(raw: String): Boolean = petDrop.matches(clean(raw))

    fun wormKind(name: String): WormKind? = when (nameplate.find(clean(name))?.groupValues?.get(1)) {
        "Scatha" -> WormKind.SCATHA
        "Stoneworm", "Worm" -> WormKind.WORM
        else -> null
    }

    class Tracker {
        private val spawned = EnumMap<WormKind, Long>(WormKind::class.java)
        private val killed = EnumMap<WormKind, Long>(WormKind::class.java)
        private val tracked = mutableMapOf<Int, WormKind>()
        private var heardAt: Long? = null
        private var cooldownUntil: Long? = null
        var sinceScatha = 0L
            private set
        var pets = 0L
            private set

        val hasActivity: Boolean get() = cooldownUntil != null || spawned.isNotEmpty() || pets > 0

        val trackedIds: Set<Int> get() = tracked.keys

        val identifying: Boolean get() = heardAt != null

        fun spawned(kind: WormKind): Long = spawned[kind] ?: 0

        fun killed(kind: WormKind): Long = killed[kind] ?: 0

        fun heard(now: Long) {
            heardAt = now
            cooldownUntil = now + COOLDOWN_MS
        }

        fun cooldownLeft(now: Long): Long? = cooldownUntil?.let { (it - now).coerceAtLeast(0) }

        fun cooldownEnded(now: Long): Boolean {
            val until = cooldownUntil ?: return false
            if (until > now) return false
            cooldownUntil = null
            return true
        }

        fun tick(now: Long) {
            if (heardAt?.let { now - it > IDENTIFY_WINDOW_MS } == true) heardAt = null
        }

        fun spotted(id: Int, kind: WormKind): Boolean {
            if (heardAt == null || id in tracked) return false
            heardAt = null
            tracked[id] = kind
            spawned[kind] = spawned(kind) + 1
            sinceScatha = if (kind == WormKind.SCATHA) 0 else sinceScatha + 1
            return true
        }

        fun gone(id: Int, byPlayer: Boolean) {
            val kind = tracked.remove(id) ?: return
            if (byPlayer) killed[kind] = killed(kind) + 1
        }

        fun petDropped() {
            pets++
        }

        fun leaveWorld() {
            tracked.clear()
            heardAt = null
            cooldownUntil = null
        }

        fun reset() {
            leaveWorld()
            spawned.clear()
            killed.clear()
            sinceScatha = 0
            pets = 0
        }
    }

    private fun clean(raw: String) = stripFormatting(raw).trim()

    const val COOLDOWN_MS = 31_000L
    private const val IDENTIFY_WINDOW_MS = 5_000L
}
