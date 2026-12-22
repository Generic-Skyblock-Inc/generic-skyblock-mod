package dev.gsm.features.mining

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.mining.FossilSolverLogic.Solution
import dev.gsm.features.mining.FossilSolverLogic.Tile
import dev.gsm.features.mining.MiningSuiteLogic.Powder
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.util.chestSlots
import dev.gsm.util.drawChestHeader
import dev.gsm.util.formatCoins
import dev.gsm.util.highlightSlot
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import kotlin.math.roundToInt

@GsmFeature
internal object FossilSolver : Feature(
    "fossil_solver", "Fossil Excavator Solver", "highlights likely fossil tiles", Category.MINING,
    setOf(SkyBlockIsland.DWARVEN_MINES, SkyBlockIsland.GLACITE_TUNNELS), defaultEnabled = true,
) {
    private val showChances = toggle("show_chances", "Shade Tiles by Fossil Chance", true)
    private val showPanel = toggle("show_panel", "Info Panel", true)
    private val hideDirtTooltips = toggle("hide_dirt_tooltips", "Hide Dirt Tooltips")
    private val showProfitHud = toggle("show_profit_hud", "Excavator Profit HUD", true)
    private val profitHud = hud("excavator_profit", "Excavator Profit", HudBounds(x = 8f, y = 160f), listOf(
        "Excavations: 8",
        "Loot: 2.1M",
        "Scrap: -480K",
        "Profit: 1.6M",
        "Glacite Powder: 24K",
        "Fossil Dust: 1,250",
    ), toggle = showProfitHud)
    private val profit = FossilSolverLogic.ExcavatorProfit()

    private data class Board(val tiles: List<Tile>, val progress: Double?)

    private var board: Board? = null
    private var solution: Solution? = null

    init {
        action("reset_profit", "Reset Excavator Profit") { profit.reset() }
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::render)
        listen<TooltipEvent>(GsmMod.events) { event ->
            if (!hideDirtTooltips.value) return@listen
            val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return@listen
            if (screen.title.string.trim() != FossilSolverLogic.SCREEN_TITLE) return@listen
            if (FossilSolverLogic.tile(SkyBlockItemUtil.metadata(event.stack).displayName) == Tile.UNKNOWN) event.lines.clear()
        }
        listen<ChatMessageEvent>(GsmMod.events) { event -> if (!event.actionbar) profit.chat(event.plain) }
        GsmMod.events.subscribe<WorldChangeEvent> {
            clear()
            profit.leaveWorld()
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { profit.reset() }
        HudManager.registerLineHud(this, profitHud, "Excavator Profit", preview = ::previewProfitLines, lines = ::profitLines)
    }

    override fun onDisable() {
        clear()
        profit.reset()
    }

    private fun profitLines(): List<HudLine> {
        if (profit.excavations == 0L) return emptyList()
        val dust = profit.loot.counts[FossilSolverLogic.FOSSIL_DUST] ?: 0
        val loot = profit.loot.value { name -> if (name == FossilSolverLogic.FOSSIL_DUST) 0.0 else MiningLoot.unitPrice(name) }
        val scrap = profit.scrapCost(MiningLoot::costPrice)
        return buildList {
            add(HudText.line("Excavations", profit.excavations.toString()))
            add(MiningProfitLines.loot(loot.total, loot.unpriced))
            add(MiningProfitLines.cost("Scrap", scrap))
            add(MiningProfitLines.profit(loot.total - scrap))
            val powder = profit.loot.powder(Powder.GLACITE)
            if (powder > 0) add(MiningProfitLines.glacitePowder(powder))
            if (dust > 0) add(HudText.line("Fossil Dust", formatCoins(dust.toDouble())))
        }
    }

    private fun previewProfitLines(): List<HudLine> = listOf(
        HudText.line("Excavations", "8"),
        MiningProfitLines.loot(2_100_000.0, 0),
        MiningProfitLines.cost("Scrap", 480_000.0),
        MiningProfitLines.profit(1_600_000.0),
        MiningProfitLines.glacitePowder(24_000),
        HudText.line("Fossil Dust", formatCoins(1_250.0)),
    )

    private fun render(event: ContainerRenderEvent) {
        if (event.screen.title.string.trim() != FossilSolverLogic.SCREEN_TITLE) return
        val slots = event.screen.chestSlots()
        if (slots.size < FossilSolverLogic.SIZE) return
        val grid = slots.take(FossilSolverLogic.SIZE).map { SkyBlockItemUtil.metadata(it.item) }
        if (FossilSolverLogic.isStartMenu(grid.map { it.displayName })) return
        val tiles = grid.map { FossilSolverLogic.tile(it.displayName) }
        if (Tile.UNKNOWN !in tiles && Tile.FOSSIL !in tiles) return
        val progress = grid.asSequence().filterIndexed { index, _ -> tiles[index] == Tile.FOSSIL }
            .firstNotNullOfOrNull { FossilSolverLogic.progressPercent(it.lore) }
        val next = Board(tiles, progress)
        val result = if (next == board) solution ?: return else FossilSolverLogic.solve(tiles, progress)
        board = next
        solution = result

        for (index in result.chances.indices) {
            val chance = result.chances[index]
            if (chance <= 0) continue
            if (index in result.best) {
                event.highlightSlot(slots[index], HudText.GREEN, "${(chance * 100).roundToInt()}%", fillAlpha = 0x70)
            } else if (showChances.value) {
                event.highlightSlot(slots[index], CHANCE_COLOR, fillAlpha = (chance * 0xA0).roundToInt().coerceAtLeast(0x10))
            }
        }
        if (showPanel.value) {
            val charges = grid.firstNotNullOfOrNull { FossilSolverLogic.chiselCharges(it.lore) }
            drawChestHeader(event.graphics, event.screen, panelLines(result, charges), PANEL_BORDER)
        }
    }

    private fun panelLines(result: Solution, charges: Int?): List<Component> {
        val minimum = result.minimumClicks
        return buildList {
            when {
                result.patterns == 0 -> add(Component.literal("No fossil fits this board"))
                result.complete -> add(Component.literal("Fossil uncovered"))
                else -> {
                    add(Component.literal("Possible patterns: ${result.patterns}"))
                    val short = charges != null && minimum != null && charges < minimum
                    add(Component.literal("${if (short) "§c" else ""}Clicks left: at least $minimum"))
                }
            }
            result.fossil?.let { add(Component.literal("Fossil: ${it.label}")) }
            charges?.let { add(Component.literal("Chisel charges: $it")) }
        }
    }

    private fun clear() {
        board = null
        solution = null
    }

    private const val CHANCE_COLOR = 0x3F7FFF
    private const val PANEL_BORDER = 0xFF72DDB3.toInt()
}
