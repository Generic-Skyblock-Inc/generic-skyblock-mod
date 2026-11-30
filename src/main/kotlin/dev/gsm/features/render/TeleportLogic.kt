package dev.gsm.features.render

import kotlin.math.abs
import kotlin.math.floor

internal enum class TeleportKind { INSTANT_TRANSMISSION, ETHER_TRANSMISSION, SINRECALL_TRANSMISSION, WITHER_IMPACT }

internal data class TeleportAbility(val kind: TeleportKind, val range: Int)

internal data class BlockTarget(val x: Int, val y: Int, val z: Int)

internal class TeleportUseWindow(private val windowMs: Long) {
    private var usedAt: Long? = null

    fun use(now: Long) {
        usedAt = now
    }

    fun consume(now: Long): Boolean {
        val used = usedAt ?: return false
        usedAt = null
        return now - used in 0..windowMs
    }

    fun clear() {
        usedAt = null
    }
}

internal fun interface BlockPassability {
    fun passable(x: Int, y: Int, z: Int): Boolean
}

internal object TeleportLogic {
    private val witherImpactItems = setOf("NECRON_BLADE", "ASTRAEA", "HYPERION", "SCYLLA", "VALKYRIE")
    private val witherImpactScrolls = setOf("IMPLOSION_SCROLL", "SHADOW_WARP_SCROLL", "WITHER_SHIELD_SCROLL")
    private const val INSTANT_RANGE = 8
    private const val ETHER_RANGE = 57
    private const val SINRECALL_RANGE = 4
    private const val WITHER_IMPACT_RANGE = 10

    fun ability(
        itemId: String?, tunedTransmission: Int, etherMerged: Boolean, sneaking: Boolean, abilityScrolls: Set<String> = emptySet(),
    ): TeleportAbility? = when (itemId) {
        "ASPECT_OF_THE_END", "ASPECT_OF_THE_VOID" ->
            if (sneaking && etherMerged) TeleportAbility(TeleportKind.ETHER_TRANSMISSION, ETHER_RANGE + tunedTransmission)
            else TeleportAbility(TeleportKind.INSTANT_TRANSMISSION, INSTANT_RANGE + tunedTransmission)
        "ETHERWARP_CONDUIT" -> TeleportAbility(TeleportKind.ETHER_TRANSMISSION, ETHER_RANGE + tunedTransmission)
        "SINSEEKER_SCYTHE" -> TeleportAbility(TeleportKind.SINRECALL_TRANSMISSION, SINRECALL_RANGE)
        in witherImpactItems ->
            if ("ULTIMATE_WITHER_SCROLL" in abilityScrolls || abilityScrolls.containsAll(witherImpactScrolls)) {
                TeleportAbility(TeleportKind.WITHER_IMPACT, WITHER_IMPACT_RANGE)
            } else null
        else -> null
    }

    fun target(
        ability: TeleportAbility, x: Double, y: Double, z: Double, dx: Double, dy: Double, dz: Double, eyeHeight: Double,
        blocks: BlockPassability,
    ): BlockTarget? = when (ability.kind) {
        TeleportKind.ETHER_TRANSMISSION -> etherwarp(x, y, z, dx, dy, dz, ability.range, blocks)
        TeleportKind.INSTANT_TRANSMISSION, TeleportKind.SINRECALL_TRANSMISSION, TeleportKind.WITHER_IMPACT ->
            straightLine(x, y, z, dx, dy, dz, ability.range, eyeHeight, blocks)
    }

    fun straightLine(
        x: Double, y: Double, z: Double, dx: Double, dy: Double, dz: Double, range: Int, eyeHeight: Double, blocks: BlockPassability,
    ): BlockTarget? {
        var landed = range
        for (step in 0..range) {
            val bx = floor(x + dx * step).toInt()
            val by = floor(y + dy * step).toInt()
            val bz = floor(z + dz * step).toInt()
            if (!blocks.passable(bx, by, bz) || !blocks.passable(bx, by + 1, bz)) {
                if (step == 0) return null
                landed = step - 1
                break
            }
        }
        return BlockTarget(
            floor(x + dx * landed).toInt(), floor(y + dy * landed - eyeHeight).toInt(), floor(z + dz * landed).toInt(),
        )
    }

    fun etherwarp(
        x: Double, y: Double, z: Double, dx: Double, dy: Double, dz: Double, range: Int, blocks: BlockPassability,
    ): BlockTarget? {
        val hit = firstSolid(x, y, z, dx, dy, dz, range.toDouble(), blocks) ?: return null
        if (!blocks.passable(hit.x, hit.y + 1, hit.z) || !blocks.passable(hit.x, hit.y + 2, hit.z)) return null
        return hit
    }

    fun firstSolid(
        x: Double, y: Double, z: Double, dx: Double, dy: Double, dz: Double, range: Double, blocks: BlockPassability,
    ): BlockTarget? {
        var bx = floor(x).toInt()
        var by = floor(y).toInt()
        var bz = floor(z).toInt()
        val stepX = if (dx > 0) 1 else -1
        val stepY = if (dy > 0) 1 else -1
        val stepZ = if (dz > 0) 1 else -1
        val deltaX = if (dx == 0.0) Double.POSITIVE_INFINITY else abs(1.0 / dx)
        val deltaY = if (dy == 0.0) Double.POSITIVE_INFINITY else abs(1.0 / dy)
        val deltaZ = if (dz == 0.0) Double.POSITIVE_INFINITY else abs(1.0 / dz)
        var nextX = firstCrossing(x, dx, bx, deltaX)
        var nextY = firstCrossing(y, dy, by, deltaY)
        var nextZ = firstCrossing(z, dz, bz, deltaZ)
        var travelled = 0.0
        while (travelled <= range) {
            if (!blocks.passable(bx, by, bz)) return BlockTarget(bx, by, bz)
            if (nextX <= nextY && nextX <= nextZ) {
                travelled = nextX
                nextX += deltaX
                bx += stepX
            } else if (nextY <= nextZ) {
                travelled = nextY
                nextY += deltaY
                by += stepY
            } else {
                travelled = nextZ
                nextZ += deltaZ
                bz += stepZ
            }
        }
        return null
    }

    private fun firstCrossing(position: Double, direction: Double, block: Int, delta: Double): Double = when {
        direction > 0 -> (block + 1 - position) * delta
        direction < 0 -> (position - block) * delta
        else -> Double.POSITIVE_INFINITY
    }
}
