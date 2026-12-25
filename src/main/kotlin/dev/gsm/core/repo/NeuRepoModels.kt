package dev.gsm.core.repo

import dev.gsm.util.stripFormatting
import java.net.URI
import java.util.Locale

data class NeuIngredient(val id: String, val count: Double) {
    val isCoins: Boolean get() = id == COINS

    companion object {
        const val COINS = "SKYBLOCK_COIN"

        fun parse(raw: String): NeuIngredient? {
            val text = raw.trim()
            if (text.isEmpty()) return null
            val separator = text.lastIndexOf(':')
            if (separator < 0) return NeuIngredient(text, 1.0)
            val id = text.substring(0, separator).takeIf(String::isNotBlank) ?: return null
            val count = text.substring(separator + 1).toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 } ?: return null
            return NeuIngredient(id, count)
        }

        internal fun merge(ingredients: List<NeuIngredient>): List<NeuIngredient> =
            ingredients.groupBy { it.id }.map { (id, entries) -> NeuIngredient(id, entries.sumOf { it.count }) }
    }
}

data class NeuLocation(val island: String, val x: Int, val y: Int, val z: Int)

data class NeuItem(
    val id: String,
    val displayName: String,
    val lore: List<String>,
    val minecraftId: String,
    val skullTexture: String?,
    val damage: Int = 0,
    val glint: Boolean = false,
    val info: List<String> = emptyList(),
    val wikiPage: URI? = null,
    val requirements: List<String> = emptyList(),
    val craftRequirements: List<String> = emptyList(),
    val location: NeuLocation? = null,
) {
    val plainName: String = stripFormatting(displayName).trim()
}

sealed interface NeuRecipe {
    val inputs: List<NeuIngredient>
    val outputs: List<NeuIngredient>

    data class Crafting(val grid: List<NeuIngredient?>, val output: NeuIngredient) : NeuRecipe {
        init {
            require(grid.size == 9) { "Crafting grid needs 9 slots" }
        }

        override val inputs: List<NeuIngredient> = NeuIngredient.merge(grid.filterNotNull())
        override val outputs: List<NeuIngredient> = listOf(output)
    }

    data class Forge(override val inputs: List<NeuIngredient>, val output: NeuIngredient, val durationSeconds: Long) : NeuRecipe {
        override val outputs: List<NeuIngredient> = listOf(output)
    }

    data class NpcShop(val npcId: String, val cost: List<NeuIngredient>, val output: NeuIngredient) : NeuRecipe {
        override val inputs: List<NeuIngredient> = cost
        override val outputs: List<NeuIngredient> = listOf(output)
    }

    data class Trade(val cost: NeuIngredient, val output: NeuIngredient) : NeuRecipe {
        override val inputs: List<NeuIngredient> = listOf(cost)
        override val outputs: List<NeuIngredient> = listOf(output)
    }

    data class KatUpgrade(
        val input: NeuIngredient,
        val output: NeuIngredient,
        val materials: List<NeuIngredient>,
        val coins: Double,
        val durationSeconds: Long,
    ) : NeuRecipe {
        override val inputs: List<NeuIngredient> =
            listOf(input) + materials + listOfNotNull(NeuIngredient(NeuIngredient.COINS, coins).takeIf { coins > 0.0 })
        override val outputs: List<NeuIngredient> = listOf(output)
    }

    data class MobDrops(val mobId: String, val mobName: String, val level: Int?, val coins: Double?, val drops: List<Drop>) : NeuRecipe {
        override val inputs: List<NeuIngredient> = emptyList()
        override val outputs: List<NeuIngredient> = drops.map { it.item }
    }

    data class EssenceUpgrade(val item: NeuIngredient, val star: Int, override val inputs: List<NeuIngredient>) : NeuRecipe {
        override val outputs = listOf(item)
    }

    data class Reforge(val stone: NeuReforgeStone, val rarity: String) : NeuRecipe {
        override val inputs = listOf(NeuIngredient(stone.stoneId, 1.0))
        override val outputs: List<NeuIngredient> = emptyList()
    }

    data class Info(val item: NeuItem) : NeuRecipe {
        override val inputs: List<NeuIngredient> = emptyList()
        override val outputs: List<NeuIngredient> = emptyList()
    }

    data class Drop(val item: NeuIngredient, val chance: String?)
}

data class NeuReforgeStone(
    val stoneId: String,
    val reforgeName: String,
    val nbtModifier: String,
    val applyCosts: Map<String, Long>,
    val itemType: String? = null,
    val targetIds: List<String> = emptyList(),
    val stats: Map<String, Map<String, String>> = emptyMap(),
)

data class NeuStarTier(val essence: Int, val items: List<NeuIngredient>)

data class NeuStarUpgrades(val essenceType: String, val tiers: List<NeuStarTier>) {
    val essenceId: String get() = "ESSENCE_${essenceType.uppercase()}"
}

data class NeuMiscConstants(
    val talismanUpgrades: Map<String, List<String>> = emptyMap(),
    val ignoredTalismans: Set<String> = emptySet(),
    val minionMaxTiers: Map<String, Int> = emptyMap(),
)

data class NeuLeveling(
    val skillXp: List<Long> = emptyList(),
    val skillCaps: Map<String, Int> = emptyMap(),
    val runecraftingXp: List<Long> = emptyList(),
    val socialXp: List<Long> = emptyList(),
    val catacombsXp: List<Long> = emptyList(),
    val slayerXp: Map<String, List<Long>> = emptyMap(),
    val hotmXp: List<Long> = emptyList(),
    val skillMaxLevels: Map<String, Int> = emptyMap(),
)

data class NeuPetLeveling(
    val levels: List<Long> = emptyList(),
    val rarityOffset: Map<String, Int> = emptyMap(),
    val extraLevels: Map<String, List<Long>> = emptyMap(),
    val maxLevels: Map<String, Int> = emptyMap(),
    val customOffsets: Map<String, Map<String, Int>> = emptyMap(),
) {
    fun offset(type: String, rarity: String): Int = customOffsets[type]?.get(rarity) ?: rarityOffset[rarity] ?: 0
}

data class NeuPetNumbers(
    val statsLow: Map<String, Double> = emptyMap(),
    val statsHigh: Map<String, Double> = emptyMap(),
    val otherLow: List<Double> = emptyList(),
    val otherHigh: List<Double> = emptyList(),
    val minLevel: Int = 1,
    val maxLevel: Int = 100,
) {
    fun stat(name: String, level: Int): Double? {
        val low = statsLow[name] ?: return null
        val high = statsHigh[name] ?: low
        return interpolate(level, low, high)
    }

    fun other(index: Int, level: Int): Double? {
        val low = otherLow.getOrNull(index) ?: return null
        val high = otherHigh.getOrNull(index) ?: low
        return interpolate(level, low, high)
    }

    private fun interpolate(level: Int, low: Double, high: Double): Double {
        if (maxLevel <= minLevel) return high
        val t = ((level - minLevel).toDouble() / (maxLevel - minLevel)).coerceIn(0.0, 1.0)
        return low + (high - low) * t
    }

    fun fill(line: String, level: Int): String {
        val stats = statPlaceholder.replace(line) { m -> stat(m.groupValues[1], level)?.let(::format) ?: m.value }
        return otherPlaceholder.replace(stats) { m -> m.groupValues[1].toIntOrNull()?.let { other(it, level) }?.let(::format) ?: m.value }
    }

    private fun format(value: Double): String {
        val rounded = kotlin.math.round(value)
        if (kotlin.math.abs(value - rounded) < 0.005) return rounded.toLong().toString()
        val pattern = if (kotlin.math.abs(value) < 1.0) "%.2f" else "%.1f"
        return pattern.format(Locale.US, value).trimEnd('0').trimEnd('.')
    }

    private companion object {
        val statPlaceholder = Regex("""\{([A-Za-z_]+)\}""")
        val otherPlaceholder = Regex("""\{(\d+)\}""")
    }
}

data class NeuMiningBlock(
    val name: String,
    val breakingPower: Int,
    val strength: Int,
    val baseDrop: String?,
    val variants: List<NeuMiningBlockVariant>,
)

data class NeuMiningBlockVariant(val blockId: String, val islands: List<String>)

data class NeuCoordinate(val x: Int, val y: Int, val z: Int) {
    companion object {
        fun parse(raw: String): NeuCoordinate? {
            val parts = raw.split(',').map { it.trim().toIntOrNull() ?: return null }
            if (parts.size != 3) return null
            return NeuCoordinate(parts[0], parts[1], parts[2])
        }
    }
}
