package dev.gsm.features.dungeons

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerClickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.net.ApiResult
import dev.gsm.core.net.GsmApi
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.dungeons.run.JoinerRequirements
import dev.gsm.features.dungeons.run.PartyJoinStats
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.ui.popup.PopupManager
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.UiTheme
import dev.gsm.ui.skija.roundedFill
import dev.gsm.ui.skija.roundedOutline
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.chestSlots
import dev.gsm.util.dimSlot
import dev.gsm.util.drawFittedSlotBadge
import dev.gsm.util.highlightSlot
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import dev.gsm.util.stripFormatting
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent
import net.minecraft.world.inventory.Slot
import java.util.Locale
import kotlin.math.ceil

@GsmFeature
internal object PartyFinder : Feature(
    "party_finder", "Party Finder", "party requirements and missing classes", Category.DUNGEONS,
    defaultEnabled = true,
) {
    private val highlightJoinable = group("Party List") { toggle("highlight_joinable", "Mark Joinable Parties", true) }
    private val highlightMissingClasses = group("Party List") { toggle("highlight_missing_classes", "Mark Parties Missing Your Class", true) }
    private val showSlotBadges = group("Party List") { toggle("show_slot_badges", "Slot Badges", true) }
    private val minCataFilter = group("Party List") { slider("min_cata_filter", "Minimum Cata Requirement", 0.0, 0.0..50.0) }
    private val excludeKeywords = group("Party List") {
        text("exclude_keywords", "Exclude Notes With", "carry").describedAs("separate words or phrases with commas")
    }
    private val joinPopup = group("Join Warnings") { toggle("join_popup", "Join Popup", true) }
    private val minJoinClassLevel = group("Join Warnings") {
        slider("min_join_class_level", "Warn Below Class Level", 0.0, 0.0..50.0, visibleWhen = { joinPopup.value })
    }
    private val joinStats = group("Join Warnings") { toggle("join_stats", "Print Joiner Stats", true) }
    private val minJoinerCata = group("Join Warnings") {
        slider("min_joiner_cata", "Warn Below Cata", 0.0, 0.0..50.0, visibleWhen = { joinStats.value })
    }
    private val minJoinerSecrets = group("Join Warnings") {
        slider("min_joiner_secrets_k", "Warn Below Secrets (k)", 0.0, 0.0..200.0, visibleWhen = { joinStats.value })
    }
    private val leavePartyButton = group("Quick Actions") {
        toggle("leave_party_button", "Leave Party Button", true)
            .describedAs("shows a leave party button beside the party finder menu")
    }
    private val easyLeave = group("Quick Actions") {
        toggle("easy_leave", "Easy Leave on Click")
            .describedAs("click or ctrl click a party while in one to leave first, then click again to join")
    }

    private data class ButtonRect(val x: Int, val y: Int, val width: Int, val height: Int) {
        fun contains(px: Double, py: Double): Boolean = px >= x && px < x + width && py >= y && py < y + height
    }

    private var selectedClass: DungeonClass? = null
    private var currentFloor: DungeonFloor? = null
    private var currentScreen: AbstractContainerScreen<*>? = null
    private var menuKind: MenuKind? = null
    private var menuSlots: List<Slot> = emptyList()
    private var leaveButtonRect: ButtonRect? = null
    private var inParty = false
    private val listings = PartyFinderListings()

    init {
        listen<ClientTickEvent>(GsmMod.events) { event ->
            val screen = event.client.gui.screen() as? AbstractContainerScreen<*>
            val kind = menuFor(screen)
            if (kind != null) updateListings(kind)
        }
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::render)
        listen<ContainerClickEvent>(GsmMod.events, handler = ::onContainerClick)
        listen<TooltipEvent>(GsmMod.events, handler = ::tooltip)
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen !is AbstractContainerScreen<*>) return@register
            ScreenMouseEvents.allowMouseClick(screen).register { _, click ->
                if (!enabled || !leavePartyButton.value || !inParty || click.button() != InputConstants.MOUSE_BUTTON_LEFT) return@register true
                if (menuFor(screen) != MenuKind.LISTINGS) return@register true
                val rect = leaveButtonRect ?: return@register true
                if (!rect.contains(click.x(), click.y())) return@register true
                Minecraft.getInstance().connection?.sendCommand("p leave")
                inParty = false
                false
            }
        }
        GsmMod.events.subscribe<WorldChangeEvent> { menuFor(null) }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            selectedClass = null
            currentFloor = null
            inParty = false
            menuFor(null)
        }
    }

    override fun onDisable() {
        currentFloor = null
        inParty = false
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
            leaveButtonRect = null
        }
        return menuKind
    }

    private fun onContainerClick(event: ContainerClickEvent) {
        val client = Minecraft.getInstance()
        val screen = client.gui.screen() as? AbstractContainerScreen<*> ?: return
        if (screen.menu.containerId != event.containerId || menuFor(screen) != MenuKind.LISTINGS) return
        val slot = menuSlots.firstOrNull { it.index == event.slot } ?: return
        val entry = listings.forSlot(slot)
        if (entry.listing == null) return
        entry.floor?.let { currentFloor = it }
        if (!easyLeave.value) return
        if (!inParty && !client.hasControlDown()) return
        event.cancel()
        client.connection?.sendCommand("p leave")
        inParty = false
        currentFloor = null
        ClientFeedback.sendActionbar("left party, click again to join")
    }

    private fun updateListings(kind: MenuKind) {
        listings.configure(minCataFilter.value, excludeKeywords.value)
        var selected: DungeonClass? = null
        var singleFloor: DungeonFloor? = null
        var multipleFloors = false
        for (index in menuSlots.indices) {
            val slot = menuSlots[index]
            if (!slot.isActive) continue
            val entry = listings.forSlot(slot)
            if (selected == null) selected = entry.selectedClass
            val floor = entry.floor
            if (floor != null) {
                if (singleFloor == null) singleFloor = floor
                else if (singleFloor != floor) multipleFloors = true
            }
            if (kind == MenuKind.GATE && selected != null) break
        }
        if (selected != null) selectedClass = selected
        if (kind == MenuKind.LISTINGS && !multipleFloors && singleFloor != null) currentFloor = singleFloor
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
            if (party.joinable && !listings.matchesFilter(listing)) {
                if (showSlotBadges.value) event.drawBadges(slot, listing)
                event.dimSlot(slot)
                continue
            }
            val highlight = when {
                !party.joinable -> if (highlightJoinable.value) RED else null
                highlightMissingClasses.value && party.isMissing(selectedClass) -> BLUE
                highlightJoinable.value -> GREEN
                else -> null
            }
            if (highlight != null) event.highlightSlot(slot, highlight)
            if (showSlotBadges.value) event.drawBadges(slot, listing)
        }
        if (leavePartyButton.value && inParty) {
            drawLeavePartyButton(event)
        } else {
            leaveButtonRect = null
        }
    }

    private fun drawLeavePartyButton(event: ContainerRenderEvent) {
        val access = event.screen as AbstractContainerScreenAccess
        val font = Minecraft.getInstance().font
        val label = "Leave Party"
        val width = font.width(label) + 12
        val height = 18
        val x = (access.`gsm$getLeftPos`() + access.`gsm$getImageWidth`() + 6).coerceAtMost(event.screen.width - width - 4)
        val y = access.`gsm$getTopPos`()
        val rect = ButtonRect(x, y, width, height)
        leaveButtonRect = rect
        val hovered = rect.contains(event.mouseX.toDouble(), event.mouseY.toDouble())
        event.graphics.roundedFill(x, y, x + width, y + height, if (hovered) 0xCC5A2424.toInt() else UiTheme.raised, RoundedBoxes.CONTROL_RADIUS)
        event.graphics.roundedOutline(x, y, width, height, if (hovered) 0xFFF27979.toInt() else UiTheme.outline, RoundedBoxes.CONTROL_RADIUS)
        event.graphics.text(font, label, x + 6, y + (height - font.lineHeight) / 2 + 1, UiTheme.text, false)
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
        if (event.actionbar) return
        val clean = stripFormatting(event.plain).trim()
        PartyMembershipTracker.statusChange(clean)?.let {
            inParty = it
            if (!it) currentFloor = null
        }
        val joined = PartyFinderParser.parseJoin(event.plain) ?: return
        inParty = true
        val self = Minecraft.getInstance().player?.gameProfile?.name()
        if (joinStats.value && !joined.player.equals(self, ignoreCase = true)) printJoinStats(joined)
        if (!joinPopup.value) return
        val minimum = minJoinClassLevel.value
        val belowMinimum = joined.level < minimum
        val subtitle = if (belowMinimum) "${joined.player}, below ${ceil(minimum).toInt()}" else joined.player
        PopupManager.toast("${joined.className} ${joined.level} joined", subtitle, ColorUtil.withAlpha(if (belowMinimum) RED else GREEN, 0xFF))
    }

    private fun printJoinStats(joined: PartyFinderParser.Join) {
        val api = GsmApi.api
        val pvClient = GsmApi.pvClient
        val connection = Minecraft.getInstance().connection ?: return
        val floor = currentFloor ?: DungeonState.progress?.floor
        api.fetch({ PartyJoinStats.fetch(this, joined.player, pvClient, floor) }) { result ->
            if (!enabled || !joinStats.value || Minecraft.getInstance().connection !== connection) return@fetch
            when (result) {
                is ApiResult.Ok -> {
                    val profile = result.value
                    val statsText = profile?.let { PartyJoinStats.chatLine(joined, it) } ?: "${joined.player}, no skyblock profile"
                    val statsMessage = ClientFeedback.chatMessage("$statsText ", listOf(joined.player))
                        .append(
                            Component.literal("[PV]")
                                .withStyle {
                                    it.withColor(ChatFormatting.AQUA)
                                        .withBold(true)
                                        .withClickEvent(ClickEvent.RunCommand("/gsm pv ${joined.player}"))
                                        .withHoverEvent(HoverEvent.ShowText(Component.literal("click to run /gsm pv ${joined.player}")))
                                },
                        )
                    ClientFeedback.sendComponent(statsMessage)
                    val requirements = JoinerRequirements(minJoinerCata.value, (minJoinerSecrets.value * 1_000).toLong())
                    val shortfalls = profile?.let { PartyJoinStats.shortfalls(it, requirements) }.orEmpty()
                    if (shortfalls.isNotEmpty()) {
                        val warning = ClientFeedback.chatMessage("${joined.player} below reqs: ${shortfalls.joinToString(", ")} ")
                            .copy()
                            .append(
                                Component.literal("[Kick]")
                                    .withStyle {
                                        it.withColor(ChatFormatting.RED)
                                            .withBold(true)
                                            .withClickEvent(ClickEvent.RunCommand("/p kick ${joined.player}"))
                                            .withHoverEvent(HoverEvent.ShowText(Component.literal("click to run /p kick ${joined.player}")))
                                    },
                            )
                        Minecraft.getInstance().gui.hud.chat.addClientSystemMessage(warning)
                    }
                }
                ApiResult.NoKey -> Unit
                is ApiResult.Failed -> ClientFeedback.sendClientError("${joined.player}, stats failed: ${result.reason}")
            }
        }
    }

    private const val RED = 0xF27979
    private const val GREEN = 0x79DC9E
    private const val BLUE = 0x78AFE6
}

internal object PartyMembershipTracker {
    fun statusChange(clean: String): Boolean? {
        return when {
            clean.startsWith("Party Leader: ") || clean.startsWith("Party Members: ") ||
                clean.startsWith("Party Moderators: ") || clean.startsWith("You'll be partying with: ") -> true
            ':' in clean -> null
            clean.startsWith("You left the party") ||
                clean.startsWith("You have left the party") ||
                clean.startsWith("You are not currently in a party") ||
                clean.startsWith("You are not in a party") ||
                clean == "You must be in a party to join the party channel!" ||
                clean.startsWith("The party was disbanded") ||
                clean.contains("party has been disbanded") ||
                clean.contains("has disbanded the party") ||
                clean.startsWith("You have been kicked from the party") ||
                clean.startsWith("You were kicked from the party") ||
                clean.startsWith("You have been removed from the party") ||
                clean.startsWith("You were removed from the party") -> false
            clean.startsWith("You have joined ") && clean.contains("party") ||
                clean.startsWith("You are already in a party!") ||
                clean == "You have successfully created a new party!" ||
                clean.startsWith("Party Members (") ||
                clean.startsWith("The party was transferred to ") ||
                clean.contains("joined the party") ||
                clean.startsWith("Party Finder > ") && clean.contains("joined the") -> true
            else -> null
        }
    }
}

internal class PartyFinderListings {
    data class Entry(val selectedClass: DungeonClass?, val listing: PartyFinderListing?, val floor: DungeonFloor? = null)

    private val slots = DungeonSlotAnalysis { item ->
        val lore = SkyBlockItemUtil.metadata(item).lore
        Entry(
            PartyFinderParser.parseSelectedClass(lore),
            PartyFinderParser.parse(lore)?.let(::PartyFinderListing),
            PartyFinderParser.parseDungeonFloor(lore),
        )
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
    val topBadge = when {
        party.requiredCatacombsLevel > 0 -> "C${party.requiredCatacombsLevel}"
        party.members.isEmpty() -> ""
        else -> "${party.members.size}/${party.activity.capacity}"
    }
    val missingBadge = party.missingClasses.joinToString("") { it.name.take(1) }

    private var lastFilter: PartyFinderFilter? = null
    private var lastMatch = false
    private val tooltipPrefix by lazy {
        if (party.activity != PartyFinderParser.Activity.DUNGEON) return@lazy Component.empty()
        val average = party.averageClassLevel?.let { String.format(Locale.ROOT, "%.1f", it) } ?: "-"
        val missing = party.missingClasses.joinToString(", ") { it.name.lowercase().replaceFirstChar(Char::uppercaseChar) }
        Component.literal("Avg class $average, Missing ${missing.ifEmpty { "none" }}, ").withStyle(ChatFormatting.GRAY)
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
