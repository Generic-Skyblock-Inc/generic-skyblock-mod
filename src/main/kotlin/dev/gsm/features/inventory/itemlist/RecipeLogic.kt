package dev.gsm.features.inventory.itemlist

import dev.gsm.core.repo.NeuIngredient
import dev.gsm.core.repo.NeuRecipe
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.features.inventory.crafthelper.CraftRecipes
import dev.gsm.features.inventory.crafthelper.CraftTreeRows
import dev.gsm.util.OverlayButton
import dev.gsm.util.stripFormatting
import java.math.BigDecimal
import java.math.RoundingMode

internal enum class RecipeKind(val label: String) {
    CRAFTING("Crafting"),
    FORGE("Forge"),
    NPC_SHOP("NPC Shop"),
    TRADE("Trade"),
    KAT_UPGRADE("Kat Upgrade"),
    MOB_DROPS("Mob Drops"),
    ESSENCE("Stars"),
    REFORGE("Reforge"),
    INFO("Info"),
    ;

    companion object {
        fun of(recipe: NeuRecipe): RecipeKind = when (recipe) {
            is NeuRecipe.Crafting -> CRAFTING
            is NeuRecipe.Forge -> FORGE
            is NeuRecipe.NpcShop -> NPC_SHOP
            is NeuRecipe.Trade -> TRADE
            is NeuRecipe.KatUpgrade -> KAT_UPGRADE
            is NeuRecipe.MobDrops -> MOB_DROPS
            is NeuRecipe.EssenceUpgrade -> ESSENCE
            is NeuRecipe.Reforge -> REFORGE
            is NeuRecipe.Info -> INFO
        }
    }
}

internal enum class RecipeMode(val label: String) {
    RECIPES("recipes"),
    USAGES("usages"),
    ;

    companion object {
        fun clickedWith(button: OverlayButton): RecipeMode = if (button == OverlayButton.LEFT) RECIPES else USAGES
    }
}

internal data class RecipeQuery(val itemId: String, val mode: RecipeMode)

internal class RecipeHistory(initial: RecipeQuery) {
    class Entry(val query: RecipeQuery) {
        var kind: RecipeKind? = null
        var page = 0
        var recipeScroll = 0
        var treeMode = false
        var treeScroll = 0
        val expanded = hashSetOf(CraftTreeRows.ROOT)
        var amount: Long? = null
    }

    private val entries = ArrayDeque(listOf(Entry(initial)))
    private val ahead = ArrayDeque<Entry>()

    val current: Entry get() = entries.last()

    val previous: Entry? get() = entries.getOrNull(entries.size - 2)

    val canGoBack: Boolean get() = entries.size > 1

    val canGoForward: Boolean get() = ahead.isNotEmpty()

    fun open(query: RecipeQuery): Boolean {
        if (query == current.query) return false
        entries.addLast(Entry(query))
        ahead.clear()
        if (entries.size > MAX_DEPTH) entries.removeFirst()
        return true
    }

    fun back(): Boolean {
        if (!canGoBack) return false
        ahead.addLast(entries.removeLast())
        return true
    }

    fun forward(): Boolean {
        entries.addLast(ahead.removeLastOrNull() ?: return false)
        return true
    }

    private companion object {
        const val MAX_DEPTH = 64
    }
}

internal object RecipeLookup {
    fun resolve(index: NeuRepoIndex, vararg candidates: String?): String? =
        candidates.firstNotNullOfOrNull { candidate -> candidate?.takeIf(String::isNotBlank)?.let(index::item)?.id }

    fun find(index: NeuRepoIndex, query: RecipeQuery): List<NeuRecipe> = when (query.mode) {
        RecipeMode.RECIPES -> index.browserRecipes.recipesFor(query.itemId)
        RecipeMode.USAGES -> index.browserRecipes.usagesOf(query.itemId)
    }

    fun withoutHiddenOutputs(recipes: List<NeuRecipe>, hidden: Set<String>): List<NeuRecipe> =
        if (hidden.isEmpty()) recipes else recipes.filterNot { recipe -> recipe.outputs.isNotEmpty() && recipe.outputs.all { it.id in hidden } }

    fun kinds(recipes: List<NeuRecipe>): List<RecipeKind> = recipes.map(RecipeKind::of).distinct().sorted()

    fun ofKind(recipes: List<NeuRecipe>, kind: RecipeKind?): List<NeuRecipe> =
        if (kind == null) recipes else recipes.filter { RecipeKind.of(it) == kind }
}

internal data class RecipeSlot(
    val x: Int, val y: Int, val ingredient: NeuIngredient?, val note: String? = null, val size: Int = RecipeLayouts.SLOT,
) {
    val countLabel = ingredient?.let { RecipeLayouts.countLabel(it.count) }
}

internal data class RecipeText(val x: Int, val y: Int, val text: String)

internal data class RecipeCost(val craft: Double?, val buy: Double?) {
    val craftIsCheaper: Boolean get() = craft != null && buy != null && craft < buy

    val buyIsCheaper: Boolean get() = craft != null && buy != null && buy < craft

    companion object {
        fun of(recipe: NeuRecipe, unitCost: (String) -> Double?, buyPrice: (String) -> Double?): RecipeCost? {
            if (!CraftRecipes.expands(recipe)) return null
            val output = recipe.outputs.singleOrNull() ?: return null
            var craft: Double? = 0.0
            for (input in recipe.inputs) {
                val unit = unitCost(input.id)
                craft = if (craft == null || unit == null) null else craft + unit * input.count
            }
            val buy = buyPrice(output.id)?.times(output.count)
            return RecipeCost(craft, buy).takeIf { craft != null || buy != null }
        }
    }
}

internal data class RecipeArrow(val x: Int, val y: Int)

internal data class RecipeView(
    val recipe: NeuRecipe,
    val height: Int,
    val slots: List<RecipeSlot>,
    val texts: List<RecipeText>,
    val arrow: RecipeArrow?,
) {
    val kind: RecipeKind get() = RecipeKind.of(recipe)

    fun slotAt(x: Int, y: Int): RecipeSlot? =
        slots.firstOrNull { x in it.x until it.x + it.size && y in it.y until it.y + it.size }
}

internal data class FlowPosition(val x: Int, val row: Int)

internal object RecipeLayouts {
    const val WIDTH = 164
    const val SLOT = 18
    const val OUTPUT_SLOT = 26
    const val LINE = 10
    const val INSET = 6
    private const val TEXT_GAP = 4
    private const val TEXT_BOTTOM = INSET - 2
    private const val GRID_COLUMNS = 3
    private const val GRID_X = 16
    private const val ARROW_X = 78
    const val OUTPUT_X = 102
    private const val DROP_COLUMNS = 8

    fun layout(recipe: NeuRecipe, craftRequirements: (String) -> List<String> = { emptyList() }, name: (String) -> String): RecipeView = when (recipe) {
        is NeuRecipe.Crafting -> transform(recipe, recipe.grid, recipe.output, requires(craftRequirements(recipe.output.id)))
        is NeuRecipe.Forge -> transform(
            recipe, recipe.inputs, recipe.output,
            listOf("Time: ${durationLabel(recipe.durationSeconds)}") + requires(craftRequirements(recipe.output.id)),
        )
        is NeuRecipe.NpcShop -> transform(recipe, recipe.cost, recipe.output, listOf("Sold by ${name(recipe.npcId)}"))
        is NeuRecipe.Trade -> transform(recipe, listOf(recipe.cost), recipe.output, emptyList())
        is NeuRecipe.KatUpgrade -> transform(recipe, recipe.inputs, recipe.output, listOf("Time: ${durationLabel(recipe.durationSeconds)}"))
        is NeuRecipe.MobDrops -> drops(recipe)
        is NeuRecipe.EssenceUpgrade -> transform(recipe, recipe.inputs, recipe.item, listOf("Star ${recipe.star}"))
        is NeuRecipe.Reforge -> reforge(recipe)
        is NeuRecipe.Info -> {
            val lines = requires(recipe.item.requirements) + recipe.item.info.map { stripFormatting(it).trim() }
            val texts = lines.mapIndexed { i, line -> RecipeText(INSET, INSET + i * LINE, line) }
            RecipeView(recipe, INSET + texts.size * LINE + TEXT_BOTTOM, emptyList(), texts, null)
        }
    }

    private fun requires(requirements: List<String>): List<String> = requirements.map { "Requires $it" }

    private fun reforge(recipe: NeuRecipe.Reforge): RecipeView {
        val stone = recipe.stone
        val slots = buildList {
            add(RecipeSlot(INSET, INSET, recipe.inputs.single()))
            stone.applyCosts[recipe.rarity]?.let { cost ->
                add(RecipeSlot(INSET + SLOT, INSET, NeuIngredient(NeuIngredient.COINS, cost.toDouble()), "Apply cost"))
            }
            stone.targetIds.forEachIndexed { i, id ->
                add(RecipeSlot(INSET + i % DROP_COLUMNS * SLOT, INSET + SLOT + i / DROP_COLUMNS * SLOT, NeuIngredient(id, 1.0), "Applies to"))
            }
        }
        val textTop = slots.last().y + SLOT + TEXT_GAP
        val lines = buildList {
            add("${stone.reforgeName}, ${words(recipe.rarity)}")
            stone.itemType?.let { add("Applies to ${it.lowercase().replace('_', ' ')}") }
            for ((stat, value) in stone.stats[recipe.rarity].orEmpty()) add("${words(stat)} $value")
        }
        val texts = lines.mapIndexed { i, line -> RecipeText(INSET, textTop + i * LINE, line) }
        return RecipeView(recipe, textTop + texts.size * LINE + TEXT_BOTTOM, slots, texts, null)
    }

    private fun words(id: String): String =
        id.split('_').filter(String::isNotEmpty).joinToString(" ") { it.lowercase().replaceFirstChar(Char::uppercaseChar) }

    fun wrapDetails(view: RecipeView, wrap: (String) -> List<String>): RecipeView {
        val top = view.texts.first().y
        val lines = view.texts.flatMap { text -> wrap(text.text).map { text.copy(text = it) } }
        return view.copy(height = top + lines.size * LINE + TEXT_BOTTOM, texts = lines.mapIndexed { i, line -> line.copy(y = top + i * LINE) })
    }

    fun pages(heights: List<Int>, available: Int, gap: Int): List<IntRange> {
        val pages = mutableListOf<IntRange>()
        var start = 0
        var used = 0
        for ((index, height) in heights.withIndex()) {
            val needed = if (index == start) height else used + gap + height
            if (index > start && needed > available) {
                pages += start until index
                start = index
                used = height
            } else {
                used = needed
            }
        }
        if (start < heights.size) pages += start until heights.size
        return pages
    }

    fun flow(widths: List<Int>, maxWidth: Int, gap: Int): List<FlowPosition> {
        var x = 0
        var row = 0
        return widths.map { width ->
            if (x > 0 && x + width > maxWidth) {
                x = 0
                row++
            }
            FlowPosition(x, row).also { x += width + gap }
        }
    }

    fun countLabel(count: Double): String? {
        if (count == 1.0) return null
        val (divisor, suffix) = when {
            count >= 1_000_000 -> 1_000_000.0 to "m"
            count >= 10_000 -> 1_000.0 to "k"
            else -> 1.0 to ""
        }
        return BigDecimal.valueOf(count / divisor).setScale(1, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + suffix
    }

    fun durationLabel(seconds: Long): String {
        val days = seconds / 86_400
        val hours = seconds % 86_400 / 3_600
        val minutes = seconds % 3_600 / 60
        val parts = listOfNotNull(
            "${days}d".takeIf { days > 0 },
            "${hours}h".takeIf { hours > 0 },
            "${minutes}m".takeIf { minutes > 0 && days == 0L },
        )
        return parts.joinToString(" ").ifEmpty { "${seconds}s" }
    }

    fun outputGrids(recipes: List<NeuRecipe>, usedId: String, available: Int, name: (String) -> String): List<RecipeView> {
        val rows = ((available - 2 * INSET - LINE - TEXT_GAP) / SLOT).coerceAtLeast(1)
        val outputs = recipes.mapNotNull { recipe -> recipe.outputs.firstOrNull()?.let { it to recipe } }.distinctBy { (output) -> output.id }
        return outputs.chunked(rows * DROP_COLUMNS).map { page ->
            val slots = page.mapIndexed { i, (output, recipe) ->
                val used = recipe.inputs.filter { it.id == usedId }.sumOf { it.count }
                RecipeSlot(
                    (WIDTH - DROP_COLUMNS * SLOT) / 2 + i % DROP_COLUMNS * SLOT, INSET + LINE + TEXT_GAP + i / DROP_COLUMNS * SLOT,
                    output, "Uses ${countLabel(used) ?: "1"} ${name(usedId)}",
                )
            }
            RecipeView(recipes.first(), slots.last().y + SLOT + INSET, slots, listOf(RecipeText(INSET, INSET, "Used to make")), null)
        }
    }

    private fun transform(recipe: NeuRecipe, cells: List<NeuIngredient?>, output: NeuIngredient, lines: List<String>): RecipeView {
        val rows = ((cells.size + GRID_COLUMNS - 1) / GRID_COLUMNS).coerceAtLeast(1)
        val gridHeight = rows * SLOT
        val areaHeight = maxOf(gridHeight, if (recipe is NeuRecipe.Forge) GRID_COLUMNS * SLOT else OUTPUT_SLOT)
        val top = INSET + (areaHeight - gridHeight) / 2
        val gridX = GRID_X + (GRID_COLUMNS - cells.size.coerceIn(1, GRID_COLUMNS)) * SLOT / 2
        val slots = cells.mapIndexed { index, ingredient ->
            RecipeSlot(gridX + index % GRID_COLUMNS * SLOT, top + index / GRID_COLUMNS * SLOT, ingredient)
        }
        val textTop = INSET + areaHeight + TEXT_GAP
        val texts = lines.mapIndexed { index, line -> RecipeText(INSET, textTop + index * LINE, line) }
        return RecipeView(
            recipe = recipe,
            height = if (lines.isEmpty()) INSET + areaHeight + INSET else textTop + lines.size * LINE + TEXT_BOTTOM,
            slots = slots + RecipeSlot(OUTPUT_X, INSET + (areaHeight - OUTPUT_SLOT) / 2, output, size = OUTPUT_SLOT),
            texts = texts,
            arrow = RecipeArrow(ARROW_X, INSET + (areaHeight - SLOT) / 2),
        )
    }

    private fun drops(recipe: NeuRecipe.MobDrops): RecipeView {
        val lines = listOfNotNull(
            stripFormatting(recipe.mobName).trim().ifEmpty { null }?.let { name -> recipe.level?.let { "$name Lvl $it" } ?: name },
            recipe.coins?.takeIf { it > 0.0 }?.let { "Coins: ${countLabel(it) ?: "1"}" },
        )
        val texts = lines.mapIndexed { index, line -> RecipeText(INSET, INSET + index * LINE, line) }
        val gridTop = INSET + lines.size * LINE + if (lines.isEmpty()) 0 else TEXT_GAP - 2
        val gridX = (WIDTH - DROP_COLUMNS * SLOT) / 2
        val slots = recipe.drops.mapIndexed { index, drop ->
            RecipeSlot(gridX + index % DROP_COLUMNS * SLOT, gridTop + index / DROP_COLUMNS * SLOT, drop.item, drop.chance?.let { "Chance: $it" })
        }
        val rows = (recipe.drops.size + DROP_COLUMNS - 1) / DROP_COLUMNS
        return RecipeView(recipe, gridTop + rows * SLOT + INSET, slots, texts, null)
    }
}
