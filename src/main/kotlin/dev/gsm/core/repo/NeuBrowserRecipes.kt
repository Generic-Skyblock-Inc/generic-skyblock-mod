package dev.gsm.core.repo

internal class NeuBrowserRecipes(private val index: NeuRepoIndex) {
    private val byItem = HashMap<String, List<NeuRecipe>>()
    private val byIngredient = HashMap<String, MutableList<NeuRecipe>>()

    init {
        val pages = LinkedHashMap<String, LinkedHashSet<NeuRecipe>>()
        fun addPage(id: String, recipe: NeuRecipe) {
            pages.getOrPut(id, ::LinkedHashSet).add(recipe)
        }
        for (recipe in index.recipes) {
            for (output in recipe.outputs) addPage(output.id, recipe)
            when (recipe) {
                is NeuRecipe.MobDrops -> addPage(recipe.mobId, recipe)
                is NeuRecipe.NpcShop -> addPage(recipe.npcId, recipe)
                else -> Unit
            }
        }
        for ((id, upgrade) in index.starUpgrades) {
            val item = NeuIngredient(id, 1.0)
            for ((number, tier) in upgrade.tiers.withIndex()) {
                val materials = buildList {
                    if (tier.essence > 0) add(NeuIngredient(upgrade.essenceId, tier.essence.toDouble()))
                    addAll(tier.items)
                }
                val recipe = NeuRecipe.EssenceUpgrade(item, number + 1, NeuIngredient.merge(materials))
                addPage(id, recipe)
                for (material in recipe.inputs) addUsage(material.id, recipe)
            }
        }
        for (stone in index.reforgeStones.values) {
            for (rarity in stone.applyCosts.keys + stone.stats.keys) {
                val recipe = NeuRecipe.Reforge(stone, rarity)
                addPage(stone.stoneId, recipe)
                addUsage(stone.stoneId, recipe)
                for (target in stone.targetIds) addUsage(target, recipe)
            }
        }
        for (item in index.items.values) {
            if (item.info.isNotEmpty()) addPage(item.id, NeuRecipe.Info(item))
        }
        pages.mapValuesTo(byItem) { it.value.toList() }
    }

    private fun addUsage(id: String, recipe: NeuRecipe) {
        byIngredient.getOrPut(id) { index.usagesOf(id).toMutableList() }.add(recipe)
    }

    fun recipesFor(id: String): List<NeuRecipe> = byItem[index.resolve(id)].orEmpty()

    fun usagesOf(id: String): List<NeuRecipe> = index.resolve(id).let { byIngredient[it] ?: index.usagesOf(it) }
}
