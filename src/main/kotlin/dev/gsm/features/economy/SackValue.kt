package dev.gsm.features.economy

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.repo.NeuRepo
import dev.gsm.features.general.SackParser
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatCoins
import net.minecraft.network.chat.HoverEvent

internal object SackValue : Feature(
    "sack_value", "Sack Value", "coin value of sack changes in chat", Category.ECONOMY,
) {
    private val minimumValue = slider("minimum_value", "Minimum value", 0.0, 0.0..1_000_000.0)
        .describedAs("hides smaller changes")

    init {
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
    }

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar || !SackParser.isSackMessage(event.plain)) return
        val changes = event.formatted.toFlatList().flatMap { part ->
            val hover = part.style.hoverEvent as? HoverEvent.ShowText ?: return@flatMap emptyList()
            SackParser.changes(hover.value().string)
        }
        if (changes.isEmpty()) return
        val snapshot = GsmMod.prices.currentSnapshot()
        val index = NeuRepo.index
        val npc = NeuRepo.npcSellPrices.value
        val totals = SackValueLogic.total(changes) { name ->
            SackValueLogic.marketIds(name, index?.itemsNamed(name)?.map { it.id }.orEmpty())
                .firstNotNullOfOrNull { id -> EconomyPrices.sellValue(snapshot, id, npc?.price(id)) }
        }
        val line = SackValueLogic.message(totals, minimumValue.value) ?: return
        ClientFeedback.sendClientMessage(line)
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
            val price = unitPrice(change.name)
            if (price == null) {
                unpriced++
                continue
            }
            if (change.delta > 0) added += price * change.delta else removed += price * -change.delta
        }
        return Totals(added, removed, unpriced)
    }

    fun message(totals: Totals, minimum: Double): String? {
        if (totals.added + totals.removed <= 0.0 || maxOf(totals.added, totals.removed) < minimum) return null
        val parts = buildList {
            if (totals.added > 0.0) add("§a+${formatCoins(totals.added)}")
            if (totals.removed > 0.0) add("§c-${formatCoins(totals.removed)}")
        }
        return "§7sacks ${parts.joinToString("§7, ")} §7coins"
    }
}
