package dev.gsm.core.repo

import dev.gsm.core.skyblock.SkyBlockItemUtil

class NeuRepoIndex internal constructor(
    val version: String,
    val items: Map<String, NeuItem>,
    val recipes: List<NeuRecipe>,
    val reforgeStones: Map<String, NeuReforgeStone>,
    val starUpgrades: Map<String, NeuStarUpgrades>,
    val gemstoneSlotCosts: Map<String, Map<String, List<NeuIngredient>>>,
    val misc: NeuMiscConstants = NeuMiscConstants(),
    val leveling: NeuLeveling = NeuLeveling(),
    val petLeveling: NeuPetLeveling = NeuPetLeveling(),
    val fairySouls: Map<String, List<NeuCoordinate>> = emptyMap(),
    val miningBlocks: List<NeuMiningBlock> = emptyList(),
    internal val itemOverlays: Map<String, NeuItemOverlay> = emptyMap(),
    val petNumbers: Map<String, Map<String, NeuPetNumbers>> = emptyMap(),
    val georgePrices: Map<String, Double> = emptyMap(),
) {
    internal val browserRecipes by lazy { NeuBrowserRecipes(this) }
    val locatedItems: List<NeuItem> by lazy { items.values.filter { it.location != null } }

    private val recipesByOutput: Map<String, List<NeuRecipe>> = indexRecipes { it.outputs }
    private val recipesByInput: Map<String, List<NeuRecipe>> = indexRecipes { it.inputs }
    private val itemsByName: Map<String, List<NeuItem>> = items.values.groupBy { it.plainName.lowercase() }

    fun item(id: String): NeuItem? = items[id] ?: items[NeuItemIds.fromMarketId(id)]

    fun itemsNamed(name: String): List<NeuItem> = itemsByName[name.trim().lowercase()].orEmpty()

    fun search(query: String, limit: Int = 50): List<NeuItem> {
        val needle = query.trim().lowercase()
        if (needle.isEmpty() || limit <= 0) return emptyList()
        return items.values.asSequence()
            .filter { needle in it.plainName.lowercase() || needle in it.id.lowercase() }
            .sortedWith(compareBy({ !it.plainName.lowercase().startsWith(needle) }, { it.plainName.length }, { it.id }))
            .take(limit)
            .toList()
    }

    fun recipesFor(id: String): List<NeuRecipe> = recipesByOutput[resolve(id)].orEmpty()

    fun usagesOf(id: String): List<NeuRecipe> = recipesByInput[resolve(id)].orEmpty()

    internal fun resolve(id: String): String = if (id in items) id else NeuItemIds.fromMarketId(id)

    private fun indexRecipes(ingredients: (NeuRecipe) -> List<NeuIngredient>): Map<String, List<NeuRecipe>> {
        val index = HashMap<String, MutableList<NeuRecipe>>()
        for (recipe in recipes) {
            for (id in ingredients(recipe).mapTo(LinkedHashSet()) { it.id }) {
                index.getOrPut(id, ::ArrayList).add(recipe)
            }
        }
        return index
    }
}

object NeuItemIds {
    private val enchantment = Regex("""^ENCHANTMENT_(.+)_(\d+)$""")
    private val neuEnchantment = Regex("""^([A-Z0-9_]+);(\d+)$""")
    private val neuVariant = Regex("""^(.+)-(\d+)$""")
    private val leveledPet = Regex("""^LVL_(\d+)_([A-Z]+)_(.+)$""")
    private val leveledRune = Regex("""^RUNE_(.+)_(\d+)$""")
    private val yearCake = Regex("""^NEW_YEAR_CAKE_(\d+)$""")
    private val skyblockerRune = Regex("""^(.+_RUNE)_(\d+)$""")
    private val skyblockerPotion = Regex("""^(?!GOD_POTION_)(.+)_POTION_(\d+)$""")

    fun fromMarketId(id: String): String =
        enchantment.matchEntire(id)?.destructured?.let { (name, level) -> "$name;$level" } ?: id

    internal fun fromSkyHelperId(id: String): String = when {
        id.startsWith("LVL_") -> leveledPet.matchEntire(id)?.destructured?.let { (level, rarity, type) ->
            SkyBlockItemUtil.petMarketId(type, rarity)?.let { SkyBlockItemUtil.petPriceId(it, level.toInt()) }
        } ?: id
        id.startsWith("RUNE_") -> leveledRune.matchEntire(id)?.destructured?.let { (name, level) -> "${name}_RUNE;$level" } ?: id
        id.startsWith("NEW_YEAR_CAKE_") -> yearCake.matchEntire(id)?.let { "NEW_YEAR_CAKE+${it.groupValues[1]}" } ?: id
        else -> id
    }

    internal fun fromSkyblockerId(id: String): String =
        skyblockerRune.matchEntire(id)?.destructured?.let { (rune, level) -> "$rune;$level" }
            ?: skyblockerPotion.matchEntire(id)?.destructured?.let { (potion, level) -> "POTION_$potion;$level" }
            ?: fromSkyHelperId(id)

    fun marketCandidates(neuId: String): List<String> = buildList {
        add(neuId)
        neuEnchantment.matchEntire(neuId)?.destructured?.let { (name, level) -> add("ENCHANTMENT_${name}_$level") }
        neuVariant.matchEntire(neuId)?.destructured?.let { (name, variant) -> add("$name:$variant") }
    }
}
