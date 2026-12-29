package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ScoreboardUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.farming.GardenSuiteLogic.Crop
import dev.gsm.features.farming.GardenSuiteLogic.JacobContest
import dev.gsm.features.farming.GardenSuiteLogic.JacobMedal
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.formatDecimal
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting

@GsmFeature
internal object ContestSummary : Feature(
    "jacob_contest_summary", "Jacob Contest Summary", "contest results and personal bests", Category.FARMING, defaultEnabled = true,
) {
    private val chatSummary = toggle("chat_summary", "Chat Summary", true)
    private val popup = toggle("popup", "Popup", true)
    private val personalBest = toggle("personal_best", "Personal Best Gain", true)
    private val tracker = ContestSummaryTracker()
    private val personalBests = PersonalBestTracker()

    init {
        listen<ScoreboardUpdateEvent>(GsmMod.events) { event ->
            if (GsmMod.skyBlock.island != SkyBlockIsland.GARDEN) return@listen
            tracker.observe(GardenSuiteLogic.jacobContest(event.lines), nowMs())?.let(::report)
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!personalBest.value || event.actionbar) return@listen
            val gain = personalBests.observe(event.plain) ?: return@listen
            ClientFeedback.sendClientMessage(personalBestText(gain))
        }
        listen<ClientTickEvent>(GsmMod.events) {
            val gain = personalBests.poll(nowMs()) ?: return@listen
            if (personalBest.value) ClientFeedback.sendClientMessage(personalBestText(gain))
        }
        GsmMod.events.subscribe<WorldChangeEvent> {
            tracker.reset()
            personalBests.reset()
        }
    }

    override fun onEnable() {
        if (!GsmMod.skyBlock.inSkyBlock || GsmMod.skyBlock.island != SkyBlockIsland.GARDEN) return
        tracker.observe(GardenSuiteLogic.jacobContest(GsmMod.skyBlock.scoreboardLines), nowMs())?.let(::report)
    }

    override fun onDisable() {
        tracker.reset()
        personalBests.reset()
    }

    private fun personalBestText(gain: PersonalBestTracker.Gain): String = buildString {
        append("new ${gain.crop.displayName.lowercase()} pb: +${formatDecimal(gain.collected - gain.previous, 2)} over ${formatDecimal(gain.previous, 2)}")
        val fortune = gain.fortune ?: return@buildString
        val increment = GardenRepo.data?.personalBestIncrements?.get(gain.crop)?.takeIf { it > 0 } ?: return@buildString
        val previousFortune = gain.previous / (increment * 100.0)
        val fortuneGain = fortune - previousFortune
        if (fortuneGain > 0) append(", +${formatDecimal(fortuneGain, 2)} ${gain.crop.displayName.lowercase()} fortune")
    }

    private fun report(summary: ContestSummaryTracker.Summary) {
        val medal = summary.medal?.let(::medalText) ?: "No medal"
        val collected = formatDecimal(summary.collected, 2)
        if (chatSummary.value) {
            val crop = summary.crop.displayName.lowercase()
            ClientFeedback.sendClientMessage("$crop contest: $collected collected, ${medal.lowercase()}")
            if (summary.farmedMillis >= 1_000) {
                ClientFeedback.sendClientMessage("${formatDuration(summary.farmedMillis)} farmed, ${formatDecimal(summary.perSecond, 2)} crops/s")
            }
        }
        if (popup.value) PopupManager.toast("${summary.crop.displayName} contest", "$collected collected, $medal")
    }

    private fun medalText(medal: JacobMedal): String = buildString {
        append(medal.name)
        medal.percentile?.let { append(" (top ${formatDecimal(it, 2)}%)") }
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
        when {
            contest.medal != null -> active.medal = contest.medal
            contest.nextMedal?.name == "Bronze" -> active.medal = null
        }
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

internal class PersonalBestTracker {
    data class Gain(val crop: Crop, val collected: Long, val previous: Long, val fortune: Double?)

    private var crop: Crop? = null
    private var resultAt = 0L
    private var collected: Long? = null
    private var previous: Long? = null
    private var previousAt = 0L

    fun observe(raw: String, now: Long = nowMs()): Gain? {
        val text = stripFormatting(raw).trim()
        result.matchEntire(text)?.let {
            reset()
            crop = GardenSuiteLogic.cropByName(it.groupValues[1])
            resultAt = now
            return null
        }
        newBest.matchEntire(text)?.let {
            if (now - resultAt > 30_000) crop = null
            collected = SkyBlockNumbers.parseGroupedLong(it.groupValues[1])
            previous = null
            return null
        }
        oldBest.matchEntire(text)?.let {
            if (collected == null) return null
            previousAt = now
            previous = SkyBlockNumbers.parseGroupedLong(it.groupValues[1])
            return null
        }
        val perk = perk.matchEntire(text) ?: return null
        val crop = GardenSuiteLogic.cropByName(perk.groupValues[2]) ?: return null
        val fortune = perk.groupValues[1].toDoubleOrNull() ?: return null
        if (this.crop != null && this.crop != crop) return null
        return finish(crop, fortune)
    }

    fun poll(now: Long): Gain? {
        if (previous == null || now - previousAt < 5_000) return null
        return finish(crop, null)
    }

    private fun finish(crop: Crop?, fortune: Double?): Gain? {
        val gain = crop?.let { Gain(it, collected ?: return null, previous ?: return null, fortune) }
        reset()
        return gain
    }

    fun reset() {
        crop = null
        collected = null
        previous = null
    }

    private companion object {
        val result = Regex("""^\[NPC] Jacob: You (?:placed in the [A-Z]+ bracket|didn't earn a medal, but you may claim a participation reward) in the (.+) Contest!$""")
        val newBest = Regex("""^\[NPC] Jacob: You collected ([\d,]+) items! PERSONAL BEST!$""")
        val oldBest = Regex("""^\[NPC] Jacob: Your previous Personal Best was ([\d,]+)\.$""")
        val perk = Regex("""^\[NPC] Jacob: Your Personal Bests perk is now granting you \+([\d.]+)\W? ?(.+?) Fortune!$""")
    }
}
