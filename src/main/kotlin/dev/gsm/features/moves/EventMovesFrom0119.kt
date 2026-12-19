package dev.gsm.features.moves

import dev.gsm.core.config.ConfigMoves
import dev.gsm.core.config.ConfigMoves.ListedToggle
import dev.gsm.features.events.DianaAlert
import dev.gsm.features.events.DianaBurrowPart
import dev.gsm.features.events.DianaHide
import dev.gsm.features.events.DianaRareMobPart
import dev.gsm.features.events.DianaTrackerLine

private val dianaLists = mapOf(
    "burrows" to listOf(
        ListedToggle("burrow_waypoints", true, DianaBurrowPart.WAYPOINTS.label),
        ListedToggle("spade_guess", true, DianaBurrowPart.SPADE_GUESS.label),
        ListedToggle("arrow_guess", true, DianaBurrowPart.ARROW_GUESS.label),
        ListedToggle("beacon", true, DianaBurrowPart.BEACON.label),
        ListedToggle("use_spade_reminder", true, DianaBurrowPart.SPADE_REMINDER.label),
    ),
    "rare_mobs" to listOf(
        ListedToggle("inquisitor_alert", true, DianaRareMobPart.POPUP.label),
        ListedToggle("highlight_inquisitor", true, DianaRareMobPart.HIGHLIGHT.label),
        ListedToggle("share_inquisitor_coords", false, DianaRareMobPart.SHARE_COORDS.label),
        ListedToggle("party_mob_waypoints", true, DianaRareMobPart.PARTY_WAYPOINTS.label),
    ),
    "alerts" to listOf(
        ListedToggle("griffin_warning", true, DianaAlert.GRIFFIN_WARNING.label),
        ListedToggle("sphinx_answer", true, DianaAlert.SPHINX_ANSWER.label),
    ),
    "hide" to listOf(
        ListedToggle("hide_common_mob_chat", false, DianaHide.COMMON_MOB_CHAT.label),
        ListedToggle("mute_spade", false, DianaHide.SPADE_SOUNDS.label),
    ),
    "tracker_lines" to listOf(
        ListedToggle("show_loot", true, DianaTrackerLine.LOOT.label),
        ListedToggle("mob_percentages", false, DianaTrackerLine.RARE_MOB_PERCENTAGES.label),
    ),
)

internal fun ConfigMoves.Builder.eventMovesFrom0119() {
    fromLive("diana", enabledByDefault = true) {
        for ((key, toggles) in dianaLists) ownTogglesToList(key, *toggles.toTypedArray())
    }
    fromLive("reminders", enabledByDefault = false) {
        for (toggle in listOf("booster_cookie", "god_potion", "stonks_auction", "enchanted_cloak")) {
            offWhenMergedOn(toggle)
        }
    }
    from("cakes", enabledByDefault = true, retiredAt = 2) {
        feature("reminders")
        gatedToggle("new_year_cake_reminder", default = true, to = "reminders")
        gatedToggle("new_year_cake_helper", default = true, to = "reminders")
        gatedToggle("century_cake_alert", default = true, to = "reminders")
        setting("cakes_hud", to = "reminders")
    }
}
