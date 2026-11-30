package dev.gsm.features.events.diana

import net.minecraft.core.BlockPos
import net.minecraft.world.phys.Vec3

internal class BurrowMap {
    enum class GuessSource(val label: String) { SPADE("guess"), ARROW("arrow") }

    data class Burrow(val pos: BlockPos, val type: BurrowType, val foundMs: Long) {
        internal var unseenTicks = 0
    }

    class Guess internal constructor(val source: GuessSource, val candidates: List<BlockPos>, val createdMs: Long) {
        var index = 0
            private set
        internal var unseenTicks = 0
        val pos: BlockPos get() = candidates[index]

        internal fun advance(): Boolean {
            if (index + 1 >= candidates.size) return false
            index++
            unseenTicks = 0
            return true
        }
    }

    enum class Found { NEW, TYPED, NONE }

    private val burrows = LinkedHashMap<BlockPos, Burrow>()
    private val guessList = mutableListOf<Guess>()
    private val removedAt = HashMap<BlockPos, Long>()

    var version = 0
        private set

    val allBurrows: Collection<Burrow> get() = burrows.values
    val guesses: List<Guess> get() = guessList

    fun burrow(pos: BlockPos): Burrow? = burrows[pos]

    fun particle(pos: BlockPos, type: BurrowType, now: Long): Found {
        removedAt[pos]?.let { if (now - it < REMOVED_IGNORE_MS) return Found.NONE else removedAt.remove(pos) }
        val existing = burrows[pos]
        val resolved = if (type == BurrowType.UNKNOWN) existing?.type ?: BurrowType.UNKNOWN else type
        if (existing != null && existing.type == resolved) {
            existing.unseenTicks = 0
            return Found.NONE
        }
        burrows[pos] = Burrow(pos, resolved, existing?.foundMs ?: now)
        guessList.removeAll { guess -> resolves(guess, pos) }
        version++
        return if (existing == null) Found.NEW else Found.TYPED
    }

    fun markType(pos: BlockPos, type: BurrowType, now: Long) {
        val existing = burrows[pos]
        if (existing?.type == type) return
        burrows[pos] = Burrow(pos, type, existing?.foundMs ?: now)
        guessList.removeAll { it.pos == pos }
        version++
    }

    fun remove(pos: BlockPos, now: Long) {
        removedAt[pos] = now
        val removedBurrow = burrows.remove(pos) != null
        val removedGuess = guessList.removeAll { guess -> resolves(guess, pos) }
        if (removedBurrow || removedGuess) version++
    }

    fun addGuess(source: GuessSource, candidates: List<BlockPos>, now: Long): Guess? {
        val first = candidates.firstOrNull() ?: return null
        if (first in burrows || guessList.any { it.pos == first }) return null
        return Guess(source, candidates, now).also {
            guessList += it
            version++
        }
    }

    fun removeGuess(guess: Guess) {
        if (guessList.remove(guess)) version++
    }

    fun clearGuesses() {
        if (guessList.isEmpty()) return
        guessList.clear()
        version++
    }

    fun tickUnseen(player: Vec3, particlesVisible: Boolean) {
        val shownSq = SHOWN_RANGE * SHOWN_RANGE
        fun inParticleRange(pos: BlockPos) = particlesVisible && Vec3.atCenterOf(pos).distanceToSqr(player) <= shownSq
        val removed = burrows.values.removeAll { burrow ->
            burrow.unseenTicks = if (inParticleRange(burrow.pos)) burrow.unseenTicks + 1 else 0
            burrow.unseenTicks >= UNSEEN_TICKS
        }
        if (removed) version++

        val iterator = guessList.iterator()
        while (iterator.hasNext()) {
            val guess = iterator.next()
            if (!inParticleRange(guess.pos)) {
                guess.unseenTicks = 0
                continue
            }
            if (++guess.unseenTicks < UNSEEN_TICKS) continue
            if (!guess.advance()) iterator.remove()
            version++
        }
    }

    fun expire(now: Long) {
        val burrowsBefore = burrows.size
        val guessesBefore = guessList.size
        burrows.values.removeAll { now - it.foundMs > LIFETIME_MS }
        guessList.removeAll { now - it.createdMs > LIFETIME_MS }
        removedAt.values.removeAll { now - it >= REMOVED_IGNORE_MS }
        if (burrows.size != burrowsBefore || guessList.size != guessesBefore) version++
    }

    fun nearest(player: Vec3): BlockPos? =
        (burrows.keys.asSequence() + guessList.asSequence().map { it.pos }).minByOrNull { Vec3.atCenterOf(it).distanceToSqr(player) }

    fun clear() {
        if (burrows.isEmpty() && guessList.isEmpty() && removedAt.isEmpty()) return
        burrows.clear()
        guessList.clear()
        removedAt.clear()
        version++
    }

    private fun resolves(guess: Guess, pos: BlockPos) = when (guess.source) {
        GuessSource.ARROW -> guess.pos == pos
        GuessSource.SPADE -> guess.pos.distSqr(pos) <= SPADE_MATCH_SQ
    }

    companion object {
        const val SHOWN_RANGE = 28.0
        const val UNSEEN_TICKS = 40
        const val LIFETIME_MS = 30 * 60 * 1000L
        private const val REMOVED_IGNORE_MS = 1000L
        private const val SPADE_MATCH_SQ = 9.0
    }
}
