package dev.gsm.features.farming

import dev.gsm.features.farming.GardenSuiteLogic.Crop
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.block.state.properties.IntegerProperty
import kotlin.math.floor

internal object FarmingSpeed {
    private val defaults = mapOf(
        Crop.WHEAT to 93, Crop.CARROT to 93, Crop.POTATO to 93, Crop.NETHER_WART to 93,
        Crop.PUMPKIN to 155, Crop.MELON to 155, Crop.COCOA to 155,
        Crop.CANE to 328, Crop.SUNFLOWER to 328, Crop.MOONFLOWER to 328, Crop.WILD_ROSE to 328,
        Crop.CACTUS to 464, Crop.MUSHROOM to 233,
    )
    private val customEntry = Regex("""(\D+?)\s*:?\s*(\d+)""")
    private const val MAX_SPEED = 500
    private const val HUNDREDTHS = 100.0

    fun optimal(crop: Crop, custom: Map<Crop, Int>): Int = custom[crop] ?: defaults.getValue(crop)

    fun customSpeeds(text: String): Map<Crop, Int> = buildMap {
        for (entry in text.split(',', ';')) {
            val match = customEntry.matchEntire(entry.trim()) ?: continue
            val speed = match.groupValues[2].toIntOrNull()?.takeIf { it in 1..MAX_SPEED } ?: continue
            for (crop in cropsNamed(match.groupValues[1])) put(crop, speed)
        }
    }

    fun walkSpeed(baseMovementSpeed: Double): Int = floor(Math.round(baseMovementSpeed * 1000 * HUNDREDTHS) / HUNDREDTHS).toInt()

    fun walkSpeed(player: LivingEntity): Int = walkSpeed(player.getAttributeBaseValue(Attributes.MOVEMENT_SPEED))

    private fun cropsNamed(raw: String): List<Crop> {
        val name = raw.trim().lowercase()
        if (name.isEmpty()) return emptyList()
        GardenSuiteLogic.cropByName(name)?.let { return listOf(it) }
        return Crop.entries.filter { name in it.displayName.lowercase() }
    }
}

internal object CropBreaks {
    private class Grown(val crop: Crop, val age: IntegerProperty, val ripe: Int)

    private val grown = mapOf(
        Blocks.WHEAT to Grown(Crop.WHEAT, BlockStateProperties.AGE_7, BlockStateProperties.MAX_AGE_7),
        Blocks.CARROTS to Grown(Crop.CARROT, BlockStateProperties.AGE_7, BlockStateProperties.MAX_AGE_7),
        Blocks.POTATOES to Grown(Crop.POTATO, BlockStateProperties.AGE_7, BlockStateProperties.MAX_AGE_7),
        Blocks.NETHER_WART to Grown(Crop.NETHER_WART, BlockStateProperties.AGE_3, BlockStateProperties.MAX_AGE_3),
        Blocks.COCOA to Grown(Crop.COCOA, BlockStateProperties.AGE_2, BlockStateProperties.MAX_AGE_2),
    )
    private val whole = mapOf(
        Blocks.PUMPKIN to Crop.PUMPKIN, Blocks.CARVED_PUMPKIN to Crop.PUMPKIN, Blocks.MELON to Crop.MELON,
        Blocks.SUGAR_CANE to Crop.CANE, Blocks.CACTUS to Crop.CACTUS,
        Blocks.RED_MUSHROOM to Crop.MUSHROOM, Blocks.BROWN_MUSHROOM to Crop.MUSHROOM, Blocks.ROSE_BUSH to Crop.WILD_ROSE,
    )

    fun crop(state: BlockState, night: Boolean): Crop? {
        val block = state.block
        if (block === Blocks.SUNFLOWER) return if (night) Crop.MOONFLOWER else Crop.SUNFLOWER
        whole[block]?.let { return it }
        val seeded = grown[block] ?: return null
        return seeded.crop.takeIf { state.hasProperty(seeded.age) && state.getValue(seeded.age) == seeded.ripe }
    }
}

internal class BlocksPerSecond {
    private val breaks = ArrayDeque<Long>()
    private var startedAt = 0L
    private var crop: Crop? = null

    fun record(now: Long, broken: Crop) {
        val last = breaks.lastOrNull()
        if (last == null || now - last > PAUSE_MS || broken != crop) {
            breaks.clear()
            startedAt = now
            crop = broken
        }
        breaks.addLast(now)
        trim(now)
    }

    fun rate(now: Long): Double? {
        val last = breaks.lastOrNull() ?: return null
        if (now - last > PAUSE_MS) {
            breaks.clear()
            return null
        }
        val farmed = now - startedAt
        if (farmed < MIN_SPAN_MS) return null
        trim(now)
        if (breaks.size < MIN_BREAKS) return null
        return breaks.size * 1_000.0 / farmed.coerceAtMost(WINDOW_MS)
    }

    fun farming(now: Long, held: Crop?): Boolean {
        val last = breaks.lastOrNull() ?: return false
        return held != null && held == crop && now - last <= ACTIVE_MS && rate(now) != null
    }

    fun clear() {
        breaks.clear()
        crop = null
    }

    private fun trim(now: Long) {
        while (breaks.isNotEmpty() && now - breaks.first() >= WINDOW_MS) breaks.removeFirst()
    }

    private companion object {
        const val WINDOW_MS = 3_000L
        const val PAUSE_MS = 2_000L
        const val ACTIVE_MS = 1_000L
        const val MIN_SPAN_MS = 1_000L
        const val MIN_BREAKS = 5
    }
}

internal class SpeedWarning {
    private var crop: Crop? = null
    private var heldSince = 0L
    private var warned: Pair<Crop, Int>? = null

    fun check(crop: Crop?, current: Int, optimal: Int?, farming: Boolean, now: Long): Boolean {
        if (crop != this.crop) {
            this.crop = crop
            heldSince = now
        }
        if (crop == null || optimal == null) return false
        if (current == optimal) {
            warned = null
            return false
        }
        if (!farming || now - heldSince < SWITCH_GRACE_MS) return false
        val mismatch = crop to current
        if (mismatch == warned) return false
        warned = mismatch
        return true
    }

    fun clear() {
        crop = null
        warned = null
    }

    private companion object {
        const val SWITCH_GRACE_MS = 1_500L
    }
}
