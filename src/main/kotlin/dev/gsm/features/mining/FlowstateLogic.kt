package dev.gsm.features.mining

import net.minecraft.nbt.CompoundTag

internal object FlowstateLogic {
    const val STREAK_WINDOW_MS = 10_000L
    const val MAX_STREAK = 200
    private const val ENCHANT_ID = "ultimate_flowstate"

    fun level(customData: CompoundTag?): Int? =
        customData?.getCompound("enchantments")?.orElse(null)?.getInt(ENCHANT_ID)?.orElse(null)?.takeIf { it > 0 }

    class MinedBlockDetector<P : Any, S : Any> {
        private var watchedPosition: P? = null
        private var watchedState: S? = null

        fun tick(target: P?, stateAt: (P) -> S): Boolean {
            val previous = watchedPosition
            val mined = previous != null && stateAt(previous) != watchedState
            watchedPosition = target
            watchedState = target?.let(stateAt)
            return mined
        }

        fun clear() {
            watchedPosition = null
            watchedState = null
        }
    }

    class Streak {
        var blocks = 0
            private set
        private var endsAt = 0L

        fun mined(now: Long) {
            if (now >= endsAt) blocks = 0
            blocks++
            endsAt = now + STREAK_WINDOW_MS
        }

        fun expire(now: Long) {
            if (now >= endsAt) blocks = 0
        }

        fun remainingMs(now: Long): Long = if (blocks == 0) 0 else (endsAt - now).coerceAtLeast(0)

        fun speedBonus(level: Int): Int = blocks.coerceAtMost(MAX_STREAK) * level

        fun clear() {
            blocks = 0
            endsAt = 0
        }
    }
}
