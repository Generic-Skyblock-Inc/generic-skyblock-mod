package dev.gsm.features.combat

import dev.gsm.util.JsonStore
import kotlinx.serialization.Serializable
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.nio.file.Path
import kotlin.math.abs
import kotlin.math.floor

internal object EndLogic {
    enum class ChatEvent { TREMOR, PROTECTOR_RISING, PROTECTOR_SPAWNED, SPECIAL_ZEALOT }

    enum class ProtectorSpot(val label: String, val x: Int, val z: Int) {
        LEFT("Left", -649, -219),
        FRONT("Front", -644, -269),
        CENTER("Center", -689, -273),
        BACK("Back", -727, -284),
        RIGHT_FRONT("Right Front", -639, -328),
        RIGHT_BACK("Right Back", -678, -332),
    }

    const val PROTECTOR_HEAD_MIN_Y = 5
    const val PROTECTOR_STAGES = 5
    const val ZEALOT = "zealot"

    private val chatEvents = mapOf(
        "You feel a tremor from beneath the earth!" to ChatEvent.TREMOR,
        "The ground begins to shake as an End Stone Protector rises from below!" to ChatEvent.PROTECTOR_RISING,
        "BEWARE - An End Stone Protector has risen!" to ChatEvent.PROTECTOR_SPAWNED,
        "BEWARE - An Endstone Protector has risen!" to ChatEvent.PROTECTOR_SPAWNED,
        "A special Zealot has spawned nearby!" to ChatEvent.SPECIAL_ZEALOT,
    )

    fun chatEvent(message: String): ChatEvent? = chatEvents[message.trim()]

    fun isZealotName(name: String): Boolean = name.contains(ZEALOT, ignoreCase = true)

    const val KILL_CREDIT_RANGE = 12.0

    fun creditsZealotKill(meleeHit: Boolean, ownDistanceSq: Double, nearestOtherPlayerDistanceSq: Double?): Boolean {
        if (meleeHit) return true
        if (ownDistanceSq > KILL_CREDIT_RANGE * KILL_CREDIT_RANGE) return false
        return nearestOtherPlayerDistanceSq == null || ownDistanceSq < nearestOtherPlayerDistanceSq
    }

    data class NodeParticle(val node: BlockPos, val face: Direction)

    fun nodeParticle(x: Double, y: Double, z: Double): NodeParticle? {
        val base = BlockPos.containing(x, y, z)
        return when {
            near(fraction(y), LOW) -> NodeParticle(base.below(), Direction.UP)
            near(fraction(y), HIGH) -> NodeParticle(base.above(), Direction.DOWN)
            near(fraction(x), LOW) -> NodeParticle(base.west(), Direction.EAST)
            near(fraction(x), HIGH) -> NodeParticle(base.east(), Direction.WEST)
            near(fraction(z), LOW) -> NodeParticle(base.north(), Direction.SOUTH)
            near(fraction(z), HIGH) -> NodeParticle(base.south(), Direction.NORTH)
            else -> null
        }
    }

    private fun fraction(value: Double): Double = value - floor(value)

    private fun near(value: Double, target: Double): Boolean = abs(value - target) < EPSILON

    private const val LOW = 0.25
    private const val HIGH = 0.75
    private const val EPSILON = 1.0e-4
}

internal class EnderNodeTracker {
    enum class Particle { PORTAL, WITCH }

    private class Node {
        val portal = IntArray(Direction.entries.size)
        val witch = IntArray(Direction.entries.size)
        var lastParticleMs = 0L
        var confirmedAtMs = Long.MIN_VALUE

        fun reset() {
            portal.fill(0)
            witch.fill(0)
        }
    }

    private val nodes = HashMap<BlockPos, Node>()

    fun particle(hit: EndLogic.NodeParticle, kind: Particle, now: Long) {
        val node = nodes.getOrPut(hit.node.immutable()) { Node() }
        val counts = if (kind == Particle.PORTAL) node.portal else node.witch
        counts[hit.face.ordinal]++
        node.lastParticleMs = now
    }

    fun update(now: Long, isOpen: (BlockPos) -> Boolean) {
        nodes.entries.removeIf { (_, node) -> !visible(node, now) && now - node.lastParticleMs > FORGET_MS }
        for ((pos, node) in nodes) {
            if (node.confirmedAtMs != Long.MIN_VALUE && now - node.confirmedAtMs < CONFIRM_INTERVAL_MS) continue
            val complete = Direction.entries.all { face ->
                (node.portal[face.ordinal] >= PARTICLES_PER_FACE && node.witch[face.ordinal] >= PARTICLES_PER_FACE) ||
                    !isOpen(pos.relative(face))
            }
            if (!complete) continue
            node.confirmedAtMs = now
            node.reset()
        }
    }

    fun visible(now: Long): List<BlockPos> = nodes.filterValues { visible(it, now) }.keys.toList()

    fun remove(pos: BlockPos) {
        nodes.remove(pos)
    }

    fun clear() = nodes.clear()

    private fun visible(node: Node, now: Long): Boolean =
        node.confirmedAtMs != Long.MIN_VALUE && now - node.confirmedAtMs < VISIBLE_MS

    private companion object {
        const val PARTICLES_PER_FACE = 5
        const val CONFIRM_INTERVAL_MS = 2_000L
        const val VISIBLE_MS = 5_000L
        const val FORGET_MS = 10_000L
    }
}

internal class ProtectorTracker {
    data class Sighting(val spot: EndLogic.ProtectorSpot, val headY: Int)

    var stage = 0
        private set
    var sighting: Sighting? = null
        private set
    var scanAllowed = true
        private set

    val imminent: Boolean get() = stage >= EndLogic.PROTECTOR_STAGES

    fun chat(event: EndLogic.ChatEvent): Boolean = when (event) {
        EndLogic.ChatEvent.TREMOR -> {
            scanAllowed = true
            if (stage == 0) true else {
                stage = (stage + 1).coerceAtMost(EndLogic.PROTECTOR_STAGES)
                false
            }
        }
        EndLogic.ChatEvent.PROTECTOR_RISING -> {
            scanAllowed = true
            val needsScan = sighting == null
            stage = EndLogic.PROTECTOR_STAGES
            needsScan
        }
        EndLogic.ChatEvent.PROTECTOR_SPAWNED -> {
            stage = 0
            sighting = null
            scanAllowed = false
            false
        }
        EndLogic.ChatEvent.SPECIAL_ZEALOT -> false
    }

    fun headFound(spot: EndLogic.ProtectorSpot, headY: Int) {
        val heightStage = (headY - EndLogic.PROTECTOR_HEAD_MIN_Y + 1).coerceIn(1, EndLogic.PROTECTOR_STAGES)
        stage = maxOf(stage, heightStage)
        sighting = Sighting(spot, headY)
    }

    fun reset() {
        stage = 0
        sighting = null
        scanAllowed = true
    }
}

@Serializable
internal data class ZealotStats(val totalKills: Int = 0, val sinceLastEye: Int = 0, val eyes: Int = 0) {
    fun kill() = copy(totalKills = totalKills + 1, sinceLastEye = sinceLastEye + 1)

    fun specialZealot() = copy(sinceLastEye = 0, eyes = eyes + 1)

    val killsPerEye: Double? get() = if (eyes == 0) null else totalKills.toDouble() / eyes
}

internal class ZealotStatsStore(path: Path) :
    JsonStore<ZealotStats>(path, "gsm-zealots-", ZealotStats.serializer(), ZealotStats(), { it == ZealotStats() })

internal fun canSeeBlock(level: ClientLevel, player: LocalPlayer, pos: BlockPos): Boolean {
    val hit = level.clip(ClipContext(player.eyePosition, Vec3.atCenterOf(pos), ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, player))
    return hit.type == HitResult.Type.MISS || hit.blockPos == pos
}
