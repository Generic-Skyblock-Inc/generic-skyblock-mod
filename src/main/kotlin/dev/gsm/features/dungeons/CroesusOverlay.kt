package dev.gsm.features.dungeons

import dev.gsm.core.data.PriceService
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.features.dungeons.CroesusLogic.ChestValue
import dev.gsm.features.dungeons.CroesusLogic.Run
import dev.gsm.features.dungeons.CroesusLogic.RunIdentity
import dev.gsm.features.dungeons.CroesusLogic.RunProfit
import dev.gsm.features.dungeons.CroesusLogic.RunState
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.util.ColorUtil
import dev.gsm.util.chestSlots
import dev.gsm.util.dimSlot
import dev.gsm.util.drawChestHeader
import dev.gsm.util.drawFittedSlotBadge
import dev.gsm.util.formatCoins
import dev.gsm.util.highlightSlot
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import net.minecraft.ChatFormatting
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.Style
import net.minecraft.network.chat.TextColor
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.ItemStack
import java.util.Optional

internal object CroesusOverlay {
    data class Options(val runStates: Boolean, val chestProfit: Boolean, val summary: Boolean, val countEssence: Boolean)

    private enum class ChestRole { BEST, WORTH_KEY, OPENED, OTHER }
    private data class RunKey(val page: Int, val index: Int)
    private data class RunClick(val screen: AbstractContainerScreen<*>, val key: RunKey, val identity: RunIdentity)
    private data class RunSlot(val slot: Slot, val run: Run, val profit: RunProfit?)
    private data class ChestSlot(val slot: Slot, val value: ChestValue, val role: ChestRole)

    private sealed interface View {
        val header: List<Component>
    }

    private data class RunListView(val runs: List<RunSlot>, val showStates: Boolean, override val header: List<Component>) : View
    private data class RunDetailView(val chests: List<ChestSlot>, override val header: List<Component>) : View

    private val legacyCodes: Map<Int, Char> = "0123456789abcdef".mapNotNull { code ->
        ChatFormatting.getByCode(code)?.let(TextColor::fromLegacyFormat)?.let { it.value to code }
    }.toMap()

    private val seenRuns = mutableMapOf<RunKey, Run>()
    private val runProfits = mutableMapOf<RunKey, RunProfit>()
    private var clickedRun: RunClick? = null
    private var viewedRun: Pair<RunKey, RunIdentity>? = null
    private var currentScreen: AbstractContainerScreen<*>? = null
    private var board = DungeonBoardRevision()
    private var previousPrices: PriceService.Snapshot? = null
    private var previousOptions: Options? = null
    private var view: View? = null

    fun handles(title: String): Boolean = CroesusLogic.croesusPage(title) != null || CroesusLogic.runViewIdentity(title) != null

    fun update(screen: AbstractContainerScreen<*>, prices: PriceService.Snapshot, options: Options) {
        val title = screen.title.string
        val page = CroesusLogic.croesusPage(title)
        val identity = CroesusLogic.runViewIdentity(title)
        if (screen !== currentScreen) {
            currentScreen = screen
            board = DungeonBoardRevision()
            val click = clickedRun
            viewedRun = if (identity != null && click != null && click.identity.sameRun(identity)) click.key to click.identity else null
            if (click?.screen !== screen) clickedRun = null
        }
        val slots = screen.chestSlots()
        if (!board.update(slots) && prices === previousPrices && options == previousOptions) return
        previousPrices = prices
        previousOptions = options
        view = when {
            page != null -> buildRunList(page, slots, options)
            identity != null -> buildRunDetail(slots, prices, options)
            else -> null
        }
    }

    fun recordClick(screen: AbstractContainerScreen<*>) {
        val page = CroesusLogic.croesusPage(screen.title.string) ?: return
        val hovered = (screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`()
        val index = screen.chestSlots().indexOfFirst { it === hovered }
        val run = hovered?.takeIf { it.isActive }?.let { readRun(it.item) }
        clickedRun = if (index >= 0 && run != null) RunClick(screen, RunKey(page, index), run.identity) else null
    }

    fun renderBeforeSlots(event: ContainerRenderEvent.BeforeSlots) {
        if (event.screen !== currentScreen) return
        when (val current = view) {
            is RunListView -> if (current.showStates) for (entry in current.runs) {
                val color = when (entry.run.state) {
                    RunState.UNOPENED -> UNOPENED_COLOR
                    RunState.OPENED -> OPENED_COLOR
                    RunState.CLAIMED -> continue
                }
                event.highlightSlot(entry.slot, color, fillAlpha = 0x48, borderAlpha = 0xA0)
            }
            is RunDetailView -> for (chest in current.chests) {
                val color = when (chest.role) {
                    ChestRole.BEST -> PROFIT_COLOR
                    ChestRole.WORTH_KEY -> INFO_COLOR
                    else -> continue
                }
                event.highlightSlot(chest.slot, color, fillAlpha = 0x58, borderAlpha = 0xC8)
            }
            null -> Unit
        }
    }

    fun render(event: ContainerRenderEvent) {
        if (event.screen !== currentScreen) return
        val current = view ?: return
        when (current) {
            is RunListView -> for (entry in current.runs) {
                if (entry.run.state == RunState.CLAIMED) {
                    if (current.showStates) event.dimSlot(entry.slot)
                    continue
                }
                val x = slotScreenX(event.screen, entry.slot)
                val y = slotScreenY(event.screen, entry.slot)
                if (current.showStates && entry.run.kismetAvailable) drawFittedSlotBadge(event.graphics, x, y, "k", INFO_COLOR, BADGE_SCALE)
                val best = entry.profit?.best
                if (best != null) drawFittedSlotBadge(event.graphics, x, y, formatCoins(best.net), PROFIT_COLOR, BADGE_SCALE, topLeft = false)
            }
            is RunDetailView -> for (chest in current.chests) {
                if (chest.role == ChestRole.OPENED) {
                    event.dimSlot(chest.slot)
                    continue
                }
                val net = chest.value.profit.net
                val x = slotScreenX(event.screen, chest.slot)
                val y = slotScreenY(event.screen, chest.slot)
                drawFittedSlotBadge(event.graphics, x, y, signed(net), netColor(net), BADGE_SCALE, topLeft = false)
            }
        }
        if (current.header.isNotEmpty()) drawChestHeader(event.graphics, event.screen, current.header, HEADER_BORDER, HEADER_ALPHA, rightAligned = true)
    }

    fun close() {
        currentScreen = null
        board = DungeonBoardRevision()
        previousPrices = null
        previousOptions = null
        view = null
    }

    fun reset() {
        close()
        seenRuns.clear()
        runProfits.clear()
        clickedRun = null
        viewedRun = null
    }

    private fun buildRunList(page: Int, slots: List<Slot>, options: Options): View? {
        seenRuns.keys.removeAll { it.page == page }
        val runs = slots.mapIndexedNotNull { index, slot ->
            val run = readRun(slot.item) ?: return@mapIndexedNotNull null
            val key = RunKey(page, index)
            seenRuns[key] = run
            RunSlot(slot, run, CroesusLogic.profitFor(run, runProfits[key]).takeIf { options.chestProfit })
        }
        if (runs.isEmpty()) return null
        val header = if (options.summary) summaryHeader() else emptyList()
        return RunListView(runs, options.runStates, header)
    }

    private fun summaryHeader(): List<Component> {
        val summary = CroesusLogic.summarize(seenRuns, runProfits)
        val estimate = if (summary.estimated) " est" else ""
        val unviewed = if (summary.unviewed > 0) ", ${summary.unviewed} unseen" else ""
        return listOf(Component.literal("unclaimed ${formatCoins(summary.unclaimed)}$estimate$unviewed").withColor(ColorUtil.rgb(PROFIT_COLOR)))
    }

    private fun buildRunDetail(slots: List<Slot>, prices: PriceService.Snapshot, options: Options): View? {
        if (!options.chestProfit && !options.summary) return null
        val previews = slots.mapNotNull { slot ->
            if (slot.item.isEmpty) return@mapNotNull null
            CroesusLogic.parseChest(slot.item.hoverName.string, legacyLore(slot.item))?.let { slot to it }
        }
        if (previews.isEmpty()) return null
        val price = ChestProfitCalculator.pricing(options.countEssence, prices::unitPrice)
        val value = CroesusLogic.evaluate(previews.map { it.second }, price) { costPrice(prices, it) }
        viewedRun?.let { (key, identity) ->
            runProfits[key] = RunProfit(identity, value.anyOpened, value.best?.profit)
        }
        if (!options.chestProfit) return null
        val chests = previews.zip(value.chests) { (slot, _), chest ->
            val role = when {
                chest.preview.opened -> ChestRole.OPENED
                chest === value.best -> ChestRole.BEST
                chest === value.worthKey -> ChestRole.WORTH_KEY
                else -> ChestRole.OTHER
            }
            ChestSlot(slot, chest, role)
        }
        return RunDetailView(chests, detailHeader(value))
    }

    private fun detailHeader(value: CroesusLogic.RunValue): List<Component> {
        val best = value.best ?: return listOf(Component.literal("no profitable chest").withColor(ColorUtil.rgb(LOSS_COLOR)))
        return listOfNotNull(
            chestLine("best", best, PROFIT_COLOR),
            value.worthKey?.let { chestLine("with key", it, INFO_COLOR) },
        )
    }

    private fun chestLine(label: String, chest: ChestValue, color: Int): Component {
        val estimate = if (chest.profit.estimated) " est" else ""
        val text = "$label ${chest.preview.type.lowercase()} ${signed(chest.profit.net)}$estimate"
        return Component.literal(text).withColor(ColorUtil.rgb(color))
    }

    private fun readRun(stack: ItemStack): Run? {
        if (stack.isEmpty) return null
        return CroesusLogic.parseRun(stack.hoverName.string, legacyLore(stack))
    }

    fun costPrice(prices: PriceService.Snapshot, id: String): Double? =
        prices.bazaar[id]?.buyPrice?.takeIf { it > 0.0 && it.isFinite() } ?: prices.unitPrice(id)

    fun legacyLore(stack: ItemStack): List<String> =
        stack.get(DataComponents.LORE)?.lines()?.map(::legacyText).orEmpty()

    fun legacyText(component: Component): String = buildString {
        component.visit<Unit>({ style, text ->
            appendStyle(style)
            append(text)
            Optional.empty()
        }, Style.EMPTY)
    }

    private fun StringBuilder.appendStyle(style: Style) {
        append('§').append(style.color?.value?.let(legacyCodes::get) ?: 'r')
        if (style.isStrikethrough) append("§m")
        if (style.isBold) append("§l")
    }

    private fun signed(net: Double): String = (if (net > 0) "+" else "") + formatCoins(net)

    private fun netColor(net: Double): Int = if (net >= 0) PROFIT_COLOR else LOSS_COLOR

    private const val BADGE_SCALE = 0.6f
    private const val UNOPENED_COLOR = 0xFF55FF55.toInt()
    private const val OPENED_COLOR = 0xFFFFD36C.toInt()
    const val INFO_COLOR = 0xFF6CE0FF.toInt()
    const val PROFIT_COLOR = 0xFF94D3A4.toInt()
    const val LOSS_COLOR = 0xFFF6A59A.toInt()
    private const val HEADER_BORDER = 0xDF171C20.toInt()
    private const val HEADER_ALPHA = 0xDF
}
