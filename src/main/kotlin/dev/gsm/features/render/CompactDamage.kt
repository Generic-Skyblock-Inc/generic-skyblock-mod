package dev.gsm.features.render

import dev.gsm.GsmMod
import dev.gsm.core.event.NameTagRenderEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.ui.screen.FeaturePreview
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiRect
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.decoration.ArmorStand
import kotlin.math.roundToInt

@GsmFeature
internal object CompactDamage : Feature(
    "compact_damage", "Compact Damage", "shortens damage numbers like 1,234,567 to 1.23m", Category.RENDER,
), FeaturePreview {
    private val precision = slider("precision", "Significant Digits", 3.0, 1.0..6.0)
    private val cache = EntityLabelCache()
    private var digits = 3
    override val previewHeight get() = CompactDamagePreview.HEIGHT
    private val transform: (Component) -> Component? = { CompactDamageLogic.compact(it, digits) }

    init {
        listen<NameTagRenderEvent>(GsmMod.events, priority = 10, handler = ::rewrite)
        GsmMod.events.subscribe<WorldChangeEvent> { cache.clear() }
    }

    override fun onDisable() {
        cache.clear()
    }

    override fun drawPreview(draw: UiDraw, area: UiRect) = CompactDamagePreview.draw(draw, area, precision.value.roundToInt())

    private fun rewrite(event: NameTagRenderEvent) {
        val stand = event.entity as? ArmorStand ?: return
        if (!stand.isInvisible) return
        val key = stand.customName ?: return
        digits = precision.value.roundToInt()
        cache.resolve(stand.id, key, digits, event.name, transform)?.let(event::replace)
    }
}
