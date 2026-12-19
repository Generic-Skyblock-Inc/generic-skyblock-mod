package dev.gsm.features.events

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.net.ApiResult
import dev.gsm.core.net.GsmApi
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.chestSlots
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen

@GsmFeature
internal object Mayor : Feature(
    "mayor", "Mayor", "current mayor, perks and election timers", Category.EVENTS,
    defaultEnabled = true,
) {
    private val showHud = group("Display") { toggle("show_hud", "Mayor HUD") }
    private val mayorHud = group("Display") {
        hud("mayor_hud", "Mayor", HudBounds(x = -8f, y = 170f, anchor = HudAnchor.TOP_RIGHT),
            listOf("mayor: Diana", " Mythological Ritual", "minister: Paul, EZPZ", "election opens: 2d 4h"), visibleWhen = showHud::value)
    }
    private val showPerks = group("Display") { toggle("show_perks", "Show Perks", true, visibleWhen = showHud::value) }
    private val hudIslands = group("Display") {
        multiSelect(
            "hud_islands",
            "HUD Islands",
            SkyBlockIsland.entries.filter { it != SkyBlockIsland.UNKNOWN }.map { it.displayName },
            emptySet(),
            visibleWhen = showHud::value,
        ).describedAs("leave empty to show on every island")
    }
    private val jerryTimer = group("Jerry") {
        toggle("hidden_jerry_timer", "Hidden Jerry Timer", true).describedAs("6 minute cooldown after a hidden jerry")
    }
    private val perkpocalypseAlert = group("Jerry") { toggle("perkpocalypse_alert", "Perkpocalypse Switch Alert", true) }

    private var snapshot: MayorLogic.Snapshot? = null
    private var snapshotEndsAt = 0L
    internal val currentSnapshot: MayorLogic.Snapshot? get() = snapshotAt(System.currentTimeMillis())
    private var perkpocalypse: MayorLogic.PerkpocalypsePerk? = null
    internal val currentPerkpocalypse: MayorLogic.PerkpocalypsePerk? get() = perkpocalypse
    private var nextFetchAt = Long.MIN_VALUE
    private var fetching = false
    private var jerryReadyAt: Long? = null
    private var jerryNotified = false
    private var perkSwitchAt: Long? = null

    init {
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar && GsmMod.skyBlock.inSkyBlock && jerryTimer.value && MayorLogic.isHiddenJerry(event.plain)) {
                jerryReadyAt = nowMs() + MayorLogic.HIDDEN_JERRY_COOLDOWN_MS
                jerryNotified = false
            }
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            clearTimers()
        }
        HudManager.registerLineHud(this, mayorHud, preview = ::previewLines, lines = ::hudLines)
    }

    override fun onDisable() = clearTimers()

    private fun clearTimers() {
        jerryReadyAt = null
        jerryNotified = false
        perkSwitchAt = null
        perkpocalypse = null
    }

    private fun onTick(event: ClientTickEvent) {
        if (!GsmMod.skyBlock.inSkyBlock) return
        val now = nowMs()
        val wallNow = System.currentTimeMillis()
        refreshData()
        tickJerry(now)
        tickPerkpocalypse(wallNow)
        (event.client.gui.screen() as? AbstractContainerScreen<*>)?.let { readCalendar(it, wallNow) }
    }

    internal fun refreshData() {
        if (!fetching && nowMs() >= nextFetchAt) fetch()
    }

    internal fun snapshotAt(wallNow: Long): MayorLogic.Snapshot? = snapshot?.takeIf { wallNow < snapshotEndsAt }

    internal fun accept(json: JsonObject, receivedAt: Long): Boolean {
        val next = MayorLogic.parse(json) ?: return false
        val electedIn = (((json["mayor"] as? JsonObject)?.get("election") as? JsonObject)?.get("year") as? JsonPrimitive)?.longOrNull
        snapshot = next
        snapshotEndsAt = MayorLogic.termEndsAt(electedIn?.let { SkyBlockCalendar.EPOCH_MS + (it + 1) * SkyBlockCalendar.YEAR_MS } ?: receivedAt)
        return true
    }

    private fun fetch() {
        fetching = true
        val maxAge = if (currentSnapshot == null) RETRY_INTERVAL_MS else FETCH_INTERVAL_MS
        val job = GsmApi.api.fetch({ election(maxAge) }) { result ->
            fetching = false
            if (result is ApiResult.Ok) accept(result.value, System.currentTimeMillis())
            nextFetchAt = nowMs() + if (currentSnapshot != null) FETCH_INTERVAL_MS else RETRY_INTERVAL_MS
        }
        if (job == null) fetching = false
    }

    private fun readCalendar(screen: AbstractContainerScreen<*>, wallNow: Long) {
        if (stripFormatting(screen.title.string).trim() != CALENDAR_TITLE) return
        for (slot in screen.chestSlots()) {
            if (!slot.hasItem()) continue
            val item = SkyBlockItemUtil.metadata(slot.item)
            if (!MayorLogic.isJerryMayorItem(item.displayName)) continue
            val perk = MayorLogic.perkpocalypsePerk(item.lore) ?: return
            perkpocalypse = MayorLogic.PerkpocalypsePerk(perk, MayorLogic.perkpocalypseSwitchAt(wallNow))
            return
        }
    }

    private fun tickJerry(now: Long) {
        if (!jerryTimer.value) {
            jerryReadyAt = null
            return
        }
        val readyAt = jerryReadyAt ?: return
        if (now < readyAt) return
        if (!jerryNotified) {
            jerryNotified = true
            PopupManager.toast("hidden jerry ready", "", tag = "mayor_hidden_jerry")
        }
        if (now - readyAt > JERRY_READY_SHOWN_MS) jerryReadyAt = null
    }

    private fun tickPerkpocalypse(wallNow: Long) {
        if (currentSnapshot?.isJerry != true) {
            perkSwitchAt = null
            return
        }
        val next = MayorLogic.perkpocalypseSwitchAt(wallNow)
        val previous = perkSwitchAt
        perkSwitchAt = next
        if (previous == null || previous == next) return
        perkpocalypse = null
        if (perkpocalypseAlert.value) PopupManager.toast("perkpocalypse switched", "check the calendar for new perks", tag = "mayor_perkpocalypse")
    }

    private fun hudLines(): List<HudLine> {
        if (!showHud.value || !GsmMod.skyBlock.inSkyBlock) return emptyList()
        val allowed = hudIslands.value
        if (allowed.isNotEmpty() && GsmMod.skyBlock.island.displayName !in allowed) return emptyList()
        return MayorLogic.lines(currentSnapshot, System.currentTimeMillis(), perkpocalypse, jerryReadyAt.takeIf { jerryTimer.value }, nowMs(), showPerks.value)
    }

    private fun previewLines(): List<HudLine> = listOf(
        MayorLogic.mayorLine("Diana"),
        MayorLogic.perkLine("Diana", "Mythological Ritual"),
        MayorLogic.ministerLine("Paul", "EZPZ"),
        MayorLogic.electionOpensLine(PREVIEW_ELECTION_MS),
    )

    private const val CALENDAR_TITLE = "Calendar and Events"
    private const val PREVIEW_ELECTION_MS = 52 * 3_600_000L
    private const val FETCH_INTERVAL_MS = 20 * 60_000L
    private const val RETRY_INTERVAL_MS = 2 * 60_000L
    private const val JERRY_READY_SHOWN_MS = 60_000L
}
