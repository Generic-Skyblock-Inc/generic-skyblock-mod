package dev.gsm.features.economy

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.NeuRepo
import dev.gsm.features.general.SackParser
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatCoins

@GsmFeature
internal object SackValue : Feature(
    "sack_value", "Sack Value", "coin value of sack changes in chat", Category.ECONOMY,
) {
    private val minimumValue = slider("minimum_value", "Hide Below (coins)", 0.0, 0.0..1_000_000.0)

    init {
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
    }

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar || !SackParser.isSackMessage(event.plain)) return
        val changes = SackParser.chatChanges(event.formatted)
        if (changes.isEmpty()) return
        val snapshot = GsmMod.prices.currentSnapshot()
        val index = NeuRepo.index
        val npc = NeuRepo.npcSellPrices.value
        val totals = SackValueLogic.total(changes) { name ->
            SackValueLogic.marketIds(name, index?.itemsNamed(name)?.map { it.id }.orEmpty())
                .firstNotNullOfOrNull { id -> EconomyPrices.sellValue(snapshot, id, npc?.price(id)) }
        }
        val line = SackValueLogic.message(totals, minimumValue.value) ?: return
        val incomplete = if (totals.unpriced > 0) " §8(${totals.unpriced} unpriced)" else ""
        ClientFeedback.sendClientMessage(line + incomplete)
    }
}

internal object SackValueLogic {
    data class Totals(val added: Double, val removed: Double, val unpriced: Int)

    fun marketIds(name: String, repoIds: List<String>): List<String> = (repoIds + SackParser.marketIds(name)).distinct()

    fun total(changes: List<SackParser.Change>, unitPrice: (String) -> Double?): Totals {
        var added = 0.0
        var removed = 0.0
        var unpriced = 0
        for (change in changes) {
            if (change.delta == 0L) continue
            val price = unitPrice(change.name)?.let(EconomyPrices::positivePrice)
            val amount = kotlin.math.abs(change.delta.toDouble())
            val current = if (change.delta > 0) added else removed
            val next = price?.let { current + it * amount }?.takeIf(Double::isFinite)
            if (next == null) {
                unpriced++
                continue
            }
            if (change.delta > 0) added = next else removed = next
        }
        return Totals(added, removed, unpriced)
    }

    fun message(totals: Totals, minimum: Double): String? {
        val greatest = maxOf(totals.added, totals.removed)
        if (greatest <= 0.0 || greatest < minimum) return null
        val parts = buildList {
            if (totals.added > 0.0) add("§a+${formatCoins(totals.added)}")
            if (totals.removed > 0.0) add("§c-${formatCoins(totals.removed)}")
        }
        return "§7sacks ${parts.joinToString("§7, ")} §7coins"
    }
}
