package dev.gsm.features.economy

import dev.gsm.core.repo.NeuIngredient
import dev.gsm.core.repo.NeuRecipe
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.core.skyblock.SkyBlockRarity

internal data class PricedItem(val id: String, val amount: Double, val unitPrice: Double?) {
    val coins: Double get() = (unitPrice ?: 0.0) * amount
}

internal enum class ValueKind { BASE, UPGRADE, STARS, ABILITY, GEMSTONE, ENCHANT, COSMETIC }

internal data class ValueComponent(val label: String, val items: List<PricedItem>, val kind: ValueKind = ValueKind.UPGRADE) {
    val coins: Double get() = items.sumOf { it.coins }
}

internal data class ItemValueEstimate(val base: PricedItem?, val components: List<ValueComponent>) {
    val total: Double get() = (base?.coins ?: 0.0) + components.sumOf { it.coins }
}

internal class ItemValueEstimator(
    private val prices: ItemPrices,
    private val repo: NeuRepoIndex?,
    private val rules: ItemValueRules,
    private val craftCost: (String) -> Double? = { null },
) {
    fun estimate(item: ItemModifiers): ItemValueEstimate {
        val components = buildList<ValueComponent?> {
            add(reforgeStone(item))
            for (upgrade in OneTimeUpgrade.entries) {
                if (upgrade in item.oneTime) add(ValueComponent(upgrade.label, upgrade.itemIds.map { priced(it, 1.0) }))
            }
            add(single("power scroll", item.powerScroll, ValueKind.ABILITY))
            add(single("enrichment", item.enrichment))
            add(stars(item))
            add(masterStars(item))
            addAll(hotPotatoBooks(item))
            for ((upgrade, count) in item.counted) {
                add(ValueComponent("${upgrade.label} $count/${upgrade.max}", listOf(priced(upgrade.itemId, count.toDouble()))))
            }
            add(silex(item))
            add(single("skin", item.skin, ValueKind.COSMETIC))
            add(single("dye", item.dye, ValueKind.COSMETIC))
            add(single("rune", item.rune?.takeUnless { isRune(item.id) }, ValueKind.COSMETIC))
            add(group("ability scrolls", item.abilityScrolls, ValueKind.ABILITY))
            add(group("boosters", item.boosters))
            add(group("drill parts", item.drillParts))
            add(group("rod parts", item.rodParts))
            add(gemstoneSlots(item))
            add(group("gemstones", item.gemstones, ValueKind.GEMSTONE))
            add(enchantments(item))
        }.filterNotNull()
        return ItemValueEstimate(base(item), components)
    }

    private fun base(item: ItemModifiers): PricedItem? = when {
        item.id == "ENCHANTED_BOOK" -> null
        item.id.startsWith("ENCHANTED_BOOK_BUNDLE_") -> PricedItem(item.priceId, 1.0, 0.0)
        else -> PricedItem(item.priceId, 1.0, prices.basePrice(item.priceId) ?: craftCost(item.id))
    }

    private fun reforgeStone(item: ItemModifiers): ValueComponent? {
        val stone = item.reforge?.let { repo?.reforgeStones?.get(it) } ?: return null
        val rarity = applyRarity(item.rarity, item.recombobulated) ?: return null
        val applyCost = stone.applyCosts[rarity] ?: return null
        return ValueComponent(
            "reforge ${stone.reforgeName.lowercase()}",
            listOf(priced(stone.stoneId, 1.0), PricedItem(NeuIngredient.COINS, applyCost.toDouble(), 1.0)),
        )
    }

    private fun stars(item: ItemModifiers): ValueComponent? {
        if (item.stars <= 0) return null
        val upgrades = repo?.starUpgrades?.get(item.id) ?: return null
        val applied = upgrades.tiers.take(item.stars)
        val ingredients = NeuIngredient.merge(
            listOf(NeuIngredient(upgrades.essenceId, applied.sumOf { it.essence }.toDouble())) + applied.flatMap { it.items },
        ).filter { it.count > 0.0 }
        return ValueComponent("stars ${applied.size}/${upgrades.tiers.size}", ingredients.map { priced(it.id, it.count) }, ValueKind.STARS)
    }

    private fun masterStars(item: ItemModifiers): ValueComponent? {
        if (!item.dungeonItem) return null
        val count = (item.stars - DUNGEON_STARS).coerceAtMost(masterStarIds.size)
        if (count < 1) return null
        return ValueComponent("master stars $count/${masterStarIds.size}", masterStarIds.take(count).map { priced(it, 1.0) }, ValueKind.STARS)
    }

    private fun hotPotatoBooks(item: ItemModifiers): List<ValueComponent> {
        if (item.hotPotatoBooks <= 0) return emptyList()
        val hot = item.hotPotatoBooks.coerceAtMost(HOT_POTATO_MAX)
        val fuming = (item.hotPotatoBooks - HOT_POTATO_MAX).coerceIn(0, FUMING_MAX)
        return listOfNotNull(
            ValueComponent("hot potato books $hot/$HOT_POTATO_MAX", listOf(priced("HOT_POTATO_BOOK", hot.toDouble()))),
            ValueComponent("fuming potato books $fuming/$FUMING_MAX", listOf(priced("FUMING_POTATO_BOOK", fuming.toDouble())))
                .takeIf { fuming > 0 },
        )
    }

    private fun silex(item: ItemModifiers): ValueComponent? {
        val efficiency = item.enchantments["efficiency"] ?: return null
        val baseSilex = when (item.id) {
            "STONK_PICKAXE" -> 1
            "PROMISING_SPADE" -> 5
            else -> 0
        }
        val count = efficiency - VANILLA_EFFICIENCY - baseSilex
        if (count <= 0) return null
        val max = if (item.id == "STONK_PICKAXE") 4 else 5
        return ValueComponent("silex $count/$max", listOf(priced("SIL_EX", count.toDouble())))
    }

    private fun gemstoneSlots(item: ItemModifiers): ValueComponent? {
        if (item.unlockedGemSlots.isEmpty()) return null
        val costs = repo?.gemstoneSlotCosts?.get(item.id) ?: return null
        val ingredients = NeuIngredient.merge(item.unlockedGemSlots.flatMap { costs[it].orEmpty() })
        if (ingredients.isEmpty()) return null
        return ValueComponent("gemstone slots", ingredients.map { priced(it.id, it.count) }, ValueKind.GEMSTONE)
    }

    private fun enchantments(item: ItemModifiers): ValueComponent? {
        val items = enchantmentItems(item.id, item.enchantments)
        if (items.isEmpty()) return null
        return ValueComponent("enchants", items.map { (id, amount) -> priced(id, amount.toDouble()) }, ValueKind.ENCHANT)
    }

    internal fun enchantmentItems(itemId: String, enchantments: Map<String, Int>): Map<String, Int> {
        val items = LinkedHashMap<String, Int>()
        for ((name, rawLevel) in enchantments) {
            if (name == "efficiency") continue
            val alwaysActive = rules.alwaysActiveEnchants[name]
            if (alwaysActive != null && alwaysActive.level == rawLevel && itemId in alwaysActive.items) continue

            val endcaps = rules.endcapEnchants[name].orEmpty()
            var level = rawLevel
            endcaps.minOfOrNull { it.requiredLevel }?.let { required -> if (rawLevel >= required) level = required }

            var multiplier = 1
            if (name in rules.onlyTierOnePrices && level in 2..5) {
                multiplier = 1 shl (level - 1)
                level = 1
            } else if (name in rules.onlyTierFivePrices && level in 6..10) {
                multiplier = 1 shl (level - 5)
                level = 5
            }
            if (itemId.startsWith("ENCHANTED_BOOK_BUNDLE_")) multiplier = rules.bookBundleAmounts[name] ?: DEFAULT_BUNDLE_AMOUNT
            if (name in rules.stackingEnchants) level = 1

            for (endcap in endcaps) {
                if (rawLevel >= endcap.requiredLevel + 1) items[endcap.itemId] = 1
            }
            val enchantId = enchantmentId(name, level)
            if (prices.isBazaarItem(enchantId)) items[enchantId] = multiplier
        }
        return items
    }

    private fun single(label: String, id: String?, kind: ValueKind = ValueKind.UPGRADE): ValueComponent? =
        id?.let { ValueComponent(label, listOf(priced(it, 1.0)), kind) }

    private fun group(label: String, ids: List<String>, kind: ValueKind = ValueKind.UPGRADE): ValueComponent? {
        if (ids.isEmpty()) return null
        return ValueComponent(label, ids.groupingBy { it }.eachCount().map { (id, count) -> priced(id, count.toDouble()) }, kind)
    }

    private fun priced(id: String, amount: Double) = PricedItem(id, amount, prices.price(id))

    companion object {
        private const val DUNGEON_STARS = 5
        private const val HOT_POTATO_MAX = 10
        private const val FUMING_MAX = 5
        private const val VANILLA_EFFICIENCY = 5
        private const val DEFAULT_BUNDLE_AMOUNT = 5
        private val masterStarIds = listOf("FIRST", "SECOND", "THIRD", "FOURTH", "FIFTH").map { "${it}_MASTER_STAR" }

        internal fun applyRarity(rarity: String?, recombobulated: Boolean): String? {
            val tier = SkyBlockRarity.ofLabel(rarity ?: return null)?.takeIf { it <= SkyBlockRarity.MYTHIC } ?: return "LEGENDARY"
            return if (recombobulated) SkyBlockRarity.entries.getOrNull(tier.ordinal - 1)?.label else rarity
        }

        internal fun enchantmentId(name: String, level: Int): String {
            val upper = name.uppercase().replace("ULTIMATE_ULTIMATE_", "ULTIMATE_").replace("ULTIMATE_DUPLEX", "ULTIMATE_REITERATE")
            return "ENCHANTMENT_${upper}_$level"
        }

        private fun isRune(id: String): Boolean = id == "RUNE" || id == "UNIQUE_RUNE" || id.endsWith("_RUNE")
    }
}

internal class CraftCostCalculator(private val repo: NeuRepoIndex, private val prices: ItemPrices) {
    private val memo = HashMap<String, Double?>()

    fun craftCost(id: String): Double? = memo.getOrPut(id) { cost(id, 0, HashSet()) }

    private fun cost(id: String, depth: Int, visiting: MutableSet<String>): Double? {
        if (!visiting.add(id)) return null
        try {
            return repo.recipesFor(id).mapNotNull { recipe ->
                val output = when (recipe) {
                    is NeuRecipe.Crafting -> recipe.output
                    is NeuRecipe.Forge -> recipe.output
                    else -> return@mapNotNull null
                }
                if (output.id != id) return@mapNotNull null
                var total = 0.0
                for (input in recipe.inputs) {
                    val unit = ingredientCost(input.id, depth, visiting) ?: return@mapNotNull null
                    total += unit * input.count
                }
                total / output.count
            }.minOrNull()
        } finally {
            visiting.remove(id)
        }
    }

    private fun ingredientCost(id: String, depth: Int, visiting: MutableSet<String>): Double? =
        prices.price(id) ?: if (depth < MAX_DEPTH) cost(id, depth + 1, visiting) else null

    private companion object {
        const val MAX_DEPTH = 3
    }
}
