package dev.gsm.features.events

import dev.gsm.core.repo.SkyHanniRepo
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.stripFormatting
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Duration
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset

internal object BingoCardLogic {
    const val TITLE = "Bingo Card"

    enum class GoalType { PERSONAL, COMMUNITY }

    enum class Difficulty(val label: String, val color: Int) {
        EASY("easy", 0x55FF55),
        MEDIUM("medium", 0xFFFF55),
        HARD("hard", 0xFF5555),
    }

    @Serializable
    data class Goal(
        val slot: Int,
        val name: String,
        val type: GoalType,
        val description: String,
        val done: Boolean,
        val hidden: Boolean = false,
        val communityTop: Double? = null,
    )

    @Serializable
    data class Card(val month: String, val goals: List<Goal>)

    @Serializable
    data class Cards(val profiles: Map<String, Card> = emptyMap())

    @Serializable
    data class Tip(
        val difficulty: String,
        val note: List<String> = emptyList(),
        val guide: List<String> = emptyList(),
        val found: String? = null,
    ) {
        val level: Difficulty? get() = Difficulty.entries.firstOrNull { it.name.equals(difficulty, ignoreCase = true) }
    }

    class Tips(private val entries: Map<String, Tip>) {
        fun forGoal(name: String, type: GoalType): Tip? = when (type) {
            GoalType.PERSONAL -> entries[name]
            GoalType.COMMUNITY -> entries.entries.firstOrNull { (key, _) -> name.startsWith(key.substringBefore(COMMUNITY_SUFFIX)) }?.value
        }
    }

    @Serializable
    private data class TipsJson(@SerialName("bingo_tips") val tips: Map<String, Tip> = emptyMap())

    private const val COMMUNITY_SUFFIX = " (Community Goal)"
    private const val MAX_DESCRIPTION = 48
    private val monthLead: Duration = Duration.ofDays(5)
    private val communityTop = Regex("""^Top (\d+(?:\.\d+)?)%$""")
    private val hiddenHint = Regex("""The next hint will unlock in .+""")
    private const val HIDDEN_COMMUNITY = "This goal will be revealed when it hits Tier IV."
    private val goalComplete = Regex("""^BINGO GOAL COMPLETE! (.+)$""")

    fun parseTips(content: String): Tips = Tips(SkyHanniRepo.json.decodeFromString<TipsJson>(content).tips)

    fun goal(slot: Int, rawName: String, rawLore: List<String>): Goal? {
        val lore = rawLore.map { stripFormatting(it).trim() }
        val type = when {
            lore.any { it.endsWith("Personal Goal") } -> GoalType.PERSONAL
            lore.any { it.endsWith("Community Goal") } -> GoalType.COMMUNITY
            else -> return null
        }
        val description = lore.drop(2).takeWhile(String::isNotEmpty).joinToString(" ")
        return Goal(
            slot = slot,
            name = stripFormatting(rawName).trim(),
            type = type,
            description = description,
            done = lore.any { "GOAL REACHED" in it },
            hidden = hiddenHint.containsMatchIn(description) || description == HIDDEN_COMMUNITY,
            communityTop = lore.firstNotNullOfOrNull { communityTop.matchEntire(it)?.groupValues?.get(1)?.toDoubleOrNull() },
        )
    }

    fun completedGoal(raw: String): String? = goalComplete.matchEntire(stripFormatting(raw).trim())?.groupValues?.get(1)

    fun markDone(card: Card, name: String): Card? {
        if (card.goals.none { it.type == GoalType.PERSONAL && it.name == name && !it.done }) return null
        return card.copy(goals = card.goals.map { if (it.type == GoalType.PERSONAL && it.name == name) it.copy(done = true) else it })
    }

    fun month(wallMs: Long): String = YearMonth.from(Instant.ofEpochMilli(wallMs).plus(monthLead).atOffset(ZoneOffset.UTC)).toString()

    fun hudLines(card: Card, tips: Tips?, showDone: Boolean): List<HudLine> {
        val personal = card.goals.filter { it.type == GoalType.PERSONAL }.sortedBy { it.slot }
        val community = card.goals.filter { it.type == GoalType.COMMUNITY }.sortedBy { it.slot }
        return buildList {
            if (personal.isNotEmpty()) {
                add(personalLine(personal.count { it.done }, personal.size))
                for (goal in personal) {
                    if (goal.done && !showDone) continue
                    add(if (goal.done) goalLine(goal.name, "done", HudText.GOOD) else summaryLine(goal, tips))
                }
            }
            if (community.isNotEmpty()) {
                add(COMMUNITY_LINE)
                for (goal in community) {
                    val top = goal.communityTop?.let { goalLine(goal.name, "top ${formatPercent(it)}%", HudText.AQUA) }
                        ?: summaryLine(goal, tips)
                    add(if (goal.done) HudLine(top.spans + HudSpan(", done", HudText.GOOD)) else top)
                }
            }
        }
    }

    val COMMUNITY_LINE = HudText.text("community", HudText.AQUA)

    fun personalLine(done: Int, total: Int): HudLine = HudText.line("personal", "$done/$total done", HudText.progressColor(done, total))

    fun goalLine(name: String, value: String, color: Int): HudLine = HudText.line(" $name", value, color)

    private fun summaryLine(goal: Goal, tips: Tips?): HudLine {
        val note = tips?.forGoal(goal.name, goal.type)?.note?.joinToString(" ")?.takeIf(String::isNotBlank)
        val text = note ?: if (goal.hidden) "hidden" else goal.description
        val shown = if (text.length > MAX_DESCRIPTION) text.take(MAX_DESCRIPTION - 1).trimEnd() + "…" else text
        return goalLine(goal.name, shown, if (note == null && goal.hidden) HudText.MUTED else HudText.VALUE)
    }

    private fun formatPercent(value: Double): String = value.toBigDecimal().stripTrailingZeros().toPlainString()
}
