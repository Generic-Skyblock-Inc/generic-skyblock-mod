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
import dev.gsm.features.dungeons.boss.BossBarHealth
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs

internal object DungeonBoss : Feature(
    "dungeon_boss", "Dungeon Boss & Alerts", "dungeon alerts and goldor progress", Category.DUNGEONS,
    islands = setOf(SkyBlockIsland.CATACOMBS), defaultEnabled = true,
) {
    private val bloodAlerts = toggle("blood_alerts", "Blood alerts", true)
    private val keyAlerts = toggle("key_alerts", "Key alerts", true)
    private val bossPhaseAlerts = toggle("boss_phase_alerts", "Boss phase alerts", true)
    private val phaseTimesInChat = toggle("phase_times_chat", "phase times in chat")
    private val goldorHud = hud(
        "goldor_hud", "Goldor progress", HudBounds(x = 0f, y = 28f, anchor = HudAnchor.TOP_CENTER),
        listOf("Stage 2/4 · 4/8"),
    )
    private val announceLeap = toggle("announce_leap", "Announce leaps in party chat")
    private val announceBloodReady = toggle("announce_blood_ready", "Announce blood in party chat")
    private val bossBarHealthNumbers = toggle("boss_bar_health", "boss bar health", true)
    private val tracker = DungeonBossTracker()

    init {
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            tracker.syncRun(DungeonState.run)
            DungeonBossParser.parse(event.plain)?.let(::handle)
        }
        listen<ClientTickEvent>(GsmMod.events) { tracker.syncRun(DungeonState.run) }
        GsmMod.events.subscribe<WorldChangeEvent> { tracker.clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { tracker.clear() }
        HudManager.registerTextHud(this, goldorHud, title = "Goldor Progress") {
            val progress = tracker.goldor ?: return@registerTextHud emptyList()
            listOf("Stage ${progress.stage}/${progress.stages} · ${progress.completed}/${progress.total}")
        }
    }

    override fun onDisable() = tracker.clear()

    fun bossBarHealth(barName: String, progress: Float): String? {
        if (!enabled || !bossBarHealthNumbers.value || GsmMod.skyBlock.island != SkyBlockIsland.CATACOMBS) return null
        val floor = DungeonState.progress?.floor ?: return null
        return BossBarHealth.label(barName, progress, floor)
    }

    private fun handle(message: DungeonBossMessage) {
        when (message) {
            DungeonBossMessage.RunStarting -> tracker.clear()
            DungeonBossMessage.BloodFull -> bloodAlert("Blood Full", "All mobs spawned")
            DungeonBossMessage.BloodReady -> bloodAlert("Blood Ready", "Portal open")
            is DungeonBossMessage.KeyPickedUp -> if (keyAlerts.value) {
                PopupManager.toast("${message.key.label} Key picked up")
            }
            is DungeonBossMessage.DoorOpened -> if (keyAlerts.value) {
                PopupManager.toast("${message.key.label} door opened", message.player.orEmpty(), tag = "dungeon_door_${message.key.name}")
            }
            is DungeonBossMessage.PhaseStarted -> enterPhase(message.phase)
            is DungeonBossMessage.Terminal -> tracker.goldor?.observe(message)
            DungeonBossMessage.GateDestroyed -> if (tracker.goldor != null && bossPhaseAlerts.value) {
                PopupManager.toast("Goldor gate opened")
            }
            DungeonBossMessage.CoreOpening -> if (tracker.goldor?.openCore() == true && bossPhaseAlerts.value) {
                PopupManager.banner("Core opening")
            }
            is DungeonBossMessage.Leap -> if (announceLeap.value) {
                ClientFeedback.sendPartyChat("Leaped to ${message.player}!")
            }
            DungeonBossMessage.RunCompleted -> {
                val phase = tracker.phase
                if (phase == DungeonBossPhase.NECRON || phase == DungeonBossPhase.WITHER_KING) finishPhase(phase)
            }
        }
    }

    private fun bloodAlert(title: String, subtitle: String) {
        if (bloodAlerts.value) PopupManager.banner(title, subtitle)
        if (announceBloodReady.value) ClientFeedback.sendPartyChat(title)
    }

    private fun enterPhase(phase: DungeonBossPhase) {
        if (phase == DungeonBossPhase.WITHER_KING && GsmMod.skyBlock.dungeonFloor == DungeonFloor.F7.name) {
            finishPhase(DungeonBossPhase.NECRON)
            return
        }
        val transition = tracker.enter(phase, nowMs()) ?: return
        if (bossPhaseAlerts.value) PopupManager.banner(phase.label, transition.previousSplit?.let(::formatSplit).orEmpty())
        transition.previousSplit?.let(::printSplit)
    }

    private fun finishPhase(phase: DungeonBossPhase) {
        val split = tracker.finish(phase, nowMs()) ?: return
        if (bossPhaseAlerts.value) PopupManager.toast("${phase.label} complete", formatDuration(split.durationMs))
        printSplit(split)
    }

    private fun printSplit(split: DungeonBossTracker.PhaseSplit) {
        if (phaseTimesInChat.value) ClientFeedback.sendClientMessage(formatSplit(split))
    }

    private fun formatSplit(split: DungeonBossTracker.PhaseSplit): String =
        "${split.phase.label} · ${formatDuration(split.durationMs)}"
}
