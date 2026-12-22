package dev.gsm.features.hud

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.ActionbarParser
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudRect
import dev.gsm.ui.hud.HudSize
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.roundedFill
import dev.gsm.util.ColorUtil
import dev.gsm.util.formatInteger
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.util.ARGB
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
    "status_bars", "Status Bars", "styled health, mana, defense, xp, speed and air bars and action bar stats", Category.HUD,
) {
    const val STATS_TEXT = "Stats Text"
    const val EFFECTIVE_HEALTH = "Effective Health"
    const val ACTION_BAR_STATS = "Action Bar Stats"
    private const val DEFAULT_WIDTH = 89.0
    private const val HEIGHT = 9
    private const val ICON_WIDTH = 10
    private const val INNER_RADIUS = RoundedBoxes.CONTROL_RADIUS - 1f
    private const val DIMMED_ALPHA = 0x70
    private const val BORDER = 0xFF101010.toInt()
    private const val TRACK = 0xFF3A3A3A.toInt()
    private const val TEXT = 0xFFFFFFFF.toInt()

    private val bars = multiSelect(
        "bars", "Bars", StatusBarKind.entries.map(StatusBarKind::label) + STATS_TEXT + EFFECTIVE_HEALTH,
        (StatusBarKind.entries - StatusBarKind.VITALITY).mapTo(linkedSetOf(), StatusBarKind::label),
    ).describedAs("stats text is health, defense, mana and vitality in one line")
    private val hidden = multiSelect(
        "hide", "Hide", VanillaBar.entries.map(VanillaBar::label) + ACTION_BAR_STATS,
        VanillaBar.entries.mapTo(linkedSetOf(), VanillaBar::label),
    ).describedAs("hearts, armor, air and experience only hide while their bar is shown")
    private val width = slider("width", "Bar Width", DEFAULT_WIDTH, 40.0..160.0)
    private val numbers = toggle("numbers", "Numbers on Bars", true)
    private val colors = group("Colors") {
        listOf(StatusBarKind.HEALTH, StatusBarKind.MANA, StatusBarKind.DEFENSE, StatusBarKind.VITALITY)
            .associateWithTo(EnumMap(StatusBarKind::class.java)) { kind ->
                color("${kind.id}_color", kind.label, kind.fill, visibleWhen = { colored(kind) }, alpha = false)
            }
    }
    private val overflowManaColor = group("Colors") {
        color(
            "overflow_mana_color", "Overflow Mana", checkNotNull(StatusBarKind.MANA.overflow),
            visibleWhen = { colored(StatusBarKind.MANA) }, alpha = false,
        )
    }
    private val huds = StatusBarKind.entries.associateWithTo(EnumMap(StatusBarKind::class.java)) { kind ->
        hud(kind.id, "${kind.label} Bar", defaultBounds(kind), option = bars to kind.label)
    }
    private val statsText = hud(
        "stats", "Stats Text", HudBounds(x = 0f, y = -68f, anchor = HudAnchor.BOTTOM_CENTER), option = bars to STATS_TEXT,
    )
    private val effectiveHealth = hud(
        "effective_health", EFFECTIVE_HEALTH, HudBounds(x = 0f, y = -83f, anchor = HudAnchor.BOTTOM_CENTER),
        option = bars to EFFECTIVE_HEALTH,
    )
    private val previews = EnumMap<StatusBarKind, StatusBarReading>(StatusBarKind::class.java).apply {
        put(StatusBarKind.HEALTH, checkNotNull(StatusBarsLogic.health(1650, 1500)))
        put(StatusBarKind.MANA, checkNotNull(StatusBarsLogic.mana(950, 1200, 200)))
        put(StatusBarKind.DEFENSE, checkNotNull(StatusBarsLogic.defense(430)))
        put(StatusBarKind.EXPERIENCE, StatusBarsLogic.experience(85, 0.62f))
        put(StatusBarKind.SPEED, checkNotNull(StatusBarsLogic.speed(0.4f, sprinting = false)))
        put(StatusBarKind.AIR, checkNotNull(StatusBarsLogic.air(180, 300)))
        put(StatusBarKind.VITALITY, checkNotNull(StatusBarsLogic.vitality(90, 132)))
    }

    init {
        for ((kind, setting) in huds) {
            HudManager.registerCustomHud(this, setting, everyFrame = true) { preview ->
                val reading = if (preview) previews.getValue(kind) else liveReading(kind)
                reading?.let { content(kind, it) }
            }
        }
        HudManager.registerCustomHud(this, statsText) { preview ->
            val state = GsmMod.skyBlock
            if (!preview && !state.inSkyBlock) return@registerCustomHud null
            val stats = if (preview) ActionbarHudLogic.PREVIEW else ActionbarParser.Stats(
                health = state.health, maxHealth = state.maxHealth, defense = state.defense,
                mana = state.mana, maxMana = state.maxMana, overflowMana = state.overflowMana,
                vitality = state.vitality, maxVitality = state.maxVitality,
            )
            val spans = ActionbarHudLogic.spans(stats)
            if (spans.isEmpty()) null else HudText.row(spans)
        }
        HudManager.registerCustomHud(this, effectiveHealth, renderer = ::effectiveHealthText)
        hideVanilla(VanillaHudElements.HEALTH_BAR, VanillaBar.HEARTS, StatusBarKind.HEALTH)
        hideVanilla(VanillaHudElements.FOOD_BAR, VanillaBar.HUNGER, replacement = null)
        hideVanilla(VanillaHudElements.ARMOR_BAR, VanillaBar.ARMOR, StatusBarKind.DEFENSE)
        hideVanilla(VanillaHudElements.AIR_BAR, VanillaBar.AIR, StatusBarKind.AIR)
        hideVanilla(VanillaHudElements.EXPERIENCE_LEVEL, VanillaBar.EXPERIENCE, StatusBarKind.EXPERIENCE)
        hideVanilla(VanillaHudElements.INFO_BAR, VanillaBar.EXPERIENCE, StatusBarKind.EXPERIENCE)
    }

    private fun hideVanilla(element: Identifier, bar: VanillaBar, replacement: StatusBarKind?) {
        HudElementRegistry.replaceElement(element) { vanilla ->
            HudElement { graphics, delta ->
                val hides = enabled && bar.label in hidden.value && GsmMod.skyBlock.inSkyBlock &&
                    (replacement == null || liveReading(replacement) != null)
                if (!hides) vanilla.extractRenderState(graphics, delta)
            }
        }
    }

    private fun effectiveHealthText(preview: Boolean): HudContent? {
        val state = GsmMod.skyBlock
        if (!preview && !state.inSkyBlock) return null
        val health = if (preview) ActionbarHudLogic.PREVIEW.health else state.health
        val defense = if (preview) ActionbarHudLogic.PREVIEW.defense else state.defense
        val effective = StatusBarsLogic.effectiveHealth(health ?: return null, defense ?: return null) ?: return null
        return HudText.value("EHP", formatInteger(effective), fillColor(StatusBarKind.HEALTH))
    }

    @JvmStatic
    fun withoutStats(message: Component): Component {
        val replaced = ACTION_BAR_STATS in hidden.value || STATS_TEXT in bars.value
        if (!enabled || !replaced || !GsmMod.skyBlock.inSkyBlock) return message
        return message.withoutSegments(ActionbarParser::isStatSegment)
    }

    private fun colored(kind: StatusBarKind): Boolean =
        kind.label in bars.value || kind == StatusBarKind.HEALTH && EFFECTIVE_HEALTH in bars.value

    internal fun fillColor(kind: StatusBarKind): Int = ARGB.opaque(colors[kind]?.value ?: kind.fill)

    internal fun overflowColor(kind: StatusBarKind): Int? =
        if (kind == StatusBarKind.MANA) ARGB.opaque(overflowManaColor.value) else kind.overflow

    private fun liveReading(kind: StatusBarKind): StatusBarReading? {
        val state = GsmMod.skyBlock
        if (!enabled || !state.inSkyBlock || kind.label !in bars.value) return null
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
            StatusBarKind.VITALITY -> {
                val vitality = state.vitality ?: return null
                StatusBarsLogic.vitality(vitality, state.maxVitality ?: return null)
            }
        }
    }

    private fun content(kind: StatusBarKind, reading: StatusBarReading): HudContent {
        val width = width.value.roundToInt()
        return HudContent(emptyList(), HudSize(width.toFloat(), HEIGHT.toFloat())) { graphics, rect, scale, dimmed ->
            draw(graphics, rect, scale, dimmed, width, kind, reading)
        }
    }

    private fun draw(
        graphics: GuiGraphicsExtractor, rect: HudRect, scale: Float, dimmed: Boolean, width: Int, kind: StatusBarKind,
        reading: StatusBarReading,
    ) {
        val font = Minecraft.getInstance().font
        val style = HudManager.style()
        val fill = fillColor(kind)
        val overflowFill = overflowColor(kind)
        fun tint(color: Int) = if (dimmed) ColorUtil.withAlpha(color, DIMMED_ALPHA) else color
        val pose = graphics.pose()
        pose.pushMatrix()
        try {
            pose.translate(rect.x, rect.y)
            pose.scale(scale, scale)
            graphics.text(font, style.component(kind.icon), 0, 1, tint(fill), style.shadow)
            graphics.roundedFill(ICON_WIDTH, 0, width, HEIGHT, tint(BORDER), RoundedBoxes.CONTROL_RADIUS)
            graphics.roundedFill(ICON_WIDTH + 1, 1, width - 1, HEIGHT - 1, tint(TRACK), INNER_RADIUS)
            drawFill(graphics, width, reading.fill, fill, ::tint)
            overflowFill?.let { if (reading.overflowFill > 0f) drawFill(graphics, width, reading.overflowFill, it, ::tint) }
            if (!numbers.value) return

            val value = style.component(reading.value)
            val overflow = reading.overflow?.takeIf { overflowFill != null }?.let { style.component(" $it") }
            val valueWidth = font.width(value)
            val textWidth = valueWidth + (overflow?.let(font::width) ?: 0)
            val text = fitStatusBarText(textWidth, ICON_WIDTH + 1, width - 1)
            pose.translate(text.x.toFloat(), 0f)
            pose.scale(text.scale, 1f)
            graphics.text(font, value, 0, 1, tint(TEXT), true)
            if (overflow != null && overflowFill != null) {
                graphics.text(font, overflow, valueWidth, 1, tint(overflowFill), true)
            }
        } finally {
            pose.popMatrix()
        }
    }

    private fun drawFill(graphics: GuiGraphicsExtractor, width: Int, fraction: Float, color: Int, tint: (Int) -> Int) {
        val filled = ((width - ICON_WIDTH - 2) * fraction).roundToInt()
        if (filled <= 0) return
        val left = ICON_WIDTH + 1
        graphics.roundedFill(left, 1, left + filled, HEIGHT - 1, tint(color), INNER_RADIUS)
        val lineLeft = left + 1
        val lineRight = left + filled - 1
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
