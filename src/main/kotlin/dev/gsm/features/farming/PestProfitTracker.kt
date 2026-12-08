package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.repo.NeuRepo
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.formatCoins
import dev.gsm.util.formatInteger

internal object PestProfitTracker {
    fun isDropMessage(plain: String): Boolean = PestProfitLogic.parse(plain) != null

    fun observeChat(plain: String) {
        PestProfitLogic.parse(plain)?.let { drop ->
            GardenProfileStore.update { it.copy(pestProfit = PestProfitLogic.record(it.pestProfit, drop)) }
        }
        GardenParsers.spray(plain)?.let { spray ->
            GardenProfileStore.update { it.copy(pestProfit = PestProfitLogic.recordSpray(it.pestProfit, spray.bait, spray.amount)) }
        }
    }

    fun reset() = GardenProfileStore.update { it.copy(pestProfit = PestProfitStats()) }

    fun lines(rowsShown: Int): List<HudLine> {
        val stats = GardenProfileStore.current()?.pestProfit ?: return emptyList()
        if (stats.drops.isEmpty() && stats.sprays.isEmpty()) return emptyList()
        val snapshot = GsmMod.prices.currentSnapshot()
        val npc = NeuRepo.npcSellPrices.value
        val summary = PestProfitLogic.summarize(stats, { id -> snapshot.unitPrice(id) ?: npc?.price(id) }) { id ->
            snapshot.bazaar[id]?.buyPrice ?: snapshot.lowestBinQuote(id)
        }
        return buildList {
            for (line in summary.lines.take(rowsShown)) {
                add(dropLine(line.item, formatInteger(line.amount), line.value?.let(::formatCoins)))
            }
            add(killsLine(formatInteger(summary.kills)))
            if (summary.spraysUsed > 0) add(spraysLine(formatInteger(summary.spraysUsed), formatCoins(summary.sprayCost)))
            if (summary.unpriced > 0) add(HudText.line("unpriced", summary.unpriced.toString(), HudText.WARN))
            add(profitLine(if (summary.unpriced > 0) "priced profit" else "profit", formatCoins(summary.profit), summary.profit < 0))
        }
    }

    fun previewLines(): List<HudLine> = listOf(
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
