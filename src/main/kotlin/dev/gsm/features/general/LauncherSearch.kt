package dev.gsm.features.general

import dev.gsm.core.feature.Category
import dev.gsm.util.JsonStore
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.nio.file.Path

internal enum class LaunchKind { FEATURE, PAGE, SHORTCUT, ALIAS, COMMAND }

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
)

internal sealed interface LaunchRow {
    data class Header(val label: String) : LaunchRow
    data class Item(val entry: LaunchEntry, val number: Int?) : LaunchRow
}

internal object LauncherSearch {
    const val FREQUENT_LIMIT = 6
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
        val frequent = entries.filter { (uses[it.id] ?: 0) > 0 }
            .sortedWith(compareByDescending<LaunchEntry> { uses.getValue(it.id) }.thenBy { it.title })
            .take(FREQUENT_LIMIT)
        val shown = frequent.mapTo(HashSet()) { it.id }
        fun rest(filter: (LaunchEntry) -> Boolean) = entries.filter { it.id !in shown && filter(it) }
        return listOf(
            "frequent" to frequent,
            (hereLabel ?: "here") to rest { it.here }.sortedBy { it.title },
            "menus" to rest { it.kind == LaunchKind.PAGE },
            "aliases" to rest { it.kind == LaunchKind.ALIAS },
            "warps and shortcuts" to rest { it.kind == LaunchKind.SHORTCUT },
        )
    }

    private fun score(entry: LaunchEntry, needle: String, terms: List<String>): Int? {
        val title = entry.title.lowercase()
        val words = title.split(wordBreak).filter(String::isNotEmpty)
        return when {
            title == needle -> 1000
            title.startsWith(needle) -> 800
            words.any { it.startsWith(needle) } -> 600
            needle.length >= 2 && words.joinToString("") { it.take(1) }.startsWith(needle) -> 500
            needle in title -> 400
            terms.all { term -> term in title || term in entry.detail.lowercase() || entry.keywords.any { term in it } } -> 100
            else -> null
        }
    }

    private fun bonus(entry: LaunchEntry, uses: Map<String, Int>): Int =
        (if (entry.here) 60 else 0) + minOf(uses[entry.id] ?: 0, 20) * 5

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

        fun record(uses: Map<String, Int>, id: String): Map<String, Int> {
            val count = (uses[id] ?: 0) + 1
            val others = uses - id
            val kept = if (others.size < KEPT) others else others.entries.sortedByDescending { it.value }.take(KEPT - 1).associate { it.key to it.value }
            return kept + (id to count)
        }
    }
}
