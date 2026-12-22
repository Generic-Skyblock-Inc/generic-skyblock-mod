package dev.gsm.features.dungeons.score

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.dungeons.DungeonFloor
import dev.gsm.features.dungeons.DungeonProgress
import dev.gsm.features.dungeons.DungeonScore as CalculatedScore
import dev.gsm.features.dungeons.DungeonScoreCalculator
import dev.gsm.features.dungeons.DungeonState
import dev.gsm.features.events.Mayor
import dev.gsm.features.events.MayorLogic
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatDuration
import net.minecraft.ChatFormatting
import net.minecraft.sounds.SoundEvents

@GsmFeature
internal object DungeonScore : Feature(
    "dungeon_score", "Dungeon Score", "shows the current run score", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS),
) {
    private val showHud = toggle("show_hud", "Score HUD", true)
    private val position = hud(
        "position", "Score HUD", HudBounds(x = -8f, y = -8f, anchor = HudAnchor.BOTTOM_RIGHT),
        listOf("floor: f7", "score: 298/300", "skill: 98", "explore: 95", "speed: 100", "bonus: 5",
            "secrets: 28 (87.5%)", "crypts: 5/5", "mimic: pending", "prince: pending", "bat: pending"),
        toggle = showHud,
    )
    private val showNeeded = toggle("show_needed", "Secrets Needed", visibleWhen = { showHud.value }).describedAs("for max secret score and 300")
    private val neededStyle = dropdown(
        "needed_style", "Show Needed As", NeededStyle.entries.map(NeededStyle::label), NeededStyle.REMAINING.label,
        visibleWhen = { showHud.value && showNeeded.value },
    )
    private val hideInBoss = toggle("hide_in_boss", "Hide in Boss", visibleWhen = { showHud.value })
    private val spirit = group(SCORE) { toggle("spirit", "Spirit Pet").describedAs("first death costs one point") }
    private val assumeMimic = group(SCORE) { toggle("assume_mimic", "Assume Mimic").describedAs("secrets needed counts its 2 points early") }
    private val assumePrince = group(SCORE) { toggle("assume_prince", "Assume Prince").describedAs("secrets needed counts its point early") }
    private val alertS = group(ALERTS) { toggle("alert_s", "270 S Alert", true) }
    private val messageS = group(ALERTS) { text("message_s", "270 Alert Text", "270 score", visibleWhen = { alertS.value }) }
    private val alertSPlus = group(ALERTS) { toggle("alert_s_plus", "300 S+ Alert", true) }
    private val messageSPlus = group(ALERTS) { text("message_s_plus", "300 Alert Text", "300 score", visibleWhen = { alertSPlus.value }) }
    private val alertSound = group(ALERTS) { toggle("alert_sound", "Alert Sound", true, visibleWhen = { alertS.value || alertSPlus.value }) }
    private val alertTime = group(ALERTS) {
        toggle("alert_time", "Score Milestone Time in Chat", visibleWhen = { alertS.value || alertSPlus.value })
    }
    private val announce = group(ALERTS) { toggle("party_chat", "Announce in Party Chat", visibleWhen = { alertS.value || alertSPlus.value }) }
    private val bloodDoneWarning = group(ALERTS) {
        toggle("blood_done_warning", "Blood Done Reminder", true).describedAs("shows whats left when blood clears")
    }

    private data class ScoreAlert(val message: String, val elapsedSeconds: Int, val color: ChatFormatting)

    private var run = -1
    private var alertedS = false
    private var alertedSPlus = false
    private var pendingAlert: ScoreAlert? = null
    private var titleTicks = 0
    private var bloodWarned = false

    init {
        HudManager.registerLineHud(this, position, preview = ::previewLines, lines = ::hudLines)
        listen<ClientTickEvent>(GsmMod.events) {
            Mayor.refreshData()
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
                pendingAlert = ScoreAlert(messageSPlus.value.trim().ifEmpty { "300 score" }, progress.elapsedSeconds, ChatFormatting.GOLD)
            } else if (newlyS && alertS.value) {
                pendingAlert = ScoreAlert(messageS.value.trim().ifEmpty { "270 score" }, progress.elapsedSeconds, ChatFormatting.GREEN)
            }
            if (titleTicks > 0) titleTicks--
            if (titleTicks == 0) {
                val alert = pendingAlert ?: return@listen
                pendingAlert = null
                if ('§' in alert.message) {
                    ClientFeedback.sendTitle(alert.message, fadeIn = 5, stay = 20, fadeOut = 5)
                } else {
                    ClientFeedback.sendTitle(alert.message, "", alert.color, fadeIn = 5, stay = 20, fadeOut = 5)
                }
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
        val forSPlus = found?.let { secretGoals(progress, it)?.remaining(it) }?.forSPlus
        val missing = BloodDoneWarning.missing(progress, forSPlus, checkMimic = true)
        if (missing.isEmpty()) return
        PopupManager.banner("blood done", missing.joinToString(", "), HudText.YELLOW, sound = SoundEvents.NOTE_BLOCK_BASS.value())
    }

    internal fun currentScore(progress: DungeonProgress? = DungeonState.progress): CalculatedScore? =
        progress?.let { DungeonScoreCalculator.calculate(it, paulActive(), spirit.value) }

    internal fun secretGoals(progress: DungeonProgress, found: Int): SecretGoals? {
        val expected = if (DungeonState.runFinished) progress else ScoreSecrets.assuming(progress, assumeMimic.value, assumePrince.value)
        return ScoreSecrets.goals(expected, found, paulActive(), spirit.value)
    }

    internal fun paulActive(
        snapshot: MayorLogic.Snapshot? = Mayor.currentSnapshot,
        perkpocalypse: MayorLogic.PerkpocalypsePerk? = Mayor.currentPerkpocalypse,
        now: Long = System.currentTimeMillis(),
    ): Boolean = snapshot?.hasPerk(EZPZ_PERK, perkpocalypse?.takeIf { it.expiresAt > now }?.perk) == true

    private enum class BonusState(val text: String, val color: Int) {
        KILLED("killed", HudText.GOOD),
        PENDING("pending", HudText.WARN),
        NONE("-", HudText.MUTED);

        companion object {
            fun of(killed: Boolean): BonusState = if (killed) KILLED else PENDING
        }
    }

    private fun hudLines(): List<HudLine> {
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
        val mimic = if (progress.floor.hasMimic) BonusState.of(progress.mimicKilled) else BonusState.NONE
        return listOfNotNull(
            floorLine(progress.floor),
            scoreLine(score.total),
            componentLine("skill", score.skill),
            componentLine("explore", score.explore),
            componentLine("speed", score.speed),
            HudText.line("bonus", score.bonus.toString()),
            secretsLine(secrets, progress.secretsPercent >= progress.floor.secretRequirement),
            if (showNeeded.value) neededLine(progress) else null,
            cryptsLine(progress.crypts),
            bonusLine("mimic", mimic),
            bonusLine("prince", BonusState.of(progress.princeKilled)),
            bonusLine("bat", BonusState.of(progress.batKilled)),
        )
    }

    private fun previewLines(): List<HudLine> = listOf(
        floorLine(DungeonFloor.F7),
        scoreLine(298),
        componentLine("skill", 98),
        componentLine("explore", 95),
        componentLine("speed", 100),
        HudText.line("bonus", "5"),
        secretsLine("28 (87.5%)", requirementMet = false),
        cryptsLine(MAX_CRYPTS),
        bonusLine("mimic", BonusState.PENDING),
        bonusLine("prince", BonusState.PENDING),
        bonusLine("bat", BonusState.PENDING),
    )

    private fun floorLine(floor: DungeonFloor): HudLine =
        HudText.line("floor", floor.name, if (floor.name.startsWith(MASTER_MODE_PREFIX)) MASTER_FLOOR_COLOR else FLOOR_COLOR)

    private fun scoreLine(total: Int): HudLine {
        val goal = if (total < S_SCORE) S_SCORE else S_PLUS_SCORE
        val color = when {
            total >= S_PLUS_SCORE -> HudText.GOOD
            total >= S_SCORE -> HudText.WARN
            else -> HudText.BAD
        }
        return HudText.line("score", "$total/$goal", color)
    }

    private fun componentLine(label: String, value: Int): HudLine =
        HudText.line(label, value.toString(), if (value >= MAX_COMPONENT_SCORE) HudText.GOOD else HudText.VALUE)

    private fun secretsLine(secrets: String, requirementMet: Boolean): HudLine =
        HudText.line("secrets", secrets, if (requirementMet) HudText.GOOD else HudText.WARN)

    private fun cryptsLine(crypts: Int): HudLine = HudText.line("crypts", "$crypts/$MAX_CRYPTS", HudText.progressColor(crypts, MAX_CRYPTS))

    private fun bonusLine(label: String, state: BonusState): HudLine = HudText.line(label, state.text, state.color)

    internal fun neededLine(progress: DungeonProgress, found: Int? = DungeonState.secretsFound): HudLine {
        val goals = found?.let { secretGoals(progress, it) } ?: return HudText.line("needed", "-", HudText.MUTED)
        val remaining = goals.remaining(found)
        val total = neededStyle.value == NeededStyle.TOTAL.label
        val forMax = if (total) goals.forMaxSecretScore else remaining.forMaxSecretScore
        val forSPlus = (if (total) goals.forSPlus else remaining.forSPlus)?.toString() ?: "-"
        return HudLine(listOf(
            HudSpan("needed: ", HudText.LABEL),
            HudSpan(forMax.toString(), if (remaining.forMaxSecretScore > 0) HudText.WARN else HudText.GOOD),
            HudSpan(" ($forSPlus for 300)", HudText.MUTED),
        ))
    }

    private const val S_SCORE = 270
    private const val S_PLUS_SCORE = 300
    private const val MAX_COMPONENT_SCORE = 100
    private const val MAX_CRYPTS = 5
    private const val MASTER_MODE_PREFIX = "M"
    private const val FLOOR_COLOR = HudText.AQUA
    private const val MASTER_FLOOR_COLOR = HudText.RED
    private const val SCORE = "Score"
    private const val EZPZ_PERK = "EZPZ"
    private const val ALERTS = "Alerts"
}
