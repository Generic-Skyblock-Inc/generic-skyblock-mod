package dev.gsm.features.hud

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.features.general.profileviewer.ProfileIcons
import dev.gsm.features.general.profileviewer.Skill
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudRect
import dev.gsm.ui.hud.HudSize
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.skija.UiTheme
import dev.gsm.ui.skija.roundedFill
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.ShortTimeUnit
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.formatCoins
import dev.gsm.util.formatShortDuration
import dev.gsm.util.hourlyRate
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.network.chat.Component
import net.minecraft.util.ARGB
import net.minecraft.world.item.ItemStack
import java.util.EnumMap
import java.util.Locale

@GsmFeature
internal object SkillProgress : Feature("skill_progress", "Skill Progress", "skill xp rate from the actionbar", Category.HUD) {
    private val showHud = toggle("show_hud", "Skill Progress HUD", true)
    private val display = hud("hud", "Skill Progress", HudBounds(x = 0f, y = 28f, anchor = HudAnchor.TOP_CENTER),
        listOf("Mining 45.2%", "XP/h: 1.2M", "Level up: 14m", "Session: 120K"), toggle = showHud)
    private val showEta = group("Display") { toggle("show_eta", "Show Time to Level", true, visibleWhen = { showHud.value }) }
    private val showSession = group("Display") { toggle("show_session", "Show Session XP", true, visibleWhen = { showHud.value }) }
    private val showIcon = group("Display") { toggle("show_icon", "Skill Icon", visibleWhen = { showHud.value }) }
    private val skillColor = group("Display") {
        color("skill_color", "Skill Color", HudText.DARK_AQUA, visibleWhen = { showHud.value }, alpha = false)
    }
    private val hideAfter = group("Display") {
        stepper("hide_after", "Hide After", DEFAULT_HIDE_SECONDS, 5.0..300.0, 5.0, visibleWhen = { showHud.value }) { "${it.toInt()}s" }
    }
    private val hideInActionBar = group("Action Bar") { toggle("hide_action_bar_xp", "Hide Skill XP") }
    private val skyBlockXpInChat = group("SkyBlock XP") { toggle("skyblock_xp_chat", "SkyBlock XP in Chat", true) }
    private val tracker = SkillRateTracker(IDLE_MS)
    private val skyBlockXp = SkyBlockXpRelay(SKYBLOCK_XP_REPEAT_MS)
    private val icons = EnumMap<Skill, ItemStack>(Skill::class.java)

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
        HudManager.registerCustomHud(this, display) { preview ->
            if (preview) return@registerCustomHud content(PREVIEW_SKILL.label, previewLines())
            if (!GsmMod.skyBlock.inSkyBlock) return@registerCustomHud null
            tracker.activeLatest(nowMs(), (hideAfter.value * 1000).toLong())?.let { content(it.skill, lines(it)) }
        }
    }

    override fun onDisable() = tracker.reset()

    @JvmStatic
    fun withoutSkillXp(message: Component): Component {
        if (!enabled || !hideInActionBar.value || !GsmMod.skyBlock.inSkyBlock) return message
        return message.withoutSegments(SkillXpParser::isSkillXp)
    }

    private fun content(skillName: String, lines: List<HudLine>): HudContent {
        val skill = Skill.entries.firstOrNull { it.label == skillName }
        if (!showIcon.value || skill == null) return HudContent(lines)
        val icon = icons.getOrPut(skill) { ProfileIcons.skill(skill, null) }
        val font = Minecraft.getInstance().font
        val style = HudManager.style()
        val textWidth = lines.maxOf { line -> line.spans.sumOf { font.width(style.component(it.text)) } }
        val textHeight = lines.size * HudText.LINE_HEIGHT - 1
        val size = HudSize(
            (TEXT_LEFT + textWidth + HudText.PADDING).toFloat(), (maxOf(textHeight, ICON_SIZE) + HudText.PADDING * 2).toFloat(),
        )
        return HudContent(lines, size) { graphics, rect, scale, dimmed -> drawWithIcon(graphics, rect, scale, dimmed, icon, lines, size) }
    }

    private fun drawWithIcon(
        graphics: GuiGraphicsExtractor, rect: HudRect, scale: Float, dimmed: Boolean, icon: ItemStack, lines: List<HudLine>, size: HudSize,
    ) {
        val font = Minecraft.getInstance().font
        val style = HudManager.style()
        val height = size.height.toInt()
        val pose = graphics.pose()
        pose.pushMatrix()
        try {
            pose.translate(rect.x, rect.y)
            pose.scale(scale, scale)
            if (!dimmed) graphics.roundedFill(0, 0, size.width.toInt(), height, style.background)
            graphics.item(icon, HudText.PADDING, (height - ICON_SIZE) / 2)
            val top = (height - (lines.size * HudText.LINE_HEIGHT - 1)) / 2
            lines.forEachIndexed { index, line ->
                var x = TEXT_LEFT
                for (span in line.spans) {
                    val text = style.component(span.text)
                    val readable = UiTheme.readable(span.color)
                    val color = if (dimmed) ColorUtil.withAlpha(readable, DIMMED_ALPHA) else readable
                    graphics.text(font, text, x, top + index * HudText.LINE_HEIGHT, color, style.shadow)
                    x += font.width(text)
                }
            }
        } finally {
            pose.popMatrix()
        }
    }

    private fun lines(skill: SkillRateTracker.Session): List<HudLine> = buildList {
        add(skillLine(skill.skill, skill.progressPercent?.let(::formatPercent)))
        add(rateLine(skill.xpPerHour()?.let(::formatCoins)))
        if (showEta.value) skill.millisToLevel()?.let { add(levelUpLine(formatEta(it))) }
        if (showSession.value) add(HudText.line("Session", formatCoins(skill.gained)))
    }

    private fun previewLines(): List<HudLine> = listOf(
        skillLine(PREVIEW_SKILL.label, "45.2%"),
        rateLine("1.2M"),
        levelUpLine("14m"),
        HudText.line("Session", "120K"),
    )

    private fun skillLine(name: String, percent: String?): HudLine = HudLine(listOfNotNull(
        HudSpan(name, ARGB.opaque(skillColor.value)),
        percent?.let { HudSpan(" $it", HudText.VALUE) },
    ))

    private fun rateLine(xpPerHour: String?): HudLine =
        if (xpPerHour == null) HudText.line("XP/h", "...", HudText.MUTED) else HudText.line("XP/h", xpPerHour, HudText.GOOD)

    private fun levelUpLine(eta: String): HudLine = HudText.line("Level up", eta, HudText.AQUA)

    private fun formatPercent(percent: Double): String = String.format(Locale.ROOT, "%.1f%%", percent)

    private fun formatEta(millis: Long): String {
        if (millis < 60_000) return "<1m"
        return formatShortDuration(millis / 1000, ShortTimeUnit.HOURS, ShortTimeUnit.MINUTES)
    }

    private const val IDLE_MS = 60_000L
    private const val DEFAULT_HIDE_SECONDS = 60.0
    private const val ICON_SIZE = 16
    private const val TEXT_LEFT = HudText.PADDING * 2 + ICON_SIZE
    private const val DIMMED_ALPHA = 0x55
    private val PREVIEW_SKILL = Skill.MINING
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

    fun isSkillXp(segment: String): Boolean = gain.matches(stripFormatting(segment).trim())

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

    fun activeLatest(now: Long, shownMs: Long = idleMs): Session? = latest?.takeIf { it.isActive(now, shownMs) }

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
