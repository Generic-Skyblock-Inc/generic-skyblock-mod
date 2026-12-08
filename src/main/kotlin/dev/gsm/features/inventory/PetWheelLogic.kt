package dev.gsm.features.inventory

import dev.gsm.util.stripFormatting
import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin

@Serializable
internal data class PetWheelPet(
    val uuid: String? = null, val name: String, val rarity: String? = null, val texture: String? = null, val page: Int? = null,
) {
    fun sameAs(other: PetWheelPet): Boolean =
        if (uuid != null && other.uuid != null) uuid == other.uuid else name.equals(other.name, ignoreCase = true)
}

@Serializable
internal data class PetWheelFile(val pets: List<PetWheelPet> = emptyList())

internal enum class PetWheelToggle { ADDED, REMOVED, FULL }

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
}

internal class PetPageSearch(val pet: PetWheelPet, now: Long) {
    private var expiresAt: Long? = now + PAGE_TIMEOUT
    private var page: Int? = null
    private var direction = 1
    private var expectedPage = pet.page

    fun visit(current: Int?, now: Long): Boolean {
        if (expiresAt?.let { now > it } == true) return false
        expiresAt = null
        if (current != null && current != page) {
            page?.let { direction = current.compareTo(it) }
            page = current
        }
        return true
    }

    fun leftPage(now: Long) {
        expiresAt = now + PAGE_TIMEOUT
    }

    fun arrow(previous: Boolean, next: Boolean): String? {
        val current = page
        if (expectedPage == current && (previous || next)) expectedPage = null
        val step = if (expectedPage != null && current != null) checkNotNull(expectedPage).compareTo(current) else direction
        return when {
            next && (step > 0 || !previous) -> "next page"
            previous -> "previous page"
            else -> null
        }
    }

    private companion object {
        const val PAGE_TIMEOUT = 5_000L
    }
}

internal object PetWheelGeometry {
    data class Point(val x: Double, val y: Double)

    fun atCursor(x: Double, y: Double, centerX: Int, centerY: Int, count: Int, deadzone: Double): Int? =
        segmentAt(x - centerX, y - centerY, count, deadzone)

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
