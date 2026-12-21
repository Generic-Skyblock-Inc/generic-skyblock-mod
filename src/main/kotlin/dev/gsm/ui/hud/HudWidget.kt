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
    val islands: Set<SkyBlockIsland> = feature.islands,
) {
    val id: String = "${feature.id}.${setting.id}"
    val label: String get() = (if (feature.settings.count { it is HudElementSetting } > 1) setting.name else feature.name).trimEnd('.')

    val shown: Boolean get() = feature.enabled && setting.visibleWhen()
    val offInSettings: Boolean get() = feature.enabled && !setting.visibleWhen() && setting.onToggle == null
    val canToggle: Boolean get() = if (setting.onToggle != null) feature.enabled || feature.toggleable else feature.toggleable

    internal fun toggle(): Boolean {
        val toggleSetting = setting.onToggle
        if (toggleSetting != null) {
            if (shown) {
                toggleSetting(false)
                return true
            }
            if (!feature.enabled) {
                if (!feature.toggleable) return false
                feature.enabled = true
            }
            toggleSetting(true)
            return shown
        }
        if (offInSettings || !feature.toggleable) return false
        feature.enabled = !feature.enabled
        return true
    }

    internal fun matchesEditorFilters(enabledOnly: Boolean, world: HudWorld?) =
        (!enabledOnly || shown) && (world == null || world.shows(this))
}
