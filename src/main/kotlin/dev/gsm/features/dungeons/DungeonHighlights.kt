package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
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
import dev.gsm.util.stripFormatting
import net.minecraft.network.chat.Component
import net.minecraft.util.ARGB
import net.minecraft.util.Mth
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ambient.Bat
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.player.Player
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
    }
}

@GsmFeature
internal object DungeonHighlights : Feature(
    "dungeon_highlights", "Dungeon Highlights", "marks dungeon mobs and keys", Category.DUNGEONS,
    islands = setOf(SkyBlockIsland.CATACOMBS), defaultEnabled = true,
) {
    private val highlightStarred = toggle("highlight_starred", "starred mobs and fels", true)
    private val highlightMinibosses = toggle("highlight_minibosses", "minibosses", true)
    private val highlightKeys = toggle("highlight_keys", "dropped keys", true)
    private val keyToast = toggle("key_toast", "key drop popup", true)
    private val highlightBats = toggle("highlight_bats", "secret bats", true)
    private val highlightSkeletonMasters = toggle("highlight_skeleton_masters", "skeleton masters")
    private val filled = toggle("filled", "filled boxes", true)
    private val starredColor = color("starred_color", "starred mob color", 0xFFFFD36C.toInt())
    private val minibossColor = color("miniboss_color", "miniboss color", 0xFFDC85FF.toInt())
    private val keyColor = color("key_color", "wither key color", 0xFF58DDEB.toInt())
    private val bloodKeyColor = color("blood_key_color", "blood key color", 0xFFF45762.toInt())
    private val batColor = color("bat_color", "bat color", 0xFFC9FF59.toInt())
    private val skeletonMasterColor = color("skeleton_master_color", "skeleton master color", 0xFFFF8A3D.toInt())

    @Volatile
    private var highlights = emptyMap<LivingEntity, DungeonHighlightKind>()
    private val announcedKeys = mutableSetOf<UUID>()
    private val names = mutableMapOf<LivingEntity, ClassifiedName>()
    private var ticksUntilScan = 0
    private var run = -1

    init {
        listen<ClientTickEvent>(GsmMod.events, handler = ::scan)
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun clear() {
        highlights = emptyMap()
        names.clear()
        announcedKeys.clear()
        ticksUntilScan = 0
    }

    private fun scan(event: ClientTickEvent) {
        if (run != DungeonState.run) {
            run = DungeonState.run
            clear()
        }
        if (!highlightStarred.value && !highlightMinibosses.value && !highlightKeys.value && !highlightBats.value &&
            !highlightSkeletonMasters.value
        ) {
            highlights = emptyMap()
            return
        }
        if (ticksUntilScan-- > 0) return
        ticksUntilScan = SCAN_INTERVAL - 1
        val level = event.client.level ?: return
        val player = event.client.player ?: return
        val listedPlayers = event.client.connection?.listedOnlinePlayers.orEmpty().toHashSet()
        val bounds = AABB.ofSize(player.position(), 2 * RANGE, 2 * RANGE, 2 * RANGE)
        val nearby = level.getEntitiesOfClass(LivingEntity::class.java, bounds) { entity ->
            entity !== player && entity.isAlive && entity.distanceToSqr(player) <= RANGE * RANGE &&
                (entity !is Player || event.client.connection?.getPlayerInfo(entity.uuid) !in listedPlayers)
        }
        val nearbyEntities = nearby.toHashSet()
        names.keys.retainAll(nearbyEntities)
        val mobs = nearby.filterNot { it is ArmorStand }
        val columns = mobs.filterNot { it is Bat }.groupBy { MobColumn(column(it.x), column(it.z)) }
        val found = mutableMapOf<LivingEntity, DungeonHighlightKind>()
        for (mob in mobs) {
            val kind = when {
                mob is Bat -> DungeonHighlightKind.BAT
                mob.type === EntityTypes.ENDERMAN -> DungeonHighlightKind.FEL
                highlightMinibosses.value && classify(mob, mob.displayName) == DungeonHighlightKind.MINIBOSS -> DungeonHighlightKind.MINIBOSS
                else -> continue
            }
            if (isShown(kind)) found[mob] = kind
        }
        for (stand in nearby.filterIsInstance<ArmorStand>()) {
            val name = stand.customName ?: continue
            val kind = classify(stand, name) ?: continue
            if (!isShown(kind)) continue
            val target = when (kind) {
                DungeonHighlightKind.WITHER_KEY, DungeonHighlightKind.BLOOD_KEY -> {
                    announceKey(stand, kind)
                    stand
                }
                else -> findMob(stand, kind, nearbyEntities, columns) ?: stand
            }
            val previous = found[target]
            if (previous == null || kind.priority > previous.priority) found[target] = kind
        }
        highlights = found
    }

    private fun classify(entity: LivingEntity, name: Component): DungeonHighlightKind? {
        val cached = names[entity]
        if (cached?.name == name) return cached.kind
        return DungeonHighlightKind.fromName(name.string).also { names[entity] = ClassifiedName(name, it) }
    }

    private fun findMob(
        stand: ArmorStand,
        kind: DungeonHighlightKind,
        nearby: Set<LivingEntity>,
        columns: Map<MobColumn, List<LivingEntity>>,
    ): LivingEntity? {
        fun matchesKind(mob: LivingEntity) = kind != DungeonHighlightKind.FEL || mob.type === EntityTypes.ENDERMAN

        val vehicle = stand.vehicle as? LivingEntity
        if (vehicle != null && vehicle in nearby && vehicle !is ArmorStand && vehicle !is Bat && matchesKind(vehicle)) return vehicle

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

    private fun isShown(kind: DungeonHighlightKind): Boolean = when (kind) {
        DungeonHighlightKind.STARRED, DungeonHighlightKind.FEL -> highlightStarred.value
        DungeonHighlightKind.MINIBOSS -> highlightMinibosses.value
        DungeonHighlightKind.WITHER_KEY, DungeonHighlightKind.BLOOD_KEY -> highlightKeys.value
        DungeonHighlightKind.BAT -> highlightBats.value
        DungeonHighlightKind.SKELETON_MASTER -> highlightSkeletonMasters.value || highlightStarred.value
    }

    private fun tint(kind: DungeonHighlightKind): Int = ARGB.opaque(when (kind) {
        DungeonHighlightKind.STARRED, DungeonHighlightKind.FEL -> starredColor.value
        DungeonHighlightKind.MINIBOSS -> minibossColor.value
        DungeonHighlightKind.WITHER_KEY -> keyColor.value
        DungeonHighlightKind.BLOOD_KEY -> bloodKeyColor.value
        DungeonHighlightKind.BAT -> batColor.value
        DungeonHighlightKind.SKELETON_MASTER -> if (highlightSkeletonMasters.value) skeletonMasterColor.value else starredColor.value
    })

    private fun announceKey(stand: ArmorStand, kind: DungeonHighlightKind) {
        if (!announcedKeys.add(stand.uuid) || !keyToast.value) return
        val name = if (kind == DungeonHighlightKind.WITHER_KEY) "Wither Key" else "Blood Key"
        PopupManager.toast("$name dropped", accentColor = tint(kind))
    }

    private fun render(event: WorldRenderEvent) {
        val targets = highlights
        if (targets.isEmpty() || run != DungeonState.run) return
        val fill = filled.value
        WorldRenderUtil.drawGizmos(event.context) {
            for ((entity, kind) in targets) {
                if (!entity.isAlive || !isShown(kind)) continue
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
                    }
                    else -> {
                        val bounds = entity.interpolatedBox(event.tickDelta, inflate = 0.06)
                        WorldRenderUtil.emitBox(this, bounds, color, if (fill) ColorUtil.withAlpha(color, 0x24) else 0)
                    }
                }
            }
        }
    }

    private data class ClassifiedName(val name: Component, val kind: DungeonHighlightKind?)
    private data class MobColumn(val x: Int, val z: Int)

    private const val SCAN_INTERVAL = 4
    private const val RANGE = 64.0
    private const val TAG_RANGE = 0.7
}
