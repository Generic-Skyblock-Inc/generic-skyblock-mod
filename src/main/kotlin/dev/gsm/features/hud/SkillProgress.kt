package dev.gsm.features.hud

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ShortTimeUnit
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.formatCoins
import dev.gsm.util.formatShortDuration
import dev.gsm.util.hourlyRate
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import java.util.Locale

@GsmFeature
internal object SkillProgress : Feature("skill_progress", "Skill Progress", "skill xp rate from the actionbar", Category.HUD) {
    private val showHud = toggle("show_hud", "Skill Progress HUD", true)
    private val display = hud("hud", "Skill Progress", HudBounds(x = 0f, y = 28f, anchor = HudAnchor.TOP_CENTER),
        listOf("mining 45.2%", "xp/h: 1.2M", "level up: 14m", "session: 120K"), toggle = showHud)
    private val showEta = group("Display") { toggle("show_eta", "Show Time to Level", true, visibleWhen = { showHud.value }) }
    private val showSession = group("Display") { toggle("show_session", "Show Session XP", true, visibleWhen = { showHud.value }) }
    private val skyBlockXpInChat = group("SkyBlock XP") { toggle("skyblock_xp_chat", "SkyBlock XP in Chat", true) }
    private val tracker = SkillRateTracker(IDLE_MS)
    private val skyBlockXp = SkyBlockXpRelay(SKYBLOCK_XP_REPEAT_MS)

    init {
        action("reset", "Reset Session") { tracker.reset() }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar) return@listen
            val now = nowMs()
            SkillXpParser.parse(event.plain)?.let { tracker.record(it, now) }
            if (skyBlockXpInChat.value) {
                skyBlockXp.next(event.plain, now)?.let { ClientFeedback.sendClientMessage("+${it.amount} skyblock xp, ${it.reason}") }
            }
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { tracker.reset() }
        HudManager.registerLineHud(this, display, preview = ::previewLines) {
            if (!GsmMod.skyBlock.inSkyBlock) return@registerLineHud emptyList()
            val skill = tracker.activeLatest(nowMs()) ?: return@registerLineHud emptyList()
            lines(skill)
        }
    }

    override fun onDisable() = tracker.reset()

    private fun lines(skill: SkillRateTracker.Session): List<HudLine> = buildList {
        add(skillLine(skill.skill.lowercase(Locale.ROOT), skill.progressPercent?.let(::formatPercent)))
        add(rateLine(skill.xpPerHour()?.let(::formatCoins)))
        if (showEta.value) skill.millisToLevel()?.let { add(levelUpLine(formatEta(it))) }
        if (showSession.value) add(HudText.line("session", formatCoins(skill.gained)))
    }

    private fun previewLines(): List<HudLine> = listOf(
        skillLine("mining", "45.2%"),
        rateLine("1.2M"),
        levelUpLine("14m"),
        HudText.line("session", "120K"),
    )

    private fun skillLine(name: String, percent: String?): HudLine = HudLine(listOfNotNull(
        HudSpan(name, SKILL_COLOR),
        percent?.let { HudSpan(" $it", HudText.VALUE) },
    ))

    private fun rateLine(xpPerHour: String?): HudLine =
        if (xpPerHour == null) HudText.line("xp/h", "...", HudText.MUTED) else HudText.line("xp/h", xpPerHour, HudText.GOOD)

    private fun levelUpLine(eta: String): HudLine = HudText.line("level up", eta, HudText.AQUA)

    private fun formatPercent(percent: Double): String = String.format(Locale.ROOT, "%.1f%%", percent)

    private fun formatEta(millis: Long): String {
        if (millis < 60_000) return "<1m"
        return formatShortDuration(millis / 1000, ShortTimeUnit.HOURS, ShortTimeUnit.MINUTES)
    }

    private const val IDLE_MS = 60_000L
    private const val SKILL_COLOR = 0xFF00AAAA.toInt()
    private const val SKYBLOCK_XP_REPEAT_MS = 5_000L
}

internal object SkillXpParser {
    data class Gain(val skill: String, val gained: Double, val current: Double?, val needed: Double?, val percent: Double?) {
        val progressPercent: Double?
            get() = percent ?: if (current != null && needed != null && needed > 0) current / needed * 100 else null
    }

    private val gain = Regex(
        """\+([\d,.]+) ([A-Z][a-z]+(?: [A-Z][a-z]+)?) \((?:([\d,.]+)/([\d,.]+[kKmMbB]?)|([\d,.]+)%)\)""",
    )

    fun parse(actionbar: String): Gain? {
        val match = gain.find(stripFormatting(actionbar)) ?: return null
        val (gained, skill, current, needed, percent) = match.destructured
        return Gain(
            skill = skill,
            gained = SkyBlockNumbers.parseGroupedDouble(gained) ?: return null,
            current = current.takeIf(String::isNotEmpty)?.let(SkyBlockNumbers::parseGroupedDouble),
            needed = needed.takeIf(String::isNotEmpty)?.let(SkyBlockNumbers::parseCompactNumber),
            percent = percent.takeIf(String::isNotEmpty)?.let(SkyBlockNumbers::parseGroupedDouble),
        )
    }
}

internal class SkillRateTracker(private val idleMs: Long) {
    class Session(val skill: String) {
        var gained = 0.0
            private set
        var progressPercent: Double? = null
            private set
        private var remaining: Double? = null
        private var activeMs = 0L
        private var lastGainAt: Long? = null
        private var rateGained = 0.0
        private var lastGain: SkillXpParser.Gain? = null
        private var lastSeenAt = 0L

        internal fun record(gain: SkillXpParser.Gain, now: Long, idleMs: Long) {
            val repeated = gain == lastGain && now - lastSeenAt < REPEAT_MS
            lastSeenAt = now
            if (repeated) return
            lastGain = gain
            lastGainAt?.let { previous ->
                activeMs += (now - previous).coerceIn(0, idleMs)
                rateGained += gain.gained
            }
            lastGainAt = now
            gained += gain.gained
            progressPercent = gain.progressPercent
            remaining = if (gain.current != null && gain.needed != null) (gain.needed - gain.current).coerceAtLeast(0.0) else null
        }

        fun isActive(now: Long, idleMs: Long): Boolean = lastGainAt?.let { now - it in 0 until idleMs } == true

        fun xpPerHour(): Double? = if (rateGained <= 0) null else hourlyRate(rateGained, activeMs)

        fun millisToLevel(): Long? {
            val left = remaining ?: return null
            val rate = xpPerHour() ?: return null
            return (left / rate * HOUR_MS).toLong()
        }

        private companion object {
            const val HOUR_MS = 3_600_000.0
            const val REPEAT_MS = 4_000L
        }
    }

    private val sessions = mutableMapOf<String, Session>()
    var latest: Session? = null
        private set

    fun activeLatest(now: Long): Session? = latest?.takeIf { it.isActive(now, idleMs) }

    fun record(gain: SkillXpParser.Gain, now: Long) {
        val session = sessions.getOrPut(gain.skill) { Session(gain.skill) }
        session.record(gain, now, idleMs)
        latest = session
    }

    fun reset() {
        sessions.clear()
        latest = null
    }
}

internal class SkyBlockXpRelay(private val repeatMs: Long) {
    data class Gain(val amount: Int, val reason: String)

    private val pattern = Regex("""\+(\d+) SkyBlock XP \(([^()]+)\)""")
    private var previous: String? = null
    private var previousAt = 0L

    fun next(actionbar: String, now: Long): Gain? {
        val match = pattern.find(stripFormatting(actionbar)) ?: return null
        val text = match.value
        val repeated = text == previous && now - previousAt < repeatMs
        previousAt = now
        previous = text
        if (repeated) return null
        return Gain(match.groupValues[1].toIntOrNull() ?: return null, match.groupValues[2])
    }
}
