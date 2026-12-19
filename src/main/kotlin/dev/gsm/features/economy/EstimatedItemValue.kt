package dev.gsm.features.economy

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.NeuRepo
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.economy.EstimatedItemValueLogic.Line
import dev.gsm.features.inventory.StorageOverlay
import dev.gsm.features.inventory.itemlist.ItemList
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudRect
import dev.gsm.ui.hud.HudSize
import dev.gsm.util.ContainerOverlays
import dev.gsm.util.ContainerPanelBounds
import dev.gsm.util.PanelSide
import dev.gsm.util.SIDE_PANEL_ALPHA
import dev.gsm.util.SIDE_PANEL_BORDER
import dev.gsm.util.containerBounds
import dev.gsm.util.drawHeaderPanel
import dev.gsm.util.drawOverlayPanel
import dev.gsm.util.headerPanelSize
import dev.gsm.util.occupiedOverlayBounds
import dev.gsm.util.panelBounds
import dev.gsm.util.placeFittedSidePanel
import dev.gsm.util.reserveOverlayBounds
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack

@GsmFeature
internal object EstimatedItemValue : Feature(
    "estimated_item_value", "Estimated Item Value", "value of the hovered item and its upgrades, hold shift to expand", Category.ECONOMY,
) {
    private val position = hud("position", "Position", HudBounds(x = 8f, y = 60f))
    private val totalText = text("total_text", "Estimated Value Text", DEFAULT_TOTAL_TEXT).describedAs(PRICE_TEXT_HELP)
    private var latest: Latest? = null

    private class Latest(
        val item: SkyBlockItemUtil.Metadata, val priceVersion: Long, val totalText: String,
        val compact: List<Component>, val expanded: List<Component>,
    )

    init {
        listen<ContainerRenderEvent>(GsmMod.events, priority = -160) { event ->
            draw(event.screen, event.graphics, event.mouseX, event.mouseY)
        }
        HudManager.registerCustomHud(this, position) { preview ->
            if (!preview) return@registerCustomHud null
            val lines = previewLines()
            HudContent(emptyList(), headerPanelSize(lines)) { graphics, rect, scale, _ ->
                drawHeaderPanel(graphics, rect, scale, lines, SIDE_PANEL_BORDER, SIDE_PANEL_ALPHA)
            }
        }
    }

    override fun onDisable() {
        latest = null
    }

    fun drawOver(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        if (!enabled || !GsmMod.skyBlock.inSkyBlock) return
        graphics.nextStratum()
        draw(screen, graphics, mouseX, mouseY)
    }

    private fun draw(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val value = ItemList.hoveredStack(screen, mouseX, mouseY)?.let(::value) ?: return
        val expanded = Minecraft.getInstance().hasShiftDown()
        val lines = if (expanded) value.expanded else value.compact
        if (lines.isEmpty()) return
        val size = headerPanelSize(lines)
        val viewport = HudSize(screen.width.toFloat(), screen.height.toFloat())
        if (position.bounds != position.defaultValue) {
            val scale = minOf(position.bounds.scale, viewport.width / size.width, viewport.height / size.height)
            val rect = ChestValueLogic.movedRect(position.bounds.copy(scale = scale), position.defaultValue, size, viewport) ?: return
            drawHeaderPanel(graphics, rect, scale, lines, SIDE_PANEL_BORDER, SIDE_PANEL_ALPHA)
            return
        }
        val covered = StorageOverlay.hidesBackground(screen)
        val container = containerBounds(screen)
        if (!covered && !expanded) {
            val free = placeFittedSidePanel(
                container, screen.width, screen.height, size.width.toInt(), size.height.toInt(), occupiedOverlayBounds(screen), PanelSide.LEFT,
            )
            if (free != null) {
                reserveOverlayBounds(screen, free)
                drawOverlayPanel(graphics, free.x, free.y, free.width, lines, SIDE_PANEL_BORDER, SIDE_PANEL_ALPHA)
                return
            }
        }
        val rect = if (covered) EstimatedItemValueLogic.atEdge(size, viewport, mouseX)
        else EstimatedItemValueLogic.beside(size, viewport, container) ?: return
        reserveOverlayBounds(screen, rect.panelBounds())
        drawHeaderPanel(graphics, rect, rect.width / size.width, lines, SIDE_PANEL_BORDER, SIDE_PANEL_ALPHA)
    }

    private fun value(stack: ItemStack): Latest {
        val item = SkyBlockItemUtil.metadata(stack)
        val priceVersion = GsmMod.prices.snapshotVersion
        val template = totalText.value
        latest?.takeIf { it.item === item && it.priceVersion == priceVersion && it.totalText == template }?.let { return it }
        val repo = NeuRepo.index
        val estimate = ItemValueTooltip.estimate(stack, item)
        fun lines(expanded: Boolean) = estimate?.let { value ->
            components(EstimatedItemValueLogic.lines(value, expanded) { ItemValueNames.name(repo, it) }, template)
        }.orEmpty()
        return Latest(item, priceVersion, template, lines(expanded = false), lines(expanded = true)).also { latest = it }
    }

    private fun components(lines: List<Line>, template: String): List<Component> = lines.mapIndexed { index, line ->
        if (index == 0) formattedLine(EstimatedItemValueLogic.totalText(template, line.value.orEmpty())) else component(line)
    }

    private fun component(line: Line): Component {
        val value = if (line.value == NO_PRICE) ChatFormatting.DARK_GRAY else ChatFormatting.GOLD
        return Component.literal("${line.label}: ").withStyle(line.kind?.color ?: ChatFormatting.GRAY)
            .append(Component.literal(line.value.orEmpty()).withStyle(value))
    }

    private val ValueKind.color: ChatFormatting
        get() = when (this) {
            ValueKind.BASE -> ChatFormatting.WHITE
            ValueKind.UPGRADE -> ChatFormatting.GREEN
            ValueKind.STARS -> ChatFormatting.RED
            ValueKind.ABILITY -> ChatFormatting.AQUA
            ValueKind.GEMSTONE -> ChatFormatting.LIGHT_PURPLE
            ValueKind.ENCHANT -> ChatFormatting.BLUE
            ValueKind.COSMETIC -> ChatFormatting.YELLOW
        }

    private fun previewLines(): List<Component> = components(listOf(
        Line("Estimated value", "1.1B"), Line(" Base", "812M", ValueKind.BASE), Line(" Recombobulator", "9M", ValueKind.UPGRADE),
        Line(" Stars 5/5", "10.1M", ValueKind.STARS), Line(" Ability scrolls", "270M", ValueKind.ABILITY),
    ), totalText.value)
}

private const val DEFAULT_TOTAL_TEXT = "&7Estimated value: &6{price}"

internal object EstimatedItemValueLogic {
    private const val GAP = 2f
    private const val ROUNDING = 1f

    data class Line(val label: String, val value: String?, val kind: ValueKind? = null)

    fun lines(estimate: ItemValueEstimate, expanded: Boolean, name: (String) -> String): List<Line> {
        val kinds = estimate.components.associate { " ${it.label}" to it.kind } + (" base" to ValueKind.BASE)
        return estimateText(estimate, breakdown = true, name, maxDetails = if (expanded) Int.MAX_VALUE else 0)
            .map { (label, value) -> Line(capitalized(label), value, kinds[label]) }
    }

    fun totalText(template: String, total: String): String =
        fillPrice(template, DEFAULT_TOTAL_TEXT, if (total == NO_PRICE) "&8$total" else total)

    private fun capitalized(label: String): String {
        val text = label.trimStart()
        return label.take(label.length - text.length) + text.replaceFirstChar(Char::uppercaseChar)
    }

    fun beside(size: HudSize, viewport: HudSize, container: ContainerPanelBounds): HudRect? {
        val leftSpace = container.x - GAP
        val rightStart = container.x + container.width + GAP
        val rightSpace = viewport.width - rightStart
        val heightScale = minOf(1f, viewport.height / size.height)
        val left = leftSpace + ROUNDING >= minOf(rightSpace, size.width * heightScale)
        val space = if (left) leftSpace else rightSpace
        if (space <= 0f) return null
        val scale = minOf(heightScale, space / size.width)
        val width = size.width * scale
        val height = size.height * scale
        val y = container.y.toFloat().coerceIn(0f, viewport.height - height)
        return HudRect(if (left) leftSpace - width else rightStart, y, width, height)
    }

    fun atEdge(size: HudSize, viewport: HudSize, mouseX: Int): HudRect {
        val margin = ContainerOverlays.MARGIN.toFloat()
        val scale = minOf(1f, (viewport.width - 2 * margin) / size.width, (viewport.height - 2 * margin) / size.height)
        val width = size.width * scale
        val x = if (mouseX < margin + width) viewport.width - width - margin else margin
        return HudRect(x, margin, width, size.height * scale)
    }
}
