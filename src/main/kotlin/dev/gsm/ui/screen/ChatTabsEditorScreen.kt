package dev.gsm.ui.screen

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.core.config.Setting
import dev.gsm.core.config.SettingEntry
import dev.gsm.core.config.SettingKind
import dev.gsm.features.chat.ChatSendTarget
import dev.gsm.features.chat.ChatSource
import dev.gsm.features.chat.ChatSourceGroup
import dev.gsm.features.chat.ChatTabAppearance
import dev.gsm.features.chat.ChatTabDefinition
import dev.gsm.features.chat.ChatTabIcon
import dev.gsm.features.chat.ChatTabStyle
import dev.gsm.features.chat.ChatTabStylePreset
import dev.gsm.features.chat.ChatTabTemplate
import dev.gsm.features.chat.ChatTabs
import dev.gsm.features.chat.ChatTabsCodec
import dev.gsm.features.chat.ChatUnreadStyle
import dev.gsm.ui.skija.ColorPickerPopup
import dev.gsm.ui.skija.Direction
import dev.gsm.ui.skija.DropdownPopup
import dev.gsm.ui.skija.SettingControls
import dev.gsm.ui.skija.SkijaFonts
import dev.gsm.ui.skija.UiAnim
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiIcon
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiScroll
import dev.gsm.ui.skija.UiTextInput
import dev.gsm.ui.skija.UiTheme
import dev.gsm.ui.skija.toUiIcon
import dev.gsm.util.ColorUtil
import kotlinx.serialization.builtins.serializer
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import org.slf4j.LoggerFactory
import java.io.IOException
import kotlin.math.ceil

internal data class ChatTabsEditorLayout(
    val header: UiRect,
    val preview: UiRect,
    val body: UiRect,
    val leftPane: UiRect,
    val rightPane: UiRect,
)

internal fun chatTabsEditorLayout(frame: UiRect): ChatTabsEditorLayout {
    val header = frame.copy(h = HEADER_HEIGHT)
    val previewH = minOf(PREVIEW_HEIGHT, (frame.h - HEADER_HEIGHT).coerceAtLeast(0f) * 0.28f)
    val preview = UiRect(frame.x, header.bottom, frame.w, previewH)
    val body = UiRect(frame.x, preview.bottom, frame.w, (frame.bottom - preview.bottom).coerceAtLeast(0f))
    val leftW = (body.w * LEFT_SHARE).coerceIn(minOf(MIN_LEFT_W, body.w * 0.42f), MAX_LEFT_W)
    val leftPane = UiRect(body.x, body.y, leftW, body.h)
    val rightPane = UiRect(leftPane.right, body.y, (body.right - leftPane.right).coerceAtLeast(0f), body.h)
    return ChatTabsEditorLayout(header, preview, body, leftPane, rightPane)
}

internal class ChatTabsEditorScreen(
    parent: Screen?,
    initialTabId: String? = null,
    loadTabs: () -> List<ChatTabDefinition> = ChatTabs::load,
    private val writeTabs: (List<ChatTabDefinition>) -> Unit = ChatTabs::save,
    private val appearanceProvider: () -> ChatTabAppearance = ChatTabs::appearance,
    private val onApplyPreset: (ChatTabAppearance) -> Unit = {
        ChatTabs.applyAppearance(it)
        saveConfig()
    },
    private val onResetAppearance: () -> Unit = {
        ChatTabs.resetAppearance()
        saveConfig()
    },
    private val appearanceSettingsProvider: () -> List<SettingEntry> = {
        ChatTabs.settings.filter { it.kind != SettingKind.ACTION && it.visibleWhen() }
    },
    private val recentPlayersProvider: () -> List<String> = ChatTabs::recentPlayers,
) : GsmSkijaScreen("Chat Tabs", parent) {
    private enum class Mode { TABS, APPEARANCE }
    private enum class Field { NAME, PLAYER, INCLUDE, EXCLUDE, COMMAND }
    private enum class ColorTarget { ACCENT, TEXT }
    private data class Hit(val box: UiRect, val onClick: (Float, Float) -> Unit)

    private var mode = Mode.TABS
    private val tabs = mutableListOf<ChatTabDefinition>()
    private var selectedId: String = ChatTabsCodec.ALL_TAB_ID
    private var writable = false
    private var status: String? = null
    private var playerError: String? = null
    private var tooltip: String? = null
    private var featureToggle: Float? = null

    private val nameInput = UiTextInput()
    private val playerInput = UiTextInput()
    private val includeInput = UiTextInput()
    private val excludeInput = UiTextInput()
    private val commandInput = UiTextInput()
    private var focusedField: Field? = null

    private val leftScroll = UiScroll()
    private val rightScroll = UiScroll()
    private val appearanceScroll = UiScroll()
    private val rowDrag = ReorderDrag()
    private val chipDrag = ReorderDrag()
    private val reordering get() = rowDrag.lifted != null || chipDrag.lifted != null
    private val appearanceControls = SettingControls(::saveConfig) {}

    private var sendDropdown: DropdownPopup? = null
    private var sendAnchor: UiRect? = null
    private var sendPopupBox: UiRect? = null
    private var colorTarget: ColorTarget? = null
    private var colorPicker: ColorPickerPopup? = null
    private var colorAnchor: UiRect? = null
    private var colorPopupBox: UiRect? = null
    private var colorDrag: ((Float, Float) -> Unit)? = null
    private var colorDragChanged = false

    private val headerHits = mutableListOf<Hit>()
    private val previewHits = mutableListOf<Hit>()
    private val leftHits = mutableListOf<Hit>()
    private val rightHits = mutableListOf<Hit>()
    private var leftViewport = UiRect(0f, 0f, 0f, 0f)
    private var rightViewport = UiRect(0f, 0f, 0f, 0f)
    private var appearanceViewport = UiRect(0f, 0f, 0f, 0f)
    private var lastFrame = UiRect(0f, 0f, 0f, 0f)

    override val settingDragActive get() = appearanceControls.dragging || colorDrag != null

    init {
        val initial = try {
            writable = true
            loadTabs()
        } catch (error: IOException) {
            logger.warn("Chat tabs editor: could not read chat tabs", error)
            status = "could not read chat tabs"
            writable = false
            ChatTabsCodec.defaultTabs()
        } catch (error: IllegalArgumentException) {
            logger.warn("Chat tabs editor: chat tabs file was corrupt", error)
            status = "chat tabs file was broken, started fresh"
            writable = true
            ChatTabsCodec.defaultTabs()
        }
        tabs.addAll(initial.ifEmpty { ChatTabsCodec.defaultTabs() })
        val pick = initialTabId?.takeIf { id -> tabs.any { it.id == id } } ?: tabs.first().id
        selectTab(pick)
    }

    override fun uiScale() = framedMenuScale()

    private fun selectedIndex(): Int = tabs.indexOfFirst { it.id == selectedId }.let { if (it >= 0) it else 0 }

    private fun selectedTab(): ChatTabDefinition = tabs[selectedIndex()]

    private fun selectTab(id: String) {
        if (tabs.isEmpty()) return
        val target = tabs.firstOrNull { it.id == id } ?: tabs.first()
        selectedId = target.id
        clearFieldFocus()
        dismissTabPopups()
        playerError = null
        nameInput.replace(target.name)
        playerInput.replace("")
        includeInput.replace(target.includeFilters.joinToString(", "))
        excludeInput.replace(target.excludeFilters.joinToString(", "))
        commandInput.replace(target.sendCommand)
    }

    private fun updateSelected(transform: (ChatTabDefinition) -> ChatTabDefinition) {
        val index = selectedIndex()
        val updated = transform(tabs[index])
        if (updated == tabs[index]) return
        tabs[index] = updated
        persist()
    }

    private fun persist() {
        if (!writable) return
        try {
            writeTabs(tabs.toList())
            status = null
        } catch (error: IOException) {
            logger.warn("Chat tabs editor: could not save chat tabs", error)
            status = "could not save chat tabs"
        }
    }

    internal override fun draw(draw: UiDraw, seconds: Float) {
        draw(draw, seconds, UiRect(0f, 0f, uiWidth, uiHeight))
    }

    internal fun draw(draw: UiDraw, seconds: Float, screen: UiRect) {
        val frame = MenuCards.frame(screen)
        lastFrame = frame
        val layout = chatTabsEditorLayout(frame)

        draw.shadow(frame, UiTheme.frameRadius)
        draw.outlined(frame, UiTheme.panel, UiTheme.outline, UiTheme.frameRadius)
        draw.divider(frame.x, frame.right, layout.header.bottom)
        draw.divider(frame.x, frame.right, layout.preview.bottom)
        if (mode == Mode.TABS) draw.rule(layout.leftPane.right, layout.body.y, layout.body.bottom)
        draw.border(frame, UiTheme.outline, UiTheme.frameRadius)

        headerHits.clear()
        previewHits.clear()
        leftHits.clear()
        rightHits.clear()
        sendAnchor = null
        colorAnchor = null
        tooltip = null

        val hasOverlay = hasTabPopup() || appearanceControls.hasPopup
        draw.withHoverSuppressed(hasOverlay || reordering) {
            drawHeader(draw, layout.header, seconds)
            drawPreview(draw, layout.preview, seconds)
            if (mode == Mode.TABS) {
                draw.clipped(layout.leftPane) { drawTabList(draw, layout.leftPane, seconds) }
                draw.clipped(layout.rightPane) { drawTabInspector(draw, layout.rightPane, seconds) }
            } else {
                draw.clipped(layout.body) { drawAppearancePane(draw, layout.body, screen, seconds) }
            }
        }

        if (mode == Mode.TABS) drawTabPopups(draw, screen)
        else appearanceControls.overlay(draw)

        tooltip?.let { draw.tooltip(it, screen) }
    }

    private fun drawHeader(draw: UiDraw, header: UiRect, seconds: Float) {
        val left = header.x + PAD
        val closeBox = MenuCards.closeBox(header)
        draw.close(closeBox)
        headerHits += Hit(closeBox) { _, _ -> onClose() }

        val toggleW = UiTheme.toggleWidth
        val toggleBox = UiRect(closeBox.x - 14f - toggleW, header.cy - UiTheme.toggleHeight / 2f, toggleW, UiTheme.toggleHeight)
        val toggleHit = UiRect(toggleBox.x - 56f, header.y + 8f, toggleW + 60f, header.h - 16f)
        draw.rowHover(toggleHit)
        draw.text("Enabled", toggleHit.x + 6f, header.cy, UiTheme.secondary, UiTheme.smallSize)
        val target = if (ChatTabs.enabled) 1f else 0f
        val pos = UiAnim.approach(featureToggle ?: target, target, seconds)
        featureToggle = pos
        draw.toggle(toggleBox, pos)
        headerHits += Hit(toggleHit) { _, _ ->
            ChatTabs.enabled = !ChatTabs.enabled
            saveConfig()
        }

        val tabsBtnW = 66f
        val appearBtnW = 94f
        val switcherW = tabsBtnW + appearBtnW + 4f
        val switcherX = (toggleHit.x - 14f - switcherW).coerceAtLeast(left + 110f)
        val switcher = UiRect(switcherX, header.cy - 14f, switcherW, 28f)
        draw.outlined(switcher, UiTheme.frame, UiTheme.outline, UiTheme.controlRadius)
        val tabsBtn = UiRect(switcher.x + 2f, switcher.y + 2f, tabsBtnW, switcher.h - 4f)
        val appearBtn = UiRect(tabsBtn.right, switcher.y + 2f, appearBtnW, switcher.h - 4f)
        drawModeChip(draw, tabsBtn, "Tabs", mode == Mode.TABS)
        drawModeChip(draw, appearBtn, "Appearance", mode == Mode.APPEARANCE)
        headerHits += Hit(tabsBtn) { _, _ -> switchMode(Mode.TABS) }
        headerHits += Hit(appearBtn) { _, _ -> switchMode(Mode.APPEARANCE) }

        val titleMax = (switcher.x - 12f - left).coerceAtLeast(0f)
        draw.title("Chat Tabs", left, header.cy, titleMax)
        status?.let { draw.text(it, left, header.bottom - 7f, UiTheme.error, UiTheme.smallSize, titleMax) }
    }

    private fun drawModeChip(draw: UiDraw, box: UiRect, label: String, active: Boolean) {
        if (active) draw.fill(box, UiTheme.accent, UiTheme.controlRadius - 1f)
        else if (draw.hovered(box)) draw.fill(box, UiTheme.hover, UiTheme.controlRadius - 1f)
        val color = if (active) UiTheme.onAccent else if (draw.hovered(box)) UiTheme.text else UiTheme.secondary
        draw.centered(label, box, color, UiTheme.smallSize, strong = active)
    }

    internal fun showAppearance() = switchMode(Mode.APPEARANCE)

    private fun switchMode(next: Mode) {
        if (mode == next) return
        clearFieldFocus()
        dismissTabPopups()
        appearanceControls.finish()
        mode = next
    }

    private fun drawPreview(draw: UiDraw, area: UiRect, seconds: Float) {
        draw.clipped(area) {
            draw.fill(area, UiTheme.frame)
            val look = appearanceProvider()
            val labelX = area.x + PAD
            draw.text("Live Preview", labelX, area.y + 13f, UiTheme.muted, 11f, (area.right - PAD - labelX).coerceAtLeast(0f), strong = true)
            val hintX = labelX + 78f
            val hintMax = (area.right - PAD - hintX).coerceAtLeast(0f)
            if (hintMax > 40f) draw.text("click a tab to edit it, drag to reorder", hintX, area.y + 13f, UiTheme.muted, 11f, hintMax)

            val scale = 1.45f
            val barH = look.tabHeight * scale
            val barY = area.bottom - barH - 12f
            val startX = area.x + PAD
            val maxRight = area.right - PAD
            val visible = tabs.filter { it.enabled }
            val previewUnreadId = visible.firstOrNull { it.id != selectedId }?.id

            val radius = ChatTabs.effectiveRadius(look) * scale
            val gap = look.tabGap * scale
            val padX = look.tabPadding * scale
            val textSize = 11.5f
            val iconSize = ChatTabs.iconSize(look.tabHeight) * scale

            data class PreviewTab(val tab: ChatTabDefinition, val box: UiRect, val unread: Int)

            val placed = mutableListOf<PreviewTab>()
            var x = startX
            for (tab in visible) {
                val unread = if (tab.id == previewUnreadId) 3 else 0
                val labelW = SkijaFonts.measureWidth(tab.name, textSize)
                var w = padX * 2f + labelW
                if (look.showIcons && tab.icon != ChatTabIcon.NONE) w += iconSize + 4.5f
                if (unread > 0) {
                    val uText = ChatTabs.formatUnread(unread)
                    w += when (look.unreadStyle) {
                        ChatUnreadStyle.BADGE -> 6f + SkijaFonts.measureWidth(uText, 10f) + 8f
                        ChatUnreadStyle.NUMBER -> 6f + SkijaFonts.measureWidth(uText, textSize)
                        ChatUnreadStyle.DOT -> 6f + 6f
                        ChatUnreadStyle.HIDDEN -> 0f
                    }
                }
                if (x + w > maxRight - (if (look.showEditButton) barH + gap + 4f else 0f) && placed.isNotEmpty()) break
                placed += PreviewTab(tab, UiRect(x, barY, w, barH), unread)
                x += w + gap
            }

            val editBox = if (look.showEditButton && x + barH <= maxRight) UiRect(x + 2f, barY, barH, barH) else null

            if (look.stripBackground && placed.isNotEmpty()) {
                val rightEdge = editBox?.right ?: placed.last().box.right
                val stripBox = UiRect(startX - 3f, barY - 3f, rightEdge - startX + 6f, barH + 6f)
                draw.fill(stripBox, look.stripColor, radius)
            }

            chipDrag.arrange(placed.map { it.tab.id }, placed.map { it.box.w }, gap, startX, seconds)
            for (item in placed.sortedBy { it.tab.id == chipDrag.lifted }) {
                val tab = item.tab
                val box = item.box.copy(x = item.box.x + chipDrag.offset(tab.id))
                if (tab.id == chipDrag.lifted) draw.fill(box, UiTheme.frame, radius)
                val selected = tab.id == selectedId
                val hovered = draw.hovered(box)
                val accent = tab.accentColor ?: look.accentColor
                val hasBorder = look.borderColor ushr 24 != 0

                val fill = when (look.style) {
                    ChatTabStyle.SOLID -> when {
                        selected -> accent
                        hovered -> look.hoverColor
                        else -> look.backgroundColor
                    }
                    ChatTabStyle.OUTLINED -> when {
                        selected -> ColorUtil.withAlpha(accent, 0x3A)
                        hovered -> look.hoverColor
                        else -> look.backgroundColor
                    }
                    ChatTabStyle.UNDERLINE, ChatTabStyle.TOP_ACCENT -> when {
                        selected -> look.selectedColor
                        hovered -> look.hoverColor
                        look.stripBackground -> 0
                        else -> look.backgroundColor
                    }
                    ChatTabStyle.PILL, ChatTabStyle.VANILLA -> when {
                        selected -> look.selectedColor
                        hovered -> look.hoverColor
                        else -> look.backgroundColor
                    }
                }
                if (fill ushr 24 != 0) draw.fill(box, fill, radius)

                val outline = when (look.style) {
                    ChatTabStyle.PILL -> if (selected) accent else if (hasBorder) look.borderColor else 0
                    ChatTabStyle.OUTLINED -> if (selected) accent else if (hovered) ColorUtil.withAlpha(accent, 0x90) else if (hasBorder) look.borderColor else 0x38FFFFFF
                    ChatTabStyle.UNDERLINE, ChatTabStyle.TOP_ACCENT -> if (!look.stripBackground && hasBorder && !selected) look.borderColor else 0
                    ChatTabStyle.SOLID -> if (!selected && hasBorder) look.borderColor else 0
                    ChatTabStyle.VANILLA -> if (hasBorder && !selected) look.borderColor else 0
                }
                if (outline ushr 24 != 0) draw.border(box, outline, radius)

                if (selected || (hovered && (look.style == ChatTabStyle.UNDERLINE || look.style == ChatTabStyle.TOP_ACCENT))) {
                    val barColor = if (selected) accent else ColorUtil.withAlpha(accent, 0x70)
                    val inset = if (look.style == ChatTabStyle.VANILLA) 0f else minOf(radius, box.w / 4f).coerceAtLeast(1.5f)
                    when (look.style) {
                        ChatTabStyle.UNDERLINE -> draw.fill(UiRect(box.x + inset, box.bottom - 2.5f, box.w - inset * 2f, 2.5f), barColor)
                        ChatTabStyle.TOP_ACCENT -> draw.fill(UiRect(box.x + inset, box.y, box.w - inset * 2f, 2.5f), barColor)
                        ChatTabStyle.VANILLA -> if (selected) draw.fill(UiRect(box.x, box.bottom - 1.5f, box.w, 1.5f), barColor)
                        else -> Unit
                    }
                }

                val labelColor = when {
                    tab.textColor != null -> tab.textColor
                    selected && look.style == ChatTabStyle.SOLID -> UiTheme.inkOn(accent)
                    selected -> look.selectedTextColor
                    else -> look.textColor
                }
                val iconColor = when {
                    selected && look.style == ChatTabStyle.SOLID -> labelColor
                    tab.accentColor != null -> tab.accentColor
                    selected && (look.style == ChatTabStyle.UNDERLINE || look.style == ChatTabStyle.TOP_ACCENT || look.style == ChatTabStyle.OUTLINED) -> accent
                    else -> labelColor
                }

                var cx = box.x + padX
                val uiIcon = if (look.showIcons) tab.icon.toUiIcon() else null
                if (uiIcon != null) {
                    draw.icon(uiIcon, cx + iconSize / 2f, box.cy, iconColor, iconSize)
                    cx += iconSize + 4.5f
                }
                draw.text(tab.name, cx, box.cy, labelColor, textSize)
                cx += SkijaFonts.measureWidth(tab.name, textSize)

                if (item.unread > 0) {
                    val uText = ChatTabs.formatUnread(item.unread)
                    when (look.unreadStyle) {
                        ChatUnreadStyle.BADGE -> {
                            val bw = SkijaFonts.measureWidth(uText, 10f) + 8f
                            val bh = minOf(box.h - 5f, 14f)
                            val bBox = UiRect(cx + 6f, box.cy - bh / 2f, bw, bh)
                            draw.fill(bBox, look.unreadColor, bh / 2f)
                            draw.centered(uText, bBox, UiTheme.inkOn(look.unreadColor), 10f)
                        }
                        ChatUnreadStyle.NUMBER -> draw.text(uText, cx + 6f, box.cy, look.unreadColor, textSize)
                        ChatUnreadStyle.DOT -> draw.circle(cx + 9f, box.cy, 3f, look.unreadColor)
                        ChatUnreadStyle.HIDDEN -> Unit
                    }
                }

                previewHits += Hit(box) { pressX, _ ->
                    selectTab(tab.id)
                    chipDrag.press(tab.id, pressX)
                }
            }

            if (editBox != null) {
                val hovered = draw.hovered(editBox)
                draw.fill(editBox, if (hovered) look.hoverColor else look.backgroundColor, radius)
                if (look.borderColor ushr 24 != 0 && (hovered || !look.stripBackground)) draw.border(editBox, look.borderColor, radius)
                draw.icon(UiIcon.SETTINGS, editBox.cx, editBox.cy, if (hovered) look.selectedTextColor else look.textColor, iconSize)
                previewHits += Hit(editBox) { _, _ -> switchMode(if (mode == Mode.TABS) Mode.APPEARANCE else Mode.TABS) }
            }
        }
    }

    private fun drawTabList(draw: UiDraw, pane: UiRect, seconds: Float) {
        val left = pane.x + PAD
        val right = pane.right - maxOf(10f, UiScroll.CONTENT_GUTTER)
        val width = (right - left).coerceAtLeast(0f)

        val headY = pane.y + 10f
        val resetBtn = UiRect(right - 26f, headY, 26f, 26f)
        val addBtn = UiRect(resetBtn.x - 6f - 62f, headY, 62f, 26f)
        draw.text("Tabs", left + 2f, headY + 13f, UiTheme.secondary, UiTheme.smallSize, (addBtn.x - left - 6f).coerceAtLeast(0f), strong = true)

        draw.button(addBtn, "+ New")
        leftHits += Hit(addBtn) { _, _ -> addNewTab() }

        val resetHover = draw.hovered(resetBtn)
        draw.outlined(resetBtn, if (resetHover) UiTheme.hover else UiTheme.raised, if (resetHover) UiTheme.edge else UiTheme.outline)
        draw.icon(UiIcon.RESET, resetBtn.cx, resetBtn.cy, if (resetHover) UiTheme.text else UiTheme.secondary, 13f)
        if (resetHover) tooltip = "Reset to default tabs"
        leftHits += Hit(resetBtn) { _, _ -> resetToDefaults() }

        val listTop = headY + 34f
        leftViewport = UiRect(pane.x, listTop, pane.w, (pane.bottom - 8f - listTop).coerceAtLeast(0f))
        val contentH = tabs.size * (TAB_ROW_H + TAB_ROW_GAP) + TAB_ROW_GAP
        rowDrag.edgeScroll(leftScroll, leftViewport)
        val origin = listTop - leftScroll.layout(leftViewport, contentH, seconds, trackInset = 4f)

        rowDrag.arrange(tabs.map(ChatTabDefinition::id), tabs.map { TAB_ROW_H }, TAB_ROW_GAP, origin, seconds)
        draw.clipped(leftViewport) {
            for (index in tabs.indices.sortedBy { tabs[it].id == rowDrag.lifted }) {
                val tab = tabs[index]
                val row = UiRect(left, origin + index * (TAB_ROW_H + TAB_ROW_GAP) + rowDrag.offset(tab.id), width, TAB_ROW_H)
                if (leftViewport.intersects(row)) {
                    drawTabListRow(draw, tab, index, row)
                }
            }
        }
        leftScroll.draw(draw)
    }

    private fun drawTabListRow(draw: UiDraw, tab: ChatTabDefinition, index: Int, row: UiRect) {
        val selected = tab.id == selectedId
        val hovered = draw.hovered(row)
        val bg = when {
            selected -> UiTheme.selected
            hovered -> UiTheme.hover
            else -> UiTheme.raised
        }
        if (tab.id == rowDrag.lifted) draw.shadow(row, UiTheme.cardRadius)
        draw.outlined(row, bg, if (selected) UiTheme.accent else UiTheme.divider, UiTheme.cardRadius)

        val btnSize = 20f
        val btnY = row.cy - btnSize / 2f
        val severalTabs = tabs.size > 1
        var rightEdge = row.right - 6f

        if (severalTabs) {
            val delBox = UiRect(rightEdge - btnSize, btnY, btnSize, btnSize)
            if (draw.hovered(delBox)) draw.fill(delBox, UiTheme.pressed, 4f)
            draw.icon(UiIcon.CLOSE, delBox.cx, delBox.cy, if (draw.hovered(delBox)) UiTheme.error else UiTheme.muted, 10f)
            leftListHit(delBox) { deleteTab(index) }
            rightEdge = delBox.x - 2f
        }

        val eyeBox = UiRect(rightEdge - btnSize, btnY, btnSize, btnSize)
        if (draw.hovered(eyeBox)) draw.fill(eyeBox, UiTheme.pressed, 4f)
        draw.icon(if (tab.enabled) UiIcon.EYE else UiIcon.EYE_OFF, eyeBox.cx, eyeBox.cy, if (tab.enabled) UiTheme.secondary else UiTheme.muted, 12f)
        if (draw.hovered(eyeBox)) tooltip = if (tab.enabled) "Hide tab" else "Show tab"
        leftListHit(eyeBox) { toggleTabEnabled(index) }
        rightEdge = eyeBox.x - 4f

        val dotColor = tab.accentColor ?: ChatTabs.accentColor.value
        var textX = row.x + 10f
        if (severalTabs) {
            val gripBox = UiRect(row.x, row.y, GRIP_W, row.h)
            drawGrip(draw, gripBox, if (hovered || tab.id == rowDrag.lifted) UiTheme.secondary else UiTheme.edge)
            if (draw.hovered(gripBox)) tooltip = "Alt+Up and Alt+Down also move it"
            textX = gripBox.right
        }
        val uiIcon = tab.icon.toUiIcon()
        if (uiIcon != null) {
            draw.icon(uiIcon, textX + 6f, row.cy, if (tab.enabled) dotColor else UiTheme.muted, 13f)
            textX += 18f
        } else {
            draw.circle(textX + 4f, row.cy, 3.5f, if (tab.enabled) dotColor else UiTheme.muted)
            textX += 13f
        }

        val textW = (rightEdge - textX).coerceAtLeast(0f)
        val titleColor = if (!tab.enabled) UiTheme.muted else if (selected) UiTheme.text else UiTheme.secondary
        draw.text(tab.name, textX, row.y + 15f, titleColor, UiTheme.bodySize, textW, strong = selected)
        draw.text(ChatTabsCodec.summary(tab), textX, row.y + 31f, UiTheme.muted, 11f, textW)

        val selectHit = UiRect(row.x, row.y, (eyeBox.x - row.x).coerceAtLeast(0f), row.h)
        if (leftViewport.intersects(selectHit)) leftHits += Hit(selectHit) { _, pressY ->
            selectTab(tab.id)
            rowDrag.press(tab.id, pressY)
        }
    }

    private fun drawGrip(draw: UiDraw, box: UiRect, color: Int) {
        for (row in -1..1) for (side in intArrayOf(-1, 1)) {
            draw.circle(box.cx + side * 2f, box.cy + row * 4.5f, 1.1f, color)
        }
    }

    private fun drawTabInspector(draw: UiDraw, pane: UiRect, seconds: Float) {
        val left = pane.x + PAD
        val right = pane.right - maxOf(PAD, UiScroll.CONTENT_GUTTER)
        val width = (right - left).coerceAtLeast(0f)
        rightViewport = UiRect(pane.x, pane.y, pane.w, pane.h)

        val tab = selectedTab()
        val contentH = measureInspectorHeight(tab, width)
        val origin = pane.y + 12f - rightScroll.layout(rightViewport, contentH, seconds, trackInset = 4f)

        draw.clipped(rightViewport) {
            var y = origin

            val dupW = 74f
            draw.text("Tab", left + 2f, y + 8f, UiTheme.text, UiTheme.bodySize, (width - dupW - 8f).coerceAtLeast(0f), strong = true)
            val dupBox = UiRect(right - dupW, y - 4f, dupW, 22f)
            draw.button(dupBox, "Duplicate")
            rightListHit(dupBox) { _, _ -> duplicateSelectedTab() }
            draw.divider(left, left + width, y + 22f)
            y += 30f

            if (width >= 340f) {
                val nameW = (width * 0.44f).coerceIn(130f, 240f)
                val nameBox = UiRect(left, y, nameW, 28f)
                nameInput.draw(draw, nameBox, placeholder = "Tab name")
                rightListHit(nameBox) { x, _ -> focusField(Field.NAME, x, nameBox) }

                val visX = nameBox.right + 12f
                val half = ((right - visX - 8f) / 2f).coerceAtLeast(0f)
                val visBox = UiRect(visX, y, half, 28f)
                drawInlineCheckbox(draw, visBox, "Visible", tab.enabled) {
                    toggleTabEnabled(selectedIndex())
                }
                val allBox = UiRect(visBox.right + 8f, y, (right - visBox.right - 8f).coerceAtLeast(0f), 28f)
                drawInlineCheckbox(draw, allBox, "Match All", tab.matchAll) {
                    updateSelected { it.copy(matchAll = !it.matchAll) }
                }
                y += 32f
            } else {
                val nameBox = UiRect(left, y, width, 28f)
                nameInput.draw(draw, nameBox, placeholder = "Tab name")
                rightListHit(nameBox) { x, _ -> focusField(Field.NAME, x, nameBox) }
                y += 32f
                val half = ((width - 8f) / 2f).coerceAtLeast(0f)
                drawInlineCheckbox(draw, UiRect(left, y, half, 26f), "Visible", tab.enabled) {
                    toggleTabEnabled(selectedIndex())
                }
                drawInlineCheckbox(draw, UiRect(left + half + 8f, y, half, 26f), "Match All", tab.matchAll) {
                    updateSelected { it.copy(matchAll = !it.matchAll) }
                }
                y += 30f
            }
            if (ChatTabsCodec.cleanName(nameInput.value).isEmpty()) {
                draw.text("tab needs a name", left + 2f, y + 6f, UiTheme.error, 11f)
                y += 16f
            }

            y += 8f
            y = sectionHeader(draw, "Icon & Colors", left, y, width)
            y = drawIconPicker(draw, tab, left, y, width)
            y += 8f
            y = drawTabColorRow(draw, tab, left, y, width)

            if (!tab.matchAll) {
                y += 12f
                y = sectionHeader(draw, "Sources", left, y, width)
                y = drawTemplateChips(draw, left, y, width)
                y += 8f
                for (group in ChatSourceGroup.entries) {
                    draw.text(group.label, left + 2f, y + 8f, UiTheme.muted, 11f, strong = true)
                    y += 18f
                    val items = ChatSource.entries.filter { it.group == group }
                    y = drawSourceGrid(draw, tab, items, left, y, width)
                    y += 8f
                }

                y += 4f
                y = sectionHeader(draw, "Players", left, y, width)
                draw.text("includes chat, whispers and notices from or to these players", left + 2f, y + 6f, UiTheme.muted, 11f, width)
                y += 16f
                val addBtnW = 58f
                val playerBox = UiRect(left, y, (width - addBtnW - 6f).coerceAtLeast(100f), 28f)
                val addPlayerBtn = UiRect(playerBox.right + 6f, y, addBtnW, 28f)
                playerInput.draw(draw, playerBox, placeholder = "Add player (comma separated)")
                rightListHit(playerBox) { x, _ -> focusField(Field.PLAYER, x, playerBox) }
                draw.button(addPlayerBtn, "Add")
                rightListHit(addPlayerBtn) { _, _ -> addTypedPlayers() }
                y += 32f
                playerError?.let { error ->
                    draw.text(error, left + 2f, y + 6f, UiTheme.error, 11f, width)
                    y += 16f
                }
                val recentSuggestions = recentPlayerSuggestions(tab)
                if (recentSuggestions.isNotEmpty()) {
                    y = drawRecentPlayerChips(draw, recentSuggestions, left, y, width)
                    y += 6f
                }
                if (tab.players.isNotEmpty()) {
                    y = drawPlayerChips(draw, tab.players, left, y, width)
                    y += 6f
                    val onlyBox = UiRect(left, y, width, 24f)
                    drawInlineCheckbox(draw, onlyBox, "Only show messages from listed players", tab.onlyListedPlayers) {
                        updateSelected { it.copy(onlyListedPlayers = !it.onlyListedPlayers) }
                    }
                    y += 28f
                }
            }

            y += 8f
            y = sectionHeader(draw, "Custom Filters", left, y, width)
            if (!tab.matchAll) {
                draw.text("Include words or re:regex", left + 2f, y + 7f, UiTheme.muted, 11f)
                y += 16f
                val incBox = UiRect(left, y, width, 28f)
                includeInput.draw(draw, incBox, placeholder = "e.g. handle, chimera, re:^\\[Auction\\]", mono = true, size = UiTheme.smallSize)
                rightListHit(incBox) { x, _ -> focusField(Field.INCLUDE, x, incBox) }
                y += 32f
                ChatTabsCodec.filterProblem(includeInput.value)?.let { err ->
                    draw.text(err, left + 2f, y + 6f, UiTheme.error, 11f, width)
                    y += 16f
                }
            }

            draw.text("Exclude words or re:regex", left + 2f, y + 7f, UiTheme.muted, 11f)
            y += 16f
            val excBox = UiRect(left, y, width, 28f)
            excludeInput.draw(draw, excBox, placeholder = "e.g. gexp, joined., re:^tip:", mono = true, size = UiTheme.smallSize)
            rightListHit(excBox) { x, _ -> focusField(Field.EXCLUDE, x, excBox) }
            y += 32f
            ChatTabsCodec.filterProblem(excludeInput.value)?.let { err ->
                draw.text(err, left + 2f, y + 6f, UiTheme.error, 11f, width)
                y += 16f
            }

            y += 8f
            y = sectionHeader(draw, "Send Routing", left, y, width)
            val routeLabelW = 110f
            val routeDropW = minOf(190f, (width - routeLabelW - 8f).coerceAtLeast(110f))
            draw.text("Send Typed Chat To", left + 2f, y + 14f, UiTheme.secondary, UiTheme.smallSize, routeLabelW)
            val dropBox = UiRect(left + routeLabelW + 8f, y, routeDropW, 28f)
            draw.face(dropBox, active = sendDropdown != null)
            draw.text(tab.sendTarget.label, dropBox.x + 10f, dropBox.cy, UiTheme.text, UiTheme.smallSize, (dropBox.w - 28f).coerceAtLeast(0f))
            draw.chevron(dropBox.right - 12f, dropBox.cy, if (sendDropdown != null) Direction.UP else Direction.DOWN)
            if (sendDropdown != null) sendAnchor = dropBox
            rightListHit(dropBox) { _, _ -> toggleSendDropdown() }
            y += 34f

            if (tab.sendTarget == ChatSendTarget.COMMAND) {
                val cmdBox = UiRect(left, y, minOf(width, 320f), 28f)
                commandInput.draw(draw, cmdBox, placeholder = "e.g. msg Alice or pc", mono = true, prefix = "/", size = UiTheme.smallSize)
                rightListHit(cmdBox) { x, _ -> focusField(Field.COMMAND, x, cmdBox) }
            }
        }
        rightScroll.draw(draw)
    }

    private fun drawIconPicker(draw: UiDraw, tab: ChatTabDefinition, left: Float, startY: Float, width: Float): Float {
        val cell = 28f
        val gap = 4f
        val cols = ((width + gap) / (cell + gap)).toInt().coerceAtLeast(1)
        val icons = ChatTabIcon.entries
        for (i in icons.indices) {
            val icon = icons[i]
            val box = UiRect(left + (i % cols) * (cell + gap), startY + (i / cols) * (cell + gap), cell, cell)
            val selected = tab.icon == icon
            val hovered = draw.hovered(box)
            draw.outlined(
                box,
                if (selected) UiTheme.selected else if (hovered) UiTheme.hover else UiTheme.input,
                if (selected) UiTheme.accent else if (hovered) UiTheme.edge else UiTheme.outline,
            )
            val uiIcon = icon.toUiIcon()
            val color = if (selected) (tab.accentColor ?: UiTheme.accent) else if (hovered) UiTheme.text else UiTheme.secondary
            if (uiIcon != null) draw.icon(uiIcon, box.cx, box.cy, color, 14f)
            else draw.centered("-", box, color, UiTheme.smallSize)
            if (hovered) tooltip = icon.label
            rightListHit(box) { _, _ -> updateSelected { it.copy(icon = icon) } }
        }
        val rows = ceil(icons.size / cols.toFloat()).toInt()
        return startY + rows * (cell + gap) - gap
    }

    private fun drawTabColorRow(draw: UiDraw, tab: ChatTabDefinition, left: Float, y: Float, width: Float): Float {
        if (width >= 380f) {
            val half = (width - 12f) / 2f
            drawTabColorControl(draw, "Accent Color", tab.accentColor, ChatTabs.accentColor.value, ColorTarget.ACCENT, UiRect(left, y, half, 28f))
            drawTabColorControl(draw, "Text Color", tab.textColor, ChatTabs.selectedTextColor.value, ColorTarget.TEXT, UiRect(left + half + 12f, y, half, 28f))
            return y + 32f
        }
        drawTabColorControl(draw, "Accent Color", tab.accentColor, ChatTabs.accentColor.value, ColorTarget.ACCENT, UiRect(left, y, width, 28f))
        drawTabColorControl(draw, "Text Color", tab.textColor, ChatTabs.selectedTextColor.value, ColorTarget.TEXT, UiRect(left, y + 34f, width, 28f))
        return y + 66f
    }

    private fun drawTabColorControl(
        draw: UiDraw,
        label: String,
        current: Int?,
        fallback: Int,
        target: ColorTarget,
        row: UiRect,
    ) {
        val clearW = if (current != null) 44f else 0f
        val clearGap = if (current != null) 4f else 0f
        val labelW = minOf(78f, row.w * 0.4f)
        draw.text(label, row.x + 2f, row.cy, UiTheme.secondary, UiTheme.smallSize, labelW)
        val btnBox = UiRect(row.x + labelW + 4f, row.y, (row.w - labelW - 4f - clearW - clearGap).coerceAtLeast(64f), row.h)
        val active = colorTarget == target
        draw.face(btnBox, active = active)
        draw.swatch(UiRect(btnBox.x + 7f, btnBox.cy - 7f, 14f, 14f), current ?: fallback, 7f)
        val text = current?.let { ColorPickerPopup.hex(it, true) } ?: "default"
        draw.text(text, btnBox.x + 27f, btnBox.cy, if (current != null) UiTheme.text else UiTheme.muted, UiTheme.smallSize, (btnBox.w - 34f).coerceAtLeast(0f), mono = current != null)
        if (active) colorAnchor = btnBox
        rightListHit(btnBox) { _, _ -> toggleColorPicker(target, current ?: fallback) }

        if (current != null) {
            val clearBox = UiRect(btnBox.right + clearGap, row.y, clearW, row.h)
            draw.button(clearBox, "Clear")
            rightListHit(clearBox) { _, _ ->
                if (colorTarget == target) dismissTabPopups()
                updateSelected { if (target == ColorTarget.ACCENT) it.copy(accentColor = null) else it.copy(textColor = null) }
            }
        }
    }

    private fun drawSourceGrid(draw: UiDraw, tab: ChatTabDefinition, items: List<ChatSource>, left: Float, startY: Float, width: Float): Float {
        val cols = (width / SOURCE_CELL_W).toInt().coerceIn(1, 4)
        val cellW = width / cols
        for (i in items.indices) {
            val source = items[i]
            val box = UiRect(left + (i % cols) * cellW, startY + (i / cols) * 24f, cellW - 4f, 22f)
            val checked = source in tab.sources
            drawInlineCheckbox(draw, box, source.label, checked) {
                updateSelected { current ->
                    val next = if (source in current.sources) current.sources - source else current.sources + source
                    current.copy(sources = next)
                }
            }
        }
        val rows = ceil(items.size / cols.toFloat()).toInt()
        return startY + rows * 24f
    }

    private fun recentPlayerSuggestions(tab: ChatTabDefinition): List<String> {
        val existing = tab.players.mapTo(HashSet()) { it.lowercase() }
        return recentPlayersProvider().filter { it.lowercase() !in existing }.take(6)
    }

    private fun drawTemplateChips(draw: UiDraw, left: Float, startY: Float, width: Float): Float {
        var x = left
        var y = startY
        val labelW = SkijaFonts.measureWidth("Quick fill:", 11f) + 8f
        draw.text("Quick fill:", x, y + 11f, UiTheme.muted, 11f)
        x += labelW
        val chipH = 22f
        val gap = 6f
        for (template in ChatTabTemplate.entries) {
            val chipW = SkijaFonts.measureWidth(template.label, UiTheme.smallSize) + 18f
            if (x > left + labelW && x + chipW > left + width) {
                x = left
                y += chipH + 5f
            }
            val chip = UiRect(x, y, minOf(chipW, width), chipH)
            draw.button(chip, template.label)
            rightListHit(chip) { _, _ -> applyTemplate(template) }
            x += chip.w + gap
        }
        return y + chipH
    }

    private fun drawRecentPlayerChips(draw: UiDraw, suggestions: List<String>, left: Float, startY: Float, width: Float): Float {
        var x = left
        var y = startY
        val labelW = SkijaFonts.measureWidth("Recent:", 11f) + 8f
        draw.text("Recent:", x, y + 11f, UiTheme.muted, 11f)
        x += labelW
        val chipH = 22f
        val gap = 5f
        for (name in suggestions) {
            val label = "+ $name"
            val chipW = SkijaFonts.measureWidth(label, UiTheme.smallSize) + 16f
            if (x > left + labelW && x + chipW > left + width) {
                x = left
                y += chipH + 5f
            }
            val chip = UiRect(x, y, minOf(chipW, width), chipH)
            val hovered = draw.hovered(chip)
            draw.outlined(chip, if (hovered) UiTheme.hover else UiTheme.frame, if (hovered) UiTheme.accent else UiTheme.outline, chipH / 2f)
            draw.centered(label, chip, if (hovered) UiTheme.text else UiTheme.secondary, UiTheme.smallSize)
            rightListHit(chip) { _, _ ->
                playerError = null
                updateSelected { it.copy(players = ChatTabsCodec.normalizePlayers(it.players + name)) }
            }
            x += chip.w + gap
        }
        return y + chipH
    }

    private fun drawPlayerChips(draw: UiDraw, players: List<String>, left: Float, startY: Float, width: Float): Float {
        var x = left
        var y = startY
        val chipH = 22f
        val gap = 6f
        for (player in players) {
            val chipW = SkijaFonts.measureWidth(player, UiTheme.smallSize) + 28f
            if (x > left && x + chipW > left + width) {
                x = left
                y += chipH + 5f
            }
            val chip = UiRect(x, y, minOf(chipW, width), chipH)
            val hovered = draw.hovered(chip)
            draw.outlined(chip, if (hovered) UiTheme.hover else UiTheme.raised, if (hovered) UiTheme.edge else UiTheme.outline, chipH / 2f)
            draw.text(player, chip.x + 9f, chip.cy, UiTheme.text, UiTheme.smallSize, (chip.w - 24f).coerceAtLeast(0f))
            draw.icon(UiIcon.CLOSE, chip.right - 11f, chip.cy, if (hovered) UiTheme.error else UiTheme.muted, 9f)
            rightListHit(chip) { _, _ ->
                updateSelected { it.copy(players = it.players.filterNot { p -> p.equals(player, ignoreCase = true) }) }
            }
            x += chip.w + gap
        }
        return y + chipH
    }

    private fun drawInlineCheckbox(draw: UiDraw, box: UiRect, label: String, checked: Boolean, onToggle: () -> Unit) {
        draw.rowHover(box)
        draw.checkbox(UiRect(box.x + 4f, box.cy - 7f, 14f, 14f), checked)
        draw.text(label, box.x + 24f, box.cy, if (checked) UiTheme.text else UiTheme.secondary, UiTheme.smallSize, (box.w - 28f).coerceAtLeast(0f))
        rightListHit(box) { _, _ -> onToggle() }
    }

    private fun sectionHeader(draw: UiDraw, title: String, left: Float, y: Float, width: Float): Float {
        draw.text(title, left + 2f, y + 8f, UiTheme.text, UiTheme.bodySize, width, strong = true)
        draw.divider(left, left + width, y + 20f)
        return y + 28f
    }

    private fun measureInspectorHeight(tab: ChatTabDefinition, width: Float): Float {
        var h = 24f
        h += 30f + if (width >= 340f) 32f else 62f
        if (ChatTabsCodec.cleanName(nameInput.value).isEmpty()) h += 16f
        val iconCols = ((width + 4f) / 32f).toInt().coerceAtLeast(1)
        val iconRows = ceil(ChatTabIcon.entries.size / iconCols.toFloat()).toInt()
        h += 8f + 28f + iconRows * 32f + 8f + if (width >= 380f) 32f else 66f
        if (!tab.matchAll) {
            h += 12f + 28f + 30f + 8f
            val cols = (width / SOURCE_CELL_W).toInt().coerceIn(1, 4)
            for (group in ChatSourceGroup.entries) {
                val count = ChatSource.entries.count { it.group == group }
                h += 18f + ceil(count / cols.toFloat()).toInt() * 24f + 8f
            }
            h += 4f + 28f + 16f + 32f
            if (playerError != null) h += 16f
            val suggestions = recentPlayerSuggestions(tab)
            if (suggestions.isNotEmpty()) h += 30f
            if (tab.players.isNotEmpty()) {
                var cx = 0f
                var rows = 1
                for (player in tab.players) {
                    val w = SkijaFonts.measureWidth(player, UiTheme.smallSize) + 28f
                    if (cx > 0f && cx + w > width) {
                        cx = 0f
                        rows++
                    }
                    cx += w + 6f
                }
                h += rows * 27f + 6f + 28f
            }
        }
        h += 8f + 28f
        if (!tab.matchAll) {
            h += 16f + 32f
            if (ChatTabsCodec.filterProblem(includeInput.value) != null) h += 16f
        }
        h += 16f + 32f
        if (ChatTabsCodec.filterProblem(excludeInput.value) != null) h += 16f
        h += 8f + 28f + 34f
        if (tab.sendTarget == ChatSendTarget.COMMAND) h += 34f
        return h + 24f
    }

    private fun drawAppearancePane(draw: UiDraw, body: UiRect, screen: UiRect, seconds: Float) {
        val left = body.x + PAD
        val right = body.right - maxOf(PAD, UiScroll.CONTENT_GUTTER)
        val width = (right - left).coerceAtLeast(0f)

        val topBarY = body.y + 10f
        val resetBtn = UiRect(right - 126f, topBarY, 126f, 26f)
        draw.text("Presets:", left + 2f, topBarY + 13f, UiTheme.muted, UiTheme.smallSize, strong = true)
        var px = left + SkijaFonts.measureWidth("Presets:", UiTheme.smallSize, strong = true) + 10f
        val currentStyle = appearanceProvider().style
        for (preset in ChatTabStylePreset.entries) {
            val pw = SkijaFonts.measureWidth(preset.label, UiTheme.smallSize) + 18f
            if (px + pw > resetBtn.x - 8f) break
            val pBox = UiRect(px, topBarY, pw, 26f)
            draw.button(pBox, preset.label, active = preset.appearance.style == currentStyle && preset.appearance.stripBackground == appearanceProvider().stripBackground)
            headerHits += Hit(pBox) { _, _ -> onApplyPreset(preset.appearance) }
            px += pw + 6f
        }
        draw.button(resetBtn, "Reset Appearance")
        headerHits += Hit(resetBtn) { _, _ -> onResetAppearance() }

        val listTop = topBarY + 34f
        appearanceViewport = UiRect(body.x, listTop, body.w, (body.bottom - 8f - listTop).coerceAtLeast(0f))
        appearanceControls.begin(appearanceViewport, screen)

        val entries = appearanceSettingsProvider()
        val ordered = entries.sortedBy {
            when (it.group) {
                "Appearance" -> 0
                "Colors" -> 1
                else -> 2
            }
        }
        var contentH = 8f
        var prevGroup: String? = null
        for (entry in ordered) {
            val g = entry.group ?: "Behavior"
            if (g != prevGroup) {
                if (prevGroup != null) contentH += 10f
                contentH += 26f
                prevGroup = g
            }
            contentH += appearanceControls.height(entry, width) + 6f
        }
        val origin = listTop - appearanceScroll.layout(appearanceViewport, contentH, seconds, trackInset = 4f)

        draw.clipped(appearanceViewport) {
            var y = origin + 4f
            var currentGroup: String? = null
            for (entry in ordered) {
                val g = entry.group ?: "Behavior"
                if (g != currentGroup) {
                    if (currentGroup != null) y += 10f
                    y = sectionHeader(draw, g, left, y, width)
                    currentGroup = g
                }
                val h = appearanceControls.height(entry, width)
                appearanceControls.row(draw, entry, UiRect(left, y, width, h), seconds)
                y += h + 6f
            }
        }
        appearanceScroll.draw(draw)
    }

    private fun drawTabPopups(draw: UiDraw, screen: UiRect) {
        sendPopupBox = null
        colorPopupBox = null
        val dropdown = sendDropdown
        if (dropdown != null) {
            val anchor = sendAnchor
            if (anchor == null || !rightViewport.intersects(anchor)) {
                sendDropdown = null
            } else {
                sendPopupBox = dropdown.draw(draw, anchor, screen, minWidth = 170f)
            }
        }
        val picker = colorPicker
        if (picker != null) {
            val anchor = colorAnchor
            if (anchor == null || !rightViewport.intersects(anchor)) {
                colorPicker = null
                colorTarget = null
            } else {
                colorPopupBox = picker.draw(draw, anchor, screen)
            }
        }
    }

    private fun toggleSendDropdown() {
        clearFieldFocus()
        colorPicker?.dismiss()
        colorPicker = null
        colorTarget = null
        if (sendDropdown != null) {
            sendDropdown = null
            return
        }
        val current = selectedTab().sendTarget
        sendDropdown = DropdownPopup(ChatSendTarget.entries.map(ChatSendTarget::label)) { current.label }
    }

    private fun toggleColorPicker(target: ColorTarget, initialArgb: Int) {
        clearFieldFocus()
        sendDropdown = null
        if (colorTarget == target && colorPicker != null) {
            dismissTabPopups()
            return
        }
        colorTarget = target
        val proxy = Setting("tab_color", "Tab Color", null, SettingKind.COLOR, initialArgb, Int.serializer())
        colorPicker = ColorPickerPopup(proxy) {
            applyTabColor(target, proxy.value)
        }
    }

    private fun applyTabColor(target: ColorTarget, argb: Int) {
        updateSelected {
            if (target == ColorTarget.ACCENT) it.copy(accentColor = argb)
            else it.copy(textColor = argb)
        }
    }

    private fun hasTabPopup(): Boolean = sendDropdown != null || colorPicker != null

    private fun dismissTabPopups() {
        sendDropdown = null
        sendPopupBox = null
        colorPicker?.dismiss()
        colorPicker = null
        colorTarget = null
        colorPopupBox = null
        colorDrag = null
    }

    private fun addNewTab() {
        val id = ChatTabsCodec.nextId("custom", tabs.map(ChatTabDefinition::id))
        val created = ChatTabDefinition(
            id = id,
            name = "new tab",
            enabled = true,
            sources = setOf(ChatSource.PARTY),
            sendTarget = ChatSendTarget.AUTO,
            icon = ChatTabIcon.STAR,
        )
        tabs += created
        persist()
        selectTab(created.id)
        focusField(Field.NAME, null, null)
        nameInput.selectAll()
    }

    private fun resetToDefaults() {
        tabs.clear()
        tabs.addAll(ChatTabsCodec.defaultTabs())
        persist()
        selectTab(tabs.first().id)
    }

    private fun deleteTab(index: Int) {
        if (tabs.size <= 1 || index !in tabs.indices) return
        val removed = tabs.removeAt(index)
        if (tabs.none { it.enabled }) tabs[0] = tabs[0].copy(enabled = true)
        persist()
        if (removed.id == selectedId) {
            selectTab(tabs[index.coerceAtMost(tabs.lastIndex)].id)
        }
    }

    private fun moveTab(move: ReorderDrag.Move) {
        val from = tabs.indexOfFirst { it.id == move.key }
        val to = tabs.indexOfFirst { it.id == move.onto }
        if (from < 0 || to < 0) return
        tabs.add(to, tabs.removeAt(from))
        persist()
    }

    private fun nudgeSelectedTab(step: Int) {
        moveTab(rowDrag.nudge(selectedId, step) ?: return)
        val top = selectedIndex() * (TAB_ROW_H + TAB_ROW_GAP)
        leftScroll.reveal(top, top + TAB_ROW_H)
    }

    private fun cancelReorder() {
        rowDrag.cancel()
        chipDrag.cancel()
    }

    private fun applyTemplate(template: ChatTabTemplate) {
        updateSelected { current ->
            current.copy(
                matchAll = false,
                sources = template.sources,
                icon = template.icon,
                accentColor = template.accentColor,
                sendTarget = template.sendTarget,
            )
        }
    }

    private fun duplicateSelectedTab() {
        val source = selectedTab()
        val copyName = ChatTabsCodec.cleanName("${source.name} copy")
        val id = ChatTabsCodec.nextId(copyName, tabs.map(ChatTabDefinition::id))
        val copy = source.copy(id = id, name = copyName, enabled = true)
        val insertAt = (selectedIndex() + 1).coerceAtMost(tabs.size)
        tabs.add(insertAt, copy)
        persist()
        selectTab(copy.id)
        focusField(Field.NAME, null, null)
        nameInput.selectAll()
    }

    private fun toggleTabEnabled(index: Int) {
        if (index !in tabs.indices) return
        val current = tabs[index]
        if (current.enabled && tabs.count { it.enabled } <= 1) {
            status = "keep at least one visible tab"
            return
        }
        status = null
        tabs[index] = current.copy(enabled = !current.enabled)
        persist()
    }

    private fun addTypedPlayers() {
        val raw = playerInput.value.trim()
        if (raw.isEmpty()) return
        val tokens = raw.split(',', ' ', ';', '\n', '\r').map(String::trim).filter(String::isNotEmpty)
        val invalid = tokens.firstOrNull { !ChatTabsCodec.isValidPlayerName(it) }
        if (invalid != null) {
            playerError = "invalid username: $invalid"
            return
        }
        val added = ChatTabsCodec.parsePlayerInput(raw)
        if (added.isEmpty()) return
        playerError = null
        updateSelected { current ->
            current.copy(players = ChatTabsCodec.normalizePlayers(current.players + added))
        }
        playerInput.replace("")
    }

    private fun inputFor(field: Field): UiTextInput = when (field) {
        Field.NAME -> nameInput
        Field.PLAYER -> playerInput
        Field.INCLUDE -> includeInput
        Field.EXCLUDE -> excludeInput
        Field.COMMAND -> commandInput
    }

    private fun focusField(field: Field, clickX: Float?, box: UiRect?) {
        dismissTabPopups()
        if (focusedField != null && focusedField != field) {
            inputFor(focusedField!!).active = false
        }
        focusedField = field
        val input = inputFor(field)
        if (clickX != null && box != null) {
            val mono = field == Field.INCLUDE || field == Field.EXCLUDE || field == Field.COMMAND
            val prefix = if (field == Field.COMMAND) "/" else ""
            val size = if (mono) UiTheme.smallSize else UiTheme.bodySize
            input.focus(clickX, UiTextInput.content(box, prefix = prefix, mono = mono, size = size), mono = mono, size = size)
        } else {
            input.active = true
        }
    }

    private fun clearFieldFocus() {
        focusedField?.let { inputFor(it).active = false }
        focusedField = null
    }

    private fun syncActiveField() {
        when (focusedField) {
            Field.NAME -> {
                val clean = ChatTabsCodec.cleanName(nameInput.value)
                if (clean.isNotEmpty()) updateSelected { it.copy(name = clean) }
            }
            Field.INCLUDE -> updateSelected { it.copy(includeFilters = ChatTabsCodec.parseFilterList(includeInput.value)) }
            Field.EXCLUDE -> updateSelected { it.copy(excludeFilters = ChatTabsCodec.parseFilterList(excludeInput.value)) }
            Field.COMMAND -> updateSelected { it.copy(sendCommand = commandInput.value.trim().removePrefix("/")) }
            Field.PLAYER -> playerError = null
            null -> Unit
        }
    }

    private fun leftListHit(box: UiRect, run: () -> Unit) {
        if (leftViewport.intersects(box)) leftHits += Hit(box) { _, _ -> run() }
    }

    private fun rightListHit(box: UiRect, run: (Float, Float) -> Unit) {
        if (rightViewport.intersects(box)) rightHits += Hit(box, run)
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        val x = toUi(event.x())
        val y = toUi(event.y())
        val button = event.button()

        if (reordering && button != InputConstants.MOUSE_BUTTON_LEFT) return true
        cancelReorder()

        if (mode == Mode.APPEARANCE) {
            if (appearanceControls.captureMouse(event.buttonInfo()) || appearanceControls.clickPopup(x, y, button)) return true
        } else if (hasTabPopup()) {
            return clickTabPopup(x, y, button)
        }

        if (button != InputConstants.MOUSE_BUTTON_LEFT) return super.mouseClicked(event, doubleClick)

        headerHits.lastOrNull { it.box.contains(x, y) }?.let {
            it.onClick(x, y)
            return true
        }
        previewHits.lastOrNull { it.box.contains(x, y) }?.let {
            it.onClick(x, y)
            return true
        }

        if (mode == Mode.APPEARANCE) {
            if (appearanceScroll.click(x, y)) return true
            if (appearanceControls.click(x, y)) return true
            return true
        }

        if (leftScroll.click(x, y) || rightScroll.click(x, y)) return true
        if (leftViewport.contains(x, y) || y < leftViewport.y) {
            leftHits.lastOrNull { it.box.contains(x, y) }?.let {
                clearFieldFocus()
                it.onClick(x, y)
                return true
            }
        }
        if (rightViewport.contains(x, y)) {
            rightHits.lastOrNull { it.box.contains(x, y) }?.let {
                it.onClick(x, y)
                return true
            }
        }
        clearFieldFocus()
        return true
    }

    private fun clickTabPopup(x: Float, y: Float, button: Int): Boolean {
        val dropdown = sendDropdown
        if (dropdown != null) {
            if (sendPopupBox?.contains(x, y) == true && button == InputConstants.MOUSE_BUTTON_LEFT) {
                dropdown.optionAt(x, y)?.let { chosen ->
                    updateSelected { it.copy(sendTarget = ChatSendTarget.parse(chosen)) }
                    sendDropdown = null
                }
            } else {
                sendDropdown = null
            }
            return true
        }
        val picker = colorPicker
        val target = colorTarget
        if (picker != null && target != null) {
            if (colorPopupBox?.contains(x, y) == true && button == InputConstants.MOUSE_BUTTON_LEFT) {
                picker.click(x, y) { dragAction ->
                    colorDragChanged = false
                    colorDrag = { px, py ->
                        val before = picker.color
                        dragAction(px, py)
                        if (picker.color != before) {
                            colorDragChanged = true
                            applyTabColor(target, picker.color)
                        }
                    }
                    colorDrag?.invoke(x, y)
                }
            } else {
                dismissTabPopups()
            }
            return true
        }
        return false
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        val x = toUi(event.x())
        val y = toUi(event.y())
        colorDrag?.let {
            it(x, y)
            return true
        }
        if (rowDrag.move(y) || chipDrag.move(x)) return true
        if (mode == Mode.APPEARANCE) {
            if (appearanceControls.drag(x, y) || appearanceScroll.drag(y)) return true
        } else {
            if (leftScroll.drag(y) || rightScroll.drag(y)) return true
        }
        return super.mouseDragged(event, dx, dy)
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        if (colorDrag != null) {
            colorDrag = null
            if (colorDragChanged) persist()
            colorDragChanged = false
            return true
        }
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            (rowDrag.drop() ?: chipDrag.drop())?.let(::moveTab)
        }
        if (mode == Mode.APPEARANCE) {
            appearanceControls.release()
            appearanceScroll.release()
        } else {
            leftScroll.release()
            rightScroll.release()
        }
        return super.mouseReleased(event)
    }

    override fun mouseScrolled(x: Double, y: Double, horizontal: Double, vertical: Double): Boolean {
        val ux = toUi(x)
        val uy = toUi(y)
        if (mode == Mode.APPEARANCE) {
            if (appearanceControls.wheel(ux, uy, vertical)) return true
            if (appearanceScroll.wheel(ux, uy, vertical)) return true
            return false
        }
        sendDropdown?.let {
            if (sendPopupBox?.contains(ux, uy) == true) it.scroll(vertical)
            return true
        }
        if (leftScroll.wheel(ux, uy, vertical) || rightScroll.wheel(ux, uy, vertical)) return true
        return false
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        if (reordering) {
            if (event.isEscape) cancelReorder()
            return true
        }
        if (mode == Mode.APPEARANCE) {
            if (appearanceControls.key(event)) return true
            if (event.isEscape) {
                onClose()
                return true
            }
            return super.keyPressed(event)
        }

        colorPicker?.let { picker ->
            if (picker.editingHex) {
                picker.key(event)
                return true
            }
            if (event.isEscape) {
                dismissTabPopups()
                return true
            }
            return true
        }
        sendDropdown?.let { popup ->
            when {
                event.isEscape -> sendDropdown = null
                event.isConfirmation -> {
                    updateSelected { it.copy(sendTarget = ChatSendTarget.parse(popup.focusedOption)) }
                    sendDropdown = null
                }
                event.key() == InputConstants.KEY_UP -> popup.move(-1)
                event.key() == InputConstants.KEY_DOWN -> popup.move(1)
            }
            return true
        }

        if (event.hasAltDown() && (event.key() == InputConstants.KEY_UP || event.key() == InputConstants.KEY_DOWN)) {
            cancelReorder()
            nudgeSelectedTab(if (event.key() == InputConstants.KEY_UP) -1 else 1)
            return true
        }

        focusedField?.let { field ->
            if (event.isEscape) {
                clearFieldFocus()
                return true
            }
            if (event.isConfirmation) {
                if (field == Field.PLAYER) addTypedPlayers() else clearFieldFocus()
                return true
            }
            if (inputFor(field).key(event)) {
                syncActiveField()
                return true
            }
            return true
        }

        if (event.isEscape) {
            onClose()
            return true
        }
        return super.keyPressed(event)
    }

    override fun charTyped(event: CharacterEvent): Boolean {
        if (mode == Mode.APPEARANCE) return appearanceControls.type(event)
        colorPicker?.let { return it.type(event) }
        focusedField?.let { field ->
            if (inputFor(field).type(event)) {
                syncActiveField()
                return true
            }
        }
        return false
    }

    override fun resize(width: Int, height: Int) {
        cancelReorder()
        super.resize(width, height)
    }

    override fun removed() {
        cancelReorder()
        appearanceControls.finish()
        dismissTabPopups()
        clearFieldFocus()
        super.removed()
    }

    private companion object {
        val logger = LoggerFactory.getLogger(ChatTabsEditorScreen::class.java)
        const val PAD = 16f
        const val TAB_ROW_H = 44f
        const val TAB_ROW_GAP = 6f
        const val GRIP_W = 22f
        const val SOURCE_CELL_W = 148f
    }
}

private const val HEADER_HEIGHT = 48f
private const val PREVIEW_HEIGHT = 68f
private const val LEFT_SHARE = 0.30f
private const val MIN_LEFT_W = 210f
private const val MAX_LEFT_W = 290f
