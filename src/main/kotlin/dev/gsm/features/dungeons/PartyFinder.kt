package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ColorUtil
import dev.gsm.util.chestSlots
import dev.gsm.util.drawFittedSlotBadge
import dev.gsm.util.highlightSlot
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import net.minecraft.world.inventory.Slot
import java.util.Locale
import kotlin.math.ceil

internal object PartyFinder : Feature(
    "party_finder", "Party Finder Overlay", "shows reqs and missing classes on listings", Category.DUNGEONS,
    defaultEnabled = true,
) {
    private val highlightJoinable = toggle("highlight_joinable", "Highlight joinable parties", true)
    private val highlightMissingClasses = toggle("highlight_missing_classes", "Highlight parties missing your class", true)
    private val showSlotBadges = toggle("show_slot_badges", "Slot badges", true)
    private val minCataFilter = slider("min_cata_filter", "Minimum Catacombs requirement", 0.0, 0.0..50.0)
    private val excludeKeywords = text("exclude_keywords", "Excluded note keywords", "carry")
        .describedAs("comma-separated words or phrases")
    private val joinPopup = toggle("join_popup", "Join popup", true)
    private val minJoinClassLevel = slider("min_join_class_level", "Warn below class level", 0.0, 0.0..50.0)

    private var selectedClass: DungeonClass? = null
    private var currentScreen: AbstractContainerScreen<*>? = null
    private var menuKind: MenuKind? = null
    private var menuSlots: List<Slot> = emptyList()
    private val listings = PartyFinderListings()

    init {
        listen<ClientTickEvent>(GsmMod.events) { event ->
            val screen = event.client.gui.screen() as? AbstractContainerScreen<*>
            val kind = menuFor(screen)
            if (kind != null) updateListings(kind)
        }
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::render)
        listen<TooltipEvent>(GsmMod.events, handler = ::tooltip)
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        GsmMod.events.subscribe<WorldChangeEvent> { menuFor(null) }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            selectedClass = null
            menuFor(null)
        }
    }

    override fun onDisable() {
        menuFor(null)
    }

    private fun menuFor(screen: AbstractContainerScreen<*>?): MenuKind? {
        if (screen !== currentScreen) {
            currentScreen = screen
            listings.clear()
            val title = screen?.title?.string
            menuKind = when {
                title == null -> null
                PartyFinderParser.isPartyFinder(title) -> MenuKind.LISTINGS
                title.equals("Catacombs Gate", ignoreCase = true) -> MenuKind.GATE
                else -> null
            }
            menuSlots = if (menuKind == null) emptyList() else checkNotNull(screen).chestSlots()
        }
        return menuKind
    }

    private fun updateListings(kind: MenuKind) {
        listings.configure(minCataFilter.value, excludeKeywords.value)
        var selected: DungeonClass? = null
        for (index in menuSlots.indices) {
            val slot = menuSlots[index]
            if (!slot.isActive) continue
            val entry = listings.forSlot(slot)
            if (selected == null) selected = entry.selectedClass
            if (kind == MenuKind.GATE && selected != null) break
        }
        if (selected != null) selectedClass = selected
    }

    private fun render(event: ContainerRenderEvent) {
        val kind = menuFor(event.screen) ?: return
        updateListings(kind)
        if (kind != MenuKind.LISTINGS) return

        for (index in menuSlots.indices) {
            val slot = menuSlots[index]
            if (!slot.isActive) continue
            val listing = listings.forSlot(slot).listing ?: continue
            val party = listing.party
            val highlight = when {
                !party.joinable || (highlightMissingClasses.value && party.isMissing(selectedClass)) -> RED
                highlightJoinable.value && listings.matchesFilter(listing) -> GREEN
                else -> null
            }
            if (highlight != null) event.highlightSlot(slot, highlight)
            if (showSlotBadges.value) event.drawBadges(slot, listing)
        }
    }

    private fun ContainerRenderEvent.drawBadges(slot: Slot, listing: PartyFinderListing) {
        val x = slotScreenX(screen, slot)
        val y = slotScreenY(screen, slot)
        drawFittedSlotBadge(graphics, x, y, listing.topBadge, -1, scale = 0.65f)
        drawFittedSlotBadge(graphics, x, y + 8, listing.missingBadge, -1, scale = 0.65f)
    }

    private fun tooltip(event: TooltipEvent) {
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return
        if (menuFor(screen) != MenuKind.LISTINGS) return
        val slot = menuSlots.firstOrNull { it.isActive && it.item === event.stack } ?: return
        val listing = listings.forSlot(slot).listing ?: return
        listings.configure(minCataFilter.value, excludeKeywords.value)
        event.lines.add(listing.tooltip(listings.matchesFilter(listing)))
    }

    private enum class MenuKind { GATE, LISTINGS }

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar || !joinPopup.value) return
        val joined = PartyFinderParser.parseJoin(event.plain) ?: return
        val minimum = minJoinClassLevel.value
        val role = "${joined.className} ${joined.level}"
        val belowMinimum = joined.level < minimum
        val subtitle = if (belowMinimum) "$role · below ${ceil(minimum).toInt()}" else role
        PopupManager.toast("${joined.player} joined", subtitle, ColorUtil.withAlpha(if (belowMinimum) RED else GREEN, 0xFF))
    }

    private const val RED = 0xF27979
    private const val GREEN = 0x79DC9E
}

internal class PartyFinderListings {
    data class Entry(val selectedClass: DungeonClass?, val listing: PartyFinderListing?)

    private val slots = DungeonSlotAnalysis { item ->
        val lore = SkyBlockItemUtil.metadata(item).lore
        Entry(PartyFinderParser.parseSelectedClass(lore), PartyFinderParser.parse(lore)?.let(::PartyFinderListing))
    }
    private var filter = PartyFinderFilter(0.0, "")

    fun configure(minimum: Double, excludeKeywords: String) {
        if (filter.minimum != minimum || filter.rawKeywords != excludeKeywords) {
            filter = PartyFinderFilter(minimum, excludeKeywords)
        }
    }

    fun forSlot(slot: Slot): Entry = slots.forSlot(slot)

    fun matchesFilter(listing: PartyFinderListing): Boolean = listing.matchesFilter(filter)

    fun clear() = slots.clear()
}

internal class PartyFinderFilter(val minimum: Double, val rawKeywords: String) {
    val keywords = PartyFinderParser.excludedKeywords(rawKeywords)
}

internal class PartyFinderListing(val party: PartyFinderParser.Party) {
    val topBadge = if (party.requiredCatacombsLevel > 0) "C${party.requiredCatacombsLevel}"
        else "${party.members.size}/${PartyFinderParser.PARTY_CAPACITY}"
    val missingBadge = party.missingClasses.joinToString("") { it.name.take(1) }

    private var lastFilter: PartyFinderFilter? = null
    private var lastMatch = false
    private val tooltipPrefix by lazy {
        val average = party.averageClassLevel?.let { String.format(Locale.ROOT, "%.1f", it) } ?: "–"
        val missing = party.missingClasses.joinToString(", ") { it.name.lowercase().replaceFirstChar(Char::uppercaseChar) }
        Component.literal("Avg class $average · Missing ${missing.ifEmpty { "none" }} · ").withStyle(ChatFormatting.GRAY)
    }

    fun matchesFilter(filter: PartyFinderFilter): Boolean {
        if (filter !== lastFilter) {
            lastMatch = party.matchesFilter(filter.minimum, filter.keywords)
            lastFilter = filter
        }
        return lastMatch
    }

    fun tooltip(filterMatch: Boolean): Component = tooltipPrefix.copy()
        .append(Component.literal(if (filterMatch) "Matches filter" else "Outside filter")
            .withStyle(if (filterMatch) ChatFormatting.GREEN else ChatFormatting.RED))
}
