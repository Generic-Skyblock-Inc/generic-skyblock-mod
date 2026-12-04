package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.NeuRepo
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.farming.CropMoneyLogic.PriceSource
import dev.gsm.features.farming.GardenSuiteLogic.Crop
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.formatCoins
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import java.util.EnumMap

@GsmFeature
internal object CropMoneyDisplay : Feature(
    "crop_money_per_hour", "Crop Money per Hour", "coins per hour for each crop you farm", Category.FARMING,
    setOf(SkyBlockIsland.GARDEN),
) {
    private val display = hud("crop_money", "Money per Hour", HudBounds(x = 8f, y = 182f), listOf(
        "1. wheat: 8.6M +1.2M <", "2. carrot: 7.4M", "3. cocoa beans: 6.1M",
    ))
    private val priceSource = dropdown("price_source", "Price", PriceSource.entries.map { it.label }, PriceSource.SELL_OFFER.label)
    private val rows = slider("rows", "Crops Shown", 5.0, 1.0..13.0)

    private val speeds = FarmingStatsLogic.CropSpeeds()
    private val rareDrops = EnumMap<Crop, MutableMap<String, Long>>(Crop::class.java)
    private var heldCrop: Crop? = null
    private var lastSavedAt = nowMs()
    private var ticks = 0

    init {
        listen<TabListUpdateEvent>(GsmMod.events) { GardenProfileStore.observeTab(it.lines) }
        GsmMod.events.subscribe<WorldChangeEvent> {
            saveSpeeds()
            clear()
            GardenProfileStore.worldChanged()
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            GardenProfileStore.observeChat(event.plain)
            val crop = heldCrop ?: return@listen
            val name = FarmingStatsLogic.rareCrop(event.plain) ?: return@listen
            val drops = rareDrops.getOrPut(crop, ::mutableMapOf)
            drops[name] = (drops[name] ?: 0L) + 1
        }
        listen<ClientTickEvent>(GsmMod.events) { if (ticks++ % SCAN_TICKS == 0) tick(it.client) }
        action("reset", "Reset Crop Speeds") {
            clear()
            GardenProfileStore.update { it.copy(cropsPerHour = emptyMap()) }
        }
        HudManager.registerLineHud(this, display, "money per hour", preview = ::previewLines, lines = ::lines)
    }

    override fun onDisable() {
        saveSpeeds()
        clear()
    }

    private fun tick(client: Minecraft) {
        val player = client.player ?: return
        val level = client.level ?: return
        val tool = FarmingTool.read(player.mainHandItem, level.overworldClockTime)
        val now = nowMs()
        speeds.observe(tool, now)
        if (tool.crop != heldCrop || now - lastSavedAt > SAVE_INTERVAL_MS) saveSpeeds()
        heldCrop = tool.crop
    }

    private fun saveSpeeds() {
        lastSavedAt = nowMs()
        val measured = speeds.all()
        if (measured.isEmpty()) return
        GardenProfileStore.update { data -> data.copy(cropsPerHour = data.cropsPerHour + measured.mapKeys { it.key.name }) }
    }

    private fun lines(): List<HudLine> {
        val stored = GardenProfileStore.current()?.cropsPerHour.orEmpty()
        val measured = speeds.all()
        val snapshot = GsmMod.prices.currentSnapshot()
        val npc = NeuRepo.npcSellPrices.value
        val source = PriceSource.entries.firstOrNull { it.label == priceSource.value } ?: PriceSource.SELL_OFFER
        val prices = CropMoneyLogic.Prices(source, snapshot.bazaar::get) { npc?.price(it) }
        val tab = GsmMod.skyBlock.tabLines
        val fortune = GardenSuiteLogic.farmingFortune(tab)?.let { base -> base + (FarmingStatsLogic.cropFortune(tab, Crop.WHEAT) ?: 0.0) }
        val entries = Crop.entries.mapNotNull { crop ->
            val perHour = (measured[crop] ?: stored[crop.name])?.takeIf { it.isFinite() && it > 0 } ?: return@mapNotNull null
            CropMoneyLogic.money(crop, perHour, prices, fortune, rarePerHour(crop)) { prices.of(GardenSuiteLogic.bazaarId(it)) }
        }
        val ranked = CropMoneyLogic.rank(entries)
        if (ranked.isEmpty()) {
            return if (entries.isEmpty()) listOf(HudText.text("farm a crop to add it", HudText.MUTED))
            else listOf(HudText.text("prices unavailable", HudText.BAD))
        }
        return ranked.take(rows.value.toInt()).mapIndexed { index, money ->
            moneyLine(
                index + 1,
                money.crop.displayName.lowercase(),
                formatCoins(money.cropCoins ?: 0.0),
                money.byProductCoins.takeIf { it > 0 }?.let(::formatCoins),
                money.crop == heldCrop,
            )
        }
    }

    private fun previewLines(): List<HudLine> = listOf(
        moneyLine(1, "wheat", "8.6M", "1.2M", held = true),
        moneyLine(2, "carrot", "7.4M", null, held = false),
        moneyLine(3, "cocoa beans", "6.1M", null, held = false),
    )

    private fun moneyLine(rank: Int, crop: String, coins: String, byProductCoins: String?, held: Boolean): HudLine = HudLine(buildList {
        add(HudSpan("$rank. ", HudText.MUTED))
        add(HudSpan("$crop: ", if (held) HudText.AQUA else HudText.LABEL))
        add(HudSpan(coins, HudText.COINS))
        byProductCoins?.let { add(HudSpan(" +$it", HudText.MUTED)) }
        if (held) add(HudSpan(" <", HudText.AQUA))
    })

    private fun rarePerHour(crop: Crop): Map<String, Double> {
        val hours = speeds.activeHours(crop) ?: return emptyMap()
        return rareDrops[crop].orEmpty().mapValues { (_, count) -> count / hours }
    }

    private fun clear() {
        speeds.reset()
        rareDrops.clear()
        heldCrop = null
        ticks = 0
    }

    private const val SCAN_TICKS = 5
    private const val SAVE_INTERVAL_MS = 60_000L
}
