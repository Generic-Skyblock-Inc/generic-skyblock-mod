package dev.gsm.features.moves

import dev.gsm.core.config.ConfigMoves
import dev.gsm.core.config.ConfigMoves.ListedToggle
import dev.gsm.features.foraging.ShardMobHighlights.ShardMob

private val shardMobs = listOf(
    ListedToggle("highlight_hideonleaf", true, ShardMob.HIDEONLEAF.label),
    ListedToggle("highlight_shellwise", true, ShardMob.SHELLWISE.label),
    ListedToggle("highlight_coralot", true, ShardMob.CORALOT.label),
    ListedToggle("highlight_invisibug", true, ShardMob.INVISIBUG.label),
    ListedToggle("highlight_birries", true, ShardMob.BIRRIES.label),
    ListedToggle("highlight_hideonsun", true, ShardMob.HIDEONSUN.label),
    ListedToggle("highlight_blue_jay", true, ShardMob.BLUE_JAY.label),
    ListedToggle("highlight_cinderbat", true, ShardMob.CINDERBAT.label),
)

internal fun ConfigMoves.Builder.foragingMovesFrom0119() {
    fromLive("shard_mob_highlights", enabledByDefault = true) {
        ownTogglesToList("mobs", *shardMobs.toTypedArray())
        dropped(*shardMobs.map { it.id.removePrefix("highlight_") + "_color" }.toTypedArray())
    }
}
