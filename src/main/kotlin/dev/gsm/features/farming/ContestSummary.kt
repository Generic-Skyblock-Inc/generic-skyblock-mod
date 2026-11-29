package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.event.ScoreboardUpdateEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.features.farming.GardenSuiteLogic.Crop
import dev.gsm.features.farming.GardenSuiteLogic.JacobContest
import dev.gsm.features.farming.GardenSuiteLogic.JacobMedal
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs
import java.text.NumberFormat
import java.util.Locale

internal object ContestSummary : Feature(
    "jacob_contest_summary", "Jacob Contest Summary", "sums up your jacob contest when it ends", Category.FARMING,
) {
    private val chatSummary = toggle("chat_summary", "Chat summary", true)
    private val popup = toggle("popup", "Popup", true)
    private val tracker = ContestSummaryTracker()
    private val numbers = NumberFormat.getNumberInstance(Locale.US).apply { maximumFractionDigits = 2 }

    init {
        listen<ScoreboardUpdateEvent>(GsmMod.events) { event ->
            if (!GsmMod.skyBlock.inSkyBlock) return@listen
            tracker.observe(GardenSuiteLogic.jacobContest(event.lines), nowMs())?.let(::report)
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { tracker.reset() }
    }

    override fun onDisable() = tracker.reset()

    private fun report(summary: ContestSummaryTracker.Summary) {
        val medal = summary.medal?.let(::medalText) ?: "No medal"
        val collected = numbers.format(summary.collected)
        if (chatSummary.value) {
            ClientFeedback.sendClientMessage("${summary.crop.displayName} contest ended")
            ClientFeedback.sendClientMessage("Collected: $collected")
            ClientFeedback.sendClientMessage("Medal: $medal")
            ClientFeedback.sendClientMessage(
                "Farmed for ${formatDuration(summary.farmedMillis)} · ${numbers.format(summary.perSecond)} crops/s",
            )
        }
        if (popup.value) PopupManager.toast("${summary.crop.displayName} Contest", "$collected collected · $medal")
    }

    private fun medalText(medal: JacobMedal): String = buildString {
        append(medal.name)
        medal.percentile?.let { append(" (top ${numbers.format(it)}%)") }
    }
}

internal class ContestSummaryTracker {
    data class Summary(val crop: Crop, val collected: Long, val medal: JacobMedal?, val farmedMillis: Long) {
        val perSecond: Double get() = if (farmedMillis < 1_000) 0.0 else collected * 1_000.0 / farmedMillis
    }

    private class Running(val crop: Crop, var endsAt: Long?) {
        var collected = 0L
        var medal: JacobMedal? = null
        var firstGainAt: Long? = null
        var lastGainAt: Long? = null
    }

    private var running: Running? = null

    fun observe(contest: JacobContest?, now: Long): Summary? {
        val current = running
        if (contest == null) {
            if (current == null) return null
            val endsAt = current.endsAt ?: return null
            if (now + END_TOLERANCE_MILLIS < endsAt) return null
            running = null
            return summary(current)
        }
        val endsAt = contest.timeLeftMillis?.let { now + it }
        val continuing = current?.takeIf { it.crop == contest.crop && !restarted(it.endsAt, endsAt) }
        val finished = if (current != null && continuing == null) summary(current) else null
        val active = continuing ?: Running(contest.crop, endsAt).also { running = it }
        if (endsAt != null) active.endsAt = endsAt
        contest.medal?.let { active.medal = it }
        contest.collected?.let { collected ->
            if (collected > active.collected) {
                if (active.firstGainAt == null) active.firstGainAt = now
                active.lastGainAt = now
                active.collected = collected
            }
        }
        return finished
    }

    fun reset() {
        running = null
    }

    private fun restarted(previousEnd: Long?, nextEnd: Long?): Boolean =
        previousEnd != null && nextEnd != null && nextEnd > previousEnd + END_TOLERANCE_MILLIS

    private fun summary(contest: Running): Summary? {
        if (contest.collected <= 0) return null
        val farmed = (contest.lastGainAt ?: 0L) - (contest.firstGainAt ?: 0L)
        return Summary(contest.crop, contest.collected, contest.medal, farmed.coerceAtLeast(0))
    }

    private companion object {
        const val END_TOLERANCE_MILLIS = 30_000L
    }
}
