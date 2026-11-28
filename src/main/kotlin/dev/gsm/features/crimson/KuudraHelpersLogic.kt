package dev.gsm.features.crimson

import dev.gsm.features.crimson.KuudraTracker.SupplyPile
import dev.gsm.util.stripFormatting
import net.minecraft.core.BlockPos
import net.minecraft.world.item.DyeColor
import net.minecraft.world.phys.Vec3
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

internal enum class PearlLineup(
    val label: String,
    val color: Int,
    val supply: SupplyPile?,
    val starts: List<BlockPos>,
    val targets: List<BlockPos>,
) {
    SHOP("Shop", 0xFFFF5555.toInt(), SupplyPile.SHOP,
        listOf(BlockPos(-71, 79, -135), BlockPos(-86, 78, -129)),
        listOf(BlockPos(-146, 107, -60), BlockPos(-147, 111, -69))),
    TRIANGLE("Triangle", 0xFFFF55FF.toInt(), SupplyPile.TRIANGLE,
        listOf(BlockPos(-68, 77, -123)),
        listOf(BlockPos(-149, 104, -70))),
    X("X", 0xFFFFFF55.toInt(), SupplyPile.X,
        listOf(BlockPos(-135, 77, -139)),
        listOf(BlockPos(-59, 115, -71))),
    X_CANNON("X Cannon", 0xFFFFFFFF.toInt(), SupplyPile.X_CANNON,
        listOf(BlockPos(-131, 79, -114)),
        listOf(BlockPos(-59, 106, -59), BlockPos(-51, 108, -67), BlockPos(-39, 93, -76))),
    SQUARE("Square", 0xFF55FFFF.toInt(), null,
        listOf(BlockPos(-141, 78, -91)),
        emptyList()),
    EQUALS("Equals", 0xFF55FF55.toInt(), SupplyPile.EQUALS,
        listOf(BlockPos(-66, 76, -88)),
        listOf(BlockPos(-168, 124, -118))),
    SLASH("Slash", 0xFF5555FF.toInt(), SupplyPile.SLASH,
        listOf(BlockPos(-115, 77, -69)),
        listOf(BlockPos(-65, 109, -162)));

    companion object {
        private val squareTargets = mapOf(
            SupplyPile.X_CANNON to BlockPos(-59, 106, -59),
            SupplyPile.X to BlockPos(-58, 127, -148),
            SupplyPile.SHOP to BlockPos(-146, 107, -60),
            SupplyPile.TRIANGLE to BlockPos(-149, 104, -70),
            SupplyPile.EQUALS to BlockPos(-168, 124, -118),
            SupplyPile.SLASH to BlockPos(-65, 109, -162),
        )

        private val partyMissing = Regex(
            """^Party > (?:\[[^\]]+] )?\w{1,16}: No ?(Triangle|X Cannon|xCannon|X|Equals|Slash|Square|Shop)!$""",
            RegexOption.IGNORE_CASE,
        )

        fun missingFromPartyChat(raw: String): PearlLineup? {
            val name = partyMissing.matchEntire(stripFormatting(raw).trim())?.groupValues?.get(1) ?: return null
            return when (name.lowercase().replace(" ", "")) {
                "triangle" -> TRIANGLE
                "x" -> X
                "xcannon" -> X_CANNON
                "equals" -> EQUALS
                "slash" -> SLASH
                "square" -> SQUARE
                "shop" -> SHOP
                else -> null
            }
        }

        fun squareTarget(missing: SupplyPile): BlockPos = squareTargets.getValue(missing)

        fun visible(player: BlockPos, missing: PearlLineup?, hideFar: Boolean): List<VisibleLineup> {
            val missingSupply = missing?.supply
            val closest = entries.minBy { lineup -> lineup.starts.minOf { it.distSqr(player) } }
            return entries.map { lineup ->
                val targets = when {
                    hideFar && lineup != closest -> emptyList()
                    lineup == SQUARE && missingSupply != null -> listOf(squareTarget(missingSupply))
                    lineup == SQUARE -> squareTargets.values.toList()
                    else -> lineup.targets
                }
                val dropOff = if (lineup == SQUARE) missingSupply else lineup.supply
                VisibleLineup(lineup, targets, dropOff.takeUnless { hideFar && lineup != closest })
            }
        }
    }
}

internal data class VisibleLineup(val lineup: PearlLineup, val targets: List<BlockPos>, val dropOff: SupplyPile?)

internal object PearlAim {
    private const val GRAVITY = 0.05
    private const val DRAG_PER_BLOCK = 0.0012
    private const val SPEED = 1.67
    private const val MARKER_DISTANCE = 10.0

    enum class Arc { LOB, FLAT }

    data class Aim(val arc: Arc, val pitchRadians: Double, val marker: Vec3)

    fun solve(eye: Vec3, target: Vec3): List<Aim> {
        val dx = target.x - eye.x
        val dz = target.z - eye.z
        val distance = hypot(dx, dz)
        if (distance < 1e-6) return emptyList()
        val dy = target.y - eye.y
        val gravity = GRAVITY * (1 + distance * DRAG_PER_BLOCK)
        val speedSq = SPEED * SPEED
        val discriminant = speedSq * speedSq - gravity * (gravity * distance * distance + 2 * dy * speedSq)
        if (discriminant < 0) return emptyList()
        val root = sqrt(discriminant)
        return listOf(Arc.LOB to speedSq + root, Arc.FLAT to speedSq - root).map { (arc, numerator) ->
            val pitch = atan(numerator / (gravity * distance))
            val horizontal = cos(pitch) * MARKER_DISTANCE
            val marker = Vec3(eye.x + dx / distance * horizontal, eye.y + sin(pitch) * MARKER_DISTANCE, eye.z + dz / distance * horizontal)
            Aim(arc, pitch, marker)
        }
    }

    fun dropOffTarget(pile: SupplyPile): Vec3 = Vec3(pile.x + 0.5, pile.y + 1.0, pile.z + 0.5)
}

internal enum class KuudraSpotKind(val label: String, val color: Int) {
    SAFE_SPOT("Safe spot", 0xFFFF55FF.toInt()),
    PEARL_SPOT("Pearl spot", 0xFF39757D.toInt()),
}

internal data class KuudraSpot(val kind: KuudraSpotKind, val position: BlockPos)

internal object KuudraSpots {
    private val safeSpots = listOf(
        BlockPos(-43, 120, -149), BlockPos(-97, 157, -112), BlockPos(-70, 79, -134), BlockPos(-110, 155, -106),
        BlockPos(-105, 157, -100), BlockPos(-106, 165, -101), BlockPos(-134, 77, -138), BlockPos(-113, 77, -68),
        BlockPos(-67, 77, -122), BlockPos(-85, 78, -128), BlockPos(-95, 161, -105), BlockPos(-26, 126, -111),
        BlockPos(-103, 160, -109), BlockPos(-65, 76, -87), BlockPos(-140, 78, -90), BlockPos(-130, 79, -113),
        BlockPos(-45, 135, -138), BlockPos(-35, 138, -124),
    )
    private val pearlSpots = listOf(BlockPos(-141, 77, -91), BlockPos(-141, 76, -90), BlockPos(-90, 77, -128))

    val all: List<KuudraSpot> =
        safeSpots.map { KuudraSpot(KuudraSpotKind.SAFE_SPOT, it) } + pearlSpots.map { KuudraSpot(KuudraSpotKind.PEARL_SPOT, it) }
}

internal enum class ArrowPoisonStatus { NONE, LOW, ENOUGH }

internal object KuudraWarnings {
    const val TOXIC_ARROW_POISON = "TOXIC_ARROW_POISON"

    private val dangerColors = setOf(DyeColor.GREEN, DyeColor.LIME, DyeColor.YELLOW, DyeColor.ORANGE, DyeColor.PINK, DyeColor.RED)

    fun arrowPoison(count: Int, minimum: Int): ArrowPoisonStatus = when {
        count <= 0 -> ArrowPoisonStatus.NONE
        count < minimum -> ArrowPoisonStatus.LOW
        else -> ArrowPoisonStatus.ENOUGH
    }

    fun isDangerColor(color: DyeColor): Boolean = color in dangerColors

    fun isLowHealth(health: Int?, maxHealth: Int?, thresholdPercent: Double): Boolean {
        if (health == null || maxHealth == null || maxHealth <= 0) return false
        return health * 100.0 / maxHealth < thresholdPercent
    }
}
