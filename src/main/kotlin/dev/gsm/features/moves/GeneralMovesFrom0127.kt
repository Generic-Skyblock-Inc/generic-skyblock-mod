package dev.gsm.features.moves

import dev.gsm.core.config.ConfigMoves
import dev.gsm.features.dungeons.RunTimerLine
import dev.gsm.features.hud.VanillaBar
import dev.gsm.features.inventory.QuickNavMigration
import kotlinx.serialization.json.JsonPrimitive

private const val SYSTEM_INFO = "system_info_hud"
private const val SPIRIT_LEAP = "spirit_leap"
private const val ITEM_VALUE = "item_value_tooltip"
private const val DEPLOYABLES = "deployables"
private const val WEATHER = "weather_alert"
private const val GREENHOUSE = "greenhouse_helper"
private const val RUN_TIMER = "run_timer"
private const val RUN_TIMER_LINES = "lines"
private const val INVENTORY_BUTTONS = "inventory_buttons"
private const val QUICK_NAV_RETIRED_AT = 5

internal fun ConfigMoves.Builder.generalMovesFrom0127() {
    fromLive("status_bars", enabledByDefault = false) {
        splitEntry("hide", VANILLA_BARS, VanillaBar.entries.map(VanillaBar::label))
    }

    from("lag_meter", enabledByDefault = false) {
        feature(SYSTEM_INFO)
        turnsOn(SYSTEM_INFO, "show_server_tps")
    }
    fromLive(SYSTEM_INFO, enabledByDefault = false) {
        for (line in listOf("show_fps", "show_ping", "show_tps", "show_cps", "show_coords", "show_facing", "show_day", "show_clock")) {
            offWhenMergedOn(line)
        }
    }

    fromLive("dungeon_boss", enabledByDefault = true) {
        toggleToFeature("announce_leap", default = false, to = SPIRIT_LEAP)
        turnsOn(SPIRIT_LEAP, "party_chat", id = "announce_leap")
    }
    fromLive(SPIRIT_LEAP, enabledByDefault = false) {
        offWhenMergedOn("vanilla_menu", off = JsonPrimitive(true))
        for (extra in listOf("show_leap_counter", "map_leap", "hide_after_leap")) offWhenMergedOn(extra)
        for (slot in 1..4) offWhenMergedOn("slot_$slot", off = JsonPrimitive(""))
    }

    from("estimated_item_value", enabledByDefault = false) {
        feature(ITEM_VALUE)
        turnsOn(ITEM_VALUE, "estimated_value")
        setting("total_text", to = ITEM_VALUE, renamed = "estimated_value_text")
    }
    fromLive(ITEM_VALUE, enabledByDefault = false) {
        for (line in listOf(
            "bazaar", "lowest_bin", "avg_bin", "stack_total", "npc_sell_price", "motes_price", "craft_cost", "obtained_date",
            "only_on_shift",
        )) {
            offWhenMergedOn(line)
        }
    }

    from("quick_nav", enabledByDefault = true, retiredAt = QUICK_NAV_RETIRED_AT) {
        feature(INVENTORY_BUTTONS)
        handedOver(INVENTORY_BUTTONS, QuickNavMigration.ROW_KEY, QuickNavMigration::row)
    }
    fromLive(INVENTORY_BUTTONS, enabledByDefault = false) {
        offWhenMergedOn("only_inventory")
    }

    from("power_orb_lock", enabledByDefault = false) {
        feature(DEPLOYABLES)
        turnsOn(DEPLOYABLES, "orb_warning")
        setting("min_seconds", to = DEPLOYABLES)
    }
    fromLive(DEPLOYABLES, enabledByDefault = false) {
        offWhenMergedOn("show_hud")
        offWhenMergedOn("expiry_alert")
    }

    from("rain_timer", enabledByDefault = false) {
        feature(WEATHER)
    }
    fromLive(WEATHER, enabledByDefault = false) {
        offWhenMergedOn("show_hud", off = JsonPrimitive(true))
        offWhenMergedOn("alert_start")
        offWhenMergedOn("alert_soon")
    }

    from("watering_helper", enabledByDefault = false) {
        feature(GREENHOUSE)
        gatedOn("water_labels", default = true, to = GREENHOUSE)
        gatedOn("hide_watering_particles", default = false, to = GREENHOUSE)
    }
    fromLive(GREENHOUSE, enabledByDefault = false) {
        for (helper in listOf("mutation_spots", "growth_reminder", "phantomleaf_solver", "dna_solver")) offWhenMergedOn(helper)
    }

    from("dungeon_run_stats", enabledByDefault = false) {
        toggleToFeature("milestone", default = true, to = RUN_TIMER)
        toggleToSelection("milestone", default = true, to = RUN_TIMER, key = RUN_TIMER_LINES, RunTimerLine.MILESTONE.label)
        toggleToFeature("essence", default = true, to = RUN_TIMER)
        toggleToSelection("essence", default = true, to = RUN_TIMER, key = RUN_TIMER_LINES, RunTimerLine.ESSENCE.label)
    }
    fromLive(RUN_TIMER, enabledByDefault = false) {
        keepsList(RUN_TIMER_LINES, default = listOf(RunTimerLine.SPLITS.label))
    }
}
