package dev.gsm.features.general.profileviewer

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

internal data class CollectionDefinition(val id: String, val name: String, val category: String, val tierAmounts: List<Long>)

internal data class CollectionProgress(val definition: CollectionDefinition, val amount: Long, val atLeast: Boolean = false) {
    val tier: Int get() = definition.tierAmounts.count { it <= amount }
    val maxTier: Int get() = definition.tierAmounts.size
    val maxed: Boolean get() = maxTier > 0 && tier >= maxTier
}

internal data class CollectionCategory(val name: String, val collections: List<CollectionProgress>) {
    val maxedCount: Int get() = collections.count { it.maxed }
}

internal object ProfileCollections {
    fun definitions(root: JsonObject): List<CollectionDefinition> {
        val categories = root["collections"] as? JsonObject ?: return emptyList()
        return categories.entries.flatMap { (_, categoryElement) ->
            val category = categoryElement as? JsonObject ?: return@flatMap emptyList()
            val categoryName = (category["name"] as? JsonPrimitive)?.contentOrNull ?: return@flatMap emptyList()
            val items = category["items"] as? JsonObject ?: return@flatMap emptyList()
            items.entries.mapNotNull { (id, itemElement) ->
                val item = itemElement as? JsonObject ?: return@mapNotNull null
                val tiers = (item["tiers"] as? JsonArray).orEmpty().mapNotNull { tier ->
                    ((tier as? JsonObject)?.get("amountRequired") as? JsonPrimitive)?.doubleOrNull?.toLong()
                }.sorted()
                CollectionDefinition(id, (item["name"] as? JsonPrimitive)?.contentOrNull ?: id, categoryName, tiers)
            }
        }
    }

    fun categories(
        definitions: List<CollectionDefinition>, amounts: Map<String, Long>, unlockedTiers: Map<String, Int> = emptyMap(),
    ): List<CollectionCategory> =
        definitions.groupBy { it.category }.map { (category, entries) ->
            CollectionCategory(
                ProfileText.titleCase(category),
                entries.map { progress(it, amounts[it.id] ?: 0, unlockedTiers[it.id] ?: 0) }.sortedByDescending { it.amount },
            )
        }

    private fun progress(definition: CollectionDefinition, amount: Long, unlockedTier: Int): CollectionProgress {
        val unlockedAmount = definition.tierAmounts.take(unlockedTier.coerceAtLeast(0)).lastOrNull() ?: 0
        return CollectionProgress(definition, maxOf(amount, unlockedAmount), atLeast = unlockedAmount > amount)
    }
}
