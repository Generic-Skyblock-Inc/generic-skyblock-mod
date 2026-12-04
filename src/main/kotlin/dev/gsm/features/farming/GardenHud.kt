package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ScoreboardUpdateEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.farming.GardenSuiteLogic.Crop
import dev.gsm.features.farming.GardenSuiteLogic.JacobContest
import dev.gsm.features.general.SackParser
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.util.formatCoins
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import java.text.NumberFormat
import java.util.Locale

@GsmFeature
internal object GardenHud : Feature(
    "garden_hud", "Garden HUD", "visitors, composter, jacob contest and farming rates",
    Category.FARMING, setOf(SkyBlockIsland.GARDEN), defaultEnabled = true,
) {
    private val gardenHud = hud(
        "garden_hud", "Garden and Jacob", HudBounds(x = 8f, y = 8f),
        listOf(
            "Visitors: 4/5", "Next visitor: 01:20", "Composter: 03:50 left", "Jacob: Carrot, 15:14",
            "Medal: Gold, 18,000 target", "Farming Fortune: 810", "Crops/hr: 580,000", "Coins/hr: 5.3M",
        ),
    )

    private val amounts = NumberFormat.getNumberInstance(Locale.US).apply { maximumFractionDigits = 2 }
    private val farming = GardenSuiteLogic.FarmingSession()
    private val sackCrops = GardenSackCrops()
    private var pendingSackHarvest = false
    private var gardenActive = false
    private var tab: GardenSuiteLogic.GardenTab? = null
    private var sidebarSeen = false
    private var contest: JacobContest? = null
    private var sidebarFortune: Double? = null

    init {
        listen<ScoreboardUpdateEvent>(GsmMod.events) { observeSidebar(it.lines) }
        listen<TabListUpdateEvent>(GsmMod.events) { tab = GardenSuiteLogic.tab(it.lines) }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar && SackParser.isSackMessage(event.plain)) {
                if (sackCrops.observe(SackParser.chatChanges(event.formatted))) pendingSackHarvest = true
            }
        }
        GsmMod.events.subscribe<ClientTickEvent> { tick(it.client) }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerCustomHud(this, gardenHud, ::hudContent)
    }

    override fun onDisable() = clear()

    private fun tick(client: Minecraft) {
        if (!enabled || !GsmMod.skyBlock.inSkyBlock || GsmMod.skyBlock.island !in islands) {
            if (gardenActive) clear()
            return
        }
        if (!gardenActive) {
            gardenActive = true
            if (tab == null) tab = GardenSuiteLogic.tab(GsmMod.skyBlock.tabLines)
            if (!sidebarSeen) observeSidebar(GsmMod.skyBlock.scoreboardLines)
        }
        val player = client.player
        val screen = client.gui.screen() as? AbstractContainerScreen<*>
        val now = nowMs()
        val sackReport = pendingSackHarvest
        pendingSackHarvest = false
        if (player == null || screen != null) {
            farming.observeInventory(null, now)
            return
        }
        val counts = buildMap<Crop, Long> {
            for (stack in player.inventory.nonEquipmentItems) {
                if (stack.isEmpty) continue
                val id = SkyBlockItemUtil.metadata(stack).id ?: continue
                val product = GardenSuiteLogic.cropProduct(id) ?: continue
                put(product.crop, (get(product.crop) ?: 0) + stack.count.toLong() * product.units)
            }
        }
        farming.observeInventory(sackCrops.combinedWith(counts), now, sackReport)
    }

    private fun observeSidebar(lines: List<String>) {
        val current = GardenSuiteLogic.jacobContest(lines)
        contest = current
        sidebarFortune = GardenSuiteLogic.farmingFortune(lines)
        sidebarSeen = true
        farming.observeContest(current, nowMs())
    }

    private fun hudContent(preview: Boolean): HudContent? {
        if (preview) return HudText.lines(gardenHud.previewLines)
        val currentTab = tab
        val lines = buildList {
            currentTab?.visitors?.let { add(HudText.labelled("Visitors: $it/${GardenSuiteLogic.VISITOR_CAPACITY}")) }
            currentTab?.nextVisitor?.let { add(HudText.labelled("Next visitor: $it")) }
            currentTab?.composter?.takeUnless { Composter.enabled }?.let { composter ->
                val shortage = composter.shortage
                val timeLeft = composter.timeLeft?.let { if (it.any(Char::isDigit)) "$it left" else it }
                val status = shortage ?: timeLeft ?: composter.status ?: "Unknown"
                addAll(HudText.value("Composter", status, if (shortage == null) HudText.VALUE else HudText.BAD).lines)
            }
            currentTab?.spray?.takeUnless { PestTracker.enabled }?.let { add(HudText.labelled("Spray: ${it.name}, ${formatDuration(it.timeLeftMillis)}")) }
            contest?.let { current ->
                val time = current.timeLeftMillis?.let { ", ${formatDuration(it)}" }.orEmpty()
                add(HudText.labelled("Jacob: ${current.crop.displayName}$time"))
                current.collected?.let { add(HudText.labelled("Collected: ${amounts.format(it)}")) }
                current.medal?.let { medal ->
                    val value = buildString {
                        append(medal.name)
                        medal.percentile?.let { append(", top ${amounts.format(it)}%") }
                        medal.target?.let { append(", ${amounts.format(it)} target") }
                        medal.delta?.let { append(", ${if (it > 0) "+" else ""}${amounts.format(it)}") }
                    }
                    add(HudText.labelled("Medal: $value"))
                }
            }
            (currentTab?.farmingFortune ?: sidebarFortune)?.takeUnless { FarmingFortune.enabled }?.let {
                add(HudText.labelled("Farming Fortune: ${amounts.format(it)}"))
            }
            val bazaar = GsmMod.prices.currentSnapshot().bazaar
            farming.rates { bazaar[it]?.sellPrice }?.let {
                add(HudText.labelled("Crops/hr: ${amounts.format(it.cropsPerHour)}"))
                it.coinsPerHour?.let { coins -> add(HudText.labelled("coins/h: ${formatCoins(coins)}")) }
            }
        }
        return lines.takeIf { it.isNotEmpty() }?.let(::HudContent)
    }

    private fun clear() {
        gardenActive = false
        tab = null
        sidebarSeen = false
        contest = null
        sidebarFortune = null
        farming.reset()
        sackCrops.clear()
        pendingSackHarvest = false
    }
}

internal class GardenSackCrops {
    private val cropChanges = mutableMapOf<Crop, Long>()

    fun observe(changes: List<SackParser.Change>): Boolean {
        var hasCropGain = false
        for ((name, delta) in changes) {
            val product = GardenSuiteLogic.cropProduct(GardenSuiteLogic.bazaarId(name)) ?: continue
            val units = product.units.toLong()
            if (delta < Long.MIN_VALUE / units || delta > Long.MAX_VALUE / units) continue
            val change = delta * units
            val previous = cropChanges[product.crop] ?: 0L
            if (change > 0 && previous > Long.MAX_VALUE - change) continue
            if (change < 0 && previous < Long.MIN_VALUE - change) continue
            cropChanges[product.crop] = previous + change
            if (change > 0) hasCropGain = true
        }
        return hasCropGain
    }

    fun combinedWith(inventory: Map<Crop, Long>): Map<Crop, Long> {
        if (cropChanges.isEmpty()) return inventory
        return inventory.toMutableMap().apply {
            for ((crop, change) in cropChanges) {
                val count = get(crop) ?: 0L
                put(crop, change.coerceAtMost(Long.MAX_VALUE - count) + count)
            }
        }
    }

    fun clear() = cropChanges.clear()
}
