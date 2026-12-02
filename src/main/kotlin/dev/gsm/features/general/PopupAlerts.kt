package dev.gsm.features.general

import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.ui.popup.PopupManager
import dev.gsm.ui.popup.PopupState
import dev.gsm.ui.popup.ToastCorner
import net.minecraft.sounds.SoundEvents

@GsmFeature
internal object PopupAlerts : Feature(
    "popup_alerts", "Popup Alerts", "", Category.GENERAL,
    defaultEnabled = true,
) {
    val toastsEnabled = toggle("toasts_enabled", "toasts", true)
    val bannersEnabled = toggle("banners_enabled", "banners", true)
    val toastCorner = dropdown("toast_corner", "toast corner", ToastCorner.entries.map(ToastCorner::label), ToastCorner.TOP_RIGHT.label)
    val bannerYOffset = slider("banner_y_offset", "banner y offset", 16.0, 0.0..240.0)
    val scale = slider("scale", "scale", 1.0, 0.7..1.5)
    val durationSec = slider("duration_sec", "duration in seconds", 3.5, 2.0..8.0)
    val maxToasts = slider("max_toasts", "max toasts", PopupState.DEFAULT_MAX_TOASTS.toDouble(), 1.0..5.0)
    val soundEnabled = toggle("sound_enabled", "sound", true)
    val soundVolume = slider("sound_volume", "sound volume", 0.7, 0.0..1.0) { soundEnabled.value }

    private var previewIndex = 0
    private val previewToasts = listOf(
        Triple("visitor arrived", "visitor queue is full (5/5)", 0xFF4A8CF7.toInt()),
        Triple("rare drop", "hyperion, est. 1.4b coins", 0xFFFFAA00.toInt()),
        Triple("boss slain", "ttk: 14.2s", 0xFF55FF55.toInt()),
        Triple("composter empty", "organic matter and fuel low", 0xFFFF5555.toInt()),
    )

    val testToast = action("test_toast", "test toast") {
        val (title, subtitle, color) = previewToasts[previewIndex++ % previewToasts.size]
        PopupManager.toast(title, subtitle, accentColor = color, sound = SoundEvents.EXPERIENCE_ORB_PICKUP)
    }

    val testBanner = action("test_banner", "test banner") {
        PopupManager.banner("test banner", "popup preview", sound = SoundEvents.EXPERIENCE_ORB_PICKUP, tag = "popup_alerts:test_banner")
    }

    override fun onDisable() = PopupManager.clear()
}
