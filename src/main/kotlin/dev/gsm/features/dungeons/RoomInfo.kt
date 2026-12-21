package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.dungeons.run.IdentifiedRoomTracker
import dev.gsm.features.dungeons.run.LevelRoomIdentifier
import dev.gsm.features.dungeons.run.RareRoomAlerts
import dev.gsm.features.dungeons.run.RoomClearWatcher
import dev.gsm.features.dungeons.run.RoomInfoLines
import dev.gsm.features.dungeons.run.RoomSecretsWatcher
import dev.gsm.features.dungeons.run.RoomSplitLog
import dev.gsm.features.dungeons.run.RunSummaryLines
import dev.gsm.features.dungeons.run.RunSummaryPart
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.sounds.SoundEvents

@GsmFeature
internal object RoomInfo : Feature(
    "room_info", "Room Info", "room alerts, splits and current room", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS),
) {
    private val roomCellOrder = compareBy(DungeonMapCell::x, DungeonMapCell::y)
    private val roomClearedAlert = group("Alerts") { toggle("room_cleared_alert", "Room Cleared Alert") }
    private val roomSecretsAlert = group("Alerts") { toggle("room_secrets_alert", "All Secrets Found Alert") }
    private val rareRoomAlert = group("Alerts") {
        toggle("rare_room_alert", "Rare Room Alert", true).describedAs("trinity, tomioka and duncan")
    }
    private val roomTime = group("HUDs") { toggle("room_time", "Time in Current Room") }
    private val roomTimeHud = group("HUDs") {
        hud("room_time_hud", "Room Time", HudBounds(x = 8f, y = 208f), listOf("trinity: 12s"), toggle = roomTime)
    }
    private val roomInfo = group("HUDs") { toggle("room_info", "Current Room Name and Secrets") }
    private val roomInfoHud = group("HUDs") {
        hud(
            "room_info_hud", "Current Room", HudBounds(x = 0f, y = 24f, anchor = HudAnchor.CENTER),
            listOf("museum", "secrets: 2/5"), toggle = roomInfo,
        )
    }

    private val mapReader = DungeonMapReader()
    private val roomClears = RoomClearWatcher()
    private val roomSecrets = RoomSecretsWatcher()
    private val rooms = IdentifiedRoomTracker(ROOM_IDENTIFY_RETRY_TICKS)
    private val rareRooms = RareRoomAlerts()
    private val splitLog = RoomSplitLog()
    private var finishedSplits: List<RoomSplitLog.Split>? = null
    private var tick = 0L
    private var run = -1

    init {
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerLineHud(this, roomTimeHud, preview = { listOf(roomTimeLine("Trinity", 12_000)) }) {
            val room = splitLog.currentRoom?.takeIf { roomTime.value } ?: return@registerLineHud emptyList()
            val spent = DungeonState.realElapsedMs()?.let(splitLog::currentSpentMs) ?: return@registerLineHud emptyList()
            listOf(roomTimeLine(room, spent))
        }
        HudManager.registerLineHud(this, roomInfoHud, preview = { RoomInfoLines.lines("Museum", 2, 5) }) {
            if (!roomInfo.value || DungeonState.progress?.bossEntered != false) return@registerLineHud emptyList()
            val secrets = GsmMod.skyBlock.secrets
            RoomInfoLines.lines(rooms.current?.name, secrets?.found, secrets?.total)
        }
    }

    override fun onDisable() = clear()

    internal fun roomSplitLines(): List<String> = RunSummaryLines.roomSplits(finishedSplits.orEmpty())

    private fun roomTimeLine(room: String, spentMs: Long): HudLine = HudText.line(room.lowercase(), "${spentMs / 1000}s", HudText.AQUA)

    private fun clear() {
        mapReader.clear()
        roomClears.clear()
        roomSecrets.clear()
        rooms.clear()
        rareRooms.clear()
        splitLog.clear()
        finishedSplits = null
    }

    private fun syncRun() {
        if (run == DungeonState.run) return
        run = DungeonState.run
        clear()
    }

    private fun onTick(event: ClientTickEvent) {
        syncRun()
        tick++
        val progress = DungeonState.progress ?: return
        if (DungeonState.runFinished) return
        val player = event.client.player ?: return
        val level = event.client.level ?: return
        if (!progress.bossEntered) checkRooms(level, player) else finishSplits()
    }

    private fun checkRooms(level: ClientLevel, player: LocalPlayer) {
        val tile = RoomTile.at(player.blockX, player.blockZ)
        val cell = DungeonMapCell(tile.x, tile.z)
        val mapRooms = if (roomClearedAlert.value || roomSecretsAlert.value) mapReader.rooms(level, player) else emptyList()
        if (roomClearedAlert.value) {
            val cleared = roomClears.observe(mapRooms, cell)
            if (cleared != null) roomBanner(if (cleared == RoomCheckmark.GREEN) "room done" else "room cleared")
        }
        if (roomSecretsAlert.value) {
            val roomKey = mapRooms.firstOrNull { cell in it.cells }?.cells?.minWithOrNull(roomCellOrder)
            if (roomSecrets.observe(roomKey, GsmMod.skyBlock.secrets)) roomBanner("all secrets found")
        }
        val splitsWanted = roomTime.value || RunSummary.includes(RunSummaryPart.ROOM_SPLITS)
        if ((rareRoomAlert.value || splitsWanted || roomInfo.value) && tile.inGrid) {
            val room = rooms.update(tile, tick) { LevelRoomIdentifier.identify(level, it) }
            if (room != null && rareRoomAlert.value && rareRooms.shouldAlert(room.name)) {
                PopupManager.banner(room.name.lowercase(), "rare room", RARE_ROOM_COLOR, sound = SoundEvents.NOTE_BLOCK_PLING.value())
                ClientFeedback.sendClientMessage("rare room: ${room.name.lowercase()}")
            }
        }
        if (splitsWanted) {
            val runMs = DungeonState.realElapsedMs()?.takeIf { it > 0 } ?: return
            splitLog.observe(rooms.current?.name?.takeIf { tile.inGrid }, runMs)
        }
    }

    private fun finishSplits() {
        if (finishedSplits != null) return
        finishedSplits = DungeonState.realElapsedMs()?.let(splitLog::finish).orEmpty()
    }

    private fun roomBanner(title: String) {
        PopupManager.banner(title, "", ROOM_COLOR, durationMs = ROOM_BANNER_MS, sound = SoundEvents.NOTE_BLOCK_CHIME.value(), tag = ROOM_TAG)
    }

    private const val ROOM_IDENTIFY_RETRY_TICKS = 20L
    private const val ROOM_BANNER_MS = 2_000L
    private const val ROOM_TAG = "dungeon_room_alert"
    private const val ROOM_COLOR = 0xFF55FF55.toInt()
    private const val RARE_ROOM_COLOR = 0xFFFF55FF.toInt()
}
