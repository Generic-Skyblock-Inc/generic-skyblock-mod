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

    private val ranked = HashMap<String, List<NeuRecipe>>()
    private val costs = HashMap<String, Double?>()
    private val pending = HashSet<String>()

    fun choose(itemId: String, path: Set<String>): NeuRecipe? =
        ranked(itemId).firstOrNull { recipe -> recipe.inputs.none { it.id in path } }

    fun outputCount(recipe: NeuRecipe, itemId: String): Long =
        recipe.outputs.filter { it.id == itemId }.sumOf { it.count }.toLong()

    fun unitCost(itemId: String): Double? {
        if (itemId == NeuIngredient.COINS) return 1.0
        if (itemId in costs) return costs[itemId]
        if (itemId in pending) return null
        val crafted = ranked(itemId).firstOrNull()?.let { craftCost(it, itemId) }
        val cost = listOfNotNull(buyPrice(itemId), crafted).minOrNull()
        costs[itemId] = cost
        return cost
    }

    private fun ranked(itemId: String): List<NeuRecipe> = ranked[itemId] ?: run {
        pending += itemId
        val candidates = recipesFor(itemId).filter { expands(it) && outputCount(it, itemId) > 0 }
        val sorted = if (candidates.size < 2) candidates
        else candidates.map { it to (craftCost(it, itemId) ?: Double.POSITIVE_INFINITY) }.sortedBy { it.second }.map { it.first }
        pending -= itemId
        ranked[itemId] = sorted
        sorted
    }

    private fun craftCost(recipe: NeuRecipe, itemId: String): Double? {
        var total = 0.0
        for (input in recipe.inputs) total += (unitCost(input.id) ?: return null) * input.count
        return total / outputCount(recipe, itemId)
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
    private class Budget(var nodes: Int = 0)

    fun plan(itemId: String, amount: Long, owned: Map<String, Long>): CraftNode =
        node(itemId, amount, emptySet(), HashMap(owned), Budget())

    private fun node(itemId: String, needed: Long, ancestors: Set<String>, pool: MutableMap<String, Long>, budget: Budget): CraftNode {
        budget.nodes++
        val owned = minOf(pool[itemId] ?: 0L, needed)
        if (owned > 0) pool[itemId] = pool.getValue(itemId) - owned
        val remaining = needed - owned
        val path = ancestors + itemId
        val expandable = remaining > 0 && ancestors.size < maxDepth && budget.nodes < maxNodes
        val recipe = if (expandable) recipes.choose(itemId, path) else null
        if (recipe == null) return CraftNode(itemId, needed, owned, null, 0, emptyList())
        val perCraft = recipes.outputCount(recipe, itemId)
        val crafts = (remaining + perCraft - 1) / perCraft
        val children = recipe.inputs.map { input -> node(input.id, ceil(input.count * crafts).toLong(), path, pool, budget) }
        val surplus = crafts * perCraft - remaining
        if (surplus > 0) pool.merge(itemId, surplus, Long::plus)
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
                totals[node.itemId] = needed + node.needed to owned + node.owned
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
        return NeuItemIds.marketCandidates(itemId).firstNotNullOfOrNull { id ->
            snapshot.bazaar[id]?.buyPrice?.takeIf { it > 0.0 && it.isFinite() } ?: snapshot.lowestBinQuote(id)
        }
    }
}

internal object OwnedItems {
    fun count(entries: Sequence<Pair<String, Long>>): Map<String, Long> {
        val totals = HashMap<String, Long>()
        for ((id, amount) in entries) if (amount > 0) totals.merge(id, amount, Long::plus)
        return totals
    }

    fun sackEntries(index: NeuRepoIndex, sacks: Map<String, SackItem>): Sequence<Pair<String, Long>> =
        sacks.asSequence().mapNotNull { (name, item) -> sackItemId(index, name, item)?.let { it to item.amount } }

    private fun sackItemId(index: NeuRepoIndex, name: String, item: SackItem): String? =
        item.id?.let(index::item)?.id
            ?: SackParser.marketIds(name).firstNotNullOfOrNull { index.item(it)?.id }
            ?: index.itemsNamed(name).firstOrNull()?.id
}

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
