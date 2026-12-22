package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.interpolatedBox
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.util.ARGB
import net.minecraft.util.Mth
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ambient.Bat
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.DyeColor
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB
import java.util.UUID

internal enum class DungeonHighlightKind(val priority: Int) {
    STARRED(0), FEL(1), SKELETON_MASTER(2), MINIBOSS(2), BAT(3), WITHER_KEY(4), BLOOD_KEY(4);

    companion object {
        private val miniboss = Regex(
            """\b(?:Shadow Assassin|Lost Adventurer|Angry Archaeologist|Frozen Adventurer|King Midas|Diamond Guy)\b""",
            RegexOption.IGNORE_CASE,
        )
        private val fel = Regex("""\bFels\b""", RegexOption.IGNORE_CASE)
        private val skeletonMaster = Regex("""\bSkeleton Master\b""", RegexOption.IGNORE_CASE)

        fun fromName(displayName: String): DungeonHighlightKind? {
            val name = stripFormatting(displayName).trim()
            return when {
                name.equals("Wither Key", ignoreCase = true) -> WITHER_KEY
                name.equals("Blood Key", ignoreCase = true) -> BLOOD_KEY
                miniboss.containsMatchIn(name) -> MINIBOSS
                skeletonMaster.containsMatchIn(name) -> SKELETON_MASTER
                fel.containsMatchIn(name) -> FEL
                '✯' in name -> STARRED
                else -> null
            }
        }

        fun isStarred(displayName: String): Boolean = '✯' in stripFormatting(displayName)
    }
}

internal enum class DungeonHighlightTarget(val label: String, val shownByDefault: Boolean) {
    STARRED("Starred Mobs and Fels", true),
    MINIBOSSES("Minibosses", true),
    KEYS("Dropped Keys", true),
    BATS("Secret Bats", true),
    SKELETON_MASTERS("Skeleton Masters", false),
    DOORS("Wither and Blood Doors", false),
}

@GsmFeature
internal object DungeonHighlights : Feature(
    "dungeon_highlights", "Dungeon Highlights", "marks dungeon mobs, keys and doors", Category.DUNGEONS,
    islands = setOf(SkyBlockIsland.CATACOMBS), defaultEnabled = true,
) {
    private val shownTargets = multiSelect(
        "highlights", "Highlight", DungeonHighlightTarget.entries.map(DungeonHighlightTarget::label),
        DungeonHighlightTarget.entries.filter(DungeonHighlightTarget::shownByDefault).mapTo(LinkedHashSet(), DungeonHighlightTarget::label),
    )
    private val keyToast = toggle("key_toast", "Key Drop Popup", true, visibleWhen = { shows(DungeonHighlightTarget.KEYS) })
    private val keyCountdown = toggle("key_countdown", "Key Pickup Countdown", visibleWhen = { shows(DungeonHighlightTarget.KEYS) })
        .describedAs("seconds until a dropped key picks itself up")
    private val filled = toggle("filled", "Filled Boxes", true)
    private val starredColor = group("Colors") {
        color("starred_color", "Starred Mob Color", 0xFFFFD36C.toInt(), visibleWhen = { shows(DungeonHighlightTarget.STARRED) })
    }
    private val minibossColor = group("Colors") {
        color("miniboss_color", "Miniboss Color", 0xFFDC85FF.toInt(), visibleWhen = { shows(DungeonHighlightTarget.MINIBOSSES) })
    }
    private val keyColor = group("Colors") {
        color("key_color", "Wither Key Color", 0xFF58DDEB.toInt(), visibleWhen = { shows(DungeonHighlightTarget.KEYS) })
    }
    private val bloodKeyColor = group("Colors") {
        color("blood_key_color", "Blood Key Color", 0xFFF45762.toInt(), visibleWhen = { shows(DungeonHighlightTarget.KEYS) })
    }
    private val batColor = group("Colors") {
        color("bat_color", "Bat Color", 0xFFC9FF59.toInt(), visibleWhen = { shows(DungeonHighlightTarget.BATS) })
    }
    private val skeletonMasterColor = group("Colors") {
        color(
            "skeleton_master_color", "Skeleton Master Color", 0xFFFF8A3D.toInt(),
            visibleWhen = { shows(DungeonHighlightTarget.SKELETON_MASTERS) },
        )
    }
    private val lockedDoorColor = group("Colors") {
        color("locked_door_color", "Door Without Key Color", 0xFFFF5555.toInt(), visibleWhen = { shows(DungeonHighlightTarget.DOORS) })
    }
    private val openableDoorColor = group("Colors") {
        color("openable_door_color", "Door With Key Color", 0xFF55FF55.toInt(), visibleWhen = { shows(DungeonHighlightTarget.DOORS) })
    }

    @Volatile
    private var highlights = emptyMap<LivingEntity, HighlightMatch>()
    private val announcedKeys = mutableSetOf<UUID>()
    private val names = mutableMapOf<LivingEntity, ClassifiedName>()
    private var ticksUntilScan = 0
    private val redTerracotta = Blocks.DYED_TERRACOTTA.pick(DyeColor.RED)
    private val keys = DungeonKeyTracker()
    private val pickups = KeyPickupCountdown()
    private val mapReader = DungeonMapReader()
    private var doors = emptyMap<DoorSpot, DoorKind>()
    private var nextWitherDoor: DoorSpot? = null
    private var ticksUntilDoorScan = 0
    private var run = -1

    init {
        listen<ClientTickEvent>(GsmMod.events, handler = ::scan)
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar) observeKeys(event.plain)
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clearDoors() }
    }

    override fun onDisable() = clear()

    private fun shows(target: DungeonHighlightTarget): Boolean = target.label in shownTargets.value

    private fun clear() {
        highlights = emptyMap()
        names.clear()
        announcedKeys.clear()
        pickups.clear()
        ticksUntilScan = 0
        clearDoors()
    }

    private fun clearDoors() {
        keys.clear()
        mapReader.clear()
        doors = emptyMap()
        nextWitherDoor = null
        ticksUntilDoorScan = 0
    }

    private fun syncRun() {
        if (run == DungeonState.run) return
        run = DungeonState.run
        clear()
    }

    private fun observeKeys(line: String) {
        syncRun()
        if (!DungeonState.runFinished) keys.observe(line)
    }

    private fun updateDoors(event: ClientTickEvent) {
        val progress = DungeonState.progress ?: return
        if (DungeonState.runFinished || !shows(DungeonHighlightTarget.DOORS) || progress.bossEntered) {
            doors = emptyMap()
            return
        }
        val level = event.client.level ?: return
        val player = event.client.player ?: return
        if (ticksUntilDoorScan-- > 0) return
        ticksUntilDoorScan = DOOR_SCAN_INTERVAL - 1
        doors = scanDoors(level)
        nextWitherDoor = WitherDoorRoute.next(doors.filterValues { it == DoorKind.WITHER }.keys, mapReader.rooms(level, player))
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

    private fun scan(event: ClientTickEvent) {
        syncRun()
        updateDoors(event)
        if (DungeonHighlightTarget.entries.none { it != DungeonHighlightTarget.DOORS && shows(it) }) {
            highlights = emptyMap()
            return
        }
        if (ticksUntilScan-- > 0) return
        ticksUntilScan = SCAN_INTERVAL - 1
        val level = event.client.level ?: return
        val player = event.client.player ?: return
        val now = nowMs()
        pickups.moved(player.position(), now)
        val listedPlayers = event.client.connection?.listedOnlinePlayers.orEmpty().toHashSet()
        val bounds = AABB.ofSize(player.position(), 2 * RANGE, 2 * RANGE, 2 * RANGE)
        val nearby = level.getEntitiesOfClass(LivingEntity::class.java, bounds) { entity ->
            entity !== player && entity.isAlive && entity.distanceToSqr(player) <= RANGE * RANGE &&
                (entity !is Player || event.client.connection?.getPlayerInfo(entity.uuid) !in listedPlayers)
        }
        val nearbyEntities = nearby.toHashSet()
        names.keys.retainAll(nearbyEntities)
        val mobs = nearby.filterNot { it is ArmorStand || it.isInvisible }
        val columns = mobs.filterNot { it is Bat }.groupBy { MobColumn(column(it.x), column(it.z)) }
        val found = mutableMapOf<LivingEntity, HighlightMatch>()
        for (mob in mobs) {
            val match = when {
                mob is Bat -> if (SecretWaypointLogic.isSecretBat(mob.maxHealth)) HighlightMatch(DungeonHighlightKind.BAT) else continue
                shows(DungeonHighlightTarget.MINIBOSSES) && classify(mob, mob.displayName)?.kind == DungeonHighlightKind.MINIBOSS ->
                    HighlightMatch(DungeonHighlightKind.MINIBOSS)
                else -> continue
            }
            if (isShown(match)) found[mob] = match
        }
        for (stand in nearby.filterIsInstance<ArmorStand>()) {
            val name = stand.customName ?: continue
            val match = classify(stand, name) ?: continue
            if (!isShown(match)) continue
            val target = when (match.kind) {
                DungeonHighlightKind.WITHER_KEY, DungeonHighlightKind.BLOOD_KEY -> {
                    announceKey(stand, match.kind)
                    pickups.seen(stand.uuid, stand.position(), now)
                    stand
                }
                else -> findMob(stand, match.kind, nearbyEntities, columns) ?: continue
            }
            val previous = found[target]
            if (previous == null || match.kind.priority > previous.kind.priority) found[target] = match
        }
        highlights = found
    }

    private fun classify(entity: LivingEntity, name: Component): HighlightMatch? {
        val cached = names[entity]
        if (cached?.name == name) return cached.match
        val raw = name.string
        val match = DungeonHighlightKind.fromName(raw)?.let { HighlightMatch(it, DungeonHighlightKind.isStarred(raw)) }
        names[entity] = ClassifiedName(name, match)
        return match
    }

    private fun findMob(
        stand: ArmorStand,
        kind: DungeonHighlightKind,
        nearby: Set<LivingEntity>,
        columns: Map<MobColumn, List<LivingEntity>>,
    ): LivingEntity? {
        fun matchesKind(mob: LivingEntity) = kind != DungeonHighlightKind.FEL || mob.type === EntityTypes.ENDERMAN

        val vehicle = stand.vehicle as? LivingEntity
        if (vehicle != null && vehicle in nearby && vehicle !is ArmorStand && vehicle !is Bat && !vehicle.isInvisible &&
            matchesKind(vehicle)
        ) return vehicle

        var closest: LivingEntity? = null
        var bestDistance = Double.POSITIVE_INFINITY
        for (x in column(stand.x - TAG_RANGE)..column(stand.x + TAG_RANGE)) {
            for (z in column(stand.z - TAG_RANGE)..column(stand.z + TAG_RANGE)) {
                for (mob in columns[MobColumn(x, z)].orEmpty()) {
                    if (!matchesKind(mob)) continue
                    val dx = stand.x - mob.x
                    val dz = stand.z - mob.z
                    val horizontalDistance = dx * dx + dz * dz
                    val box = mob.boundingBox
                    if (horizontalDistance > TAG_RANGE * TAG_RANGE || stand.y < box.minY || stand.y > box.maxY + 1.5) continue
                    val above = (stand.y - box.maxY).coerceAtLeast(0.0)
                    val distance = horizontalDistance + above * above
                    if (distance < bestDistance) {
                        bestDistance = distance
                        closest = mob
                    }
                }
            }
        }
        return closest
    }

    private fun column(coordinate: Double): Int = Mth.floor(coordinate) shr 2

    private fun isShown(match: HighlightMatch): Boolean = when (match.kind) {
        DungeonHighlightKind.STARRED, DungeonHighlightKind.FEL -> shows(DungeonHighlightTarget.STARRED)
        DungeonHighlightKind.MINIBOSS -> shows(DungeonHighlightTarget.MINIBOSSES)
        DungeonHighlightKind.WITHER_KEY, DungeonHighlightKind.BLOOD_KEY -> shows(DungeonHighlightTarget.KEYS)
        DungeonHighlightKind.BAT -> shows(DungeonHighlightTarget.BATS)
        DungeonHighlightKind.SKELETON_MASTER ->
            shows(DungeonHighlightTarget.SKELETON_MASTERS) || (match.starred && shows(DungeonHighlightTarget.STARRED))
    }

    private fun tint(kind: DungeonHighlightKind): Int = ARGB.opaque(when (kind) {
        DungeonHighlightKind.STARRED, DungeonHighlightKind.FEL -> starredColor.value
        DungeonHighlightKind.MINIBOSS -> minibossColor.value
        DungeonHighlightKind.WITHER_KEY -> keyColor.value
        DungeonHighlightKind.BLOOD_KEY -> bloodKeyColor.value
        DungeonHighlightKind.BAT -> batColor.value
        DungeonHighlightKind.SKELETON_MASTER ->
            if (shows(DungeonHighlightTarget.SKELETON_MASTERS)) skeletonMasterColor.value else starredColor.value
    })

    private fun opensNext(spot: DoorSpot, kind: DoorKind): Boolean =
        keys.hasKey(kind) && (kind != DoorKind.WITHER || nextWitherDoor == null || spot == nextWitherDoor)

    private fun announceKey(stand: ArmorStand, kind: DungeonHighlightKind) {
        if (!announcedKeys.add(stand.uuid) || !keyToast.value) return
        val name = if (kind == DungeonHighlightKind.WITHER_KEY) "Wither Key" else "Blood Key"
        PopupManager.toast("$name dropped", accentColor = tint(kind))
    }

    private fun render(event: WorldRenderEvent) {
        if (run != DungeonState.run) return
        val targets = highlights
        val doorTargets = if (DungeonState.runFinished) {
            emptyMap()
        } else {
            doors.filter { (_, kind) -> kind != DoorKind.BLOOD || !keys.bloodOpened }
        }
        if (targets.isEmpty() && doorTargets.isEmpty()) return
        val fill = filled.value
        val now = nowMs()
        val camera = WorldRenderUtil.cameraPos(event.context)
        WorldRenderUtil.drawGizmos(event.context) {
            for ((spot, kind) in doorTargets) {
                val color = ARGB.opaque(if (opensNext(spot, kind)) openableDoorColor.value else lockedDoorColor.value)
                val box = AABB(
                    spot.x - 1.0, DungeonDoorGrid.FLOOR_Y.toDouble(), spot.z - 1.0,
                    spot.x + 2.0, (DungeonDoorGrid.FLOOR_Y + DungeonDoorGrid.HEIGHT).toDouble(), spot.z + 2.0,
                )
                WorldRenderUtil.emitBox(this, box, color, ColorUtil.withAlpha(color, DOOR_FILL_ALPHA))
            }
            for ((entity, match) in targets) {
                if (!entity.isAlive || !isShown(match)) continue
                val kind = match.kind
                val color = tint(kind)
                when (kind) {
                    DungeonHighlightKind.WITHER_KEY, DungeonHighlightKind.BLOOD_KEY -> {
                        val center = entity.getPosition(event.tickDelta).add(0.0, 1.6, 0.0)
                        val keyFill = when {
                            !fill -> 0
                            kind == DungeonHighlightKind.WITHER_KEY -> 0x48000000
                            else -> ColorUtil.withAlpha(color, 0x24)
                        }
                        WorldRenderUtil.emitBox(this, AABB.ofSize(center, 0.8, 0.8, 0.8), color, keyFill)
                        val seconds = if (keyCountdown.value) pickups.secondsLeft(entity.uuid, now) else null
                        if (seconds != null) {
                            WorldRenderUtil.emitDistanceText(this, camera, center.x, center.y - 0.7, center.z, "${seconds}s", color, minScale = 0.8f)
                        }
                    }
                    else -> {
                        if (entity.isInvisible) continue
                        val bounds = entity.interpolatedBox(event.tickDelta, inflate = 0.06)
                        WorldRenderUtil.emitBox(this, bounds, color, if (fill) ColorUtil.withAlpha(color, 0x24) else 0)
                    }
                }
            }
        }
    }

    private data class HighlightMatch(val kind: DungeonHighlightKind, val starred: Boolean = false)
    private data class ClassifiedName(val name: Component, val match: HighlightMatch?)
    private data class MobColumn(val x: Int, val z: Int)

    private const val SCAN_INTERVAL = 4
    private const val DOOR_SCAN_INTERVAL = 10
    private const val DOOR_FILL_ALPHA = 0x30
    private const val RANGE = 64.0
    private const val TAG_RANGE = 0.7
}
