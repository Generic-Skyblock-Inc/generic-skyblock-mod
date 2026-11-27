package dev.gsm.features.render

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap
import net.minecraft.network.chat.Component

internal class EntityLabelCache(private val capacity: Int = 2_048) {
    private class Entry(val key: Any, val result: Component?)

    private val entries = Int2ObjectOpenHashMap<Entry>()
    private var settings = Int.MIN_VALUE

    fun resolve(entityId: Int, key: Any, settings: Int, input: Component, transform: (Component) -> Component?): Component? {
        if (settings != this.settings) {
            entries.clear()
            this.settings = settings
        }
        val cached = entries.get(entityId)
        if (cached != null && cached.key === key) return cached.result
        if (entries.size >= capacity) entries.clear()
        val result = transform(input)
        entries.put(entityId, Entry(key, result))
        return result
    }

    fun clear() {
        entries.clear()
    }
}
