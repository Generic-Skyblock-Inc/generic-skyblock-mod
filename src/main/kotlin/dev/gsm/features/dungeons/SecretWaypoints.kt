package dev.gsm.features.dungeons

import dev.gsm.CoreShutdown
import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.SkullTextures
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.dungeons.SecretWaypointLogic.CollectedSecrets
import dev.gsm.features.dungeons.SecretWaypointLogic.SecretRoom
import dev.gsm.features.dungeons.SecretWaypointLogic.SecretType
import dev.gsm.features.dungeons.run.IdentifiedRoomTracker
import dev.gsm.features.dungeons.run.LevelRoomIdentifier
import dev.gsm.features.render.FairySoulsLogic
import dev.gsm.util.ColorUtil
import dev.gsm.util.GizmoDepth
import dev.gsm.util.SortedMapStore
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.interpolatedBox
import kotlinx.serialization.builtins.ListSerializer
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents
import net.fabricmc.fabric.api.event.player.UseBlockCallback
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.core.component.DataComponents
import net.minecraft.util.ARGB
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.ambient.Bat
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.ChestBlock
import net.minecraft.world.level.block.LeverBlock
import net.minecraft.world.level.block.TrappedChestBlock
import net.minecraft.world.level.block.entity.ChestBlockEntity
import net.minecraft.world.level.block.entity.SkullBlockEntity
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.block.state.properties.ChestType
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.chunk.status.ChunkStatus
import net.minecraft.world.level.saveddata.maps.MapId
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3

@GsmFeature
internal object SecretWaypoints : Feature(
    "secret_waypoints", "Secret Waypoints", "marks secrets in your room until you get them",
    Category.DUNGEONS, islands = setOf(SkyBlockIsland.CATACOMBS), defaultEnabled = true,
) {
    private val secretLabels = mapOf(
        SecretType.CHEST to "Chests",
        SecretType.ITEM to "Items",
        SecretType.BAT to "Bats",
        SecretType.LEVER to "Levers",
        SecretType.ESSENCE to "Wither Essence",
        SecretType.REDSTONE_KEY to "Redstone Keys",
        SecretType.FAIRY_SOUL to "Fairy Souls",
    )
    private val shown = multiSelect(
        "secrets", "Show", secretLabels.values.toList(), secretLabels.values.filterTo(LinkedHashSet()) { it != "Fairy Souls" },
    )
    private val labels = group("Rendering") { toggle("labels", "Labels", true) }
    private val distance = group("Rendering") { toggle("distance", "Distance in Labels", visibleWhen = { labels.value }) }
    private val filled = group("Rendering") { toggle("filled", "Filled Boxes", true) }
    private val adaptiveBoxSize = group("Rendering") {
        toggle(
            "adaptive_box_size", "Adaptive Box Size",
            visibleWhen = { isShown(SecretType.ESSENCE) || isShown(SecretType.REDSTONE_KEY) },
        ).describedAs("size essence and redstone key boxes to the skull block")
    }
    private val lineWidth = group("Rendering") { slider("line_width", "Line Width", 2.0, 1.0..5.0) }
    private val colors = group("Colors") {
        mapOf(
            SecretType.CHEST to secretColor(SecretType.CHEST, "chest_color", "Chest", 0xFFB040),
            SecretType.ITEM to secretColor(SecretType.ITEM, "item_color", "Item", 0x4F8CFF),
            SecretType.BAT to secretColor(SecretType.BAT, "bat_color", "Bat", 0x9CFF57),
            SecretType.LEVER to secretColor(SecretType.LEVER, "lever_color", "Lever", 0xF5E050),
            SecretType.ESSENCE to secretColor(SecretType.ESSENCE, "essence_color", "Wither Essence", 0xB070FF),
            SecretType.REDSTONE_KEY to secretColor(SecretType.REDSTONE_KEY, "redstone_key_color", "Redstone Key", 0xFF4F4F),
            SecretType.FAIRY_SOUL to secretColor(SecretType.FAIRY_SOUL, "fairy_soul_color", "Fairy Soul", 0xFF55FF),
        )
    }
    private const val SCAN_INTERVAL = 5L
    private const val MAP_SLOT = 8
    private const val FILL_ALPHA = 0x30
    private const val ROOM_IDENTIFY_RETRY_TICKS = 20L
    private const val SETTLE_TICKS = 10L
    private const val MAX_ITEM_DRIFT_SQ = 0.25
    private val rememberedBlocks = setOf(SecretType.CHEST, SecretType.ESSENCE)

    private class Marker(val type: SecretType, val box: AABB, val entity: Entity? = null, val position: Long? = null)
    private class FirstSight(val position: Vec3, val tick: Long)
    private class CachedMap(val id: MapId, val colors: ByteArray, val rooms: List<DungeonMapRoom>)
    private class LeverCache(val room: SecretRoom, val chunks: MutableMap<Long, List<BlockPos>> = mutableMapOf())

    private val spotStore by lazy {
        SortedMapStore(GsmPaths.default.resolveFile(GsmPaths.default.secretSpotsFile), "gsm-secret-spots-", ListSerializer(SecretSpot.serializer()))
    }
    private val memoryDelegate = lazy { SecretMemory(runCatching { spotStore.load() }.getOrDefault(emptyMap())) }
    private val memory by memoryDelegate
    private val rooms = IdentifiedRoomTracker(ROOM_IDENTIFY_RETRY_TICKS)
    private val firstSights = mutableMapOf<Int, FirstSight>()
    private val collected = CollectedSecrets()
    private var tick = 0L
    private var run = -1
    private var cachedMap: CachedMap? = null
    private var leverCache: LeverCache? = null

    @Volatile
    private var markers = emptyList<Marker>()

    @Volatile
    private var scannedRoom: SecretRoom? = null

    init {
        listen<ClientTickEvent>(GsmMod.events) { event ->
            val player = event.client.player ?: return@listen
            val level = event.client.level ?: return@listen
            if (run != DungeonState.run) {
                clear()
                run = DungeonState.run
            }
            tick++
            if (tick % SCAN_INTERVAL == 0L) scan(level, player)
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            val plain = event.plain.trim()
            if (collected.onChat(plain, tick)) removeCollected()
            if (FairySoulsLogic.isCollect(plain)) collectNearestFairySoul()
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        CoreShutdown.onStop(::saveMemory)
        ClientChunkEvents.CHUNK_LOAD.register { _, chunk -> leverCache?.chunks?.remove(chunk.pos.pack()) }
        UseBlockCallback.EVENT.register { player, level, _, hit ->
            if (level is ClientLevel && player is LocalPlayer && active()) onUse(level, hit.blockPos)
            InteractionResult.PASS
        }
    }

    override fun onDisable() = clear()

    private fun active() = enabled && GsmMod.skyBlock.island == SkyBlockIsland.CATACOMBS

    internal fun currentSecretRoom(): SecretRoom? = scannedRoom

    internal fun unfoundSecretSpots(): List<Vec3> = markers.mapNotNull { marker ->
        if (marker.type == SecretType.FAIRY_SOUL) return@mapNotNull null
        val entity = marker.entity
        when {
            entity == null -> marker.box.center
            entity.isAlive -> entity.boundingBox.center
            else -> null
        }
    }

    private fun saveMemory() {
        if (!memoryDelegate.isInitialized() || !memory.unsaved) return
        runCatching { spotStore.save(memory.saved) }.onSuccess { memory.markSaved() }
    }

    private fun clear() {
        saveMemory()
        if (memoryDelegate.isInitialized()) memory.endRun()
        rooms.clear()
        firstSights.clear()
        collected.clear()
        tick = 0
        cachedMap = null
        leverCache = null
        markers = emptyList()
        scannedRoom = null
    }

    private fun onUse(level: ClientLevel, position: BlockPos) {
        val state = level.getBlockState(position)
        when {
            state.block is ChestBlock && state.block !is TrappedChestBlock -> collected.chestUsed(chestAnchor(position, state).asLong(), tick)
            state.`is`(Blocks.LEVER) -> collected.collect(position.asLong())
            skullType(level, position) != null -> collected.collect(position.asLong())
            else -> return
        }
        removeCollected()
    }

    private fun removeCollected() {
        markers = markers.filter { marker -> marker.position?.let { it !in collected } ?: true }
    }

    private fun collectNearestFairySoul() {
        val player = Minecraft.getInstance().player ?: return
        val eye = Vec3(player.x, player.eyeY, player.z)
        val maxDistanceSq = FairySoulsLogic.REACH * FairySoulsLogic.REACH
        val nearest = markers
            .filter { it.type == SecretType.FAIRY_SOUL && it.position != null }
            .minByOrNull { it.box.center.distanceToSqr(eye) }
            ?.takeIf { it.box.center.distanceToSqr(eye) <= maxDistanceSq }
            ?: return
        collected.collect(requireNotNull(nearest.position))
        removeCollected()
    }

    private fun scan(level: ClientLevel, player: LocalPlayer) {
        if (DungeonState.progress?.bossEntered == true) {
            markers = emptyList()
            scannedRoom = null
            return
        }
        val tile = RoomTile.at(player.blockX, player.blockZ)
        rooms.update(tile, tick) { LevelRoomIdentifier.identify(level, it) }
        val identified = rooms.current
        val room = SecretWaypointLogic.currentRoom(tile, mapRooms(level, player), identified?.tiles ?: setOf(tile))
        scannedRoom = room.takeIf { it.hasSecrets }
        markers = if (room.hasSecrets) buildList {
            scanBlocks(level, room, this)
            scanEntities(level, room, this)
            if (identified != null) addRemembered(player, room, identified, this)
        }.filter { isShown(it.type) && (it.position == null || it.position !in collected) } else {
            emptyList()
        }
    }

    private fun mapRooms(level: ClientLevel, player: LocalPlayer): List<DungeonMapRoom> {
        val stack = player.inventory.getItem(MAP_SLOT)
        val id = if (stack.`is`(Items.FILLED_MAP)) stack.get(DataComponents.MAP_ID) else null
        val map = id?.let(level::getMapData)
        if (id == null || map == null) return cachedMap?.rooms.orEmpty()
        val previous = cachedMap
        if (previous == null || previous.id != id || !previous.colors.contentEquals(map.colors)) {
            val colors = map.colors.copyOf()
            cachedMap = CachedMap(id, colors, DungeonMapParser.parse(colors)?.rooms.orEmpty())
        }
        return cachedMap?.rooms.orEmpty()
    }

    private fun scanBlocks(level: ClientLevel, room: SecretRoom, into: MutableList<Marker>) {
        val levers = if (isShown(SecretType.LEVER)) leverCacheFor(room) else null
        for (chunkX in (room.minX shr 4)..(room.maxX shr 4)) for (chunkZ in (room.minZ shr 4)..(room.maxZ shr 4)) {
            val chunk = level.chunkSource.getChunk(chunkX, chunkZ, ChunkStatus.FULL, false) ?: continue
            for ((position, entity) in chunk.blockEntities) {
                if (!room.includes(position.x, position.z)) continue
                when (entity) {
                    is ChestBlockEntity -> chestMarker(position, entity)?.let(into::add)
                    is SkullBlockEntity -> skullMarker(level, position)?.let(into::add)
                }
            }
            if (levers != null) addLevers(chunk, levers.chunks.getOrPut(chunk.pos.pack()) { leverPositions(chunk, room) }, into)
        }
    }

    private fun leverCacheFor(room: SecretRoom): LeverCache =
        leverCache?.takeIf { it.room == room } ?: LeverCache(room).also { leverCache = it }

    private fun chestMarker(position: BlockPos, entity: ChestBlockEntity): Marker? {
        val state = entity.blockState
        if (state.block !is ChestBlock || state.block is TrappedChestBlock) return null
        val anchor = chestAnchor(position, state)
        if (entity.getOpenNess(1f) > 0f) collected.collect(anchor.asLong())
        if (anchor != position) return null
        val box = if (state.getValue(BlockStateProperties.CHEST_TYPE) == ChestType.SINGLE) {
            AABB(position)
        } else {
            AABB(position).minmax(AABB(position.relative(ChestBlock.getConnectedDirection(state))))
        }
        return Marker(SecretType.CHEST, box, position = anchor.asLong())
    }

    private fun chestAnchor(position: BlockPos, state: BlockState): BlockPos =
        if (state.getValue(BlockStateProperties.CHEST_TYPE) == ChestType.RIGHT) {
            position.relative(ChestBlock.getConnectedDirection(state))
        } else {
            position
        }

    private fun skullMarker(level: ClientLevel, position: BlockPos): Marker? {
        val type = skullType(level, position) ?: return null
        val box = if (adaptiveBoxSize.value && SecretWaypointLogic.supportsAdaptiveBox(type)) {
            val shape = level.getBlockState(position).getShape(level, position)
            if (shape.isEmpty) AABB(position) else shape.bounds().move(position)
        } else {
            AABB(position)
        }
        return Marker(type, box, position = position.asLong())
    }

    private fun skullType(level: ClientLevel, position: BlockPos): SecretType? {
        val skull = level.getBlockEntity(position) as? SkullBlockEntity ?: return null
        val profile = skull.ownerProfile?.partialProfile()
        val ownerId = profile?.id?.toString()
        val textureHash = profile?.properties()?.get("textures")?.firstNotNullOfOrNull { SkullTextures.textureHash(it.value()) }
        return SecretWaypointLogic.skullType(ownerId, textureHash)
    }

    private fun leverPositions(chunk: LevelChunk, room: SecretRoom): List<BlockPos> {
        val originX = chunk.pos.minBlockX
        val originZ = chunk.pos.minBlockZ
        val positions = mutableListOf<BlockPos>()
        for ((index, section) in chunk.sections.withIndex()) {
            if (section.hasOnlyAir() || !section.maybeHas { it.`is`(Blocks.LEVER) }) continue
            val originY = SectionPos.sectionToBlockCoord(chunk.getSectionYFromSectionIndex(index))
            for (y in 0 until 16) for (z in 0 until 16) for (x in 0 until 16) {
                if (section.getBlockState(x, y, z).`is`(Blocks.LEVER) && room.includes(originX + x, originZ + z)) {
                    positions.add(BlockPos(originX + x, originY + y, originZ + z))
                }
            }
        }
        return positions
    }

    private fun addLevers(chunk: LevelChunk, positions: List<BlockPos>, into: MutableList<Marker>) {
        for (position in positions) {
            val state = chunk.getBlockState(position)
            if (!state.`is`(Blocks.LEVER)) continue
            if (state.getValue(LeverBlock.POWERED)) collected.collect(position.asLong())
            if (position.asLong() !in collected) into.add(Marker(SecretType.LEVER, AABB(position), position = position.asLong()))
        }
    }

    private fun scanEntities(level: ClientLevel, room: SecretRoom, into: MutableList<Marker>) {
        val area = AABB(
            room.minX.toDouble(), level.minY.toDouble(), room.minZ.toDouble(),
            room.maxX + 1.0, level.maxY + 1.0, room.maxZ + 1.0,
        )
        level.getEntitiesOfClass(Bat::class.java, area) {
            it.isAlive && SecretWaypointLogic.isSecretBat(it.maxHealth) && room.includes(it.blockX, it.blockZ)
        }.mapTo(into) { Marker(SecretType.BAT, it.boundingBox, it) }
        level.getEntitiesOfClass(ItemEntity::class.java, area) {
            it.isAlive && room.includes(it.blockX, it.blockZ) && SecretWaypointLogic.isSecretItem(it.item.hoverName.string)
        }.mapTo(into) { Marker(SecretType.ITEM, it.boundingBox, it) }
        if (isShown(SecretType.FAIRY_SOUL)) {
            level.getEntitiesOfClass(ArmorStand::class.java, area) {
                it.isAlive && room.includes(it.blockX, it.blockZ) &&
                    SecretWaypointLogic.isFairySoulTexture(SkullTextures.headTextureHash(it))
            }.forEach { stand ->
                val pos = BlockPos.containing(stand.x, stand.eyeY, stand.z)
                val packed = pos.asLong()
                if (packed !in collected) into.add(Marker(SecretType.FAIRY_SOUL, AABB(pos), position = packed))
            }
        }
    }

    private fun addRemembered(player: LocalPlayer, room: SecretRoom, identified: IdentifiedRoom, into: MutableList<Marker>) {
        val sightings = into.mapNotNull { sighting(it, room, identified.frame) }
        val roomDone = GsmMod.skyBlock.secrets?.let { it.found >= it.total } == true
        memory.outOfSight(identified.name, sightings, tick, roomDone) { identified.frame.real(it).center.distanceTo(player.position()) }
            .mapTo(into) { spot ->
                val pos = identified.frame.real(spot.pos)
                Marker(spot.type, pos.box, position = BlockPos.asLong(pos.x, pos.y, pos.z).takeIf { spot.type in rememberedBlocks })
            }
    }

    private fun sighting(marker: Marker, room: SecretRoom, frame: RoomFrame): SecretMemory.Sighting? {
        if (marker.type in rememberedBlocks) {
            val pos = BlockPos.of(marker.position ?: return null)
            return SecretMemory.Sighting(marker.type, frame.relative(RoomPos(pos.x, pos.y, pos.z)), settled = true)
        }
        val entity = marker.entity ?: return null
        val first = firstSights.getOrPut(entity.id) { FirstSight(entity.position(), tick) }
        if (marker.type == SecretType.ITEM && entity.position().distanceToSqr(first.position) > MAX_ITEM_DRIFT_SQ) return null
        val block = BlockPos.containing(first.position)
        if (!room.includes(block.x, block.z)) return null
        return SecretMemory.Sighting(marker.type, frame.relative(RoomPos(block.x, block.y, block.z)), tick - first.tick >= SETTLE_TICKS)
    }

    private fun isShown(type: SecretType) = secretLabels.getValue(type) in shown.value

    private fun secretColor(type: SecretType, id: String, name: String, default: Int) =
        color(id, name, default, visibleWhen = { isShown(type) })

    private fun render(event: WorldRenderEvent) {
        val (bats, spots) = markers.partition { it.entity is Bat }
        draw(event, spots, GizmoDepth.THROUGH_WALLS)
        draw(event, bats, GizmoDepth.TESTED)
    }

    private fun draw(event: WorldRenderEvent, visible: List<Marker>, depth: GizmoDepth) {
        if (visible.isEmpty()) return
        val camera = WorldRenderUtil.cameraPos(event.context)
        val showLabels = labels.value
        val showDistance = distance.value
        val fill = filled.value
        val width = lineWidth.value.toFloat()
        WorldRenderUtil.drawGizmos(event.context, depth) {
            for (marker in visible) {
                val entity = marker.entity
                if (entity != null && !entity.isAlive) continue
                val box = entity?.interpolatedBox(event.tickDelta, 0.1) ?: marker.box
                val color = ARGB.opaque(colors.getValue(marker.type).value)
                WorldRenderUtil.emitBox(this, box, color, if (fill) ColorUtil.withAlpha(color, FILL_ALPHA) else 0, width)
                if (showLabels) {
                    val center = box.center
                    val text = if (showDistance) {
                        SecretWaypointLogic.labelWithDistance(marker.type.label, camera.distanceTo(center))
                    } else {
                        marker.type.label
                    }
                    WorldRenderUtil.emitDistanceText(this, camera, center.x, box.maxY + 0.5, center.z, text, color)
                }
            }
        }
    }
}
