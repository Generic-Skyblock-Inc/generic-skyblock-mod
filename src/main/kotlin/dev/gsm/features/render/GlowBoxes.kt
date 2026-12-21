package dev.gsm.features.render

import dev.gsm.GsmMod
import dev.gsm.core.event.EntityGlowCheck
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.features.dungeons.DungeonClass
import dev.gsm.features.dungeons.DungeonState
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.interpolatedBox
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap
import net.minecraft.util.ARGB
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.AABB

@GsmFeature
internal object GlowBoxes : Feature(
    "glow_boxes", "Glow Boxes", "replaces glow with a box of the same color", Category.RENDER,
) {
    private const val BOX_INFLATE = 0.1

    private val lineWidth = group("Style") { stepper("line_width", "Line Width", 2.5, 1.0..10.0, 0.5) { "%.1f".format(it) } }
    private val fill = group("Style") { toggle("fill", "Fill", true) }
    private val fillOpacity = group("Style") { slider("fill_opacity", "Fill Opacity", 0.35, 0.05..1.0) { fill.value } }
    private val classColors = group("Colors") {
        toggle("class_colors", "Class Colors in Dungeons", true).describedAs("teammates get their class color")
    }
    private val customColors = group("Colors") {
        toggle("custom_colors", "Custom Colors").describedAs("your colors instead of the glow color")
    }
    private val outlineColor = group("Colors") { color("outline_color", "Outline Color", 0x55FFFF, visibleWhen = { customColors.value }) }
    private val fillColor = group("Colors") {
        color("fill_color", "Fill Color", 0x55FFFF, visibleWhen = { customColors.value && fill.value })
    }

    private val glowing = Reference2IntOpenHashMap<Entity>()

    init {
        listen<EntityGlowCheck>(GsmMod.events) { check ->
            if (!GlowBoxLogic.hasHitbox(check.entity.bbWidth, check.entity.bbHeight)) return@listen
            glowing.put(check.entity, check.color)
            check.hide()
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { glowing.clear() }
    }

    override fun onDisable() = glowing.clear()

    private fun render(event: WorldRenderEvent) {
        if (glowing.isEmpty()) return
        val camera = WorldRenderUtil.cameraPos(event.context)
        val filled = fill.value
        val fillAlpha = fillOpacity.value.toFloat()
        val customStroke = outlineColor.value.takeIf { customColors.value }
        val customFill = fillColor.value.takeIf { customColors.value }
        val teammates = if (classColors.value) DungeonState.teammates else emptyMap()
        val boxes = ArrayList<GlowBox>(glowing.size)
        for (entry in glowing.reference2IntEntrySet()) {
            val entity = entry.key
            if (entity.isRemoved) continue
            val bounds = entity.interpolatedBox(event.tickDelta, BOX_INFLATE)
            if (bounds.contains(camera)) continue
            val classColor = (entity as? Player)?.let { GlowBoxLogic.teammateClass(it.gameProfile.name(), teammates) }?.color
            val stroke = GlowBoxLogic.boxColor(entry.intValue, customStroke, classColor)
            val inside = GlowBoxLogic.boxColor(entry.intValue, customFill, classColor)
            boxes += GlowBox(bounds, ARGB.opaque(stroke), if (filled) ColorUtil.withAlpha(inside, fillAlpha) else 0)
        }
        glowing.clear()
        if (boxes.isEmpty()) return
        val width = lineWidth.value.toFloat()
        WorldRenderUtil.drawGizmos(event.context) {
            for (box in boxes) WorldRenderUtil.emitBox(this, box.bounds, box.strokeArgb, box.fillArgb, width)
        }
    }

    private class GlowBox(val bounds: AABB, val strokeArgb: Int, val fillArgb: Int)
}

internal object GlowBoxLogic {
    fun hasHitbox(width: Float, height: Float): Boolean = width > 0f && height > 0f

    fun teammateClass(name: String, teammates: Map<String, DungeonClass>): DungeonClass? = teammates[name.lowercase()]

    fun boxColor(glow: Int, custom: Int?, classColor: Int?): Int = classColor ?: custom ?: glow
}
