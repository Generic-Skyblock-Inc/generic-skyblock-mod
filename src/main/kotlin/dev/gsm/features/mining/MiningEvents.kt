package dev.gsm.features.mining

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.mining.MiningSuiteLogic.SkyMallPerk
import dev.gsm.features.render.WaypointParser
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.WaypointMarks
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs
import net.fabricmc.fabric.api.event.player.UseBlockCallback
import net.minecraft.ChatFormatting
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.InteractionResult
import net.minecraft.world.level.block.Blocks

@GsmFeature
internal object MiningEvents : Feature(
    "mining_events", "Mining Events", "event timers, alerts, raffle, ghast pings and sky mall", Category.MINING,
    glaciteIslands, defaultEnabled = true,
) {
    private val showEventHud = toggle("show_event_hud", "Events HUD", true)
    private val eventHud = hud(
        "mining_events", "Mining Events", HudBounds(x = 0f, y = 48f, anchor = HudAnchor.TOP_CENTER),
        listOf("2x powder: 12:03 left", "next: raffle in 00:20"),
        toggle = showEventHud,
    )
    private val miningEventAlerts = toggle("mining_event_alerts", "Mining Event Alerts", true)
    private val powderGhastPing = toggle("powder_ghast_ping", "Powder Ghast Ping", true)
    private val raffleWarning = group("Raffle") { toggle("raffle_warning", "Raffle Ending Warning", true) }
    private val raffleWaypoint = group("Raffle") { toggle("raffle_waypoint", "Raffle Box Waypoint", true) }
    private val showSkyMallHud = group("Sky Mall") { toggle("show_sky_mall_hud", "Sky Mall HUD", true) }
    private val skyMallHud = group("Sky Mall") { hud("sky_mall_hud", "Sky Mall", HudBounds(x = 8f, y = 8f), toggle = showSkyMallHud) }
    private val skyMallAlerts = group("Sky Mall") { toggle("sky_mall_alerts", "Sky Mall Alerts", true) }
    private val skyMallAlertPerks = group("Sky Mall") {
        multiSelect(
            "sky_mall_alert_perks", "Sky Mall Alert Perks",
            SkyMallPerk.entries.map(SkyMallPerk::label),
            SkyMallPerk.entries.map(SkyMallPerk::label).toSet(),
            visibleWhen = { skyMallAlerts.value },
        )
    }

    private val events = MiningSuiteLogic.EventSchedule()
    private val raffle = MiningSuiteLogic.RaffleTracker()
    private var skyMallPerk: String? = null

    init {
        listen<TabListUpdateEvent>(GsmMod.events) { events.updateTab(it.lines, nowMs()) }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar) updateChat(event.plain)
        }
        listen<ClientTickEvent>(GsmMod.events) { tickRaffle() }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::renderRaffleBox)
        UseBlockCallback.EVENT.register { _, level, _, hit ->
            if (level is ClientLevel && raffleActive() && raffleWaypoint.value && level.getBlockState(hit.blockPos).`is`(Blocks.JUKEBOX)) {
                val pos = hit.blockPos
                raffle.jukeboxUsed(MiningSuiteLogic.Position(pos.x, pos.y, pos.z))
            }
            InteractionResult.PASS
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clearWorld() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerLineHud(this, eventHud, "Mining events", preview = ::previewEventLines, lines = ::eventDisplay)
        HudManager.registerCustomHud(this, skyMallHud, ::skyMallDisplay)
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.island in islands) events.updateTab(GsmMod.skyBlock.tabLines, nowMs())
    }

    override fun onDisable() = clear()

    private fun updateChat(line: String) {
        if (GsmMod.skyBlock.island == SkyBlockIsland.DWARVEN_MINES && raffleWaypoint.value) raffle.chat(line)
        events.updateChat(line, nowMs())
        MiningSuiteLogic.skymallPerk(line)?.let(::updateSkyMall)
        if (powderGhastPing.value && GsmMod.skyBlock.island == SkyBlockIsland.DWARVEN_MINES) {
            MiningSuiteLogic.powderGhastArea(line)?.let { area ->
                PopupManager.banner(
                    "powder ghast", area.lowercase(), GHAST_COLOR,
                    sound = SoundEvents.NOTE_BLOCK_PLING.value(),
                    tag = "mining_suite_powder_ghast",
                )
            }
        }
        if (miningEventAlerts.value) {
            MiningSuiteLogic.miningAnnouncement(line)?.let { PopupManager.banner(it.title, it.subtitle) }
        }
    }

    private fun updateSkyMall(perk: String) {
        skyMallPerk = perk
        val kind = SkyMallPerk.of(perk)
        if (skyMallAlerts.value && (kind == null || kind.label in skyMallAlertPerks.value)) {
            PopupManager.banner("Sky Mall", perk, tag = "mining_suite_sky_mall")
        }
    }

    private fun raffleActive(): Boolean =
        enabled && GsmMod.skyBlock.island == SkyBlockIsland.DWARVEN_MINES && events.active?.name == MiningSuiteLogic.RAFFLE

    private fun tickRaffle() {
        val now = nowMs()
        events.expire(now)
        val active = events.active?.takeIf { raffleActive() }
        if (active == null) {
            raffle.end()
            return
        }
        if (!raffleWarning.value) return
        val secondsLeft = (active.at - now + 999) / 1_000
        if (raffle.warning(secondsLeft) == null) return
        ClientFeedback.sendTitle("raffle ends in ${secondsLeft}s", "", ChatFormatting.YELLOW, fadeIn = 0, stay = 30, fadeOut = 10)
        ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_PLING.value())
    }

    private fun renderRaffleBox(event: WorldRenderEvent) {
        if (!raffleWaypoint.value || !raffleActive()) return
        val (x, y, z) = raffle.box ?: return
        WaypointMarks.render(
            event,
            listOf(WaypointMarks.Mark(WaypointParser.Position(x, y, z), "raffle box", RAFFLE_COLOR)),
            WaypointMarks.Style.BOX,
            beacon = false,
        )
    }

    private fun eventDisplay(): List<HudLine> {
        val now = nowMs()
        events.expire(now)
        return buildList {
            events.active?.let { add(activeEventLine(it.name.lowercase(), formatDuration(it.at - now + 999))) }
            events.upcoming?.let { add(nextEventLine(it.name.lowercase(), formatDuration(it.at - now + 999))) }
        }
    }

    private fun previewEventLines(): List<HudLine> = listOf(activeEventLine("2x powder", "12:03"), nextEventLine("raffle", "00:20"))

    private fun activeEventLine(name: String, left: String): HudLine = HudLine(listOf(
        HudSpan(name, HudText.GOOD),
        HudSpan(": ", HudText.LABEL),
        HudSpan(left, HudText.AQUA),
        HudSpan(" left", HudText.MUTED),
    ))

    private fun nextEventLine(name: String, until: String): HudLine = HudLine(listOf(
        HudSpan("next: ", HudText.LABEL),
        HudSpan(name, HudText.WARN),
        HudSpan(" in ", HudText.LABEL),
        HudSpan(until, HudText.AQUA),
    ))

    private fun skyMallDisplay(preview: Boolean): HudContent? {
        val perk = if (preview) "+50 Mining Fortune" else skyMallPerk ?: return null
        return HudText.value("Sky Mall", perk, HudText.GOOD)
    }

    private fun clearWorld() {
        events.clear()
        raffle.end()
    }

    private fun clear() {
        clearWorld()
        skyMallPerk = null
    }

    private const val RAFFLE_COLOR = 0xFFFFAA00.toInt()
    private const val GHAST_COLOR = 0xFFFF5555.toInt()
}
