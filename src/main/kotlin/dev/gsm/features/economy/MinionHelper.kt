package dev.gsm.features.economy

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.NeuRecipe
import dev.gsm.core.repo.NeuRepo
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.economy.MinionHelperLogic.Minion
import dev.gsm.ui.hud.HudItems
import dev.gsm.ui.hud.HudText
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.chestSlots
import dev.gsm.util.drawSidePanel
import dev.gsm.util.formatCoins
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component

@GsmFeature
internal object MinionHelper : Feature(
    "minion_helper", "Minion Profit", "profit estimate and next upgrade cost in the minion menu", Category.ECONOMY,
    setOf(SkyBlockIsland.PRIVATE_ISLAND, SkyBlockIsland.HUB), defaultEnabled = true,
) {
    private const val UPDATE_INTERVAL = 10
    private const val MINION_SLOT = 4

    private var panel: List<Component> = emptyList()
    private var ticks = 0

    init {
        listen<ClientTickEvent>(GsmMod.events) { event ->
            if (++ticks % UPDATE_INTERVAL == 0) panel = compute(event.client.gui.screen() as? AbstractContainerScreen<*>)
        }
        listen<ContainerRenderEvent>(GsmMod.events) { event ->
            if (Minecraft.getInstance().gui.screen() === event.screen && MinionHelperLogic.isMinionMenu(event.screen.title.string)) {
                event.drawSidePanel(panel)
            }
        }
    }

    override fun onDisable() {
        panel = emptyList()
    }

    private fun compute(screen: AbstractContainerScreen<*>?): List<Component> {
        val title = screen?.title?.string ?: return emptyList()
        if (!MinionHelperLogic.isMinionMenu(title)) return emptyList()
        val index = NeuRepo.index ?: return emptyList()
        val stack = screen.chestSlots().getOrNull(MINION_SLOT)?.item
        val metadata = stack?.takeUnless { it.isEmpty }?.let(SkyBlockItemUtil::metadata)
        val minion = MinionHelperLogic.minion(metadata?.id)
            ?: index.itemsNamed(title).firstNotNullOfOrNull { MinionHelperLogic.minion(it.id) }
            ?: return emptyList()
        val snapshot = GsmMod.prices.currentSnapshot()
        val npc = NeuRepo.npcSellPrices.value
        val sellValue = { id: String -> EconomyPrices.sellValue(snapshot, id, npc?.price(id)) }
        val drop = MinionHelperLogic.baseDrop(craftingInputs(index, MinionHelperLogic.itemId(minion.type, 1)))
        val dropPrice = drop?.let(sellValue)
        val seconds = metadata?.lore?.let(MinionHelperLogic::secondsBetweenActions) ?: secondsFor(index, minion.id)
        return buildList {
            if (drop != null && dropPrice != null && seconds != null) {
                val perHour = MinionHelperLogic.itemsPerHour(seconds) * dropPrice
                add(Component.literal("~${formatCoins(perHour)} coins/h").withStyle(ChatFormatting.GOLD)
                    .append(" ").append(HudItems.component(index.item(drop)?.plainName ?: drop, drop, HudText.LABEL)))
            }
            add(nextTierLine(index, minion, seconds, dropPrice) { id -> EconomyPrices.buyCost(snapshot, id) })
        }
    }

    private fun nextTierLine(
        index: NeuRepoIndex, minion: Minion, seconds: Double?, dropPrice: Double?, buyCost: (String) -> Double?,
    ): Component {
        val maxTier = index.misc.minionMaxTiers["${minion.type}_GENERATOR"]
        if (!MinionHelperLogic.hasNextTier(minion, maxTier) { index.item(it) != null }) {
            return Component.literal("Max tier").withStyle(ChatFormatting.GREEN)
        }
        val next = minion.next
        val cost = MinionHelperLogic.upgradeCost(craftingInputs(index, next.id), buyCost)
        val line = Component.literal("Tier ${SkyBlockNumbers.toRomanNumeral(next.tier)} ").withStyle(ChatFormatting.GRAY)
            .append(Component.literal(cost?.let(::formatCoins) ?: "no price").withStyle(ChatFormatting.GOLD))
        val nextSeconds = secondsFor(index, next.id)
        if (seconds != null && nextSeconds != null && dropPrice != null) {
            val gain = (MinionHelperLogic.itemsPerHour(nextSeconds) - MinionHelperLogic.itemsPerHour(seconds)) * dropPrice
            if (gain > 0.0) line.append(Component.literal(" +${formatCoins(gain)}/h").withStyle(ChatFormatting.GREEN))
        }
        return line
    }

    private fun craftingInputs(index: NeuRepoIndex, id: String) =
        index.recipesFor(id).filterIsInstance<NeuRecipe.Crafting>().firstOrNull()?.inputs.orEmpty()

    private fun secondsFor(index: NeuRepoIndex, id: String): Double? = index.item(id)?.lore?.let(MinionHelperLogic::secondsBetweenActions)
}
