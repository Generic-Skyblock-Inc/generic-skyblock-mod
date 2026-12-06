package dev.gsm.features.render

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import net.minecraft.client.Minecraft
import net.minecraft.core.Holder
import net.minecraft.world.clock.WorldClock
import net.minecraft.world.clock.WorldClocks
import kotlin.math.roundToLong

@GsmFeature
internal object TimeChanger : Feature(
    "time_changer", "Time Changer", "overrides client world time", Category.RENDER,
) {
    private val preset = dropdown("preset", "Time Preset", TimePreset.entries.map(TimePreset::label), TimePreset.NOON.label)
    private val customTicks = stepper("custom_ticks", "Custom Ticks", 6000.0, 0.0..23999.0, 250.0,
        visibleWhen = { preset.value == TimePreset.CUSTOM.label }) { "${it.roundToLong()}" }

    private var lastRevision = -1L

    init {
        listen<ClientTickEvent>(GsmMod.events) { event ->
            val rev = configRevision.value
            if (rev != lastRevision) {
                lastRevision = rev
                event.client.level?.environmentAttributes()?.invalidateTickCache()
            }
        }
    }

    override fun onEnable() = invalidateCache()

    override fun onDisable() = invalidateCache()

    private fun invalidateCache() {
        val client: Minecraft? = Minecraft.getInstance()
        client?.level?.environmentAttributes()?.invalidateTickCache()
    }

    @JvmStatic
    fun overrideTicks(clock: Holder<WorldClock>, original: Long): Long {
        if (!enabled || !clock.`is`(WorldClocks.OVERWORLD)) return original
        return TimeChangerLogic.ticks(TimePreset.fromLabel(preset.value), customTicks.value)
    }
}

internal enum class TimePreset(val label: String, val fixedTicks: Long?) {
    DAWN("dawn", 0L),
    DAY("day", 1000L),
    NOON("noon", 6000L),
    SUNSET("sunset", 12500L),
    NIGHT("night", 15000L),
    MIDNIGHT("midnight", 18000L),
    CUSTOM("custom", null);

    companion object {
        fun fromLabel(label: String): TimePreset = entries.firstOrNull { it.label == label } ?: NOON
    }
}

internal object TimeChangerLogic {
    fun ticks(preset: TimePreset, customTicks: Double): Long =
        preset.fixedTicks ?: customTicks.roundToLong().coerceIn(0L, 23_999L)
}
