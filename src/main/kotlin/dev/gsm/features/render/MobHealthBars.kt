package dev.gsm.features.render

import dev.gsm.GsmMod
import dev.gsm.core.event.NameTagRenderEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.decoration.ArmorStand
import kotlin.math.roundToInt

@GsmFeature
internal object MobHealthBars : Feature(
    "mob_health_bars", "Mob Health Bars", "shows mob health as a bar in the name tag", Category.RENDER,
) {
    private val segments = slider("segments", "Bar Length", 20.0, 5.0..40.0)
    private val keepNumbers = toggle("keep_numbers", "Keep Health Numbers", true)
    private val skipFullHealth = toggle("skip_full_health", "No Bar at Full Health")
    private val cache = EntityLabelCache()
    private var length = 20
    private var numbers = true
    private var skipFull = false
    private val transform: (Component) -> Component? = { HealthBarLogic.withBar(it, length, numbers, skipFull) }

    init {
        listen<NameTagRenderEvent>(GsmMod.events, handler = ::rewrite)
        GsmMod.events.subscribe<WorldChangeEvent> { cache.clear() }
    }

    override fun onDisable() {
        cache.clear()
    }

    private fun rewrite(event: NameTagRenderEvent) {
        val stand = event.entity as? ArmorStand ?: return
        if (!stand.isInvisible) return
        val key = stand.customName ?: return
        length = segments.value.roundToInt()
        numbers = keepNumbers.value
        skipFull = skipFullHealth.value
        val settings = length * 4 + (if (numbers) 1 else 0) + (if (skipFull) 2 else 0)
        cache.resolve(stand.id, key, settings, event.name, transform)?.let(event::replace)
    }
}
