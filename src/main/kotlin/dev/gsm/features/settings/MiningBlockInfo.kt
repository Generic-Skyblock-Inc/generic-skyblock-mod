package dev.gsm.features.settings

import dev.gsm.GsmMod
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.NeuRepo
import dev.gsm.features.render.IslandModes
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.UiTheme
import dev.gsm.ui.skija.roundedFill
import dev.gsm.util.InputUtil
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.EditBox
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

internal class MiningBlockInfoScreen(private val parent: Screen?) : Screen(Component.literal("mining blocks")) {
    private val allRows = MiningBlockInfo.rows()
    private val island = MiningBlockInfo.currentIsland()
    private var hereOnly = island != null
    private var shown = emptyList<MiningBlockRow>()
    private var scroll = 0
    private lateinit var input: EditBox
    private val icons = HashMap<String, ItemStack>()

    override fun init() {
        val previous = if (::input.isInitialized) input.value else ""
        val buttonWidth = 90
        input = EditBox(font, MARGIN, MARGIN, width - MARGIN * 3 - buttonWidth, FIELD_HEIGHT, Component.literal("search"))
        input.setHint(Component.literal("search blocks"))
        input.value = previous
        input.setResponder { refresh() }
        addRenderableWidget(input)
        if (island != null) {
            addRenderableWidget(Button.builder(Component.literal(islandLabel())) { button ->
                hereOnly = !hereOnly
                button.message = Component.literal(islandLabel())
                refresh()
            }.bounds(width - MARGIN - buttonWidth, MARGIN, buttonWidth, FIELD_HEIGHT).build())
        }
        setInitialFocus(input)
        refresh()
    }

    private fun islandLabel() = if (hereOnly) "this island" else "all islands"

    private fun refresh() {
        shown = MiningBlockInfoLogic.filter(allRows.orEmpty(), input.value, island.takeIf { hereOnly })
        scroll = scroll.coerceIn(0, maxScroll())
    }

    private val listTop: Int get() = MARGIN * 2 + FIELD_HEIGHT
    private val visibleRows: Int get() = ((height - MARGIN - listTop) / ROW_HEIGHT).coerceAtLeast(0)

    private fun maxScroll() = (shown.size - visibleRows).coerceAtLeast(0)

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        super.extractRenderState(graphics, mouseX, mouseY, a)
        val right = width - MARGIN
        if (allRows == null) {
            graphics.centeredText(font, "repo data isnt loaded yet", width / 2, height / 2, UiTheme.muted)
            return
        }
        if (shown.isEmpty()) {
            graphics.centeredText(font, "no blocks match", width / 2, height / 2, UiTheme.muted)
            return
        }
        val powerX = right - STATS_WIDTH
        for ((row, block) in shown.drop(scroll).take(visibleRows).withIndex()) {
            val y = listTop + row * ROW_HEIGHT
            if (mouseY in y until y + ROW_HEIGHT && mouseX in MARGIN until right) graphics.roundedFill(MARGIN, y, right, y + ROW_HEIGHT, UiTheme.hover, RoundedBoxes.CONTROL_RADIUS)
            block.blockIds.firstNotNullOfOrNull(::icon)?.let { graphics.item(it, MARGIN + 2, y + 1) }
            graphics.text(font, block.name, MARGIN + 22, y + 2, UiTheme.text, false)
            val where = if (block.everywhere) "everywhere" else block.islands.joinToString { IslandModes.displayName(it).lowercase() }
            val whereWidth = (powerX - MARGIN - 30).coerceAtLeast(0)
            graphics.text(font, font.plainSubstrByWidth(where, whereWidth), MARGIN + 22, y + 11, UiTheme.muted, false)
            graphics.text(font, "power ${block.breakingPower}", powerX, y + 2, UiTheme.accent, false)
            graphics.text(font, "strength ${block.strength}", powerX, y + 11, UiTheme.secondary, false)
        }
    }

    override fun mouseScrolled(x: Double, y: Double, scrollX: Double, scrollY: Double): Boolean {
        scroll = (scroll - scrollY.toInt()).coerceIn(0, maxScroll())
        return true
    }

    override fun onClose() {
        minecraft.gui.setScreen(parent)
    }

    override fun isPauseScreen() = false

    private fun icon(blockId: String): ItemStack? = icons.getOrPut(blockId) {
        Identifier.tryParse(blockId)?.let { BuiltInRegistries.ITEM.getOptional(it).orElse(null) }?.defaultInstance ?: ItemStack.EMPTY
    }.takeUnless(ItemStack::isEmpty)

    private companion object {
        const val MARGIN = 8
        const val FIELD_HEIGHT = 18
        const val ROW_HEIGHT = 22
        const val STATS_WIDTH = 80
    }
}
