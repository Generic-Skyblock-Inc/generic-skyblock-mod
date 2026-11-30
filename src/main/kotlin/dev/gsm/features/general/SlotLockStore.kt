package dev.gsm.features.general

import dev.gsm.util.JsonFiles
import java.io.IOException
import java.nio.file.Path

internal class SlotLockStore(private val path: Path) {
    private var locked = emptySet<Int>()
    private var writable = true
    val isEmpty: Boolean get() = locked.isEmpty()

    fun load() {
        writable = false
        locked = JsonFiles.readRecoverable(path) { content, _ ->
            val slots = JsonFiles.prettyJson.decodeFromString<Set<Int>>(content)
            require(slots.all(::validIndex)) { "Invalid inventory slot index" }
            slots
        }.orEmpty()
        writable = true
    }

    fun toggle(index: Int): Boolean {
        require(validIndex(index))
        if (!writable) throw IOException("reload locked slots before saving")
        val next = if (index in locked) locked - index else locked + index
        val content = if (next.isEmpty()) null else JsonFiles.prettyJson.encodeToString(next.sorted())
        JsonFiles.writeOrDelete(path, "gsm-slot-lock-", content)
        locked = next
        return index in locked
    }

    fun protects(index: Int?): Boolean = index != null && index in locked

    fun protectsClick(target: Int?, swapTarget: Int? = null): Boolean = protects(target) || protects(swapTarget)

    companion object {
        fun validIndex(index: Int): Boolean = index in 0..40
    }
}
