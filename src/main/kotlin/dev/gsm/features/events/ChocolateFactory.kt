package dev.gsm.features.events

import dev.gsm.GsmMod
import dev.gsm.core.data.PriceService
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.inventory.StorageProfileSelector
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.hud.component
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.chestSlots
import dev.gsm.util.drawSidePanel
import dev.gsm.util.formatCoins
import dev.gsm.util.formatRemaining
import dev.gsm.util.highlightSlot
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.item.ItemStack
import java.math.BigDecimal

@GsmFeature
internal object ChocolateFactory : Feature(
    "chocolate_factory", "Chocolate Factory", "stats panel, best upgrades and factory alerts", Category.EVENTS,
    defaultEnabled = true,
) {
    private val showStats = group("Stats") { toggle("show_stats", "Stats Panel", true) }
    private val shownLines = group("Stats") {
        multiSelect(
            "lines", "Lines", ChocolateFactoryStatsLogic.Line.entries.map { it.label },
            ChocolateFactoryStatsLogic.Line.entries.filter { it.defaultShown }.map { it.label }.toSet(),
            showStats::value,
        )
    }
    private val bestUpgradeHighlight = group("Upgrades") { toggle("factory_best_upgrade", "Highlight Best Upgrade", true) }
    private val upgradeReadyAlert = group("Upgrades") { toggle("upgrade_ready_alert", "Best Upgrade Affordable Alert") }
    private val barnWarning = group("Alerts") { toggle("barn_warning", "Barn Almost Full Warning", true) }
    private val barnWarningSpace = group("Alerts") {
        slider("barn_warning_space", "Warn at Free Barn Space", 2.0, 0.0..20.0, barnWarning::value)
    }
    private val strayRabbitAlert = group("Alerts") { toggle("stray_rabbit_alert", "Stray Rabbit Alert", true) }
    private val strayRabbitSound = group("Alerts") {
        toggle("stray_rabbit_sound", "Stray Rabbit Sound", true, strayRabbitAlert::value)
    }
    private val timeTowerReminder = group("Alerts") { toggle("time_tower_reminder", "Time Tower Reminder", true) }
    private val shopPrice = group("Shop") { toggle("shop_price", "Coins per Million Chocolate", true) }
    private val rowsShown = group("Shop") { slider("rows_shown", "Rows Shown", 10.0, 1.0..30.0, shopPrice::value) }

    private data class ShopPanel(
        val screen: AbstractContainerScreen<*>, val stateId: Int, val priceVersion: Long, val rows: Int, val lines: List<Component>,
    )

    private val menu = ChocolateFactoryLogic.SnapshotCache()
    private var visibleRabbits = emptyMap<Int, ChocolateFactoryLogic.StrayRabbit>()
    private var towerAlertMenu: Any? = null
    private var timeTowerEndsAt: Long? = null
    private val profiles = StorageProfileSelector()
    private var profile: String? = null
    private var stats: ChocolateFactoryStatsLogic.Snapshot? = null
    private var warnedBarn: ChocolateFactoryStatsLogic.Ratio? = null
    private var alertedUpgradeCost: BigDecimal? = null
    private var shopPanel: ShopPanel? = null
    private var ticks = 0

    init {
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<TabListUpdateEvent>(GsmMod.events) { event -> profiles.tab(event.lines)?.let(::observeProfile) }
        listen<ContainerRenderEvent>(GsmMod.events) { event ->
            renderMenu(event)
            renderStats(event)
            renderShop(event)
        }
        listen<TooltipEvent>(GsmMod.events, handler = ::onTooltip)
        GsmMod.events.subscribe<WorldChangeEvent> {
            clearMenu()
            shopPanel = null
            profiles.worldChanged()
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            clearMenu()
            timeTowerEndsAt = null
            clearStats()
            shopPanel = null
            profile = null
        }
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.inSkyBlock) profiles.tab(GsmMod.skyBlock.tabLines)?.let(::observeProfile)
    }

    override fun onDisable() {
        clearMenu()
        timeTowerEndsAt = null
        clearStats()
        shopPanel = null
    }

    private fun clearMenu() {
        menu.clear()
        visibleRabbits = emptyMap()
        towerAlertMenu = null
    }

    private fun clearStats() {
        stats = null
        warnedBarn = null
        alertedUpgradeCost = null
    }

    private fun onTick(event: ClientTickEvent) {
        val screen = event.client.gui.screen() as? AbstractContainerScreen<*>
        updateMenu(screen)
        tickTimeTower(nowMs())
        if (!GsmMod.skyBlock.inSkyBlock || ++ticks % STATS_SCAN_TICKS != 0) return
        val factoryScreen = screen?.takeIf { stripFormatting(it.title.string).trim() == ChocolateFactoryLogic.TITLE }
        if (factoryScreen != null) captureStats(factoryScreen) else checkUpgradeReady()
    }

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar) return
        profiles.chat(event.plain)?.let(::observeProfile)
        if (!GsmMod.skyBlock.inSkyBlock) return
        val timeTower = HoppityChat.parse(event.plain) as? HoppityChat.Message.TimeTower ?: return
        timeTowerEndsAt = nowMs() + timeTower.durationMs
    }

    private fun tickTimeTower(now: Long) {
        val endsAt = timeTowerEndsAt ?: return
        if (now < endsAt) return
        timeTowerEndsAt = null
        if (timeTowerReminder.value && GsmMod.skyBlock.inSkyBlock) {
            PopupManager.toast("time tower ended", "", accentColor = GOLD_ARGB, tag = "hoppity_time_tower")
        }
    }

    private fun updateMenu(screen: AbstractContainerScreen<*>?) {
        if (screen == null || !GsmMod.skyBlock.inSkyBlock ||
            stripFormatting(screen.title.string).trim() != ChocolateFactoryLogic.TITLE
        ) {
            clearMenu()
            return
        }
        val previous = menu.get(screen)
        if (previous == null) visibleRabbits = emptyMap()
        val slots = screen.chestSlots()
        val snapshot = menu.update(screen, slots.size) { index ->
            slots[index].takeIf { it.isActive }?.item ?: ItemStack.EMPTY
        }
        if (timeTowerReminder.value && snapshot.readyTowerSlot != null && towerAlertMenu !== screen) {
            towerAlertMenu = screen
            PopupManager.toast("time tower ready", "", accentColor = GOLD_ARGB, tag = "hoppity_time_tower")
        }
        val rabbits = if (strayRabbitAlert.value) snapshot.strayRabbits else emptyMap()
        if (rabbits === visibleRabbits) return
        for ((index, rabbit) in rabbits) {
            if (visibleRabbits[index] == rabbit) continue
            val subtitle = if (rabbit == ChocolateFactoryLogic.StrayRabbit.GOLDEN) rabbit.label else ""
            val sound = if (strayRabbitSound.value) SoundEvents.NOTE_BLOCK_PLING.value() else null
            PopupManager.toast("Stray Rabbit!", subtitle, accentColor = GOLD_ARGB, sound = sound, tag = "hoppity_stray_$index")
        }
        visibleRabbits = rabbits
    }

    private fun renderMenu(event: ContainerRenderEvent) {
        val snapshot = menu.get(event.screen) ?: return
        val slots = event.screen.chestSlots()
        val best = snapshot.analysis.best
        if (bestUpgradeHighlight.value) {
            if (best != null) {
                val slot = slots.getOrNull(best.slot)
                if (slot != null && slot.isActive && menu.matchesSlot(best.slot, slot.item)) {
                    event.highlightSlot(slot, GREEN, "BEST")
                }
            }
            val affordable = snapshot.analysis.bestAffordable
            if (affordable != null && affordable.slot != best?.slot) {
                val slot = slots.getOrNull(affordable.slot)
                if (slot != null && slot.isActive && menu.matchesSlot(affordable.slot, slot.item)) {
                    event.highlightSlot(slot, YELLOW, "BUY")
                }
            }
        }
        val tower = snapshot.readyTowerSlot
        if (timeTowerReminder.value && tower != null) {
            val slot = slots.getOrNull(tower)
            if (slot != null && slot.isActive && menu.matchesSlot(tower, slot.item)) event.highlightSlot(slot, GOLD, "USE")
        }
        if (!strayRabbitAlert.value) return
        for (index in snapshot.strayRabbits.keys) {
            val slot = slots.getOrNull(index) ?: continue
            if (slot.isActive && menu.matchesSlot(index, slot.item)) event.highlightSlot(slot, GOLD, fillAlpha = 0x65)
        }
    }

    private fun observeProfile(name: String) {
        if (profile != null && profile != name) clearStats()
        profile = name
    }

    private fun captureStats(screen: AbstractContainerScreen<*>) {
        val slots = screen.chestSlots().mapIndexedNotNull { index, slot ->
            if (!slot.isActive || !slot.hasItem()) return@mapIndexedNotNull null
            val item = SkyBlockItemUtil.metadata(slot.item)
            ChocolateFactoryLogic.SlotLore(index, item.displayName, item.lore)
        }
        val parsed = ChocolateFactoryStatsLogic.parse(slots)
        if (parsed.chocolate != null || parsed.perSecond != null) {
            val captured = ChocolateFactoryStatsLogic.Snapshot(parsed, System.currentTimeMillis())
            stats = captured
            alertedUpgradeCost = ChocolateFactoryStatsLogic.affordableUpgrade(captured, captured.capturedAt)
        }
        checkBarn(parsed.barn)
    }

    private fun checkBarn(barn: ChocolateFactoryStatsLogic.Ratio?) {
        val nearlyFull = barn != null && ChocolateFactoryStatsLogic.barnNearlyFull(barn, barnWarningSpace.value.toInt())
        if (barn == null || !barnWarning.value || !nearlyFull) {
            warnedBarn = null
            return
        }
        if (barn == warnedBarn) return
        warnedBarn = barn
        val title = if (barn.current >= barn.max) "rabbit barn full" else "rabbit barn almost full"
        PopupManager.toast(title, "${barn.current}/${barn.max} rabbits", accentColor = GOLD_ARGB, tag = "chocolate_barn")
    }

    private fun checkUpgradeReady() {
        if (!upgradeReadyAlert.value || !GsmMod.skyBlock.inSkyBlock) return
        val current = stats ?: return
        val cost = ChocolateFactoryStatsLogic.affordableUpgrade(current, System.currentTimeMillis()) ?: return
        if (cost == alertedUpgradeCost) return
        alertedUpgradeCost = cost
        val subtitle = "${formatCoins(cost.toDouble())} chocolate"
        PopupManager.toast("best upgrade affordable", subtitle, accentColor = GOLD_ARGB, tag = "chocolate_upgrade")
    }

    private fun renderStats(event: ContainerRenderEvent) {
        if (!showStats.value || !GsmMod.skyBlock.inSkyBlock ||
            stripFormatting(event.screen.title.string).trim() != ChocolateFactoryLogic.TITLE
        ) return
        val current = stats ?: return
        val selected = ChocolateFactoryStatsLogic.Line.entries.filter { it.label in shownLines.value }.toSet()
        val lines = ChocolateFactoryStatsLogic.lines(current, System.currentTimeMillis(), selected, HoppityEggLocations.hitmanSlotCosts())
        if (lines.isEmpty()) return
        event.drawSidePanel(listOf(Component.literal("chocolate factory").withColor(HudText.AQUA and 0xFFFFFF)) + lines.map(HudLine::component))
    }

    private fun renderShop(event: ContainerRenderEvent) {
        if (!shopPrice.value || !GsmMod.skyBlock.inSkyBlock ||
            stripFormatting(event.screen.title.string).trim() != ChocolateShopLogic.TITLE
        ) {
            shopPanel = null
            return
        }
        val prices = GsmMod.prices.currentSnapshot()
        val stateId = event.screen.menu.stateId
        val rows = rowsShown.value.toInt()
        val cached = shopPanel?.takeIf {
            it.screen === event.screen && it.stateId == stateId && it.priceVersion == prices.snapshotVersion && it.rows == rows
        }
        val lines = cached?.lines ?: shopLines(event, prices, rows).also {
            shopPanel = ShopPanel(event.screen, stateId, prices.snapshotVersion, rows, it)
        }
        event.drawSidePanel(lines)
    }

    private fun shopLines(event: ContainerRenderEvent, prices: PriceService.Snapshot, rows: Int): List<Component> {
        val offers = event.screen.chestSlots().mapNotNull { slot ->
            if (slot.item.isEmpty) return@mapNotNull null
            val item = SkyBlockItemUtil.metadata(slot.item)
            val id = item.marketId ?: item.id ?: return@mapNotNull null
            val value = prices.unitPrice(id)?.times(slot.item.count) ?: return@mapNotNull null
            ChocolateShopLogic.offer(stripFormatting(item.displayName).trim(), item.lore, value) { name ->
                val costId = SkyBlockNumbers.normalizeItemId(name)
                prices.bazaar[costId]?.buyPrice?.takeIf { it.isFinite() && it > 0 } ?: prices.lowestBinQuote(costId)
            }
        }
        val best = offers.sortedByDescending { it.coinsPerMillion }.take(rows)
        if (best.isEmpty()) return emptyList()
        return listOf(Component.literal("coins per 1m chocolate").withColor(HudText.AQUA and 0xFFFFFF)) + best.map { offer ->
            val color = if (offer.coinsPerMillion > 0) HudText.WHITE else HudText.RED
            Component.literal("${offer.name}: ${formatCoins(offer.coinsPerMillion)}").withColor(color and 0xFFFFFF)
        }
    }

    private fun onTooltip(event: TooltipEvent) {
        if (!GsmMod.skyBlock.inSkyBlock) return
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return
        val snapshot = menu.get(screen) ?: return
        val slotIndex = screen.chestSlots().indexOfFirst { it.isActive && it.item === event.stack }
        if (slotIndex < 0) return
        val analysis = snapshot.analysis
        val upgrade = analysis.upgradeForSlot(slotIndex) ?: return
        val paybackMs = analysis.paybackMillis(upgrade)
        val affordableMs = analysis.millisUntilAffordable(upgrade)
        if (paybackMs == null && (affordableMs == null || affordableMs <= 0L)) return
        event.lines.add(Component.empty())
        if (paybackMs != null) {
            event.lines.add(
                Component.literal("Payback: ").withColor(HudText.GRAY and 0xFFFFFF)
                    .append(Component.literal(formatRemaining(paybackMs)).withColor(HudText.AQUA and 0xFFFFFF)),
            )
        }
        if (affordableMs != null && affordableMs > 0L) {
            event.lines.add(
                Component.literal("Affordable in: ").withColor(HudText.GRAY and 0xFFFFFF)
                    .append(Component.literal(formatRemaining(affordableMs)).withColor(HudText.YELLOW and 0xFFFFFF)),
            )
        }
    }

    private const val GREEN = 0x55FF55
    private const val YELLOW = 0xFFFF55
    private const val GOLD = 0xFFD34E
    private const val GOLD_ARGB = 0xFFFFD34E.toInt()
    private const val STATS_SCAN_TICKS = 10
}
