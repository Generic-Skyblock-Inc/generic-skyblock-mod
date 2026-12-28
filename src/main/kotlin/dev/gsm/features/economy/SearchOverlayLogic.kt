package dev.gsm.features.economy

import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.util.JsonStore
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import net.minecraft.client.gui.font.TextFieldHelper
import net.minecraft.client.input.KeyEvent
import java.io.IOException
import java.nio.file.Path

internal enum class SearchLocation(val key: String, val label: String) {
    AUCTION("auction", "Auction House"),
    BAZAAR("bazaar", "Bazaar"),
}

internal data class SearchSign(val inputLines: Int, val currentQuery: String)

private val lineBreakOrTab = Regex("""\R|\t""")

internal class SearchQueryEditor(
    initial: String, private val limit: Int, private val readClipboard: () -> String, writeClipboard: (String) -> Unit,
) {
    var value = initial.take(limit)
        private set
    private val field = TextFieldHelper({ value }, { value = it }, readClipboard, writeClipboard) { it.length <= limit }
    val caret get() = field.cursorPos
    val anchor get() = field.selectionPos

    fun replace(value: String) {
        field.selectAll()
        insert(value)
    }

    fun insert(text: String) {
        val available = limit - value.length + kotlin.math.abs(caret - anchor)
        val clipped = text.replace(lineBreakOrTab, " ").filterNot(Char::isISOControl).take(available).dropLastWhile(Char::isHighSurrogate)
        if (clipped.isNotEmpty()) field.insertText(clipped)
    }

    fun key(key: KeyEvent) {
        when {
            key.isPaste -> insert(readClipboard())
            key.isCopy -> if (field.isSelecting) field.copy()
            key.isCut -> if (field.isSelecting) field.cut()
            else -> field.keyPressed(key)
        }
    }
}

internal data class SearchResultWindow(val first: Int, val count: Int) {
    companion object {
        fun fit(total: Int, capacity: Int, offset: Int, reveal: Int = -1): SearchResultWindow {
            val count = capacity.coerceIn(0, total)
            var first = offset.coerceIn(0, total - count)
            if (count > 0 && reveal in 0 until total) first = first.coerceIn(reveal - count + 1, reveal)
            return SearchResultWindow(first, count)
        }
    }
}

internal object SearchOverlayLogic {
    const val SIGN_LINE_LIMIT = 15
    private const val QUERY_PROMPT = "enter query"
    private const val MIN_MARKER = 6
    private val tieredSuffix = Regex(""";\d+$""")
    private val trailingLevel = Regex("""_(\d{1,2})$""")
    private val whitespace = Regex("""\s+""")
    private val lowercaseWords = setOf("of", "the", "and", "a", "an", "in", "on", "to", "for")

    fun searchSign(lines: List<String>): SearchSign? {
        val clean = lines.map { stripFormatting(it).trim() }
        val prompt = clean.indexOfFirst { it.equals(QUERY_PROMPT, ignoreCase = true) }
        if (prompt < 1) return null
        val marker = clean.indexOfFirst { it.length >= MIN_MARKER && it.all { char -> char == '^' } }
        val inputLines = if (marker in 1 until prompt) marker else prompt
        val query = clean.take(inputLines).filter(String::isNotEmpty).joinToString(" ")
        return SearchSign(inputLines, query)
    }

    fun location(containerTitle: String?): SearchLocation? {
        val title = containerTitle?.let(::stripFormatting) ?: return null
        return when {
            title.contains("Auction", ignoreCase = true) -> SearchLocation.AUCTION
            title.contains("Bazaar", ignoreCase = true) -> SearchLocation.BAZAAR
            else -> null
        }
    }

    fun maxQueryLength(inputLines: Int): Int = inputLines.coerceAtLeast(1) * SIGN_LINE_LIMIT

    fun signLines(query: String, inputLines: Int): List<String> {
        val lineCount = inputLines.coerceAtLeast(1)
        val text = normalizeQuery(query).let { if (it.startsWith("null", ignoreCase = true)) "\"$it\"" else it }
            .take(maxQueryLength(lineCount))
        val lines = wrap(text, lineCount)
        return lines + List(lineCount - lines.size) { "" }
    }

    private fun wrap(text: String, lineCount: Int): List<String> {
        val lines = mutableListOf<String>()
        var rest = text
        while (rest.isNotEmpty() && lines.size < lineCount) {
            if (rest.length <= SIGN_LINE_LIMIT) {
                lines += rest
                break
            }
            val linesAfter = lineCount - lines.size - 1
            val wordBreak = rest.lastIndexOf(' ', SIGN_LINE_LIMIT)
                .takeIf { it > 0 && rest.substring(it).trim().length <= linesAfter * SIGN_LINE_LIMIT }
            val breakAt = wordBreak ?: SIGN_LINE_LIMIT
            lines += rest.substring(0, breakAt).trimEnd()
            rest = rest.substring(breakAt).trim()
        }
        return lines
    }

    fun normalizeQuery(query: String): String = whitespace.replace(query.trim(), " ")

    fun nameForId(id: String, location: SearchLocation, repo: NeuRepoIndex? = null): String? {
        if (id.isBlank()) return null
        val base = id.replace(tieredSuffix, "")
        if (base.startsWith("ENCHANTMENT_")) {
            return enchantmentName(base.removePrefix("ENCHANTMENT_"), location)?.takeIf(String::isNotEmpty)
        }
        repoName(id, repo)?.let { return it }
        if (':' in id) return null
        return when {
            base.startsWith("ESSENCE_") -> "${words(base.removePrefix("ESSENCE_"))} Essence"
            base.startsWith("SHARD_") -> "${words(base.removePrefix("SHARD_"))} Shard"
            else -> words(base)
        }?.takeIf(String::isNotEmpty)
    }

    fun idsByName(ids: Collection<String>, location: SearchLocation, repo: NeuRepoIndex? = null): Map<String, String> =
        buildMap { for (id in ids) nameForId(id, location, repo)?.let { putIfAbsent(it, id) } }

    private fun repoName(id: String, repo: NeuRepoIndex?): String? {
        if (repo == null) return null
        val item = repo.item(id) ?: if (':' in id) repo.item(id.replace(':', '-')) else null
        return item?.displayName?.let(ItemValueNames::cleanName)?.takeIf(String::isNotEmpty)
    }

    fun suggestions(query: String, names: Collection<String>, limit: Int): List<String> {
        val needle = normalizeQuery(query).lowercase()
        if (needle.isEmpty() || limit <= 0) return emptyList()
        val terms = needle.split(' ')
        return names.mapNotNull { name -> rank(name.lowercase(), needle, terms)?.let { suggestion(name, it) } }
            .sortedWith(compareBy(Suggestion::rank, { it.base.length }, Suggestion::base, Suggestion::level))
            .map { it.name }
            .distinct()
            .take(limit)
    }

    private class Suggestion(val name: String, val rank: Int, val base: String, val level: Int)

    private fun suggestion(name: String, rank: Int): Suggestion {
        val suffix = name.substringAfterLast(' ', "")
        val level = suffix.toIntOrNull() ?: SkyBlockNumbers.parseRomanNumeral(suffix)
        return if (level == null) Suggestion(name, rank, name, 0) else Suggestion(name, rank, name.substringBeforeLast(' '), level)
    }

    fun filteredHistory(query: String, history: List<String>, suggestions: List<String>): List<String> {
        val needle = normalizeQuery(query).lowercase()
        val terms = needle.split(' ')
        return history.filter { recent ->
            suggestions.none { it.equals(recent, true) } && (needle.isEmpty() || rank(recent.lowercase(), needle, terms) != null)
        }
    }

    private fun rank(name: String, needle: String, terms: List<String>): Int? {
        val words = name.split(' ', '-', '\'')
        return when {
            name == needle -> 0
            name.startsWith(needle) -> 1
            words.any { it.startsWith(needle) } -> 2
            terms.all { term -> words.any { it.startsWith(term) } } -> 3
            needle in name -> 4
            else -> null
        }
    }

    private fun enchantmentName(rest: String, location: SearchLocation): String? {
        val level = trailingLevel.find(rest) ?: return words(rest)
        val name = words(rest.removeRange(level.range)) ?: return null
        if (location == SearchLocation.AUCTION) return name
        val number = level.groupValues[1].toInt()
        return if (number in 1..10) "$name ${SkyBlockNumbers.toRomanNumeral(number)}" else "$name $number"
    }

    private fun words(id: String): String? {
        val parts = id.split('_').filter(String::isNotEmpty)
        if (parts.isEmpty()) return null
        return parts.mapIndexed { index, part ->
            val lower = part.lowercase()
            if (index > 0 && lower in lowercaseWords) lower else lower.replaceFirstChar(Char::uppercaseChar)
        }.joinToString(" ")
    }
}

internal class SearchHistory(private val capacity: Int) {
    private val entries = LinkedHashMap<SearchLocation, MutableList<String>>()

    fun recent(location: SearchLocation): List<String> = entries[location].orEmpty().toList()

    fun record(location: SearchLocation, query: String): Boolean {
        val text = SearchOverlayLogic.normalizeQuery(query)
        if (text.isEmpty()) return false
        val list = entries.getOrPut(location) { mutableListOf() }
        if (list.firstOrNull() == text) return false
        list.removeAll { it.equals(text, ignoreCase = true) }
        list.add(0, text)
        while (list.size > capacity) list.removeAt(list.lastIndex)
        return true
    }

    fun remove(location: SearchLocation, query: String): Boolean = entries[location]?.remove(query) == true

    fun encode(): Map<String, List<String>> = entries.filterValues(List<String>::isNotEmpty).mapKeys { it.key.key }

    fun replaceWith(stored: Map<String, List<String>>) {
        entries.clear()
        for (location in SearchLocation.entries) {
            val saved = stored[location.key] ?: continue
            for (query in saved.asReversed()) record(location, query)
        }
    }
}

internal class SearchHistoryStore(resolvePath: () -> Path, capacity: Int) {
    constructor(path: Path, capacity: Int) : this({ path }, capacity)

    private val data by lazy {
        JsonStore<Map<String, List<String>>>(
            resolvePath(), "gsm-search-history-", MapSerializer(String.serializer(), ListSerializer(String.serializer())),
            emptyMap(), Map<String, List<String>>::isEmpty,
        )
    }
    val history = SearchHistory(capacity)
    var readable = false
        private set

    fun load(): Exception? {
        if (readable) return null
        val stored = try {
            data.load()
        } catch (unreadable: IOException) {
            return unreadable
        } catch (corrupt: IllegalArgumentException) {
            readable = true
            return corrupt
        }
        history.replaceWith(stored)
        readable = true
        return null
    }

    fun save(): Boolean {
        if (!readable) return false
        data.save(history.encode())
        return true
    }
}
