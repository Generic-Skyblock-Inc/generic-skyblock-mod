package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.economy.FancyAuctionHouseLogic
import dev.gsm.util.ClientFeedback
import dev.gsm.util.highlightSlot
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import net.minecraft.ChatFormatting
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component

@GsmFeature
internal object DupeTracker : Feature(
    "dupe_tracker", "Dupe Tracker", "warns when the same item uuid shows up twice", Category.ECONOMY,
) {
    private val alert = toggle("alert", "Actionbar Alert", true)
    private val sellers = DupeTrackerLogic.ListingSellers(SELLER_WINDOW_MS)
    private val alerted = HashSet<String>()
    private var screen: AbstractContainerScreen<*>? = null
    private var flagged = emptyMap<String, DupeTrackerLogic.Reason>()
    private var flaggedSlots = emptySet<Int>()
    private var ticks = 0

    init {
        listen<ClientTickEvent>(GsmMod.events) { event ->
            if (++ticks % SCAN_TICKS != 0) return@listen
            val current = event.client.gui.screen() as? AbstractContainerScreen<*>
            if (current == null || !GsmMod.skyBlock.inSkyBlock) clearScreen() else scan(current)
        }
        listen<ContainerRenderEvent.BeforeSlots>(GsmMod.events) { event ->
            if (event.screen !== screen || flaggedSlots.isEmpty()) return@listen
            for (index in flaggedSlots) event.screen.menu.slots.getOrNull(index)?.let { event.highlightSlot(it, DUPE_COLOR, fillAlpha = 0x60) }
        }
        listen<TooltipEvent>(GsmMod.events) { event ->
            if (flagged.isEmpty()) return@listen
            val reason = flagged[SkyBlockItemUtil.metadata(event.stack).uuid] ?: return@listen
            event.lines.add(Component.literal(DupeTrackerLogic.describe(reason)).withStyle(ChatFormatting.RED))
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { reset() }
    }

    override fun onDisable() = reset()

    private fun reset() {
        clearScreen()
        sellers.clear()
        alerted.clear()
    }

    private fun clearScreen() {
        screen = null
        flagged = emptyMap()
        flaggedSlots = emptySet()
    }

    private fun scan(current: AbstractContainerScreen<*>) {
        val entries = current.menu.slots.mapNotNull { slot ->
            if (!slot.hasItem()) return@mapNotNull null
            val metadata = SkyBlockItemUtil.metadata(slot.item)
            val uuid = metadata.uuid?.takeIf(ItemProtectionStore::validUuid) ?: return@mapNotNull null
            DupeTrackerLogic.Entry(slot.index, uuid, stripFormatting(metadata.displayName).trim(),
                FancyAuctionHouseLogic.listing(metadata.lore)?.seller)
        }
        val found = DupeTrackerLogic.find(entries, sellers, nowMs())
        screen = current
        flagged = found
        flaggedSlots = entries.filter { it.uuid in found }.mapTo(HashSet()) { it.slot }
        if (!alert.value) return
        for (entry in entries) {
            if (entry.uuid in found && alerted.add(entry.uuid)) ClientFeedback.sendActionbar("possible duped item: ${entry.name}")
        }
    }

    private const val SCAN_TICKS = 10
    private const val SELLER_WINDOW_MS = 5 * 60_000L
    private const val DUPE_COLOR = 0xFFFF3030.toInt()
}

internal object DupeTrackerLogic {
    data class Entry(val slot: Int, val uuid: String, val name: String, val seller: String?)

    sealed interface Reason {
        data object SeenTwice : Reason
        data class OtherSeller(val seller: String) : Reason
    }

    class ListingSellers(private val windowMs: Long) {
        private class Sighting(val seller: String, val seenAt: Long)

        private val sightings = HashMap<String, MutableMap<String, Sighting>>()

        fun prune(now: Long) {
            sightings.values.forEach { sellers -> sellers.values.removeIf { now - it.seenAt > windowMs } }
            sightings.values.removeIf { it.isEmpty() }
        }

        fun otherSeller(uuid: String, seller: String, now: Long): String? {
            val key = seller.lowercase()
            val sellers = sightings.getOrPut(uuid) { HashMap() }
            sellers[key] = Sighting(seller, now)
            return sellers.entries.firstOrNull { it.key != key }?.value?.seller
        }

        fun clear() = sightings.clear()
    }

    fun find(entries: List<Entry>, sellers: ListingSellers, now: Long): Map<String, Reason> {
        sellers.prune(now)
        val found = LinkedHashMap<String, Reason>()
        entries.groupBy { it.uuid }.filterValues { it.size > 1 }.keys.forEach { found[it] = Reason.SeenTwice }
        for (entry in entries) {
            val seller = entry.seller ?: continue
            val other = sellers.otherSeller(entry.uuid, seller, now) ?: continue
            found.putIfAbsent(entry.uuid, Reason.OtherSeller(other))
        }
        return found
    }

    fun describe(reason: Reason): String = when (reason) {
        Reason.SeenTwice -> "possible dupe: same uuid shown twice"
        is Reason.OtherSeller -> "possible dupe: also listed by ${reason.seller}"
    }
}
