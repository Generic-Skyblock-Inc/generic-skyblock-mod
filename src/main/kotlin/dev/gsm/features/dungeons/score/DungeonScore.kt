package dev.gsm.features.dungeons.score

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.dungeons.DungeonProgress
import dev.gsm.features.dungeons.DungeonScore as CalculatedScore
import dev.gsm.features.dungeons.DungeonScoreCalculator
import dev.gsm.features.dungeons.DungeonSplit
import dev.gsm.features.dungeons.DungeonState
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatDuration
import net.minecraft.sounds.SoundEvents

internal object DungeonScore : Feature(
    "dungeon_score", "Dungeon Score", "score of the current run", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS),
) {
    private val position = hud(
        "position", "Score HUD", HudBounds(x = 8f, y = 8f, anchor = HudAnchor.TOP_LEFT),
        listOf("Floor: F7", "Score: 298/300", "Skill: 98", "Explore: 95", "Speed: 100", "Bonus: 5",
            "Secrets: 28 (87.5%)", "Crypts: 5/5", "Mimic: pending", "Prince: pending", "Bat: pending"),
    )
    private val showSplits = toggle("show_splits", "Show splits").describedAs("adds blood and boss times")
    private val paul = group(SCORE) { toggle("paul", "Paul +10").describedAs("turn on when pauls ezpz perk is active") }
    private val spirit = group(SCORE) { toggle("spirit", "Spirit Pet").describedAs("first death penalty is one less") }
    private val alertS = group(ALERTS) { toggle("alert_s", "270 S alert", true) }
    private val messageS = group(ALERTS) { text("message_s", "270 alert text", "270 score") }
    private val alertSPlus = group(ALERTS) { toggle("alert_s_plus", "300 S+ alert", true) }
    private val messageSPlus = group(ALERTS) { text("message_s_plus", "300 alert text", "300 score") }
    private val announce = group(ALERTS) { toggle("party_chat", "Announce in party chat") }

    private var run = -1
    private var alertedS = false
    private var alertedSPlus = false
    private var pendingAlert: String? = null
    private var titleTicks = 0

    init {
        HudManager.registerTextHud(this, position, linesProvider = ::hudLines)
        listen<ClientTickEvent>(GsmMod.events) {
            if (run != DungeonState.run) {
                run = DungeonState.run
                alertedS = false
                alertedSPlus = false
                pendingAlert = null
                titleTicks = 0
            }
            val score = currentScore()?.total ?: return@listen
            val newlyS = score >= 270 && !alertedS
            val newlySPlus = score >= 300 && !alertedSPlus
            if (newlyS) alertedS = true
            if (newlySPlus) alertedSPlus = true
            if (newlySPlus && alertSPlus.value) {
                pendingAlert = messageSPlus.value.trim().ifEmpty { "300 score" }
            } else if (newlyS && alertS.value) {
                pendingAlert = messageS.value.trim().ifEmpty { "270 score" }
            }
            if (titleTicks > 0) titleTicks--
            if (titleTicks == 0) {
                val message = pendingAlert ?: return@listen
                pendingAlert = null
                ClientFeedback.sendTitle(message, fadeIn = 5, stay = 20, fadeOut = 5)
                ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
                if (announce.value) ClientFeedback.sendPartyChat(message)
                titleTicks = 30
            }
        }
    }

    override fun onDisable() {
        pendingAlert = null
        titleTicks = 0
    }

    internal fun currentScore(progress: DungeonProgress? = DungeonState.progress): CalculatedScore? =
        progress?.let { DungeonScoreCalculator.calculate(it, paul.value, spirit.value) }

    private fun hudLines(): List<String> {
        val progress = DungeonState.progress ?: return emptyList()
        val score = currentScore(progress) ?: return emptyList()
        val secrets = buildList {
            DungeonState.secretsFound?.let { add(it.toString()) }
            if (DungeonState.secretsKnown) {
                val percent = progress.secretsPercent.toString().removeSuffix(".0") + "%"
                add(if (isEmpty()) percent else "($percent)")
            }
        }.joinToString(" ").ifEmpty { "—" }
        val goal = if (score.total < 270) 270 else 300
        val mimic = when {
            !progress.floor.hasMimic -> "—"
            progress.mimicKilled -> "killed"
            else -> "pending"
        }
        val prince = if (progress.princeKilled) "killed" else "pending"
        val bat = if (progress.batKilled) "killed" else "pending"
        return listOf(
            "Floor: ${progress.floor.name}",
            "Score: ${score.total}/$goal",
            "Skill: ${score.skill}",
            "Explore: ${score.explore}",
            "Speed: ${score.speed}",
            "Bonus: ${score.bonus}",
            "Secrets: $secrets",
            "Crypts: ${progress.crypts}/5",
            "Mimic: $mimic",
            "Prince: $prince",
            "Bat: $bat",
        ) + if (showSplits.value) DungeonSplit.entries.mapNotNull { split ->
            DungeonState.splits[split]?.let { "${split.label}: ${formatDuration(it * 1000L)}" }
        } else emptyList()
    }

    private const val SCORE = "Score"
    private const val ALERTS = "Alerts"
}
