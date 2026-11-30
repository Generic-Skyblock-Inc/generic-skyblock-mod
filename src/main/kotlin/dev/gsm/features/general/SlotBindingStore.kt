package dev.gsm.features.general

import dev.gsm.util.JsonFiles
import java.io.IOException
import java.nio.file.Path

internal class SlotBindingStore(private val path: Path) {
    private var writable = true
    var bindings = emptyMap<Int, Int>()
        private set

    fun load() {
        writable = false
        bindings = JsonFiles.readRecoverable(path) { content, _ ->
            val stored = JsonFiles.prettyJson.decodeFromString<Map<Int, Int>>(content)
            require(stored.all { (inventory, hotbar) -> SlotBindingLogic.isInventory(inventory) && SlotBindingLogic.isHotbar(hotbar) }) {
                "Invalid slot binding"
            }
            stored
        }.orEmpty()
        writable = true
    }

    fun bind(inventory: Int, hotbar: Int) {
        require(SlotBindingLogic.isInventory(inventory) && SlotBindingLogic.isHotbar(hotbar))
        save(bindings + (inventory to hotbar))
    }

    fun unbind(inventory: Int) = save(bindings - inventory)

    private fun save(next: Map<Int, Int>) {
        if (!writable) throw IOException("reload slot bindings before saving")
        val content = if (next.isEmpty()) null else JsonFiles.prettyJson.encodeToString<Map<Int, Int>>(next.toSortedMap())
        JsonFiles.writeOrDelete(path, "gsm-slot-binding-", content)
        bindings = next
    }
}
