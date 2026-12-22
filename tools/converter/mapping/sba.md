# SkyblockAddons (SBA) -> gsm

Checked against the installed jar (Fix3dll SkyblockAddons 2.1.20+953, MC 1.21.10) and the current upstream source (2.5.3).
SBA has no settings categories, the sections below group its feature list by area.
A sub setting only works in SBA while its feature is on.

## Bars and stat texts

HEALTH_BAR: mapped -> status_bars, status_bars.bars "Health", status_bars.health (position)
MANA_BAR: mapped -> status_bars, status_bars.bars "Mana", status_bars.mana (position)
HEALTH_TEXT: mapped -> status_bars, status_bars.bars "Stats Text" and hide "Action Bar Stats" (position not mapped: three SBA texts, one gsm row). other bars are cleared only when no SBA bar is on
MANA_TEXT: mapped -> same as HEALTH_TEXT
DEFENCE_TEXT: mapped -> same as HEALTH_TEXT
OVERFLOW_MANA: newly mapped -> same as HEALTH_TEXT, only while MANA_TEXT is on (gsm shows overflow inside the mana number, no own position). its color -> status_bars.overflow_mana_color
SPEED_PERCENTAGE: mapped -> status_bars.bars "Speed", status_bars.speed (position). setting only, does not switch status_bars on
HIDE_FOOD_ARMOR_BAR: mapped -> status_bars.hide "Hunger" and "Armor" (works only with status_bars on)
HIDE_HEALTH_BAR: mapped -> status_bars.hide "Hearts" (works only with status_bars on). either one also hides "Air" and "Experience"
VITALITY_BAR color: mapped -> status_bars.vitality_color. HEALTH_BAR and MANA_BAR color: mapped in the mod only -> status_bars.health_color, mana_color (chroma not mapped)
HEALTH_BAR.CHANGE_BAR_COLOR_WITH_POTIONS, text colors, rift options, text icons: not mapped: gsm has no such options
SKELETON_BAR: not mapped: no skeleton helmet bone bar in gsm
HEALTH_UPDATES: not mapped: no health change text in gsm
DEFENCE_ICON: not mapped: no defence icon in gsm (a setting of DEFENCE_TEXT in current source)
DEFENCE_PERCENTAGE: not mapped: gsm does not show damage reduction percent
EFFECTIVE_HEALTH_TEXT: mapped -> status_bars.effective_health (position). the switch is mapped in the mod only -> status_bars, status_bars.bars "Effective Health"
OTHER_DEFENCE_STATS: not mapped: gsm does not show true defence and similar texts
HIDE_TRUE_DEFENSE: not mapped: belongs to OTHER_DEFENCE_STATS
PRESSURE_BAR, PRESSURE_TEXT: not mapped: no pressure display in gsm
VITALITY_BAR (current source only): newly mapped -> status_bars, status_bars.bars "Vitality", status_bars.vitality (position)
VITALITY_TEXT (current source only): not mapped: gsm has no vitality text
SKILL_DISPLAY: mapped -> skill_progress, skill_progress.hud (position). sub settings not mapped: xp gained and actions left have no gsm counterpart
SKILL_PROGRESS_BAR: not mapped: gsm skill hud has no separate bar element

## Timers and hud displays

DARK_AUCTION_TIMER: mapped -> skyblock_events, skyblock_events.hud_events, skyblock_events.events_hud (position)
FARM_EVENT_TIMER: mapped -> skyblock_events, skyblock_events.hud_events, skyblock_events.events_hud (position)
*_TIMER_IN_OTHER_GAMES: not mapped: gsm only runs on skyblock
BIRCH_PARK_RAINMAKER_TIMER: mapped -> weather_alert, weather_alert.show_hud, weather_alert.hud (position while it is on). weather_alert.alert_start is switched off: sba has no alert
ITEM_PICKUP_LOG: mapped -> item_pickup_log, item_pickup_log.hud (position). RENDER_ITEM_ON_LOG not mapped: no gsm toggle
PET_DISPLAY: mapped -> pet_hud, pet_hud.hud (position). PET_ITEM_STYLE not mapped: no gsm option
CRIMSON_ARMOR_ABILITY_STACKS: mapped -> crimson_armor_stacks, crimson_armor_stacks.crimson_stacks_hud (position)
DEPLOYABLE_STATUS_DISPLAY: mapped -> deployables, deployables.show_buffs (from DEPLOYABLE_DISPLAY_STYLE), deployables.hud (position). ANIMATED_DEPLOYABLE, EXPAND_DEPLOYABLE_STATUS not mapped
DRILL_FUEL_BAR, DRILL_FUEL_TEXT: mapped -> pickaxe_ability, pickaxe_ability.drill_fuel_hud, pickaxe_ability.fuel_bar, pickaxe_ability.drill_fuel (position). ready_alert is switched off, SBA has none
BAIT_LIST (jar), REMAINING_BAITS_DISPLAY (current source): mapped -> fishing_bait, fishing_bait.bait_display, fishing_bait.bait_hud (position)
THUNDER_BOTTLE_DISPLAY: newly mapped -> fishing_items, fishing_items.bottle_charge (gsm shows the charge on the bottle slot, not as a hud text, so no position or color). ABBREVIATE_THUNDER_DISPLAYS_DENOMINATOR not mapped
TICKER_CHARGES_DISPLAY: newly mapped -> item_charge_badges, item_charge_badges.tickers (charges on the item slot, no hud position)
SPIRIT_SCEPTRE_DISPLAY: newly mapped -> item_charge_badges, item_charge_badges.sceptre_hits (gsm shows the hit count on the slot, not the damage, no hud position or color)
CANDY_POINTS_COUNTER: not mapped: no spooky candy counter in gsm
ROCK_PET_TRACKER, DOLPHIN_PET_TRACKER: not mapped: no gsm equivalent (both removed upstream)
FETCHUR_TODAY: mapped -> dwarven_solvers.fetchur_solver (gsm answers on the riddle, no hud text). sub settings not mapped
TREVOR_THE_TRAPPER_FEATURES: mapped -> trapper_helpers, trapper_helpers.trapper_hud (position)
  TREVOR_HIGHLIGHT_TRACKED_ENTITY: mapped -> trapper_helpers.highlight_animal, newly mapped -> trapper_helpers.rarity_colors (SBA outlines in the rarity color)
  ENTITY_OUTLINES.TREVOR_HIGHLIGHT_TRACKED_ENTITY: mapped -> trapper_helpers.highlight_animal (stale key, the real one under TREVOR_THE_TRAPPER_FEATURES wins)
  TREVOR_TRACKED_ENTITY_PROXIMITY_INDICATOR, TREVOR_SHOW_QUEST_COOLDOWN, TREVOR_BETTER_NAMETAG: not mapped: no gsm toggle for them

## Slayer and End

REVENANT, TARANTULA, SVEN, VOIDGLOOM, INFERNO, RIFTSTALKER _SLAYER_TRACKER: mapped -> slayer_profit, slayer_profit.profit (position); newly mapped -> slayer_profit.mode = Total (SBA trackers are all time)
  *_TRACKER_TEXT_MODE, *_COLOR_BY_RARITY, HIDE_WHEN_NOT_IN_*: not mapped: no gsm options
BOSS_APPROACH_ALERT, REPEATING_BOSS_APPROACH_ALERT: not mapped: the gsm boss soon alert only fires with the quest tracker hud on, SBA has no such hud
HIDE_SVEN_PUP_NAMETAGS: mapped -> slayer_cleanup, slayer_cleanup.hide_sven_pup_names
SLAYER_ARMOR_PROGRESS: not mapped: no slayer armor kill progress hud in gsm
ZEALOT_COUNTER, SHOW_TOTAL_ZEALOT_COUNT, SHOW_AVERAGE_ZEALOTS_PER_EYE: mapped -> zealots_and_nodes, zealots_and_nodes.zealot_counter, zealots_and_nodes.end_hud (position of ZEALOT_COUNTER)
  these and ENDSTONE_PROTECTOR_DISPLAY switch off ender_nodes, special_zealots and protector_waypoint, SBA has none of them
  *_ZEALOT_SPAWN_AREAS_ONLY: not mapped: no gsm option
SHOW_SUMMONING_EYE_COUNT: not mapped: gsm does not show the eye count
ENDSTONE_PROTECTOR_DISPLAY: mapped -> zealots_and_nodes, zealots_and_nodes.protector_tracker, zealots_and_nodes.end_hud (position)
DRAGON_STATS_TRACKER: newly mapped -> dragon_fight, dragon_fight.dragon_profit, dragon_fight.dragon_hud (position). gsm shows dragon count, profit and dragons since a rare drop, not the recent dragon list or per drop counters
  DRAGON_TRACKER_TEXT_MODE, DRAGON_TRACKER_COLOR_BY_RARITY, DRAGONS_NEST_ONLY: not mapped: no gsm options
SUMMONING_EYE_ALERT: not mapped: no eye drop alert in gsm
SPECIAL_ZEALOT_ALERT: not mapped: gsm only highlights special zealots, no alert
CHANGE_ZEALOT_COLOR: not mapped: no gsm equivalent
MAKE_ENDERCHESTS_GREEN_IN_END: not mapped: no gsm equivalent
ZEALOT_COUNTER_EXPLOSIVE_BOW_SUPPORT, DISABLE_ENDERMAN_TELEPORTATION_EFFECT: not mapped: nothing in SBA reads them outside the settings screen, could not establish what they do
BROOD_MOTHER_ALERT, BAL_BOSS_ALERT: not mapped: no gsm alert for these

## Dungeons

DUNGEONS_MAP_DISPLAY: mapped -> dungeon_map, dungeon_map.player_heads (SHOW_PLAYER_HEADS_ON_MAP), dungeon_map.map_hud (position and size). color -> dungeon_map.border_color in the mod only. rotate, centre and zoom not mapped: no gsm options
SHOW_DUNGEON_MILESTONE: mapped -> run_timer, run_timer.lines "Class Milestone", run_timer.hud (position while it is on)
DUNGEONS_COLLECTED_ESSENCES_DISPLAY: mapped -> run_timer, run_timer.lines "Essence", run_timer.hud (position while it is on). salvage counter settings not mapped
DUNGEON_DEATH_COUNTER: mapped -> dungeon_teammates, dungeon_teammates.death_counter, death_hud (position)
DUNGEONS_SECRETS_DISPLAY: mapped -> room_info, room_info.room_info, room_info_hud (position)
SHOW_DUNGEON_TEAMMATE_NAME_OVERLAY: mapped -> dungeon_teammates, class_name_tags, class_prefix; class colors -> dungeon_class_colors.*_color
  CLASS_COLORED_TEAMMATE: not mapped: it is a mode switch for the through wall teammate outline, off makes SBA outline low health teammates instead
SHOW_CRITICAL_DUNGEONS_TEAMMATES: not mapped: gsm has a low health banner, no marker over the teammate
FIRE_FREEZE_TIMER: mapped -> professor_helper, professor_helper.fire_freeze_alert (FIRE_FREEZE_SOUND), fire_freeze_hud (position). FIRE_FREEZE_WHEN_HOLDING not mapped
SHOW_HEALING_CIRCLE_WALL: mapped -> healing_circle, healing_circle.circle_color. HEALING_CIRCLE_OPACITY not mapped: gsm ring is opaque
SHOW_BASE_STAT_BOOST_PERCENTAGE, SHOW_ITEM_DUNGEON_FLOOR: mapped -> dungeon_item_helpers.quality_tooltip. BASE_STAT_COLOR_BY_RARITY not mapped
DUNGEON_PROFIT_OVERLAY: mapped -> chest_profit, chest_profit.reward_chest_profit, chest_profit.croesus_profit, kuudra_profit, kuudra_profit.reward_chest_profit. SHOW_KISMET_FEATHER_LOSS not mapped: gsm uses kismet only as a reroll hint
DISABLE_MORT_MESSAGES: not mapped: gsm hides Mort lines only as part of dungeon_cleanup prep and start, which hides more
DISABLE_BOSS_MESSAGES: not mapped: no gsm filter for boss dialogue
STOP_BONZO_STAFF_SOUNDS: not mapped: gsm sound rules are per sound id, not per item use

## Inventory and items

LOCK_SLOTS: mapped -> slot_lock. locked slots and DRAW_LOCK_ONLY_WHEN_HOVERED not carried (key binds live in options.txt)
SHOW_BACKPACK_PREVIEW: mapped -> container_preview, container_preview.storage_pages; PERSONAL_COMPACTOR_PREVIEW -> container_preview.compactors
  ENDER_CHEST_PREVIEW: not mapped: covered by storage_pages, no own gsm toggle
  CAKE_BAG_PREVIEW, BUILDERS_TOOL_PREVIEW, FARMING_TOOLS_PREVIEW, BACKPACK_STYLE, SHOW_ONLY_WHEN_HOLDING_SHIFT, MAKE_INVENTORY_COLORED: not mapped: no gsm equivalent
SHOW_ITEM_COOLDOWNS: mapped -> item_cooldowns, item_cooldowns.slot_overlay
DONT_RESET_CURSOR_INVENTORY: mapped -> input_tweaks, input_tweaks.save_cursor
DISABLE_EMPTY_GLASS_PANES: mapped -> no_render, no_render.empty_tooltips
HIDE_EFFECTS_HUD: mapped -> no_render, no_render.status_effects
FULL_INVENTORY_WARNING: mapped -> inventory_alerts, inventory_alerts.full_inventory, repeat_full (REPEATING_FULL_INVENTORY_WARNING)
MINION_FULL_WARNING: mapped -> inventory_alerts, inventory_alerts.minion_full
MINION_STOP_WARNING: mapped -> inventory_alerts, inventory_alerts.minion_stopped
MINION_DISABLE_LOCATION_WARNING: not mapped: no gsm equivalent
DROP_CONFIRMATION: not mapped: SBA confirms drops by rarity, gsm item_protection works by value and a protect key
SHOW_REFORGE_OVERLAY, REFORGE_FILTER: not mapped: no reforge menu helpers in gsm
EQUIPMENTS_IN_INVENTORY: not mapped: no equipment or pet panel in the inventory in gsm
SHOW_EXPERIMENTATION_TABLE_TOOLTIPS: not mapped: gsm experiment solvers are a different feature
TURN_BOW_COLOR_WHEN_USING_ARROW_POISON: not mapped: gsm has an arrow poison hud, no bow tint
BACKPACK_OPENING_SOUND: not mapped: no gsm equivalent

## Tooltips and enchants

ENCHANTMENT_LORE_PARSING: mapped (sub settings, only while the feature is on)
  HIGHLIGHT_ENCHANTMENTS -> enchant_colors; *_ENCHANT_COLOR -> enchant_colors.*_color; PERFECT_ENCHANT_BOLD -> enchant_colors.bold_perfect
  SHOW_MISSING_ENCHANTS -> tooltip_info, tooltip_info.missing_enchants
  enchant layout, comma style, hide enchant lore, hide vanilla enchants, other bold, italic, underline and strikethrough options: not mapped: no gsm options
REPLACE_ROMAN_NUMERALS_WITH_NUMBERS: mapped -> enchant_colors.arabic_levels (gsm converts enchant levels, SBA all lore numerals)
SHOW_STACKING_ENCHANT_PROGRESS: newly mapped -> tooltip_info, tooltip_info.stacking_enchant_progress
SHOW_SWORD_KILLS: newly mapped -> item_charge_badges, item_charge_badges.sword_kills (gsm shows kills on the slot, SBA in the tooltip)
SHOW_SKYBLOCK_ITEM_ID: newly mapped -> item_data_copy, item_data_copy.id_in_tooltip
ITEM_PRICES_IN_TOOLTIP: mapped -> item_value_tooltip, npc_sell_price, lowest_bin, bazaar, avg_bin
  ALWAYS_SHOW_BULK_PRICE: newly mapped -> item_value_tooltip.stack_total, only when on (off means bulk price on shift in SBA, gsm has no such mode)
  update intervals, LBIN_AVERAGES_TYPE, BOLD_PRICE_LINES, SHOW_OUTSIDE_SKYBLOCK: not mapped: no gsm options (gsm shows 1d, 3d and 7d together)

## Chat and alerts

CHAT_MESSAGE_COPYING: mapped -> chat_tools, chat_tools.copy_ctrl_click. copy_right_click and image_preview are switched off, SBA only copies with ctrl click
DISABLE_TELEPORT_PAD_MESSAGES: mapped -> chat_filter, chat_filter.hide (teleport pads)
SPIRIT_SCEPTRE_DISPLAY.DISABLE_SPIRIT_SCEPTRE_MESSAGES: fixed -> chat_filter, chat_filter.hide (ability hit counts). the rule now reads the setting itself, before it was attached to SPIRIT_SCEPTRE_DISPLAY and counted that feature as taken over whenever any message hiding was on
DISABLE_MAGICAL_SOUP_MESSAGES: not mapped: no gsm filter for it
LEGENDARY_SEA_CREATURE_WARNING: mapped -> sea_creature_alert, sea_creature_alert.rare. double_hook, highlight_rare, kill_time and show_health_hud are switched off, SBA has none of them
NO_ARROWS_LEFT_ALERT: mapped -> quiver_hud.no_arrows_alert (setting only, does not switch quiver_hud on)
OUTBID_ALERT_SOUND: mapped -> auction_helpers.outbid_alert (setting only, does not switch auction_helpers on). IN_OTHER_GAMES not mapped
WARNING_TIME: mapped -> popup_alerts.duration_sec
PLAYER_SYMBOLS_IN_CHAT: not mapped: no gsm equivalent
SHOW_CLICKABLE_MESSAGES_CONTENT: not mapped: no gsm equivalent
COMPACT_TAB_LIST: not mapped: gsm tab_hud is a different widget based tab screen
FANCY_WARP_MENU: not mapped: no warp menu in gsm
DISCORD_RPC: not mapped: gsm has no discord presence

## World and rendering

ENTITY_OUTLINES: not mapped: master switch for through wall glow outlines
  OUTLINE_SHOWCASE_ITEMS: not mapped: belongs to the item glow
  OUTLINE_DUNGEON_TEAMMATES, ITEM_GLOW: not mapped: nothing in SBA reads them, now left out of the unmapped list
MAKE_DROPPED_ITEMS_GLOW: not mapped: through wall rarity glow on dropped items
HIDE_BONES: not mapped: no gsm equivalent
HIDE_HAUNTED_SKULLS: not mapped: no gsm equivalent
HIDE_PET_HEALTH_BAR: not mapped: no gsm equivalent
HIDE_OTHER_PLAYERS_PRESENTS: not mapped: no gsm equivalent
HIDE_PLAYERS_IN_LOBBY, HIDE_PLAYERS_NEAR_NPCS, HIDE_SPAWN_POINT_PLAYERS: not mapped: no gsm toggle that hides players in these spots
COLORED_FISHING_PARTICLES: not mapped: no gsm equivalent
PREVENT_MOVEMENT_ON_DEATH: not mapped: no gsm equivalent
STOP_RAT_SOUNDS: not mapped: gsm sound rules are per sound id, not per source

## General settings

LANGUAGE, TEXT_STYLE, CHROMA_SPEED, CHROMA_MODE, CHROMA_SIZE, CHROMA_SATURATION, CHROMA_BRIGHTNESS, AUTO_UPDATE: not mapped: SBA's own look and update settings
EDIT_LOCATIONS, GENERAL_SETTINGS, RESET_LOCATION, RESCALE_FEATURES, ENABLE_FEATURE_SNAPPING, SHOW_COLOR_ICONS, SBA_BUTTON_IN_PAUSE_MENU, NUMBER_SEPARATORS, FULL_AUTO_UPDATE, DEVELOPER_MODE, TURN_ALL_FEATURES_CHROMA, TURN_ALL_TEXTS_CHROMA: not mapped: SBA menu switches, left out of the unmapped list
chroma colors (-2) on any color setting: not carried, the gsm default color stays
