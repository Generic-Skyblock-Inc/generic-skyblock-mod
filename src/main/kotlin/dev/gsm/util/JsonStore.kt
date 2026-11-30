package dev.gsm.util

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.io.IOException
import java.nio.charset.CharacterCodingException
import java.nio.file.Path

internal open class JsonStore<T>(
    private val path: Path,
    private val tempPrefix: String,
    private val serializer: KSerializer<T & Any>,
    private val default: T,
    private val isEmpty: (T & Any) -> Boolean = { false },
) {
    private var loadFailure: Exception? = null

    @Synchronized
    open fun load(): T = try {
        val value = JsonFiles.readRecoverable(path) { content, _ ->
            JsonFiles.prettyJson.decodeFromString(serializer, content)
        } ?: default
        loadFailure = null
        value
    } catch (error: Exception) {
        if (error is IOException || error is IllegalArgumentException || error is SecurityException) loadFailure = error
        throw error
    }

    @Synchronized
    open fun save(value: T & Any) {
        val empty = isEmpty(value)
        loadFailure?.let {
            val backedUp = it is IllegalArgumentException || it is CharacterCodingException
            if (empty || !backedUp) throw IOException("reload ${path.fileName} before saving", it)
        }
        val content = if (empty) null else JsonFiles.prettyJson.encodeToString(serializer, value)
        JsonFiles.writeOrDelete(path, tempPrefix, content)
        loadFailure = null
    }
}

internal open class SortedMapStore<V>(
    path: Path, tempPrefix: String, valueSerializer: KSerializer<V>, isEmpty: (Map<String, V>) -> Boolean = { false },
) : JsonStore<Map<String, V>>(path, tempPrefix, MapSerializer(String.serializer(), valueSerializer), emptyMap(), isEmpty) {
    override fun save(value: Map<String, V>) = super.save(value.toSortedMap())
}
