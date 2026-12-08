package dev.gsm.features.dungeons

import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting
import kotlin.math.abs
import kotlin.math.roundToLong

internal object DungeonUtilityLogic {
    const val RAGNAROCK_CAST_TICKS = 60L
    const val RAGNAROCK_BUFF_TICKS = 200L
    const val GYRO_COOLDOWN_TICKS = 600L
    const val TACTICAL_INSERTION_TICKS = 60L
    private const val TACTICAL_INSERTION_PITCH = 0.74603176f
    private const val TACTICAL_INSERTION_USE_WINDOW = 10L

    private val mageRow = Regex("""^(?:\[[^]]+]\s+)*([A-Za-z0-9_]{1,16})\s+.*?\(Mage\s+([IVXLCDM]+|[0-9]+)\)""", RegexOption.IGNORE_CASE)
    private val gravityStorm = Regex("""-\s*[0-9,]+\s+Mana\s+\(Gravity Storm\)""", RegexOption.IGNORE_CASE)

    data class Mage(val level: Int, val solo: Boolean)

    fun mageInParty(playerName: String, tabLines: List<String>): Mage? {
        val mages = tabLines.mapNotNull { line ->
            val match = mageRow.find(line.trim()) ?: return@mapNotNull null
            val (name, rawLevel) = match.destructured
            val level = rawLevel.toIntOrNull() ?: SkyBlockNumbers.parseRomanNumeral(rawLevel) ?: return@mapNotNull null
            name.lowercase() to level
        }.toMap()
        return mages[playerName.lowercase()]?.let { Mage(it, mages.size == 1) }
    }

    fun mageCooldownMultiplier(mage: Mage?): Double {
        if (mage == null) return 1.0
        val levelReduction = mage.level.coerceIn(0, 50) / 2
        return 0.75 - levelReduction * if (mage.solo) 0.02 else 0.01
    }

    fun gyroCooldownTicks(mage: Mage?): Long = (GYRO_COOLDOWN_TICKS * mageCooldownMultiplier(mage)).roundToLong()

    fun isGravityStormCast(message: String): Boolean = gravityStorm.containsMatchIn(message)

    fun isRagnarockStartSound(pitch: Float, volume: Float): Boolean =
        abs(pitch - 2f) < 0.01f && abs(volume - 0.55f) < 0.01f

    fun isRagnarockBuffSound(pitch: Float): Boolean = abs(pitch - 1.4920635f) < 0.01f

    fun isTacticalInsertionSound(pitch: Float): Boolean = abs(pitch - TACTICAL_INSERTION_PITCH) < 0.01f

    class TacticalInsertionTracker {
        private var usedAt: Long? = null
        private var startedAt: Long? = null

        fun used(tick: Long) {
            usedAt = tick
        }

        fun soundPlayed(tick: Long, pitch: Float): Boolean {
            val used = usedAt ?: return false
            if (tick - used > TACTICAL_INSERTION_USE_WINDOW || !isTacticalInsertionSound(pitch)) return false
            usedAt = null
            startedAt = tick
            return true
        }

        fun remaining(tick: Long): Long? {
            val started = startedAt ?: return null
            val left = TACTICAL_INSERTION_TICKS - (tick - started)
            if (left > 0) return left
            startedAt = null
            return null
        }

        fun clear() {
            usedAt = null
            startedAt = null
        }
    }

    class RagnarockTracker {
        enum class Phase { CAST, BUFF }

        data class Timer(val phase: Phase, val remainingTicks: Long)

        private sealed interface State {
            data object Idle : State
            data class Casting(val start: Long) : State
            data class Buffed(val start: Long) : State
        }

        private var state: State = State.Idle

        fun startCast(tick: Long): Boolean {
            update(tick)
            if (state != State.Idle) return false
            state = State.Casting(tick)
            return true
        }

        fun confirmBuff(tick: Long): Boolean {
            val casting = state as? State.Casting ?: return false
            if (tick - casting.start !in RAGNAROCK_CAST_TICKS - 4..RAGNAROCK_CAST_TICKS + 40) return false
            state = State.Buffed(tick)
            return true
        }

        fun cancelCast() {
            if (state is State.Casting) state = State.Idle
        }

        fun timer(tick: Long): Timer? {
            update(tick)
            return when (val current = state) {
                State.Idle -> null
                is State.Casting -> (RAGNAROCK_CAST_TICKS - (tick - current.start))
                    .takeIf { it > 0 }?.let { Timer(Phase.CAST, it) }
                is State.Buffed -> Timer(Phase.BUFF, RAGNAROCK_BUFF_TICKS - (tick - current.start))
            }
        }

        private fun update(tick: Long) {
            when (val current = state) {
                State.Idle -> Unit
                is State.Casting -> if (tick - current.start > RAGNAROCK_CAST_TICKS + 40) clear()
                is State.Buffed -> if (tick - current.start >= RAGNAROCK_BUFF_TICKS) clear()
            }
        }

        fun clear() {
            state = State.Idle
        }
    }

    class GyroTracker {
        private var cooldownUntil = 0L
        private var cooldownTicks = 0L

        fun confirmCast(tick: Long, mage: Mage?): Boolean {
            if (remaining(tick) > 0) return false
            cooldownTicks = gyroCooldownTicks(mage)
            cooldownUntil = tick + cooldownTicks
            return true
        }

        fun remaining(tick: Long): Long = (cooldownUntil - tick).coerceAtLeast(0)

        fun remainingFraction(tick: Long): Float {
            val remaining = remaining(tick)
            return if (remaining == 0L) 0f else (remaining.toFloat() / cooldownTicks).coerceIn(0f, 1f)
        }

        fun clear() {
            cooldownUntil = 0
            cooldownTicks = 0
        }
    }

    class SecretChimeTracker {
        enum class Kind { CHEST, LEVER, ESSENCE, BAT }

        data class Secret(val position: Long, val kind: Kind)

        private data class Click(val secret: Secret, val readyAt: Long)

        private val recent = mutableMapOf<Secret, Long>()
        private val pending = ArrayDeque<Click>()
        private var lastChest: Click? = null

        fun observe(secret: Secret, tick: Long, chestWaitTicks: Long = 8): Boolean {
            if (recent[secret]?.let { tick < it } == true) return false
            val readyAt = tick + if (secret.kind == Kind.CHEST) chestWaitTicks else 0
            recent[secret] = maxOf(tick + 8, readyAt + 1)
            val click = Click(secret, readyAt)
            pending.add(click)
            if (secret.kind == Kind.CHEST) lastChest = click
            return true
        }

        fun undoLockedChest(): Boolean {
            val locked = lastChest ?: return false
            lastChest = null
            if (!pending.remove(locked)) return false
            recent.remove(locked.secret)
            return true
        }

        fun drain(tick: Long): Int {
            var count = 0
            val iterator = pending.iterator()
            while (iterator.hasNext()) {
                val click = iterator.next()
                if (click.readyAt > tick) continue
                iterator.remove()
                if (lastChest === click) lastChest = null
                count++
            }
            recent.entries.removeIf { it.value <= tick }
            return count
        }

        fun clear() {
            recent.clear()
            pending.clear()
            lastChest = null
        }
    }
}

internal object SecretChestMenu {
    private val titles = setOf("Chest", "Large Chest")

    fun isSecretChest(title: String): Boolean = title in titles
}

internal data class BreakerCharges(val current: Int, val max: Int) {
    val full: Boolean get() = current >= max

    val secondsToFull: Int get() = ((max - current).coerceAtLeast(0) + REGEN_PER_SECOND - 1) / REGEN_PER_SECOND

    companion object {
        const val ITEM_ID = "DUNGEONBREAKER"
        private const val REGEN_PER_SECOND = 2
        private val charges = Regex("""Charges: (\d+)/(\d+)⸕""")

        fun parse(lore: List<String>): BreakerCharges? = lore.firstNotNullOfOrNull { line ->
            val (current, max) = charges.find(stripFormatting(line))?.destructured ?: return@firstNotNullOfOrNull null
            val currentCharges = current.toIntOrNull() ?: return@firstNotNullOfOrNull null
            val maxCharges = max.toIntOrNull() ?: return@firstNotNullOfOrNull null
            BreakerCharges(currentCharges, maxCharges).takeIf { it.max > 0 }
        }
    }
}
