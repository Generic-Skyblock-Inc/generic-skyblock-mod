package dev.gsm.features.overlay

internal class StorageSearchMatches<P>(private val slots: Map<P, Set<Int>>) {
    val total: Int = slots.values.sumOf { it.size }

    fun count(page: P): Int = slots[page]?.size ?: 0

    fun matches(page: P, slot: Int): Boolean = slots[page]?.contains(slot) == true

    operator fun plus(other: StorageSearchMatches<P>): StorageSearchMatches<P> = StorageSearchMatches(slots + other.slots)

    companion object {
        fun <P, T> find(pages: Map<P, List<T>>, isEmpty: (T) -> Boolean, matches: (T) -> Boolean): StorageSearchMatches<P> =
            StorageSearchMatches(pages.mapValues { (_, items) ->
                items.indices.filterTo(HashSet()) { !isEmpty(items[it]) && matches(items[it]) }
            })
    }
}
