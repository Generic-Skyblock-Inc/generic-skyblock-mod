package dev.gsm.features.farming

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ScoreboardUpdateEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.farming.PlotsWidgetLogic.Bounds
import dev.gsm.features.farming.PlotsWidgetLogic.Cell
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.drawFittedSlotBadge
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.gui.screens.inventory.InventoryScreen
import net.minecraft.network.chat.Component
import net.minecraft.util.ARGB

internal enum class GardenPlotsPart(val label: String) {
    PLOT_MAP("Plot Map"),
    PLOT_BORDER("Plot Border"),
}

@GsmFeature
internal object PlotsWidget : Feature(
    "plots", "Garden Plots", "plot map beside your inventory and the border of your plot",
    Category.FARMING, setOf(SkyBlockIsland.GARDEN),
) {
    private val parts = multiSelect(
        "parts", "Show", GardenPlotsPart.entries.map { it.label }, GardenPlotsPart.entries.mapTo(mutableSetOf()) { it.label },
    )
    private val borderColor = color("border_color", "Border Color", 0x55FFFF, { shows(GardenPlotsPart.PLOT_BORDER) })
    private val counts = PlotsWidgetLogic.PestCounts()
    private var tabPlots = emptyList<String>()
    private var currentPlot: GardenParsers.PlotPests? = null

    init {
        listen<ScoreboardUpdateEvent>(GsmMod.events) { observeScoreboard(it.lines) }
        listen<TabListUpdateEvent>(GsmMod.events) { observeTab(it.lines) }
        listen<ContainerRenderEvent>(GsmMod.events) { event -> if (shows(GardenPlotsPart.PLOT_MAP)) render(event) }
        listen<WorldRenderEvent>(GsmMod.events) { event -> if (shows(GardenPlotsPart.PLOT_BORDER)) renderBorder(event) }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen !is InventoryScreen) return@register
            ScreenMouseEvents.allowMouseClick(screen).register { _, click ->
                if (click.button() != InputConstants.MOUSE_BUTTON_LEFT || !active()) return@register true
                val bounds = bounds(screen) ?: return@register true
                val index = PlotsWidgetLogic.cellAt(bounds, click.x(), click.y()) ?: return@register true
                teleport(index)
                false
            }
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
    }

    override fun onEnable() {
        if (!GsmMod.skyBlock.inSkyBlock || GsmMod.skyBlock.island !in islands) return
        observeTab(GsmMod.skyBlock.tabLines)
        observeScoreboard(GsmMod.skyBlock.scoreboardLines)
    }

    override fun onDisable() = clear()

    private fun observeScoreboard(lines: List<String>) {
        currentPlot = GardenParsers.currentPlot(lines)
        counts.observe(currentPlot, infested())
    }

    private fun observeTab(lines: List<String>) {
        val pests = GardenParsers.pests(lines)
        if (pests.alive == 0) tabPlots = emptyList() else pests.plots?.let { tabPlots = it }
        counts.observe(currentPlot, tabPlots)
    }

    internal fun knownPests(plot: String): Int? = counts.known[PlotsWidgetLogic.normalize(plot)]

    private fun active(): Boolean =
        enabled && shows(GardenPlotsPart.PLOT_MAP) && GsmMod.skyBlock.inSkyBlock && GsmMod.skyBlock.island == SkyBlockIsland.GARDEN

    private fun shows(part: GardenPlotsPart): Boolean = part.label in parts.value

    private fun infested(): List<String> = if (Pests.enabled) Pests.infestedPlots else tabPlots

    private fun bounds(screen: AbstractContainerScreen<*>): Bounds? {
        val access = screen as AbstractContainerScreenAccess
        return PlotsWidgetLogic.place(
            access.`gsm$getLeftPos`(), access.`gsm$getTopPos`(), access.`gsm$getImageWidth`(), screen.width, screen.height,
        )
    }

    private fun teleport(index: Int) {
        val plot = PlotsWidgetLogic.plotAt(index) ?: return
        ClientFeedback.sendServerCommand(PlotsWidgetLogic.teleportCommand(plot))
    }

    private fun render(event: ContainerRenderEvent) {
        if (event.screen !is InventoryScreen) return
        val bounds = bounds(event.screen) ?: return
        val now = nowMs()
        val sprays = if (Pests.enabled) Pests.activeSprays(now) else emptyMap()
        val cells = PlotsWidgetLogic.cells(infested(), counts.known, sprays, currentPlot?.name)
        val graphics = event.graphics
        val font = Minecraft.getInstance().font
        RoundedBoxes.outlined(graphics, bounds.x, bounds.y, bounds.x + bounds.width, bounds.y + bounds.height, ColorUtil.withAlpha(PANEL, 0xE6), BORDER)
        graphics.text(font, "Plots", bounds.x + PlotsWidgetLogic.PADDING, bounds.y + PlotsWidgetLogic.PADDING, HudText.WHITE, false)
        val hovered = PlotsWidgetLogic.cellAt(bounds, event.mouseX.toDouble(), event.mouseY.toDouble())
        for (cell in cells) drawCell(graphics, bounds, cell, cell.index == hovered, now)
        hovered?.let { index -> graphics.setComponentTooltipForNextFrame(font, tooltip(cells[index], now), event.mouseX, event.mouseY) }
    }

    private fun renderBorder(event: WorldRenderEvent) {
        val player = Minecraft.getInstance().player ?: return
        val current = GardenPlotsLogic.plotAt(player.x, player.z)?.let(GardenPlotsLogic::area) ?: return
        if (Pests.outlinesInfested(current.plot)) return
        WorldRenderUtil.drawGizmos(event.context) {
            PlotBorder.emit(this, current, PlotBorder.baseY(player), ARGB.opaque(borderColor.value))
        }
    }

    private fun drawCell(graphics: GuiGraphicsExtractor, bounds: Bounds, cell: Cell, hovered: Boolean, now: Long) {
        val x = PlotsWidgetLogic.cellX(bounds, cell.index) + 1
        val y = PlotsWidgetLogic.cellY(bounds, cell.index) + 1
        val size = PlotsWidgetLogic.CELL - 2
        val fill = when {
            cell.infested -> ColorUtil.withAlpha(PEST, if ((now / BLINK_MS) % 2 == 0L) 0xA0 else 0x60)
            cell.spray != null -> ColorUtil.withAlpha(SPRAY, 0x70)
            else -> ColorUtil.withAlpha(EMPTY, 0xC0)
        }
        graphics.fill(x, y, x + size, y + size, fill)
        val outline = when {
            hovered -> HudText.WHITE
            cell.current -> HudText.YELLOW
            cell.spray != null -> ColorUtil.withAlpha(SPRAY, 0xFF)
            else -> ColorUtil.withAlpha(EMPTY_BORDER, 0xFF)
        }
        graphics.outline(x, y, size, size, outline)
        val font = Minecraft.getInstance().font
        val label = cell.label
        graphics.text(font, label, x + (size - font.width(label)) / 2 + 1, y + (size - font.lineHeight) / 2 + 1, HudText.WHITE, true)
        cell.pests?.let { drawFittedSlotBadge(graphics, x, y, it.toString(), HudText.RED, topLeft = false) }
    }

    private fun tooltip(cell: Cell, now: Long): List<Component> = buildList {
        add(Component.literal(if (cell.plot == PlotsWidgetLogic.BARN) cell.plot else "Plot ${cell.plot}").withColor(HudText.GREEN and 0xFFFFFF))
        when {
            cell.pests != null -> add(Component.literal("Pests: ${cell.pests}").withColor(HudText.RED and 0xFFFFFF))
            cell.infested -> add(Component.literal("Has pests").withColor(HudText.RED and 0xFFFFFF))
        }
        cell.spray?.let {
            add(Component.literal("Spray: ${it.bait} ${formatDuration(it.expires - now + 999)}").withColor(HudText.AQUA and 0xFFFFFF))
        }
        add(Component.literal("Click to teleport").withColor(HudText.YELLOW and 0xFFFFFF))
    }

    private fun clear() {
        counts.reset()
        tabPlots = emptyList()
        currentPlot = null
    }

    private const val BLINK_MS = 500L
    private const val PANEL = 0x171C20
    private const val BORDER = 0xFF475761.toInt()
    private const val PEST = 0xD03030
    private const val SPRAY = 0x3FA34D
    private const val EMPTY = 0x2A3238
    private const val EMPTY_BORDER = 0x3A444C
}
