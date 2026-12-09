package dev.gsm.features.general.profileviewer

import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.ui.skija.SkijaFonts
import dev.gsm.ui.skija.UiAnim
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiIcon
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ColorUtil
import io.github.humbleui.skija.Paint
import io.github.humbleui.skija.PaintMode
import io.github.humbleui.skija.PaintStrokeCap
import io.github.humbleui.types.Rect
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.world.entity.player.PlayerSkin
import net.minecraft.world.item.ItemStack
import kotlin.math.ceil
import kotlin.math.floor

internal class ProfileOverlayQueue {
    private data class QueuedItem(
        val stack: ItemStack,
        val box: UiRect,
        val iconSize: Float,
        val clip: UiRect?,
        val decorations: Boolean,
    )

    private data class QueuedFace(
        val skin: PlayerSkin,
        val box: UiRect,
        val clip: UiRect?,
    )

    private data class QueuedAvatar(
        val skin: PlayerSkin,
        val armor: List<ItemStack>,
        val heldItem: ItemStack,
        val showArmor: Boolean,
        val box: UiRect,
        val clip: UiRect?,
        val yawOffset: Float,
    )

    private val items = ArrayList<QueuedItem>()
    private val faces = ArrayList<QueuedFace>()
    private var avatar: QueuedAvatar? = null
    var hoveredItem: ItemStack? = null
    var skijaTooltip: String? = null
    val occlusions = ArrayList<UiRect>()

    fun reset() {
        items.clear()
        faces.clear()
        avatar = null
        hoveredItem = null
        skijaTooltip = null
        occlusions.clear()
    }

    fun item(stack: ItemStack, box: UiRect, iconSize: Float = 16f, clip: UiRect? = null, decorations: Boolean = false) {
        if (stack.isEmpty || box.w <= 0f || box.h <= 0f) return
        if (clip != null && !box.intersects(clip)) return
        items += QueuedItem(stack, box, iconSize, clip, decorations)
    }

    fun face(skin: PlayerSkin, box: UiRect, clip: UiRect? = null) {
        if (box.w <= 0f || box.h <= 0f) return
        if (clip != null && !box.intersects(clip)) return
        faces += QueuedFace(skin, box, clip)
    }

    fun avatar(
        skin: PlayerSkin,
        armor: List<ItemStack>,
        heldItem: ItemStack,
        showArmor: Boolean,
        box: UiRect,
        clip: UiRect? = null,
        yawOffset: Float = 0f,
    ) {
        if (box.w <= 0f || box.h <= 0f) return
        if (clip != null && !box.intersects(clip)) return
        avatar = QueuedAvatar(skin, armor, heldItem, showArmor, box, clip, yawOffset)
    }

    fun extract(
        graphics: GuiGraphicsExtractor,
        playerModel: ProfilePlayerModel,
        mouseX: Int,
        mouseY: Int,
        scale: Float,
    ) {
        val client = Minecraft.getInstance()
        val guiScale = client.window.guiScale.coerceAtLeast(1)
        val guiPerUi = scale / guiScale
        val font = client.font
        fun isOccluded(box: UiRect): Boolean = occlusions.any { it.intersects(box) }

        avatar?.let { model ->
            if (!isOccluded(model.box)) {
                val clip = model.clip
                if (clip != null) enableClip(graphics, clip, guiPerUi)
                try {
                    val x0 = floor(model.box.x * guiPerUi).toInt()
                    val y0 = floor(model.box.y * guiPerUi).toInt()
                    val x1 = ceil(model.box.right * guiPerUi).toInt()
                    val y1 = ceil(model.box.bottom * guiPerUi).toInt()
                    val entityScale = ((y1 - y0) * 0.41f).coerceAtLeast(12f)
                    playerModel.extractAvatar(
                        graphics,
                        model.skin,
                        model.armor,
                        model.heldItem,
                        model.showArmor,
                        x0,
                        y0,
                        x1,
                        y1,
                        entityScale,
                        model.yawOffset,
                        mouseX.toFloat(),
                        mouseY.toFloat(),
                    )
                } finally {
                    if (clip != null) graphics.disableScissor()
                }
            }
        }

        for (face in faces) {
            if (isOccluded(face.box)) continue
            val clip = face.clip
            if (clip != null) enableClip(graphics, clip, guiPerUi)
            try {
                playerModel.extractFace(graphics, face.skin, face.box.x * guiPerUi, face.box.y * guiPerUi, face.box.w * guiPerUi)
            } finally {
                if (clip != null) graphics.disableScissor()
            }
        }

        val pose = graphics.pose()
        var activeClip: UiRect? = null
        try {
            for (entry in items) {
                if (isOccluded(entry.box)) continue
                if (entry.clip != activeClip) {
                    if (activeClip != null) graphics.disableScissor()
                    activeClip = entry.clip
                    if (activeClip != null) enableClip(graphics, activeClip, guiPerUi)
                }
                val itemScale = (entry.iconSize * guiPerUi) / 16f
                pose.pushMatrix()
                try {
                    pose.translate(entry.box.cx * guiPerUi, entry.box.cy * guiPerUi)
                    pose.scale(itemScale, itemScale)
                    graphics.item(entry.stack, -8, -8)
                    if (entry.decorations) graphics.itemDecorations(font, entry.stack, -8, -8)
                } finally {
                    pose.popMatrix()
                }
            }
        } finally {
            if (activeClip != null) graphics.disableScissor()
        }

        if (occlusions.isEmpty()) {
            hoveredItem?.takeIf { !it.isEmpty }?.let { stack ->
                ProfileTooltip.extract(graphics, stack, mouseX, mouseY, scale, guiScale)
            }
        }
    }

    private fun enableClip(graphics: GuiGraphicsExtractor, clip: UiRect, guiPerUi: Float) {
        graphics.enableScissor(
            floor(clip.x * guiPerUi).toInt(),
            floor(clip.y * guiPerUi).toInt(),
            ceil(clip.right * guiPerUi).toInt(),
            ceil(clip.bottom * guiPerUi).toInt(),
        )
    }
}

internal object ProfileDraw {
    fun progressBar(draw: UiDraw, box: UiRect, progress: Double, color: Int, maxed: Boolean = false) {
        if (box.w <= 0f || box.h <= 0f) return
        val radius = box.h / 2f
        draw.fill(box, UiTheme.input, radius)
        val fraction = if (maxed) 1f else progress.toFloat().coerceIn(0f, 1f)
        val fillW = (box.w * fraction).coerceAtLeast(if (fraction > 0f) box.h else 0f)
        if (fillW <= 0f) return
        val base = if (maxed) ProfileColors.MAXED_GOLD else color
        val bright = UiTheme.blend(base, 0xFFFFFFFF.toInt(), 0.24f)
        draw.gradient(UiRect(box.x, box.y, minOf(fillW, box.w), box.h), intArrayOf(base, bright), vertical = false, radius = radius)
    }

    fun pill(
        draw: UiDraw,
        x: Float,
        cy: Float,
        text: String,
        color: Int,
        bgAlpha: Int = 0x26,
        borderAlpha: Int = 0x55,
        size: Float = 11f,
        mono: Boolean = false,
        strong: Boolean = false,
    ): UiRect {
        val textW = SkijaFonts.measureWidth(text, size, mono, strong)
        val w = textW + 12f
        val h = size + 7f
        val box = UiRect(x, cy - h / 2f, w, h)
        draw.outlined(box, ColorUtil.withAlpha(color, bgAlpha), ColorUtil.withAlpha(color, borderAlpha), h / 2f)
        draw.centered(text, box, color, size, mono, strong)
        return box
    }

    fun iconBadge(
        draw: UiDraw,
        overlay: ProfileOverlayQueue,
        box: UiRect,
        stack: ItemStack,
        tint: Int,
        clip: UiRect? = null,
        iconSize: Float = (box.w - 10f).coerceAtLeast(14f),
        radius: Float = UiTheme.controlRadius,
    ) {
        draw.outlined(
            box,
            ColorUtil.withAlpha(tint, 0x20),
            ColorUtil.withAlpha(tint, 0x52),
            radius,
        )
        overlay.item(stack, box, iconSize = iconSize, clip = clip)
    }

    fun itemSlot(
        draw: UiDraw,
        overlay: ProfileOverlayQueue,
        box: UiRect,
        stack: ItemStack,
        clip: UiRect? = null,
        highlighted: Boolean = false,
        emptyIcon: UiIcon? = null,
        emptyLabel: String? = null,
        decorations: Boolean = true,
    ): Boolean {
        val hovered = draw.hovered(box) && (clip == null || clip.contains(draw.mouseX, draw.mouseY))
        val rarity = if (stack.isEmpty) null else SkyBlockItemUtil.metadata(stack).rarity
        val fill = when {
            !stack.isEmpty -> ProfileColors.slotFill(rarity, hovered)
            hovered -> UiTheme.hover
            else -> UiTheme.input
        }
        val border = when {
            highlighted -> UiTheme.accent
            !stack.isEmpty -> ProfileColors.slotBorder(rarity, hovered)
            hovered -> UiTheme.edge
            else -> UiTheme.divider
        }
        draw.outlined(box, fill, border, UiTheme.controlRadius)
        if (highlighted) draw.border(box.inset(1f), ColorUtil.withAlpha(UiTheme.accent, 0x70), UiTheme.controlRadius - 1f)
        if (stack.isEmpty) {
            if (emptyIcon != null) {
                draw.icon(emptyIcon, box.cx, box.cy, ColorUtil.withAlpha(UiTheme.muted, 0x60), minOf(box.w, box.h) * 0.44f)
            } else if (!emptyLabel.isNullOrEmpty()) {
                draw.centered(emptyLabel, box, ColorUtil.withAlpha(UiTheme.muted, 0x70), 10f)
            }
            return hovered
        }
        val iconSize = (minOf(box.w, box.h) - 8f).coerceAtLeast(16f)
        overlay.item(stack, box, iconSize = iconSize, clip = clip, decorations = decorations)
        if (hovered) overlay.hoveredItem = stack
        return hovered
    }

    fun kpiCard(
        draw: UiDraw,
        overlay: ProfileOverlayQueue,
        box: UiRect,
        label: String,
        value: String,
        subtitle: String,
        icon: ItemStack,
        tint: Int,
        valueColor: Int = UiTheme.text,
        clip: UiRect? = null,
        progress: Double? = null,
        opensPage: Boolean = false,
    ) {
        val hovered = opensPage && draw.hovered(box) && (clip == null || clip.contains(draw.mouseX, draw.mouseY))
        draw.outlined(box, if (hovered) UiTheme.hover else UiTheme.raised, if (hovered) UiTheme.edge else UiTheme.divider, UiTheme.cardRadius)
        if (hovered) draw.icon(UiIcon.ARROW_RIGHT, box.right - 13f, box.y + 13f, UiTheme.secondary, 9f)
        val badgeSize = 30f
        val hasBar = progress != null
        val badge = UiRect(box.x + 10f, box.y + (box.h - badgeSize) / 2f - if (hasBar) 2.5f else 0f, badgeSize, badgeSize)
        iconBadge(draw, overlay, badge, icon, tint, clip, iconSize = 20f, radius = 6f)
        val textX = badge.right + 9f
        val textW = (box.right - textX - 9f).coerceAtLeast(0f)
        draw.text(label, textX, box.y + if (hasBar) 12f else 14f, UiTheme.muted, 10.5f, maxWidth = textW)
        draw.text(value, textX, box.y + if (hasBar) 28f else 31f, valueColor, 15f, maxWidth = textW, strong = true)
        if (subtitle.isNotEmpty()) {
            draw.text(subtitle, textX, box.y + if (hasBar) 43f else 47f, UiTheme.secondary, 10.5f, maxWidth = textW)
        }
        if (progress != null) {
            progressBar(draw, UiRect(box.x + 10f, box.bottom - 7.5f, box.w - 20f, 3f), progress, tint)
        }
    }

    private val unsupportedGlyphs = Regex("""[✪➊➋➌➍➎⚚◆✦✿⬟☘⸕✎❤❈❁☣☠⚔⫽♨✧❂♲⚶⚓★☆]+""")
    private val multiSpace = Regex("""\s{2,}""")

    fun cleanDisplayName(raw: String): String =
        dev.gsm.util.stripFormatting(raw).replace(unsupportedGlyphs, "").replace(multiSpace, " ").trim()

    fun starBadge(draw: UiDraw, x: Float, cy: Float, stars: Int): UiRect? {
        if (stars <= 0) return null
        val master = stars > 5
        val label = if (master) "M${stars - 5}" else stars.toString()
        val color = if (master) 0xFFF26464.toInt() else ProfileColors.MAXED_GOLD
        val textW = SkijaFonts.measureWidth(label, 10f, mono = true, strong = true)
        val w = 15f + textW + 6f
        val h = 15f
        val box = UiRect(x, cy - h / 2f, w, h)
        draw.outlined(box, ColorUtil.withAlpha(color, 0x26), ColorUtil.withAlpha(color, 0x60), h / 2f)
        draw.icon(UiIcon.STAR, box.x + 8f, cy, color, 9f)
        draw.text(label, box.x + 14.5f, cy, color, 10f, mono = true, strong = true)
        return box
    }

    fun tooltipBox(value: String, mouseX: Float, mouseY: Float, screen: UiRect): UiRect? {
        val size = UiTheme.smallSize
        val area = screen.inset(6f)
        if (area.w <= 20f || area.h < 26f) return null
        val width = minOf(SkijaFonts.measureWidth(value, size) + 20f, area.w)
        val below = mouseY + 16f
        val above = mouseY - 26f - 8f
        val y = (if (below + 26f <= area.bottom) below else above).coerceIn(area.y, area.bottom - 26f)
        val x = (mouseX + 12f).coerceIn(area.x, area.right - width)
        return UiRect(x, y, width, 26f)
    }

    fun sectionHeader(draw: UiDraw, x: Float, right: Float, y: Float, title: String, trailing: String = "") {
        draw.text(title, x, y, UiTheme.secondary, 12f, maxWidth = right - x, strong = true)
        if (trailing.isNotEmpty()) {
            draw.textRight(trailing, right, y, UiTheme.muted, 11f)
        }
        draw.divider(x, right, y + 10f, UiTheme.divider)
    }

    fun spinner(draw: UiDraw, cx: Float, cy: Float, radius: Float, angleDegrees: Float) {
        UiAnim.moving = true
        val rect = Rect.makeXYWH(cx - radius, cy - radius, radius * 2, radius * 2)
        Paint().use { paint ->
            paint.isAntiAlias = true
            paint.mode = PaintMode.STROKE
            paint.strokeWidth = 2.6f
            paint.strokeCap = PaintStrokeCap.ROUND
            paint.color = UiTheme.outline
            draw.canvas.drawArc(rect.left, rect.top, rect.right, rect.bottom, 0f, 360f, false, paint)
            paint.color = UiTheme.accent
            draw.canvas.drawArc(rect.left, rect.top, rect.right, rect.bottom, angleDegrees, 105f, false, paint)
        }
    }
}
