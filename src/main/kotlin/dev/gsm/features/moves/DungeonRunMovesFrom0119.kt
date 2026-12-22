package dev.gsm.features.moves

import dev.gsm.core.config.ConfigMoves
import dev.gsm.core.config.ConfigMoves.ListedToggle
import dev.gsm.features.dungeons.DungeonHighlightTarget
import dev.gsm.features.dungeons.dungeonMapBackground
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

private const val RUN_SUMMARY = "run_summary"
private const val DUNGEON_MAP = "dungeon_map"

private val highlightTargets = listOf(
    ListedToggle("highlight_starred", true, DungeonHighlightTarget.STARRED.label),
    ListedToggle("highlight_minibosses", true, DungeonHighlightTarget.MINIBOSSES.label),
    ListedToggle("highlight_keys", true, DungeonHighlightTarget.KEYS.label),
    ListedToggle("highlight_bats", true, DungeonHighlightTarget.BATS.label),
    ListedToggle("highlight_skeleton_masters", false, DungeonHighlightTarget.SKELETON_MASTERS.label),
    ListedToggle("door_highlight", false, DungeonHighlightTarget.DOORS.label),
)

private val secretTypes = listOf(
    ListedToggle("chests", true, "Chests"),
    ListedToggle("items", true, "Items"),
    ListedToggle("bats", true, "Bats"),
    ListedToggle("levers", true, "Levers"),
    ListedToggle("essence", true, "Wither Essence"),
    ListedToggle("redstone_keys", true, "Redstone Keys"),
    ListedToggle("fairy_souls", false, "Fairy Souls"),
)

internal fun ConfigMoves.Builder.dungeonRunMovesFrom0119() {
    fromLive("dungeon_highlights", enabledByDefault = true) {
        ownTogglesToList("highlights", *highlightTargets.toTypedArray())
    }
    fromLive("secret_waypoints", enabledByDefault = true) {
        ownTogglesToList("secrets", *secretTypes.toTypedArray())
    }
    fromLive(RUN_SUMMARY, enabledByDefault = false) {
        offWhenMergedOn("parts", JsonArray(emptyList()))
        offWhenMergedOn("hide_hypixel_summary")
    }
    fromLive(DUNGEON_MAP, enabledByDefault = true) {
        steps += ConfigMoves.Step(DUNGEON_MAP, "background_color", gated = false, copied = "background_alpha") { old ->
            (old.settings["background_alpha"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
                ?.let { JsonPrimitive(dungeonMapBackground(it)) }
        }
    }
    from("player_secrets", enabledByDefault = false) {
        feature(RUN_SUMMARY)
        featureToToggle(RUN_SUMMARY, "player_secrets")
        setting("hud", to = RUN_SUMMARY, renamed = "secrets_hud")
        setting("party_chat", to = RUN_SUMMARY, renamed = "secrets_party_chat")
    }
}
