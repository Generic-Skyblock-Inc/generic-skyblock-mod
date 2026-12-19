package dev.gsm.features.dungeons

import dev.gsm.CoreShutdown
import net.minecraft.commands.SharedSuggestionProvider
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import dev.gsm.GsmMod
import dev.gsm.command.GsmCommand
import dev.gsm.command.literal
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.BlockUpdateEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ItemUseEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.event.ServerTeleportEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.render.TeleportItems
import dev.gsm.features.render.TeleportKind
import dev.gsm.features.render.TeleportUseWindow
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.GizmoDepth
import dev.gsm.util.InputUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.nowMs
import net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientEntityEvents
import net.fabricmc.fabric.api.event.player.UseBlockCallback
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.util.ARGB
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.ambient.Bat
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.level.block.ChestBlock
import net.minecraft.world.level.block.state.properties.ChestType
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import org.slf4j.LoggerFactory
import java.io.IOException
import java.util.concurrent.CompletableFuture

@GsmFeature
internal object DungeonWaypoints : Feature(
    "dungeon_waypoints", "Dungeon Waypoints", "your own waypoints saved per room",
    Category.DUNGEONS, islands = setOf(SkyBlockIsland.CATACOMBS),
) {
    private val placeType = group("Placing") {
        dropdown("type", "Waypoint Type", DungeonWaypointType.entries.map { it.label }, DungeonWaypointType.NORMAL.label)
    }
    private val placeFilled = group("Placing") { toggle("filled", "Filled") }
    private val typeColors = group("Colors") {
        mapOf(
            DungeonWaypointType.NORMAL to color("normal_color", "Normal", 0xFF5555),
            DungeonWaypointType.SECRET to color("secret_color", "Secret", 0x5555FF),
            DungeonWaypointType.ETHERWARP to color("etherwarp_color", "Etherwarp", 0xFFAA00),
            DungeonWaypointType.MOVE to color("move_color", "Move", 0x55FF55),
            DungeonWaypointType.LOOK to color("look_color", "Look", 0x55FFFF),
            DungeonWaypointType.BLOCK to color("block_color", "Block", 0xFF55FF),
            DungeonWaypointType.NONE to color("none_color", "None", 0xFFFFFF),
            DungeonWaypointType.AOTV to color("aotv_color", "AOTV", 0x9955FF),
            DungeonWaypointType.PEARL to color("pearl_color", "Pearl", 0x00CC99),
            DungeonWaypointType.SUPERBOOM to color("superboom_color", "Superboom", 0xFF3388),
            DungeonWaypointType.STONK to color("stonk_color", "Stonk", 0xAADD33),
            DungeonWaypointType.ENTRANCE to color("entrance_color", "Entrance", 0x3399FF),
            DungeonWaypointType.PRINCE to color("prince_color", "Prince", 0xFFFF55),
        )
    }
    private val editKey = group("Keys") { keybind("edit_key", "Toggle Edit Mode") }
    private val addKey = group("Keys") { keybind("add_key", "Add Waypoint") }
    private val removeKey = group("Keys") { keybind("remove_key", "Remove Nearest Waypoint") }
    private val cycleKey = group("Keys") { keybind("cycle_key", "Cycle Waypoint Type") }
    private val shownTypes = group("Rendering") {
        multiSelect(
            "shown_types",
            "Shown Types",
            DungeonWaypointType.entries.map { it.label },
            DungeonWaypointType.entries.map { it.label }.toSet(),
        )
    }
    private val labels = group("Rendering") { toggle("labels", "Labels", true) }
    private val hideUsed = group("Rendering") { toggle("hide_used", "Hide Used Secret and Etherwarp Waypoints", true) }
    private val labelScale = group("Rendering") { slider("label_scale", "Label Size", 1.0, 0.5..3.0, visibleWhen = { labels.value }) }
    private val editHud = group("Rendering") {
        hud("edit_hud", "Edit Mode HUD", HudBounds(x = 8f, y = 260f), listOf("dwp edit: Normal (Admin)", "pack: default (4)"))
    }

    init {
        CoreShutdown.onStop(DungeonWaypointUrlLoader::close)
        group("Pack") {
            action("export", "Copy Pack to Clipboard") { exportPack(asJson = false) }
            action("export_json", "Copy Pack as JSON") { exportPack(asJson = true) }
            action("import", "Import Pack from Clipboard") { importPack() }
            action("clear_room", "Clear Current Room") { clearRoom() }
        }
    }

    private const val TARGET_RANGE = 64.0
    private const val TELEPORT_DISTANCE_SQ = 16.0
    private const val LANDING_DISTANCE_SQ = 2.25
    private const val FILL_ALPHA = 0x40
    private const val PICK_RANGE = 5
    private const val LABEL_BASE_SCALE = 0.035f
    private const val LABEL_MIN_SCALE = 0.32f
    private val unitShape = AABB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)

    private data class UsedWaypoint(val room: String, val pos: RoomPos)

    private val logger = LoggerFactory.getLogger(DungeonWaypoints::class.java)
    private val store = DungeonWaypointStore {
        GsmPaths.default.let { it.resolveFile(it.dungeonWaypointsFile) }
    }
    private val rooms = DungeonRoomTracker()
    private val used = mutableSetOf<UsedWaypoint>()
    private val etherwarpWindow = TeleportUseWindow(400L)
    private val current get() = rooms.current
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
            rooms.update(level, player)
            detectEtherwarp(player)
        }
        listen<ItemUseEvent>(GsmMod.events) { event ->
            if (!active() || event.hand != InteractionHand.MAIN_HAND) return@listen
            val ability = TeleportItems.ability(event.player.mainHandItem, event.player.isShiftKeyDown) ?: return@listen
            if (ability.kind == TeleportKind.ETHER_TRANSMISSION || ability.kind == TeleportKind.INSTANT_TRANSMISSION) {
                etherwarpWindow.use(nowMs())
            }
        }
        listen<ServerTeleportEvent>(GsmMod.events) { event ->
            if (!active()) return@listen
            val player = Minecraft.getInstance().player ?: return@listen
            val to = event.resolvedPosition(player.position())
            val distSq = player.position().distanceToSqr(to)
            if (etherwarpWindow.consume(nowMs()) || distSq >= TELEPORT_DISTANCE_SQ) {
                markEtherwarpLanding(to)
            }
        }
        listen<BlockUpdateEvent>(GsmMod.events) { event ->
            if (!active() || event.oldState.isAir || !event.newState.isAir) return@listen
            val room = current ?: return@listen
            val relative = room.frame.relative(RoomPos(event.pos.x, event.pos.y, event.pos.z))
            val existing = store.pack.at(room.name, relative) ?: return@listen
            if (!isShown(existing.type)) return@listen
            if (existing.type == DungeonWaypointType.SECRET || existing.type == DungeonWaypointType.BLOCK) {
                used += UsedWaypoint(room.name, relative)
            }
        }
        ClientEntityEvents.ENTITY_UNLOAD.register { entity, _ ->
            if (!active()) return@register
            val room = current ?: return@register
            val player = Minecraft.getInstance().player ?: return@register
            val maxPlayerDistSq = when (entity) {
                is ItemEntity -> 36.0
                is Bat -> 144.0
                else -> return@register
            }
            if (entity.distanceToSqr(player) > maxPlayerDistSq) return@register
            val entityPos = entity.blockPosition()
            val rel = room.frame.relative(RoomPos(entityPos.x, entityPos.y, entityPos.z))
            val nearest = store.pack.nearestWithin(room.name, rel, 4) { it.type == DungeonWaypointType.SECRET && isShown(it.type) }
            if (nearest != null) {
                used += UsedWaypoint(room.name, nearest.pos)
            }
        }
        listen<KeyPressEvent>(GsmMod.events) { event ->
            if (event.consumed || Minecraft.getInstance().gui.screen() != null) return@listen
            when {
                InputUtil.matchesKey(editKey.value, event.key) -> toggleEditMode()
                InputUtil.matchesKey(addKey.value, event.key) -> addWaypoint(null)
                InputUtil.matchesKey(removeKey.value, event.key) -> removeNearest()
                InputUtil.matchesKey(cycleKey.value, event.key) -> selectType(nextType(selectedType()))
                else -> return@listen
            }
            event.consume()
        }
        UseBlockCallback.EVENT.register { player, level, hand, hit ->
            if (level is ClientLevel && player is LocalPlayer && hand == InteractionHand.MAIN_HAND && active()) {
                onUseBlock(level, hit.blockPos)
            }
            InteractionResult.PASS
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clearRun() }
        HudManager.registerLineHud(this, editHud, preview = ::editHudPreview, lines = ::editHudLines)
    }

    override fun onDisable() = clearRun()

    private fun active() = enabled && GsmMod.skyBlock.island == SkyBlockIsland.CATACOMBS

    private fun clearRun() {
        rooms.clear()
        used.clear()
        etherwarpWindow.clear()
        lastFeet = null
        editMode = false
    }

    @GsmCommand
    fun command(): LiteralArgumentBuilder<FabricClientCommandSource> {
        val types = literal("type", "picks the waypoint type you place")
        for (type in DungeonWaypointType.entries) {
            types.then(literal(type.name.lowercase(), "places ${type.label.lowercase()} waypoints").executes { result(selectType(type)) })
        }
        fun savedPack() = argument("name", StringArgumentType.word())
            .suggests { _, builder -> SharedSuggestionProvider.suggest(savedPackNames(), builder) }
        val packs = literal("pack", "waypoint packs, one is active at a time")
            .then(literal("list", "lists your packs").executes { result(listPacks()) })
            .then(literal("select", "switches to a pack").then(savedPack().executes {
                result(selectPack(StringArgumentType.getString(it, "name")))
            }))
            .then(literal("create", "makes a new pack and switches to it").then(argument("name", StringArgumentType.word()).executes {
                result(createPack(StringArgumentType.getString(it, "name")))
            }))
            .then(literal("delete", "deletes a pack").then(savedPack().executes {
                result(deletePack(StringArgumentType.getString(it, "name")))
            }))
        return literal("dwp", "dungeon waypoints, shows edit mode and the room youre in")
            .executes { result(showStatus()) }
            .then(literal("edit", "turns edit mode on or off").executes { result(toggleEditMode()) })
            .then(literal("undo", "undoes the last waypoint edit").executes { result(undoEdit()) })
            .then(literal("add", "adds a waypoint on the block youre looking at")
                .executes { result(addWaypoint(null)) }
                .then(argument("label", StringArgumentType.greedyString()).executes {
                    result(addWaypoint(StringArgumentType.getString(it, "label")))
                }))
            .then(literal("remove", "removes the nearest waypoint").executes { result(removeNearest()) })
            .then(literal("label", "labels the nearest waypoint, no text removes the label")
                .executes { result(labelNearest(null)) }
                .then(argument("text", StringArgumentType.greedyString()).executes {
                    result(labelNearest(StringArgumentType.getString(it, "text")))
                }))
            .then(types)
            .then(packs)
            .then(literal("export", "copies the active pack to your clipboard")
                .executes { result(exportPack(asJson = false)) }
                .then(literal("json", "copies the active pack as json").executes { result(exportPack(asJson = true)) }))
            .then(literal("import", "imports a pack from your clipboard or a url")
                .executes { result(importPack()) }
                .then(argument("url", StringArgumentType.greedyString()).executes {
                    result(importUrl(StringArgumentType.getString(it, "url")))
                }))
            .then(literal("clear", "removes every waypoint in this room").executes { result(clearRoom()) })
    }

    private fun savedPackNames(): List<String> = if (store.load() == null) store.packNames else emptyList()

    private fun result(succeeded: Boolean) = if (succeeded) 1 else 0

    private fun message(text: String) = ClientFeedback.sendClientMessage("dungeon waypoints: $text")

    private fun fail(text: String): Boolean {
        message(text)
        return false
    }

    private fun isShown(type: DungeonWaypointType): Boolean = type.label in shownTypes.value

    private fun showStatus(): Boolean {
        val room = current
        val where = room?.let {
            val roomWaypoints = store.pack.inRoom(it.name)
            val count = if (editMode) roomWaypoints.size else roomWaypoints.count { wp -> isShown(wp.type) }
            "${it.name}, $count waypoints"
        } ?: "no room identified"
        message("edit mode ${if (editMode) "on" else "off"}, placing ${selectedType().label}, $where")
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

    private fun nextType(type: DungeonWaypointType) = type.next()

    private fun selectedType() = DungeonWaypointType.entries.first { it.label == placeType.value }

    fun reloadWaypoints() {
        store.invalidate()
        loadStore()
        used.clear()
    }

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
            depth = true,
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
        val eligible = store.pack.inRoom(room.name).filter { editMode || isShown(it.type) }
        if (eligible.isEmpty()) {
            fail("no waypoints in ${room.name}")
            return null
        }
        val anchor = targetBlock() ?: Minecraft.getInstance().player?.blockPosition() ?: return null
        val relative = room.frame.relative(RoomPos(anchor.x, anchor.y, anchor.z))
        val waypoint = store.pack.nearestWithin(room.name, relative, PICK_RANGE) { editMode || isShown(it.type) }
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

    private fun importUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return importPack()
        message("downloading waypoints...")
        CompletableFuture.supplyAsync {
            val body = DungeonWaypointUrlLoader.fetchText(trimmed)
            DungeonWaypointCodec.import(body)
        }.whenComplete { imported, error ->
            Minecraft.getInstance().execute {
                if (error != null) {
                    val cause = error.cause ?: error
                    fail(cause.message?.lowercase() ?: "failed to import from url")
                    return@execute
                }
                if (imported == null || imported.size == 0) {
                    fail("url pack has no waypoints")
                    return@execute
                }
                if (edit { it.merged(imported) }) {
                    message("imported ${imported.size} waypoints in ${imported.rooms.size} rooms")
                }
            }
        }
        return true
    }

    private fun undoEdit(): Boolean {
        if (!loadStore()) return fail("could not read saved waypoints")
        return try {
            if (!store.undo()) return fail("nothing to undo")
            message("undid last waypoint edit")
            true
        } catch (error: IOException) {
            logger.warn("Could not save dungeon waypoints", error)
            fail("could not save waypoints")
        }
    }

    private fun listPacks(): Boolean {
        if (!loadStore()) return fail("could not read saved waypoints")
        val list = store.packNames.joinToString(", ") { name ->
            if (name == store.activePackName) "$name*" else name
        }
        message("packs: $list")
        return true
    }

    private fun selectPack(name: String): Boolean {
        if (!loadStore()) return fail("could not read saved waypoints")
        return try {
            if (!store.selectPack(name)) return fail("unknown pack $name")
            used.clear()
            message("switched to pack ${store.activePackName}")
            true
        } catch (error: IOException) {
            fail("could not save waypoints")
        }
    }

    private fun createPack(name: String): Boolean {
        if (!loadStore()) return fail("could not read saved waypoints")
        return try {
            if (!store.createPack(name)) return fail("invalid or existing pack $name")
            used.clear()
            message("created pack ${store.activePackName}")
            true
        } catch (error: IOException) {
            fail("could not save waypoints")
        }
    }

    private fun deletePack(name: String): Boolean {
        if (!loadStore()) return fail("could not read saved waypoints")
        return try {
            if (!store.deletePack(name)) return fail("cannot delete pack $name")
            used.clear()
            message("deleted pack $name, active: ${store.activePackName}")
            true
        } catch (error: IOException) {
            fail("could not save waypoints")
        }
    }

    private fun editHudLines(): List<HudLine> {
        if (!editMode) return emptyList()
        val room = current
        val roomLabel = room?.name ?: "unknown room"
        val roomCount = room?.let { store.pack.inRoom(it.name).size } ?: 0
        return listOf(
            HudText.line("dwp edit", "${selectedType().label} ($roomLabel)", HudText.WARN),
            HudText.line("pack", "${store.activePackName} ($roomCount)", HudText.AQUA),
        )
    }

    private fun editHudPreview(): List<HudLine> = listOf(
        HudText.line("dwp edit", "Normal (Admin)", HudText.WARN),
        HudText.line("pack", "default (4)", HudText.AQUA),
    )

    private fun onUseBlock(level: ClientLevel, pos: BlockPos) {
        val room = current ?: return
        val relative = room.frame.relative(RoomPos(pos.x, pos.y, pos.z))
        val existing = store.pack.at(room.name, relative)
        if (!editMode) {
            if (existing?.type == DungeonWaypointType.SECRET && isShown(existing.type)) used += UsedWaypoint(room.name, relative)
            val state = level.getBlockState(pos)
            if (state.block is ChestBlock && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
                val other = pos.relative(ChestBlock.getConnectedDirection(state))
                val otherRel = room.frame.relative(RoomPos(other.x, other.y, other.z))
                val otherWp = store.pack.at(room.name, otherRel)
                if (otherWp?.type == DungeonWaypointType.SECRET && isShown(otherWp.type)) {
                    used += UsedWaypoint(room.name, otherRel)
                }
            }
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
        if (previous == null || previous.distanceToSqr(feet) < TELEPORT_DISTANCE_SQ) return
        markEtherwarpLanding(feet)
    }

    private fun markEtherwarpLanding(feet: Vec3) {
        val room = current ?: return
        for (waypoint in store.pack.inRoom(room.name)) {
            if (!waypoint.type.isTeleport || !isShown(waypoint.type)) continue
            val real = room.frame.real(waypoint.pos)
            if (Vec3(real.x + 0.5, real.y + 1.0, real.z + 0.5).distanceToSqr(feet) <= LANDING_DISTANCE_SQ) {
                used += UsedWaypoint(room.name, waypoint.pos)
            }
        }
    }

    private fun render(event: WorldRenderEvent) {
        val room = current ?: return
        val visible = DungeonWaypointLogic.visibleWaypoints(
            waypoints = store.pack.inRoom(room.name),
            shownLabels = shownTypes.value,
            editMode = editMode,
            hideUsed = hideUsed.value,
            isUsed = { UsedWaypoint(room.name, it.pos) in used },
        )
        val preview = if (editMode) targetBlock() else null
        if (visible.isEmpty() && preview == null) return
        val camera = WorldRenderUtil.cameraPos(event.context)
        WorldRenderUtil.drawGizmos(event.context, GizmoDepth.THROUGH_WALLS) {
            for (waypoint in visible) {
                val real = room.frame.real(waypoint.pos)
                val box = room.frame.realShape(waypoint.shape).move(real.x.toDouble(), real.y.toDouble(), real.z.toDouble())
                val stroke = ARGB.opaque(waypoint.argb)
                WorldRenderUtil.emitBox(this, box, stroke, if (waypoint.filled) ColorUtil.withAlpha(stroke, FILL_ALPHA) else 0)
                val title = waypoint.title
                if (labels.value && title != null) {
                    val center = box.center
                    val scale = labelScale.value.toFloat()
                    WorldRenderUtil.emitDistanceText(
                        this, camera, center.x, box.maxY + 0.5, center.z, title, stroke,
                        baseScale = LABEL_BASE_SCALE * scale, minScale = LABEL_MIN_SCALE * scale,
                    )
                }
            }
        }
        if (preview != null) {
            val color = ARGB.opaque(typeColors.getValue(selectedType()).value)
            WorldRenderUtil.drawGizmos(event.context) {
                WorldRenderUtil.emitBox(this, blockShape(preview).move(preview.x.toDouble(), preview.y.toDouble(), preview.z.toDouble()), color)
            }
        }
    }
}
