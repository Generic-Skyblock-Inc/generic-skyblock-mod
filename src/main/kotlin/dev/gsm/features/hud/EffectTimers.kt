package dev.gsm.features.hud

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.LegacyText
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import dev.gsm.util.sumDurationTokens
import java.util.Locale

@GsmFeature
internal object EffectTimers : Feature("effect_timers", "Effect Timers", "active effects from the tab list", Category.HUD) {
    private val display = hud("hud", "Effect Timers", HudBounds(x = -8f, y = 56f, anchor = HudAnchor.TOP_RIGHT),
        listOf("Haste III: 2:41", "God Potion: 23:59:10"))
    private val maxEffects = slider("max_effects", "Max Effects", 8.0, 1.0..20.0)
    private val book = EffectBook()

    init {
        listen<TabListUpdateEvent>(GsmMod.events) { event ->
            if (!GsmMod.skyBlock.inSkyBlock) {
                book.reset()
                return@listen
            }
            val parsed = EffectTabParser.parse(event.styledLines)
            if (parsed == null) book.reset() else book.update(parsed, nowMs())
        }
        GsmMod.events.subscribe<WorldChangeEvent> { book.reset() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { book.reset() }
        HudManager.registerLineHud(this, display, preview = ::previewLines) {
            if (!GsmMod.skyBlock.inSkyBlock) return@registerLineHud emptyList()
            book.remaining(nowMs()).take(maxEffects.value.toInt()).map { (effect, remaining) ->
                effectLine(effect.label, EffectTabParser.formatClock(remaining), effect.color)
            }
        }
    }

    private fun previewLines(): List<HudLine> = listOf(
        effectLine("Haste III", "2:41", HudText.YELLOW), effectLine("God Potion", "23:59:10", HudText.RED),
    )

    private fun effectLine(label: String, remaining: String, color: Int?): HudLine =
        HudLine(listOf(HudSpan("$label: ", color ?: HudText.LABEL), HudSpan(remaining, HudText.AQUA)))

    override fun onEnable() {
        if (GsmMod.skyBlock.inSkyBlock) {
            val parsed = EffectTabParser.parse(GsmMod.skyBlock.styledTabLines)
            if (parsed == null) book.reset() else book.update(parsed, nowMs())
        }
    }

    override fun onDisable() = book.reset()
}

internal data class TabEffect(val name: String, val level: String?, val remainingMs: Long, val color: Int? = null) {
    val label: String get() = listOfNotNull(name, level).joinToString(" ")
}

internal object EffectTabParser {
    private const val GOD_POTION = "God Potion"
    private val header = Regex("""^Active Effects(?:: \(\d+\))?:?$""")
    private const val CLOCK = """\d{1,2}(?::\d{2}){1,2}"""
    private const val UNITS = """(?i:(?:\d+\s*(?:days?|hours?|minutes?|mins?|seconds?|secs?|[dhms])\b\s*)+)"""
    private val godPotion = Regex("""^You have a God Potion active!\s*($CLOCK|$UNITS)$""")
    private val effectCount = Regex("""^You have \d+ active effects?\b.*$""")
    private val noEffects = Regex("""^No (?:active )?effects(?: active)?!?\.?$""")
    private val effect = Regex("""^([A-Za-z][A-Za-z' -]*?)(?: ([IVXLC]+|\d+))?:? ($CLOCK|$UNITS)$""")
    private val unitPart = Regex("""(\d+)\s*([a-z]+)""", RegexOption.IGNORE_CASE)

    fun parse(tabLines: List<String>): List<TabEffect>? {
        val lines = tabLines.map { stripFormatting(it).trim() }
        val start = lines.indexOfFirst(header::matches)
        if (start < 0) return null
        val effects = mutableListOf<TabEffect>()
        for (index in start + 1..lines.lastIndex) {
            val line = lines[index]
            if (line.isEmpty() || noEffects.matches(line)) break
            if (effectCount.matches(line)) continue
            godPotion.matchEntire(line)?.let { match ->
                durationMillis(match.groupValues[1])?.let { effects += TabEffect(GOD_POTION, null, it) }
                continue
            }
            val match = effect.matchEntire(line) ?: break
            val remaining = durationMillis(match.groupValues[3]) ?: break
            val indent = stripFormatting(tabLines[index]).indexOfFirst { !it.isWhitespace() }
            effects += TabEffect(match.groupValues[1], match.groupValues[2].ifEmpty { null }, remaining, LegacyText.colorAt(tabLines[index], indent))
        }
        return effects
    }

    private fun durationMillis(text: String): Long? =
        if (':' in text) clockMillis(text) else sumDurationTokens(unitPart.findAll(text.trim()))

    fun clockMillis(text: String): Long? {
        val parts = text.split(':').map { it.toLongOrNull() ?: return null }
        if (parts.size !in 2..3 || parts.drop(1).any { it >= 60 }) return null
        return parts.fold(0L) { total, part -> total * 60 + part } * 1000
    }

    fun formatClock(millis: Long): String {
        val total = (millis.coerceAtLeast(0) + 999) / 1000
        val hours = total / 3600
        val minutes = total % 3600 / 60
        val seconds = total % 60
        return if (hours > 0) String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
        else String.format(Locale.ROOT, "%d:%02d", minutes, seconds)
    }
}

internal class EffectBook {
    private var effects = emptyList<TabEffect>()
    private var observedAt = 0L

    fun update(current: List<TabEffect>, now: Long) {
        effects = current
        observedAt = now
    }

    fun remaining(now: Long): List<Pair<TabEffect, Long>> {
        val elapsed = now - observedAt
        return effects.map { it to it.remainingMs - elapsed }.filter { it.second > 0 }.sortedBy { it.second }
    }

    fun reset() {
        effects = emptyList()
        observedAt = 0L
    }
}
