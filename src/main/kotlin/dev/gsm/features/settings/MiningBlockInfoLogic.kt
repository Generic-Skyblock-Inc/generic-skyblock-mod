package dev.gsm.features.settings

import dev.gsm.core.repo.NeuMiningBlock

internal data class MiningBlockRow(
    val name: String,
    val breakingPower: Int,
    val strength: Int,
    val blockIds: List<String>,
    val islands: Set<String>,
) {
    val everywhere: Boolean get() = islands.isEmpty()

    fun minesOn(island: String): Boolean = everywhere || island in islands
}

internal object MiningBlockInfoLogic {
    fun rows(blocks: List<NeuMiningBlock>): List<MiningBlockRow> = blocks.map { block ->
        val islandless = block.variants.isEmpty() || block.variants.any { it.islands.isEmpty() }
        MiningBlockRow(
            name = block.name,
            breakingPower = block.breakingPower,
            strength = block.strength,
            blockIds = block.variants.map { it.blockId }.distinct(),
            islands = if (islandless) emptySet() else block.variants.flatMapTo(sortedSetOf()) { it.islands },
        )
    }.sortedWith(compareBy({ it.breakingPower }, { it.strength }, { it.name }))

    fun filter(rows: List<MiningBlockRow>, query: String, island: String?): List<MiningBlockRow> {
        val needle = query.trim()
        return rows.filter { row ->
            (island == null || row.minesOn(island)) && (needle.isEmpty() || row.name.contains(needle, ignoreCase = true))
        }
    }
}
