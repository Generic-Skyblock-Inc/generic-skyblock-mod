package dev.gsm.features.dungeons.routes

import com.mojang.brigadier.builder.LiteralArgumentBuilder
import dev.gsm.GsmMod
import dev.gsm.command.GsmCommand
import dev.gsm.command.literal
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.event.SoundEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.dungeons.DungeonRoomTracker
import dev.gsm.features.dungeons.DungeonState
import dev.gsm.features.dungeons.IdentifiedRoom
import dev.gsm.features.dungeons.RoomTile
import dev.gsm.features.dungeons.SecretWaypointLogic
import dev.gsm.features.render.TeleportItems
import dev.gsm.features.render.TeleportKind
import dev.gsm.util.ClientFeedback
import dev.gsm.util.GizmoDepth
import dev.gsm.util.InputUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.nowMs
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientEntityEvents
import net.fabricmc.fabric.api.event.player.UseBlockCallback
import net.fabricmc.fabric.api.event.player.UseItemCallback
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.gizmos.GizmoPrimitives
import net.minecraft.sounds.SoundEvents
import net.minecraft.util.ARGB
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.ChestBlock
import net.minecraft.world.level.block.entity.SkullBlockEntity
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.slf4j.LoggerFactory
import java.io.IOException
import kotlin.math.floor

@GsmFeature
internal object SecretRoutes : Feature(
    "secret_routes", "Secret Routes", "records and shows a route for each room",
    Category.DUNGEONS, islands = setOf(SkyBlockIsland.CATACOMBS),
) {
    private val pathColor = group("Colors") { color("path_color", "Path", 0x55FFFF) }
    private val secretColor = group("Colors") { color("secret_color", "Secret", 0x55FF55) }
    private val warpColor = group("Colors") { color("warp_color", "Etherwarp and AOTV", 0xFFAA00) }
    private val recordColor = group("Colors") { color("record_color", "Recording", 0xFF5555) }
    private val lineWidth = group("Rendering") { slider("line_width", "Line Width", 2.0, 1.0..5.0) }
    private val labels = group("Rendering") { toggle("labels", "Step Labels", true) }
    private val recordKey = group("Keys") { keybind("record_key", "Start or Stop Recording") }
    private val undoKey = group("Keys") { keybind("undo_key", "Remove Last Recorded Step") }
    private val skipKey = group("Keys") { keybind("skip_key", "Skip Step") }
    private val resetKey = group("Keys") { keybind("reset_key", "Restart Room Route") }
    private val roomKey = group("Keys") { keybind("room_key", "Toggle Route for This Room") }

    init {
        group("Routes") {
            action("export", "Copy Routes as JSON") { exportRoutes() }
            action("import", "Import Routes from Clipboard") { importRoutes() }
            action("clear_room", "Delete Current Room Route") { clearRoom() }
        }
    }

    private const val TELEPORT_DISTANCE_SQ = 16.0
    private const val TELEPORT_USE_MS = 500L
    private const val BAT_SOUND_RANGE_SQ = 144.0
    private const val ITEM_PICKUP_RANGE_SQ = 36.0
    private const val AOTV_MARKER_RADIUS = 0.3
    private const val LABEL_BASE_SCALE = 0.035f
    private const val LABEL_MIN_SCALE = 0.32f

    private data class PendingWarp(val type: RouteStepType, val usedAt: Long)

    private class Recording(val room: IdentifiedRoom) {
        val recorder = RouteRecorder()
        var stopped = false
        var warp: PendingWarp? = null
    }

    private val logger = LoggerFactory.getLogger(SecretRoutes::class.java)
    private val store = SecretRouteStore {
        GsmPaths.default.let { it.resolveFile(it.secretRoutesFile) }
    }
    private val rooms = DungeonRoomTracker()
    private val progress = mutableMapOf<String, RouteProgress>()
    private var recording: Recording? = null
    private var lastFeet: Vec3? = null
    private var run = -1

    init {
        listen<ClientTickEvent>(GsmMod.events) { event ->
            val player = event.client.player ?: return@listen
            val level = event.client.level ?: return@listen
            if (run != DungeonState.run) {
                clearRun()
                run = DungeonState.run
                loadStore()
            }
            if (!active()) {
                clearRun()
                return@listen
            }
            rooms.update(level, player)
            val feet = player.position()
            val previousFeet = lastFeet
            lastFeet = feet
            val active = recording
            if (active == null) follow(feet)
            else if (!active.stopped) record(active, previousFeet, feet)
        }
        listen<KeyPressEvent>(GsmMod.events) { event ->
            if (event.consumed || Minecraft.getInstance().gui.screen() != null) return@listen
            when {
                InputUtil.matchesKey(recordKey.value, event.key) -> toggleRecording()
                InputUtil.matchesKey(undoKey.value, event.key) -> undoStep()
                InputUtil.matchesKey(skipKey.value, event.key) -> skipStep()
                InputUtil.matchesKey(resetKey.value, event.key) -> resetRoute()
                InputUtil.matchesKey(roomKey.value, event.key) -> toggleRoom()
                else -> return@listen
            }
            event.consume()
        }
        listen<SoundEvent>(GsmMod.events, handler = ::onSound)
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        UseBlockCallback.EVENT.register { player, level, hand, hit ->
            if (level is ClientLevel && player is LocalPlayer && hand == InteractionHand.MAIN_HAND && active()) {
                rememberWarp(player)
                onUseBlock(level, hit.blockPos)
            }
            InteractionResult.PASS
        }
        UseItemCallback.EVENT.register { player, level, hand ->
            if (level is ClientLevel && player is LocalPlayer && hand == InteractionHand.MAIN_HAND && active()) {
                rememberWarp(player)
            }
            InteractionResult.PASS
        }
        ClientEntityEvents.ENTITY_UNLOAD.register { entity, _ ->
            if (entity is ItemEntity && active()) onItemGone(entity)
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clearRun() }
    }

    override fun onDisable() = clearRun()

    private fun active(): Boolean {
        val progress = DungeonState.progress ?: return false
        return enabled && GsmMod.skyBlock.island == SkyBlockIsland.CATACOMBS && !DungeonState.runFinished && !progress.bossEntered
    }

    internal fun guidingCurrentRoom(): Boolean {
        if (!active() || run != DungeonState.run) return false
        recording?.let { return !it.stopped }
        val room = rooms.current ?: return false
        return progressFor(room)?.current != null
    }

    private fun clearRun() {
        recording?.takeUnless { it.stopped }?.let { saveRecording(it, showEmpty = false) }
        recording = null
        rooms.clear()
        progress.clear()
        lastFeet = null
    }

    @GsmCommand
    fun command(): LiteralArgumentBuilder<FabricClientCommandSource> = literal("routes", "secret routes, shows the route in the room youre in")
        .executes { result(showStatus()) }
        .then(literal("record", "starts recording a route, run it again to save").executes { result(toggleRecording()) })
        .then(literal("undo", "removes the last recorded step").executes { result(undoStep()) })
        .then(literal("skip", "skips the current step").executes { result(skipStep()) })
        .then(literal("reset", "restarts the route in this room").executes { result(resetRoute()) })
        .then(literal("toggle", "turns the route in this room on or off").executes { result(toggleRoom()) })
        .then(literal("export", "copies your routes to the clipboard").executes { result(exportRoutes()) })
        .then(literal("import", "imports routes from your clipboard").executes { result(importRoutes()) })
        .then(literal("clear", "deletes the route in this room").executes { result(clearRoom()) })

    private fun result(succeeded: Boolean) = if (succeeded) 1 else 0

    private fun message(text: String) = ClientFeedback.sendClientMessage("secret routes: ${text.lowercase()}")

    private fun fail(text: String): Boolean {
        message(text)
        return false
    }

    fun requireNoRecording() {
        require(recording == null) { "finish recording your route first" }
    }

    fun reloadRoutes() {
        store.invalidate()
        loadStore()
        progress.clear()
    }

    private fun loadStore(): Boolean {
        val error = store.load()
        if (error != null) {
            if (store.readable) logger.warn("Secret routes were corrupt, starting fresh", error)
            else logger.warn("Could not read secret routes, not saving them until they load", error)
        }
        return store.readable
    }

    private fun edit(change: (SecretRoutePack) -> SecretRoutePack): Boolean {
        if (!loadStore()) return fail("could not read the saved routes, nothing changed")
        return try {
            store.update(change)
        } catch (error: IOException) {
            logger.warn("Could not save secret routes", error)
            fail("could not save routes")
        } catch (error: IllegalArgumentException) {
            logger.warn("Could not save invalid secret routes", error)
            fail("route limits exceeded")
        }
    }

    private fun roomOrFail(): IdentifiedRoom? = rooms.current?.takeIf { active() && run == DungeonState.run } ?: run {
        fail(if (enabled) "room not identified" else "enable secret routes first")
        null
    }

    private fun showStatus(): Boolean {
        val active = recording
        val room = rooms.current
        val text = when {
            active?.stopped == true -> "unsaved route for ${active.room.name}, press record to retry"
            active != null -> "recording ${active.room.name}, ${active.recorder.recorded.size} steps"
            room == null -> "no room identified"
            else -> {
                val route = store.pack[room.name]
                val step = progress[room.name]?.let {
                    if (it.finished) "route done" else "step ${it.index + 1}/${it.route.steps.size}"
                }
                when {
                    route == null -> "${room.name}, no route"
                    !route.enabled -> "${room.name}, route off"
                    else -> listOfNotNull(room.name, "${route.steps.size} steps", step).joinToString(", ")
                }
            }
        }
        message(text)
        return true
    }

    private fun toggleRecording(): Boolean {
        val active = recording
        if (active != null) return saveRecording(active)
        val room = roomOrFail() ?: return false
        if (!loadStore()) return fail("could not read the saved routes")
        val started = Recording(room)
        lastFeet?.let { started.recorder.sample(room.frame.relativePoint(RoutePoint.of(it))) }
        recording = started
        message("recording ${room.name}, press again to save")
        return true
    }

    private fun saveRecording(active: Recording, showEmpty: Boolean = true): Boolean {
        val route = active.recorder.finish()
        if (route == null) {
            recording = null
            return if (showEmpty) fail("nothing recorded in ${active.room.name}") else false
        }
        active.stopped = true
        if (!edit { it.with(active.room.name, route) }) {
            message("press record to retry")
            return false
        }
        recording = null
        progress.remove(active.room.name)
        message("saved ${route.steps.size} steps for ${active.room.name}")
        return true
    }

    private fun undoStep(): Boolean {
        val active = recording ?: return fail("not recording")
        val removed = active.recorder.undo() ?: return fail("no steps to remove")
        message("removed ${removed.type.label} step")
        return true
    }

    private fun skipStep(): Boolean {
        val room = roomOrFail() ?: return false
        val current = progressFor(room) ?: return fail("no route for ${room.name}")
        if (!current.skip()) return fail("route already done")
        announce(current)
        return true
    }

    private fun resetRoute(): Boolean {
        val room = roomOrFail() ?: return false
        val current = progressFor(room) ?: return fail("no route for ${room.name}")
        current.reset()
        message("route restarted")
        return true
    }

    private fun toggleRoom(): Boolean {
        val room = roomOrFail() ?: return false
        if (!loadStore()) return fail("could not read the saved routes")
        val route = store.pack[room.name] ?: return fail("no route for ${room.name}")
        if (!edit { it.with(room.name, route.copy(enabled = !route.enabled)) }) return false
        progress.remove(room.name)
        message("route for ${room.name} ${if (route.enabled) "off" else "on"}")
        return true
    }

    private fun clearRoom(): Boolean {
        val room = roomOrFail() ?: return false
        if (!loadStore()) return fail("could not read the saved routes")
        if (store.pack[room.name] == null) return fail("no route for ${room.name}")
        if (!edit { it.without(room.name) }) return false
        progress.remove(room.name)
        message("deleted route for ${room.name}")
        return true
    }

    private fun exportRoutes(): Boolean {
        if (!loadStore()) return fail("could not read the saved routes")
        val pack = store.pack
        if (pack.rooms.isEmpty()) return fail("no routes to export")
        Minecraft.getInstance().keyboardHandler.clipboard = SecretRouteCodec.encode(pack)
        message("copied ${pack.rooms.size} routes")
        return true
    }

    private fun importRoutes(): Boolean {
        val imported = try {
            SecretRouteCodec.decode(Minecraft.getInstance().keyboardHandler.clipboard)
        } catch (error: IllegalArgumentException) {
            logger.debug("Clipboard did not hold secret routes", error)
            return fail("clipboard has no valid routes")
        }
        if (imported.rooms.isEmpty()) return fail("clipboard has no routes")
        if (!edit { it.merged(imported) }) return false
        imported.rooms.keys.forEach(progress::remove)
        message("imported ${imported.rooms.size} routes")
        return true
    }

    private fun progressFor(room: IdentifiedRoom): RouteProgress? {
        val route = store.pack[room.name]?.takeIf { it.enabled } ?: return null
        val existing = progress[room.name]
        if (existing != null && existing.route === route) return existing
        return RouteProgress(route).also { progress[room.name] = it }
    }

    private fun announce(current: RouteProgress) {
        val step = current.current
        ClientFeedback.sendActionbar(
            if (step == null) "route done" else "next ${step.type.label} ${current.index + 1}/${current.route.steps.size}",
        )
    }

    private fun inside(room: IdentifiedRoom, point: Vec3) =
        RoomTile.at(floor(point.x).toInt(), floor(point.z).toInt()) in room.tiles

    private fun rememberWarp(player: LocalPlayer) {
        val active = recording?.takeUnless { it.stopped } ?: return
        if (run != DungeonState.run || !inside(active.room, player.position())) return
        val kind = TeleportItems.ability(player.mainHandItem, player.isShiftKeyDown)?.kind
        val type = when (kind) {
            TeleportKind.ETHER_TRANSMISSION -> RouteStepType.ETHERWARP
            TeleportKind.INSTANT_TRANSMISSION -> RouteStepType.AOTV
            else -> return
        }
        active.warp = PendingWarp(type, nowMs())
    }

    private fun record(active: Recording, previousFeet: Vec3?, feet: Vec3) {
        val room = active.room
        if (!inside(room, feet)) {
            saveRecording(active)
            return
        }
        val relative = room.frame.relativePoint(RoutePoint.of(feet))
        if (previousFeet == null || previousFeet.distanceToSqr(feet) < TELEPORT_DISTANCE_SQ || !inside(room, previousFeet)) {
            active.recorder.sample(relative)
            return
        }
        val warp = active.warp
        active.warp = null
        if (warp == null || nowMs() - warp.usedAt !in 0..TELEPORT_USE_MS) {
            active.recorder.sample(relative)
        } else if (active.recorder.teleport(room.frame.relativePoint(RoutePoint.of(previousFeet)), relative, warp.type)) {
            ClientFeedback.sendActionbar("recorded ${warp.type.label}")
        }
    }

    private fun follow(feet: Vec3) {
        val room = rooms.current ?: return
        val current = progressFor(room) ?: return
        if (current.reach(room.frame.relativePoint(RoutePoint.of(feet)))) announce(current)
    }

    private fun onSecret(type: RouteStepType, at: Vec3) {
        if (!active() || run != DungeonState.run) return
        val active = recording
        if (active != null) {
            if (active.stopped || !inside(active.room, at)) return
            if (active.recorder.secret(type, active.room.frame.relativePoint(RoutePoint.of(at)))) {
                ClientFeedback.sendActionbar("recorded ${type.label}")
            }
            return
        }
        val room = rooms.current?.takeIf { inside(it, at) } ?: return
        val current = progressFor(room) ?: return
        if (current.collect(type, room.frame.relativePoint(RoutePoint.of(at)))) announce(current)
    }

    private fun onUseBlock(level: ClientLevel, pos: BlockPos) {
        val state = level.getBlockState(pos)
        val type = when {
            state.block is ChestBlock -> RouteStepType.CHEST
            state.`is`(Blocks.LEVER) -> RouteStepType.LEVER
            secretSkull(level, pos) -> RouteStepType.SKULL
            else -> return
        }
        onSecret(type, Vec3.atCenterOf(pos))
    }

    private fun secretSkull(level: ClientLevel, pos: BlockPos): Boolean {
        val skull = level.getBlockEntity(pos) as? SkullBlockEntity ?: return false
        return SecretWaypointLogic.skullType(skull.ownerProfile?.partialProfile()?.id?.toString()) != null
    }

    private fun onSound(event: SoundEvent) {
        val sound = event.sound
        if (sound.identifier != SoundEvents.BAT_DEATH.location()) return
        val player = Minecraft.getInstance().player ?: return
        if (player.distanceToSqr(sound.x, sound.y, sound.z) > BAT_SOUND_RANGE_SQ) return
        onSecret(RouteStepType.BAT, Vec3(sound.x, sound.y, sound.z))
    }

    private fun onItemGone(item: ItemEntity) {
        val player = Minecraft.getInstance().player ?: return
        if (player.distanceToSqr(item) > ITEM_PICKUP_RANGE_SQ) return
        if (!SecretWaypointLogic.isSecretItem(item.item.hoverName.string)) return
        onSecret(RouteStepType.ITEM, item.position())
    }

    private fun render(event: WorldRenderEvent) {
        if (!active() || run != DungeonState.run) return
        val active = recording
        if (active != null) {
            if (!active.stopped) renderRecording(event, active)
            return
        }
        val room = rooms.current ?: return
        val current = progressFor(room) ?: return
        val step = current.current ?: return
        val path = listOfNotNull(current.previous?.at) + step.path + step.at
        val camera = WorldRenderUtil.cameraPos(event.context)
        val width = lineWidth.value.toFloat()
        WorldRenderUtil.drawGizmos(event.context) {
            WorldRenderUtil.emitPolyline(this, path.map { room.frame.realPoint(it).toVec3() }, ARGB.opaque(pathColor.value), width)
        }
        WorldRenderUtil.drawGizmos(event.context, GizmoDepth.THROUGH_WALLS) {
            val box = marker(step, room)
            val color = ARGB.opaque(if (step.type.secret) secretColor.value else warpColor.value)
            WorldRenderUtil.emitBox(this, box, color, lineWidth = width)
            if (labels.value) label(this, camera, box, "${step.type.label} ${current.index + 1}/${current.route.steps.size}", color)
        }
    }

    private fun renderRecording(event: WorldRenderEvent, active: Recording) {
        val room = active.room
        val steps = active.recorder.recorded
        val color = ARGB.opaque(recordColor.value)
        val width = lineWidth.value.toFloat()
        val camera = WorldRenderUtil.cameraPos(event.context)
        val path = steps.flatMap { it.path + it.at } + active.recorder.pendingPath
        WorldRenderUtil.drawGizmos(event.context) {
            WorldRenderUtil.emitPolyline(this, path.map { room.frame.realPoint(it).toVec3() }, color, width)
            steps.forEachIndexed { index, step ->
                val box = marker(step, room)
                WorldRenderUtil.emitBox(this, box, color, lineWidth = width)
                if (labels.value) label(this, camera, box, "${index + 1} ${step.type.label}", color)
            }
        }
    }

    private fun marker(step: RouteStep, room: IdentifiedRoom): AABB {
        val real = room.frame.realPoint(step.at).toVec3()
        return when (step.type) {
            RouteStepType.AOTV -> AABB(real.x, real.y, real.z, real.x, real.y, real.z).inflate(AOTV_MARKER_RADIUS)
            RouteStepType.ETHERWARP -> AABB(BlockPos.containing(real.x, real.y - 0.5, real.z))
            else -> AABB(BlockPos.containing(real))
        }
    }

    private fun label(primitives: GizmoPrimitives, camera: Vec3, box: AABB, text: String, color: Int) {
        val center = box.center
        WorldRenderUtil.emitDistanceText(
            primitives, camera, center.x, box.maxY + 0.5, center.z, text, color,
            baseScale = LABEL_BASE_SCALE, minScale = LABEL_MIN_SCALE,
        )
    }
}
