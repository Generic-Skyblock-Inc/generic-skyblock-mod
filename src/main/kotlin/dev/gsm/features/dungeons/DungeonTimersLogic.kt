package dev.gsm.features.dungeons

import dev.gsm.util.stripFormatting
import kotlin.math.abs

internal enum class ClassAbility(val label: String, val cooldownSeconds: Int) {
    HEALING_CIRCLE("Healing Circle", 2),
    WISH("Wish", 120),
    GUIDED_SHEEP("Guided Sheep", 30),
    THUNDERSTORM("Thunderstorm", 500),
    THROWING_AXE("Throwing Axe", 10),
    RAGNAROK("Ragnarok", 60),
    EXPLOSIVE_SHOT("Explosive Shot", 40),
    RAPID_FIRE("Rapid Fire", 100),
    SEISMIC_WAVE("Seismic Wave", 15),
    CASTLE_OF_STONE("Castle of Stone", 150);

    companion object {
        fun byLabel(label: String): ClassAbility? = entries.firstOrNull { it.label == label }
    }
}

internal class ClassAbilityCooldowns {
    private val readyAt = mutableMapOf<ClassAbility, Long>()
    private var sheepCooldownMs = DEFAULT_SHEEP_MS

    fun observe(raw: String, now: Long) {
        val line = stripFormatting(raw).trim()
        mageReduction.matchEntire(line)?.let { match ->
            val reduction = match.groupValues[1].toInt()
            sheepCooldownMs = ClassAbility.GUIDED_SHEEP.cooldownSeconds * 1000L * (100 - reduction) / 100
            return
        }
        val effect = when {
            sheepHit.matches(line) -> ClassAbility.GUIDED_SHEEP
            wishHeal.matches(line) -> ClassAbility.WISH
            else -> null
        }
        if (effect != null && readyAt.getOrDefault(effect, 0L) > now) return
        val ability = effect ?: used.matchEntire(line)?.let { ClassAbility.byLabel(it.groupValues[1]) }
        if (ability != null) {
            val duration = if (ability == ClassAbility.GUIDED_SHEEP) sheepCooldownMs else ability.cooldownSeconds * 1000L
            readyAt[ability] = now + duration
            return
        }
        val ready = (available.matchEntire(line) ?: readyToUse.matchEntire(line))?.groupValues?.get(1) ?: return
        ClassAbility.byLabel(ready)?.let(readyAt::remove)
    }

    fun active(now: Long): List<Pair<ClassAbility, Long>> =
        readyAt.entries.filter { it.value > now }.sortedBy { it.value }.map { it.key to it.value - now }

    fun clear() {
        readyAt.clear()
        sheepCooldownMs = DEFAULT_SHEEP_MS
    }

    private companion object {
        const val DEFAULT_SHEEP_MS = 10_000L
        val mageReduction = Regex("""\[Mage] Cooldown Reduction \d+% -> (\d{1,2})%""")
        val sheepHit = Regex("""Your Guided Sheep hit \d+ enem(?:y|ies) for [\d,.]+ damage\.""")
        val wishHeal = Regex(
            """Your Wish healed (?:you for [\d,.]+ health and granted you an absorption shield with [\d,.]+ health|your entire team for [\d,.]+ health and shielded them for [\d,.]+)!""",
        )
        val used = Regex("""Used (.+)!""")
        val available = Regex("""(?:Your \w+ ULTIMATE )?(.+) is now available!""")
        val readyToUse = Regex("""(.+) is ready to use! Press DROP to activate it!""")
    }
}

internal class SpringBootsCharge {
    private var highs = 0
    private var lows = 0

    var blocks = 0f
        private set

    val percent: Float get() = blocks / HEIGHTS.last() * 100f

    fun onPling(pitch: Float) {
        when {
            matches(pitch, LOW_PITCH) -> lows = (lows + 1).coerceAtMost(MAX_LOWS)
            HIGH_PITCHES.any { matches(pitch, it) } -> highs++
            else -> return
        }
        blocks = HEIGHTS[(lows + highs).coerceIn(HEIGHTS.indices)]
    }

    fun onFirework(pitch: Float) {
        if (RESET_PITCHES.any { matches(pitch, it) }) reset()
    }

    fun reset() {
        highs = 0
        lows = 0
        blocks = 0f
    }

    private fun matches(pitch: Float, expected: Float) = abs(pitch - expected) < PITCH_TOLERANCE

    private companion object {
        const val PITCH_TOLERANCE = 0.002f
        const val LOW_PITCH = 0.6984127f
        const val MAX_LOWS = 2
        val HIGH_PITCHES = floatArrayOf(0.82539684f, 0.8888889f, 0.93650794f, 1.0476191f, 1.1746032f, 1.3174603f, 1.7777778f)
        val RESET_PITCHES = floatArrayOf(0.0952381f, 1.6984127f)
        val HEIGHTS = floatArrayOf(
            0f, 3f, 6.5f, 9f, 11.5f, 13.5f, 16f, 18f, 19f, 20.5f, 22.5f, 25f, 26.5f, 28f, 29f, 30f, 31f, 33f, 34f, 35.5f,
            37f, 38f, 39.5f, 40f, 41f, 42.5f, 43.5f, 44f, 45f, 46f, 47f, 48f, 49f, 50f, 51f, 52f, 53f, 54f, 55f, 56f,
            57f, 58f, 59f, 60f, 61f,
        )
    }
}

internal class KeyHoldTimer {
    private val since = mutableMapOf<DoorKind, Long>()

    fun update(keys: DungeonKeyTracker, now: Long) {
        for (kind in DoorKind.entries) {
            if (keys.hasKey(kind)) since.putIfAbsent(kind, now) else since.remove(kind)
        }
    }

    fun held(now: Long): List<Pair<DoorKind, Long>> = since.entries.sortedBy { it.key }.map { it.key to now - it.value }

    fun clear() = since.clear()
}

internal class RequeueCooldown {
    private var readyAt = 0L

    fun observe(raw: String, playerName: String, now: Long) {
        val entered = raw.lineSequence()
            .map { stripFormatting(it).trim() }
            .firstNotNullOfOrNull { enteredFloor.matchEntire(it)?.groupValues?.get(1) } ?: return
        if (entered.equals(playerName, ignoreCase = true)) readyAt = now + COOLDOWN_MS
    }

    fun remaining(now: Long): Long? = (readyAt - now).takeIf { it > 0 }

    fun clear() {
        readyAt = 0
    }

    companion object {
        const val COOLDOWN_MS = 30_000L
        private val enteredFloor = Regex("""(?:\[[^]]+]\s+)*(\w{1,16}) entered (?:MM )?The Catacombs, (?:Entrance|Floor [IVX]+)!""")
    }
}

internal class SoloClearTimer {
    var clearedAtMs: Long? = null
        private set
    var deaths = 0
        private set

    fun observe(solo: Boolean, score: Int?, realMs: Long?, deaths: Int = 0) {
        if (clearedAtMs != null || !solo || score == null || realMs == null) return
        if (score < S_PLUS_SCORE) return
        clearedAtMs = realMs
        this.deaths = deaths
    }

    fun clear() {
        clearedAtMs = null
        deaths = 0
    }

    private companion object {
        const val S_PLUS_SCORE = 300
    }
}

internal object RunClock {
    private const val SCOREBOARD_STEP_MS = 1_000L

    fun lagMs(realMs: Long, scoreboardSeconds: Int): Long? {
        if (scoreboardSeconds <= 0) return null
        return (realMs - scoreboardSeconds * 1000L - SCOREBOARD_STEP_MS).coerceAtLeast(0)
    }

    fun format(millis: Long): String {
        val clamped = millis.coerceAtLeast(0)
        val minutes = clamped / 60_000
        val seconds = (clamped / 1000 % 60).toString().padStart(2, '0')
        return "$minutes:$seconds.${clamped % 1000 / 100}"
    }

    fun formatSeconds(millis: Long): String {
        val tenths = (millis.coerceAtLeast(0) + 99) / 100
        return "${tenths / 10}.${tenths % 10}s"
    }
}
