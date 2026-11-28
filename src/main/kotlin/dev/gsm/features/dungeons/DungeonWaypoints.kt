package dev.gsm.features.dungeons

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.InputUtil
import dev.gsm.util.WorldRenderUtil
import net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument
import net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.fabricmc.fabric.api.event.player.UseBlockCallback
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.util.ARGB
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Path

internal object DungeonWaypoints : Feature(
    "dungeon_waypoints", "Dungeon Waypoints", "your own waypoints saved per room",
    Category.DUNGEONS, islands = setOf(SkyBlockIsland.CATACOMBS),
) {
    private val placeType = group("Placing") {
        dropdown("type", "Waypoint type", DungeonWaypointType.entries.map { it.label }, DungeonWaypointType.NORMAL.label)
    }
    private val placeFilled = group("Placing") { toggle("filled", "Filled") }
    private val placeDepth = group("Placing") { toggle("depth", "Hide behind walls") }
    private val typeColors = group("Colors") {
        mapOf(
            DungeonWaypointType.NORMAL to color("normal_color", "Normal", 0xFF5555),
            DungeonWaypointType.SECRET to color("secret_color", "Secret", 0x5555FF),
            DungeonWaypointType.ETHERWARP to color("etherwarp_color", "Etherwarp", 0xFFAA00),
        )
    }
    private val editKey = group("Keys") { keybind("edit_key", "Toggle edit mode") }
    private val addKey = group("Keys") { keybind("add_key", "Add waypoint") }
    private val removeKey = group("Keys") { keybind("remove_key", "Remove nearest waypoint") }
    private val labels = group("Rendering") { toggle("labels", "Labels", true) }
    private val hideUsed = group("Rendering") { toggle("hide_used", "Hide used secret and etherwarp waypoints", true) }

    init {
        group("Pack") {
            action("export", "Copy pack to clipboard") { exportPack(asJson = false) }
            action("export_json", "Copy pack as JSON") { exportPack(asJson = true) }
            action("import", "Import pack from clipboard") { importPack() }
            action("clear_room", "Clear current room") { clearRoom() }
        }
    }

    private const val IDENTIFY_INTERVAL = 20L
    private const val TARGET_RANGE = 64.0
    private const val TELEPORT_DISTANCE_SQ = 16.0
    private const val LANDING_DISTANCE_SQ = 2.25
    private const val FILL_ALPHA = 0x40
    private const val PICK_RANGE = 5
    private val unitShape = AABB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)

    private data class UsedWaypoint(val room: String, val pos: RoomPos)

    private val logger = LoggerFactory.getLogger(DungeonWaypoints::class.java)
    private val storePath: Path by lazy { FabricLoader.getInstance().configDir.resolve("gsm/dungeon-waypoints.json") }
    private val store by lazy { DungeonWaypointStore(storePath) }
    private val rooms = mutableMapOf<RoomTile, IdentifiedRoom>()
    private val used = mutableSetOf<UsedWaypoint>()
    private var current: IdentifiedRoom? = null
    private var currentTile: RoomTile? = null
    private var nextIdentifyAt = 0L
    private var tick = 0L
    private var run = -1
    private var lastFeet: Vec3? = null
    private var editMode = false

    init {
        listen<ClientTickEvent>(GsmMod.events) { event ->
            val player = event.client.player ?: return@listen
            val level = event.client.level ?: return@listen
            if (run != DungeonState.run) {
                clearRun()
                run = DungeonState.run
                loadStore()
            }
            tick++
            track(level, player)
            detectEtherwarp(player)
        }
        listen<KeyPressEvent>(GsmMod.events) { event ->
            if (event.consumed || Minecraft.getInstance().gui.screen() != null) return@listen
            when {
                InputUtil.matchesKey(editKey.value, event.key) -> toggleEditMode()
                InputUtil.matchesKey(addKey.value, event.key) -> addWaypoint(null)
                InputUtil.matchesKey(removeKey.value, event.key) -> removeNearest()
                else -> return@listen
            }
            event.consume()
        }
        UseBlockCallback.EVENT.register { player, level, hand, hit ->
            if (level is ClientLevel && player is LocalPlayer && hand == InteractionHand.MAIN_HAND && active()) {
                onUseBlock(hit.blockPos)
            }
            InteractionResult.PASS
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clearRun() }
    }

    override fun onDisable() = clearRun()

    private fun active() = enabled && GsmMod.skyBlock.island == SkyBlockIsland.CATACOMBS

    private fun clearRun() {
        rooms.clear()
        used.clear()
        current = null
        currentTile = null
        nextIdentifyAt = 0
        tick = 0
        lastFeet = null
        editMode = false
    }

    fun command(): LiteralArgumentBuilder<FabricClientCommandSource> {
        val types = literal("type")
        for (type in DungeonWaypointType.entries) {
            types.then(literal(type.name.lowercase()).executes { result(selectType(type)) })
        }
        return literal("dwp")
            .executes { result(showStatus()) }
            .then(literal("edit").executes { result(toggleEditMode()) })
            .then(literal("add")
                .executes { result(addWaypoint(null)) }
                .then(argument("label", StringArgumentType.greedyString()).executes {
                    result(addWaypoint(StringArgumentType.getString(it, "label")))
                }))
            .then(literal("remove").executes { result(removeNearest()) })
            .then(literal("label")
                .executes { result(labelNearest(null)) }
                .then(argument("text", StringArgumentType.greedyString()).executes {
                    result(labelNearest(StringArgumentType.getString(it, "text")))
                }))
            .then(types)
            .then(literal("export")
                .executes { result(exportPack(asJson = false)) }
                .then(literal("json").executes { result(exportPack(asJson = true)) }))
            .then(literal("import").executes { result(importPack()) })
            .then(literal("clear").executes { result(clearRoom()) })
    }

    private fun result(succeeded: Boolean) = if (succeeded) 1 else 0

    private fun message(text: String) = ClientFeedback.sendClientMessage("Dungeon Waypoints: $text")

    private fun fail(text: String): Boolean {
        message(text)
        return false
    }

    private fun showStatus(): Boolean {
        val room = current
        val where = room?.let { "${it.name}, ${store.pack.inRoom(it.name).size} waypoints" } ?: "no room identified"
        message("edit mode ${if (editMode) "on" else "off"} · placing ${selectedType().label} · $where")
        return true
    }

    private fun toggleEditMode(): Boolean {
        editMode = !editMode
        message("edit mode ${if (editMode) "on" else "off"}")
        return true
    }

    private fun selectType(type: DungeonWaypointType): Boolean {
        placeType.value = type.label
        message("placing ${type.label} waypoints")
        return true
    }

    private fun selectedType() = DungeonWaypointType.entries.first { it.label == placeType.value }

    private fun track(level: ClientLevel, player: LocalPlayer) {
        if (DungeonState.progress?.bossEntered == true) {
            current = null
            return
        }
        val tile = RoomTile.at(player.blockX, player.blockZ)
        if (tile != currentTile) {
            currentTile = tile
            current = rooms[tile]
            nextIdentifyAt = tick
        }
        if (current != null || tick < nextIdentifyAt) return
        nextIdentifyAt = tick + IDENTIFY_INTERVAL
        val room = identify(level, tile) ?: return
        room.tiles.forEach { rooms[it] = room }
        current = room
    }

    private fun identify(level: ClientLevel, tile: RoomTile): IdentifiedRoom? = DungeonWaypointLogic.identify(
        tile,
        DungeonRoomCatalog.bundled,
        coreAt = { column -> RoomIdentity.roomCore { y -> blockId(level, BlockPos(column.centerX, y, column.centerZ)) } },
        isClay = { level.getBlockState(BlockPos(it.x, it.y, it.z)).`is`(Blocks.DYED_TERRACOTTA.blue()) },
    )

    private fun blockId(level: ClientLevel, pos: BlockPos): String =
        BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).block).toString()

    private fun loadStore(): Boolean {
        val error = store.load()
        if (error != null) {
            if (store.readable) logger.warn("Dungeon waypoints were corrupt, starting fresh", error)
            else logger.warn("Could not read dungeon waypoints, not saving them until they load", error)
        }
        return store.readable
    }

    private fun edit(change: (DungeonWaypointPack) -> DungeonWaypointPack): Boolean {
        if (!loadStore()) return fail("could not read the saved waypoints, nothing changed")
        return try {
            store.update(change)
        } catch (error: IOException) {
            logger.warn("Could not save dungeon waypoints", error)
            fail("could not save waypoints")
        }
    }

    private fun targetBlock(): BlockPos? {
        val client = Minecraft.getInstance()
        val player = client.player ?: return null
        val hit = (client.hitResult as? BlockHitResult)?.takeIf { it.type == HitResult.Type.BLOCK }
            ?: (player.pick(TARGET_RANGE, 1f, false) as? BlockHitResult)?.takeIf { it.type == HitResult.Type.BLOCK }
        return hit?.blockPos
    }

    private fun roomOrFail(): IdentifiedRoom? = current ?: run {
        fail(if (enabled) "not in an identified dungeon room" else "enable Dungeon Waypoints first")
        null
    }

    private fun addWaypoint(title: String?): Boolean {
        val room = roomOrFail() ?: return false
        val target = targetBlock() ?: return fail("look at a block to place a waypoint")
        val waypoint = createWaypoint(room, target, title?.trim()?.takeIf { it.isNotEmpty() })
        if (!edit { it.with(room.name, waypoint) }) return false
        message("added ${waypoint.type.label} waypoint${waypoint.title?.let { " \"$it\"" }.orEmpty()} in ${room.name}")
        return true
    }

    private fun createWaypoint(room: IdentifiedRoom, target: BlockPos, title: String?): DungeonWaypoint {
        val type = selectedType()
        return DungeonWaypoint(
            pos = room.frame.relative(RoomPos(target.x, target.y, target.z)),
            argb = ARGB.opaque(typeColors.getValue(type).value),
            filled = placeFilled.value,
            depth = placeDepth.value,
            shape = room.frame.relativeShape(blockShape(target)),
            title = title,
            type = type,
        )
    }

    private fun blockShape(pos: BlockPos): AABB {
        val level = Minecraft.getInstance().level ?: return unitShape
        val shape = level.getBlockState(pos).getShape(level, pos)
        return if (shape.isEmpty) unitShape else shape.bounds()
    }

    private fun nearestOrFail(room: IdentifiedRoom): DungeonWaypoint? {
        if (store.pack.inRoom(room.name).isEmpty()) {
            fail("no waypoints in ${room.name}")
            return null
        }
        val anchor = targetBlock() ?: Minecraft.getInstance().player?.blockPosition() ?: return null
        val relative = room.frame.relative(RoomPos(anchor.x, anchor.y, anchor.z))
        val waypoint = store.pack.nearestWithin(room.name, relative, PICK_RANGE)
        if (waypoint == null) fail("no waypoint within $PICK_RANGE blocks, look closer to one")
        return waypoint
    }

    private fun removeNearest(): Boolean {
        val room = roomOrFail() ?: return false
        loadStore()
        val waypoint = nearestOrFail(room) ?: return false
        if (!edit { it.without(room.name, waypoint.pos) }) return false
        message("removed ${waypoint.type.label} waypoint in ${room.name}")
        return true
    }

    private fun labelNearest(title: String?): Boolean {
        val room = roomOrFail() ?: return false
        loadStore()
        val waypoint = nearestOrFail(room) ?: return false
        val label = title?.trim()?.takeIf { it.isNotEmpty() }
        if (!edit { it.with(room.name, waypoint.copy(title = label)) }) return false
        message(if (label == null) "label removed" else "label set to \"$label\"")
        return true
    }

    private fun clearRoom(): Boolean {
        val room = roomOrFail() ?: return false
        loadStore()
        val count = store.pack.inRoom(room.name).size
        if (count == 0) return fail("no waypoints in ${room.name}")
        if (!edit { it.cleared(room.name) }) return false
        message("removed $count waypoints in ${room.name}")
        return true
    }

    private fun exportPack(asJson: Boolean): Boolean {
        if (!loadStore()) return fail("could not read the saved waypoints")
        val pack = store.pack
        if (pack.size == 0) return fail("no waypoints to export")
        Minecraft.getInstance().keyboardHandler.clipboard =
            if (asJson) DungeonWaypointCodec.encodeJson(pack) else DungeonWaypointCodec.export(pack)
        message("copied ${pack.size} waypoints in ${pack.rooms.size} rooms")
        return true
    }

    private fun importPack(): Boolean {
        val imported = try {
            DungeonWaypointCodec.import(Minecraft.getInstance().keyboardHandler.clipboard)
        } catch (error: WaypointLimitExceeded) {
            return fail("clipboard pack has more than ${error.limit} waypoints, not imported")
        } catch (error: IllegalArgumentException) {
            logger.debug("Clipboard did not hold a dungeon waypoint pack", error)
            return fail("clipboard has no valid waypoint pack")
        }
        if (imported.size == 0) return fail("clipboard pack has no waypoints")
        if (!edit { it.merged(imported) }) return false
        message("imported ${imported.size} waypoints in ${imported.rooms.size} rooms")
        return true
    }

    private fun onUseBlock(pos: BlockPos) {
        val room = current ?: return
        val relative = room.frame.relative(RoomPos(pos.x, pos.y, pos.z))
        val existing = store.pack.at(room.name, relative)
        if (!editMode) {
            if (existing?.type == DungeonWaypointType.SECRET) used += UsedWaypoint(room.name, relative)
            return
        }
        if (existing != null) {
            if (edit { it.without(room.name, relative) }) message("removed ${existing.type.label} waypoint")
            return
        }
        val waypoint = createWaypoint(room, pos, null)
        if (edit { it.with(room.name, waypoint) }) message("added ${waypoint.type.label} waypoint in ${room.name}")
    }

    private fun detectEtherwarp(player: LocalPlayer) {
        val feet = player.position()
        val previous = lastFeet
        lastFeet = feet
        val room = current ?: return
        if (previous == null || previous.distanceToSqr(feet) < TELEPORT_DISTANCE_SQ) return
        for (waypoint in store.pack.inRoom(room.name)) {
            if (waypoint.type != DungeonWaypointType.ETHERWARP) continue
            val real = room.frame.real(waypoint.pos)
            if (Vec3(real.x + 0.5, real.y + 1.0, real.z + 0.5).distanceToSqr(feet) <= LANDING_DISTANCE_SQ) {
                used += UsedWaypoint(room.name, waypoint.pos)
            }
        }
    }

    private fun render(event: WorldRenderEvent) {
        val room = current ?: return
        val visible = store.pack.inRoom(room.name).filter {
            ARGB.alpha(it.argb) > 0 && !(hideUsed.value && UsedWaypoint(room.name, it.pos) in used)
        }
        val preview = if (editMode) targetBlock() else null
        if (visible.isEmpty() && preview == null) return
        val camera = WorldRenderUtil.cameraPos(event.context)
        for ((depth, group) in visible.groupBy { it.depth }) {
            WorldRenderUtil.drawGizmos(event.context, throughWalls = !depth) {
                for (waypoint in group) {
                    val real = room.frame.real(waypoint.pos)
                    val box = room.frame.realShape(waypoint.shape).move(real.x.toDouble(), real.y.toDouble(), real.z.toDouble())
                    val stroke = ARGB.opaque(waypoint.argb)
                    WorldRenderUtil.emitBox(this, box, stroke, if (waypoint.filled) ColorUtil.withAlpha(stroke, FILL_ALPHA) else 0)
                    val title = waypoint.title
                    if (labels.value && title != null) {
                        val center = box.center
                        WorldRenderUtil.emitDistanceText(this, camera, center.x, box.maxY + 0.5, center.z, title, stroke)
                    }
                }
            }
        }
        if (preview != null) {
            val color = ARGB.opaque(typeColors.getValue(selectedType()).value)
            WorldRenderUtil.drawGizmos(event.context, throughWalls = true) {
                WorldRenderUtil.emitBox(this, blockShape(preview).move(preview.x.toDouble(), preview.y.toDouble(), preview.z.toDouble()), color)
            }
        }
    }
}
