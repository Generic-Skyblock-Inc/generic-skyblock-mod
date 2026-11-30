package dev.gsm.features.events.diana

import net.minecraft.core.BlockPos
import kotlin.math.abs
import kotlin.math.floor

internal enum class ParticleKind { ENCHANT, ENCHANTED_HIT, CRIT, DRIPPING_LAVA, DUST, LARGE_SMOKE }

internal data class DianaParticle(
    val kind: ParticleKind,
    val x: Double,
    val y: Double,
    val z: Double,
    val xDist: Float,
    val yDist: Float,
    val zDist: Float,
    val speed: Float,
    val count: Int,
) {
    val burrowBlock: BlockPos get() = BlockPos(floor(x).toInt(), floor(y).toInt() - 1, floor(z).toInt())
}

internal enum class BurrowType(val label: String) {
    START("start"),
    MOB("mob"),
    TREASURE("treasure"),
    UNKNOWN("burrow"),
}

internal enum class ArrowColor(val range: IntRange) {
    NEAR(0..117),
    MEDIUM(112..282),
    FAR(281..600),
}

internal sealed interface ParticleSignal {
    data class Burrow(val type: BurrowType) : ParticleSignal
    data object Gone : ParticleSignal
    data object SpadeTrail : ParticleSignal
    data class Arrow(val color: ArrowColor) : ParticleSignal
}

internal object BurrowParticles {
    fun classify(particle: DianaParticle): ParticleSignal? = with(particle) {
        when (kind) {
            ParticleKind.ENCHANT ->
                if (count == 5 && speed == 0.05f && spread(0.5f, 0.4f, 0.5f)) ParticleSignal.Burrow(BurrowType.UNKNOWN) else null
            ParticleKind.ENCHANTED_HIT ->
                if (count == 4 && speed == 0.01f && spread(0.5f, 0.1f, 0.5f)) ParticleSignal.Burrow(BurrowType.START) else null
            ParticleKind.CRIT -> when {
                count == 3 && speed == 0.01f && spread(0.5f, 0.1f, 0.5f) -> ParticleSignal.Burrow(BurrowType.MOB)
                count == 1 && speed == 0f && spread(0.05f, 0f, 0.05f) -> ParticleSignal.Burrow(BurrowType.UNKNOWN)
                else -> null
            }
            ParticleKind.DRIPPING_LAVA -> when {
                count == 2 && speed == 0.01f && spread(0.35f, 0.1f, 0.35f) -> ParticleSignal.Burrow(BurrowType.TREASURE)
                count == 2 && speed == -0.5f -> ParticleSignal.SpadeTrail
                else -> null
            }
            ParticleKind.DUST -> if (count == 0 && speed == 1f) arrowColor(xDist, yDist, zDist)?.let(ParticleSignal::Arrow) else null
            ParticleKind.LARGE_SMOKE -> if (speed == 0.01f && xDist == 0f && yDist == 0f && zDist == 0f) ParticleSignal.Gone else null
        }
    }

    private fun DianaParticle.spread(x: Float, y: Float, z: Float) =
        close(xDist, x) && close(yDist, y) && close(zDist, z)

    private fun close(value: Float, expected: Float) = abs(value - expected) < SPREAD_TOLERANCE

    private fun arrowColor(red: Float, green: Float, blue: Float): ArrowColor? = when {
        red == 0f && green == 128f && blue == 0f -> ArrowColor.NEAR
        red == 255f && green == 255f && blue == 0f -> ArrowColor.MEDIUM
        red == 255f && green == 0f && blue == 0f -> ArrowColor.FAR
        else -> null
    }

    private const val SPREAD_TOLERANCE = 0.005f
}
