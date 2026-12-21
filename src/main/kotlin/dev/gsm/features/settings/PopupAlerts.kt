package dev.gsm.features.settings

import dev.gsm.core.config.ConfigManager
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.ui.popup.PopupHud
import dev.gsm.ui.popup.PopupLayout
import dev.gsm.ui.popup.PopupManager
import dev.gsm.ui.popup.PopupState
import dev.gsm.ui.popup.PopupStyle
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import net.minecraft.sounds.SoundEvents
import java.util.Locale

@GsmFeature
internal object PopupAlerts : Feature(
    "popup_alerts", "Popup Alerts", "toast and banner alert style and position", Category.SETTINGS,
    defaultEnabled = true,
) {
    private const val RETIRED_TOAST_CORNER = "toast_corner"
    private const val RETIRED_BANNER_Y_OFFSET = "banner_y_offset"
    private val legacyDefaultBannerOffsets = setOf(12.0, 16.0)
    private const val DEFAULT_BANNER_TOP = 8f
    private const val TOAST_MARGIN = PopupLayout.EDGE_MARGIN
    private const val TOAST_BOTTOM_MARGIN = PopupLayout.BOTTOM_MARGIN

    private var previewIndex = 0
    private val previewToasts = listOf(
        Triple("visitor arrived", "visitor queue is full (5/5)", 0xFF4A8CF7.toInt()),
        Triple("rare drop", "hyperion, est. 1.4b coins", 0xFFFFAA00.toInt()),
        Triple("boss slain", "ttk: 14.2s", 0xFF55FF55.toInt()),
        Triple("composter empty", "organic matter and fuel low", 0xFFFF5555.toInt()),
    )

    val toastsEnabled = group("Toasts") { toggle("toasts_enabled", "Toasts", true) }
    val toastPosition = group("Toasts") {
        hud(
            "toast_position", "Toast Position", HudBounds(x = -TOAST_MARGIN, y = -TOAST_BOTTOM_MARGIN, anchor = HudAnchor.BOTTOM_RIGHT),
            toggle = toastsEnabled,
        )
    }
    val maxToasts = group("Toasts") {
        slider("max_toasts", "Max Toasts", PopupState.DEFAULT_MAX_TOASTS.toDouble(), 1.0..5.0, visibleWhen = { toastsEnabled.value })
    }
    val testToast = group("Toasts") {
        action("test_toast", "Test Toast", visibleWhen = { toastsEnabled.value }) {
            val (title, subtitle, color) = previewToasts[previewIndex++ % previewToasts.size]
            PopupManager.toast(title, subtitle, accentColor = color, sound = SoundEvents.EXPERIENCE_ORB_PICKUP)
        }
    }

    val bannersEnabled = group("Banners") { toggle("banners_enabled", "Banners", true) }
    val bannerPosition = group("Banners") {
        hud(
            "banner_position", "Banner Position", HudBounds(y = DEFAULT_BANNER_TOP, anchor = HudAnchor.TOP_CENTER),
            toggle = bannersEnabled,
        )
    }
    val testBanner = group("Banners") {
        action("test_banner", "Test Banner", visibleWhen = { bannersEnabled.value }) {
            PopupManager.banner("test banner", "popup preview", sound = SoundEvents.EXPERIENCE_ORB_PICKUP, tag = "popup_alerts:test_banner")
        }
    }

    val scale = group("Style & Sound") {
        slider("scale", "Scale", 1.0, 0.7..1.5, visibleWhen = { toastsEnabled.value || bannersEnabled.value })
    }
    val durationSec = group("Style & Sound") {
        slider("duration_sec", "Duration in Seconds", 3.5, 2.0..8.0, visibleWhen = { toastsEnabled.value || bannersEnabled.value })
    }
    val soundEnabled = group("Style & Sound") {
        toggle("sound_enabled", "Sound", true, visibleWhen = { toastsEnabled.value || bannersEnabled.value })
    }
    val soundVolume = group("Style & Sound") {
        slider("sound_volume", "Sound Volume", 0.7, 0.0..1.0) { (toastsEnabled.value || bannersEnabled.value) && soundEnabled.value }
    }

    internal val retiredPositions = ConfigManager.RetiredMigration(this) { retired ->
        val corner = (retired[RETIRED_TOAST_CORNER] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val toastBounds = corner?.let(::legacyToastBounds)
        if (toastBounds != null && toastPosition.bounds == toastPosition.defaultValue) toastPosition.bounds = toastBounds
        val offset = (retired[RETIRED_BANNER_Y_OFFSET] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
        val bannerBounds = offset?.let(::legacyBannerBounds)
        if (bannerBounds != null && bannerPosition.bounds == bannerPosition.defaultValue) bannerPosition.bounds = bannerBounds
        setOf(RETIRED_TOAST_CORNER, RETIRED_BANNER_Y_OFFSET)
    }

    init {
        for ((style, setting) in listOf(PopupStyle.TOAST to toastPosition, PopupStyle.BANNER to bannerPosition)) {
            PopupHud.register(
                this, setting, PopupLayout.slot(style),
                drawPreview = { graphics, rect, alpha -> PopupManager.drawPreview(style, graphics, rect, alpha) },
                guiPerUnit = PopupHud::tooltipGuiPerUnit,
            )
        }
    }

    internal fun legacyToastBounds(corner: String): HudBounds? = when (corner.trim().lowercase(Locale.ROOT).replace('_', ' ')) {
        "top right", "bottom right" -> toastPosition.defaultValue
        "top left" -> HudBounds(x = TOAST_MARGIN, y = TOAST_MARGIN)
        "bottom left" -> HudBounds(x = TOAST_MARGIN, y = -TOAST_BOTTOM_MARGIN, anchor = HudAnchor.BOTTOM_LEFT)
        else -> null
    }

    internal fun legacyBannerBounds(offset: Double): HudBounds? = when {
        !offset.isFinite() -> null
        offset in legacyDefaultBannerOffsets -> bannerPosition.defaultValue
        else -> bannerPosition.defaultValue.copy(y = (offset.toFloat() * PopupHud.REFERENCE_GUI_PER_UNIT).coerceAtLeast(PopupLayout.EDGE_MARGIN))
    }

    override fun onDisable() = PopupManager.clear()
}
