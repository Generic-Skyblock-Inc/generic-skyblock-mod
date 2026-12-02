package dev.gsm.features.general

import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.ui.hud.HudFont
import dev.gsm.ui.skija.UiFont
import dev.gsm.ui.skija.UiTheme

@GsmFeature(order = -2)
object GsmSettings : Feature(
    "gsm_settings", "GSM Settings", "menu and hud look", Category.GENERAL, defaultEnabled = true, toggleable = false,
) {
    val uiMode = group(MENU) { dropdown("ui_mode", "UI Mode", listOf("Normal", CLICK_GUI_MODE), "Normal") }
    private val menuFontChoice = group(MENU) { dropdown("menu_font", "Font", UiFont.entries.map(UiFont::label), UiFont.INTER.label) }
    val menuScale = group(MENU) {
        stepper("menu_scale", "Scale", 0.9, 0.75..1.5, 0.05) { "${Math.round(it * 100)}%" }
    }
    val accent = group(MENU) { color("accent_color", "Accent color", UiTheme.DEFAULT_ACCENT, alpha = false) }
    private val hudFontChoice = group(HUD) { dropdown("hud_font", "Font", HudFont.entries.map(HudFont::label), HudFont.MINECRAFT.label) }
    val hudShadow = group(HUD) { toggle("hud_shadow", "Text shadow", true) }
    val skijaHudText = group(HUD) { toggle("skija_hud_text", "Skija HUD text", true) }
    val hudOpacity = group(HUD) { slider("hud_opacity", "Background opacity", 0.0, 0.0..1.0) }

    val usesClickGui get() = uiMode.value == CLICK_GUI_MODE
    val menuFont get() = UiFont.entries.first { it.label == menuFontChoice.value }
    val hudFont get() = HudFont.entries.first { it.label == hudFontChoice.value }

    private const val MENU = "Menu"
    private const val HUD = "HUD"
    private const val CLICK_GUI_MODE = "ClickGUI"
}
