package dev.gsm.features.farming

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ChatReceiveCheck
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.GsmEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudManager
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen

@GsmFeature
internal object Visitors : Feature(
    "visitors", "Visitors", "visitor offer profit, shopping list, stats and alerts", Category.FARMING, defaultEnabled = true,
) {
    private val showOfferProfit = group("Offer Profit") { toggle("show_offer_profit", "Offer Profit Panel", true) }
    private val maxCoinsPerCopper = group("Offer Profit") {
        slider(
            "max_coins_per_copper", "Max Coins per Copper",
            GardenSuiteLogic.DEFAULT_MAX_COINS_PER_COPPER, 1_000.0..25_000.0,
        ) { showOfferProfit.value }
    }
    private val copperValueCoins = group("Offer Profit") {
        slider(
            "copper_value_coins", "Coins per Copper",
            GardenSuiteLogic.DEFAULT_COPPER_VALUE, 1_000.0..15_000.0,
        ) { showOfferProfit.value }
    }
    private val rareRewardWarning = group("Offer Profit") {
        toggle("rare_reward_warning", "Rare Reward Warning", true) { showOfferProfit.value }
    }
    private val highlight = group("Highlight") {
        toggle("highlight", "Highlight Visitors", true).describedAs("yellow new, red missing items, green ready")
    }
    private val showShoppingList = group("Shopping List") { toggle("show_shopping_list", "Shopping List HUD") }
    private val shoppingHud = group("Shopping List") {
        hud("shopping_list", "Visitor Shopping List", HudBounds(x = 8f, y = -8f, anchor = HudAnchor.BOTTOM_LEFT), listOf(
            "Enchanted Potato: x320, 96k", "Wheat: x1,536, 4.6k (have 512)", "Total: 100.6k", "Unopened: Jerry",
        ), toggle = showShoppingList)
    }
    private val showPrices = group("Shopping List") { toggle("show_prices", "Show Bazaar Cost", true) { showShoppingList.value } }
    private val showInventory = group("Shopping List") {
        toggle("show_inventory", "Subtract Inventory", true) { showShoppingList.value }
    }
    private val showNewVisitors = group("Shopping List") {
        toggle("show_new_visitors", "Show Unopened Visitors", true) { showShoppingList.value }
    }
    private val outsideGarden = group("Shopping List") {
        toggle("outside_garden", "Show Outside the Garden") { showShoppingList.value }
    }
    private val showStats = group("Stats") { toggle("show_stats", "Visitor Stats HUD") }
    private val statsHud = group("Stats") {
        hud("visitor_stats", "Visitor Stats", HudBounds(x = -8f, y = -8f, anchor = HudAnchor.BOTTOM_RIGHT), listOf(
            "Accepted: 120, denied: 4", "Copper: 12,345", "Farming XP: 1.2M", "Rarity: 60 uncommon, 40 rare, 12 legendary",
            "Overgrown Grass: 3", "Charmed here: Jerry",
        ), toggle = showStats)
    }
    private val dropLines = group("Stats") { slider("drop_lines", "Drops Shown", 6.0, 0.0..20.0) { showStats.value } }

    init {
        group("Stats") {
            action("reset_stats", "Reset Visitor Stats", { showStats.value }) {
                GardenProfileStore.update { it.copy(visitors = VisitorStats()) }
            }
        }
    }

    private val rarityAlert = group("Alerts") {
        multiSelect("alert_rarities", "Arrival Alerts", VisitorRarity.entries.map { it.label })
    }
    private val charmedAlert = group("Alerts") { toggle("charmed_alert", "Charmed Visitor Alert") }
    private val compactChat = group("Chat") { toggle("compact_chat", "Compact Reward Chat") }
    private val hideDialogue = group("Chat") { toggle("hide_dialogue", "Hide Visitor Chat") }

    private val garden = setOf(SkyBlockIsland.GARDEN)
    private val offerPanel = VisitorOfferPanel(maxCoinsPerCopper, copperValueCoins, rareRewardWarning)
    private val shoppingList = VisitorShoppingList(showPrices, showInventory, showNewVisitors, outsideGarden)
    private val tracker = VisitorTracker(showStats, dropLines, rarityAlert, charmedAlert, compactChat, hideDialogue)
    private val highlighter = VisitorHighlighter()

    init {
        inGarden<ChatReceiveCheck> { check ->
            if (!check.message.actionbar && tracker.hidesChat(check.message.plain)) check.hide()
        }
        inGarden<ChatMessageEvent> { event ->
            if (event.actionbar) return@inGarden
            tracker.observeChat(event.plain)
            GardenProfileStore.observeChat(event.plain)
        }
        inGarden<TabListUpdateEvent> { event ->
            GardenProfileStore.observeTab(event.lines)
            tracker.observeTab(event.lines)
        }
        inGarden<ClientTickEvent> { event ->
            tracker.tick(event.client)
            if (showOfferProfit.value) offerPanel.update(event.client.gui.screen() as? AbstractContainerScreen<*>) else offerPanel.clear()
            if (highlight.value) highlighter.tick(event.client, shoppingList::states) else highlighter.clear()
        }
        inGarden<ContainerRenderEvent> { event -> if (showOfferProfit.value) offerPanel.render(event) }
        inGarden<TooltipEvent> { event -> if (showOfferProfit.value) offerPanel.addTooltip(event) }
        inGarden<WorldRenderEvent> { event -> if (highlight.value) highlighter.render(event) }
        listen<TabListUpdateEvent>(GsmMod.events) { event -> if (tracksVisitors()) shoppingList.observeTab(event.lines) }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (tracksVisitors() && !event.actionbar) shoppingList.observeChat(event.plain)
        }
        listen<ClientTickEvent>(GsmMod.events) { event ->
            if (tracksVisitors()) shoppingList.tick(event.client) else shoppingList.clear()
        }
        GsmMod.events.subscribe<WorldChangeEvent> {
            tracker.worldChanged()
            GardenProfileStore.worldChanged()
            offerPanel.clear()
            shoppingList.worldChanged()
            highlighter.clear()
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen !is AbstractContainerScreen<*>) return@register
            ScreenMouseEvents.allowMouseClick(screen).register { _, click ->
                if (click.button() == InputConstants.MOUSE_BUTTON_LEFT && enabled && GsmMod.skyBlock.island == SkyBlockIsland.GARDEN) {
                    if (showOfferProfit.value && offerPanel.handleClick(screen, click.x(), click.y())) return@register false
                    tracker.countRefusal(screen)
                }
                true
            }
        }
        HudManager.registerLineHud(
            this, statsHud, islands = garden, preview = { tracker.previewStatsLines() }, lines = { tracker.statsLines() },
        )
        HudManager.registerLineHud(this, shoppingHud, preview = { shoppingList.previewLines() }) {
            if (showShoppingList.value) shoppingList.lines() else emptyList()
        }
    }

    override fun onEnable() {
        if (!GsmMod.skyBlock.inSkyBlock) return
        val lines = GsmMod.skyBlock.tabLines
        if (GsmMod.skyBlock.island == SkyBlockIsland.GARDEN) {
            GardenProfileStore.observeTab(lines)
            tracker.observeTab(lines)
        }
        if (tracksVisitors()) shoppingList.observeTab(lines)
    }

    override fun onDisable() = clear()

    private fun tracksVisitors(): Boolean = showShoppingList.value || highlight.value

    private inline fun <reified T : GsmEvent> inGarden(noinline handler: (T) -> Unit): AutoCloseable =
        GsmMod.events.subscribe(islandScope = garden, enabledCheck = { enabled }, handler = handler)

    private fun clear() {
        tracker.clear()
        offerPanel.clear()
        shoppingList.clear()
        highlighter.forget()
    }
}
