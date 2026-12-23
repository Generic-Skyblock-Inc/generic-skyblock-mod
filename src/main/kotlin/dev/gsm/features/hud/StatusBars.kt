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
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.util.ARGB
import java.util.EnumMap
import kotlin.math.roundToInt

internal data class StatusBarTextPlacement(val x: Int, val scale: Float)

internal fun fitStatusBarText(width: Int, left: Int, right: Int): StatusBarTextPlacement {
    val shadowedWidth = width + 1
    val available = right - left
    if (shadowedWidth <= available) return StatusBarTextPlacement(right - shadowedWidth, 1f)
    return StatusBarTextPlacement(left, available.toFloat() / shadowedWidth)
}

@GsmFeature
internal object StatusBars : Feature(
    "status_bars", "Status Bars", "styled health, mana, defense, xp, speed and air bars and action bar stats", Category.HUD,
) {
    const val STATS_TEXT = "Stats Text"
    const val EFFECTIVE_HEALTH = "Effective Health"
    const val ACTION_BAR_STATS = "Action Bar Stats"
    private const val DEFAULT_WIDTH = 90.0
    private const val HEIGHT = 11
    private const val GAP = 2
    private const val HOTBAR_HEIGHT = 22
    private const val COLUMN = 46f
    private const val ICON_LEFT = 3
    private const val ICON_SIZE = 9
    private const val TEXT_TOP = 2
    private const val TEXT_MARGIN = 3
    private const val RADIUS = RoundedBoxes.PANEL_RADIUS
    private const val INNER_RADIUS = RADIUS - 1f
    private const val DIMMED_ALPHA = 0x70
    private const val TRACK = 0xB4101214.toInt()
    private const val TEXT = 0xFFFFFFFF.toInt()
    private const val ICON_SHADOW = 0x80000000.toInt()

    private val bars = multiSelect(
        "bars", "Bars", StatusBarKind.entries.map(StatusBarKind::label) + STATS_TEXT + EFFECTIVE_HEALTH,
        (StatusBarKind.entries - StatusBarKind.VITALITY).mapTo(linkedSetOf(), StatusBarKind::label),
    ).describedAs("stats text is the picked stats in one line")
    private val textStats = multiSelect(
        "stats_text", STATS_TEXT, TextStat.entries.map(TextStat::label), TextStat.entries.mapTo(linkedSetOf(), TextStat::label),
        visibleWhen = { STATS_TEXT in bars.value },
    ).describedAs("which stats the line shows")
    private val hidden = multiSelect(
        "hide", "Hide", VanillaBar.entries.map(VanillaBar::label) + ACTION_BAR_STATS,
        VanillaBar.entries.mapTo(linkedSetOf(), VanillaBar::label),
    ).describedAs("hearts, air and experience only hide while their bar is shown")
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
    private val icons = StatusBarKind.entries.filter { it.symbol == null }.associateWithTo(EnumMap(StatusBarKind::class.java)) { kind ->
        Identifier.fromNamespaceAndPath("gsm", "hud/status_bars/${kind.id}")
    }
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
            val spans = ActionbarHudLogic.spans(stats) { it.label in textStats.value }
            if (spans.isEmpty()) null else HudText.row(spans)
        }
        HudManager.registerCustomHud(this, effectiveHealth, renderer = ::effectiveHealthText)
        hideVanilla(VanillaHudElements.HEALTH_BAR, VanillaBar.HEARTS, StatusBarKind.HEALTH)
        hideVanilla(VanillaHudElements.FOOD_BAR, VanillaBar.HUNGER, replacement = null)
        hideVanilla(VanillaHudElements.ARMOR_BAR, VanillaBar.ARMOR, replacement = null)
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
        val column = width.value.roundToInt()
        val width = if (kind == StatusBarKind.EXPERIENCE) column * 2 + GAP else column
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
            graphics.roundedFill(0, 0, width, HEIGHT, tint(TRACK), RADIUS)
            val overflowStart = minOf(reading.fill, 1f - reading.overflowFill)
            if (overflowFill != null && reading.overflowFill > 0f) {
                drawFill(graphics, width, overflowStart + reading.overflowFill, tint(overflowFill))
                drawFill(graphics, width, overflowStart, tint(fill))
            } else {
                drawFill(graphics, width, reading.fill, tint(fill))
            }
            kind.symbol?.let(style::component)?.let { symbol ->
                graphics.text(font, symbol, ICON_LEFT + (ICON_SIZE - font.width(symbol)) / 2, TEXT_TOP, tint(TEXT), true)
            }
            icons[kind]?.let { icon ->
                if (!dimmed) graphics.blitSprite(RenderPipelines.GUI_TEXTURED, icon, ICON_LEFT + 1, 2, ICON_SIZE, ICON_SIZE, ICON_SHADOW)
                graphics.blitSprite(RenderPipelines.GUI_TEXTURED, icon, ICON_LEFT, 1, ICON_SIZE, ICON_SIZE, tint(TEXT))
            }
            if (!numbers.value) return

            val left = ICON_LEFT + ICON_SIZE + 1
            val right = width - TEXT_MARGIN
            val bonus = reading.overflow?.let { " $it" }.orEmpty()
            val choices = listOf(reading.value + bonus, reading.shortValue + bonus, reading.shortValue).map(style::component)
            val value = choices.firstOrNull { font.width(it) < right - left } ?: choices.last()
            val text = fitStatusBarText(font.width(value), left, right)
            pose.translate(text.x.toFloat(), HEIGHT * (1f - text.scale) / 2f)
            pose.scale(text.scale, text.scale)
            graphics.text(font, value, 0, TEXT_TOP, tint(TEXT), true)
        } finally {
            pose.popMatrix()
        }
    }

    private fun drawFill(graphics: GuiGraphicsExtractor, width: Int, fraction: Float, color: Int) {
        val filled = ((width - 2) * fraction).roundToInt()
        if (filled <= 0) return
        graphics.roundedFill(1, 1, 1 + filled, HEIGHT - 1, color, INNER_RADIUS)
    }

    private fun defaultBounds(kind: StatusBarKind): HudBounds {
        val (column, row) = when (kind) {
            StatusBarKind.EXPERIENCE -> 0f to 0
            StatusBarKind.HEALTH -> -COLUMN to 1
            StatusBarKind.MANA -> COLUMN to 1
            StatusBarKind.DEFENSE -> -COLUMN to 2
            StatusBarKind.SPEED -> COLUMN to 2
            StatusBarKind.AIR -> -COLUMN to 4
            StatusBarKind.VITALITY -> COLUMN to 4
        }
        return HudBounds(x = column, y = -(HOTBAR_HEIGHT + GAP + row * (HEIGHT + GAP)).toFloat(), anchor = HudAnchor.BOTTOM_CENTER)
    }
}
