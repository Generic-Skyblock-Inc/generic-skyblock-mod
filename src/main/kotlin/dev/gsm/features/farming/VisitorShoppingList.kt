package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.farming.GardenSuiteLogic.VisitorItem
import dev.gsm.features.overlay.StorageProfileSelector
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.chestSlots
import dev.gsm.util.formatCoins
import dev.gsm.util.stripFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.item.Items
import java.text.NumberFormat
import java.util.Locale

@GsmFeature
internal object VisitorShoppingList : Feature(
    "visitor_shopping_list", "Visitor Shopping List", "visitor items you still need", Category.FARMING,
) {
    private val showPrices = toggle("show_prices", "Show Bazaar Cost", true)
    private val showInventory = toggle("show_inventory", "Subtract Inventory", true)
    private val showNewVisitors = toggle("show_new_visitors", "Show Unopened Visitors", true)
    private val outsideGarden = toggle("outside_garden", "Show Outside the Garden")
    private val display = hud("shopping_list", "Visitor Shopping List", HudBounds(x = 8f, y = -8f, anchor = HudAnchor.BOTTOM_LEFT), listOf(
        "Enchanted Potato: x320, 96k", "Wheat: x1,536, 4.6k (have 512)", "total: 100.6k", "unopened: Jerry",
    ))
    private val book = VisitorShoppingBook()
    private val profiles = StorageProfileSelector()
    private val numbers = NumberFormat.getIntegerInstance(Locale.US)
    private var inventory = emptyMap<String, Long>()
    private var ticks = 0

    init {
        listen<TabListUpdateEvent>(GsmMod.events) {
            profiles.tab(it.lines)?.let(book::observeProfile)
            if (GsmMod.skyBlock.island == SkyBlockIsland.GARDEN) book.observeTab(it.lines)
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            profiles.chat(event.plain)?.let(book::observeProfile)
            if (GsmMod.skyBlock.island != SkyBlockIsland.GARDEN) return@listen
            VisitorShoppingParsers.acceptedVisitor(event.plain)?.let(book::remove)
        }
        GsmMod.events.subscribe<WorldChangeEvent> {
            profiles.worldChanged()
            inventory = emptyMap()
            ticks = 0
        }
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerTextHud(this, display, ::lines)
    }

    override fun onDisable() = clear()

    private fun tick(client: Minecraft) {
        if (++ticks % SCAN_TICKS != 0) return
        val player = client.player ?: return
        if (GsmMod.skyBlock.island == SkyBlockIsland.GARDEN) {
            (client.gui.screen() as? AbstractContainerScreen<*>)?.let(::readVisitorMenu)
        }
        inventory = if (showInventory.value) buildMap {
            for (stack in player.inventory.nonEquipmentItems) {
                if (stack.isEmpty) continue
                val metadata = SkyBlockItemUtil.metadata(stack)
                val id = metadata.id ?: GardenSuiteLogic.bazaarId(metadata.displayName)
                put(id, (get(id) ?: 0L) + stack.count)
            }
        } else emptyMap()
    }

    private fun readVisitorMenu(screen: AbstractContainerScreen<*>) {
        val slots = screen.chestSlots()
        val head = slots.getOrNull(GardenSuiteLogic.VISITOR_HEAD_SLOT)?.item ?: return
        val accept = slots.getOrNull(GardenSuiteLogic.ACCEPT_OFFER_SLOT)?.takeIf { it.isActive }?.item ?: return
        if (!head.`is`(Items.PLAYER_HEAD) || accept.isEmpty) return
        val headData = SkyBlockItemUtil.metadata(head)
        val acceptData = SkyBlockItemUtil.metadata(accept)
        if (!GardenSuiteLogic.visitorGui(headData.lore, acceptData.displayName)) return
        val offer = GardenSuiteLogic.visitorOffer(acceptData.lore) ?: return
        book.offer(headData.displayName, offer.items)
    }

    private fun lines(): List<String> {
        if (!outsideGarden.value && GsmMod.skyBlock.island != SkyBlockIsland.GARDEN) return emptyList()
        if (!GsmMod.skyBlock.inSkyBlock) return emptyList()
        val bazaar = GsmMod.prices.currentSnapshot().bazaar
        val needs = book.needs()
        val newVisitors = if (showNewVisitors.value) book.unopenedVisitors() else emptyList()
        if (needs.isEmpty() && newVisitors.isEmpty()) return emptyList()
        return buildList {
            var total = 0.0
            var priced = 0
            var missing = 0
            for (need in needs) {
                val owned = inventory[need.id] ?: 0L
                val required = need.count - owned
                if (required <= 0) continue
                missing++
                val line = StringBuilder("${need.name}: x${numbers.format(required)}")
                if (showPrices.value) {
                    val cost = bazaar[need.id]?.buyPrice?.takeIf { it.isFinite() && it > 0 }
                        ?.times(required)?.takeIf(Double::isFinite)
                    if (cost != null) {
                        total += cost
                        priced++
                    }
                    line.append(", ").append(cost?.let(::formatCoins) ?: "-")
                }
                if (owned > 0) line.append(" (have ${numbers.format(owned)})")
                add(line.toString())
            }
            if (showPrices.value && priced > 0) add("total: ${formatCoins(total)}${if (priced < missing) "+" else ""}")
            if (needs.isNotEmpty() && missing == 0) add("all known items in inventory")
            if (newVisitors.isNotEmpty()) add("unopened: ${newVisitors.joinToString()}")
        }
    }

    private fun clear() {
        book.clear()
        inventory = emptyMap()
        ticks = 0
    }

    private const val SCAN_TICKS = 10
}

internal object VisitorShoppingParsers {
    private val visitorHeader = Regex("""Visitors:\s*\((\d+)\)""", RegexOption.IGNORE_CASE)
    private val trailingMarks = Regex("""[^\p{L}\p{N}.')]+$""")

    fun tabVisitors(raw: List<String>): List<String>? {
        val lines = raw.map { stripFormatting(it) }
        val heading = lines.indexOfFirst { visitorHeader.matches(it.trim()) }
        if (heading < 0) return null
        val count = visitorHeader.matchEntire(lines[heading].trim())?.groupValues?.get(1)?.toIntOrNull() ?: return null
        return lines.drop(heading + 1).take(count)
            .takeWhile { it.isNotBlank() && ':' !in it }
            .map(::visitorName)
            .filter(String::isNotEmpty)
    }

    fun acceptedVisitor(raw: String): String? =
        GardenVisitorsLogic.accepted(raw)?.name

    fun visitorName(raw: String): String = stripFormatting(raw).trim().replace(trailingMarks, "").trim()
}

internal class VisitorShoppingBook {
    data class Need(val name: String, val id: String, val count: Long)

    private class Visitor(val name: String, var items: List<VisitorItem>?)

    private val visitors = linkedMapOf<String, Visitor>()
    private var profile: String? = null

    fun observeProfile(name: String) {
        if (profile != null && profile != name) visitors.clear()
        profile = name
    }

    fun observeTab(lines: List<String>) {
        val present = VisitorShoppingParsers.tabVisitors(lines) ?: return
        val keys = present.map(::key).toSet()
        visitors.keys.retainAll(keys)
        for (name in present) visitors.getOrPut(key(name)) { Visitor(name, null) }
    }

    fun offer(visitor: String, items: List<VisitorItem>) {
        val name = VisitorShoppingParsers.visitorName(visitor).takeIf(String::isNotEmpty) ?: return
        visitors.getOrPut(key(name)) { Visitor(name, null) }.items = items
    }

    fun remove(visitor: String) {
        visitors.remove(key(visitor))
    }

    fun needs(): List<Need> {
        val totals = linkedMapOf<String, Need>()
        for (visitor in visitors.values) {
            for (item in visitor.items.orEmpty()) {
                val previous = totals[item.id]
                totals[item.id] = Need(previous?.name ?: item.name, item.id, (previous?.count ?: 0L) + item.count)
            }
        }
        return totals.values.toList()
    }

    fun unopenedVisitors(): List<String> = visitors.values.filter { it.items == null }.map(Visitor::name)

    fun clear() {
        visitors.clear()
        profile = null
    }

    private fun key(name: String) = VisitorShoppingParsers.visitorName(name).lowercase()
}
