package dev.gsm.features.inventory

import net.minecraft.client.gui.GuiGraphicsExtractor
import org.joml.Vector2f
import kotlin.math.atan2

internal data class SlotArrow(val from: Vector2f, val tip: Vector2f) {
    fun draw(graphics: GuiGraphicsExtractor, color: Int) {
        val length = from.distance(tip)
        val pose = graphics.pose()
        pose.pushMatrix()
        pose.translate(tip.x, tip.y)
        pose.rotate(atan2(tip.y - from.y, tip.x - from.x))
        for ((width, shade) in listOf(LINE_WIDTH + 2 * OUTLINE to OUTLINE_COLOR, LINE_WIDTH to color)) {
            graphics.bar(-length, -HEAD_LENGTH / 2, 0f, width, shade)
            for (side in listOf(-1f, 1f)) graphics.bar(-HEAD_LENGTH, 0f, side * HEAD_ANGLE, width, shade)
        }
        pose.popMatrix()
    }

    private fun GuiGraphicsExtractor.bar(start: Float, end: Float, angle: Float, width: Float, color: Int) {
        val pose = pose()
        pose.pushMatrix()
        pose.rotate(angle)
        pose.translate(start, -width / 2)
        pose.scale(end - start, width)
        fill(0, 0, 1, 1, color)
        pose.popMatrix()
    }

    companion object {
        private const val LINE_WIDTH = 1.5f
        private const val OUTLINE = 0.5f
        private const val OUTLINE_COLOR = 0xB0000000.toInt()
        private const val HEAD_LENGTH = 6f
        private const val HEAD_ANGLE = 0.6f
        private const val SLOT_EDGE = 9f
        private const val SHORTEST = 4f

        fun between(from: Vector2f, to: Vector2f): SlotArrow? = trimmed(from, to, SLOT_EDGE)

        fun toCursor(from: Vector2f, x: Float, y: Float): SlotArrow? = trimmed(from, Vector2f(x, y), 0f)

        private fun trimmed(from: Vector2f, to: Vector2f, tipGap: Float): SlotArrow? {
            val length = from.distance(to)
            if (length < SLOT_EDGE + tipGap + SHORTEST) return null
            val step = Vector2f(to).sub(from).div(length)
            return SlotArrow(Vector2f(step).mul(SLOT_EDGE).add(from), Vector2f(step).mul(-tipGap).add(to))
        }
    }
}
