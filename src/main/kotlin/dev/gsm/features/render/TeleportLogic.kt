package dev.gsm.features.render

import kotlin.math.abs
import kotlin.math.floor

internal enum class TeleportKind {
    INSTANT_TRANSMISSION, ETHER_TRANSMISSION, SINRECALL_TRANSMISSION, WITHER_IMPACT, WEIRD_TRANSMISSION,
}

internal data class TeleportAbility(val kind: TeleportKind, val range: Int)

internal enum class TransmissionOverlay(val label: String, private val shown: Set<TeleportKind>) {
    ETHERWARP("etherwarp", setOf(TeleportKind.ETHER_TRANSMISSION)),
    ETHERWARP_AND_INSTANT(
        "etherwarp and instant transmission", setOf(TeleportKind.ETHER_TRANSMISSION, TeleportKind.INSTANT_TRANSMISSION),
    ),
    NONE("none", emptySet());

    fun shows(kind: TeleportKind) = kind in shown

    companion object {
        fun fromLabel(label: String): TransmissionOverlay = entries.firstOrNull { it.label == label } ?: ETHERWARP
    }
}

internal data class BlockTarget(val x: Int, val y: Int, val z: Int)

internal data class TeleportTarget(val block: BlockTarget, val valid: Boolean)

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

internal enum class EtherwarpBlock(val stopsRay: Boolean, val validSpace: Boolean) {
    OPEN(stopsRay = false, validSpace = true),
    RAY_ONLY(stopsRay = false, validSpace = false),
    FOOT_SOLID(stopsRay = true, validSpace = true),
    SOLID(stopsRay = true, validSpace = false),
}

internal interface TeleportBlocks {
    fun etherwarp(x: Int, y: Int, z: Int): EtherwarpBlock
    fun standHeight(x: Int, y: Int, z: Int): Int
    fun transmissionPassable(x: Int, y: Int, z: Int): Boolean
}

internal object TeleportLogic {
    private val witherImpactItems = setOf("NECRON_BLADE", "ASTRAEA", "HYPERION", "SCYLLA", "VALKYRIE")
    private val witherImpactScrolls = setOf("IMPLOSION_SCROLL", "SHADOW_WARP_SCROLL", "WITHER_SHIELD_SCROLL")
    private val leechRanges = mapOf("ASPECT_OF_THE_LEECH_1" to 3, "ASPECT_OF_THE_LEECH_2" to 4, "ASPECT_OF_THE_LEECH_3" to 5)
    private const val INSTANT_RANGE = 8
    private const val ETHER_RANGE = 57
    private const val SINRECALL_RANGE = 4
    private const val WITHER_IMPACT_RANGE = 10
    private const val STANDING_EYE_HEIGHT = 1.62
    private const val SNEAKING_EYE_HEIGHT = 1.27
    private const val LEGACY_SNEAKING_EYE_HEIGHT = 1.54

    fun eyeHeight(sneaking: Boolean, legacySneak: Boolean = false) = when {
        !sneaking -> STANDING_EYE_HEIGHT
        legacySneak -> LEGACY_SNEAKING_EYE_HEIGHT
        else -> SNEAKING_EYE_HEIGHT
    }

    fun ability(
        itemId: String?, tunedTransmission: Int, etherMerged: Boolean, sneaking: Boolean, abilityScrolls: Set<String> = emptySet(),
    ): TeleportAbility? = when (itemId) {
        "ASPECT_OF_THE_END", "ASPECT_OF_THE_VOID" ->
            if (sneaking && etherMerged) TeleportAbility(TeleportKind.ETHER_TRANSMISSION, ETHER_RANGE + tunedTransmission)
            else TeleportAbility(TeleportKind.INSTANT_TRANSMISSION, INSTANT_RANGE + tunedTransmission)
        "ETHERWARP_CONDUIT" -> TeleportAbility(TeleportKind.ETHER_TRANSMISSION, ETHER_RANGE + tunedTransmission)
        "SINSEEKER_SCYTHE" -> TeleportAbility(TeleportKind.SINRECALL_TRANSMISSION, SINRECALL_RANGE + tunedTransmission)
        in witherImpactItems ->
            if ("ULTIMATE_WITHER_SCROLL" in abilityScrolls || abilityScrolls.containsAll(witherImpactScrolls)) {
                TeleportAbility(TeleportKind.WITHER_IMPACT, WITHER_IMPACT_RANGE)
            } else null
        else -> leechRanges[itemId]?.let { TeleportAbility(TeleportKind.WEIRD_TRANSMISSION, it) }
    }

    fun target(
        ability: TeleportAbility, x: Double, y: Double, z: Double, dx: Double, dy: Double, dz: Double, blocks: TeleportBlocks,
    ): TeleportTarget? = when (ability.kind) {
        TeleportKind.ETHER_TRANSMISSION -> etherwarp(x, y, z, dx, dy, dz, ability.range, blocks)
        TeleportKind.INSTANT_TRANSMISSION, TeleportKind.SINRECALL_TRANSMISSION, TeleportKind.WITHER_IMPACT,
        TeleportKind.WEIRD_TRANSMISSION ->
            straightLine(x, y, z, dx, dy, dz, ability.range, blocks)?.let { TeleportTarget(it, valid = true) }
    }

    fun straightLine(
        x: Double, y: Double, z: Double, dx: Double, dy: Double, dz: Double, range: Int, blocks: TeleportBlocks,
    ): BlockTarget? {
        fun open(bx: Int, by: Int, bz: Int) = blocks.transmissionPassable(bx, by, bz)
        var eyeBlock: BlockTarget? = null
        for (step in 0..range) {
            val bx = floor(x + dx * step).toInt()
            val by = floor(y + dy * step).toInt()
            val bz = floor(z + dz * step).toInt()
            val blocked = !open(bx, by, bz) || (step > 0 && !open(bx, by + 1, bz))
            if (blocked) break
            eyeBlock = BlockTarget(bx, by, bz)
        }
        val landed = eyeBlock ?: return null
        val feetY = if (open(landed.x, landed.y - 1, landed.z)) landed.y - 1 else landed.y
        return BlockTarget(landed.x, feetY - 1, landed.z)
    }

    fun etherwarp(
        x: Double, y: Double, z: Double, dx: Double, dy: Double, dz: Double, range: Int, blocks: TeleportBlocks,
    ): TeleportTarget? {
        val hit = firstSolid(x, y, z, dx, dy, dz, range.toDouble(), blocks) ?: return null
        val feetY = hit.y + blocks.standHeight(hit.x, hit.y, hit.z)
        val room = blocks.etherwarp(hit.x, feetY, hit.z).validSpace &&
            blocks.etherwarp(hit.x, feetY + 1, hit.z).validSpace
        return TeleportTarget(hit, room)
    }

    fun firstSolid(
        x: Double, y: Double, z: Double, dx: Double, dy: Double, dz: Double, range: Double, blocks: TeleportBlocks,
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
            if (blocks.etherwarp(bx, by, bz).stopsRay) return BlockTarget(bx, by, bz)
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
