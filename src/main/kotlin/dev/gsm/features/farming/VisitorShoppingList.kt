package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.config.Setting
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.farming.GardenSuiteLogic.VisitorItem
import dev.gsm.features.hud.SackItem
import dev.gsm.features.hud.Sacks
import dev.gsm.features.inventory.StorageProfileSelector
import dev.gsm.ui.hud.HudItems
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.chestSlots
import dev.gsm.util.formatCoins
import dev.gsm.util.formatInteger
import dev.gsm.util.stripFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.item.Items

internal class VisitorShoppingList(
    private val showPrices: Setting<Boolean>,
    private val showInventory: Setting<Boolean>,
    private val showNewVisitors: Setting<Boolean>,
    private val outsideGarden: Setting<Boolean>,
) {
    private val book = VisitorShoppingBook()
    private val profiles = StorageProfileSelector()
    private var inventory = emptyMap<String, Long>()
    private var ticks = 0

    fun observeTab(lines: List<String>) {
        profiles.tab(lines)?.let(book::observeProfile)
        if (GsmMod.skyBlock.island == SkyBlockIsland.GARDEN) book.observeTab(lines)
    }

    fun observeChat(plain: String) {
        profiles.chat(plain)?.let(book::observeProfile)
        if (GsmMod.skyBlock.island != SkyBlockIsland.GARDEN) return
        VisitorShoppingParsers.acceptedVisitor(plain)?.let(book::remove)
    }

    fun worldChanged() {
        profiles.worldChanged()
        inventory = emptyMap()
        ticks = 0
    }

    fun tick(client: Minecraft) {
        if (++ticks % SCAN_TICKS != 0) return
        val player = client.player ?: return
        if (GsmMod.skyBlock.island == SkyBlockIsland.GARDEN) {
            (client.gui.screen() as? AbstractContainerScreen<*>)?.let(::readVisitorMenu)
        }
        val carried = player.inventory.nonEquipmentItems.filterNot { it.isEmpty }.map { stack ->
            val metadata = SkyBlockItemUtil.metadata(stack)
            (metadata.id ?: GardenSuiteLogic.bazaarId(metadata.displayName)) to stack.count.toLong()
        }
        inventory = VisitorShoppingParsers.ownedItems(carried, Sacks.storedItems())
    }

    fun states(): Map<String, VisitorState> = book.states(inventory)

    fun clear() {
        book.clear()
        inventory = emptyMap()
        ticks = 0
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

    fun lines(): List<HudLine> {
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
                val owned = if (showInventory.value) inventory[need.id] ?: 0L else 0L
                val required = need.count - owned
                if (required <= 0) continue
                missing++
                val cost = if (showPrices.value) {
                    val coins = bazaar[need.id]?.buyPrice?.takeIf { it.isFinite() && it > 0 }
                        ?.times(required)?.takeIf(Double::isFinite)
                    if (coins != null) {
                        total += coins
                        priced++
                    }
                    ItemCost(coins?.let(::formatCoins))
                } else {
                    null
                }
                add(needLine(need.name, need.id, formatInteger(required), cost, owned.takeIf { it > 0 }?.let(::formatInteger)))
            }
            if (showPrices.value && priced > 0) add(totalLine(formatCoins(total), priced < missing))
            if (needs.isNotEmpty() && missing == 0) add(HudText.text("All known items in inventory", HudText.GOOD))
            if (newVisitors.isNotEmpty()) add(unopenedLine(newVisitors.joinToString()))
        }
    }

    fun previewLines(): List<HudLine> = listOf(
        needLine("Enchanted Potato", "ENCHANTED_POTATO", "320", ItemCost("96k"), null),
        needLine("Wheat", "WHEAT", "1,536", ItemCost("4.6k"), "512"),
        totalLine("100.6k", partial = false),
        unopenedLine("Jerry"),
    )

    private data class ItemCost(val coins: String?)

    private fun needLine(name: String, id: String, required: String, cost: ItemCost?, owned: String?): HudLine = HudLine(buildList {
        add(HudSpan(name, HudItems.color(id)))
        add(HudSpan(" x$required", HudText.VALUE))
        cost?.let {
            add(HudSpan(", ", HudText.LABEL))
            add(if (it.coins != null) HudSpan(it.coins, HudText.COINS) else HudSpan("-", HudText.MUTED))
        }
        owned?.let { add(HudSpan(" (have $it)", HudText.MUTED)) }
    }, HudItems.icon(id))

    private fun totalLine(coins: String, partial: Boolean): HudLine =
        HudText.line("Total", coins + if (partial) "+" else "", HudText.COINS)

    private fun unopenedLine(visitors: String): HudLine = HudText.line("Unopened", visitors, HudText.WARN)

    private companion object {
        const val SCAN_TICKS = 10
    }
}

internal object VisitorShoppingParsers {
    private val visitorHeader = Regex("""Visitors:\s*\((\d+)\)""", RegexOption.IGNORE_CASE)
    private val trailingMarks = Regex("""[^\p{L}\p{N}.')]+$""")
    private val newTag = Regex("""\s+NEW!$""")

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

    fun visitorName(raw: String): String = stripFormatting(raw).trim().replace(newTag, "").replace(trailingMarks, "").trim()

    fun ownedItems(carried: List<Pair<String, Long>>, sacks: Map<String, SackItem>): Map<String, Long> = buildMap {
        for ((id, count) in carried) put(id, (get(id) ?: 0L) + count)
        for ((name, item) in sacks) {
            val id = item.id ?: GardenSuiteLogic.bazaarId(name)
            put(id, (get(id) ?: 0L) + item.amount)
        }
    }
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

    fun states(owned: Map<String, Long>): Map<String, VisitorState> = visitors.mapValues { (_, visitor) ->
        val items = visitor.items
        when {
            items == null -> VisitorState.NEW
            items.all { (owned[it.id] ?: 0L) >= it.count } -> VisitorState.READY
            else -> VisitorState.WAITING
        }
    }

    fun clear() {
        visitors.clear()
        profile = null
    }

    private fun key(name: String) = VisitorShoppingParsers.visitorName(name).lowercase()
}
