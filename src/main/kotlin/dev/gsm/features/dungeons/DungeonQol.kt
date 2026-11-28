package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.interpolatedBox
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.util.ARGB
import net.minecraft.world.item.DyeColor
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB

internal object DungeonQol : Feature(
    "dungeon_qol", "Dungeon QoL", "small dungeon helpers", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS),
) {
    private val cryptReminder = group("Crypts") { toggle("crypt_reminder", "Crypt reminder", true) }
    private val cryptTrigger = group("Crypts") {
        dropdown("crypt_trigger", "Remind at", CryptTrigger.entries.map { it.label }, CryptTrigger.RUN_TIME.label)
    }
    private val cryptDelay = group("Crypts") { slider("crypt_delay", "Run time (seconds)", 300.0, 30.0..900.0) }
    private val cryptMessage = group("Crypts") { text("crypt_message", "Reminder text", "{crypts}/5 crypts") }
    private val cryptPartyChat = group("Crypts") { toggle("crypt_party_chat", "Send in party chat", true) }
    private val doorHighlight = group("Doors") { toggle("door_highlight", "Highlight wither and blood doors", true) }
    private val lockedDoorColor = group("Doors") { color("locked_door_color", "No key color", 0xFFFF5555.toInt()) }
    private val openableDoorColor = group("Doors") { color("openable_door_color", "Has key color", 0xFF55FF55.toInt()) }
    private val watcherTimer = group("Blood Camp") { toggle("watcher_timer", "Watcher move timer", true) }
    private val watcherAlert = group("Blood Camp") { toggle("watcher_alert", "Kill mobs alert", true) }
    private val watcherHud = group("Blood Camp") {
        hud("watcher_hud", "Watcher move", HudBounds(x = 0f, y = 70f, anchor = HudAnchor.TOP_CENTER), listOf("Watcher moves: 1.20s"))
    }
    private val classBoxes = group("Teammates") { toggle("class_boxes", "Class colored teammate boxes") }

    private val redTerracotta = Blocks.DYED_TERRACOTTA.pick(DyeColor.RED)
    private val crypts = CryptReminder()
    private val keys = DungeonKeyTracker()
    private val watcher = WatcherMoveTimer()
    private var doors = emptyMap<DoorSpot, DoorKind>()
    private var ticksUntilScan = 0
    private var tick = 0L
    private var run = -1

    init {
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar) onChat(event.plain)
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerTextHud(this, watcherHud) {
            val ticks = watcher.remainingTicks(tick)?.takeIf { watcherTimer.value } ?: return@registerTextHud emptyList()
            listOf("Watcher moves: ${formatTerminalSeconds(ticks * MS_PER_TICK)}")
        }
    }

    override fun onDisable() = clear()

    private fun clear() {
        crypts.clear()
        keys.clear()
        watcher.clear()
        doors = emptyMap()
        ticksUntilScan = 0
    }

    private fun onTick(event: ClientTickEvent) {
        if (run != DungeonState.run) {
            run = DungeonState.run
            clear()
        }
        tick++
        val progress = DungeonState.progress ?: return
        if (cryptReminder.value) checkCrypts(progress)
        if (watcher.moved(tick) && watcherTimer.value && watcherAlert.value) PopupManager.banner("Kill mobs", "Watcher moved")
        if (!doorHighlight.value || progress.bossEntered) {
            doors = emptyMap()
            return
        }
        if (ticksUntilScan-- > 0) return
        ticksUntilScan = DOOR_SCAN_INTERVAL - 1
        val level = event.client.level ?: return
        doors = scanDoors(level)
    }

    private fun checkCrypts(progress: DungeonProgress) {
        val trigger = CryptTrigger.fromLabel(cryptTrigger.value)
        if (!crypts.shouldRemind(trigger, cryptDelay.value.toInt(), progress)) return
        val message = CryptReminder.format(cryptMessage.value.trim().ifEmpty { "{crypts}/5 crypts" }, progress.crypts)
        PopupManager.banner(message, "Crypts missing")
        if (cryptPartyChat.value) ClientFeedback.sendPartyChat(message)
    }

    private fun onChat(line: String) {
        keys.observe(line)
        val delay = watcher.observe(line, nowMs(), tick) ?: return
        if (watcherTimer.value) ClientFeedback.sendClientMessage("Watcher moves in ${formatTerminalSeconds(delay * MS_PER_TICK)}")
    }

    private fun scanDoors(level: ClientLevel): Map<DoorSpot, DoorKind> = buildMap {
        val pos = BlockPos.MutableBlockPos()
        for (spot in DungeonDoorGrid.spots) {
            for (y in DungeonDoorGrid.FLOOR_Y until DungeonDoorGrid.FLOOR_Y + 2) {
                val state = level.getBlockState(pos.set(spot.x, y, spot.z))
                val kind = when {
                    state.`is`(Blocks.COAL_BLOCK) -> DoorKind.WITHER
                    state.`is`(redTerracotta) -> DoorKind.BLOOD
                    else -> continue
                }
                put(spot, kind)
                break
            }
        }
    }

    private fun render(event: WorldRenderEvent) {
        val doorTargets = doors.filter { (_, kind) -> kind != DoorKind.BLOOD || !keys.bloodOpened }
        val teammates = if (classBoxes.value) DungeonState.teammates else emptyMap()
        if (doorTargets.isEmpty() && teammates.isEmpty()) return
        val client = Minecraft.getInstance()
        val self = client.player
        val players = if (teammates.isEmpty()) emptyList() else client.level?.players().orEmpty().filter {
            it !== self && it.isAlive && it.gameProfile.name().lowercase() in teammates
        }
        WorldRenderUtil.drawGizmos(event.context, throughWalls = true) {
            for ((spot, kind) in doorTargets) {
                val color = ARGB.opaque(if (keys.hasKey(kind)) openableDoorColor.value else lockedDoorColor.value)
                val box = AABB(
                    spot.x - 1.0, DungeonDoorGrid.FLOOR_Y.toDouble(), spot.z - 1.0,
                    spot.x + 2.0, (DungeonDoorGrid.FLOOR_Y + DungeonDoorGrid.HEIGHT).toDouble(), spot.z + 2.0,
                )
                WorldRenderUtil.emitBox(this, box, color, ColorUtil.withAlpha(color, 0x30))
            }
            for (player in players) {
                val dungeonClass = teammates[player.gameProfile.name().lowercase()] ?: continue
                val color = ARGB.opaque(dungeonClass.color)
                WorldRenderUtil.emitBox(this, player.interpolatedBox(event.tickDelta, inflate = 0.05), color)
            }
        }
    }

    private const val DOOR_SCAN_INTERVAL = 10
    private const val MS_PER_TICK = 50L
}
