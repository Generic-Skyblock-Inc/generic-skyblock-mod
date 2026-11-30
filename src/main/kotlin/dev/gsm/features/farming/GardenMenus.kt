package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.farming.GardenMenusLogic.Bracket
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.chestSlots
import dev.gsm.util.formatCoins
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import java.text.NumberFormat
import java.util.Locale

internal object GardenMenus : Feature(
    "garden_menus", "Garden Menus", "copper and medal value, contest targets and zorro cape protection",
    Category.FARMING,
) {
    private val skyMartPrices = toggle("skymart_prices", "SkyMart coins per copper", true)
    private val anitaPrices = toggle("anita_prices", "Anita coins per medal", true)
    private val contestTargets = toggle("contest_targets", "Contest fortune and time needed", true)
        .describedAs("on past contests in your contests")
    private val zorroProtection = toggle("zorro_protection", "Zorro cape protection", true)
        .describedAs("blocks contest claims without zorros cape, shift click to claim anyway")
    private val rowsShown = slider("rows_shown", "Shop rows shown", 10.0, 3.0..30.0)

    private data class ShopRow(val name: String, val value: Double)
    private data class ShopCache(val stateId: Int, val priceVersion: Long, val title: String, val lines: List<Component>)

    private val numbers = NumberFormat.getIntegerInstance(Locale.US)
    private var cache: ShopCache? = null
    private var cloak: String? = null

    init {
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::render)
        listen<TooltipEvent>(GsmMod.events, handler = ::contestTooltip)
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            val item = GardenMenusLogic.equippedItem(event.plain) ?: return@listen
            if (GardenMenusLogic.isCloakName(item)) cloak = if (item == "Zorro's Cape") GardenMenusLogic.ZORROS_CAPE else item
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { cloak = null }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen !is AbstractContainerScreen<*> || !GardenMenusLogic.isYourContests(screen.title.string)) return@register
            ScreenMouseEvents.allowMouseClick(screen).register { _, click -> !blocksClaim(screen, click.hasShiftDown()) }
        }
    }

    override fun onDisable() {
        cache = null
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
        val cached = cache?.takeIf { it.stateId == stateId && it.priceVersion == prices.snapshotVersion && it.title == title }
        val lines = cached?.lines ?: shopLines(event.screen, kind).also {
            cache = ShopCache(stateId, prices.snapshotVersion, title, it)
        }
        event.drawSidePanel(lines)
    }

    private enum class ShopKind(val title: String) {
        COPPER("Coins per copper"),
        MEDALS("Coins per bronze medal"),
    }

    private fun shopLines(screen: AbstractContainerScreen<*>, kind: ShopKind): List<Component> {
        val prices = GsmMod.prices.currentSnapshot()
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
            val other = GardenMenusLogic.otherCosts(costs).sumOf { cost ->
                prices.unitPrice(GardenSuiteLogic.bazaarId(cost.name))?.times(cost.count) ?: 0.0
            }
            GardenMenusLogic.perUnit(value, other, units)?.let { ShopRow(metadata.displayName, it) }
        }.sortedByDescending { it.value }.take(rowsShown.value.toInt())
        if (rows.isEmpty()) return emptyList()
        return listOf(panelLine(kind.title, HudText.AQUA)) + rows.map { row ->
            panelLine("${row.name}: ${formatCoins(row.value)}", if (row.value > 0) HudText.WHITE else HudText.RED)
        }
    }

    private fun contestTooltip(event: TooltipEvent) {
        if (!contestTargets.value) return
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return
        if (!GardenMenusLogic.isYourContests(screen.title.string)) return
        val brackets = GardenMenusLogic.contestBrackets(SkyBlockItemUtil.metadata(event.stack).lore) ?: return
        val speed = FarmingStats.cropSpeed(brackets.crop)
        event.lines.add(Component.empty())
        event.lines.add(panelLine("Needed at 20 bps${if (speed != null) " · time at your speed" else ""}", HudText.AQUA))
        for (bracket in Bracket.entries) {
            val amount = brackets.amounts[bracket] ?: continue
            val fortune = numbers.format(GardenMenusLogic.fortuneNeeded(amount, brackets.crop))
            val time = speed?.let { GardenMenusLogic.millisNeeded(amount, it) }?.let { " · ${FarmingStatsLogic.span(it)}" }.orEmpty()
            event.lines.add(panelLine(" ${bracket.name.lowercase()}: $fortune ff$time", HudText.GRAY))
        }
    }

    private fun trackCloak(screen: AbstractContainerScreen<*>) {
        val stack = screen.chestSlots().getOrNull(GardenMenusLogic.CLOAK_SLOT)?.item ?: return
        cloak = SkyBlockItemUtil.metadata(stack).id
    }

    private fun blocksClaim(screen: AbstractContainerScreen<*>, shift: Boolean): Boolean {
        if (!enabled || !zorroProtection.value || shift || cloak == GardenMenusLogic.ZORROS_CAPE) return false
        val slot = (screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`() ?: return false
        if (slot.item.isEmpty) return false
        val metadata = SkyBlockItemUtil.metadata(slot.item)
        if (!GardenMenusLogic.isClaimable(metadata.displayName, metadata.lore)) return false
        PopupManager.toast("No Zorro's Cape", "equip it to claim, shift click to claim anyway", HudText.RED)
        return true
    }

    private const val EQUIPMENT_MARKER = "Equipment"
}
