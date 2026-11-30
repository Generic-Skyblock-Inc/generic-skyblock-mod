package dev.gsm.features.dungeons.run

import net.minecraft.world.phys.AABB

internal class ClickedSecretBoxes {
    class Box(val area: AABB, val expiresAtTick: Long, val chest: Boolean) {
        var locked = false
            private set

        fun lock() {
            locked = true
        }
    }

    private val boxes = ArrayDeque<Box>()
    val active: List<Box> get() = boxes

    fun add(area: AABB, chest: Boolean, tick: Long, durationTicks: Long): Boolean {
        if (boxes.any { it.area.intersects(area) }) return false
        boxes.addLast(Box(area, tick + durationTicks, chest))
        return true
    }

    fun lockLastChest(): Boolean {
        val box = boxes.lastOrNull { it.chest } ?: return false
        box.lock()
        return true
    }

    fun expire(tick: Long) {
        boxes.removeAll { it.expiresAtTick <= tick }
    }

    fun clear() = boxes.clear()
}
