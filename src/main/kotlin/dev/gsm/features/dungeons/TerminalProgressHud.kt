package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.stripFormatting

internal object TerminalProgressHud : Feature(
    "terminal_progress_hud", "Terminal Progress", "which f7 terminals and devices are done",
    Category.DUNGEONS, setOf(SkyBlockIsland.CATACOMBS),
) {
    private val progressHud = hud(
        "terminal_progress", "Terminal progress", HudBounds(x = 8f, y = 20f, anchor = HudAnchor.CENTER_LEFT),
        listOf("Section 2/4 · 4/8", "Terminals 3/5: Alice, Bob", "Device 0/1", "Levers 1/2: Carl", "Gate: closed"),
    )
    private val tracker = GoldorTaskTracker()
    private var run = -1

    init {
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar || !inWitherFloor()) return@listen
            syncRun()
            onChat(event.plain)
        }
        listen<ClientTickEvent>(GsmMod.events) { syncRun() }
        GsmMod.events.subscribe<WorldChangeEvent> { tracker.clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { tracker.clear() }
        HudManager.registerTextHud(this, progressHud, title = "Goldor Tasks") {
            tracker.current?.let(TerminalProgressFormat::lines).orEmpty()
        }
    }

    override fun onDisable() = tracker.clear()

    private fun syncRun() {
        if (run == DungeonState.run) return
        run = DungeonState.run
        tracker.clear()
    }

    private fun inWitherFloor(): Boolean {
        val floor = DungeonState.progress?.floor
        return floor == DungeonFloor.F7 || floor == DungeonFloor.M7
    }

    private fun onChat(raw: String) {
        if (stripFormatting(raw).trim() == GoldorTaskChat.STORM_DEFEATED) {
            tracker.start()
            return
        }
        GoldorTaskChat.parse(raw)?.let {
            tracker.observe(it)
            return
        }
        when (val message = DungeonBossParser.parse(raw)) {
            is DungeonBossMessage.PhaseStarted -> if (message.phase == DungeonBossPhase.GOLDOR) tracker.start()
            DungeonBossMessage.GateDestroyed -> tracker.gateDestroyed()
            DungeonBossMessage.CoreOpening -> tracker.coreOpened()
            else -> Unit
        }
    }
}
