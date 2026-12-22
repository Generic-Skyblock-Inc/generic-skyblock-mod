package dev.gsm.features.settings

import dev.gsm.GsmMod
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.NeuRepo
import dev.gsm.features.render.IslandModes
import dev.gsm.ui.screen.ThemedButton
import dev.gsm.ui.screen.ThemedListScreen
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.UiTheme
import dev.gsm.ui.skija.roundedFill
import dev.gsm.util.InputUtil
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.world.item.ItemStack

@GsmFeature
internal object MiningBlockInfo : Feature(
    "mining_block_info", "Mining Block Info", "breaking power and strength of mineable blocks", Category.SETTINGS,
    defaultEnabled = true, toggleable = false,
) {
    private val openKey = keybind("open_key", "Open Key")

    init {
        action("open", "Open Block List") { open() }
        listen<KeyPressEvent>(GsmMod.events) { event ->
            if (event.consumed || Minecraft.getInstance().gui.screen() != null) return@listen
            if (!InputUtil.matchesKey(openKey.value, event.key)) return@listen
            open()
            event.consume()
        }
    }

    private fun open() {
        val client = Minecraft.getInstance()
        client.execute { client.gui.setScreen(MiningBlockInfoScreen(client.gui.screen())) }
    }

    fun rows(): List<MiningBlockRow>? = NeuRepo.index?.let { MiningBlockInfoLogic.rows(it.miningBlocks) }

    fun currentIsland(): String? = if (GsmMod.skyBlock.inSkyBlock) IslandModes.mode(GsmMod.skyBlock.island) else null
}

internal class MiningBlockInfoScreen(parent: Screen?) : ThemedListScreen("Mining Blocks", parent) {
    private val allRows = MiningBlockInfo.rows()
    private val island = MiningBlockInfo.currentIsland()
    private var hereOnly = island != null
    private var shown = emptyList<MiningBlockRow>()
    private var scroll = 0
    private val icons = HashMap<String, ItemStack>()

    override fun init() {
        val buttonSpace = if (island == null) 0 else ISLAND_BUTTON_WIDTH + margin
        addSearch("Search blocks", right - margin - buttonSpace, ::refresh)
        if (island != null) {
            addRenderableWidget(ThemedButton(font, right - ISLAND_BUTTON_WIDTH, margin, ISLAND_BUTTON_WIDTH, CONTROL_HEIGHT, islandLabel()) { button ->
                hereOnly = !hereOnly
                button.message = Component.literal(islandLabel())
                refresh()
            })
        }
        refresh()
    }

    private fun islandLabel() = if (hereOnly) "This Island" else "All Islands"

    private fun refresh() {
        shown = MiningBlockInfoLogic.filter(allRows.orEmpty(), search.value, island.takeIf { hereOnly })
        scroll = scroll.coerceIn(0, maxScroll())
    }

    private val visibleRows: Int get() = ((height - margin - listTop) / ROW_HEIGHT).coerceAtLeast(0)

    private fun maxScroll() = (shown.size - visibleRows).coerceAtLeast(0)

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        super.extractRenderState(graphics, mouseX, mouseY, a)
        if (allRows == null) {
            graphics.centeredText(font, "repo data isn't loaded yet", width / 2, height / 2, UiTheme.muted)
            return
        }
        if (shown.isEmpty()) {
            graphics.centeredText(font, "no blocks match", width / 2, height / 2, UiTheme.muted)
            return
        }
        val powerX = right - STATS_WIDTH
        for ((row, block) in shown.drop(scroll).take(visibleRows).withIndex()) {
            val y = listTop + row * ROW_HEIGHT
            if (mouseY in y until y + ROW_HEIGHT && mouseX in margin until right) graphics.roundedFill(margin, y, right, y + ROW_HEIGHT, UiTheme.hover, RoundedBoxes.CONTROL_RADIUS)
            block.blockIds.firstNotNullOfOrNull(::icon)?.let { graphics.item(it, margin + 2, y + 1) }
            graphics.text(font, block.name, margin + 22, y + 2, UiTheme.text, false)
            val where = if (block.everywhere) "Everywhere" else block.islands.joinToString { IslandModes.displayName(it) }
            val whereWidth = (powerX - margin - 30).coerceAtLeast(0)
            graphics.text(font, font.plainSubstrByWidth(where, whereWidth), margin + 22, y + 11, UiTheme.muted, false)
            graphics.text(font, "Power ${block.breakingPower}", powerX, y + 2, UiTheme.accent, false)
            graphics.text(font, "Strength ${block.strength}", powerX, y + 11, UiTheme.secondary, false)
        }
    }

    override fun mouseScrolled(x: Double, y: Double, scrollX: Double, scrollY: Double): Boolean {
        scroll = (scroll - scrollY.toInt()).coerceIn(0, maxScroll())
        return true
    }

    private fun icon(blockId: String): ItemStack? = icons.getOrPut(blockId) {
        Identifier.tryParse(blockId)?.let { BuiltInRegistries.ITEM.getOptional(it).orElse(null) }?.defaultInstance ?: ItemStack.EMPTY
    }.takeUnless(ItemStack::isEmpty)

    private companion object {
        const val ISLAND_BUTTON_WIDTH = 90
        const val ROW_HEIGHT = 22
        const val STATS_WIDTH = 80
    }
}
