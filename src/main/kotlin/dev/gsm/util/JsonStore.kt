package dev.gsm.util

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.nio.file.Path

internal open class JsonStore<T>(
    private val path: Path,
    private val tempPrefix: String,
    private val serializer: KSerializer<T & Any>,
    private val default: T,
) {
    open fun load(): T = JsonFiles.readRecoverable(path) { content, _ ->
        JsonFiles.prettyJson.decodeFromString(serializer, content)
    } ?: default

    open fun save(value: T & Any) {
        JsonFiles.writeAtomic(path, tempPrefix, JsonFiles.prettyJson.encodeToString(serializer, value))
    }
}

internal open class SortedMapStore<V>(path: Path, tempPrefix: String, valueSerializer: KSerializer<V>) :
    JsonStore<Map<String, V>>(path, tempPrefix, MapSerializer(String.serializer(), valueSerializer), emptyMap()) {
    override fun save(value: Map<String, V>) = super.save(value.toSortedMap())
}
