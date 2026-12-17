package dev.gsm.core.data

import dev.gsm.core.repo.NeuItem
import dev.gsm.core.repo.NeuItemIds
import dev.gsm.util.SkyBlockNumbers

internal object MarketNames {
    @Volatile
    private var idsByName: Map<String, List<String>> = emptyMap()

    fun ids(nameId: String): List<String> = idsByName[nameId].orEmpty()

    fun use(table: Map<String, List<String>>) {
        idsByName = table
    }

    fun build(items: Collection<NeuItem>, products: Set<String>): Map<String, List<String>> = buildMap {
        for ((nameId, named) in items.filter(::isItem).groupBy { SkyBlockNumbers.normalizeItemId(it.displayName) }) {
            if (nameId.isEmpty()) continue
            val only = named.singleOrNull()
            val ids = if (only != null) {
                NeuItemIds.marketCandidates(only.id).sortedByDescending(products::contains)
            } else {
                named.flatMap { NeuItemIds.marketCandidates(it.id) }.filter(products::contains).distinct().singleOrNull()?.let(::listOf)
            }
            if (ids != null) put(nameId, ids)
        }
    }

    private fun isItem(item: NeuItem): Boolean = item.location == null && !item.id.startsWith(HOPPITY_RABBIT_PREFIX)

    private const val HOPPITY_RABBIT_PREFIX = "FACTION_RABBIT_"
}
