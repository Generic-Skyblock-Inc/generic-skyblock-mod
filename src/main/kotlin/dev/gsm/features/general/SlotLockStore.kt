package dev.gsm.features.general

import dev.gsm.util.JsonFiles
import java.nio.file.Path

internal class SlotLockStore(private val path: Path) {
    private var locked = emptySet<Int>()
    val isEmpty: Boolean get() = locked.isEmpty()

    fun load() {
        locked = JsonFiles.readRecoverable(path) { content, _ ->
            val slots = JsonFiles.prettyJson.decodeFromString<Set<Int>>(content)
            require(slots.all(::validIndex)) { "Invalid inventory slot index" }
            slots
        }.orEmpty()
    }

    fun toggle(index: Int): Boolean {
        require(validIndex(index))
        val next = if (index in locked) locked - index else locked + index
        JsonFiles.writeAtomic(path, "gsm-slot-lock-", JsonFiles.prettyJson.encodeToString(next.sorted()))
        locked = next
        return index in locked
    }

    fun protects(index: Int?): Boolean = index != null && index in locked

    fun protectsClick(target: Int?, swapTarget: Int? = null): Boolean = protects(target) || protects(swapTarget)

    companion object {
        fun validIndex(index: Int): Boolean = index in 0..40
    }
}
