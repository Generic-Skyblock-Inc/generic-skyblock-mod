package dev.gsm.features.mining

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.mining.KingTalismanLogic.Row
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ShortTimeUnit
import dev.gsm.util.formatShortDurationToMinutes
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen

@GsmFeature
internal object KingTalisman : Feature(
    "king_talisman", "King Talisman", "tracks which dwarven kings you have talked to",
    Category.MINING, setOf(SkyBlockIsland.DWARVEN_MINES),
) {
    private const val PREVIEW_UNTIL_MS = 12 * 60_000L

    private val hud = hud("king_hud", "King Talisman", HudBounds(x = 8f, y = 144f), listOf(
        "next king: Erren in 12m",
    ))

    private var checkedScreen: AbstractContainerScreen<*>? = null

    init {
        action("reset_kings", "Reset Kings") { resetKings() }.describedAs("for the current profile")
        listen<TabListUpdateEvent>(GsmMod.events) { MiningProfileStore.observeTab(it.lines) }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            if (GsmMod.skyBlock.onHypixel) MiningProfileStore.observeChat(event.plain)
            if (KingTalismanLogic.isTalismanReceived(event.plain)) visit(KingTalismanLogic.kings)
        }
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::checkCommissionsMenu)
        GsmMod.events.subscribe<WorldChangeEvent> {
            MiningProfileStore.worldChanged()
            checkedScreen = null
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            MiningProfileStore.disconnected()
            checkedScreen = null
        }
        HudManager.registerLineHud(this, hud, "King talisman", preview = ::previewLines, lines = ::hudLines)
    }

    override fun onEnable() {
        MiningProfileStore.observeTab(GsmMod.skyBlock.tabLines)
    }

    private fun checkCommissionsMenu(event: ContainerRenderEvent) {
        if (checkedScreen === event.screen) return
        checkedScreen = event.screen
        if (event.screen.title.string.trim() != KingTalismanLogic.COMMISSIONS_MENU || !nearKing()) return
        visit(listOf(KingTalismanLogic.current(System.currentTimeMillis()).king))
    }

    private fun nearKing(): Boolean {
        val player = Minecraft.getInstance().player ?: return false
        return GsmMod.skyBlock.area == KingTalismanLogic.PALACE_AREA &&
            player.position().distanceTo(KingTalismanLogic.kingPosition) < KingTalismanLogic.VISIT_RANGE
    }

    private fun visit(kings: List<String>) {
        MiningProfileStore.update { data ->
            val visited = (data.kingsVisited + kings).distinct().sortedBy(KingTalismanLogic.kings::indexOf)
            data.copy(kingsVisited = visited)
        }
    }

    private fun resetKings() {
        if (MiningProfileStore.update { it.copy(kingsVisited = emptyList()) }) ClientFeedback.sendClientMessage("king talisman: kings reset")
        else ClientFeedback.sendClientMessage("king talisman: profile not known yet")
    }

    private fun hudLines(): List<HudLine> {
        val visited = MiningProfileStore.current()?.kingsVisited ?: return emptyList()
        val now = System.currentTimeMillis()
        if (visited.size == KingTalismanLogic.kings.size) return emptyList()
        if (nearKing()) return KingTalismanLogic.rows(now, visited).map(::rowLine)
        val next = KingTalismanLogic.nextMissing(now, visited) ?: return emptyList()
        return listOf(nextKingLine(next))
    }

    private fun previewLines(): List<HudLine> =
        listOf(nextKingLine(Row("Erren", visited = false, active = false, untilMs = PREVIEW_UNTIL_MS)))

    private fun nextKingLine(row: Row): HudLine =
        HudLine(listOf(HudSpan("next king: ", HudText.LABEL), HudSpan("${row.king} ", HudText.AQUA)) + timing(row))

    private fun rowLine(row: Row): HudLine {
        val head = HudSpan("${row.king}: ", HudText.LABEL)
        return HudLine(if (row.visited) listOf(head, HudSpan("done", HudText.GOOD)) else listOf(head) + timing(row))
    }

    private fun timing(row: Row): List<HudSpan> {
        val time = formatShortDurationToMinutes(row.untilMs, ShortTimeUnit.HOURS)
        return if (row.active) listOf(HudSpan("now", HudText.GOOD), HudSpan(" ($time left)", HudText.MUTED))
        else listOf(HudSpan("in $time", HudText.WARN))
    }
}
