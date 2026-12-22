# SBO (SkyblockOverhaul) -> gsm

Checked against SBO `dev` at 33179af (2026-12-08, 0.8.1 betas) and `main` at 043075d (2026-11-21).
Files read: `config/sbo/config.jsonc` (settings), `overlayData.json` (hud positions, in `config/sbo/` or `config/sbo/<uuid>/`).
194 settings in the current config, 46 feed gsm, the rest have no gsm equivalent.

How SBO's own rules are read:
- a sub listed in `sbo:disabledSubs` counts its on/off settings as off and its keys as unbound, same as SBO. the sub names follow the config version: up to 3 the old categories, from 4 on the sorted ones (Chat, Tools, and Spade until 8)
- presets in `config/sbo/configs/` are known files but give nothing, only `config.jsonc` is the live config
- with several `config/sbo/<uuid>/` folders the hud positions of all of them are read and the last one wins. the files dont say which account is the current one, so this is left as it is
- old ids are renamed first (`dianaBurrowGuess`, `dianaBurrowDetect`, `guessColor`, the four old hide message switches)
- only on/off settings can be turned off in SBO. dropdowns (loot and mob tracker), lists (hide messages) and numbers (spawn title times) stay as they are in SBO

## Burrows

- Spade Guess (spadeGuess): mapped -> diana.spade_guess, newly mapped -> diana (turns the feature on when on)
- Curve Spade Guess (curveSpadeGuess): not mapped: gsm has one spade solver, no switch
- Arrow Guess (arrowGuess): mapped -> diana.arrow_guess, newly mapped -> diana
- Close Burrow Detection (closeBurrowDetection): mapped -> diana.burrow_waypoints, newly mapped -> diana
- Avoid Dead Mob Hitbox (avoidDeadMobHitbox): not mapped: no equivalent
- Show Arrow Sub Guesses, Show Text On Sub Guess: not mapped: gsm shows one arrow guess
- Spade Titles (spadeTitles): switch above the two titles below, off -> diana.burrows[Use Spade Reminder] off
- Show Title When Chain Ends (showTitleWhenChainEnds): mapped -> diana.burrows[Use Spade Reminder]. off is carried over too, gsm has it on by default
  - Chain End Title Distance (chainEndTitleDistance): not mapped: fixed at 90 blocks in gsm
- Show Title When Failure (showTitleWhenFailure): newly mapped -> diana.use_spade_reminder, only when the chain end title is on too. gsm's reminder covers both and has one switch, so failure only stays in SBO
- Highlight Chain Ends, Chain End Color, Show Chain Step: not mapped: no equivalent
- Ongoing Chains Display, Simple Chains Overlay Mode: not mapped: gsm shows the current chain step, not the number of open chains
- Spade Guess Optimizer, Optimizer Detour, Look For Max Chains, Spade Guess Optimizer Color: not mapped: no equivalent
- Mute Bugged Spade Sounds (muteBuggedSpadeSounds): newly mapped -> diana.mute_spade, diana. gsm's switch also mutes the spade dings, same mapping as SkyHanni's muteBuggedSpade

## Waypoints

- Guess & Burrow Line, Rare Mob Line, Line Width: not mapped: gsm draws no line to burrows or rare mobs
- Draw Optimal Order Lines, Optimal Order Line Color: not mapped: no equivalent
- Show Beacon Beam (showBeaconBeam): mapped -> diana.beacon and waypoints.beacon (turned off in SBO only when both are on)
  - Beacon Beam Distance (beamDistance): not mapped: no setting
- Closest Guess Color (ClosestGuessColor): mapped -> diana.guess_color
- Other Guess Color, Sub Guess Color: not mapped: gsm has one guess color
- Start, Mob, Treasure Burrow Color: mapped -> diana.start_color, diana.mob_color, diana.treasure_color
- Look Alike, Dynamic Waypoint Opacity, Waypoint Opacity, Text Opacity, Text Shadow, Text Scale, Show Times Dug, Distance Cutoff: not mapped: no settings for the waypoint look
- Waypoints From Chat (patcherWaypoints): mapped -> waypoints, waypoints.read_chat
- Rare Mob Waypoint Color (RareMobColor): newly mapped -> diana.inquisitor_color (gsm uses it for the shared mob waypoint, the highlight and the popup)
- Other Waypoint Color (OtherWaypointColor): mapped -> waypoints.color
- Hide Own Coordinate Waypoints, Hide Own Rare Mob Waypoints: not mapped: no setting, gsm never marks your own shared mob

## Warps

- Add Warps (allowedWarps): mapped -> diana.warps (hub is added, names match)
- Group Nearby Burrows, Chain Ends Last: not mapped: gsm warps to the last guess
- Don't Warp If Close, Warp Block Difference, Ignore Y Level, Bad Warp Distance: not mapped: gsm has a fixed rule, warp only when it is 20 blocks faster than walking
- Show Title When Warp Is Available, Warp Title As Subtitle: not mapped: no equivalent

## Rare Mobs

- Share Rare-Mob (shareRareMob): mapped -> diana.share_inquisitor_coords, newly mapped -> diana. gsm prefills the party message, you click to send
  - Share in Public Chat: not mapped: party only
  - Mobs to Share (ShareMobs): mapped -> diana.shared_mob_types
- Receive Rare-Mob (receiveRareMob): mapped -> diana.party_mob_waypoints, newly mapped -> diana
  - Mobs to Receive (ReceiveMobs): mapped -> diana.received_mob_types
- Scan World for Rare-Mob (scanWorldForRareMob): not mapped: gsm boxes visible rare mobs, it makes no waypoint for them
- Highlight Rare Mobs (HighlightRareMobs): mapped -> diana.highlight_inquisitor, newly mapped -> diana
  - Inquisitor, Manticore, King Minos, Sphinx Glow Color: not mapped: gsm has one rare mob color
- Lootshare Display, Message, Damage Message, Message Text, Party Overlay: not mapped: no diana lootshare features
- HP Alert, Sound HP Alert: not mapped: no equivalent
- No Shuriken Overlay, Mobs to Check: not mapped: gsm's shuriken highlight is for sea creatures
- Mythos Mob Infos (mythosMobHp): not mapped: no mob hp overlay
- Spawn Title, Fade In, Stay, Fade Out (rareMobTitleFadeInTime, rareMobTitleStayTime, rareMobTitleFadeOutTime): newly mapped -> diana.rare_mobs[Popup], off when all three are 0 or when Spawn Title (rareMobSpawnTitle) is off. off is carried over too, gsm has it on by default. numbers, so SBO's title cant be turned off
- Spawn Messages (announceInqText, announceMantiText, announceKingText, announceSphinxText): not mapped: gsm sends no chat on its own
- Mob Kill Time Message, Send Message On Cocoon, Show Title On Cocoon: not mapped: no equivalent (slayer.cocoon_alert is for slayer bosses)
- Sphinx Solver (sphinxSolver): mapped -> diana.sphinx_answer, newly mapped -> diana. gsm prints the answer, it doesnt click

## Trackers

- Loot Tracker, Mob Tracker (lootTracker, mobTracker): mapped -> diana.show_loot (on when the loot tracker is shown, off when only the mob tracker is). gsm has one session tracker, the Total and Event views have no equivalent
  - fixed: a switched off Trackers sub now counts both as off
- CoA Tracker, Diana Stats Tracker, Magic Find Tracker: not mapped: no own huds (since counts are part of gsm's tracker)
- Playtime in Hours, Hide Unobtained Items, Combine LS Loot, Hide LS Stats, Loot, Mob and Stats Sort: not mapped: no tracker line settings
- Legacy Look, Compact Look, Font, Background, Background Opacity, Text Outline: not mapped: gsm huds share one look
- Prices, Bazaar Setting, Exclude CoA from Profit: not mapped: no price source setting
- Assume All LS, Four-Eyed Fish, Reset Session on Game Restart: not mapped: no equivalent

## Drops

- Rare Drop Announcer, Hilt Drop Message, Loot Screen Announcer, Crown Of Greed Title, Loot Party Announcer, Announced Drops: not mapped: gsm's rare_drop_popup only reads RARE DROP chat lines of any item, it misses lootshare and hilt drops and has no per drop pick
- Stats Message (sendSinceMessage): not mapped: gsm shows the mobs since count in the rare mob popup, no chat line
- Custom Drop Messages (6 texts): not mapped: no equivalent
- Medal Clips (medalEnabled, medalClips, duration, delay): not mapped: no Medal integration

## General

- Toggle Everything Off (toggleEverythingOff): not mapped: a pause switch, the saved settings are imported as they are
- Disable All New Settings: not mapped: SBO only
- Bobber Overlay (bobberOverlay): mapped -> fishing_extras, fishing_extras.extras with only Bobbin' Time, the other extras go off. gsm's Bobbin' Time hud counts the same bobbers but only shows while fishing with the enchant
- Legion Overlay (legionOverlay): not mapped: no legion counter
- Pickup Log Overlay (pickuplogOverlay): mapped -> item_pickup_log
- Hide Messages (hideMessages): mapped -> chat_filter, chat_filter.hide
  - diana (until config version 5) -> Ability cooldowns, warping, blocks in the way (the arrow hint, no burrow found and burrow defenders lines have no gsm option)
  - spade -> Ability cooldowns, blocks in the way, as picked in Spade Messages (hideSpadeMessages). arrow hint and no burrow found have no gsm option
  - warping -> warping
  - burrows with Mob dug picked in Burrow Messages (hideBurrowMessages) -> diana.hide[Common Mob Dig Messages]. burrow dug and burrow defenders have no gsm option
  - autopet -> Autopet, implosion -> ability hit counts, sacks -> sack changes
  - kill_combo: newly mapped -> Kill combos
  - burrow_loot, sphinx, lootshare, charm, cocoon, mob_tp: not mapped: no gsm option
- Assume Muted: not mapped: no equivalent
- Phoenix Announcer: not mapped: no equivalent
- Fast AOTV, Delay, Tick Jitter, Everywhere: not mapped: auto clicker
- Disable Achievements, Achievements Button: not mapped: SBO only
- Burrows per Hour sharing: not mapped: SBO only
- Chunk Cache (7 settings): not mapped: no chunk cache

## Keybinds

- Guess Warp (guessWarpKey): mapped -> diana.warp_key
- Rare Mob Warp, General Warp: not mapped: gsm's key only warps to guesses
- Send Coordinates (sendCoordsKey): mapped -> shortcuts.key_send_coords
- Sphinx Answer key: not mapped: clicks for you
- Clear Rare Mob and World Waypoints, Diana Guide: not mapped: no equivalent
- Loadout Keybinds (loadoutKeybinds): mapped -> wardrobe_keybinds (only turns it on)
  - Next Page, Previous Page, Loadout 1 to 12: mapped -> wardrobe_keybinds.next_page, previous_page, equip_1 to equip_12, only when Loadout Keybinds is on

## Party Commands

- Warp Party, Allinvite, Party Transfer, Promote/Demote, Ask Carrot, Time Check, Check Tps, Diana Party Commands, Block the user: not mapped: gsm's party commands are !dt, !coords, !ping, !fps, !help and fishing stats, none of these

## Themes

- Theme, Font, Window Size, Background Blur, Item Loading Animation: not mapped: look of SBO's own windows

## Debug

- all 8: not mapped: SBO internals

## Overlay positions (overlayData.json)

- Diana Loot, Diana Mobs: mapped -> diana.diana_hud (only while that tracker is shown, the mob tracker wins, default 10,10 is skipped)
- bobberOverlay: mapped -> fishing_extras.bobbin_hud
- pickuplog: mapped -> item_pickup_log.hud
- Diana Stats, Diana Chains, Diana MagicFind, Diana Crown Of Avarice, legionOverlay, lootshareParty, mythosMobHp, noShuriken: not mapped: no gsm hud for them
- fixed: SBO 0.8.1 keeps its data in `config/sbo/<uuid>/`. files there (and `dianaStats.json`, `sbocustomizer.json`) are now recognised as SBO's instead of reported as unknown. `config/sbo/themes/*.json` is still unknown

## Settings only in older configs (worklist rows, removed from SBO since)

- dianaBurrowGuess, dianaBurrowDetect, guessColor: mapped under their new names (spadeGuess, closeBurrowDetection, ClosestGuessColor)
- dianaMessageHider, hideAutoPetMSG, hideImplosionMSG, hideSacksMSG: mapped as hideMessages. folded into one list, so they cant be turned off in SBO
- hideOwnWaypoints (old list): not mapped: no setting
- dianaMultiBurrowGuess, focusedWarp, focusedColor, warpDelay, removeGuessDistance, removeRareMobwaypoint, allWaypointsAreInqs: not mapped: no equivalent
- guessLine, burrowLine, inqLine, dianaLineWidth: not mapped: no lines in gsm
- lootAnnouncerPrice, chimMessageBool, customChimMessage, announceKilltext: not mapped: drop announcer, see Drops
- inqSound, burrowSound, chimSound, relicSound, stickSound, sprSound and their volumes: not mapped: no custom sound files
- autoInvite, autoRequeue, scaleText, scaleIcon: not mapped: SBO party finder (autoRequeue requeues the SBO party, not a dungeon)
- itsAlwaysDiana, alwaysInSkyblock, debugMessages: not mapped: debug
