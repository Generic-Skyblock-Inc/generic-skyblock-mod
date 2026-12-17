package dev.gsm.features.farming

import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.interpolatedBox
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.util.ARGB
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3

internal enum class VisitorState(val color: Int) {
    NEW(0xFFFF55),
    WAITING(0xFF5555),
    READY(0x55FF55),
}

internal class VisitorHighlighter {
    private class Marked(val npc: LivingEntity, val color: Int)

    @Volatile
    private var marked = emptyList<Marked>()
    private var ticks = 0
    private val staticNpcs = StaticNpcSpots()

    fun tick(client: Minecraft, visitors: () -> Map<String, VisitorState>) {
        if (ticks++ % SCAN_TICKS != 0) return
        val level = client.level
        val player = client.player
        if (level == null || player == null) {
            marked = emptyList()
            return
        }
        val states = visitors()
        val tags = level.getEntitiesOfClass(ArmorStand::class.java, player.boundingBox.inflate(RANGE)) { it.hasCustomName() }
            .associateWith { StaticNpcSpots.Tag(VisitorShoppingParsers.visitorName(it.customName?.string.orEmpty()).lowercase(), it.position()) }
        staticNpcs.observe(tags.values, states.keys)
        marked = tags.mapNotNull { (stand, tag) ->
            val state = states[tag.name] ?: return@mapNotNull null
            if (!staticNpcs.boxable(tag)) return@mapNotNull null
            npcUnder(level, stand, player)?.takeIf { player.hasLineOfSight(it) }?.let { Marked(it, ARGB.opaque(state.color)) }
        }
    }

    fun render(event: WorldRenderEvent) {
        val current = marked
        if (current.isEmpty()) return
        WorldRenderUtil.drawGizmos(event.context) {
            for (mark in current) {
                if (mark.npc.isRemoved || mark.npc.isInvisible) continue
                val box = mark.npc.interpolatedBox(event.tickDelta, BOX_INFLATE)
                WorldRenderUtil.emitBox(this, box, mark.color, ColorUtil.withAlpha(mark.color, FILL_ALPHA))
            }
        }
    }

    fun clear() {
        marked = emptyList()
        ticks = 0
    }

    fun forget() {
        clear()
        staticNpcs.clear()
    }

    private fun npcUnder(level: ClientLevel, stand: ArmorStand, player: Player): LivingEntity? {
        val column = AABB(
            stand.x - NAMETAG_REACH, stand.y - NPC_DEPTH, stand.z - NAMETAG_REACH,
            stand.x + NAMETAG_REACH, stand.y, stand.z + NAMETAG_REACH,
        )
        return level.getEntitiesOfClass(LivingEntity::class.java, column) { it.isVisitorShaped(stand, player) }
            .minByOrNull { (stand.x - it.x) * (stand.x - it.x) + (stand.z - it.z) * (stand.z - it.z) }
    }

    private fun LivingEntity.isVisitorShaped(stand: ArmorStand, player: Player): Boolean {
        if (this is ArmorStand || this === player || isInvisible) return false
        if (this is Player && uuid.version() == REAL_PLAYER_UUID_VERSION) return false
        val dx = stand.x - x
        val dz = stand.z - z
        return dx * dx + dz * dz < NAMETAG_REACH * NAMETAG_REACH && stand.y >= boundingBox.minY && stand.y <= boundingBox.maxY + HEAD_ROOM
    }

    private companion object {
        const val SCAN_TICKS = 10
        const val RANGE = 48.0
        const val NAMETAG_REACH = 0.5
        const val NPC_DEPTH = 4.0
        const val HEAD_ROOM = 1.5
        const val REAL_PLAYER_UUID_VERSION = 4
        const val BOX_INFLATE = 0.1
        const val FILL_ALPHA = 0x24
    }
}

internal class StaticNpcSpots {
    class Tag(val name: String, val pos: Vec3)
    private class Candidate(val pos: Vec3, val scans: Int)

    private val spots = mutableMapOf<String, MutableList<Vec3>>()
    private var candidates = emptyMap<String, List<Candidate>>()

    fun observe(tags: Collection<Tag>, visitors: Set<String>) {
        val next = mutableMapOf<String, MutableList<Candidate>>()
        for (tag in tags) {
            if (tag.name !in STATIC_NAMES || tag.name in visitors) continue
            val previous = candidates[tag.name]?.firstOrNull { it.pos.closerThan(tag.pos, STILL_REACH) }
            val candidate = Candidate(previous?.pos ?: tag.pos, (previous?.scans ?: 0) + 1)
            next.getOrPut(tag.name, ::mutableListOf) += candidate
            if (candidate.scans >= STILL_SCANS) learn(tag.name, candidate.pos)
        }
        candidates = next
    }

    fun boxable(tag: Tag): Boolean {
        if (tag.name !in STATIC_NAMES) return true
        val known = spots[tag.name] ?: return false
        return known.none { it.closerThan(tag.pos, SAME_SPOT) }
    }

    fun clear() {
        spots.clear()
        candidates = emptyMap()
    }

    private fun learn(name: String, pos: Vec3) {
        val known = spots.getOrPut(name, ::mutableListOf)
        if (known.none { it.closerThan(pos, SAME_SPOT) }) known += pos
    }

    private companion object {
        val STATIC_NAMES = setOf("jacob", "anita")
        const val STILL_REACH = 0.5
        const val SAME_SPOT = 3.0
        const val STILL_SCANS = 20
    }
}
