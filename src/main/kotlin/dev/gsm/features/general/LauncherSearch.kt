package dev.gsm.features.general

import dev.gsm.core.feature.Category
import dev.gsm.util.JsonStore
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.nio.file.Path

internal enum class LaunchKind { FEATURE, SETTING, PAGE, SHORTCUT, ALIAS, COMMAND }

internal class LaunchAction(val label: String, val keepOpen: Boolean, val run: () -> Unit)

internal class LaunchEntry(
    val id: String,
    val kind: LaunchKind,
    val title: String,
    val detail: String,
    val primary: LaunchAction,
    val secondary: LaunchAction? = null,
    val keywords: List<String> = emptyList(),
    val category: Category? = null,
    val here: Boolean = false,
    val state: (() -> Boolean)? = null,
) {
    internal val titleWords by lazy { LauncherSearch.words(title) }
    internal val otherWords by lazy { (keywords + detail).flatMap(LauncherSearch::words) }
}

internal sealed interface LaunchRow {
    data class Header(val label: String) : LaunchRow
    data class Item(val entry: LaunchEntry, val number: Int?) : LaunchRow
}

internal object LauncherSearch {
    const val FREQUENT_LIMIT = 6
    const val FREQUENT_MIN_SCORE = LaunchUses.USE / 2
    const val NUMBERED = 9

    fun rows(entries: List<LaunchEntry>, query: String, uses: Map<String, Int>, hereLabel: String?): List<LaunchRow> {
        val sections = if (query.isBlank()) browse(entries, uses, hereLabel) else listOf(null to rank(entries, query, uses))
        var number = 0
        return buildList {
            for ((label, items) in sections) {
                if (items.isEmpty()) continue
                if (label != null) add(LaunchRow.Header(label))
                for (entry in items) add(LaunchRow.Item(entry, if (number < NUMBERED) ++number else null))
            }
        }
    }

    fun rank(entries: List<LaunchEntry>, query: String, uses: Map<String, Int>): List<LaunchEntry> {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return entries
        val terms = needle.split(whitespace)
        return entries.mapNotNull { entry -> score(entry, needle, terms)?.let { entry to it + bonus(entry, uses) } }
            .sortedWith(compareByDescending<Pair<LaunchEntry, Int>> { it.second }.thenBy { it.first.title.length }.thenBy { it.first.title })
            .map { it.first }
    }

    private fun browse(entries: List<LaunchEntry>, uses: Map<String, Int>, hereLabel: String?): List<Pair<String?, List<LaunchEntry>>> {
        val frequent = entries.filter { (uses[it.id] ?: 0) >= FREQUENT_MIN_SCORE }
            .sortedWith(compareByDescending<LaunchEntry> { uses.getValue(it.id) }.thenBy { it.title })
            .take(FREQUENT_LIMIT)
        val shown = frequent.mapTo(HashSet()) { it.id }
        fun rest(filter: (LaunchEntry) -> Boolean) = entries.filter { it.id !in shown && filter(it) }
        return listOf(
            "Frequent" to frequent,
            (hereLabel ?: "Here") to rest { it.here && it.kind == LaunchKind.FEATURE }.sortedBy { it.title },
            "Menus" to rest { it.kind == LaunchKind.PAGE },
            "Aliases" to rest { it.kind == LaunchKind.ALIAS },
            "Warps & Shortcuts" to rest { it.kind == LaunchKind.SHORTCUT },
        )
    }

    private fun score(entry: LaunchEntry, needle: String, terms: List<String>): Int? {
        val title = entry.title.lowercase()
        val words = entry.titleWords
        return when {
            title == needle -> 1000
            title.startsWith(needle) -> 800
            words.any { it.startsWith(needle) } -> 600
            needle.length >= 2 && words.joinToString("") { it.take(1) }.startsWith(needle) -> 500
            needle in title -> 400
            terms.all { term -> words.any { fuzzy(term, it) } } -> 300
            terms.all { term ->
                term in title || term in entry.detail.lowercase() || entry.keywords.any { term in it } ||
                    words.any { fuzzy(term, it) } || entry.otherWords.any { fuzzy(term, it) }
            } -> 100
            else -> null
        }
    }

    private fun bonus(entry: LaunchEntry, uses: Map<String, Int>): Int =
        (if (entry.here) 60 else 0) + minOf(uses[entry.id] ?: 0, 20 * LaunchUses.USE) * 5 / LaunchUses.USE - if (entry.kind == LaunchKind.SETTING) 50 else 0

    fun words(text: String): List<String> = text.lowercase().split(wordBreak).filter(String::isNotEmpty)

    fun fuzzy(term: String, word: String): Boolean {
        if (word.startsWith(term)) return true
        val allowed = when {
            term.length >= 9 -> 2
            term.length >= 5 -> 1
            else -> return false
        }
        return (term.length - 1..term.length + 1).any { length ->
            length in 1..word.length && typoDistance(term, word.substring(0, length)) <= allowed
        }
    }

    fun typoDistance(a: String, b: String): Int {
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) {
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
            }
        }
        return d[a.length][b.length]
    }

    private val whitespace = Regex("\\s+")
    private val wordBreak = Regex("[^a-z0-9]+")
}

internal class LaunchUses(path: Path) {
    private val data = JsonStore<Map<String, Int>>(
        path, "gsm-launcher-", MapSerializer(String.serializer(), Int.serializer()), emptyMap(), Map<String, Int>::isEmpty,
    )

    fun load(): Map<String, Int> = data.load().filterValues { it > 0 }

    fun save(uses: Map<String, Int>) = data.save(uses)

    companion object {
        const val KEPT = 64
        const val USE = 100
        private const val KEEP_PERCENT_PER_USE = 95

        fun record(uses: Map<String, Int>, id: String): Map<String, Int> {
            val aged = uses.mapValues { it.value * KEEP_PERCENT_PER_USE / 100 }
            val score = (aged[id] ?: 0) + USE
            val others = (aged - id).filterValues { it > 0 }
            val kept = if (others.size < KEPT) others else others.entries.sortedByDescending { it.value }.take(KEPT - 1).associate { it.key to it.value }
            return kept + (id to score)
        }
    }
}
