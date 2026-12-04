package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import java.text.NumberFormat
import java.util.Locale

@GsmFeature
internal object FarmingFortune : Feature(
    "farming_fortune", "Farming Fortune", "farming fortune and fortune for the held crop",
    Category.FARMING, setOf(SkyBlockIsland.GARDEN),
) {
    private val fortuneHud = hud("farming_fortune", "Farming Fortune", HudBounds(x = -8f, y = 56f, anchor = HudAnchor.TOP_RIGHT), listOf(
        "Farming Fortune: 1,250", "Wheat Fortune: 210", "Total: 1,460",
    ))

    private val numbers = NumberFormat.getIntegerInstance(Locale.US)
    private val heldTool = HeldToolSampler()

    init {
        listen<ClientTickEvent>(GsmMod.events) { heldTool.sample(it.client) }
        GsmMod.events.subscribe<WorldChangeEvent> { heldTool.clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { heldTool.clear() }
        HudManager.registerCustomHud(this, fortuneHud) { preview -> if (preview) previewContent() else fortuneContent() }
    }

    override fun onDisable() = heldTool.clear()

    private fun fortuneContent(): HudContent? {
        val tab = GsmMod.skyBlock.tabLines
        val base = GardenSuiteLogic.farmingFortune(tab) ?: GardenSuiteLogic.farmingFortune(GsmMod.skyBlock.scoreboardLines)
        val crop = heldTool.crop
        val cropFortune = crop?.let { FarmingStatsLogic.cropFortune(tab, it) }
        if (base == null && cropFortune == null) return null
        val lines = buildList {
            base?.let { add(fortuneLine("Farming Fortune", numbers.format(it))) }
            if (crop != null && cropFortune != null) {
                add(fortuneLine("${crop.displayName} Fortune", numbers.format(cropFortune)))
                if (base != null) add(totalLine(numbers.format(base + cropFortune)))
            }
        }
        return HudContent(lines)
    }

    private fun previewContent(): HudContent = HudContent(listOf(
        fortuneLine("Farming Fortune", "1,250"),
        fortuneLine("Wheat Fortune", "210"),
        totalLine("1,460"),
    ))

    private fun fortuneLine(label: String, value: String): HudLine = HudText.line(label, value, FORTUNE_COLOR)

    private fun totalLine(value: String): HudLine = HudText.line("total", value, HudText.GOOD)

    private const val FORTUNE_COLOR = 0xFFFFAA00.toInt()
}
