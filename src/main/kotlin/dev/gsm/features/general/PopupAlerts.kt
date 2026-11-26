package dev.gsm.features.general

import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.ui.popup.PopupManager
import dev.gsm.ui.popup.PopupState
import dev.gsm.ui.popup.ToastCorner
import net.minecraft.sounds.SoundEvents

internal object PopupAlerts : Feature(
    "popup_alerts", "Popup Alerts", "show popup alerts and toast notifications", Category.GENERAL,
    defaultEnabled = true,
) {
    val toastsEnabled = toggle("toasts_enabled", "Toasts", true)
    val bannersEnabled = toggle("banners_enabled", "Banners", true)
    val toastCorner = dropdown("toast_corner", "Toast corner", ToastCorner.entries.map { it.name }, ToastCorner.TOP_RIGHT.name)
    val bannerYOffset = slider("banner_y_offset", "Banner Y offset", 12.0, 0.0..96.0)
    val scale = slider("scale", "Scale", 1.0, 0.7..1.5)
    val durationSec = slider("duration_sec", "Duration (seconds)", 3.5, 2.0..8.0)
    val maxToasts = slider("max_toasts", "Max toasts", PopupState.DEFAULT_MAX_TOASTS.toDouble(), 1.0..5.0)
    val soundEnabled = toggle("sound_enabled", "Sound", true)
    val soundVolume = slider("sound_volume", "Sound volume", 0.7, 0.0..1.0)

    val testToast = action("test_toast", "Test toast") {
        PopupManager.toast("Test toast", "Popup preview", sound = SoundEvents.EXPERIENCE_ORB_PICKUP, tag = "popup_alerts:test_toast")
    }

    val testBanner = action("test_banner", "Test banner") {
        PopupManager.banner("Test banner", "Popup preview", sound = SoundEvents.EXPERIENCE_ORB_PICKUP, tag = "popup_alerts:test_banner")
    }

    override fun onDisable() = PopupManager.clear()
}
