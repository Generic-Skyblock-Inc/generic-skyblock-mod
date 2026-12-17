package dev.gsm.features.moves

import dev.gsm.core.config.ConfigMoves
import dev.gsm.core.config.ConfigMoves.ListedToggle
import dev.gsm.features.fishing.FishingAlert
import dev.gsm.features.fishing.FishingExtra
import dev.gsm.features.fishing.FishingTrackerPart

private const val FISHING_EXTRAS = "fishing_extras"
private const val EXTRAS = "extras"
private const val FISHING_TRACKER = "fishing_tracker"
private const val TRACKER_PARTS = "parts"

private val fishingAlerts = mapOf(
    FishingAlert.Group.GEAR to listOf(
        ListedToggle("bait_sack_disabled", true, FishingAlert.BAIT_SACK.label),
        ListedToggle("no_fishing_armor", true, FishingAlert.NO_ARMOR.label),
        ListedToggle("fail_cast", false, FishingAlert.FAIL_CAST.label),
        ListedToggle("missing_rod_piece", false, FishingAlert.MISSING_ROD_PART.label),
        ListedToggle("bottle_charged", true, FishingAlert.BOTTLE_CHARGED.label),
        ListedToggle("chum_bucket_ready", true, FishingAlert.CHUM_BUCKET_FULL.label),
        ListedToggle("chum_bucket_picked_up", false, FishingAlert.CHUM_BUCKET_PICKED_UP.label),
        ListedToggle("salt_expired", true, FishingAlert.SALT_EXPIRED.label),
        ListedToggle("consumable_expiring", true, FishingAlert.CONSUMABLE_EXPIRING.label),
    ),
    FishingAlert.Group.WORLD to listOf(
        ListedToggle("day_night", false, FishingAlert.DAY_NIGHT.label),
        ListedToggle("out_of_air", true, FishingAlert.OUT_OF_AIR.label),
        ListedToggle("nessie_destination", true, FishingAlert.NESSIE.label),
        ListedToggle("any_reindrake", false, FishingAlert.ANY_REINDRAKE.label),
        ListedToggle("no_tiki", false, FishingAlert.NO_TIKI.label),
        ListedToggle("player_death", false, FishingAlert.PLAYER_DEATH.label),
        ListedToggle("lootshare_alert", true, FishingAlert.LOOTSHARE.label),
        ListedToggle("jawbus_alert", true, FishingAlert.JAWBUS.label),
    ),
    FishingAlert.Group.PETS to listOf(
        ListedToggle("pet_maxed", true, FishingAlert.PET_MAXED.label),
        ListedToggle("pet_maxed_price", true, FishingAlert.MAXED_PET_PRICE.label),
    ),
)

private val ownExtras = listOf(
    ListedToggle("fix_bobber", true, FishingExtra.LAVA_BOBBER_FIX.label),
    ListedToggle("shuriken_highlight", true, FishingExtra.SHURIKEN_MOBS.label),
)

private val extrasAlwaysOnIn0119 =
    listOf(FishingExtra.BOBBIN_TIME, FishingExtra.FROZEN_BLAZE, FishingExtra.INK_AND_RAIN, FishingExtra.LOTUS_ATOLL).map { it.label }

internal fun ConfigMoves.Builder.fishingMovesFrom0119() {
    fromLive("fishing_alerts", enabledByDefault = false) {
        for ((group, toggles) in fishingAlerts) ownTogglesToList(group.id, *toggles.toTypedArray())
    }
    fromLive(FISHING_EXTRAS, enabledByDefault = false) {
        ownTogglesToList(EXTRAS, *ownExtras.toTypedArray(), always = extrasAlwaysOnIn0119)
    }
    from("fished_item_names", enabledByDefault = false) {
        feature(FISHING_EXTRAS)
        gatedSelection(FISHING_EXTRAS, EXTRAS, FishingExtra.FISHED_ITEM_NAMES.label)
        setting("show_baits", to = FISHING_EXTRAS)
    }
    from("sulphur_skitter", enabledByDefault = false) {
        feature(FISHING_EXTRAS)
        gatedSelection(FISHING_EXTRAS, EXTRAS, FishingExtra.SULPHUR_SKITTER.label)
        setting("skitter_color", to = FISHING_EXTRAS)
    }
    from("thunder_sparks", enabledByDefault = false) {
        feature(FISHING_EXTRAS)
        gatedSelection(FISHING_EXTRAS, EXTRAS, FishingExtra.THUNDER_SPARKS.label)
        setting("color", to = FISHING_EXTRAS, renamed = "spark_color")
    }
    from("fishing_trackers", enabledByDefault = false) {
        feature(FISHING_TRACKER)
        gatedSelection(FISHING_TRACKER, TRACKER_PARTS, FishingTrackerPart.CATCHES_SINCE.label)
        settings(FISHING_TRACKER, "shown", "view", "catch_messages", "tracker")
    }
    from("sea_creature_tracker", enabledByDefault = false) {
        feature(FISHING_TRACKER)
        gatedSelection(FISHING_TRACKER, TRACKER_PARTS, FishingTrackerPart.SEA_CREATURES.label)
        settings(FISHING_TRACKER, "count_double_hooks", "show_share", "max_rows")
        setting("tracker", to = FISHING_TRACKER, renamed = "sea_creature_hud")
    }
    from("fishing_efficiency", enabledByDefault = false) {
        feature(FISHING_TRACKER)
        gatedSelection(FISHING_TRACKER, TRACKER_PARTS, FishingTrackerPart.EFFICIENCY.label)
        setting("efficiency_hud", to = FISHING_TRACKER)
    }
    from("fishing_personal_bests", enabledByDefault = false) {
        feature(FISHING_TRACKER)
        gatedSelection(FISHING_TRACKER, TRACKER_PARTS, FishingTrackerPart.PERSONAL_BESTS.label)
    }
}
