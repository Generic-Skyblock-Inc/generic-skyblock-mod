package dev.gsm.features.inventory.itemlist

import dev.gsm.core.repo.NeuItem

internal object ViewRecipeCommand {
    private val simpleId = Regex("[A-Z0-9_]+")
    private val variant = Regex("([A-Z0-9_]+);([0-9]+)")
    private val shardName = Regex("([A-Za-z0-9]+(?:[ '-][A-Za-z0-9]+)*) Shard")

    fun potion(item: NeuItem): String? {
        if (item.minecraftId.substringAfter(':') != "potion") return null
        val id = variant.matchEntire(item.id)?.groupValues?.get(1) ?: return null
        if (!id.startsWith("POTION_") || id.length == "POTION_".length) return null
        return "viewpotion ${id.removePrefix("POTION_").lowercase()}"
    }

    fun command(item: NeuItem): String? {
        potion(item)?.let { return it }
        if (item.id.startsWith("ATTRIBUTE_SHARD_") || item.id.startsWith("SHARD_")) {
            shardName.matchEntire(item.plainName)?.let {
                val creature = it.groupValues[1].uppercase().replace("'", "").replace(' ', '_').replace('-', '_')
                return "viewrecipe ${creature}_SHARD"
            }
        }
        if (simpleId.matches(item.id)) return "viewrecipe ${item.id}"
        val (name, tier) = variant.matchEntire(item.id)?.destructured ?: return null
        return when {
            item.minecraftId.substringAfter(':') == "enchanted_book" -> "viewrecipe ENCHANTED_BOOK_${name}_$tier"
            item.plainName.startsWith("[Lvl {LVL}]") -> "viewrecipe $name"
            else -> null
        }
    }
}
