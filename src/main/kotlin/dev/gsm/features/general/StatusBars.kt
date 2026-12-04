package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudRect
import dev.gsm.ui.hud.HudSize
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.roundedFill
import dev.gsm.util.ColorUtil
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.resources.Identifier
import java.util.EnumMap
import kotlin.math.roundToInt

internal data class StatusBarTextPlacement(val x: Int, val scale: Float)

internal fun fitStatusBarText(width: Int, left: Int, right: Int): StatusBarTextPlacement {
    val shadowedWidth = width + 1
    val available = right - left
    if (shadowedWidth <= available) return StatusBarTextPlacement(left + (available - shadowedWidth) / 2, 1f)
    return StatusBarTextPlacement(left, available.toFloat() / shadowedWidth)
}

@GsmFeature
internal object StatusBars : Feature(
    "status_bars", "Status Bars", "styled health, mana, defense, xp, speed and air bars", Category.GENERAL,
) {
    private const val BARS = "Bars"
    private const val WIDTH = 89
    private const val HEIGHT = 9
    private const val ICON_WIDTH = 10
    private const val INNER_RADIUS = RoundedBoxes.CONTROL_RADIUS - 1f
    private const val DIMMED_ALPHA = 0x70
    private const val BORDER = 0xFF101010.toInt()
    private const val TRACK = 0xFF3A3A3A.toInt()
    private const val TEXT = 0xFFFFFFFF.toInt()
    private val size = HudSize(WIDTH.toFloat(), HEIGHT.toFloat())

    private val hideVanilla = toggle("hide_vanilla", "Hide Vanilla Bars", true)
        .describedAs("hearts, hunger, armor, air and xp in skyblock")
    private val shown = StatusBarKind.entries.associateWithTo(EnumMap(StatusBarKind::class.java)) { kind ->
        group(BARS) { toggle("show_${kind.id}", "${kind.label} Bar", true) }
    }
    private val huds = StatusBarKind.entries.associateWithTo(EnumMap(StatusBarKind::class.java)) { kind ->
        group(BARS) { hud(kind.id, "${kind.label} bar", defaultBounds(kind)) }
    }
    private val previews = EnumMap<StatusBarKind, StatusBarReading>(StatusBarKind::class.java).apply {
        put(StatusBarKind.HEALTH, checkNotNull(StatusBarsLogic.health(1650, 1500)))
        put(StatusBarKind.MANA, checkNotNull(StatusBarsLogic.mana(950, 1200, 200)))
        put(StatusBarKind.DEFENSE, checkNotNull(StatusBarsLogic.defense(430)))
        put(StatusBarKind.EXPERIENCE, StatusBarsLogic.experience(85, 0.62f))
        put(StatusBarKind.SPEED, checkNotNull(StatusBarsLogic.speed(0.4f, sprinting = false)))
        put(StatusBarKind.AIR, checkNotNull(StatusBarsLogic.air(180, 300)))
    }

    init {
        for ((kind, setting) in huds) {
            HudManager.registerCustomHud(this, setting, everyFrame = true) { preview ->
                val reading = if (preview) previews.getValue(kind) else liveReading(kind)
                reading?.let { content(kind, it) }
            }
        }
        hideWhenReplaced(VanillaHudElements.HEALTH_BAR, StatusBarKind.HEALTH)
        hideWhenReplaced(VanillaHudElements.ARMOR_BAR, StatusBarKind.DEFENSE)
        hideWhenReplaced(VanillaHudElements.AIR_BAR, StatusBarKind.AIR)
        hideWhenReplaced(VanillaHudElements.EXPERIENCE_LEVEL, StatusBarKind.EXPERIENCE)
        hideWhenReplaced(VanillaHudElements.INFO_BAR, StatusBarKind.EXPERIENCE)
        HudElementRegistry.replaceElement(VanillaHudElements.FOOD_BAR) { vanilla ->
            HudElement { graphics, delta -> if (!hidingVanilla()) vanilla.extractRenderState(graphics, delta) }
        }
    }

    private fun hideWhenReplaced(element: Identifier, kind: StatusBarKind) {
        HudElementRegistry.replaceElement(element) { vanilla ->
            HudElement { graphics, delta ->
                if (!hidingVanilla() || liveReading(kind) == null) vanilla.extractRenderState(graphics, delta)
            }
        }
    }

    private fun hidingVanilla(): Boolean = enabled && hideVanilla.value && GsmMod.skyBlock.inSkyBlock

    private fun liveReading(kind: StatusBarKind): StatusBarReading? {
        val state = GsmMod.skyBlock
        if (!enabled || !state.inSkyBlock || !shown.getValue(kind).value) return null
        val player = Minecraft.getInstance().player ?: return null
        return when (kind) {
            StatusBarKind.HEALTH -> {
                val health = state.health ?: return null
                StatusBarsLogic.health(health, state.maxHealth ?: return null)
            }
            StatusBarKind.MANA -> {
                val mana = state.mana ?: return null
                StatusBarsLogic.mana(mana, state.maxMana ?: return null, state.overflowMana ?: 0)
            }
            StatusBarKind.DEFENSE -> state.defense?.let(StatusBarsLogic::defense)
            StatusBarKind.EXPERIENCE -> StatusBarsLogic.experience(player.experienceLevel, player.experienceProgress)
            StatusBarKind.SPEED -> StatusBarsLogic.speed(player.speed, player.isSprinting)
            StatusBarKind.AIR -> if (player.isUnderWater || player.airSupply < player.maxAirSupply) {
                StatusBarsLogic.air(player.airSupply, player.maxAirSupply)
            } else null
        }
    }

    private fun content(kind: StatusBarKind, reading: StatusBarReading): HudContent =
        HudContent(emptyList(), size) { graphics, rect, scale, dimmed -> draw(graphics, rect, scale, dimmed, kind, reading) }

    private fun draw(
        graphics: GuiGraphicsExtractor, rect: HudRect, scale: Float, dimmed: Boolean, kind: StatusBarKind, reading: StatusBarReading,
    ) {
        val font = Minecraft.getInstance().font
        val style = HudManager.style()
        fun tint(color: Int) = if (dimmed) ColorUtil.withAlpha(color, DIMMED_ALPHA) else color
        val pose = graphics.pose()
        pose.pushMatrix()
        try {
            pose.translate(rect.x, rect.y)
            pose.scale(scale, scale)
            graphics.text(font, style.component(kind.icon), 0, 1, tint(kind.fill), style.shadow)
            graphics.roundedFill(ICON_WIDTH, 0, WIDTH, HEIGHT, tint(BORDER), RoundedBoxes.CONTROL_RADIUS)
            graphics.roundedFill(ICON_WIDTH + 1, 1, WIDTH - 1, HEIGHT - 1, tint(TRACK), INNER_RADIUS)
            drawFill(graphics, reading.fill, kind.fill, ::tint)
            kind.overflow?.let { if (reading.overflowFill > 0f) drawFill(graphics, reading.overflowFill, it, ::tint) }

            val value = style.component(reading.value)
            val overflow = reading.overflow?.takeIf { kind.overflow != null }?.let { style.component(" $it") }
            val valueWidth = font.width(value)
            val textWidth = valueWidth + (overflow?.let(font::width) ?: 0)
            val text = fitStatusBarText(textWidth, ICON_WIDTH + 1, WIDTH - 1)
            pose.translate(text.x.toFloat(), 0f)
            pose.scale(text.scale, 1f)
            graphics.text(font, value, 0, 1, tint(TEXT), true)
            if (overflow != null && kind.overflow != null) {
                graphics.text(font, overflow, valueWidth, 1, tint(kind.overflow), true)
            }
        } finally {
            pose.popMatrix()
        }
    }

    private fun drawFill(graphics: GuiGraphicsExtractor, fraction: Float, color: Int, tint: (Int) -> Int) {
        val inner = WIDTH - ICON_WIDTH - 2
        val width = (inner * fraction).roundToInt()
        if (width <= 0) return
        val left = ICON_WIDTH + 1
        graphics.roundedFill(left, 1, left + width, HEIGHT - 1, tint(color), INNER_RADIUS)
        val lineLeft = left + 1
        val lineRight = left + width - 1
        if (lineRight <= lineLeft) return
        graphics.fill(lineLeft, 1, lineRight, 2, tint(shade(color, 1.35f)))
        graphics.fill(lineLeft, HEIGHT - 2, lineRight, HEIGHT - 1, tint(shade(color, 0.7f)))
    }

    private fun shade(color: Int, factor: Float): Int {
        fun channel(shift: Int) = (((color shr shift) and 0xFF) * factor).roundToInt().coerceIn(0, 255) shl shift
        return (color and 0xFF000000.toInt()) or channel(16) or channel(8) or channel(0)
    }

    private fun defaultBounds(kind: StatusBarKind): HudBounds {
        val column = if (kind.ordinal % 2 == 0) -46f else 46f
        val row = kind.ordinal / 2
        return HudBounds(x = column, y = -25f - row * 11f, anchor = HudAnchor.BOTTOM_CENTER)
    }
}
