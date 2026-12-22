package dev.gsm.features.dungeons

import com.mojang.brigadier.builder.LiteralArgumentBuilder
import dev.gsm.GsmMod
import dev.gsm.command.GsmCommand
import dev.gsm.command.literal
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.ServerTickEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.dungeons.blood.BloodCampHelper
import dev.gsm.features.dungeons.run.IdentifiedRoomTracker
import dev.gsm.features.dungeons.run.LevelRoomIdentifier
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.SortedMapStore
import dev.gsm.util.formatSecondsHundredths
import dev.gsm.util.nowMs
import kotlinx.serialization.builtins.serializer
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer

@GsmFeature
internal object BloodCamp : Feature(
    "blood_camp", "Blood Camp", "watcher move timer and mob landing spots", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS),
) {
    private val watcherTimer = toggle("watcher_timer", "Watcher Move Timer", true)
    private val watcherAlert = toggle("watcher_alert", "Kill Mobs Alert", true)
    private val watcherHud = hud(
        "watcher_hud", "Watcher Move", HudBounds(x = 0f, y = 28f, anchor = HudAnchor.TOP_CENTER),
        listOf("Watcher moves in 1.20s"), toggle = watcherTimer,
    )
    private val bloodLanding = toggle("blood_landing", "Mob Landing Spots").describedAs("shows where and when watcher mobs land")
    private val bloodLandingColor = color("blood_landing_color", "Landing Color", 0xFFFF5555.toInt(), visibleWhen = { bloodLanding.value })

    private val campPbs by lazy {
        SortedMapStore(GsmPaths.default.resolveFile(GsmPaths.default.bloodCampsFile), "gsm-blood-camps-", Long.serializer(), Map<String, Long>::isEmpty)
    }
    private val watcher = WatcherMoveTimer()
    private val bloodCamp = BloodCampHelper()
    private val mapReader = DungeonMapReader()
    private val rooms = IdentifiedRoomTracker(ROOM_IDENTIFY_RETRY_TICKS)
    private var tick = 0L
    private var serverTick = 0L
    private var bloodOpenedAtMs: Long? = null
    private var bloodClearedRecorded = false
    private var run = -1

    init {
        listen<ServerTickEvent>(GsmMod.events) {
            syncRun()
            serverTick++
            if (watcher.moved(serverTick) && watcherAlert.value) PopupManager.banner("kill mobs", "watcher moved", urgent = true)
        }
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar) onChat(event.plain)
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerLineHud(this, watcherHud, preview = { listOf(watcherLine(1_200)) }) {
            val ticks = watcher.remainingTicks(serverTick)?.takeIf { watcherTimer.value } ?: return@registerLineHud emptyList()
            listOf(watcherLine(ticks * MS_PER_TICK))
        }
    }

    @GsmCommand
    internal fun campsCommand(): LiteralArgumentBuilder<FabricClientCommandSource> = literal("camps", "lists your blood camp personal bests").executes {
        val stored = runCatching { campPbs.load() }.getOrDefault(emptyMap())
        if (stored.isEmpty()) {
            ClientFeedback.sendClientMessage("blood camps: no pbs recorded yet")
        } else {
            val summary = stored.entries.joinToString(", ") { (floor, ms) -> "$floor ${formatSecondsHundredths(ms)}" }
            ClientFeedback.sendClientMessage("blood camp pbs: $summary")
        }
        1
    }

    override fun onDisable() = clear()

    private fun watcherLine(remainingMs: Long): HudLine =
        HudLine(listOf(HudSpan("Watcher moves in ", HudText.LABEL), HudSpan(formatSecondsHundredths(remainingMs), HudText.AQUA)))

    private fun clear() {
        watcher.clear()
        bloodCamp.clear()
        mapReader.clear()
        rooms.clear()
        bloodOpenedAtMs = null
        bloodClearedRecorded = false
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
        if (progress.bloodCleared && !bloodClearedRecorded) {
            bloodClearedRecorded = true
            bloodOpenedAtMs?.let { opened -> recordCampClear(progress.floor, nowMs() - opened) }
        }
        if (progress.bloodCleared || progress.bossEntered || DungeonState.runFinished) watcher.clear()
        if (DungeonState.runFinished) {
            bloodCamp.clearHeads()
            return
        }
        val player = event.client.player ?: return
        val level = event.client.level ?: return
        if (bloodLanding.value) updateBloodCamp(level, player, progress) else bloodCamp.clearHeads()
    }

    private fun onChat(line: String) {
        syncRun()
        if (DungeonState.runFinished) return
        bloodCamp.onChat(line)
        val wasOpen = watcher.bloodOpened
        val delay = watcher.observe(line, serverTick)
        if (!wasOpen && watcher.bloodOpened) bloodOpenedAtMs = nowMs()
        if (delay != null && watcherTimer.value) {
            ClientFeedback.sendClientMessage("watcher moves in ${formatSecondsHundredths(delay * MS_PER_TICK)}")
        }
    }

    private fun recordCampClear(floor: DungeonFloor, elapsedMs: Long) {
        if (elapsedMs <= 0L) return
        val key = floor.name
        val stored = runCatching { campPbs.load().toMutableMap() }.getOrDefault(mutableMapOf())
        val prev = stored[key]
        val isNew = prev == null || elapsedMs < prev
        if (isNew) {
            stored[key] = elapsedMs
            runCatching { campPbs.save(stored) }
        }
        val formatted = formatSecondsHundredths(elapsedMs)
        val suffix = when {
            prev == null -> ", first pb"
            isNew -> ", new pb, was ${formatSecondsHundredths(prev)}"
            else -> ", pb ${formatSecondsHundredths(prev)}"
        }
        ClientFeedback.sendClientMessage("blood camp ($key): $formatted$suffix")
    }

    private fun updateBloodCamp(level: ClientLevel, player: LocalPlayer, progress: DungeonProgress) {
        if (!watcher.bloodOpened || progress.bloodCleared || progress.bossEntered) {
            bloodCamp.clearHeads()
            return
        }
        val tiles = bloodTiles(level, player)
        if (tiles.isEmpty()) bloodCamp.clearHeads() else bloodCamp.update(level, player, tiles, serverTick)
    }

    private fun bloodTiles(level: ClientLevel, player: LocalPlayer): Set<RoomTile> {
        val mapped = mapReader.rooms(level, player).filter { it.type == RoomType.BLOOD }.flatMap { room ->
            room.cells.map { RoomTile(it.x, it.y) }
        }
        val tile = RoomTile.at(player.blockX, player.blockZ)
        if (tile.inGrid) rooms.update(tile, tick) { LevelRoomIdentifier.identify(level, it) }
        val identified = rooms.current?.takeIf { it.name == BLOOD_ROOM }?.tiles.orEmpty()
        return (mapped + identified).toSet()
    }

    private fun render(event: WorldRenderEvent) {
        if (run != DungeonState.run || DungeonState.runFinished || !bloodLanding.value) return
        Minecraft.getInstance().level?.let { bloodCamp.render(event, it, bloodLandingColor.value, serverTick) }
    }

    private const val ROOM_IDENTIFY_RETRY_TICKS = 20L
    private const val MS_PER_TICK = 50L
    private const val BLOOD_ROOM = "Blood"
}
