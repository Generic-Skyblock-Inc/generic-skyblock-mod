package dev.gsm.features.dungeons

import dev.gsm.features.dungeons.score.ScoreSecrets
import dev.gsm.ui.skija.UiTheme
import kotlin.math.roundToInt

internal enum class FooterItem(val label: String) {
    SCORE("Score"), SECRETS("Secrets"), CRYPTS("Crypts"), DEATHS("Deaths"), BONUSES("Bonuses"),
}

internal enum class FooterSecrets(val label: String) {
    TOTAL("Found / Total"), NEEDED("Found / Needed"),
}

internal data class FooterState(
    val progress: DungeonProgress?,
    val score: Int?,
    val secretsFound: Int?,
    val secretsKnown: Boolean,
    val secretGoal: Int? = null,
)

internal data class FooterSegment(val text: String, val color: Int)

internal data class FooterMark(val letter: String, val done: Boolean)

internal data class MapFooter(val segments: List<FooterSegment>, val marks: List<FooterMark>)

internal object DungeonMapFooter {
    const val GOLD = 0xFFFFD15C.toInt()
    const val GREEN = 0xFF7CFF8A.toInt()
    const val YELLOW = 0xFFFFDD55.toInt()
    const val RED = 0xFFFF6B6B.toInt()
    const val SEPARATOR = "   "

    fun build(items: Set<String>, state: FooterState): MapFooter? {
        val shown = FooterItem.entries.filter { it.label in items }
        if (shown.isEmpty()) return null
        val marks = if (FooterItem.BONUSES in shown) marks(state.progress) else emptyList()
        val counts = shown - FooterItem.BONUSES
        val progress = state.progress
            ?: return MapFooter(listOf(FooterSegment(counts.joinToString(SEPARATOR) { "${prefix(it)} -" }, UiTheme.secondary)), marks)
        val values = counts.mapNotNull { item -> count(item, progress, state)?.let { prefix(item) to it } }
        val segments = values.flatMapIndexed { index, (prefix, value) ->
            listOf(FooterSegment("${if (index == 0) "" else SEPARATOR}$prefix ", UiTheme.muted), value)
        }
        return MapFooter(segments, marks)
    }

    private fun prefix(item: FooterItem): String = if (item == FooterItem.SCORE) item.label else item.label.take(1)

    private fun count(item: FooterItem, progress: DungeonProgress, state: FooterState): FooterSegment? = when (item) {
        FooterItem.SCORE -> FooterSegment(state.score?.toString() ?: "-", scoreColor(state.score))
        FooterItem.SECRETS -> secrets(progress, state)
        FooterItem.CRYPTS -> FooterSegment(progress.crypts.toString(), when {
            progress.crypts >= 5 -> GREEN
            progress.crypts > 0 -> YELLOW
            else -> RED
        })
        FooterItem.DEATHS -> FooterSegment(progress.deaths.toString(), when (progress.deaths) {
            0 -> GREEN
            1 -> YELLOW
            else -> RED
        })
        FooterItem.BONUSES -> null
    }

    private fun scoreColor(total: Int?): Int = when {
        total == null -> UiTheme.secondary
        total >= 300 -> GOLD
        total >= 270 -> GREEN
        total >= 230 -> YELLOW
        else -> RED
    }

    private fun secrets(progress: DungeonProgress, state: FooterState): FooterSegment {
        val found = state.secretsFound
        val goal = state.secretGoal ?: found?.takeIf { state.secretsKnown }?.let { ScoreSecrets.totalSecrets(it, progress.secretsPercent) }
        val text = when {
            found != null && goal != null -> "$found/$goal"
            found != null -> found.toString()
            state.secretsKnown -> "${progress.secretsPercent.roundToInt()}%"
            else -> "-"
        }
        val enough = if (found != null && state.secretGoal != null) found >= state.secretGoal
            else progress.secretsPercent >= progress.floor.secretRequirement
        val color = when {
            !state.secretsKnown && found == null -> UiTheme.secondary
            enough -> GREEN
            progress.secretsPercent > 0.0 || (found != null && found > 0) -> YELLOW
            else -> RED
        }
        return FooterSegment(text, color)
    }

    private fun marks(progress: DungeonProgress?): List<FooterMark> = buildList {
        if (progress?.floor?.hasMimic != false) add(FooterMark("M", progress?.mimicKilled == true))
        add(FooterMark("P", progress?.princeKilled == true))
        add(FooterMark("B", progress?.batKilled == true))
    }
}
