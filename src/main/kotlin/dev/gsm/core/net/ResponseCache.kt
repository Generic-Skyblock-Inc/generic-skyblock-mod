package dev.gsm.core.net

import kotlinx.serialization.json.JsonObject

internal class ResponseCache(private val maxEntries: Int, private val clock: () -> Long) {
    private class Entry(val value: JsonObject, val storedAt: Long)

    private val entries = object : LinkedHashMap<String, Entry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean = size > maxEntries
    }

    @Synchronized
    fun get(key: String, maxAgeMs: Long): JsonObject? {
        val entry = entries[key] ?: return null
        if (clock() - entry.storedAt >= maxAgeMs) return null
        return entry.value
    }

    @Synchronized
    fun put(key: String, value: JsonObject) {
        entries[key] = Entry(value, clock())
    }

    @Synchronized
    fun clear() = entries.clear()
}
