package dev.gsm.util

internal class SwapGrace<T : Any>(private val graceMs: Long = DEFAULT_GRACE_MS) {
    private var held: T? = null
    private var heldAt = 0L

    fun update(current: T?, now: Long) {
        if (current == null) return
        held = current
        heldAt = now
    }

    fun value(now: Long): T? = held?.takeIf { now - heldAt <= graceMs }

    fun clear() {
        held = null
    }

    companion object {
        const val DEFAULT_GRACE_MS = 10_000L
    }
}
