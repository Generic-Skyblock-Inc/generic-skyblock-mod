package dev.gsm.ui.screen

import dev.gsm.GsmMod
import dev.gsm.core.config.HudElementSetting
import dev.gsm.core.config.SettingEntry
import dev.gsm.core.feature.Feature
import dev.gsm.features.general.GsmSettings
import dev.gsm.ui.skija.SettingControls
import dev.gsm.ui.skija.SkijaFonts
import dev.gsm.ui.skija.UiAnim
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiScroll
import dev.gsm.ui.skija.UiTheme
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent

internal class FeaturePane(private val applyUiMode: () -> Unit, editHud: (HudElementSetting) -> Unit) {
    private val scroll = UiScroll()
    private val controls = SettingControls({ GsmSkijaScreen.saveConfig() }, editHud) { choice ->
        if (choice === GsmSettings.uiMode) applyUiMode()
    }
    private var current: Feature? = null
    private var enableRow = UiRect(0f, 0f, 0f, 0f)
    private var reset = enableRow
    private var body = enableRow
    private var animation = 0f
    val hasActivePopup: Boolean get() = controls.hasPopup
    val dragging get() = controls.dragging

    fun draw(
        draw: UiDraw,
        feature: Feature,
        settings: List<SettingEntry>,
        area: UiRect,
        screen: UiRect,
        seconds: Float,
        drawOverlay: Boolean = true,
    ) {
        if (current !== feature) {
            finish()
            scroll.reset()
            current = feature
            animation = if (feature.enabled) 1f else 0f
        }
        val layout = featurePaneLayout(area, feature.toggleable, feature.description.isNotEmpty())
        val left = layout.header.x
        val cardWidth = layout.header.w
        val inner = layout.innerX
        val rowWidth = layout.rowWidth
        val description = feature.description.lowercase().trimEnd('.')
        val header = layout.header
        draw.withHoverSuppressed(controls.hasPopup) {
            enableRow = if (feature.toggleable) header else UiRect(0f, 0f, 0f, 0f)
            if (feature.toggleable) {
                val over = draw.hovered(header)
                draw.card(header, if (over && draw.pressed) UiTheme.pressed else if (over) UiTheme.hover else UiTheme.raised)
                val toggle = UiRect(header.right - FEATURE_CARD_PADDING - UiTheme.toggleWidth, header.cy - UiTheme.toggleHeight / 2,
                    UiTheme.toggleWidth, UiTheme.toggleHeight)
                val textWidth = (toggle.x - 12 - inner).coerceAtLeast(0f)
                animation = UiAnim.approach(animation, if (feature.enabled) 1f else 0f, seconds)
                draw.toggle(toggle, animation)
                val labelY = if (description.isEmpty()) header.cy else header.cy - 8.5f
                draw.text("enabled", inner, labelY, maxWidth = textWidth, strong = true)
                if (description.isNotEmpty()) draw.text(description, inner, labelY + 17, UiTheme.muted, UiTheme.smallSize, textWidth)
            } else if (description.isNotEmpty()) {
                draw.card(header)
                draw.text(description, inner, header.cy, UiTheme.secondary, maxWidth = rowWidth)
            }

            body = layout.body
            val visible = feature.settings.filterTo(mutableSetOf()) { it.visibleWhen() }
            val shown = settings.filter(visible::contains)
            val groups = shown.groupBy(SettingEntry::group)
            val heights = shown.associateWith { controls.height(it, rowWidth) }
            val hidden = visible.size - shown.size
            val noteHeight = if (shown.isEmpty() || hidden > 0) NOTE_HEIGHT else 0f
            val resetHeight = if (feature.settings.isNotEmpty()) RESET_ROW_HEIGHT else 0f
            val contentHeight = resetHeight + noteHeight + groups.entries.sumOf { (group, entries) ->
                (if (group == null) 0.0 else GROUP_HEIGHT.toDouble()) + entries.sumOf { checkNotNull(heights[it]).toDouble() } +
                    CARD_INSET * 2 + FEATURE_CARD_GAP
            }.toFloat()
            var y = body.y - scroll.layout(body, contentHeight, seconds, trackInset = layout.trackInset)
            controls.begin(body, screen)
            draw.clipped(body) {
                for ((group, entries) in groups) {
                    if (group != null) {
                        draw.text(group.lowercase(), left + 2, y + GROUP_HEIGHT / 2 + 1, UiTheme.secondary, UiTheme.smallSize, cardWidth - 4, strong = true)
                        y += GROUP_HEIGHT
                    }
                    val groupHeight = entries.sumOf { checkNotNull(heights[it]).toDouble() }.toFloat() + CARD_INSET * 2
                    draw.card(UiRect(left, y, cardWidth, groupHeight))
                    y += CARD_INSET
                    for (entry in entries) {
                        val height = checkNotNull(heights[entry])
                        controls.row(draw, entry, UiRect(inner, y, rowWidth, height), seconds)
                        y += height
                        if (entry !== entries.last()) draw.divider(inner, inner + rowWidth, y)
                    }
                    y += CARD_INSET + FEATURE_CARD_GAP
                }
                if (noteHeight > 0f) {
                    val note = when {
                        hidden > 0 && shown.isEmpty() -> "no settings match"
                        hidden > 0 -> "$hidden more hidden by the search"
                        else -> "no settings"
                    }
                    draw.text(note, left + 2, y + NOTE_HEIGHT / 2 - 2, UiTheme.muted, maxWidth = cardWidth)
                    y += NOTE_HEIGHT
                }
                val resetWidth = minOf(cardWidth, SkijaFonts.measureWidth(RESET_LABEL, UiTheme.bodySize) + 28)
                reset = UiRect(left, y + 4, resetWidth, UiTheme.controlHeight)
                if (feature.settings.isNotEmpty()) draw.button(reset, RESET_LABEL)
            }
            scroll.draw(draw)
        }
        if (drawOverlay) overlay(draw)
    }

    fun overlay(draw: UiDraw) = controls.overlay(draw)

    fun clickPopup(x: Float, y: Float, button: Int) = controls.clickPopup(x, y, button)

    fun click(x: Float, y: Float): Boolean {
        val feature = current ?: return false
        if (controls.click(x, y)) return true
        if (scroll.click(x, y)) return true
        when {
            enableRow.contains(x, y) -> feature.enabled = !feature.enabled
            feature.settings.isNotEmpty() && body.contains(x, y) && reset.contains(x, y) -> GsmMod.config.resetFeature(feature)
            else -> return false
        }
        GsmSkijaScreen.saveConfig()
        if (feature === GsmSettings) applyUiMode()
        return true
    }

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

    fun resetScroll() = scroll.reset()

    companion object {
        const val PADDING = 18f
        private const val RESET_LABEL = "reset to defaults"
        private const val RESET_ROW_HEIGHT = 40f
        private const val GROUP_HEIGHT = 30f
        private const val NOTE_HEIGHT = 30f
        private const val CARD_INSET = 4f
    }
}

private const val FEATURE_CARD_PADDING = 14f
private const val FEATURE_CARD_GAP = 8f

internal data class FeaturePaneLayout(
    val header: UiRect,
    val body: UiRect,
    val innerX: Float,
    val rowWidth: Float,
    val trackInset: Float,
)

internal fun featurePaneLayout(area: UiRect, toggleable: Boolean, hasDescription: Boolean): FeaturePaneLayout {
    val left = minOf(FeaturePane.PADDING, area.w)
    val right = maxOf(FeaturePane.PADDING, UiScroll.CONTENT_GUTTER)
    val cardWidth = (area.w - left - right).coerceAtLeast(0f)
    val headerHeight = when {
        toggleable && hasDescription -> 56f
        toggleable || hasDescription -> 44f
        else -> 0f
    }
    val header = UiRect(area.x + left, area.y + 2, cardWidth, headerHeight)
    val bodyTop = if (headerHeight > 0f) header.bottom + FEATURE_CARD_GAP else area.y
    val body = UiRect(area.x, bodyTop, area.w, (area.bottom - bodyTop - 6).coerceAtLeast(0f))
    val innerInset = minOf(FEATURE_CARD_PADDING, cardWidth / 2)
    return FeaturePaneLayout(header, body, header.x + innerInset, (cardWidth - innerInset * 2).coerceAtLeast(0f), UiTheme.frameRadius)
}
