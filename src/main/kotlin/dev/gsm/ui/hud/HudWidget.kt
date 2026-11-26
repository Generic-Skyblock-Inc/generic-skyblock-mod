package dev.gsm.ui.hud

import dev.gsm.core.config.HudElementSetting
import dev.gsm.core.feature.Feature

fun interface HudRenderer {
    fun prepare(preview: Boolean): HudContent?
}

class HudWidget internal constructor(
    val feature: Feature,
    val setting: HudElementSetting,
    internal val renderer: HudRenderer,
) {
    val id: String = "${feature.id}.${setting.id}"
}
