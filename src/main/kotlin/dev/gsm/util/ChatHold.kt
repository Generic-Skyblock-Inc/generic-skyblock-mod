package dev.gsm.util

internal class ChatHold<T>(private val deliver: (T) -> Unit) {
    private val held = ArrayDeque<T>()
    private var lineArrivedThisTick = false
    private var blockOpenTicks: Int? = null

    fun lineArriving() {
        lineArrivedThisTick = true
    }

    fun lineReceived(plain: String) {
        lineArrivedThisTick = true
        if (isChatSeparator(plain)) blockOpenTicks = if (blockOpenTicks == null) 0 else null
    }

    fun send(message: T) {
        if (lineArrivedThisTick || blockOpenTicks != null || held.isNotEmpty()) held += message else deliver(message)
    }

    fun tick() {
        lineArrivedThisTick = false
        blockOpenTicks = blockOpenTicks?.plus(1)?.takeIf { it < BLOCK_TIMEOUT_TICKS }
        if (blockOpenTicks == null) release()
    }

    fun reset() {
        lineArrivedThisTick = false
        blockOpenTicks = null
        release()
    }

    private fun release() {
        while (held.isNotEmpty()) deliver(held.removeFirst())
    }

    companion object {
        const val BLOCK_TIMEOUT_TICKS = 10
    }
}

internal fun isChatSeparator(plain: String): Boolean {
    val line = plain.trim()
    return line.length >= MIN_SEPARATOR_LENGTH && line.all { it in SEPARATOR_CHARS }
}

private const val MIN_SEPARATOR_LENGTH = 16
private const val SEPARATOR_CHARS = "▬-"
