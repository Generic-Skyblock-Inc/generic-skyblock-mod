package dev.gsm.features.mining

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.WorldRenderUtil
import net.minecraft.core.BlockPos

@GsmFeature
internal object DwarvenSolvers : Feature(
    "dwarven_solvers", "Dwarven Solvers", "fetchur and puzzler solvers", Category.MINING,
    setOf(SkyBlockIsland.DWARVEN_MINES), defaultEnabled = true,
) {
    private val fetchurSolver = toggle("fetchur_solver", "fetchur solver", true)
    private val puzzlerSolver = toggle("puzzler_solver", "puzzler solver", true)

    @Volatile
    private var puzzlerTarget: BlockPos? = null

    init {
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar) updatePuzzles(event.plain)
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::renderPuzzler)
        GsmMod.events.subscribe<WorldChangeEvent> { puzzlerTarget = null }
        GsmMod.events.subscribe<ServerDisconnectEvent> { puzzlerTarget = null }
    }

    override fun onDisable() {
        puzzlerTarget = null
    }

    private fun updatePuzzles(line: String) {
        if (fetchurSolver.value) {
            MiningSuiteLogic.solveFetchur(line)?.let { answer ->
                val item = "${answer.count}× ${answer.item}"
                ClientFeedback.sendClientMessage("fetchur: $item")
                PopupManager.banner("Fetchur", item, tag = "mining_suite_fetchur")
            }
        }
        if (MiningSuiteLogic.puzzlerFinished(line)) puzzlerTarget = null
        if (!puzzlerSolver.value) return
        MiningSuiteLogic.solvePuzzler(line)?.let { (x, y, z) ->
            puzzlerTarget = BlockPos(x, y, z)
            val coordinates = "$x, $y, $z"
            ClientFeedback.sendClientMessage("puzzler: mine $coordinates")
            PopupManager.banner("Puzzler", "Mine $coordinates", tag = "mining_suite_puzzler")
        }
    }

    private fun renderPuzzler(event: WorldRenderEvent) {
        if (!puzzlerSolver.value) return
        val target = puzzlerTarget ?: return
        WorldRenderUtil.drawGizmos(event.context) {
            WorldRenderUtil.emitBlockBox(this, target.x, target.y, target.z, HudText.AQUA)
        }
    }
}
