package dev.gsm.features.settings

import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.ui.hud.HudFont
import dev.gsm.ui.skija.UiFont
import dev.gsm.ui.skija.UiTheme

@GsmFeature(order = -2)
object GsmSettings : Feature(
    "gsm_settings", "GSM Settings", "menu and hud look", Category.SETTINGS, defaultEnabled = true, toggleable = false,
) {
    private val menuFontChoice = group(MENU) { dropdown("menu_font", "Font", UiFont.entries.map(UiFont::label), UiFont.INTER.label) }
    val menuScale = group(MENU) {
        stepper("menu_scale", "Scale", 0.9, 0.75..1.5, 0.05) { "${Math.round(it * 100)}%" }
    }
    val accent = group(MENU) { color("accent_color", "Accent Color", UiTheme.DEFAULT_ACCENT, alpha = false) }
    private val hudFontChoice = group(HUD) { dropdown("hud_font", "Font", HudFont.entries.map(HudFont::label), HudFont.MINECRAFT.label) }
    val hudScale = group(HUD) { slider("hud_scale", "Scale", 1.0, 0.5..2.0) }.describedAs("multiplies the size of every widget")
    val hudShadow = group(HUD) { toggle("hud_shadow", "Text Shadow", true) }
    val skijaHudText = group(HUD) { toggle("skija_hud_text", "Skija HUD Text", true) }
    val hudOpacity = group(HUD) { slider("hud_opacity", "Background Opacity", 0.0, 0.0..1.0) }

    val menuFont get() = UiFont.entries.first { it.label == menuFontChoice.value }
    val hudFont get() = HudFont.entries.first { it.label == hudFontChoice.value }

    private const val MENU = "Menu"
    private const val HUD = "HUD"
}
