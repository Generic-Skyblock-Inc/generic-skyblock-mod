package dev.gsm.features.mining

import dev.gsm.GsmMod
import dev.gsm.core.repo.NeuRepo
import dev.gsm.features.mining.MiningSuiteLogic.Powder
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.formatCoins
import dev.gsm.util.stripFormatting
import java.util.EnumMap

internal object MiningLoot {
    data class Drop(val name: String, val amount: Long)

    data class Block(val header: MatchResult, val drops: List<Drop>)

    data class Valuation(val total: Double, val unpriced: Long)

    class Reader(private val header: Regex) {
        private var open: MatchResult? = null
        private val drops = mutableListOf<Drop>()

        fun read(raw: String): List<Block> = buildList {
            for (line in raw.lineSequence()) {
                val plain = stripFormatting(line)
                val text = plain.trim()
                if (text.isEmpty()) continue
                val started = header.matchEntire(text)
                if (started != null) {
                    open = started
                    drops.clear()
                    continue
                }
                val current = open ?: continue
                when {
                    text.all { it == SEPARATOR } -> {
                        add(Block(current, drops.toList()))
                        this@Reader.clear()
                    }
                    plain.startsWith(ITEM_INDENT) -> drop(text)?.let(drops::add)
                }
            }
        }

        fun clear() {
            open = null
            drops.clear()
        }
    }

    class Ledger {
        private val items = linkedMapOf<String, Long>()
        private val powders = EnumMap<Powder, Long>(Powder::class.java)

        val counts: Map<String, Long> get() = items

        val isEmpty: Boolean get() = items.isEmpty() && powders.isEmpty()

        fun add(drops: List<Drop>) {
            for (drop in drops) {
                val powder = powderNamed(drop.name)
                if (powder != null) powders[powder] = powder(powder) + drop.amount
                else items[drop.name] = (items[drop.name] ?: 0) + drop.amount
            }
        }

        fun powder(type: Powder): Long = powders[type] ?: 0

        fun value(price: (String) -> Double?): Valuation {
            var total = 0.0
            var unpriced = 0L
            for ((name, amount) in items) {
                val each = price(name)
                if (each == null) unpriced += amount else total += each * amount
            }
            return Valuation(total, unpriced)
        }

        fun mostValuable(limit: Int, price: (String) -> Double?): List<Pair<String, Long>> =
            items.entries.sortedByDescending { (name, amount) -> (price(name) ?: 0.0) * amount }
                .take(limit).map { it.key to it.value }

        fun clear() {
            items.clear()
            powders.clear()
        }
    }

    fun drop(text: String): Drop? {
        val match = dropLine.matchEntire(text.trimStart { !it.isLetterOrDigit() && it != '(' }) ?: return null
        val (name, amount) = match.destructured
        val count = if (amount.isEmpty()) 1 else SkyBlockNumbers.parseGroupedLong(amount) ?: return null
        return Drop(name.trim(), count)
    }

    fun powderNamed(name: String): Powder? =
        powderName.matchEntire(name)?.groupValues?.get(1)?.let { label -> Powder.entries.first { it.label.equals(label, true) } }

    fun itemId(name: String, repoId: (String) -> String?): String? {
        gemstone.matchEntire(name)?.let { match ->
            val (tier, gem) = match.destructured
            return "${tier.uppercase()}_${gem.uppercase()}_GEM"
        }
        val candidates = SkyBlockNumbers.candidateMarketIds(name)
        if (name.startsWith(ENCHANTED_BOOK)) return candidates.firstOrNull()
        return repoId(name) ?: candidates.firstOrNull()
    }

    fun unitPrice(name: String): Double? = itemId(name) { NeuRepo.index?.itemsNamed(it)?.firstOrNull()?.id }
        ?.let(GsmMod.prices.currentSnapshot()::unitPrice)

    fun costPrice(id: String): Double? {
        val prices = GsmMod.prices.currentSnapshot()
        return prices.bazaar[id]?.buyPrice?.takeIf { it > 0.0 && it.isFinite() } ?: prices.unitPrice(id)
    }

    private val dropLine = Regex("""(.+?)(?: x([\d,]+))?""")
    private val powderName = Regex("""(Mithril|Gemstone|Glacite) Powder""", RegexOption.IGNORE_CASE)
    private val gemstone = Regex(
        """(Rough|Flawed|Fine|Flawless|Perfect) (Ruby|Amethyst|Jade|Sapphire|Amber|Topaz|Jasper|Opal|Aquamarine|Citrine|Onyx|Peridot) Gemstone""",
    )
    private const val ENCHANTED_BOOK = "Enchanted Book"
    private const val ITEM_INDENT = "    "
    private const val SEPARATOR = '▬'
}

internal object MiningProfitLines {
    fun loot(total: Double, unpriced: Long): HudLine = HudLine(buildList {
        addAll(HudText.line("loot", formatCoins(total), HudText.COINS).spans)
        if (unpriced > 0) add(HudSpan(" ($unpriced unpriced)", HudText.MUTED))
    })

    fun cost(label: String, cost: Double, detail: String? = null): HudLine = HudLine(buildList {
        addAll(HudText.line(label, "-${formatCoins(cost)}", HudText.BAD).spans)
        detail?.let { add(HudSpan(" ($it)", HudText.MUTED)) }
    })

    fun profit(profit: Double, detail: String? = null): HudLine = HudLine(buildList {
        addAll(HudText.line("profit", formatCoins(profit), if (profit < 0) HudText.BAD else HudText.COINS).spans)
        detail?.let { add(HudSpan(" ($it)", HudText.MUTED)) }
    })

    fun glacitePowder(amount: Long): HudLine = HudText.line("glacite powder", formatCoins(amount.toDouble()), Powder.GLACITE.color)
}
