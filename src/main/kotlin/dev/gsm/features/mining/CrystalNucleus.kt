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
    private val showHud = toggle("show_hud", "Nucleus HUD", true)
    private val nucleusHud = hud("nucleus_hud", "Crystal Nucleus", HudBounds(x = -8f, y = 56f, anchor = HudAnchor.TOP_RIGHT), toggle = showHud)
    private val nucleusProfit = toggle("nucleus_profit", "Nucleus Run Profit", true)
    private val professorPayment = dropdown(
        "professor_payment", "Professor Payment",
        ProfessorPayment.entries.map(ProfessorPayment::label),
        ProfessorPayment.ROBOT_PARTS.label,
        visibleWhen = { nucleusProfit.value },
    )

    private val nucleus = MiningSuiteLogic.NucleusTracker()
    private val nucleusRuns = MiningSuiteLogic.NucleusRuns()

    init {
        action("reset_nucleus_profit", "Reset Nucleus Profit", visibleWhen = { nucleusProfit.value }) { nucleusRuns.reset() }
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
            add(HudText.title("Crystal Nucleus"))
            for (crystal in Crystal.entries) {
                val status = if (preview) CrystalStatus.entries[crystal.ordinal % CrystalStatus.entries.size] else nucleus.status(crystal)
                val color = when (status) {
                    CrystalStatus.NOT_FOUND -> HudText.BAD
                    CrystalStatus.FOUND -> HudText.WARN
                    CrystalStatus.PLACED -> HudText.GOOD
                }
                addAll(HudText.value(crystal.label, status.label, color).lines)
            }
            if (nucleusProfit.value) addAll(nucleusProfitLines(preview))
        })
    }

    private fun nucleusProfitLines(preview: Boolean): List<HudLine> =
        if (preview) profitLines(3, MiningLoot.Valuation(12_000_000.0, 0), 3_000_000.0) else nucleusRunLines()

    private fun nucleusRunLines(): List<HudLine> {
        val runs = nucleusRuns.runs
        if (runs == 0L) return emptyList()
        val payment = ProfessorPayment.entries.first { it.label == professorPayment.value }
        return profitLines(runs, nucleusRuns.loot.value(MiningLoot::unitPrice), nucleusRuns.cost(payment, MiningLoot::costPrice))
    }

    private fun profitLines(runs: Long, loot: MiningLoot.Valuation, cost: Double): List<HudLine> {
        val profit = loot.total - cost
        return listOf(
            HudText.line("Runs", runs.toString()),
            MiningProfitLines.loot(loot.total, loot.unpriced),
            MiningProfitLines.cost("Cost", cost),
            MiningProfitLines.profit(profit, "${formatCoins(profit / runs)}/run"),
        )
    }

    private fun clear() {
        nucleus.clear()
        nucleusRuns.reset()
    }
}
