package dev.gsm.ui.hud

import dev.gsm.core.config.HudElementSetting
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland

fun interface HudRenderer {
    fun prepare(preview: Boolean): HudContent?
}

enum class HudLayoutRole { WIDGET, SIDEBAR, OVERLAY }

class HudWidget internal constructor(
    val feature: Feature,
    val setting: HudElementSetting,
    internal val layoutRole: HudLayoutRole = HudLayoutRole.WIDGET,
    internal val renderer: HudRenderer,
    internal val everyFrame: Boolean,
) {
    val id: String = "${feature.id}.${setting.id}"

    internal fun matchesEditorFilters(enabledOnly: Boolean, island: SkyBlockIsland?) =
        (!enabledOnly || feature.enabled) && (island == null || island in feature.islands)
}
