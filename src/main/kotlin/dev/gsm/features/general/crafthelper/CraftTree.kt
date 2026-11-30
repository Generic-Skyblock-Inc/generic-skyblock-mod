package dev.gsm.features.general.crafthelper

import dev.gsm.core.data.PriceService
import dev.gsm.core.repo.NeuIngredient
import dev.gsm.core.repo.NeuItemIds
import dev.gsm.core.repo.NeuRecipe
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.features.general.SackItem
import dev.gsm.features.general.SackParser
import kotlin.math.ceil

internal data class CraftNode(
    val itemId: String,
    val needed: Long,
    val owned: Long,
    val recipe: NeuRecipe?,
    val crafts: Long,
    val children: List<CraftNode>,
) {
    val have: Boolean get() = owned >= needed

    val craftable: Boolean get() = have || recipe != null && children.all(CraftNode::craftable)
}

internal class CraftRecipes(
    private val recipesFor: (String) -> List<NeuRecipe>,
    private val buyPrice: (String) -> Double?,
) {
    constructor(index: NeuRepoIndex, buyPrice: (String) -> Double?) : this(index::recipesFor, buyPrice)

    private val candidates = HashMap<String, List<NeuRecipe>>()
    private val marketPrices = HashMap<String, Double?>()

    fun choose(itemId: String, path: Set<String>): NeuRecipe? {
        val visited = path + itemId
        val allowed = allowedRecipes(itemId, visited)
        val market = if (path.isEmpty()) null else marketPrice(itemId)
        if (market == null && allowed.size <= 1) return allowed.firstOrNull()
        val quote = Quote()
        val (recipe, cost) = allowed.map { it to quote.craftCost(it, itemId, visited) }
            .minByOrNull { (_, cost) -> cost ?: Double.POSITIVE_INFINITY } ?: return null
        if (market != null && (cost == null || market < cost)) return null
        return recipe
    }

    fun outputCount(recipe: NeuRecipe, itemId: String): Long =
        recipe.outputs.filter { it.id == itemId }.sumOf { it.count }.toLong()

    fun unitCost(itemId: String): Double? = Quote().unitCost(itemId, emptySet())

    private fun allowedRecipes(itemId: String, path: Set<String>): List<NeuRecipe> =
        candidates.getOrPut(itemId) {
            recipesFor(itemId).filter {
                expands(it) && outputCount(it, itemId) > 0 && it.inputs.all { input -> input.count.isFinite() && input.count > 0 }
            }
        }.filter { recipe -> recipe.inputs.none { it.id in path } }

    private fun marketPrice(itemId: String): Double? {
        if (itemId !in marketPrices) marketPrices[itemId] = buyPrice(itemId)?.takeIf { it.isFinite() && it > 0 }
        return marketPrices[itemId]
    }

    private inner class Quote {
        private var remaining = CraftPlanner.MAX_NODES
        private val costs = HashMap<Pair<String, Set<String>>, Double?>()

        fun unitCost(itemId: String, ancestors: Set<String>): Double? {
            if (itemId == NeuIngredient.COINS) return 1.0
            val market = marketPrice(itemId)
            if (itemId in ancestors || ancestors.size >= CraftPlanner.MAX_DEPTH || remaining <= 0) return market
            val key = itemId to ancestors
            if (key in costs) return costs[key]
            val path = ancestors + itemId
            val crafted = allowedRecipes(itemId, path).mapNotNull { craftCost(it, itemId, path) }.minOrNull()
            return listOfNotNull(market, crafted).minOrNull().also { costs[key] = it }
        }

        fun craftCost(recipe: NeuRecipe, itemId: String, path: Set<String>): Double? {
            if (remaining <= 0) return null
            remaining--
            var total = 0.0
            for (input in recipe.inputs) total += (unitCost(input.id, path) ?: return null) * input.count
            return (total / outputCount(recipe, itemId)).takeIf(Double::isFinite)
        }
    }

    companion object {
        fun expands(recipe: NeuRecipe): Boolean = recipe is NeuRecipe.Crafting || recipe is NeuRecipe.Forge
    }
}

internal class CraftPlanner(
    private val recipes: CraftRecipes,
    private val maxDepth: Int = MAX_DEPTH,
    private val maxNodes: Int = MAX_NODES,
) {
    private class Budget(var remaining: Int)

    fun plan(itemId: String, amount: Long, owned: Map<String, Long>): CraftNode {
        require(amount >= 0) { "Craft amount cannot be negative" }
        return node(itemId, amount, emptySet(), HashMap(owned), Budget(maxNodes.coerceAtLeast(1) - 1))
    }

    private fun node(itemId: String, needed: Long, ancestors: Set<String>, pool: MutableMap<String, Long>, budget: Budget): CraftNode {
        val owned = (pool[itemId] ?: 0L).coerceIn(0, needed)
        if (owned > 0) pool[itemId] = pool.getValue(itemId) - owned
        val remaining = needed - owned
        val path = ancestors + itemId
        val expandable = remaining > 0 && ancestors.size < maxDepth && budget.remaining > 0
        val recipe = if (expandable) recipes.choose(itemId, ancestors) else null
        if (recipe == null) return CraftNode(itemId, needed, owned, null, 0, emptyList())
        val inputs = NeuIngredient.merge(recipe.inputs)
        if (inputs.size > budget.remaining) return CraftNode(itemId, needed, owned, null, 0, emptyList())
        budget.remaining -= inputs.size
        val perCraft = recipes.outputCount(recipe, itemId)
        val crafts = Math.ceilDiv(remaining, perCraft)
        val children = inputs.map { input ->
            node(input.id, ceil(input.count * crafts).toLong(), path, pool, budget)
        }
        val surplus = (perCraft - remaining % perCraft) % perCraft
        if (surplus > 0) pool.merge(itemId, surplus, ::addQuantity)
        return CraftNode(itemId, needed, owned, recipe, crafts, children)
    }

    companion object {
        const val MAX_DEPTH = 10
        const val MAX_NODES = 4096
    }
}

internal data class Material(val itemId: String, val needed: Long, val owned: Long, val unitPrice: Double?) {
    val missing: Long get() = (needed - owned).coerceAtLeast(0)

    val cost: Double? get() = if (missing == 0L) 0.0 else unitPrice?.times(missing)
}

internal data class CraftSummary(val root: CraftNode, val materials: List<Material>) {
    val total: Double get() = materials.sumOf { it.cost ?: 0.0 }

    val unpriced: Int get() = materials.count { it.cost == null }

    val done: Boolean get() = root.have
}

internal object CraftMaterials {
    fun summarize(root: CraftNode, price: (String) -> Double?): CraftSummary {
        val totals = LinkedHashMap<String, Pair<Long, Long>>()
        fun visit(node: CraftNode) {
            if (node.recipe == null) {
                val (needed, owned) = totals[node.itemId] ?: (0L to 0L)
                totals[node.itemId] = addQuantity(needed, node.needed) to addQuantity(owned, node.owned)
            } else {
                node.children.forEach(::visit)
            }
        }
        visit(root)
        val materials = totals.map { (id, amounts) -> Material(id, amounts.first, amounts.second, price(id)) }
            .sortedWith(compareBy<Material> { it.missing == 0L }.thenByDescending { it.cost ?: Double.POSITIVE_INFINITY })
        return CraftSummary(root, materials)
    }

    fun buyPrice(snapshot: PriceService.Snapshot, itemId: String): Double? {
        if (itemId == NeuIngredient.COINS) return 1.0
        val candidates = NeuItemIds.marketCandidates(itemId)
        return candidates.firstNotNullOfOrNull { snapshot.bazaar[it]?.buyPrice?.takeIf { price -> price > 0.0 && price.isFinite() } }
            ?: candidates.firstNotNullOfOrNull(snapshot::lowestBinQuote)
    }
}

internal object OwnedItems {
    fun count(entries: Sequence<Pair<String, Long>>): Map<String, Long> {
        val totals = HashMap<String, Long>()
        for ((id, amount) in entries) if (amount > 0) totals.merge(id, amount, ::addQuantity)
        return totals
    }

    fun sackEntries(index: NeuRepoIndex, sacks: Map<String, SackItem>): Sequence<Pair<String, Long>> =
        sacks.asSequence().mapNotNull { (name, item) -> sackItemId(index, name, item)?.let { it to item.amount } }

    private fun sackItemId(index: NeuRepoIndex, name: String, item: SackItem): String? =
        item.id?.let(index::item)?.id
            ?: SackParser.marketIds(name).firstNotNullOfOrNull { index.item(it)?.id }
            ?: index.itemsNamed(name).singleOrNull()?.id
}

private fun addQuantity(left: Long, right: Long): Long =
    if (right > Long.MAX_VALUE - left) Long.MAX_VALUE else left + right

internal data class TreeRow(val node: CraftNode, val depth: Int, val key: String) {
    val expandable: Boolean get() = node.children.isNotEmpty()
}

internal object CraftTreeRows {
    const val ROOT = "r"

    fun flatten(root: CraftNode, expanded: Set<String>): List<TreeRow> = buildList {
        fun visit(node: CraftNode, depth: Int, key: String) {
            add(TreeRow(node, depth, key))
            if (key !in expanded) return
            node.children.forEachIndexed { index, child -> visit(child, depth + 1, "$key/$index") }
        }
        visit(root, 0, ROOT)
    }
}
