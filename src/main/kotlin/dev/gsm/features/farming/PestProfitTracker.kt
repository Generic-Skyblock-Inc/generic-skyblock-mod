package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ChatReceiveCheck
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.NeuRepo
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.formatCoins
import java.text.NumberFormat
import java.util.Locale

@GsmFeature
internal object PestProfitTracker : Feature(
    "pest_profit_tracker", "Pest Profit Tracker", "value of your pest drops", Category.FARMING, setOf(SkyBlockIsland.GARDEN),
) {
    private val display = hud("pest_profit", "pest profit", HudBounds(x = 0f, y = -36f, anchor = HudAnchor.BOTTOM_CENTER), listOf(
        "Enchanted Potato x1,920: 1.1M", "Mutant Nether Wart x9: 800k", "pests killed: 34", "sprays: 3 (-90k)", "profit: 1.8M",
    ))
    private val rows = slider("rows", "items shown", 8.0, 1.0..30.0)
    private val hideChat = toggle("hide_chat", "hide pest drop chat")

    private val numbers = NumberFormat.getIntegerInstance(Locale.US)

    init {
        listen<TabListUpdateEvent>(GsmMod.events) { GardenProfileStore.observeTab(it.lines) }
        GsmMod.events.subscribe<WorldChangeEvent> { GardenProfileStore.worldChanged() }
        listen<ChatReceiveCheck>(GsmMod.events) { check ->
            if (hideChat.value && !check.message.actionbar && PestProfitLogic.parse(check.message.plain) != null) check.hide()
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            GardenProfileStore.observeChat(event.plain)
            PestProfitLogic.parse(event.plain)?.let { drop ->
                GardenProfileStore.update { it.copy(pestProfit = PestProfitLogic.record(it.pestProfit, drop)) }
            }
            GardenParsers.spray(event.plain)?.let { spray ->
                GardenProfileStore.update { it.copy(pestProfit = PestProfitLogic.recordSpray(it.pestProfit, spray.bait, spray.amount)) }
            }
        }
        action("reset", "reset pest profit") { GardenProfileStore.update { it.copy(pestProfit = PestProfitStats()) } }
        HudManager.registerTextHud(this, display, ::lines)
    }

    private fun lines(): List<String> {
        val stats = GardenProfileStore.current()?.pestProfit ?: return emptyList()
        if (stats.drops.isEmpty() && stats.sprays.isEmpty()) return emptyList()
        val snapshot = GsmMod.prices.currentSnapshot()
        val npc = NeuRepo.npcSellPrices.value
        val summary = PestProfitLogic.summarize(stats, { id -> snapshot.unitPrice(id) ?: npc?.price(id) }) { id ->
            snapshot.bazaar[id]?.buyPrice ?: snapshot.lowestBinQuote(id)
        }
        return buildList {
            for (line in summary.lines.take(rows.value.toInt())) {
                add("${line.item} x${numbers.format(line.amount)}: ${line.value?.let(::formatCoins) ?: "?"}")
            }
            add("pests killed: ${numbers.format(summary.kills)}")
            if (summary.spraysUsed > 0) add("sprays: ${numbers.format(summary.spraysUsed)} (-${formatCoins(summary.sprayCost)})")
            if (summary.unpriced > 0) add("unpriced: ${summary.unpriced}")
            val label = if (summary.unpriced > 0) "priced profit" else "profit"
            add("$label: ${formatCoins(summary.profit)}")
        }
    }
}
