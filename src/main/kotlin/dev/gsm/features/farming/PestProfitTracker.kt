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
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.formatCoins
import java.text.NumberFormat
import java.util.Locale

@GsmFeature
internal object PestProfitTracker : Feature(
    "pest_profit_tracker", "Pest Profit Tracker", "value of your pest drops", Category.FARMING, setOf(SkyBlockIsland.GARDEN),
) {
    private val display = hud("pest_profit", "Pest Profit", HudBounds(x = 0f, y = -36f, anchor = HudAnchor.BOTTOM_CENTER), listOf(
        "Enchanted Potato x1,920: 1.1M", "Mutant Nether Wart x9: 800k", "pests killed: 34", "sprays: 3 (-90k)", "profit: 1.8M",
    ))
    private val rows = slider("rows", "Items Shown", 8.0, 1.0..30.0)
    private val hideChat = toggle("hide_chat", "Hide Pest Drop Chat")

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
        action("reset", "Reset Pest Profit") { GardenProfileStore.update { it.copy(pestProfit = PestProfitStats()) } }
        HudManager.registerLineHud(this, display, preview = ::previewLines, lines = ::lines)
    }

    private fun lines(): List<HudLine> {
        val stats = GardenProfileStore.current()?.pestProfit ?: return emptyList()
        if (stats.drops.isEmpty() && stats.sprays.isEmpty()) return emptyList()
        val snapshot = GsmMod.prices.currentSnapshot()
        val npc = NeuRepo.npcSellPrices.value
        val summary = PestProfitLogic.summarize(stats, { id -> snapshot.unitPrice(id) ?: npc?.price(id) }) { id ->
            snapshot.bazaar[id]?.buyPrice ?: snapshot.lowestBinQuote(id)
        }
        return buildList {
            for (line in summary.lines.take(rows.value.toInt())) {
                add(dropLine(line.item, numbers.format(line.amount), line.value?.let(::formatCoins)))
            }
            add(killsLine(numbers.format(summary.kills)))
            if (summary.spraysUsed > 0) add(spraysLine(numbers.format(summary.spraysUsed), formatCoins(summary.sprayCost)))
            if (summary.unpriced > 0) add(HudText.line("unpriced", summary.unpriced.toString(), HudText.WARN))
            add(profitLine(if (summary.unpriced > 0) "priced profit" else "profit", formatCoins(summary.profit), summary.profit < 0))
        }
    }

    private fun previewLines(): List<HudLine> = listOf(
        dropLine("Enchanted Potato", "1,920", "1.1M"),
        dropLine("Mutant Nether Wart", "9", "800k"),
        killsLine("34"),
        spraysLine("3", "90k"),
        profitLine("profit", "1.8M", loss = false),
    )

    private fun dropLine(item: String, amount: String, coins: String?): HudLine = HudLine(listOf(
        HudSpan("$item x$amount: ", HudText.LABEL),
        if (coins != null) HudSpan(coins, HudText.COINS) else HudSpan("?", HudText.MUTED),
    ))

    private fun killsLine(kills: String): HudLine = HudText.line("pests killed", kills, PEST_COLOR)

    private fun spraysLine(sprays: String, cost: String): HudLine = HudLine(listOf(
        HudSpan("sprays: ", HudText.LABEL),
        HudSpan(sprays, HudText.VALUE),
        HudSpan(" (-$cost)", HudText.BAD),
    ))

    private fun profitLine(label: String, coins: String, loss: Boolean): HudLine =
        HudText.line(label, coins, if (loss) HudText.BAD else HudText.COINS)

    private const val PEST_COLOR = 0xFF00AA00.toInt()
}
