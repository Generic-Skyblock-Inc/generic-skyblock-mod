# NoammAddons -> gsm mapping

Checked against /home/gurt/Documents/mc-reference/mods-extra/NoammAddons (1.3.6) and the worklist.
A noamm module or sub toggle is switched off only when a rule from its own path gives a gsm switch or toggle that ends up true.
"sub toggles only" means the module stays on in noamm and only the named sub toggles are switched off.
"bundle switch" means the module itself is taken over while at least one of its mapped sub toggles is on.
Colors keep gsm's alpha unless the gsm setting has its own. Prefix, suffix, format and sound pickers are not listed where gsm has nothing to set.

## dev

Box3D: newly mapped -> glow_boxes, fill (from Mode), line_width, fill_opacity
  not mapped: Outline Opacity (gsm outline is solid), Phase (gsm boxes are depth tested)
Class Colors: mapped -> dungeon_class_colors archer/berserk/healer/mage/tank colors (always on in gsm, no switch)
Click Gui: mapped -> gsm_settings.accent_color
  not mapped: open key and menu layout settings (gsm menu has its own)
Comp Test: not mapped: dev test module
Cosmetics: not mapped: noamm's own cosmetics
Door Fix: not mapped: no gsm equivalent
Mod Hider: not mapped: no gsm equivalent
Scoreboard Logger: not mapped: dev logging tool
Timer: not mapped: dev command module, no settings
Update Checker: not mapped: checks noamm's own updates
WebSocket: not mapped: noamm's own server link

## dungeon

Abilities: not mapped: class ability keybinds and auto ultimate, gsm does not press abilities
Architect Draft: mapped (sub toggles only) -> puzzle_timers.draft_announce
  fixed: Announce Draft now also switches puzzle_timers on (the feature starts off)
  not mapped: Auto Draft (automation)
Auto Boom: not mapped: automation
Auto GFS: not mapped: automation
Auto Requeue: mapped -> auto_requeue, delay_sec
  not mapped: Requeue Command, Check Party, Minimum Party Size, feedback
Blood Camp (old name Blood Room): mapped -> blood_camp, blood_landing, blood_landing_color, watcher_timer, watcher_alert, watcher hud position
  not mapped: Decimal Places, Timer Color, Line Color, Mage Only, triggerbot
Bossbar Health: fixed -> dungeon_boss.boss_bar_health only while Thorn or F7 Withers is on
  not mapped: The Watcher (gsm has no watcher bar), Hide BossBar
Breaker Helper: not mapped: custom breaking sound and mine blocking, no gsm equivalent
Chest Profit: mapped -> chest_profit, reward_chest_profit, count_essence, croesus_profit, croesus_run_states
  not mapped: Reroll Value (noamm blocks reroll clicks, gsm only advises), Hide Opened Chests, Mark Rerolled Chests, hud position (gsm draws in the chest menu)
Door ESP: mapped (sub toggles only) -> dungeon_highlights.door_highlight, locked/openable door colors (Blood rush doors)
  not mapped: Normal Doors, Highlight All Doors, Room Name, Room Secrets, Mode, Line Width, Phase
Door Keys: mapped -> dungeon_highlights.highlight_keys, key_color, blood_key_color
  newly mapped: bundle switch -> dungeon_highlights
Dungeon Map: mapped -> dungeon_map (needs Map Enabled), names, scales, checkmark style, background color, room and door colors, map position
  mapped in the mod only: Center Checkmark (default Checkmark Style only, the text styles draw no checkmark), border color and thickness, Unopened Door
  newly mapped: Mimic ESP -> mimic_detector, mimic_detector.trapped_chests; Mimic ESP Color -> trapped_color
  mapped: old Box Wither Doors -> dungeon_highlights.door_highlight
  not mapped: Cheater Map, Player Clear Info, Limit Room Name Size, Highlight Mimic Room, Mimic/rare room colors, head borders, Player Name Scale, Unopened/Opened Wither Door colors, Door Width
Dungeon Waypoints: mapped -> dungeon_waypoints, secret_waypoints and its kinds, fill, line width, colors
  not mapped: See Through Walls, Opacity, custom waypoint data (dungeonWaypoints.json)
F4 Features: mapped (sub toggles only) -> floor_boss_solvers.spirit_bear_timer, spirit_bow_box
  newly mapped: Spirit Bear HUD -> floor_boss_solvers.spirit_bear_kills
  not mapped: ESP Thorn, ESP Spirit Bear and colors (no gsm highlight), Spirit Bear hud position (gsm uses the shared boss timer hud)
Hidden Mobs: not mapped: reveals invisible mobs
I Hate Doors: not mapped: replaces doors with glass, no gsm equivalent
Leap Menu: mapped -> spirit_leap, vanilla_menu, party_chat, party_message, door_opener, sort, custom_order, map_leap, corner and class keys
  mapped in the mod only: Menu Scale, Hide Players, Hide Time
  not mapped: Tint Dead Players, Highlight Players, Left Click Only, After Blood Only, Map Leap Scale, wheel mode
Mage Beam: mapped -> mage_beam, beam_color, line_width, duration_ms, fade, hide_sheep
  module on -> mage_beam.cancel_beam (noamm always hides the particle beam)
  not mapped: rainbow color, Cancel Mage Beam (noamm then draws no line either, gsm has no such toggle)
Party Finder: mapped -> party_finder, join_stats
  not mapped: Show Level Req, Show Missing Classes, Show Missing List, Show Player Stats (gsm marks parties differently), Auto Kick and its limits (automation)
Ragnarock: mapped -> ragnarock, ragnarock_cancel_alert, ragnarock_popup
Room Alerts: mapped -> room_info.room_cleared_alert, room_secrets_alert
  newly mapped: bundle switch -> room_info
  not mapped: Display Time, hud position (gsm shows a title)
Salvage Overlay: mapped -> dungeon_item_helpers.salvage_highlight, highlight_color
  not mapped: 50% quality color
Score Calculator: mapped -> dungeon_score, show_hud, hide_in_boss, alert_s, alert_s_plus, message_s, message_s_plus, party_chat, score hud position; mimic_detector, party_chat, bat_alerts
  newly mapped: bundle switch -> dungeon_score.alert_time (noamm always prints the milestone time in chat)
  newly mapped: Message / Message (300) -> message_s / message_s_plus when only the party message is on
  fixed: 270/300 score message alone now turns the gsm alert on, gsm only sends party chat with the alert
  fixed: Send Bat Message -> bat_alerts only while the mimic or prince message is on, gsm cannot announce bats alone
Secrets: mapped (sub toggles only) -> secret_clicks.secret_boxes, secret_box_seconds, secret_box_color, secret_chime; room_info.room_info, hud position
  newly mapped: Pitch -> secret_clicks.secret_pitch when the sound is the orb pickup gsm plays
  not mapped: Sound, Volume, HUD Prefix, Render Mode, See Through Walls, Close Chest, lever/button/skull/mushroom hitboxes (cheat)
Livid Solver: mapped -> floor_boss_solvers.livid_highlight, livid_color, hide_wrong_livids
  fixed: Invulnerability Timer -> livid_ice_spray on its own, no longer tied to Ice Spray Title
  not mapped: Show HP, Tracer, Tracer Color, Ice Spray Sound, hud position (shared boss timer hud)
Puzzle Solvers: mapped -> dungeon_puzzles and each solver with its colors
  do now / do next colors are skipped for solvers that are off and for noamm's default colors, so a changed color wins
  not mapped: blaze Line Color, Boulder Box Color, Phase Through Walls, Hide Wrong Chests, Wrong Chest Color, ice path prediction and second color, Auto Walk
Star Mob ESP: mapped -> dungeon_highlights.highlight_starred, highlight_bats, starred_color, bat_color
  not mapped: Fel Color, Spawn Detection
Teammate ESP: mapped -> dungeon_teammates.class_boxes, class_name_tags, class_prefix
  newly mapped: bundle switch -> dungeon_teammates
Terracotta Timer: mapped -> floor_boss_solvers.terracotta_timers

## floor7

Debuff Helper: not mapped: fires bows for you (automation)
Arrow Align: mapped -> device_solvers.arrow_align
  not mapped: Color Style, Text Color, Block Wrong Clicks, Invert Sneak
Auto I4: not mapped: automation
I4 Helper: mapped -> device_solvers.arrows_device, arrows_target_color, arrows_marked_color
  not mapped: Mode, Line Width, Phase, prediction, Highlight Position
Simon Says: mapped -> device_solvers.simon_says, simon_block_wrong, three colors
  not mapped: progress hud and format, SS skip, Outline, Phase, Button Numbers, alerts, triggerbot, auto start
Wither Dragons: mapped -> m7_dragons, spawn_timer_3d, priority_tracer, tracer_width, dragon_health, kill_times, ice_spray_alerts, arrow_hits, dragon hud position
  not mapped: Purple Solo Debuff and Solo Priority (gsm only uses solo_debuff while the team splits), Timer Style and Symbol, Arrow Stack Indicator, Dragon Skip Box, Highlight Dragons, First Dragon Only
F7 Titles: mapped (sub toggles only) -> terminal_progress.custom_titles (Terminal Titles; old module name Terminal Titles too)
  not mapped: Crystal Titles, Wither Titles, Lightning Timer, Phase Done, Gate Titles, Duration, Format (gsm placeholders differ), hud positions
Gate Highlight: mapped -> terminal_progress.gate_highlight, gate_color
  not mapped: Line Width, Phase
I Hate Diorite: not mapped: replaces p2 pillars with glass, no gsm equivalent
Leap Counter: not mapped: counts teammates that leaped to you, gsm's leap counter counts your own leaps
  fixed: hud position no longer lands on spirit_leap.leap_counter_hud (different widget)
M7 Relics: mapped -> king_relics, cauldron_waypoints, relic_spawn_timer, relic_pbs, relic hud position
  not mapped: auto pickup and place toggles (cheat)
Maxors Crystals: mapped -> floor_boss_solvers.maxor_timers, maxor_crystal_alert
  newly mapped: bundle switch -> floor_boss_solvers
Melody Alert: mapped -> terminal_times.melody_announce, melody_progress, melody messages
  fixed: now also switches terminal_times on (the feature starts off), the parts the player never had are off
Melody Display: newly mapped -> terminal_times, show_melody_hud, hud position -> melody_hud
  not mapped: Format, Alert Duration, Play Sound and its sound
Terminal ESP: mapped -> terminal_progress.inactive_waypoints, waypoint_color
  newly mapped: waypoint_kinds = terminals (noamm marks terminals only)
  not mapped: Phase, Flash On Click, Flash Color, Line Width
Auto Terminal: not mapped: automation
Terminal Solver: mapped -> terminal_solvers, solved_terminals, solution_color, order_numbers, click_sound, complete_sound
  newly mapped: module on -> terminal_solvers.custom_gui (noamm always draws its own menu)
  newly mapped: Terminal Times -> terminal_times, solve_times
  not mapped: Custom Menu's Scale (no safe conversion to gsm GUI Size), Slot Gap, Padding, Slot Style, Background/Border/text colors, rubix, click order and melody colors, Click Sound, Volume, Pitch, FC Delay, Break Timeout
Tick Timers: mapped (sub toggles only) -> floor_boss_solvers.goldor_timers, storm_pad_timer, storm_timers, timer_format, timer hud position
  fixed: the module switch no longer turns floor_boss_solvers on by itself, only the three mapped timers do, and the module is no longer taken over
  not mapped: Maxor Start, Goldor Start Timer (no gsm timer), Prefix, Suffix
Wither ESP: mapped -> floor_boss_solvers.wither_highlight, wither_color
  not mapped: per boss colors (gsm has one color)

## general

Auction Price Input: not mapped: replaces the price sign with its own text box, gsm only fills the sign with the underbid
Chat: mapped (sub toggles only) -> chat_tools.copy_ctrl_click
  not mapped: Remove Useless Messages (a downloaded regex list, no single gsm toggle), custom hiders (customHiders.json), Chat Emoji, Auto Dialogue
Command Shortcuts: mapped -> command_aliases, commandShortcuts.json -> gsm shortcuts
Enchant Colors: mapped -> enchant_colors, arabic_levels, bold_perfect, four colors
  not mapped: rainbow
Gyro Helper: mapped -> gyrokinetic_wand, gyro_preview, gyro_ready_color
  not mapped: Draw Box, Ring Width, Box Color
Item Overlays: mapped -> item_badges.book_initials, book_tier
  newly mapped: Cake Numbers -> item_badges.minion_and_cake (on only); bundle switch -> item_badges
Item Rarity: mapped -> item_rarity, hotbar, opacity, border
  not mapped: other rarity styles
Item Tooltip: mapped -> item_value_tooltip, npc_sell_price, dungeon_item_helpers.quality_tooltip, input_tweaks.scroll_tooltips, tooltip_scale
  newly mapped: bundle switch -> input_tweaks, item_value_tooltip, dungeon_item_helpers.quality_tooltip
  not mapped: Scroll Speed, Scale Speed
Loadout Keybinds: newly mapped -> wardrobe_keybinds, Loadout Slot 1-12 -> equip_1..12
  slots 1-9 come from Wardrobe Keybinds when that module is on (gsm uses one key set for both menus)
  not mapped: Block Barrier Click, Auto Close On Use, Keep Open On, Use Hotbar Binds (keys are left at the gsm defaults when it is on)
Party Helper: mapped (sub toggles only) -> party_commands, downtime, ping, fps, coordinates
  not mapped: !w !f !m !inv !kick !pt !ai (act for other players), !tps, !gay, Leader Only, Reformat Party List, Auto Party Chat, party_command_blacklist.json
Protect Item: mapped -> item_protection, protect_key, protect_starred, protect_recombobulated
  not mapped: Protect Notification, Show Protected Items, item_protection.json (no import channel for the protected list)
Slot Binding: mapped -> slot_binding, bind_key, bound_color
  not mapped: Show Bound Slots, Hover Only, Draw Border, Draw Line, Line Color, the saved bindings (no import channel)
Storage Overlay: mapped -> storage_overlay, columns, keep_scroll
  not mapped: Scale, Max Height, Scroll Speed, Tooltip Scroll, Hide Non-Matching Pages, custom page names
Tac Timer: mapped -> tactical_insertion, item_cooldowns.tac_timer, tac_start_box, tac_box_color
  not mapped: Reverse Timer, prefix and suffix, hud position (shared item cooldown hud)
Etherwarp (old modules Etherwarp Overlay, Etherwarp Sound): mapped (sub toggles only) -> teleport_overlay, box_style, line_width, hide_invalid, use_block_shape, colors, custom_sound, sound_id, sound_volume, sound_pitch
  fixed: Etherwarp Sound -> custom_sound only while Etherwarp Overlay is on, gsm plays the sound from the overlay feature
  not mapped: Phase, Zero-Ping Sound, Left-Click Etherwarp, Swing Hand, Auto Sneak (cheat)
Term AC: not mapped: auto clicker
Wardrobe Keybinds: mapped -> wardrobe_keybinds, prevent_unequip, Wardrobe Slot 1-9 -> equip_1..9
  fixed: custom keys are skipped while Use Hotbar Binds is on (noamm ignores them then)
  not mapped: Auto Close On Use
Warp Shortcuts (old module): mapped -> shortcuts.warp_commands

## misc

Arrow Fix: mapped -> client_tweaks, client_tweaks.arrow_fix
Auto Sprint: not mapped: gsm has no auto sprint
Block Overlay: mapped -> block_overlay, style, fill_color, stroke_color, line_width
  not mapped: Phase, Hide with Etherwarp
Camera: mapped (sub toggles only) -> fullbright, client_tweaks.skip_front_camera, no_render fire/water/in wall overlays
  newly mapped: Custom Camera Distance -> client_tweaks, client_tweaks.camera; Camera Distance -> third_person_distance
  newly mapped: Disable Blindness -> no_render.blindness and darkness; Disable Nausea -> no_render.nausea
  not mapped: Camera Clip, Hide Portal Overlay, Double Sneak Fix, Riding Input Delay Fix, Custom FOV
Inventory Search: mapped -> container_search, search_lore, match_color, bar position
  not mapped: Ignore Caps (gsm never matches case)
Nametag Tweaks: not mapped: own nametag, background and shadow tweaks, no gsm equivalent
No Item Place: mapped -> item_protection.block_skyblock_skulls
Pvp Blink: not mapped: cheat
SB Kick: not mapped: gsm has no server cooldown timers
Auto Blaze Dagger: not mapped: automation
Blaze Dagger HUD: not mapped: shows which mode each dagger is in, gsm's slayer dagger hint shows the attunement to hit and whether the held dagger fits
Snappy Tappy: not mapped: movement cheat
Arrow Hit Sound: not mapped: no gsm equivalent
Mono Audio: not mapped: no gsm equivalent
Sound Manager: newly mapped -> sound_blocker; noammaddons_sounds.json -> sound_blocker.sounds (0 becomes a mute, other volumes id=percent, 100 is left out)
Time Changer: mapped -> client_tweaks.time_override, preset, custom_ticks
Trevor Helper: newly mapped (sub toggles only) -> trapper_helpers (Cooldown Timer, Animal ESP), highlight_animal, rarity_colors, cooldown hud position -> trapper_hud
  not mapped: Show tracer, Auto accept, Auto call, Call early, the five rarity colors (gsm uses its own)
Tweaks (old module Hide Recipe Book): mapped (sub toggles only) -> no_render.recipe_book_button, held_item_name
  not mapped: Close Recipe Book, Hide Item Cooldowns, 1.8 Held Skull, No AOTV Paths
Zero Ping Camera (old No Rotate): not mapped: cheat
Scrollable Tooltip, No Cursor Reset (old modules): mapped -> input_tweaks.scroll_tooltips, tooltip_scale, save_cursor

## visual

Animations: mapped -> viewmodel, scale, ignore_haste, no_hand_sway
  newly mapped: X/Y/Z -> offset_x/y/z, Rotation X/Y/Z -> rotate_x/y/z, Swing Speed -> swing_speed (e^value, gsm stores a multiplier), swingX/Y/Z -> swing_x/y/z
  not mapped: Disable Equip Animation, Disable Swing Animation, Terminator Only
Arrow Poison: mapped -> quiver_hud.arrow_poison, hud position
  fixed: now also switches quiver_hud on (the feature starts off)
Blessing Display: mapped -> blessings_hud, shown, five colors, hud position
Damage Splash: mapped -> compact_damage (unless Hide Damage Nametag)
  not mapped: the per type toggles
Dark Mode: not mapped: no gsm equivalent
Freeze Display: mapped -> system_info_hud, show_server_tps
  not mapped: Threshold, Color, Only in Dungeons, hud position
Hub Map: not mapped: no gsm equivalent
Info Display (old modules Fps/Clock/Cps/Tps Display): mapped -> system_info_hud show_fps/show_ping/show_cps/show_clock/show_server_tps, clock_format, hud positions except tps
  newly mapped: bundle switch -> system_info_hud
  the other gsm rows (tps, coords, facing and every row that was off) are switched off
  not mapped: colors, Show Seconds, ms suffix, Colorize Ping
Lava To Water: newly mapped -> lava_replacement, islands (all three), tint, tint_color, hide_lava_fog
Mask Timers: mapped -> invincibility_hud, dungeons_only, proc_alert, announce_proc_in_party, hide_when_idle, hud position
  newly mapped: Ready Notification -> invincibility_hud.ready_alert
  not mapped: Style, Invulnerability Timers (gsm always shows them)
Party HUD: not mapped: no gsm equivalent
Pet Display: mapped (sub toggles only) -> pet_hud, show_level, pet_extras.active_highlight, hud position
  not mapped: Pet Name, Pet Item, Pet Skin, Auto Pet Title, Dungeons Only, Highlight Color
Pet Menu: not mapped: replaces the pets menu with a wheel, gsm's pet wheel is opened by its own key from favourites
Player HUD: newly mapped (sub toggles only) -> status_bars, status_bars.bars "Stats Text" from Elements Health, Defense, Mana
  newly mapped: Hide from Actionbar Health, Defense, Mana -> status_bars.hide "Action Bar Stats" while one of those three elements is shown (gsm hides the action bar text its hud replaces)
  not mapped: Overflow Mana, Vitality, Effective HP, Speed elements, the other action bar hiders, Hide Food/Health/Armor bar, per stat hud positions
Player Opacity: not mapped: no gsm equivalent
Render Optimizer: mapped (sub toggles only) -> no_render falling_blocks, lightning, dying_mobs, exp_orbs, entity_fire; dungeon_cleanup.hide_non_star_nametags
  fixed: Hide Non Star Mob's Nametag now also switches dungeon_cleanup on (the feature starts off)
  not mapped: Hide Star Mobs's Nametag, Soul Weaver, Healer Fairy, Healer Orbs (gsm hides them as part of its clutter list, no single toggle), 0 Health, Talisman Coins, P5 Tentacles, P5 Particles
Run Splits: mapped -> run_timer, lines Splits, run_summary Run Time (Print Splits), hud position
  newly mapped: Show Time Lost -> run_timer.lines Lag
  not mapped: Show Wither Doors, Total Time, Show 300 Score Time (gsm's Solo 300 line is solo only)
Scoreboard: mapped -> custom_scoreboard, background, background_color, hud position
  not mapped: Hide Server ID
Spring Boots: mapped -> dungeon_timer_huds.spring_boots (needs Show in HUD), hud position
  fixed: now also switches dungeon_timer_huds on (the feature starts off)
  not mapped: Draw Mode, Draw Box, Render Mode, Box Color, See Through Walls
Warp Cooldown: mapped -> dungeon_timer_huds.requeue_cooldown, hud position
  fixed: now also switches dungeon_timer_huds on (the feature starts off)

## hud positions

The mod's enabled only import skips the position of a hud whose module is off.

## hud positions without a gsm hud

Chest Profit, Spirit Bear, Room Alerts, Livid Invulnerability Timer, Terminal Titles, Simon Says Progress, TacTimer, Dagger Attunement Top/Bottom, Auto Pet Title, Player HUD elements, LeapCounter, AutoTerminal FakeInvWalk: not mapped

## data files

config.json or configs/<name>.json: the profile named in currentConfig.json is the one read and switched off, other profiles are left alone
commandShortcuts.json: mapped -> gsm shortcuts
noammaddons_sounds.json: newly mapped -> sound_blocker.sounds
customHiders.json, item_protection.json, slotbindings.json, party_command_blacklist.json, dungeonWaypoints.json: not mapped: no import channel for these lists
