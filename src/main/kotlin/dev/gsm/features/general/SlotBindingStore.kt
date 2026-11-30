package dev.gsm.features.general

import dev.gsm.util.JsonFiles
import java.nio.file.Path

internal class SlotBindingStore(private val path: Path) {
    var bindings = emptyMap<Int, Int>()
        private set

    fun load() {
        bindings = JsonFiles.readRecoverable(path) { content, _ ->
            val stored = JsonFiles.prettyJson.decodeFromString<Map<Int, Int>>(content)
            require(stored.all { (inventory, hotbar) -> SlotBindingLogic.isInventory(inventory) && SlotBindingLogic.isHotbar(hotbar) }) {
                "Invalid slot binding"
            }
            stored
        }.orEmpty()
    }

    fun bind(inventory: Int, hotbar: Int) {
        require(SlotBindingLogic.isInventory(inventory) && SlotBindingLogic.isHotbar(hotbar))
        save(bindings + (inventory to hotbar))
    }

    fun unbind(inventory: Int) = save(bindings - inventory)

    private fun save(next: Map<Int, Int>) {
        JsonFiles.writeAtomic(path, "gsm-slot-binding-", JsonFiles.prettyJson.encodeToString(next.entries.sortedBy { it.key }.associate { it.key to it.value }))
        bindings = next
    }
}
