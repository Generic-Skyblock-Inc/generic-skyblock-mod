# NoFrills -> gsm mapping

Source checked: NoFrills commit 9562187 (2026-12-08), 172 feature keys, plus 26 removed keys still found in old configs.
A feature is switched off in NoFrills only where its own key maps to a gsm target with true.
NoFrills only writes what you changed: a color you never touched carries as the NoFrills default color.

## General
autoSprint: not mapped: gsm has no auto sprint
slotBinding: mapped -> slot_binding, bind_key, bound_color
  lines, lineWidth, borders, bindingColor and the stored bindings: not mapped, gsm has no such settings and binds are stored differently
priceTooltips: mapped -> item_value_tooltip (lowest_bin, bazaar, npc_sell_price, craft_cost), price_paid
  mote: newly mapped -> item_value_tooltip.motes_price
  burgers: not mapped, no gsm setting
wardrobeKeybinds: mapped -> wardrobe_keybinds, prevent_unequip, equip_1..9 (custom keys you never set stay unbound)
  style Hotbar and sound: not mapped
chatWaypoints: mapped -> waypoints, read_chat, chat_lifetime, remove_on_arrival, color
  partyEnabled, allEnabled: newly mapped -> waypoints.chat_channels (Party, All Chat)
  showDistance: not mapped
etherwarpOverlay: mapped -> teleport_overlay with style, colors, fill alpha and sound
  pinglessSound, cancelSound: not mapped
fullbright: mapped -> fullbright, mode
  noEffect: mapped in the mod only -> no_render.overlays "Night Vision"
noRender: mapped -> no_render (explosions, empty_tooltips, fire_overlay, status_effects, inventory_effects, recipe_book_button, held_item_name, dying_mobs, lightning, falling_blocks, entity_fire, nausea, exp_orbs, stuck_arrows)
  breakParticles, bossBar, armorBar, foodBar, healthBarMode, fog, deadPoof, entityGlow, mageBeam, iceSpray, powderCoating, soulweaverSkulls, guidedSheep, bonePlating, healerFairy, treeBits, cocoonAnimation, vignetteMode: not mapped, no matching gsm toggle (mage beam and sheep hiding in gsm only work with its beam line feature on)
partyCommands: mapped -> party_commands, prefix, downtime, coordinates. ping and help are switched off, NoFrills has neither
  warp, transfer, allinv, queue, kick, self, grace: not mapped, gsm has no such commands
viewmodel: mapped -> viewmodel, ignore_haste, offsets, rotations, scale (only when all three axes match)
  speed: newly mapped -> viewmodel.swing_speed (6 / swing ticks, 0 is skipped)
  swingX/Y/Z, applyToHand: mapped -> viewmodel.swing_x/y/z, apply_to_fist
  noEquipAnim, noBowSwing, noSwingReset: not mapped
customKeybinds: mapped -> command_hotkeys plus the binds as hotkeys (keyboard keys without a modifier or filter)
chatRules: mapped -> chat_ruleset, three hide slots and three alert slots
  noWhitespace: fixed -> the pattern now allows surrounding spaces for Equals, StartsWith and EndsWith
  class and island filtered rules, custom sound ids, title timings: not mapped
chatTweaks: mapped -> chat_tools, copy_key, keep_on_disconnect, history_lines. copy_right_click, copy_ctrl_click and image_preview are switched off, NoFrills has none of them
  copyLineKey, trimOnCopy, msgOnCopy, copyMsgLength: not mapped
itemProtection: mapped -> item_protection, protect_key, protect_starred, protect_recombobulated, value_threshold_millions
  skyblockIdKey, overrideKey, protectUUID, protectSkyblockId, protectMaxQuality, overlays: not mapped
infoTooltips: sub options only, the switch stays on in NoFrills
  createdDate -> item_value_tooltip.obtained_date, dungeonQuality -> dungeon_item_helpers.quality_tooltip, hexColor -> tooltip_info.dye_hex, skyblockId -> item_data_copy.id_in_tooltip
  museumDonated: newly mapped -> museum_overlay, museum_overlay.donated_tooltip
skillTracker: mapped -> skill_progress, hud position
commandShortcuts: mapped -> command_aliases plus the shortcuts
loadoutKeybinds: not mapped: NoFrills binds keys to loadout names, gsm keys go by slot number
slotLocking: mapped -> slot_lock, lock_key, lock_color, lock_style
inventoryButtons: mapped -> inventory_buttons, only_inventory plus the buttons
  icon: fixed -> read from stack.id (current format), model is still read for old configs

## Tweaks
noLoadingScreen: mapped -> client_tweaks, skip_loading_screens, skip_world_loading
middleClickOverride: not mapped: it replaces left clicks with middle clicks, gsm only lets middle clicks through in SkyBlock menus
noFrontPerspective: mapped -> client_tweaks, camera, skip_front_camera
itemCountFix: not mapped: no gsm equivalent
middleClickFix: mapped -> input_tweaks, middle_click_fix
noPearlCooldown: not mapped: no gsm equivalent
ridingCameraFix: not mapped: no gsm equivalent
animationFix: not mapped: no gsm equivalent
doubleUseFix: not mapped: no gsm equivalent
disconnectFix: not mapped: no gsm equivalent
noConfirmScreen: not mapped: no gsm equivalent
noCursorReset: mapped -> input_tweaks, save_cursor, cursor_window
instantSneak: mapped -> viewmodel, fast_crouch
eyeHeightFix: not mapped: no gsm equivalent
noGhostPlace: mapped -> item_protection, no_ghost_place
legacyTextures: not mapped: gsm texturepack_remover reverts every SkyBlock item to vanilla, NoFrills only the pre 0.26 ones

## Misc
tooltipScale: fixed -> input_tweaks (true from its own switch in Custom mode, so it can be turned off), tooltip_scale
  Dynamic mode: not mapped, gsm has a fixed scale only
recipeLookup: only bind -> item_list.recipe_key; the switch is not mapped because turning on the gsm item list is a much bigger feature
updateChecker: not mapped: mod internal
hotbarSwap: not mapped: NoFrills swaps on ctrl click, gsm slot_binding needs a swap key to be picked
  override: newly mapped -> slot_binding.last_column_slot (1 to 8, 9 is skipped)
autoRequeue: mapped -> auto_requeue, delay_sec
partyFinder: not mapped: chat buttons for party finder joins, gsm has join stats only
commandTooltip: not mapped: no gsm equivalent
autoSave: not mapped: mod internal
unfocusedTweaks: mapped -> client_tweaks, unfocused, mute_audio, limit_fps, fps_limit
guiKeybinds: not mapped: gsm page keys only exist for the wardrobe
forceNametag: not mapped: no gsm equivalent
hotbarScrollLock: mapped -> input_tweaks, no_hotbar_wrap
autoTip: not mapped: no gsm equivalent
itemScale: not mapped: no gsm equivalent
noDamageSplash: not mapped: gsm only shortens damage numbers
blockList: not mapped: no gsm equivalent
streamerMode: not mapped: NoFrills hides other players names and nicks, gsm hides your own name and the lobby id
soundBlocker: mapped -> sound_blocker, sounds
  angryEnderman -> slayer_cleanup.mute_enderman_sounds, reindrakeGifts -> fishing_cleanup.mute_reindrake_gifts, composter -> composter_menu.mute_composter_sounds
  explosions, vampireAbilities, farmingToolOverflow: not mapped

## Solvers
experimentSolver: fixed -> experiment_solvers is only turned on when chronomatron, ultrasequencer or superpairs is on (NoFrills solves nothing otherwise); block_wrong only with chronomatron or ultrasequencer
  superpairs -> superpairs_items, superpairs_highlights
calendarDate: mapped -> tooltip_info, countdown_ends
spookyChests: not mapped: it highlights the chests in the world, gsm only has a title and sound alert
dianaSolver: mapped -> diana, spade_guess, burrow_waypoints, colors, warp_key, warps
  guessTracer, guessTracerColor, warpMsg: not mapped
hoppitySolver: mapped -> hoppitys_hunt, egg_locator
  color, tracer, tracerColor: not mapped
beaconTuningSolver: mapped -> galatea, tuner_solver
anvilHelper: mapped -> anvil_helper, highlight_matches
activePetHighlight: mapped -> pet_extras, active_highlight

## Fishing
rareGlow: newly mapped -> sea_creature_alert, highlight_rare
  color: not mapped
rareAnnounce: mapped -> sea_creature_alert, rare, sound
  rareGlow and rareAnnounce switch off the parts of sea_creature_alert that NoFrills has no version of: double_hook, kill_time, show_health_hud, and rare or highlight_rare when only the other one is on
  replace, send, msg: not mapped, gsm only prefills a party message
radarSolver: mapped -> fishing_spots, radar_guess
  color, tracer, tracerColor: not mapped, gsm radar_color is the particle line, not the guess beam

## Hunting
invisibugHighlight: mapped -> shard_mob_highlights, shard_mob_highlights.mobs "Invisibug" (color not mapped, gsm has one color per mob list)
cinderbatHighlight: mapped -> shard_mob_highlights, shard_mob_highlights.mobs "Cinderbat" (color not mapped)
fusionKeybinds: mapped -> hunting_menus, repeat_fusion_key, confirm_fusion_key
  cancel: not mapped
lassoAlert: mapped -> lasso_timer, lasso_reel_alert
instantFog: mapped -> no_render, instant_water_fog
shardTracker: mapped -> hunting_tracker, shard_tracker, shard_hud
  filters and tracked data: not mapped
huntaxeLock: not mapped: no gsm equivalent
honeycombTimer: not mapped: gsm has no honeycomb timer

## Dungeons
deviceSolvers: mapped -> device_solvers with simon says, arrow align and sharpshooter toggles and colors. simonProgressSend only while simonSays is on
  styles, outline colors, messages, alignBlockWrong: not mapped
starredMobHighlight: mapped -> dungeon_highlights, highlight_starred, filled, starred_color
minibossHighlight: mapped -> dungeon_highlights, highlight_minibosses, miniboss_color
dungeonKeyAlert: mapped -> dungeon_boss, key_alerts
  titles, sounds, radius: not mapped
spiritBowHighlight: mapped -> floor_boss_solvers, spirit_bow_box
leapOverlay: mapped -> spirit_leap, slot_1..4
  scale: not mapped
terminalSolvers: mapped -> terminal_solvers, solved_terminals, solution_color, order_numbers, click_sound
  wrong click blocking: newly mapped -> terminal_solvers.block_wrong (NoFrills always blocks wrong clicks)
  per type colors, firstClickTicks, throttleTicks, click sound id: not mapped
terracottaTimer: mapped -> floor_boss_solvers, terracotta_timers
witherDragons: mapped -> m7_dragons, spawn_alert, priority_tracer, spawn_timer_3d, dragon_health, ice_spray_alerts, arrow_hits
  stackType: newly mapped -> m7_dragons.statue_waypoints (Simple and Advanced on, Disabled off)
  boxes, hitboxes, power, powerEasy: not mapped
secretBatHighlight: mapped -> dungeon_highlights, highlight_bats, bat_color
lividSolver: mapped -> floor_boss_solvers, livid_highlight, livid_title, livid_color
  tracer, tracerColor: not mapped
bonusScoreMessage: sub options only -> mimic_detector, party_chat, prince_text, bat_alerts, bat_text
mimicMessage: mapped -> mimic_detector, party_chat, mimic_text
secretChime: mapped -> secret_clicks, secret_chime (when any chime type is on)
  per type sounds, volume and pitch: not mapped
melodyMessage: mapped -> terminal_times, melody_announce, melody_message, melody_progress
  progressMsg: newly mapped -> terminal_times.melody_33_message and melody_67_message with {percent} filled in
quickClose: mapped -> secret_clicks, any_key_closes_chest
dungeonChestValue: mapped -> chest_profit, reward_chest_profit
relicHighlight: mapped -> king_relics, cauldron_waypoints
classNametags: newly mapped -> dungeon_teammates, class_name_tags, class_prefix
  scale: not mapped
scoreCalculator: mapped -> dungeon_score, alert_s, alert_s_plus, party_chat. a sent message also switches its alert on, gsm only sends the message with the alert
  msg270, msg300: newly mapped -> dungeon_score.message_s, message_s_plus (only while that message is sent)
  title270, title300 text and sounds: not mapped, gsm uses one text for title and party message
platformHighlight: not mapped: gsm has no necron platform highlight
croesusSolver: mapped -> chest_profit, croesus_profit, croesus_run_states
dupeClassAlert: mapped -> dungeon_teammates, dupe_class_alert
leapMessage: mapped -> spirit_leap, party_chat, party_message, keeps the vanilla menu while leapOverlay is off
classColors: colors only -> dungeon_class_colors

## Kuudra
freshTimer: mapped -> kuudra_splits, fresh_timer, announce_fresh
  message: not mapped
kuudraHitbox: mapped -> kuudra_hitbox, kuudra_color
buildPileHighlight: mapped -> kuudra_waypoints, build_piles, pile_color
supplyHighlight: mapped -> kuudra_waypoints, supply_waypoints, supply_color
dropOffHighlight: mapped -> kuudra_waypoints, supply_waypoints
  color: not mapped
preMessage: not mapped: gsm does not announce a missing pre supply
shopCleaner: not mapped: no gsm equivalent
kuudraChestValue: mapped -> kuudra_profit, reward_chest_profit, kuudra_pet_bonus
  faction, reputation, discountItem, salvageValue: not mapped
cratePriority: mapped -> kuudra_pearls, crate_priority
vesuviusSolver: mapped -> kuudra_profit, vesuvius_solver

## Slayer
bossHighlight: mapped -> slayer, highlight_boss, boss_color
  blaze attunement coloring: newly mapped -> slayer.inferno_slayer, slayer.attunement_highlights
  fill and attunement colors, style: not mapped
pillarAlert: mapped -> slayer, inferno_slayer, blaze_helpers
noAttunementSpam: mapped -> slayer_cleanup, hide_attunement_spam
killTimer: mapped -> slayer, quest_tracker, kill_time_message
chaliceHighlight: newly mapped -> slayer, slayer.riftstalker_slayer (ichor highlight is part of the riftstalker helpers)
  color: not mapped
eggHitsDisplay: mapped -> slayer, tarantula_slayer, egg_sac_hits
  color, scale: not mapped
beaconTracer: mapped -> slayer, voidgloom_slayer, voidgloom_helpers, beacon_color
spawnAlert: fixed -> slayer, spawn_and_kill_popups; it no longer turns on quest_tracker, the popups do not need it
slayerMinibossHighlight: mapped -> slayer, highlight_miniboss, miniboss_color
  hide, style, fillColor: not mapped
slayerMinibossAlert: mapped -> slayer, miniboss_alert
spawnTimer: mapped -> slayer, quest_tracker, spawn_time_message
noSlayerBossParticles: mapped -> slayer_cleanup, hide_boss_particles

## Mining
abilityAlert: mapped -> pickaxe_ability, ready_alert
  override: not mapped
corpseHighlight: mapped -> mineshaft, corpse_waypoints
  corpse colors, hideOpened: not mapped
scathaMining: mapped -> scatha, spawn_alert, cooldown_alert
endNodeHighlight: mapped -> zealots_and_nodes, ender_nodes, node_color
gemstoneDesyncFix: mapped -> mining_qol, gemstone_desync_fix
breakResetFix: mapped -> mining_qol, break_reset_fix
shaftAnnounce: not mapped: it sends the shaft to party chat, gsm only prefills the message
commissionHighlight: mapped -> commission_waypoints, highlight_done
  color: not mapped

## Farming
mouseLock: mapped -> farming_mouse_lock, lock_key
shroomHighlight: not mapped: gsm has no glowing mushroom highlight
plotBorders: mapped -> pests (pest_finder, infested_borders, infested_color), plots, plots.parts "Plot Border" from current, border_color
  all, allColor: not mapped, gsm draws the current and infested plots only
vacuumSolver: mapped -> pests, vacuum_guess, pest_finder
  color, tracer, tracerColor: not mapped
wateringHelper: mapped -> greenhouse_helper, water_labels, hide_watering_particles, the other greenhouse helpers off
phantomleafSolver: mapped -> greenhouse_helper, phantomleaf_solver
  colors: not mapped

## HUD
All elements: position, scale and Center or Right alignment are mapped. text color, background, shadow and tab list hiding are not, gsm huds have no per element versions.
fpsElement, pingElement, dayElement, clockElement: mapped -> system_info_hud, show_fps, show_ping, show_day, show_clock, clock_format, system_hud
tpsElement, lagMeterElement: mapped -> system_info_hud, show_server_tps
  min, position: not mapped
queueCooldownTimerElement, kickCooldownTimerElement: not mapped: gsm has no server cooldown timers
armorElement: mapped -> armor_hud, hud
inventoryElement: mapped -> inventory_hud, hud
  hideMode: newly mapped -> inventory_hud.hide_in_menus (Disabled off, Inventory and Any on)
  hideInF3: newly mapped -> inventory_hud.hide_f3
quiverElement: mapped -> quiver_hud, only_with_bow, hud
petDisplayElement: mapped -> pet_hud, hud
dungeonMapElement: mapped -> dungeon_map, map_hud
  playerNameDisplayMode: newly mapped -> dungeon_map.player_names (Always, LeapOnly as holding leap, Disabled as never)
  playerNameMode, marker and name scales: not mapped
dungeonScoreElement: mapped -> dungeon_score, position
seaCreaturesElement: mapped -> barn_timer, timer
bobberElement: mapped -> bobber_timer, bobber_timer.bobber_timer, bobber_hud (the hud shows with timer off too, in gsm that toggle hides the whole hud)
fishingBagElement: mapped -> fishing_bait, bait_display, bait_hud
bobbinTimeElement: mapped -> fishing_extras, bobbin_hud
powerElement: mapped -> blessings_hud, shown Power, hud
bonzoMaskTimerElement, spiritMaskTimerElement, phoenixPetTimerElement: mapped -> invincibility_hud, shown_items, hud
goldorTickTimerElement, terminalStartTimerElement: mapped -> floor_boss_solvers, goldor_timers, boss_timer_hud
padTimerElement: mapped -> floor_boss_solvers, storm_pad_timer
spiritBearTimerElement: mapped -> floor_boss_solvers, spirit_bear_timer
freshToolsTimerElement: mapped -> kuudra_splits, fresh_timer
slayerHealthElement, slayerTimerElement: mapped -> slayer, boss_hud
slayerCocoonTimerElement: mapped -> slayer, quest_tracker, cocoon_alert
pickaxeAbilityTimerElement: mapped -> pickaxe_ability, cooldown_hud, cooldown. ready_alert stays off unless abilityAlert is on
shardTrackerElement: mapped -> hunting_tracker, shard_hud
skillTrackerElement: mapped -> skill_progress, hud
bossHealthElement: not mapped: boss and Kuudra health as hud text, gsm only labels the dungeon boss bar
beaconPowerElement: not mapped: no gsm hud for it
legionElement: not mapped: no gsm hud for it
terracottaGyroTimerElement: not mapped: no gsm hud for it
customTitleContainer: not mapped: placement of NoFrills own titles

## Removed features still found in old configs
noAbilityPlace: mapped -> item_protection, no_ghost_place
noSkullPlace: mapped -> item_protection, block_skyblock_skulls
muteEnderman: mapped -> slayer_cleanup, mute_enderman_sounds
muteDrake: mapped -> fishing_cleanup, mute_reindrake_gifts
witherKeyHighlight: mapped -> dungeon_highlights, highlight_keys, key_color
spiritBearTimer: mapped -> floor_boss_solvers, spirit_bear_timer
princeMessage: mapped -> mimic_detector, party_chat, prince_text
kuudraWaypoints: mapped -> kuudra_waypoints, supply_color, pile_color
cocoonAlert: mapped -> slayer, quest_tracker, cocoon_alert
iceAlert: mapped -> slayer, riftstalker_slayer, holy_ice_alert
stakeAlert: newly mapped -> slayer, slayer.riftstalker_slayer (steak popup is part of the riftstalker helpers)
tickTimers, tickTimerElement: not mapped: replaced in NoFrills by the goldor, terminal start and pad timer elements, which are mapped
capTracker: not mapped: removed from NoFrills, gsm cap alert thresholds are per island
betterSkyMall: not mapped: no gsm equivalent
dungeonReminders: not mapped: no gsm equivalent
drainMessage: not mapped: no gsm equivalent
noDropSwing: not mapped: no gsm equivalent
ghostVision: not mapped: no gsm equivalent
templeSkip: not mapped: no gsm equivalent
spaceFarmer: not mapped: holds the attack key for you, automation
pearlRefill: not mapped: refills pearls for you, automation
hitboxFix, enchantFix, oldEyeHeight: not mapped: no gsm equivalent
muteVampire: not mapped: gsm has no vampire sound mute

## Open
legacyTextures: gsm texturepack_remover is wider, left unmapped on purpose
recipeLookup and hotbarSwap switches: gsm can do both but needs its item list turned on or a swap key picked, so the NoFrills features stay on
partyCommands and plotBorders switches are turned off in NoFrills although warp/transfer/allinv style commands and the all plots border have no gsm version (existing rules, left as they were)
