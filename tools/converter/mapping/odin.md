# Odin -> gsm mapping

Checked against /home/gurt/Documents/mc-reference/mods/Odin (2026-12-01) and the worklist.
An Odin module is switched off only when its own path maps to a gsm switch that ends up true.
"sub toggles only" means the module stays on in Odin and only the named sub toggles are switched off.
Every module's own "Keybind" (toggle key) is not mapped: gsm has no per feature toggle keys.

## Boss

Arrow Align: mapped -> device_solvers, device_solvers.arrow_align
  not mapped: Block Wrong Clicks, Prevent Blocking, Invert Key (gsm arrow align has no click blocking)
Arrows Device: mapped -> device_solvers, device_solvers.arrows_device, marked/target/aim colors, complete alert, aim positions
  not mapped: Depth check (gsm highlights are always depth tested)
Extra Stats: not mapped: gsm run summary has no bits, class exp, damage, kills or healing and does not run /showextrastats
King Relic: mapped -> king_relics, relic_spawn_timer, cauldron_waypoints, relic hud position
Livid Solver: mapped -> floor_boss_solvers, floor_boss_solvers.livid_highlight, livid_color
  not mapped: Invulnerability Timer hud (no gsm equivalent)
Melody Message: fixed -> terminal_times + terminal_times.melody_progress (module is taken over only when Melody Progress is on, and the gsm feature is switched on with it)
  fixed: melody_announce (start message) is only set for old Odin versions that had "Send Melody Message" / "Melody Message"; current Odin has no start message
  mapped: Progress GUI position and switch -> terminal_times.melody_hud, show_melody_hud
  not mapped: Melody Send Coords, Show Player (no gsm equivalent). Progress GUI data comes from Odin's websocket, so the module stays on when only that is used
Simon Says: mapped -> device_solvers, device_solvers.simon_says, colors, Announce Progress, Block Wrong Clicks
  not mapped: Style, Block Wrong on Start, Max Start Clicks, custom sounds
Spirit Bear: mapped -> floor_boss_solvers, floor_boss_solvers.spirit_bear_timer
  not mapped: hud position (gsm has one shared boss timer hud)
Terminal Simulator: not mapped: the Odin module is a one shot launcher for /termsim, gsm's simulator is the /gsm termsim command and has no feature switch or settings to import
Terminal Solver: mapped -> terminal_solvers, custom_gui, custom_gui_size, ping_queue, order_numbers, solution_color
  newly mapped: Stop Melody Solver -> terminal_solvers.solved_terminals (all but Melody)
  not mapped: Normal Term Size, Roundness, Slot Gap, Resolve timeout, Melody Size, Rubix Mode, Background and the per terminal colors (no matching gsm setting)
  not mapped: First Click Prot, Server Lag, Lag Protection Ticks (in the user's config but not in current Odin source, behaviour unknown)
Terminal Sounds: fixed -> terminal_solvers.click_sound / complete_sound, now from the module switch too and only while Odin's Terminal Solver is on (gsm plays these sounds inside terminal_solvers, which is off by default). Before, the module was never switched off
  not mapped: custom sound id, pitch, volume (gsm sounds are fixed)
Terminals Status (old: Inactive Waypoints): fixed -> terminal_progress + terminal_progress.inactive_waypoints (feature switch was missing, gsm stayed off while Odin was switched off)
  mapped: waypoint color, Hide Default, Show, Term Info hud position and switch (show_hud)
  not mapped: Style, Through Walls (gsm is depth tested only)
Terminal Times: mapped -> terminal_times, solve_times, section_splits
  newly mapped: Terminal Splits -> terminal_times.terminal_timestamps
  fixed: solve_times / section_splits no longer switch on while the Odin module is off
  not mapped: Use Real Time, terminal PBs
Terminal Titles: mapped -> terminal_progress, custom_titles, own_titles_only, title_format, replaced_kinds
  not mapped: Use Subtitle
Terracotta Timer: mapped -> floor_boss_solvers, floor_boss_solvers.terracotta_timers
Tick Timers: mapped -> floor_boss_solvers, necron_timer, timer_format, Fire Freeze Hud -> professor_helper
  fixed: goldor_timers follows Goldor Hud, storm_timers follows Storm Tick / Storm PY Hud (were forced on)
  newly mapped: Storm Pad Hud / Storm Lightning Hud -> floor_boss_solvers.storm_pad_timer
  not mapped: Server Lag hud, Start timer, Display Symbol, Show Prefix, hud positions (one shared gsm boss timer hud)
Wither Dragons: mapped -> m7_dragons, spawn timer, statue waypoints, tracer, popup, kill times, ice spray, health, solo debuff, Dragon Timer hud position and switch (show_hud)
  not mapped: Send Dragon Spawned, Send Dragon Confirmation, No Hit Tint, Timer Style, Timer Symbol, dragon PBs

## Dungeon

Better Party Finder: sub toggles only. fixed -> Stats display -> party_finder + party_finder.join_stats (feature switch added)
  not mapped: Auto Kick with Floor, Master Mode, Minimum PB, Minimum Secrets, Magical Power, Api Off Kick, Kick Cache, Send Kick Line, Inform Kicked (automation)
Blessing Display: mapped -> blessings_hud, shown blessings, colors, hud position
Blood Camp: mapped -> blood_camp, watcher_alert, watcher_timer, blood_landing, landing color, Move HUD position
  not mapped: Spawn Color, Final Color, Box Size, Line, Time Left, Offset, Tick, Interpolation, Ping Offset, Mob Box Offset, Watcher Bar
Breaker Display: mapped -> item_cooldowns, item_cooldowns.breaker_charges, hud position
Croesus: mapped -> chest_profit, croesus_run_states, croesus_profit, count_essence
  not mapped: Hide Claimed, Include Key, Minimized, Croesus Chest Hud, Chest Count Hud, Chest Warning Threshold
Door Highlight (old: Key Highlight): mapped -> dungeon_highlights, door_highlight, highlight_keys, door and key colors, key_toast
Dungeon Map: mapped -> dungeon_map, hide_in_boss, room_text, text scales, room and door colors, hud position
  newly mapped: Player Head Scale -> dungeon_map.marker_scale, Background Color -> dungeon_map.background_color
  mapped in the mod only: Background Outline, Unknown Door
  not mapped: Own Player Head (only changes the own marker), Player Name Color, Player Class Color Size, Player Pointer Scale, Pending Room, Fairy Door, Disable Prediction, Parse map websocket
Dungeon Queue: fixed -> module is taken over (dungeon_timer_huds + requeue_cooldown) when the Warp Cooldown hud is shown and Announce Kick is off; before, the hud toggle was copied but dungeon_timer_huds stayed off and Odin stayed on
  mapped: Auto Requeue -> auto_requeue, delay_sec, abort_on_leave, Warp Cooldown hud position
  not mapped: Announce Kick (no gsm equivalent, keeps the module on in Odin)
Dungeon Waypoints: mapped -> dungeon_waypoints, colors, type, cycle key, labels, label scale, Editor HUD position
  not mapped: Allow Edits, Allow Text Edit, Global Depth, Depth Check, Use Block Size, Size X/Y/Z, waypoint packs
Highlight: mapped -> dungeon_highlights, highlight_starred, starred_color, filled, dungeon_cleanup.hide_non_star_nametags, dungeon_teammates.class_boxes
Invincibility Timer: mapped -> invincibility_hud, proc_alert, announce, dungeons_only, boss_only, hide_when_idle, shown_items, hud position and switch (show_hud)
  not mapped: Equipped Mask, Cooldown On Item, Show on Item, Display As Durability, Cooldown Color
Leap Menu: mapped -> spirit_leap, party_chat, sort, corner and class keys
  map_leap is switched off (Odin has no map leap)
  mapped in the mod only: Render Scale
  not mapped: Only Classes, Color Style, Background Color, On Key Release (Mode only picks which keys carry over)
Mage Beam: mapped -> mage_beam, duration_ms, beam_color, cancel_beam
  not mapped: Depth Check, Min Points
Map Info: mapped -> dungeon_score, alert_s_plus, alert_time, hide_in_boss, Full Hud position and switch (show_hud)
  alert_s is switched off (Odin only alerts at 300)
  newly mapped: Room Secrets hud -> room_info + room_info.room_info + room_info.room_info_hud
  not mapped: Highlight Portal, Include Remaining, Remaining Secrets, Width, Deaths, Background Color
Mimic: mapped -> mimic_detector, party_chat, mimic_text, prince_text, bat_alerts, trapped_chests
Puzzle HUD: mapped -> puzzle_timers, show_hud, show_players, hud position
Puzzle Solvers: mapped -> dungeon_puzzles and every solver toggle and color gsm has, Quiz Timer Hud, Puzzle Timers -> puzzle_timers
  do now / do next colors are skipped for solvers that are off and for Odin's default colors, so a changed color wins
  fixed: Draft prompt -> puzzle_timers + puzzle_timers.draft_prompt (feature switch was missing)
  not mapped: Hide Blazes (Odin hides while solving, gsm hides after), Third Color, Blaze Style, Blaze Lines Width, Beams Color Alpha, Weirdos Wrong Color, Weirdos Style, Quiz Depth
Room Clear: mapped -> room_info, room_info.room_cleared_alert
  not mapped: Mode (gsm alerts on both clears)
Secret Clicked: mapped -> secret_clicks, secret_boxes, box colors, seconds, secret_chime
  newly mapped: Close Chest On Input -> secret_clicks.any_key_closes_chest; Chime Sound Pitch -> secret_clicks.secret_pitch only when Chime Sound is the experience orb pickup (gsm's chime is fixed to that sound)
  not mapped: Box style, Depth check, Box In Boss, Item Boxes, Chime In Boss, sound id, volume
Secrets Counter: newly mapped -> run_summary + run_summary.parts "Secrets per Player"

## Nether

Build Helper: fixed -> sub toggles only. Unfinished Waypoints -> kuudra_waypoints + kuudra_waypoints.build_piles. The module is no longer switched off (build hud, stun percent, ballista text and Hide Default Tag have no gsm equivalent)
Fresh Tools: mapped -> kuudra_splits, fresh_timer, announce_fresh
Kuudra Info: sub toggles only. Highlight Kuudra -> kuudra_hitbox, kuudra_color
  not mapped: Kuudra HP, Health Display, Health Size, Use Scaled
Kuudra Tracker: newly mapped -> kuudra_tracker. its stored loot counts and the hud drawn beside the chest menu are not carried over
Misc: not mapped: Mana Drain and kuudra Auto Requeue (gsm auto_requeue is dungeons only)
Pearl Waypoints: mapped -> kuudra_pearls, pearl_waypoints, dynamic_pearls, hide_far_pearls
Pre-Spot Alert: fixed -> sub toggles only. Show Crate Priority -> kuudra_pearls + kuudra_pearls.crate_priority. The module is no longer switched off (gsm does not announce a missing pre in party chat)
  not mapped: Advanced Mode
Remove Perks: not mapped: no gsm equivalent
Supply Helper: mapped -> kuudra_waypoints, supply_color
  fixed: Send Supply Time -> kuudra_splits + kuudra_splits.supply_times (it is a local chat line in Odin, was mapped to the party announce)
  newly mapped: Supply Drop Waypoints -> kuudra_waypoints.supply_waypoints (on when either waypoint toggle is on)
  fixed: supply_waypoints no longer switches on while the module is off
  not mapped: Render Area
Vesuvius: mapped -> kuudra_profit, vesuvius_solver, kuudra_pet_bonus, lava_leech_bonus
  not mapped: Hide Claimed, Use Salvaged, hud

## Render

Camera: newly mapped -> client_tweaks + client_tweaks.camera + client_tweaks.skip_front_camera
Click GUI: mapped -> Color -> gsm_settings.accent_color
  not mapped: Odin menu internals (size, notifications, api urls, dev options)
Etherwarp: mapped -> teleport_overlay, colors, box_style, hide_invalid, use_block_shape, custom sound id / pitch / volume, Show Guess
  not mapped: Use Server Position, Depth
Gyro Wand: mapped -> gyrokinetic_wand, gyro_preview, colors, Show Cooldown -> item_cooldowns.gyro_timer
  not mapped: Depth Check
Hide Players: not mapped: no gsm equivalent outside fishing
Performance HUD: mapped -> system_info_hud, show_fps, show_tps, show_ping, hud position
  show_coords and show_facing are switched off (Odin has no such rows)
  not mapped: Name Color, Value Color, Direction
Player Size: not mapped: no gsm equivalent
Render Optimizer: mapped -> no_render, falling_blocks, lightning, exp_orbs, dying_mobs, explosions, fire_overlay
  not mapped: Hide Armor Stands, Hide Archer Passive, Hide Healer Fairy, Hide Soul Weaver, Hide Tentacle Head
Render Test: not mapped: Odin dev module
Temporary Waypoints: mapped -> waypoints
  fixed: waypoints.read_chat is on when From Party Chat or From All Chat is on
  newly mapped: From Party Chat / From All Chat -> waypoints.chat_channels ("Party", "All Chat")
  not mapped: Personal Waypoint
Waypoints (current saved waypoint manager): fixed -> no longer mapped. The rule that switched it off was written for the old chat waypoint module of the same name and now only applies when "From Party Chat" exists. The saved list (per area, boss phase and kuudra tier, with click and proximity triggers that run commands) is not imported, so the module has to stay on in Odin
  not mapped: Text Scale, Show Through Walls, saved waypoints

## Skyblock

Auto Sprint: not mapped: gsm has no auto sprint
Chat Commands: fixed -> sub toggles only. Coords (coords), Ping, FPS, DT -> party_commands + party_commands.coordinates / ping / fps / downtime, each only while the module and Party Commands are on
  fixed: the Party Commands master switch is no longer switched off (gsm answers only those four, Odin keeps warp, allinvite, kick, tps and the rest)
  not mapped: Guild / Private / Co-op commands, Chat Emotes, Delay, every other command
Command Keybinds: newly mapped -> command_hotkeys (keys already became gsm hotkeys, now the module is switched off too)
Loadout Keybinds: mapped -> wardrobe_keybinds, equip_10..12, page keys
No Cursor Reset: newly mapped -> input_tweaks + input_tweaks.save_cursor, Unhook Timeout -> input_tweaks.cursor_window
Pet Keybinds: not mapped: no gsm equivalent
Player Display: mapped -> status_bars, status_bars.bars "Stats Text", status_bars.hide "Action Bar Stats"
  not mapped: per stat huds and colors, Hide Health / Mana / Defense and the rest, Show Icons, Hide Armor / Food / Hearts / XP Level (gsm hides vanilla bars in status_bars, a different feature)
Quiver Display: mapped -> quiver_hud, hud position
  not mapped: Show Name, Count Color
Ragnarock: mapped -> ragnarock, Cast alert -> item_cooldowns.ragnarock_timer, cancel alert, strength popup
  not mapped: Announce strength
Slot Binds: mapped -> slot_binding, bind_key, bound_color
  not mapped: Line Width, Line Display, Profile, ProfileData (bound slots are not imported)
Splits: mapped -> run_timer + run_timer.lines, kuudra_splits, run_summary "Run Time", hud position, Splits Display HUD switch -> kuudra_splits.show_hud (gsm's run_timer has no hud switch)
  not mapped: Current Split hud, Fixed Width, Boss Entry Split, Show 0 splits, Show Tick Time, PBs
Spring Boots: fixed -> dungeon_timer_huds + dungeon_timer_huds.spring_boots from the module switch while its hud is shown (was only the hud toggle, the feature stayed off and Odin stayed on)
Wardrobe Keybinds: mapped -> wardrobe_keybinds, equip_1..9, page keys, prevent_unequip
  not mapped: Unequip key
