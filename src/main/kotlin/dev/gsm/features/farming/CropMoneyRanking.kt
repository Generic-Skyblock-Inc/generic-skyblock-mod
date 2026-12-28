package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.repo.NeuRepo
import dev.gsm.features.farming.CropMoneyLogic.PriceSource
import dev.gsm.features.farming.GardenSuiteLogic.Crop
import dev.gsm.ui.hud.HudItems
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.formatCoins
import dev.gsm.util.nowMs
import java.util.EnumMap

internal class CropMoneyRanking(private val priceSource: () -> PriceSource, private val rowsShown: () -> Int) {
    private val speeds = FarmingStatsLogic.CropSpeeds()
    private val rareDrops = EnumMap<Crop, MutableMap<String, Long>>(Crop::class.java)
    private var heldCrop: Crop? = null
    private var lastSavedAt = nowMs()

    fun observeTool(tool: HeldFarmingTool, now: Long) {
        speeds.observe(tool, now)
        if (tool.crop != heldCrop || now - lastSavedAt > SAVE_INTERVAL_MS) saveSpeeds()
        heldCrop = tool.crop
    }

    fun observeChat(plain: String) {
        val crop = heldCrop ?: return
        val name = FarmingStatsLogic.rareCrop(plain) ?: return
        val drops = rareDrops.getOrPut(crop, ::mutableMapOf)
        drops[name] = (drops[name] ?: 0L) + 1
    }

    fun saveSpeeds() {
        lastSavedAt = nowMs()
        val measured = speeds.all()
        if (measured.isEmpty()) return
        GardenProfileStore.update { data -> data.copy(cropsPerHour = data.cropsPerHour + measured.mapKeys { it.key.name }) }
    }

    fun forgetSpeeds() {
        clear()
        GardenProfileStore.update { it.copy(cropsPerHour = emptyMap()) }
    }

    fun clear() {
        speeds.reset()
        rareDrops.clear()
        heldCrop = null
    }

    fun lines(): List<HudLine> = listOf(title()) + rankedLines()

    fun previewLines(): List<HudLine> = listOf(
        title(),
        moneyLine(1, Crop.WHEAT, "8.6M", "1.2M", held = true),
        moneyLine(2, Crop.CARROT, "7.4M", null, held = false),
        moneyLine(3, Crop.COCOA, "6.1M", null, held = false),
    )

    private fun rankedLines(): List<HudLine> {
        val stored = GardenProfileStore.current()?.cropsPerHour.orEmpty()
        val measured = speeds.all()
        val snapshot = GsmMod.prices.currentSnapshot()
        val npc = NeuRepo.npcSellPrices.value
        val prices = CropMoneyLogic.Prices(priceSource(), snapshot.bazaar::get) { npc?.price(it) }
        val tab = GsmMod.skyBlock.tabLines
        val fortune = GardenSuiteLogic.farmingFortune(tab)?.let { base -> base + (FarmingStatsLogic.cropFortune(tab, Crop.WHEAT) ?: 0.0) }
        val entries = Crop.entries.mapNotNull { crop ->
            val perHour = (measured[crop] ?: stored[crop.name])?.takeIf { it.isFinite() && it > 0 } ?: return@mapNotNull null
            CropMoneyLogic.money(crop, perHour, prices, fortune, rarePerHour(crop)) { prices.of(GardenSuiteLogic.bazaarId(it)) }
        }
        val ranked = CropMoneyLogic.rank(entries)
        if (ranked.isEmpty()) {
            return if (entries.isEmpty()) listOf(HudText.text("farm a crop to add it", HudText.MUTED))
            else listOf(HudText.text("Prices unavailable", HudText.BAD))
        }
        return ranked.take(rowsShown()).mapIndexed { index, money ->
            moneyLine(
                index + 1,
                money.crop,
                formatCoins(money.cropCoins ?: 0.0),
                money.byProductCoins.takeIf { it > 0 }?.let(::formatCoins),
                money.crop == heldCrop,
            )
        }
    }

    private fun title(): HudLine = HudText.title("Money per Hour")

    private fun moneyLine(rank: Int, crop: Crop, coins: String, byProductCoins: String?, held: Boolean): HudLine = HudLine(buildList {
        add(HudSpan("$rank. ", HudText.MUTED))
        add(HudSpan("${crop.displayName}: ", if (held) HudText.AQUA else HudText.LABEL))
        add(HudSpan(coins, HudText.COINS))
        byProductCoins?.let { add(HudSpan(" +$it", HudText.MUTED)) }
        if (held) add(HudSpan(" <", HudText.AQUA))
    }, HudItems.icon(crop.marketId))

    private fun rarePerHour(crop: Crop): Map<String, Double> {
        val hours = speeds.activeHours(crop) ?: return emptyMap()
        return rareDrops[crop].orEmpty().mapValues { (_, count) -> count / hours }
    }

    private companion object {
        const val SAVE_INTERVAL_MS = 60_000L
    }
}
