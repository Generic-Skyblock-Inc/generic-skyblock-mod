package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.dungeons.run.RunSummaryLines
import dev.gsm.features.farming.IslandHelpers
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs
import net.minecraft.client.gui.components.LerpingBossEvent
import net.minecraft.network.chat.Component

@GsmFeature
internal object DungeonBoss : Feature(
    "dungeon_boss", "Dungeon Alerts", "blood, key and boss phase alerts", Category.DUNGEONS,
    islands = setOf(SkyBlockIsland.CATACOMBS), defaultEnabled = true,
) {
    private val bloodAlerts = group("Alerts") { toggle("blood_alerts", "Blood Alerts", true) }
    private val keyAlerts = group("Alerts") { toggle("key_alerts", "Key Alerts", true) }
    private val bossPhaseAlerts = group("Alerts") { toggle("boss_phase_alerts", "Boss Phase Alerts", true) }
    private val announceLeap = group("Party Chat & Boss Bar") { toggle("announce_leap", "Announce Leaps in Party Chat") }
    private val announceBloodReady = group("Party Chat & Boss Bar") { toggle("announce_blood_ready", "Announce Blood in Party Chat") }
    private val bossBarHealthNumbers = group("Party Chat & Boss Bar") { toggle("boss_bar_health", "Boss Bar Health", true) }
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

    internal fun phaseTimesLine(): String? = RunSummaryLines.phaseTimes(DungeonBossPhase.entries.mapNotNull(tracker::split))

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
            is DungeonBossMessage.Terminal -> Unit
            DungeonBossMessage.GateDestroyed -> if (tracker.phase == DungeonBossPhase.GOLDOR && bossPhaseAlerts.value) {
                PopupManager.toast("Goldor gate opened")
            }
            DungeonBossMessage.CoreOpening -> if (tracker.openCore() && bossPhaseAlerts.value) {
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
    }

    private fun finishPhase(phase: DungeonBossPhase) {
        val split = tracker.finish(phase, nowMs()) ?: return
        if (bossPhaseAlerts.value) PopupManager.toast("${phase.label} complete", formatDuration(split.durationMs))
    }

    private fun formatSplit(split: DungeonBossTracker.PhaseSplit): String =
        "${split.phase.label}, ${formatDuration(split.durationMs)}"
}

internal object BossHudHooks {
    @JvmStatic
    fun bossBarName(event: LerpingBossEvent): Component {
        val name = event.name
        val label = DungeonBoss.bossBarHealth(name.string, event.progress) ?: return name
        return name.copy().append(Component.literal(" §8- §a$label"))
    }

    @JvmStatic
    fun title(text: Component): Component {
        FloorBossSolvers.observeTitle(text.string)
        if (IslandHelpers.hidesTitle(text.string)) return Component.empty()
        return TerminalProgressHud.replaceTitle(text) ?: text
    }
}
