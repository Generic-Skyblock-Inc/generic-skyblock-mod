package dev.gsm.features.foraging

import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting

internal object HuntingLogic {
    val huntingBoxTitle = Regex("""^(?:\(\d+/\d+\) )?Hunting Box$""")
    val attributeMenuTitle = Regex("""^(?:\(\d+/\d+\) )?Attribute Menu$""")
    private val owned = Regex("""Owned: ([\d,]+) Shards?""")
    private val syphon = Regex("""Syphon (\d+) more to level up!""")

    private val fusionBoxTitle = Regex("""^(?:\(\d+/\d+\) )?Fusion Box$""")
    const val CONFIRM_FUSION_TITLE = "Confirm Fusion"
    private const val REPEAT_FUSION_BUTTON = "Repeat Previous Fusion"
    private const val FLOOR_DROP_STRINGS = 3
    private const val CINDERBAT_MIN_HEALTH = 4_800_000f
    private const val VANILLA_BAT_MAX_HEALTH = 6f
    private val capsuleLabels = mapOf("CRITTER_CAPSULE" to "critter capsule", "MASTERFUL_CRITTER_CAPSULE" to "masterful capsule")

    enum class ShardStatus { READY, NEEDS_UNLOCK }

    data class ParticleShape(val count: Int, val spread: Triple<Float, Float, Float>, val alwaysShow: Boolean)

    fun isInvisibugParticle(shape: ParticleShape): Boolean =
        shape.count == 1 && shape.spread == Triple(0f, 0f, 0f) && shape.alwaysShow

    enum class FusionAction { REPEAT, CONFIRM }

    fun fusionAction(title: String, key: String, repeatKey: String, confirmKey: String): FusionAction? {
        if (key.isEmpty()) return null
        return when {
            key == repeatKey && fusionBoxTitle.matches(title) -> FusionAction.REPEAT
            key == confirmKey && title == CONFIRM_FUSION_TITLE -> FusionAction.CONFIRM
            else -> null
        }
    }

    fun isCinderbat(health: Float, maxHealth: Float): Boolean = health > CINDERBAT_MIN_HEALTH && maxHealth == VANILLA_BAT_MAX_HEALTH

    fun isRepeatFusionButton(name: String): Boolean = stripFormatting(name).trim() == REPEAT_FUSION_BUTTON

    fun capsuleLabel(itemId: String?): String? = capsuleLabels[itemId]

    fun floorDropBlocks(stringDisplays: List<BlockCoord>): Set<BlockCoord> =
        stringDisplays.groupingBy { it }.eachCount().filterValues { it == FLOOR_DROP_STRINGS }.keys

    fun shardStatus(lore: List<String>): ShardStatus? {
        val plain = lore.map { stripFormatting(it).trim() }
        val ownedIndex = plain.indexOfFirst(owned::matches)
        if (ownedIndex < 0) return null
        val ownedCount = owned.find(plain[ownedIndex])?.groupValues?.get(1)?.let(SkyBlockNumbers::parseGroupedInt) ?: return null
        val needed = plain.getOrNull(ownedIndex + 1)?.let(syphon::matchEntire)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        if (ownedCount < needed) return null
        return if (plain.last().startsWith("Requires")) ShardStatus.NEEDS_UNLOCK else ShardStatus.READY
    }

    data class BoxShard(val name: String, val rarity: ShardRarity?, val owned: Int)

    data class BoxShardValue(val shard: BoxShard, val instantSell: Double)

    data class BoxValue(val shards: List<BoxShardValue>, val totalShards: Long, val instantSell: Double, val instantBuy: Double)

    fun boxValue(shards: List<BoxShard>, instantSellPrice: (String) -> Double?, instantBuyPrice: (String) -> Double?): BoxValue {
        val owned = shards.filter { it.owned > 0 }
        return BoxValue(
            shards = owned.mapNotNull { shard ->
                instantSellPrice(shard.name)?.let { BoxShardValue(shard, it * shard.owned) }
            }.sortedByDescending(BoxShardValue::instantSell),
            totalShards = owned.sumOf { it.owned.toLong() },
            instantSell = owned.sumOf { (instantSellPrice(it.name) ?: 0.0) * it.owned },
            instantBuy = owned.sumOf { (instantBuyPrice(it.name) ?: 0.0) * it.owned },
        )
    }

    const val MAX_ATTRIBUTE_LEVEL = 10

    fun attributeLevel(name: String): Int? {
        val last = stripFormatting(name).trim().substringAfterLast(' ')
        if (last.isEmpty()) return null
        return SkyBlockNumbers.parseRomanNumeral(last)?.takeIf { it in 1..MAX_ATTRIBUTE_LEVEL }
    }

    const val LASSO_BAR_NAME = "                    "
    private const val LASSO_BAR_LENGTH = 20

    fun lassoReelThreshold(itemId: String?): Int = when (itemId) {
        "ABYSMAL_LASSO" -> 2
        "VINERIP_LASSO", "ENTANGLER_LASSO" -> 3
        "EVERSTRETCH_LASSO" -> 4
        else -> 0
    }

    fun lassoPercent(filledLength: Int, reelThreshold: Int): Int {
        val span = (LASSO_BAR_LENGTH - reelThreshold).coerceAtLeast(1)
        return ((filledLength - reelThreshold) * 100 / span).coerceIn(0, 100)
    }
}
