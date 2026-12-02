package dev.gsm.features.dungeons.score

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.dungeons.DungeonProgress
import dev.gsm.features.dungeons.DungeonScore as CalculatedScore
import dev.gsm.features.dungeons.DungeonScoreCalculator
import dev.gsm.features.dungeons.DungeonSplit
import dev.gsm.features.dungeons.DungeonState
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatDuration
import net.minecraft.sounds.SoundEvents

@GsmFeature
internal object DungeonScore : Feature(
    "dungeon_score", "Dungeon Score", "shows the current run score", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS),
) {
    private val position = hud(
        "position", "score hud", HudBounds(x = -8f, y = -8f, anchor = HudAnchor.BOTTOM_RIGHT),
        listOf("floor: f7", "score: 298/300", "skill: 98", "explore: 95", "speed: 100", "bonus: 5",
            "secrets: 28 (87.5%)", "crypts: 5/5", "mimic: pending", "prince: pending", "bat: pending"),
    )
    private val showSplits = toggle("show_splits", "show splits").describedAs("adds blood and boss times")
    private val showNeeded = toggle("show_needed", "secrets needed").describedAs("for max secret score and 300")
    private val hideInBoss = toggle("hide_in_boss", "hide in boss")
    private val paul = group(SCORE) { toggle("paul", "paul +10").describedAs("use when ezpz is active") }
    private val spirit = group(SCORE) { toggle("spirit", "spirit pet").describedAs("first death costs one point") }
    private val alertS = group(ALERTS) { toggle("alert_s", "270 s alert", true) }
    private val messageS = group(ALERTS) { text("message_s", "270 alert text", "270 score") }
    private val alertSPlus = group(ALERTS) { toggle("alert_s_plus", "300 s+ alert", true) }
    private val messageSPlus = group(ALERTS) { text("message_s_plus", "300 alert text", "300 score") }
    private val alertSound = group(ALERTS) { toggle("alert_sound", "alert sound", true) }
    private val alertTime = group(ALERTS) { toggle("alert_time", "score milestone time in chat") }
    private val announce = group(ALERTS) { toggle("party_chat", "announce in party chat") }
    private val bloodDoneWarning = group(ALERTS) {
        toggle("blood_done_warning", "blood done reminder", true).describedAs("shows whats left when blood clears")
    }

    private data class ScoreAlert(val message: String, val elapsedSeconds: Int)

    private var run = -1
    private var alertedS = false
    private var alertedSPlus = false
    private var pendingAlert: ScoreAlert? = null
    private var titleTicks = 0
    private var bloodWarned = false

    init {
        HudManager.registerTextHud(this, position, linesProvider = ::hudLines)
        listen<ClientTickEvent>(GsmMod.events) {
            if (run != DungeonState.run) {
                run = DungeonState.run
                alertedS = false
                alertedSPlus = false
                pendingAlert = null
                titleTicks = 0
                bloodWarned = false
            }
            val progress = DungeonState.progress ?: return@listen
            if (DungeonState.runFinished) {
                pendingAlert = null
                return@listen
            }
            warnAtBloodDone(progress)
            val score = currentScore(progress)?.total ?: return@listen
            val newlyS = score >= 270 && !alertedS
            val newlySPlus = score >= 300 && !alertedSPlus
            if (newlyS) alertedS = true
            if (newlySPlus) alertedSPlus = true
            if (newlySPlus && alertSPlus.value) {
                pendingAlert = ScoreAlert(messageSPlus.value.trim().ifEmpty { "300 score" }, progress.elapsedSeconds)
            } else if (newlyS && alertS.value) {
                pendingAlert = ScoreAlert(messageS.value.trim().ifEmpty { "270 score" }, progress.elapsedSeconds)
            }
            if (titleTicks > 0) titleTicks--
            if (titleTicks == 0) {
                val alert = pendingAlert ?: return@listen
                pendingAlert = null
                ClientFeedback.sendTitle(alert.message, fadeIn = 5, stay = 20, fadeOut = 5)
                if (alertSound.value) ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
                if (alertTime.value) {
                    ClientFeedback.sendClientMessage("${alert.message} at ${formatDuration(alert.elapsedSeconds * 1000L)}")
                }
                if (announce.value) ClientFeedback.sendPartyChat(alert.message)
                titleTicks = 30
            }
        }
    }

    override fun onDisable() {
        pendingAlert = null
        titleTicks = 0
    }

    private fun warnAtBloodDone(progress: DungeonProgress) {
        if (bloodWarned || !progress.bloodCleared || progress.bossEntered) return
        bloodWarned = true
        if (!bloodDoneWarning.value) return
        val found = DungeonState.secretsFound
        val forSPlus = found?.let { ScoreSecrets.needed(progress, it, paul.value, spirit.value) }?.forSPlus
        val missing = BloodDoneWarning.missing(progress, forSPlus)
        if (missing.isEmpty()) return
        PopupManager.banner("blood done", missing.joinToString(", "), HudText.YELLOW, sound = SoundEvents.NOTE_BLOCK_BASS.value())
    }

    internal fun currentScore(progress: DungeonProgress? = DungeonState.progress): CalculatedScore? =
        progress?.let { DungeonScoreCalculator.calculate(it, paul.value, spirit.value) }

    private fun hudLines(): List<String> {
        val progress = DungeonState.progress ?: return emptyList()
        if (hideInBoss.value && progress.bossEntered) return emptyList()
        val score = currentScore(progress) ?: return emptyList()
        val secrets = buildList {
            DungeonState.secretsFound?.let { add(it.toString()) }
            if (DungeonState.secretsKnown) {
                val percent = progress.secretsPercent.toString().removeSuffix(".0") + "%"
                add(if (isEmpty()) percent else "($percent)")
            }
        }.joinToString(" ").ifEmpty { "-" }
        val goal = if (score.total < 270) 270 else 300
        val mimic = when {
            !progress.floor.hasMimic -> "-"
            progress.mimicKilled -> "killed"
            else -> "pending"
        }
        val prince = if (progress.princeKilled) "killed" else "pending"
        val bat = if (progress.batKilled) "killed" else "pending"
        return listOfNotNull(
            "floor: ${progress.floor.name.lowercase()}",
            "score: ${score.total}/$goal",
            "skill: ${score.skill}",
            "explore: ${score.explore}",
            "speed: ${score.speed}",
            "bonus: ${score.bonus}",
            "secrets: $secrets",
            if (showNeeded.value) neededLine(progress) else null,
            "crypts: ${progress.crypts}/5",
            "mimic: $mimic",
            "prince: $prince",
            "bat: $bat",
        ) + if (showSplits.value) DungeonSplit.entries.mapNotNull { split ->
            DungeonState.splits[split]?.let { "${split.label}: ${formatDuration(it * 1000L)}" }
        } else emptyList()
    }

    internal fun neededLine(progress: DungeonProgress, found: Int? = DungeonState.secretsFound): String {
        val needed = found?.let { ScoreSecrets.needed(progress, it, paul.value, spirit.value) } ?: return "needed: -"
        val forSPlus = needed.forSPlus?.toString() ?: "-"
        return "needed: ${needed.forMaxSecretScore} ($forSPlus for 300)"
    }

    private const val SCORE = "score"
    private const val ALERTS = "alerts"
}
