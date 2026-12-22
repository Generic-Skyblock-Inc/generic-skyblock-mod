# SkyOcean -> gsm

Checked against SkyOcean source at the 2026-12-07 commit, config version 15 (14 patches).
Files read: `config/skyocean/config.jsonc` (settings, overlay positions, inventory buttons), `config/skyocean/data/hotkeys.json` (hotkeys).
Keys below are the json keys (the Kotlin property names).

How the rules behave:
- a SkyOcean switch is only a take over source when its own rule gives true for a gsm target
- most gsm targets are one setting inside a bigger gsm feature. every such rule now also switches that gsm feature on when the SkyOcean option is on, and never switches it off when it is off
- where several SkyOcean switches feed one gsm switch (circle shapes, tooltip lines), each of them has its own rule, so each one that is on gets turned off in SkyOcean

## General (root)

- prefixGradient, clickablePrefix, modifyIndicator: not mapped: look of SkyOcean's own chat prefix and item marker
- disableMessageTextShadow: not mapped: removed from SkyOcean by config patch 9

## Chat

- enableSackNotification: mapped -> sacks, sacks.chat_items (sacks.display off)
  - sackNotificationItems: mapped -> sacks.items
- enableProfileInChat: not mapped: gsm has no profile icon in chat
- whiteNonMessage, piggyRepairHelper, replyBoop: not mapped: no equivalent
- hideBlazetekkMessages: not mapped: chat_filter has no such filter
- enableStylizedChatPrefixes, allowedStylizedChatPrefixes: not mapped: icon prefixes for channels. gsm's short prefixes sit inside player_chat_format, which also restyles ranks and levels
- enableBridgeFormatter, bridgeFormatterIgn, bridgeFormatterStylizedChatPrefix: not mapped: gsm has no guild bridge formatter
- markdownChat, allowUnderscoreItalic: not mapped: no equivalent

## Slayer

- enableBlazeHighlight: mapped -> slayer.attunement_highlights, fixed -> also turns slayer on
- highlightOwnBoss: mapped -> slayer.highlight_boss, fixed -> also turns slayer on
- highlightMini: mapped -> slayer.highlight_miniboss, fixed -> also turns slayer on
- highlightBigBoys: mapped -> slayer.highlight_big_boys, follows highlightMini like in SkyOcean (big boys are only checked inside the miniboss highlight)

## Fishing

- enableTrophyNumbers: mapped -> trophy_fish_tracker.compact_chat, fixed -> also turns trophy_fish_tracker on
- lavaReplacement: mapped -> lava_replacement
- fixBobber: mapped -> fishing_extras, fishing_extras.extras with only the Lava Bobber Fix, the other extras go off
- bobberTime: mapped -> bobber_timer, bobber_timer.bobber_timer
- hideOtherBobbers: mapped -> fishing_cleanup.hide_others_bobbers, fishing_cleanup
- hookTextScaleToggle, hookTextScale: not mapped: gsm does not scale the hook text
- hotspot.warning: mapped -> fishing_spots.hotspot_gone, fishing_spots
- hotspot found alert: SkyOcean has none, so every rule that turns fishing_spots on sets hotspot_found off
- hotspot.circleSurface: mapped -> fishing_spots.hotspot_circle, fishing_spots
- hotspot.circleOutline, hotspot.circleColumn: newly mapped -> fishing_spots.hotspot_circle, fishing_spots. before only circleSurface was a source, so an outline or column that was on stayed on in SkyOcean
- hotspot.hideParticles: mapped -> fishing_spots.hide_spot_particles (only with a circle shape on, as in SkyOcean)
- hotspot.surfaceTransparency, outlineTransparency, columnTransparency, circleMatchesPlayerY: not mapped: gsm draws one fixed circle
- hotspot.announce, hotspot.chatType: not mapped: gsm does not share hotspots in chat
- wormhole.warning: mapped -> fishing_spots.wormhole_gone, fishing_spots.wormhole_finder, fishing_spots
- wormhole.circleSurface: mapped -> fishing_spots.wormhole_finder, fishing_spots
- wormhole.circleOutline, wormhole.circleColumn: newly mapped -> fishing_spots.wormhole_finder, fishing_spots
- wormhole.hideParticles: not mapped: gsm needs the wormhole particles for its finder and only hides hotspot particles
- wormhole.color, transparencies, circleMatchesPlayerY: not mapped: fixed look in gsm

## Foraging

- hotfStackSize: mapped -> hotf.hotf_levels, fixed -> also turns hotf on
- hotfTotalProgress: mapped -> hotf.tooltip_details, fixed -> also turns hotf on
- hotfDisplayShiftCost: newly mapped -> hotf.tooltip_details, hotf (gsm's tooltip shows progress and a 10 level cost)
- hotfDisplayTotalLeft: not mapped: gsm's hotf tooltip has no cost to max line. fixed -> it no longer switches hotf.tooltip_details on by itself
- hotfReminder: mapped -> hotf.hotf_reminder, fixed -> also turns hotf on
- reminderTitle: newly mapped -> hotf.hotf_reminder, only when hotfReminder is on. gsm's reminder is a popup with a sound, it covers the title
- hotfRepeatReminder, hotfReminderInterval: not mapped: gsm reminds once
- galatea.muteThePhantoms: mapped -> galatea.silence_phantoms, fixed -> also turns galatea on
- galatea.moongladeBeaconColor, galatea.shulkerOverwrite: not mapped: no equivalent

## Garden

- pestWarning: mapped -> pests, pests.pest_warning. fixed -> no longer switches on pests.pest_hud, spawn_alert and crop_fever_alert, which SkyOcean never had. every other pest section is set off, as before
  - pestWarningAmount, pestWarningDelay: not mapped: gsm warns once at 4 or more pests
- pestBaitType: fixed -> no longer mapped (was pests.show_bait_type). SkyOcean shows a bait panel in the trap menu with click to take from sacks, gsm's bait targets are a suffix on a pest hud line. the old rule turned SkyOcean's panel off with nothing in its place
  - pestBaitAlignment: not mapped
- deskPestHighlight: mapped -> garden_menus.desk_pest_highlight, garden_menus
- crop_fever_effect.enabled: fixed -> no longer mapped (was pests, pests.coin_rain_overlay, pest_hud, spawn_alert, crop_fever_alert). SkyOcean's feature is a show: jackpot and rng sounds, music, colour cycling shader and coins falling down the screen. gsm's coin_rain_overlay is a countdown chip for the COIN RAIN chat line and crop_fever_alert is a title. the old rule turned the whole SkyOcean effect off
  - startingSound, rngSound, backgroundMusic, useRegularSounds, hueShiftingShader, shiftingShaderSpeed, coinRain, coinRainDuration, coinRainSpawnMultiplier: not mapped

## Inventory

- inventoryButtons: mapped -> inventory_buttons, and the 14 buttons go to the gsm button setup
- enabled (rarity outlines): mapped -> item_rarity
  - sampleAmount, sampleDistance, alphaCutoff, outlineAlpha, baseRarityGlint, kernelType, the per rarity colours: not mapped: gsm tints the slot, no outline shader
  - fixed (Kotlin only): `inventory.enabled` is the rarity outline switch, not a switch for the whole inventory category. an enabled only import with outlines off (the default) skipped every other `inventory.*` rule, and the planner counted the rest of the category as going off with it
- sackValue.*: not mapped: gsm has chest_value for any container, no sack only value panel
- sackHud.* and overlays.sackHud: not mapped: the tracked items are per profile ids in a data file, gsm's sack hud lists items by name
- minionHelper: not mapped: upgrade list in Crafted Minions, gsm's minion helper shows profit in the minion menu
- accessoriesHelper, disabledAccessoryIcons: not mapped: status icons on accessory bag slots, gsm has a missing accessories panel
- renderBehindBackgroundIfInactive: not mapped
- salvagingHelper and its options: not mapped: blocks salvaging by museum state, no equivalent

## Lore modifiers

- dungeonQuality: mapped -> dungeon_item_helpers.quality_tooltip, fixed -> also turns dungeon_item_helpers on
- enableStoragePreview: mapped -> container_preview, container_preview.storage_pages
- museumDonation: mapped -> museum_overlay.donated_tooltip, museum_overlay
- dyeHex: mapped -> tooltip_info.dye_hex, tooltip_info
  - dyePosition: not mapped: fixed spot in gsm
- enableDrillCleanup, compactLevelBars, prehistoryEggBlocksWalked, midasBidBreakdown: not mapped: no equivalent

## Mining

- modifyCommissions: mapped -> commission_waypoints.highlight_done, highlight_progress. fixed -> also turns commission_waypoints on. that feature is off by default in gsm, so the old rule turned SkyOcean's highlight off with nothing running in gsm. gsm's emissary and base camp waypoints come on with it at their defaults
- chAreaWalls: mapped -> crystal_hollows.area_walls, crystal_hollows
- puzzlerSolver: mapped -> dwarven_solvers.puzzler_solver, dwarven_solvers
- fetchurHelper: mapped -> dwarven_solvers.fetchur_solver, dwarven_solvers
- forgeReminder: mapped -> forge.forge_ready_alerts, forge
  - forgeReminderDelay -> forge.reminder_delay, forgeReminderAction -> forge.reminder_action, forgeReminderBusy -> forge.skip_when_busy
- hotmStackSize: mapped -> hotm_helper.show_levels, hotm_helper
- hotmTotalProgress: mapped -> hotm_helper.powder_tooltip, hotm_helper
- hotmDisplayShiftCost, hotmDisplayTotalLeft: newly mapped -> hotm_helper.powder_tooltip, hotm_helper (gsm's tooltip has next level, next 10 and to max)
- hotmReminder: mapped -> hotm_helper.upgrade_reminder, hotm_helper
- reminderTitle: newly mapped -> hotm_helper.upgrade_reminder, only when hotmReminder is on
- hotmRepeatReminder, hotmReminderInterval: not mapped: gsm reminds once
- metalDetectorSolver: mapped -> metal_detector
- showTitleOnFind: mapped -> metal_detector.found_alert
- playDingOnFind: newly mapped -> metal_detector.found_alert, only when showTitleOnFind is on. gsm's found alert is title and sound in one switch
- retexture.*: not mapped: gsm has no block retextures
- scatha.wormAnnouncer -> scatha, scatha.spawn_alert; scatha.wormCooldown -> scatha.cooldown_alert; scatha.replacePetMessage -> scatha.replace_pet_message; scatha.petDropTitle -> scatha.pet_drop_alert: mapped
- mineshaft.shaftAnnouncement: mapped -> mineshaft.announce_type, mineshaft
  - shaftAnnounceType -> mineshaft.share_shaft (PARTY only), showTitle -> mineshaft.title_types (all types)
- mineshaft.corpseWaypoint: mapped -> mineshaft.corpse_waypoints, mineshaft
- mineshaft.keyAnnouncement: mapped -> mineshaft.missing_keys_alert, fixed -> also turns mineshaft on (off by default in gsm)
- mineshaft.mineshaftFoundPity: not mapped: gsm shows the pity on its mineshaft hud, no chat line when a shaft is found

## Hotkeys

- enabled: mapped -> command_hotkeys. plain hotkeys (one key, runs a command, always active, not menu only) go to the gsm hotkey setup
- hotkeys with island or other conditions, key combos, menu only keys and non command actions: not carried, gsm hotkeys are one key and one command
- sequenceInputDelay: not mapped

## Text replacements

- enabled, outsideSkyblock and the data file: not mapped: entries are styled components with case and whole word options. gsm's chat_ruleset.replacements is a plain old=new list and the stored format could not be checked against a real file

## Gambling

- dungeonsGambling, gamblingInCroesus, vanguardGambling, vanguardHideChat, times and modes: not mapped: case opening animations, no equivalent

## Environmental

- hideLightning: mapped -> no_render.lightning, no_render (also read from `misc.hideLightning`, where configs before patch 13 kept it)
- islandCloudHider: not mapped: gsm has no cloud hider
- netherFogDarkening, netherFogScale: not mapped: darkens the crimson isle sky colour. gsm's no_render.nether_fog_darkening is about fog distance, a different thing
- weather options and the per island alert file: not mapped: gsm's weather_alert picks alerts by weather name, no per island and intensity rules

## Misc

- hideEntityFire: mapped -> no_render.entity_fire, no_render
- hideImplosions: newly mapped -> no_render.explosions, no_render. gsm hides every explosion particle, SkyOcean only small ones near wither blade users. same mapping as the SkyHanni and Odin hide explosion options
- transparentArmorSelf, transparentArmorOthers: mapped -> no_render.own_armor, no_render.others_armor, only at 0 (gsm hides, it has no partial transparency)
- previousServer: mapped -> previous_servers.warn_rejoin, previous_servers
  - previousServerTime -> previous_servers.warn_window (seconds to minutes)
- anvilHelper: mapped -> anvil_helper.highlight_matches, anvil_helper
- itemStarStacksize: mapped -> item_badges.stars, fixed -> also turns item_badges on
- showHiddenPetCandy: mapped -> pet_extras.candy_count, fixed -> also turns pet_extras on
- ministerInCalendar: not mapped: gsm shows the minister on the mayor hud, not in the calendar menu
- museumArmourPieces: not mapped: lists a set's pieces in the tooltip, gsm highlights museum slots
- queueEstimation: not mapped: no queue time estimate in gsm
- revertMasterStars, fullTextShadow, showOwnNameTag, customizationVanillaIntegration, totemAnimation, ratHitbox, stereoPantsMute, quickJoin options: not mapped: no equivalent
- item search options (itemSearchItemHighlight, itemSearchHighlightMode, highlightTime, useReiSearchBar, preserveLastSearch, itemSearchWarpToIsland, itemSearchMuseumIntegration): not mapped: settings of SkyOcean's item search command
- mob_icons.*: not mapped: no mob type icons in gsm
- fun.*: not mapped: player animals

## Craft helper (misc.crafthelper)

- enabled: mapped -> craft_helper
- enableOverlay: newly mapped -> craft_helper (turns it on). gsm's craft helper is a hud, and SkyOcean's overlay runs without `enabled`
- quickSet: mapped -> craft_helper.quick_set
- hideCompleted: mapped -> craft_helper.hide_completed
- rawFormatterHideCompleted: newly mapped -> craft_helper.hide_completed (was only read, never a take over source)
- disallowedSources: mapped -> craft_helper.count_sacks, craft_helper.count_storage
- parentAmount: not mapped: changes how amounts are counted. gsm's show_parent_amount shows the in between craft lines, a different thing
- noRootItems, position, margin, formatter, overlayBackground, compactedCutoffDegree, doneNotificationConfig (old doneMessage): not mapped: layout and notification options gsm does not have

## Overlays and buttons (hidden)

- overlays.craftHelper: mapped -> craft_helper.hud (position, scale and alignment, skipped while unmoved)
- overlays.cropFeverCoinRain, overlays.mamow, overlays.sackHud: not mapped: their features are not mapped
- buttons.button0 to button13: carried as gsm inventory buttons (command and vanilla icon). title pattern and tooltip are not carried
