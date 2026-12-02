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
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.dungeons.boss.BossBarHealth
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs

@GsmFeature
internal object DungeonBoss : Feature(
    "dungeon_boss", "Dungeon Boss & Alerts", "dungeon alerts and goldor progress", Category.DUNGEONS,
    islands = setOf(SkyBlockIsland.CATACOMBS), defaultEnabled = true,
) {
    private val bloodAlerts = toggle("blood_alerts", "blood alerts", true)
    private val keyAlerts = toggle("key_alerts", "key alerts", true)
    private val bossPhaseAlerts = toggle("boss_phase_alerts", "boss phase alerts", true)
    private val phaseTimesInChat = toggle("phase_times_chat", "phase times in chat")
    private val goldorHud = hud(
        "goldor_hud", "goldor progress", HudBounds(x = 0f, y = 28f, anchor = HudAnchor.TOP_CENTER),
        listOf("goldor 2/4, 4/8"),
    )
    private val announceLeap = toggle("announce_leap", "announce leaps in party chat")
    private val announceBloodReady = toggle("announce_blood_ready", "announce blood in party chat")
    private val bossBarHealthNumbers = toggle("boss_bar_health", "boss bar health", true)
    private val tracker = DungeonBossTracker()
    private val bloodAnnouncements = mutableSetOf<DungeonBossMessage>()
    private var run = DungeonState.run

    init {
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            syncRun()
            val message = DungeonBossParser.parse(event.plain)
            if (message == DungeonBossMessage.RunCompleted || !DungeonState.runFinished) message?.let(::handle)
            if (DungeonBossParser.isDefeat(event.plain)) clear()
        }
        listen<ClientTickEvent>(GsmMod.events) {
            syncRun()
            if (DungeonState.runFinished && tracker.phase != null) tracker.clear()
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerTextHud(this, goldorHud, title = "goldor progress") {
            val progress = tracker.goldor ?: return@registerTextHud emptyList()
            listOf("goldor ${progress.stage}/${progress.stages}, ${progress.completed}/${progress.total}")
        }
    }

    override fun onDisable() = clear()

    private fun syncRun() {
        if (run != DungeonState.run) clear()
    }

    private fun clear() {
        run = DungeonState.run
        tracker.clear()
        bloodAnnouncements.clear()
    }

    fun bossBarHealth(barName: String, progress: Float): String? {
        if (!enabled || !bossBarHealthNumbers.value || GsmMod.skyBlock.island != SkyBlockIsland.CATACOMBS) return null
        val floor = DungeonState.progress?.floor ?: return null
        return BossBarHealth.label(barName, progress, floor)
    }

    private fun handle(message: DungeonBossMessage) {
        when (message) {
            DungeonBossMessage.RunStarting -> clear()
            DungeonBossMessage.BloodFull -> if (bloodAnnouncements.add(message)) bloodAlert("blood full", "all mobs spawned")
            DungeonBossMessage.BloodReady -> if (bloodAnnouncements.add(message)) bloodAlert("blood ready", "portal open")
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
            is DungeonBossMessage.Leap -> if (announceLeap.value && !SpiritLeap.announcesLeaps()) {
                ClientFeedback.sendPartyChat("leaped to ${message.player}")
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
        "${split.phase.label}, ${formatDuration(split.durationMs)}"
}
