package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.data.PriceService
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.farming.GardenMenusLogic.Bracket
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.ui.hud.HudItems
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.chestSlots
import dev.gsm.util.formatCoins
import dev.gsm.util.formatInteger
import dev.gsm.util.highlightSlot
import dev.gsm.util.stripFormatting
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component

@GsmFeature
internal object GardenMenus : Feature(
    "garden_menus", "Garden Menus", "shop prices and contest rewards",
    Category.FARMING, defaultEnabled = true,
) {
    private val skyMartPrices = group("Prices") { toggle("skymart_prices", "SkyMart Coins per Copper", true) }
    private val anitaPrices = group("Prices") { toggle("anita_prices", "Anita Coins per Medal", true) }
    private val rowsShown = group("Prices") { slider("rows_shown", "Shop Rows", 10.0, 1.0..30.0) { skyMartPrices.value || anitaPrices.value } }
    private val contestTargets = group("Composter & Menus") { toggle("contest_targets", "Contest Fortune and Time", true) }
    private val zorroReminder = group("Composter & Menus") { toggle("zorro_protection", "Zorro Cape Reminder", true) }
    private val deskPestHighlight = group("Composter & Menus") { toggle("desk_pest_highlight", "Highlight Infested Plots in Desk", true) }

    private data class ShopRow(val name: String, val id: String, val value: Double)
    private data class ShopCache(
        val screen: AbstractContainerScreen<*>,
        val stateId: Int,
        val priceVersion: Long,
        val rowLimit: Int,
        val lines: List<Component>,
    )

    private var cache: ShopCache? = null
    private var cloak = GardenMenusLogic.Cloak.UNKNOWN

    init {
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::render)
        listen<ContainerRenderEvent.BeforeSlots>(GsmMod.events, handler = ::renderBeforeSlots)
        listen<TooltipEvent>(GsmMod.events, handler = ::contestTooltip)
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            cloak = GardenMenusLogic.equippedCloak(event.plain) ?: return@listen
        }
        GsmMod.events.subscribe<WorldChangeEvent> { cache = null }
        GsmMod.events.subscribe<ServerDisconnectEvent> { cloak = GardenMenusLogic.Cloak.UNKNOWN }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen !is AbstractContainerScreen<*> || !GardenMenusLogic.isYourContests(screen.title.string)) return@register
            ScreenMouseEvents.beforeMouseClick(screen).register { _, _ -> warnAboutClaim(screen) }
        }
    }

    override fun onDisable() {
        cache = null
    }

    private fun renderBeforeSlots(event: ContainerRenderEvent.BeforeSlots) {
        val title = event.screen.title.string
        if (GardenMenusLogic.isYourContests(title)) return highlightClaimableContests(event)
        if (!deskPestHighlight.value || !GardenMenusLogic.isDeskPlotsMenu(title)) return
        for (slot in event.screen.chestSlots()) {
            if (!slot.hasItem()) continue
            val pests = GardenMenusLogic.deskPlotPests(SkyBlockItemUtil.metadata(slot.item).lore) ?: continue
            if (pests > 0) event.highlightSlot(slot, HudText.RED, fillAlpha = 0x64)
        }
    }

    private fun highlightClaimableContests(event: ContainerRenderEvent.BeforeSlots) {
        for (slot in event.screen.chestSlots()) {
            if (!slot.hasItem() || !GardenMenusLogic.isClaimableContest(SkyBlockItemUtil.metadata(slot.item).lore)) continue
            event.highlightSlot(slot, HudText.GREEN, fillAlpha = 0x64)
        }
    }

    private fun render(event: ContainerRenderEvent) {
        val title = event.screen.title.string
        if (EQUIPMENT_MARKER in title) trackCloak(event.screen)
        val kind = when {
            skyMartPrices.value && title.startsWith(GardenMenusLogic.SKYMART_PREFIX) -> ShopKind.COPPER
            anitaPrices.value && title == GardenMenusLogic.ANITA_TITLE -> ShopKind.MEDALS
            else -> return
        }
        val prices = GsmMod.prices.currentSnapshot()
        val stateId = event.screen.menu.stateId
        val rowLimit = rowsShown.value.toInt()
        val cached = cache?.takeIf {
            it.screen === event.screen && it.stateId == stateId && it.priceVersion == prices.snapshotVersion && it.rowLimit == rowLimit
        }
        val lines = cached?.lines ?: shopLines(event.screen, kind, prices, rowLimit).also {
            cache = ShopCache(event.screen, stateId, prices.snapshotVersion, rowLimit, it)
        }
        event.drawSidePanel(lines)
    }

    private enum class ShopKind(val title: String) {
        COPPER("Coins per copper"),
        MEDALS("Coins per bronze medal"),
    }

    private fun shopLines(
        screen: AbstractContainerScreen<*>, kind: ShopKind, prices: PriceService.Snapshot, rowLimit: Int,
    ): List<Component> {
        val rows = screen.chestSlots().mapNotNull { slot ->
            if (slot.item.isEmpty) return@mapNotNull null
            val metadata = SkyBlockItemUtil.metadata(slot.item)
            val costs = GardenMenusLogic.costs(metadata.lore)
            val units = when (kind) {
                ShopKind.COPPER -> GardenMenusLogic.copper(costs)
                ShopKind.MEDALS -> GardenMenusLogic.bronzeMedals(costs)
            } ?: return@mapNotNull null
            val id = metadata.marketId ?: metadata.id ?: return@mapNotNull null
            val value = prices.unitPrice(id)?.times(slot.item.count) ?: return@mapNotNull null
            var other = 0.0
            for (cost in GardenMenusLogic.otherCosts(costs)) {
                val id = GardenSuiteLogic.bazaarId(cost.name)
                val quote = if (id == "COINS") 1.0 else prices.bazaar[id]?.buyPrice
                    ?.takeIf { it.isFinite() && it > 0 } ?: prices.lowestBinQuote(id) ?: return@mapNotNull null
                other += quote * cost.count
            }
            GardenMenusLogic.perUnit(value, other, units)?.let { ShopRow(stripFormatting(metadata.displayName), id, it) }
        }.sortedByDescending { it.value }.take(rowLimit)
        if (rows.isEmpty()) return emptyList()
        return listOf(panelLine(kind.title, HudText.AQUA)) + rows.map { row ->
            HudItems.component(row.name, row.id).copy().append(panelLine(": ${formatCoins(row.value)}", if (row.value > 0) HudText.COINS else HudText.RED))
        }
    }

    private fun contestTooltip(event: TooltipEvent) {
        if (!contestTargets.value) return
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return
        if (!GardenMenusLogic.isYourContests(screen.title.string)) return
        val brackets = GardenMenusLogic.contestBrackets(SkyBlockItemUtil.metadata(event.stack).lore) ?: return
        val speed = CropMilestones.cropSpeed(brackets.crop)
        event.lines.add(Component.empty())
        event.lines.add(panelLine("Needed at 20 bps${if (speed != null) ", time at your speed" else ""}", HudText.AQUA))
        for (bracket in Bracket.entries) {
            val amount = brackets.amounts[bracket] ?: continue
            val fortune = formatInteger(GardenMenusLogic.fortuneNeeded(amount, brackets.crop))
            val time = speed?.let { GardenMenusLogic.millisNeeded(amount, it) }?.let { ", ${FarmingStatsLogic.span(it)}" }.orEmpty()
            event.lines.add(panelLine(" ${bracket.name.lowercase().replaceFirstChar(Char::uppercase)}: $fortune ff$time", HudText.GRAY))
        }
    }

    private fun trackCloak(screen: AbstractContainerScreen<*>) {
        val stack = screen.chestSlots().getOrNull(GardenMenusLogic.CLOAK_SLOT)?.item ?: return
        cloak = GardenMenusLogic.cloakFromItemId(SkyBlockItemUtil.metadata(stack).id)
    }

    private fun warnAboutClaim(screen: AbstractContainerScreen<*>) {
        if (!enabled || !zorroReminder.value || !GardenMenusLogic.blocksContestClaim(cloak)) return
        val slot = (screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`() ?: return
        if (slot.item.isEmpty) return
        val metadata = SkyBlockItemUtil.metadata(slot.item)
        if (!GardenMenusLogic.isClaimable(metadata.displayName, metadata.lore)) return
        PopupManager.toast("No Zorro's Cape", "claiming without the cape", HudText.RED)
    }

    private const val EQUIPMENT_MARKER = "Equipment"
}
