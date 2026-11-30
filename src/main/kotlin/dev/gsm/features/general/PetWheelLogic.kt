package dev.gsm.features.general

import dev.gsm.util.stripFormatting
import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin

@Serializable
internal data class PetWheelPet(val uuid: String? = null, val name: String, val rarity: String? = null, val texture: String? = null) {
    fun sameAs(other: PetWheelPet): Boolean =
        if (uuid != null && other.uuid != null) uuid == other.uuid else name.equals(other.name, ignoreCase = true)
}

@Serializable
internal data class PetWheelFile(val pets: List<PetWheelPet> = emptyList())

internal enum class PetWheelToggle { ADDED, REMOVED, FULL }

internal data class PetMenuSlot(val index: Int, val pet: PetWheelPet, val active: Boolean)

internal sealed interface PetMenuMatch {
    data object Loading : PetMenuMatch
    data object Missing : PetMenuMatch
    data object AlreadyActive : PetMenuMatch
    data class Click(val index: Int) : PetMenuMatch
}

internal object PetWheelLogic {
    const val MAX_PETS = 8
    private val levelPrefix = Regex("""^\[Lvl \d+]\s*""")

    fun petName(hoverName: String): String = stripFormatting(hoverName).trim().replace(levelPrefix, "").trim()

    fun toggle(favourites: List<PetWheelPet>, pet: PetWheelPet): Pair<List<PetWheelPet>, PetWheelToggle> {
        val existing = favourites.indexOfFirst { it.sameAs(pet) }
        return when {
            existing >= 0 -> favourites.filterIndexed { index, _ -> index != existing } to PetWheelToggle.REMOVED
            favourites.size >= MAX_PETS -> favourites to PetWheelToggle.FULL
            else -> favourites + pet to PetWheelToggle.ADDED
        }
    }

    fun match(target: PetWheelPet, menu: List<PetMenuSlot>): PetMenuMatch {
        if (menu.isEmpty()) return PetMenuMatch.Loading
        val slot = menu.firstOrNull { it.pet.sameAs(target) } ?: return PetMenuMatch.Missing
        return if (slot.active) PetMenuMatch.AlreadyActive else PetMenuMatch.Click(slot.index)
    }
}

internal object PetWheelGeometry {
    data class Point(val x: Double, val y: Double)

    fun segmentAt(dx: Double, dy: Double, count: Int, deadzone: Double): Int? {
        if (count <= 0 || hypot(dx, dy) < deadzone) return null
        val step = 2 * PI / count
        val offset = atan2(dy, dx) + PI / 2 + step / 2
        return Math.floorMod(floor(offset / step).toInt(), count)
    }

    fun segmentCenter(index: Int, count: Int, radius: Double): Point {
        val angle = -PI / 2 + index * 2 * PI / count
        return Point(cos(angle) * radius, sin(angle) * radius)
    }
}
