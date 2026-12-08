package dev.gsm.features.dungeons

import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.dungeons.ChestProfitCalculator.Cost
import dev.gsm.features.dungeons.ChestProfitCalculator.Reward
import net.minecraft.world.inventory.Slot

internal object RewardChestReader {
    data class Chest(val type: String, val cost: Cost?, val rewards: List<Reward>)

    private val chestTypes = setOf("Wood", "Gold", "Diamond", "Emerald", "Obsidian", "Bedrock")

    fun chestType(title: String, slots: List<Slot>): String? {
        val type = title.removeSuffix(" Chest")
        if (type !in chestTypes) return null
        val open = slots.getOrNull(OPEN_CHEST_SLOT)?.item ?: return null
        return type.takeIf { !open.isEmpty && open.hoverName.string == "Open Reward Chest" }
    }

    fun read(type: String, slots: List<Slot>): Chest {
        val cost = ChestProfitCalculator.openCost(SkyBlockItemUtil.metadata(slots[OPEN_CHEST_SLOT].item).lore, type == "Wood")
        val rewards = slots.asSequence().take(REWARD_SLOTS).filter { !it.item.isEmpty }.mapNotNull { slot ->
            val item = slot.item
            val data = SkyBlockItemUtil.metadata(item)
            if (data.id == null && " Essence" !in data.displayName && data.lore.none { " Essence" in it }) return@mapNotNull null
            Reward(data.displayName, data.marketId, item.count, data.lore)
        }.toList()
        return Chest(type, cost, rewards)
    }

    private const val OPEN_CHEST_SLOT = 31
    private const val REWARD_SLOTS = 27
}
