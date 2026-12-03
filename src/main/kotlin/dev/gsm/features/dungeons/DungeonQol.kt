package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ChatReceiveCheck
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.dungeons.blood.BloodCampHelper
import dev.gsm.features.dungeons.run.DungeonDeathLog
import dev.gsm.features.dungeons.run.DungeonMapReader
import dev.gsm.features.dungeons.run.DupeClasses
import dev.gsm.features.dungeons.run.IdentifiedRoomTracker
import dev.gsm.features.dungeons.run.LegacyText
import dev.gsm.features.dungeons.run.LowHealthWatcher
import dev.gsm.features.dungeons.run.RareRoomAlerts
import dev.gsm.features.dungeons.run.RoomClearWatcher
import dev.gsm.features.dungeons.run.RoomInfoLines
import dev.gsm.features.dungeons.run.RoomSecretsWatcher
import dev.gsm.features.dungeons.run.RoomSplitLog
import dev.gsm.features.dungeons.run.RunSummary
import dev.gsm.features.dungeons.run.SecretChestMenu
import dev.gsm.features.dungeons.run.TeammateHealthParser
import dev.gsm.features.render.ContainerSearch
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.interpolatedBox
import dev.gsm.util.nowMs
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.scores.DisplaySlot
import net.minecraft.world.scores.PlayerTeam
import net.minecraft.util.ARGB
import net.minecraft.world.item.DyeColor
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.AABB

@GsmFeature
internal object DungeonQol : Feature(
    "dungeon_qol", "Dungeon QoL", "crypts, doors, blood camp, rooms and teammate alerts", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS),
) {
    private val roomCellOrder = compareBy(DungeonMapCell::x, DungeonMapCell::y)
    private val cryptReminder = group("Crypts") { toggle("crypt_reminder", "Crypt Reminder", true) }
    private val cryptTrigger = group("Crypts") {
        dropdown("crypt_trigger", "Remind At", CryptTrigger.entries.map { it.label }, CryptTrigger.RUN_TIME.label)
    }
    private val cryptDelay = group("Crypts") { slider("crypt_delay", "Run Time (seconds)", 300.0, 30.0..900.0) }
    private val cryptMessage = group("Crypts") { text("crypt_message", "Reminder Text", "{crypts}/5 crypts") }
    private val cryptPartyChat = group("Crypts") { toggle("crypt_party_chat", "Send in Party Chat") }
    private val doorHighlight = group("Doors") { toggle("door_highlight", "Highlight Wither and Blood Doors", true) }
    private val lockedDoorColor = group("Doors") { color("locked_door_color", "No Key Color", 0xFFFF5555.toInt()) }
    private val openableDoorColor = group("Doors") { color("openable_door_color", "Has Key Color", 0xFF55FF55.toInt()) }
    private val watcherTimer = group("Blood Camp") { toggle("watcher_timer", "Watcher Move Timer", true) }
    private val watcherAlert = group("Blood Camp") { toggle("watcher_alert", "Kill Mobs Alert", true) }
    private val watcherHud = group("Blood Camp") {
        hud("watcher_hud", "Watcher Move", HudBounds(x = 0f, y = 28f, anchor = HudAnchor.TOP_CENTER), listOf("watcher moves in 1.20s"))
    }
    private val bloodLanding = group("Blood Camp") {
        toggle("blood_landing", "Mob Landing Spots").describedAs("shows where and when watcher mobs land")
    }
    private val bloodLandingColor = group("Blood Camp") { color("blood_landing_color", "Landing Color", 0xFFFF5555.toInt()) }
    private val classBoxes = group("Teammates") { toggle("class_boxes", "Class Colored Teammate Boxes") }
    private val dupeClassAlert = group("Teammates") { toggle("dupe_class_alert", "Duplicate Class Alert", true) }
    private val lowHealthAlert = group("Teammates") { toggle("low_health_alert", "Low Health Teammate Alert") }
    private val roomClearedAlert = group("Rooms") { toggle("room_cleared_alert", "Room Cleared Alert") }
    private val roomSecretsAlert = group("Rooms") { toggle("room_secrets_alert", "All Secrets Found Alert") }
    private val rareRoomAlert = group("Rooms") { toggle("rare_room_alert", "Rare Room Alert", true) }
        .describedAs("trinity, tomioka and duncan")
    private val roomSplits = group("Rooms") { toggle("room_splits", "Room Splits in Chat at Boss") }
    private val roomTimeHud = group("Rooms") {
        hud("room_time_hud", "Room Time", HudBounds(x = 8f, y = 208f), listOf("trinity: 12s"))
    }
    private val roomInfo = group("Rooms") { toggle("room_info", "Current Room Name and Secrets") }
    private val roomInfoHud = group("Rooms") {
        hud("room_info_hud", "Current Room", HudBounds(x = 0f, y = 24f, anchor = HudAnchor.CENTER), listOf("museum", "secrets: 2/5"))
    }
    private val deathCounter = group("Teammates") { toggle("death_counter", "Deaths per Player") }
    private val deathHud = group("Teammates") {
        hud("death_hud", "Deaths", HudBounds(x = 8f, y = 208f), listOf("steve: 2", "alex: 1"))
    }
    private val tankRange = group("Tank") { toggle("tank_range", "Tank Range Ring") }
    private val tankRangeColor = group("Tank") { color("tank_range_color", "Ring Color", 0xFF80C985.toInt()) }
    private val tankProtectedBoxes = group("Tank") { toggle("tank_protected_boxes", "Box Teammates in Tank Range") }
    private val tankRangeHud = group("Tank") {
        hud("tank_range_hud", "Tank Range", HudBounds(x = 8f, y = 208f),
            listOf("steve: alex, jeb", "out: notch"))
    }
    private val startWarning = group("Start") {
        toggle("start_confirm", "Warn Before Starting Without a Full Party", true)
    }
    private val anyKeyClosesChest = group("Secret Chests") { toggle("any_key_closes_chest", "Any Key Closes Secret Chests") }
    private val runSummary = group("Run End") { toggle("run_summary", "Compact Run Summary", true) }
    private val hideHypixelSummary = group("Run End") { toggle("hide_hypixel_summary", "Hide Hypixel Summary") }

    private val redTerracotta = Blocks.DYED_TERRACOTTA.pick(DyeColor.RED)
    private val crypts = CryptReminder()
    private val keys = DungeonKeyTracker()
    private val watcher = WatcherMoveTimer()
    private val bloodCamp = BloodCampHelper()
    private val mapReader = DungeonMapReader()
    private val roomClears = RoomClearWatcher()
    private val roomSecrets = RoomSecretsWatcher()
    private val rooms = IdentifiedRoomTracker(ROOM_IDENTIFY_RETRY_TICKS)
    private val rareRooms = RareRoomAlerts()
    private val lowHealth = LowHealthWatcher()
    private val summary = RunSummary()
    private val splitLog = RoomSplitLog()
    private val deathLog = DungeonDeathLog()
    private var tankCoverage = emptyList<TankRange.Coverage>()
    private var protectedTeammates = emptySet<String>()
    private var splitsPrinted = false
    private var lastDupes = ""
    private var doors = emptyMap<DoorSpot, DoorKind>()
    private var ticksUntilScan = 0
    private var tick = 0L
    private var run = -1

    init {
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar) onChat(event.plain)
        }
        listen<ChatReceiveCheck>(GsmMod.events) { check ->
            if (!check.message.actionbar && hideHypixelSummary.value && RunSummary.isHypixelSummary(check.message.plain)) check.hide()
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerTextHud(this, watcherHud) {
            val ticks = watcher.remainingTicks(tick)?.takeIf { watcherTimer.value } ?: return@registerTextHud emptyList()
            listOf("watcher moves in ${formatTerminalSeconds(ticks * MS_PER_TICK)}")
        }
        HudManager.registerTextHud(this, roomTimeHud) {
            val room = splitLog.currentRoom?.takeIf { roomSplits.value } ?: return@registerTextHud emptyList()
            val spent = DungeonState.realElapsedMs()?.let(splitLog::currentSpentMs) ?: return@registerTextHud emptyList()
            listOf("${room.lowercase()}: ${spent / 1000}s")
        }
        HudManager.registerTextHud(this, roomInfoHud) {
            if (!roomInfo.value || DungeonState.progress?.bossEntered != false) return@registerTextHud emptyList()
            val secrets = GsmMod.skyBlock.secrets
            RoomInfoLines.lines(rooms.current?.name, secrets?.found, secrets?.total)
        }
        HudManager.registerTextHud(this, deathHud) {
            if (deathCounter.value) deathLog.lines() else emptyList()
        }
        HudManager.registerTextHud(this, tankRangeHud, ::tankRangeLines)
        listen<KeyPressEvent>(GsmMod.events, priority = 20, handler = ::closeSecretChest)
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen !is AbstractContainerScreen<*> || screen.title.string != ReadyParty.MENU_TITLE) return@register
            ScreenMouseEvents.beforeMouseClick(screen).register { _, _ -> warnAboutPartySize(screen) }
        }
    }

    private fun warnAboutPartySize(screen: AbstractContainerScreen<*>) {
        if (!enabled || !startWarning.value || GsmMod.skyBlock.island != SkyBlockIsland.CATACOMBS) return
        val player = Minecraft.getInstance().player ?: return
        val slot = (screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`() ?: return
        if (slot.container === player.inventory || slot.item.isEmpty || slot.item.hoverName.string.isBlank()) return
        val partySize = ReadyParty.partySize(GsmMod.skyBlock.tabLines) ?: return
        if (partySize >= ReadyParty.FULL_PARTY) return
        PopupManager.toast("party has $partySize/${ReadyParty.FULL_PARTY}", "party isnt full", HudText.YELLOW)
    }

    private fun tankRangeLines(): List<String> = tankCoverage.flatMap { coverage ->
        val inside = coverage.inside.joinToString(", ").ifEmpty { "nobody" }
        listOfNotNull("${coverage.tank}: $inside", coverage.outside.takeIf { it.isNotEmpty() }?.let { "out: ${it.joinToString(", ")}" })
    }

    private fun closeSecretChest(event: KeyPressEvent) {
        if (!anyKeyClosesChest.value || event.consumed || ContainerSearch.screenTakesText()) return
        val client = Minecraft.getInstance()
        val screen = client.gui.screen() as? AbstractContainerScreen<*> ?: return
        if (!SecretChestMenu.isSecretChest(screen.title.string)) return
        val player = client.player ?: return
        event.consume()
        player.closeContainer()
    }

    override fun onDisable() = clear()

    private fun clear() {
        crypts.clear()
        keys.clear()
        watcher.clear()
        bloodCamp.clear()
        mapReader.clear()
        roomClears.clear()
        roomSecrets.clear()
        rooms.clear()
        rareRooms.clear()
        lowHealth.clear()
        summary.clear()
        splitLog.clear()
        deathLog.clear()
        tankCoverage = emptyList()
        protectedTeammates = emptySet()
        splitsPrinted = false
        lastDupes = ""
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
        if (progress.bloodCleared || progress.bossEntered || DungeonState.runFinished) watcher.clear()
        if (DungeonState.runFinished) {
            bloodCamp.clear()
            doors = emptyMap()
            return
        }
        if (cryptReminder.value) checkCrypts(progress)
        if (watcher.moved(tick) && watcherAlert.value) PopupManager.banner("kill mobs", "watcher moved")
        if (dupeClassAlert.value && progress.elapsedSeconds == 0) checkDupeClasses()
        val player = event.client.player ?: return
        val level = event.client.level ?: return
        if (bloodLanding.value) updateBloodCamp(level, player, progress) else bloodCamp.clear()
        if (!progress.bossEntered) checkRooms(level, player) else if (roomSplits.value) printRoomSplits()
        if (lowHealthAlert.value && tick % HEALTH_SCAN_INTERVAL == 0L) checkTeammateHealth(level, player)
        if (tick % TANK_SCAN_INTERVAL == 0L) updateTankRange(level)
        if (!doorHighlight.value || progress.bossEntered) {
            doors = emptyMap()
            return
        }
        if (ticksUntilScan-- > 0) return
        ticksUntilScan = DOOR_SCAN_INTERVAL - 1
        doors = scanDoors(level)
    }

    private fun checkCrypts(progress: DungeonProgress) {
        val trigger = CryptTrigger.fromLabel(cryptTrigger.value)
        if (!crypts.shouldRemind(trigger, cryptDelay.value.toInt(), progress)) return
        val message = CryptReminder.format(cryptMessage.value.trim().ifEmpty { "{crypts}/5 crypts" }, progress.crypts)
        PopupManager.banner(message, "Crypts missing")
        if (cryptPartyChat.value) ClientFeedback.sendPartyChat(message)
    }

    private fun checkDupeClasses() {
        val dupes = DupeClasses.describe(DupeClasses.find(DungeonState.teammates))
        if (dupes == lastDupes) return
        lastDupes = dupes
        if (dupes.isNotEmpty()) PopupManager.banner("duplicate class", dupes, HudText.RED, sound = SoundEvents.NOTE_BLOCK_BASS.value())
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
        if ((rareRoomAlert.value || roomSplits.value || roomInfo.value) && tile.inGrid) {
            val room = rooms.update(tile, tick) { identifyRoom(level, it) }
            if (room != null && rareRoomAlert.value && rareRooms.shouldAlert(room.name)) {
                PopupManager.banner(room.name.lowercase(), "rare room", RARE_ROOM_COLOR, sound = SoundEvents.NOTE_BLOCK_PLING.value())
                ClientFeedback.sendClientMessage("rare room: ${room.name.lowercase()}")
            }
        }
        if (roomSplits.value) {
            val runMs = DungeonState.realElapsedMs()?.takeIf { it > 0 } ?: return
            splitLog.observe(rooms.current?.name?.takeIf { tile.inGrid }, runMs)
        }
    }

    private fun updateBloodCamp(level: ClientLevel, player: LocalPlayer, progress: DungeonProgress) {
        if (!watcher.bloodOpened || progress.bloodCleared || progress.bossEntered) {
            bloodCamp.clear()
            return
        }
        val tiles = bloodTiles(level, player)
        if (tiles.isEmpty()) bloodCamp.clear() else bloodCamp.update(level, player, tiles, DungeonState.teammates.keys, tick)
    }

    private fun bloodTiles(level: ClientLevel, player: LocalPlayer): Set<RoomTile> {
        val mapped = mapReader.rooms(level, player).filter { it.type == RoomType.BLOOD }.flatMap { room ->
            room.cells.map { RoomTile(it.x, it.y) }
        }
        val identified = rooms.current?.takeIf { it.name == BLOOD_ROOM }?.tiles.orEmpty()
        return (mapped + identified).toSet()
    }

    private fun printRoomSplits() {
        if (splitsPrinted) return
        splitsPrinted = true
        val runMs = DungeonState.realElapsedMs() ?: return
        val splits = splitLog.finish(runMs)
        if (splits.isEmpty()) return
        ClientFeedback.sendClientMessage("room splits")
        splits.forEach { ClientFeedback.sendClientMessage(RoomSplitLog.format(it)) }
    }

    private fun roomBanner(title: String) {
        PopupManager.banner(title, "", ROOM_COLOR, durationMs = ROOM_BANNER_MS, sound = SoundEvents.NOTE_BLOCK_CHIME.value(), tag = ROOM_TAG)
    }

    private fun identifyRoom(level: ClientLevel, tile: RoomTile): IdentifiedRoom? = DungeonWaypointLogic.identify(
        tile,
        DungeonRoomCatalog.bundled,
        coreAt = { column -> RoomIdentity.roomCore { y -> blockId(level, BlockPos(column.centerX, y, column.centerZ)) } },
        isClay = { level.getBlockState(BlockPos(it.x, it.y, it.z)).`is`(Blocks.DYED_TERRACOTTA.blue()) },
    )

    private fun blockId(level: ClientLevel, pos: BlockPos): String =
        BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).block).toString()

    private fun checkTeammateHealth(level: ClientLevel, player: LocalPlayer) {
        val scoreboard = level.scoreboard
        val objective = scoreboard.getDisplayObjective(DisplaySlot.SIDEBAR) ?: return
        val teammates = scoreboard.listPlayerScores(objective).mapNotNull { score ->
            val line = PlayerTeam.formatNameForTeam(scoreboard.getPlayersTeam(score.owner()), score.ownerName())
            TeammateHealthParser.parse(LegacyText.of(line))
        }
        for (teammate in lowHealth.observe(teammates, player.gameProfile.name())) {
            PopupManager.banner("${teammate.name} is low", "${teammate.health} hp", HudText.RED, sound = SoundEvents.NOTE_BLOCK_BASS.value())
        }
    }

    private fun updateTankRange(level: ClientLevel) {
        val teammates = DungeonState.teammates
        if (DungeonClass.TANK !in teammates.values) {
            tankCoverage = emptyList()
            protectedTeammates = emptySet()
            return
        }
        val members = teamPlayers(level, teammates).map { player ->
            val name = player.gameProfile.name()
            TankRange.Member(name, teammates[name.lowercase()] == DungeonClass.TANK, player.x, player.y, player.z)
        }
        tankCoverage = TankRange.coverage(members)
        protectedTeammates = TankRange.protectedNames(members)
    }

    private fun teamPlayers(level: ClientLevel, teammates: Map<String, DungeonClass>): List<Player> =
        level.players().filter { it.isAlive && it.gameProfile.name().lowercase() in teammates }

    private fun onChat(line: String) {
        if (run != DungeonState.run) {
            run = DungeonState.run
            clear()
        }
        if (runSummary.value) summary.observe(line)?.let(ClientFeedback::sendClientMessage)
        if (deathCounter.value) Minecraft.getInstance().player?.let { deathLog.observe(line, it.gameProfile.name()) }
        if (DungeonState.runFinished) return
        keys.observe(line)
        val delay = watcher.observe(line, tick) ?: return
        if (watcherTimer.value) ClientFeedback.sendClientMessage("watcher moves in ${formatTerminalSeconds(delay * MS_PER_TICK)}")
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
        if (run != DungeonState.run || DungeonState.runFinished) return
        if (bloodLanding.value) Minecraft.getInstance().level?.let { bloodCamp.render(event, it, bloodLandingColor.value, tick) }
        val doorTargets = doors.filter { (_, kind) -> kind != DoorKind.BLOOD || !keys.bloodOpened }
        val teammates = if (classBoxes.value) DungeonState.teammates else emptyMap()
        val client = Minecraft.getInstance()
        val self = client.player
        val level = client.level
        val tanks = if (tankRange.value && level != null) {
            teamPlayers(level, DungeonState.teammates).filter { DungeonState.teammates[it.gameProfile.name().lowercase()] == DungeonClass.TANK }
        } else emptyList()
        val firstPerson = client.options.cameraType.isFirstPerson
        val shielded = if (tankProtectedBoxes.value && level != null) {
            teamPlayers(level, DungeonState.teammates).filter {
                it.gameProfile.name() in protectedTeammates && (it !== self || !firstPerson)
            }
        } else emptyList()
        if (doorTargets.isEmpty() && teammates.isEmpty() && tanks.isEmpty() && shielded.isEmpty()) return
        val players = if (teammates.isEmpty()) emptyList() else level?.players().orEmpty().filter {
            it !== self && it.isAlive && it.gameProfile.name().lowercase() in teammates
        }
        WorldRenderUtil.drawGizmos(event.context) {
            val ringColor = ARGB.opaque(tankRangeColor.value)
            for (tank in tanks) {
                val feet = tank.getPosition(event.tickDelta)
                WorldRenderUtil.emitCircle(this, feet.x, feet.y + RING_LIFT, feet.z, TankRange.RADIUS, TANK_RING_SEGMENTS, ringColor)
            }
            for (player in shielded) {
                WorldRenderUtil.emitBox(this, player.interpolatedBox(event.tickDelta, inflate = 0.05), ringColor)
            }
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
    private const val TANK_SCAN_INTERVAL = 5L
    private const val TANK_RING_SEGMENTS = 96
    private const val RING_LIFT = 0.05
    private const val HEALTH_SCAN_INTERVAL = 10L
    private const val ROOM_IDENTIFY_RETRY_TICKS = 20L
    private const val ROOM_BANNER_MS = 2_000L
    private const val ROOM_TAG = "dungeon_room_alert"
    private const val ROOM_COLOR = 0xFF55FF55.toInt()
    private const val RARE_ROOM_COLOR = 0xFFFF55FF.toInt()
    private const val MS_PER_TICK = 50L
    private const val BLOOD_ROOM = "Blood"
}
