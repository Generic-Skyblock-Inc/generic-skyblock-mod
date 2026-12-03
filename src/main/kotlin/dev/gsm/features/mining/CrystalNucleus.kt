package dev.gsm.features.mining

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.mining.MiningSuiteLogic.Crystal
import dev.gsm.features.mining.MiningSuiteLogic.CrystalStatus
import dev.gsm.features.mining.MiningSuiteLogic.ProfessorPayment
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.util.formatCoins

@GsmFeature
internal object CrystalNucleus : Feature(
    "crystal_nucleus", "Crystal Nucleus", "crystal status and nucleus run profit", Category.MINING,
    setOf(SkyBlockIsland.CRYSTAL_HOLLOWS), defaultEnabled = true,
) {
    private val nucleusHud = hud("nucleus_hud", "Crystal Nucleus", HudBounds(x = -8f, y = 56f, anchor = HudAnchor.TOP_RIGHT))
    private val nucleusProfit = toggle("nucleus_profit", "Nucleus Run Profit", true)
    private val professorPayment = dropdown(
        "professor_payment", "Professor Payment",
        ProfessorPayment.entries.map(ProfessorPayment::label),
        ProfessorPayment.ROBOT_PARTS.label,
    )

    private val nucleus = MiningSuiteLogic.NucleusTracker()
    private val nucleusRuns = MiningSuiteLogic.NucleusRuns()

    init {
        action("reset_nucleus_profit", "Reset Nucleus Profit") { nucleusRuns.reset() }
        listen<TabListUpdateEvent>(GsmMod.events) { nucleus.updateTab(it.lines) }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            nucleus.updateChat(event.plain)
            nucleusRuns.chat(event.plain)
        }
        GsmMod.events.subscribe<WorldChangeEvent> {
            nucleus.clear()
            nucleusRuns.leaveWorld()
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerCustomHud(this, nucleusHud, ::nucleusDisplay)
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.island == SkyBlockIsland.CRYSTAL_HOLLOWS) nucleus.updateTab(GsmMod.skyBlock.tabLines)
    }

    override fun onDisable() = clear()

    private fun nucleusDisplay(preview: Boolean): HudContent? {
        if (!preview && GsmMod.skyBlock.island != SkyBlockIsland.CRYSTAL_HOLLOWS) return null
        return HudContent(buildList {
            addAll(HudText.lines(emptyList(), "Crystal Nucleus").lines)
            for (crystal in Crystal.entries) {
                val status = if (preview) CrystalStatus.entries[crystal.ordinal % CrystalStatus.entries.size] else nucleus.status(crystal)
                val color = when (status) {
                    CrystalStatus.NOT_FOUND -> HudText.RED
                    CrystalStatus.FOUND -> HudText.YELLOW
                    CrystalStatus.PLACED -> HudText.GREEN
                }
                addAll(HudText.value(crystal.label, status.label, color).lines)
            }
            if (nucleusProfit.value) addAll(nucleusProfitLines(preview))
        })
    }

    private fun nucleusProfitLines(preview: Boolean): List<HudLine> {
        val lines = if (preview) listOf("runs: 3", "loot: 12M", "cost: -3M", "profit: 9M (3M/run)") else nucleusRunLines()
        return lines.map(HudText::labelled)
    }

    private fun nucleusRunLines(): List<String> {
        val runs = nucleusRuns.runs
        if (runs == 0L) return emptyList()
        val payment = ProfessorPayment.entries.first { it.label == professorPayment.value }
        val loot = nucleusRuns.loot.value(MiningLoot::unitPrice)
        val cost = nucleusRuns.cost(payment, MiningLoot::costPrice)
        val profit = loot.total - cost
        return listOf(
            "runs: $runs",
            "loot: ${formatCoins(loot.total)}" + if (loot.unpriced > 0) " (${loot.unpriced} unpriced)" else "",
            "cost: -${formatCoins(cost)}",
            "profit: ${formatCoins(profit)} (${formatCoins(profit / runs)}/run)",
        )
    }

    private fun clear() {
        nucleus.clear()
        nucleusRuns.reset()
    }
}
