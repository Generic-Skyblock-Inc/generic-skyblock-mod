package dev.gsm.ui.screen

import dev.gsm.GsmMod
import dev.gsm.core.config.HudElementSetting
import dev.gsm.core.config.SettingEntry
import dev.gsm.core.feature.Feature
import dev.gsm.features.settings.ConfigTransfer
import dev.gsm.features.settings.FeatureSettingsCodec
import dev.gsm.ui.skija.SettingControls
import dev.gsm.ui.skija.SkijaFonts
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiScroll
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.nowMs
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonInfo

internal interface FeaturePreview {
    val previewHeight: Float
    fun drawPreview(draw: UiDraw, area: UiRect)
}

internal class FeaturePane(editHud: (HudElementSetting) -> Unit) {
    private val scroll = UiScroll()
    private val controls = SettingControls({ GsmSkijaScreen.saveConfig() }, editHud)
    private var current: Feature? = null
    private var enableButton = UiRect(0f, 0f, 0f, 0f)
    private var reset = UiRect(0f, 0f, 0f, 0f)
    private var confirmResetUntil = 0L
    private var copy = reset
    private var paste = reset
    private var shareResult: Pair<String, Boolean>? = null
    private var revealResult = false
    private var body = reset
    private var revealMatch = false
    val hasActivePopup: Boolean get() = controls.hasPopup
    val dragging get() = controls.dragging

    fun draw(
        draw: UiDraw,
        feature: Feature,
        matches: List<SettingEntry>,
        area: UiRect,
        screen: UiRect,
        seconds: Float,
        drawOverlay: Boolean = true,
    ) {
        if (current !== feature) {
            finish()
            resetScroll()
            confirmResetUntil = 0L
            shareResult = null
            current = feature
        }
        val layout = featurePaneLayout(area)
        val left = layout.left
        val cardWidth = layout.cardWidth
        val inner = layout.innerX
        val rowWidth = layout.rowWidth
        draw.withHoverSuppressed(controls.hasPopup) {
            body = layout.body
            val shown = feature.settings.filter { it.visibleWhen() }
            val groups = shown.groupBy(SettingEntry::group)
            val heights = shown.associateWith { controls.height(it, rowWidth) }
            val disabledNotice = feature.toggleable && !feature.enabled
            val bannerHeight = if (disabledNotice) DISABLED_BANNER_HEIGHT + FEATURE_CARD_GAP else 0f
            val preview = feature as? FeaturePreview
            val previewHeight = if (preview == null) 0f else GROUP_HEIGHT + preview.previewHeight + CARD_INSET * 2 + FEATURE_CARD_GAP
            val noteHeight = if (shown.isEmpty()) NOTE_HEIGHT else 0f
            val shareWidth = buttonWidth(COPY_LABEL) + SHARE_GAP + buttonWidth(PASTE_LABEL)
            val shareable = shareWidth <= cardWidth && FeatureSettingsCodec.portable(feature).isNotEmpty()
            val shareWraps = buttonWidth(CONFIRM_RESET_LABEL) + SHARE_GAP + shareWidth > cardWidth
            val shareHeight = (if (shareable && shareWraps) RESET_ROW_HEIGHT else 0f) + (if (shareResult != null) NOTE_HEIGHT else 0f)
            val resetHeight = if (feature.settings.isNotEmpty()) RESET_ROW_HEIGHT + shareHeight else 0f
            val contentHeight = bannerHeight + previewHeight + resetHeight + noteHeight + groups.entries.sumOf { (group, entries) ->
                (if (group == null) 0.0 else GROUP_HEIGHT.toDouble()) + entries.sumOf { checkNotNull(heights[it]).toDouble() } +
                    CARD_INSET * 2 + FEATURE_CARD_GAP
            }.toFloat()
            val contentTop = body.y - scroll.layout(body, contentHeight, seconds, trackInset = layout.trackInset)
            var y = contentTop
            enableButton = UiRect(0f, 0f, 0f, 0f)
            controls.begin(body, screen)
            draw.clipped(body) {
                if (disabledNotice) {
                    val banner = UiRect(left, y, cardWidth, DISABLED_BANNER_HEIGHT)
                    draw.card(banner)
                    val buttonWidth = minOf(maxOf(rowWidth * 0.35f, 66f), SkijaFonts.measureWidth(ENABLE_LABEL, UiTheme.bodySize) + 22f, rowWidth)
                    enableButton = UiRect(inner + rowWidth - buttonWidth, banner.cy - UiTheme.controlHeight / 2f, buttonWidth, UiTheme.controlHeight)
                    val textWidth = (enableButton.x - inner - 10f).coerceAtLeast(0f)
                    if (textWidth > 0f) draw.text(DISABLED_LABEL, inner, banner.cy, UiTheme.secondary, maxWidth = textWidth)
                    draw.primaryButton(enableButton, ENABLE_LABEL)
                    y += DISABLED_BANNER_HEIGHT + FEATURE_CARD_GAP
                }
                if (preview != null) {
                    draw.text(PREVIEW_LABEL, left + 2, y + GROUP_HEIGHT / 2 + 1, UiTheme.secondary, UiTheme.smallSize, cardWidth - 4, strong = true)
                    val card = UiRect(left, y + GROUP_HEIGHT, cardWidth, preview.previewHeight + CARD_INSET * 2)
                    draw.card(card)
                    preview.drawPreview(draw, UiRect(inner, card.y + CARD_INSET, rowWidth, preview.previewHeight))
                    y += previewHeight
                }
                for ((group, entries) in groups) {
                    if (group != null) {
                        draw.text(group, left + 2, y + GROUP_HEIGHT / 2 + 1, UiTheme.secondary, UiTheme.smallSize, cardWidth - 4, strong = true)
                        y += GROUP_HEIGHT
                    }
                    val groupHeight = entries.sumOf { checkNotNull(heights[it]).toDouble() }.toFloat() + CARD_INSET * 2
                    draw.card(UiRect(left, y, cardWidth, groupHeight))
                    y += CARD_INSET
                    for (entry in entries) {
                        val height = checkNotNull(heights[entry])
                        val row = UiRect(inner, y, rowWidth, height)
                        if (entry in matches) {
                            draw.fill(SettingControls.rowSurface(row), UiTheme.accent(MATCH_TINT), UiTheme.controlRadius)
                            if (revealMatch) {
                                revealMatch = false
                                scroll.reveal(row.y - contentTop - GROUP_HEIGHT, row.bottom - contentTop + GROUP_HEIGHT)
                            }
                        }
                        controls.row(draw, entry, row, seconds)
                        y += height
                        if (entry !== entries.last()) draw.divider(inner, inner + rowWidth, y)
                    }
                    y += CARD_INSET + FEATURE_CARD_GAP
                }
                if (noteHeight > 0f) {
                    draw.text("no settings", left + 2, y + NOTE_HEIGHT / 2 - 2, UiTheme.muted, maxWidth = cardWidth)
                    y += NOTE_HEIGHT
                }
                val confirmingReset = confirmResetUntil > nowMs()
                val resetLabel = if (confirmingReset) CONFIRM_RESET_LABEL else RESET_LABEL
                val resetWidth = minOf(cardWidth, buttonWidth(resetLabel))
                reset = UiRect(left, y + 4, resetWidth, UiTheme.controlHeight)
                if (feature.settings.isNotEmpty()) draw.button(reset, resetLabel, active = confirmingReset)
                if (shareable) {
                    val shareX = if (shareWraps) left else left + cardWidth - shareWidth
                    copy = UiRect(shareX, if (shareWraps) reset.y + RESET_ROW_HEIGHT else reset.y, buttonWidth(COPY_LABEL), UiTheme.controlHeight)
                    paste = copy.copy(x = copy.right + SHARE_GAP, w = buttonWidth(PASTE_LABEL))
                    draw.button(copy, COPY_LABEL)
                    draw.button(paste, PASTE_LABEL)
                } else {
                    copy = UiRect(0f, 0f, 0f, 0f)
                    paste = copy
                }
                shareResult?.let { (message, worked) ->
                    val noteY = contentTop + contentHeight - NOTE_HEIGHT
                    draw.text(message, left + 2, noteY + NOTE_HEIGHT / 2 - 2, if (worked) UiTheme.secondary else UiTheme.error, maxWidth = cardWidth - 4)
                    if (revealResult) scroll.reveal(noteY - contentTop, contentHeight)
                }
                revealResult = false
            }
            revealMatch = false
            scroll.draw(draw)
        }
        if (drawOverlay) overlay(draw)
    }

    fun overlay(draw: UiDraw) = controls.overlay(draw)

    fun captureMouse(info: MouseButtonInfo) = controls.captureMouse(info)

    fun clickPopup(x: Float, y: Float, button: Int) = controls.clickPopup(x, y, button)

    fun click(x: Float, y: Float): Boolean {
        val feature = current ?: return false
        if (feature.toggleable && !feature.enabled && body.contains(x, y) && enableButton.contains(x, y)) {
            feature.enabled = true
            GsmSkijaScreen.saveConfig()
            return true
        }
        shareResult = null
        if (controls.click(x, y)) return true
        if (scroll.click(x, y)) return true
        shareResult = when {
            !body.contains(x, y) -> null
            copy.contains(x, y) -> ConfigTransfer.copyFeature(feature)
            paste.contains(x, y) -> ConfigTransfer.pasteFeature(feature)
            else -> null
        }
        if (shareResult != null) {
            confirmResetUntil = 0L
            revealResult = true
            return true
        }
        if (feature.settings.isNotEmpty() && body.contains(x, y) && reset.contains(x, y)) {
            val now = nowMs()
            if (confirmResetUntil > now) {
                confirmResetUntil = 0L
                GsmMod.config.resetFeature(feature)
                GsmSkijaScreen.saveConfig()
            } else {
                confirmResetUntil = now + RESET_CONFIRM_MS
            }
            return true
        }
        confirmResetUntil = 0L
        return false
    }

    private fun buttonWidth(label: String) = SkijaFonts.measureWidth(label, UiTheme.bodySize) + 28

    fun wheel(x: Float, y: Float, amount: Double) = controls.wheel(x, y, amount) || scroll.wheel(x, y, amount)
    fun drag(x: Float, y: Float) = controls.drag(x, y) || scroll.drag(y)
    fun release(): Boolean {
        val setting = controls.release()
        val scrollbar = scroll.release()
        return setting || scrollbar
    }
    fun key(event: KeyEvent) = controls.key(event)
    fun type(event: CharacterEvent) = controls.type(event)

    fun finish() {
        controls.finish()
        scroll.release()
    }

    fun resetScroll() {
        scroll.reset()
        revealMatch = true
    }

    companion object {
        const val PADDING = 18f
        private const val ENABLE_LABEL = "Enable"
        private const val PREVIEW_LABEL = "Preview"
        private const val DISABLED_LABEL = "this feature is off"
        private const val DISABLED_BANNER_HEIGHT = 42f
        private const val RESET_LABEL = "Reset to Defaults"
        private const val CONFIRM_RESET_LABEL = "Click Again to Reset"
        private const val RESET_CONFIRM_MS = 4_000L
        private const val COPY_LABEL = "Copy Settings"
        private const val PASTE_LABEL = "Paste Settings"
        private const val SHARE_GAP = 8f
        private const val RESET_ROW_HEIGHT = 40f
        private const val GROUP_HEIGHT = 30f
        private const val NOTE_HEIGHT = 30f
        private const val CARD_INSET = 4f
        private const val MATCH_TINT = 0x26
    }
}

private const val FEATURE_CARD_PADDING = 14f
private const val FEATURE_CARD_GAP = 8f

internal data class FeaturePaneLayout(
    val left: Float,
    val cardWidth: Float,
    val body: UiRect,
    val innerX: Float,
    val rowWidth: Float,
    val trackInset: Float,
)

internal fun featurePaneLayout(area: UiRect): FeaturePaneLayout {
    val leftInset = minOf(FeaturePane.PADDING, area.w)
    val right = maxOf(FeaturePane.PADDING, UiScroll.CONTENT_GUTTER)
    val cardWidth = (area.w - leftInset - right).coerceAtLeast(0f)
    val left = area.x + leftInset
    val bodyTop = area.y + 4f
    val body = UiRect(area.x, bodyTop, area.w, (area.bottom - bodyTop - 6f).coerceAtLeast(0f))
    val innerInset = minOf(FEATURE_CARD_PADDING, cardWidth / 2)
    return FeaturePaneLayout(left, cardWidth, body, left + innerInset, (cardWidth - innerInset * 2).coerceAtLeast(0f), UiTheme.frameRadius)
}
