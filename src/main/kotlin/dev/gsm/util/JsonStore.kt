package dev.gsm.util

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.SetSerializer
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
            JsonFiles.prettyJson.decodeFromString(serializer, content).also(::validate)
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

    protected open fun validate(value: T & Any) = Unit
}

internal open class SortedMapStore<V>(
    path: Path, tempPrefix: String, valueSerializer: KSerializer<V>, isEmpty: (Map<String, V>) -> Boolean = { false },
) : JsonStore<Map<String, V>>(path, tempPrefix, MapSerializer(String.serializer(), valueSerializer), emptyMap(), isEmpty) {
    override fun save(value: Map<String, V>) = super.save(value.toSortedMap())
}

internal open class ToggleSetStore<E : Comparable<E>>(
    path: Path, tempPrefix: String, elementSerializer: KSerializer<E>, private val invalidMessage: String,
    private val valid: (E) -> Boolean,
) {
    private val data = object : JsonStore<Set<E>>(path, tempPrefix, SetSerializer(elementSerializer), emptySet(), Set<E>::isEmpty) {
        override fun validate(value: Set<E>) = require(value.all(valid)) { invalidMessage }
    }
    private var entries = emptySet<E>()
    val isEmpty: Boolean get() = entries.isEmpty()

    fun load() {
        entries = data.load()
    }

    fun toggle(entry: E): Boolean {
        require(valid(entry))
        val next = if (entry in entries) entries - entry else entries + entry
        data.save(next.toSortedSet())
        entries = next
        return entry in entries
    }

    operator fun contains(entry: E?): Boolean = entry != null && entry in entries
}
