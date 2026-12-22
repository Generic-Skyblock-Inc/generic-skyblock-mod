# skyblocker -> gsm mapping

paths are json paths in config/skyblocker.json unless a file is named
"also turns the feature on" means the switch works on its own in skyblocker, so it now enables the gsm feature it sits under
enum, number, color and text options can be imported but never switched off in skyblocker, only `true` switches are

## general

enableTips: not mapped: gsm has no tips
acceptReparty: not mapped: gsm has no reparty accept
speedPresets.enableSpeedPresets: not mapped: gsm has no rancher speed presets
shortcuts.enableCommandShortcuts: mapped -> command_aliases (needs enableShortcuts on too), entries from shortcuts.json carry over
shortcuts.enableKeyBindingShortcuts: mapped -> command_hotkeys (needs enableShortcuts on too), entries from shortcuts.json carry over
shortcuts.enableShortcuts: not mapped: master switch only read by the two rules above
shortcuts.enableCommandArgShortcuts: not mapped: gsm aliases have no argument shortcuts
quiverWarning.enableQuiverWarning: mapped -> quiver_hud, quiver_hud.low_arrows_alert
  newly mapped -> quiver_hud.no_arrows_alert (skyblocker warns at 50, 10 and empty)
  enableQuiverWarningInDungeons, enableQuiverWarningAfterDungeon: not mapped: gsm has no dungeon specific quiver warning
itemList.enableItemList: mapped -> item_list
  enableRecipeBook, enableCollapsibleEntries: not mapped: no gsm setting
itemTooltip price lines (enableNPCPrice, enableMotesPrice, enableAvgBIN, enableLowestBIN, enableBazaarPrice, enableEstimatedItemValue): mapped -> item_value_tooltip and its matching toggle
itemTooltip.enableObtainedDate: mapped -> item_value_tooltip.obtained_date, fixed -> also turns the feature on
itemTooltip.enableCraftingCost: mapped -> item_value_tooltip.craft_cost, fixed -> also turns the feature on unless OFF
itemTooltip.avg: not mapped: gsm shows every average
itemTooltip.enableGeorgePrice: mapped -> pet_extras, pet_extras.george_price
itemTooltip.enableStackingEnchantProgress, enableEvolvingItemProgress, enableExoticTooltip: mapped -> tooltip_info and its matching toggle
itemTooltip.dungeonQuality: mapped -> dungeon_item_helpers.quality_tooltip, fixed -> also turns the feature on
itemTooltip.enableMuseumInfo: mapped -> museum_overlay.donated_tooltip, fixed -> also turns the feature on
itemTooltip.enableAccessoriesHelper: not mapped: gsm has no owned or upgrade status line in accessory tooltips (still read by the accessory widget rule)
itemTooltip.showEssenceCost: not mapped: gsm has no essence cost tooltip
itemInfoDisplay.itemRarityBackgrounds: mapped -> item_rarity
  itemBackgroundOpacity: newly mapped -> item_rarity.opacity (clamped to 0.1 to 0.65)
  itemBackgroundStyle, itemRarityBackgroundsLegacyColors, jacobMedalBackgrounds, legacyAttributeBackgrounds: not mapped: no gsm setting
itemProtection (slotLockStyle, displayChatNotification, protectValuableConsumables), lockedSlots, protectedItems: not mapped: gsm keeps locked slots and protected items in its own store, the importer has no channel for them
wikiLookup.enableWikiLookup: mapped -> wiki_lookup
specialEffects (rareDropEffects, rareDungeonDropEffects, rareDyeDropEffects, trophyDropEffects): mapped -> rare_drop_popup
  displayItemName: mapped -> rare_drop_popup.item_animation_name
customArmorTrims and the other item customisation maps: not mapped: gsm has no item customisation import

## uiAndVisuals

compactorDeletorPreview: mapped -> container_preview.compactors, fixed -> also turns the feature on
backpackPreviewWithoutShift: not mapped: only changes the shift requirement, skyblocker has no preview switch
fancyCraftingTable: mapped -> fancy_crafting_table
hideStatusEffectOverlay: mapped -> no_render, no_render.status_effects
hideEmptyTooltips: mapped -> no_render, no_render.empty_tooltips
flameOverlay.flameHeight: newly mapped -> no_render, no_render.low_fire (on when below 100, gsm lowers by a fixed amount)
  flameOpacity: not mapped: gsm has no fire opacity
swingOnAbilities, nightVisionStrength, dontStripSkinAlphaValues, showEquipmentInInventory, cancelComponentUpdateAnimation, showCustomizeButton, showConfigButton, trueQuiverCount, skyblockInventoryScreen: not mapped: no gsm equivalent
chestValue.enableChestValue: mapped -> chest_value
  color, incompleteColor: not mapped: no gsm setting
itemCooldown.enableItemCooldowns: mapped -> item_cooldowns
museumOverlay: mapped -> museum_overlay
slotText.slotTextMode: mapped -> item_badges (ENABLED on, DISABLED off, the hold and toggle modes leave gsm as it is)
  textEnabled only holds kinds the player changed, a missing one is on. the rules below read it from slotTextMode, say nothing when the mode is DISABLED and carry an off over too
  textEnabled.pet_level, enchantment_level, enchantment_abbreviation: mapped -> item_badges.pet_level, book_tier, book_initials
  textEnabled.minion_level, potion_level, new_year_cake_year: newly mapped -> item_badges.minion_and_cake (off only when all three are off)
  textEnabled.skill_level, collection: newly mapped -> item_badges.menu_level (off only when both are off)
  textEnabled.hotm_perk_level: mapped -> hotm_helper.show_levels, also turns hotm_helper on when it is shown
  textEnabled.hotf_perk_level: mapped -> hotf.hotf_levels, also turns hotf on when it is shown
  other textEnabled kinds, slotTextToggled: not mapped: no matching gsm badge, slotTextToggled is runtime state
storageOverlay.enabled: mapped -> storage_overlay
  storagesPerRow: newly mapped -> storage_overlay.columns (0 means no limit in skyblocker and is skipped)
  backpackWidth, rememberSearch, rememberOpened: not mapped: no gsm setting
inventorySearch.enabled: newly mapped -> container_search (off when OFF)
  ctrlK: newly mapped -> container_search.focus_key (k when on, f when off)
  clickableText: not mapped: no gsm setting
radialMenu: not mapped: gsm has no radial menu
titleContainer: not mapped: gsm has no title container
tabHud.tabHudEnabled: mapped -> tab_hud (only when skyblocker replaced the tab list), tab_hud.visibility
  tabHudScale, showVanillaTabByDefault: read by other rules
  style, displayIcons, compactWidgets, enableHudBackground, defaultPositioning: not mapped: no gsm setting
fancyAuctionHouse.enabled: mapped -> fancy_auction_house
  highlightCheapBIN: mapped -> market_overlay, market_overlay.highlight_ah_deals
bars.enableBars: mapped -> status_bars, bars shown come from status_bars.json
  enableBarsRift, vanilla style mana bar options, intelligenceDisplay, barPositions: not mapped: no gsm setting
waypoints.enableWaypoints: mapped -> waypoints, groups from waypoints.json carry over
  enableChatWaypoints, waypointType, waypointActivationRadius: mapped -> waypoints.read_chat, beacon, route_reach
  renderLine: not mapped: the route line is not a gsm beacon or tracer
  lineColor, lineWidth, allowSkippingWaypoints, allowGoingBackwards: not mapped: no gsm setting
teleportOverlay.enableTeleportOverlays: mapped -> teleport_overlay with color, wither_impact, sinseeker_scythe, transmission, box_style
  showWhenInAir, enableWeirdTransmission: not mapped: no gsm setting
smoothAOTE (the five enable switches): mapped -> client_tweaks, client_tweaks.smooth_teleport
  predictive, thirdPerson, maximumAddedLag: not mapped: no gsm setting
searchOverlay.enableBazaar, enableAuctionHouse: mapped -> search_overlay, search_overlay.bazaar, auction_house
  maxSuggestions: newly mapped -> search_overlay.suggestions
  enableMuseum, enableIronmanAuctionHouse, history and command options: not mapped: gsm search overlay covers bazaar and auction house only
bazaarQuickQuantities.enabled: mapped -> bazaar_quick_quantities, close_sign_on_use
  slot1Quantity, slot2Quantity, slot3Quantity: newly mapped -> bazaar_quick_quantities.amounts ("28, 2240, 256")
inputCalculator: mapped -> input_calculator, require_equals, close_with_enter
compactDamage.enabled: mapped -> compact_damage
  maxPrecision: newly mapped -> compact_damage.precision
  damage colors: not mapped: no gsm setting
healthBars.enabled: mapped -> mob_health_bars, skip_full_health, keep_numbers
  scale, applyToHealthOnlyMobs, bar colors: not mapped: no gsm setting
itemPickup.enabled: mapped -> item_pickup_log (the widget file wins when present)
gyroOverlay.gyroOverlayMode: mapped -> gyrokinetic_wand.gyro_preview, fixed -> also turns the feature on unless OFF
  gyroOverlayColor: mapped -> gyrokinetic_wand.gyro_ready_color

## helpers

enableNewYearCakesHelper: mapped -> reminders.new_year_cake_helper, fixed -> also turns the feature on
enableBitsTooltip: mapped -> bits_shop_value
enableWardrobeHelper: mapped -> wardrobe_keybinds
enableAnvilHelper: mapped -> anvil_helper
enableCopyUnderbidPrice: newly mapped -> auction_helpers, auction_helpers.auto_copy_underbid (turning the gsm feature on also brings its auction hud and alerts)
enableAccessoriesHelperWidget: mapped -> accessory_helper (needs the tooltip switch on too)
enableDateCalculator: mapped -> tooltip_info, tooltip_info.countdown_ends
mythologicalRitual.enableMythologicalRitualHelper: mapped -> diana
experiments (three solvers): mapped -> experiment_solvers, superpairs_items, superpairs_highlights, block_wrong
jerry.enableJerryTimer: mapped -> mayor.hidden_jerry_timer, fixed -> also turns the feature on
fishing.enableFishingHelper: mapped -> bobber_timer, bobber_timer.bite_title
fishing.enableFishingTimer: mapped -> bobber_timer, bobber_timer.bobber_timer (the widget file wins when present)
fishing.hideOtherPlayersRods: mapped -> fishing_cleanup
fishing.seaCreatureTimerNotification: mapped -> barn_timer
fishing.seaCreatureCapNotification: mapped -> barn_timer.personal_cap_alert, fixed -> also turns the feature on
fishing.fishingHookDisplay: not mapped: enum, no matching gsm setting
fishing.timerLength: not mapped: creature lifetime, gsm setting is warning seconds
fishing.minimumNotificationRarity: not mapped: rarity threshold, gsm picks creatures by name
fairySouls.enableFairySoulsHelper: mapped -> fairy_souls, show_found
  highlightOnBingo, highlightOnlyNearbySouls: not mapped: no gsm setting
chocolateFactory.enableChocolateFactoryHelper: mapped -> chocolate_factory, time_tower_reminder, stray_rabbit_sound
chocolateFactory.enableEggFinder: mapped -> hoppitys_hunt
  sendEggFoundMessages, waypointType, showThroughWalls: not mapped: no matching gsm setting
carnival.zombieShootoutHelper: mapped -> carnival.shootout_highlight, fixed -> also turns the feature on
carnival.catchAFishHelper: not mapped: gsm has no catch a fish helper
bazaar.enableOrderTracker: mapped -> bazaar_order_tracker
bazaar.enableBazaarHelper: mapped -> market_overlay, market_overlay.highlight_orders
bazaar.enableBazaarMax, enableReorderHelper: mapped -> bazaar_quick_quantities, bazaar_max, reorder_helper
greatSpookEvent.enableMathTeacherHelper: newly mapped -> spooky_festival.math_solver, fixed -> turns spooky_festival on when on, no longer switches the whole gsm feature off when off
centuryRaffle.enableRaffleTaskHighlight: mapped -> century_raffle.raffle_tasks, fixed -> also turns the feature on
centuryRaffle.enableRaffleRewardHighlight: not mapped: gsm has no raffle reward highlight
buildersWand: not mapped: gsm has no builders wand preview
itemPrice.enableItemPriceLookup: not mapped: skyblocker keys live in options.txt, nothing to carry over

## eventNotifications

events.Dark Auction: mapped -> skyblock_events, skyblock_events.dark_auction_alert
events (new year, spooky, season of jerry, zoo, cult, fishing festival, mining fiesta, election, harvest feast, hoppity, workshop, mayor jerry, year of the pig): mapped -> skyblock_events, skyblock_events.other_event_alerts
events.Jacob's Farming Contest: newly mapped -> garden_alerts, garden_alerts.jacob_countdown_alert
reminderSound: mapped -> skyblock_events.alert_sound
criterion: read by the rules above (NONE turns the reminders off)
reminderTimes: not mapped: gsm has one lead time, not a list per event

## dungeons

dungeonMap.enableMap: mapped -> dungeon_map with player_heads, show_room_labels, room_text, show_checkmarks, show_border, map_hud
  hideCheckmarks: fixed -> show_checkmarks goes off only while showRoomLabels is on, as in skyblocker
  showScoreMap, showSelfHead, backgroundBlur: not mapped: no matching gsm setting
leapOverlay.enableLeapOverlay: mapped -> spirit_leap, spirit_leap.vanilla_menu
  enableLeapMessage: mapped -> spirit_leap.party_chat
  leapMessage: newly mapped -> spirit_leap.party_message ([name] becomes {name})
  showMap: newly mapped -> spirit_leap.map_leap
  leapKeybinds, scale: not mapped: gsm leap keys are key binds, no on off switch or scale
puzzleSolvers (tic tac toe, three weirdos, creeper, blaze, boulder, ice fill, silverfish, trivia, teleport maze): mapped -> dungeon_puzzles and its matching toggle
puzzleSolvers.waterboardOneFlow: newly mapped -> dungeon_puzzles, dungeon_puzzles.water_board
  previewWaterPath: mapped -> dungeon_puzzles.water_path
  previewLeverEffects: newly mapped -> dungeon_puzzles.water_preview
theProfessor.fireFreezeStaffTimer: mapped -> professor_helper, fire_freeze_alert
theProfessor.floor3GuardianHealthDisplay: mapped -> floor_boss_solvers.guardian_health, fixed -> also turns the feature on
livid.enableLividColorGlow: newly mapped -> floor_boss_solvers, floor_boss_solvers.livid_highlight
livid.enableLividColorBoundingBox: fixed -> floor_boss_solvers.livid_highlight is on when the glow or the box was on, also turns the feature on
livid.enableLividColorTitle: mapped -> floor_boss_solvers.livid_title, fixed -> also turns the feature on
livid.customColor: mapped -> floor_boss_solvers.livid_color (when enableSolidColor is on)
livid.enableLividColorText, lividColorText: not mapped: gsm sends no livid color chat message
terminals (solveColor, solveSameColor, solveOrder, solveStartsWith): mapped -> terminal_solvers, solved_terminals
  blockIncorrectClicks: newly mapped -> terminal_solvers.block_wrong
devices (simon says, lights on, arrow align, target practice): mapped -> device_solvers and its matching toggle
terminalHud.enableTerminalHud: mapped -> terminal_progress
  showTerminalStatus, showPlayerAtTerminal, showTerminals, showDevice, showLevers, showGate: not mapped: gsm terminal hud has no line filters
goldor.enableGoldorWaypoints: mapped -> terminal_progress.inactive_waypoints, fixed -> also turns the feature on
  waypointType: not mapped: no gsm setting
secretWaypoints.enableSecretWaypoints: mapped -> secret_waypoints with labels, chests, items, bats, essence, redstone_keys, levers, fairy_souls, adaptive_box_size, filled
secretWaypoints custom kinds (aotv, pearl, superboom, stonk, entrance, prince, default): mapped -> dungeon_waypoints, dungeon_waypoints.shown_types
secretSync: not mapped: gsm has no secret sync
rareRoomAlert.enabled: mapped -> room_info, room_info.rare_room_alert
  showForTrinity, showForTomioka, showForDuncan: not mapped: gsm alert has no per room switches
mimicMessage.sendMimicMessage, princeMessage.sendPrinceMessage: mapped -> mimic_detector, mimic_detector.party_chat
batMessage.sendBatMessage: mapped -> mimic_detector.bat_alerts, fixed -> also turns the feature on
doorHighlight.enableDoorHighlight: mapped -> dungeon_highlights.door_highlight, fixed -> also turns the feature on
  doorHighlightType: not mapped: no gsm setting
dungeonScore.enableScoreHUD: mapped -> dungeon_score, dungeon_score.position
dungeonScore.enableDungeonScore270Title, enableDungeonScore300Title: mapped -> dungeon_score.alert_s, alert_s_plus, fixed -> also turn the feature on
  the 270 and 300 message and sound switches turn alert_s and alert_s_plus on too, gsm only sends the message and plays the sound with the alert on
dungeonScore.enableDungeonScore270Message: mapped -> dungeon_score.party_chat, fixed -> also turns the feature on
dungeonScore.enableDungeonScore300Message: newly mapped -> dungeon_score, dungeon_score.party_chat (was only read, so it never switched off)
dungeonScore.dungeonScore270Message, dungeonScore300Message: fixed -> dungeon_score.message_s, message_s_plus with [score] replaced by 270 and 300
dungeonScore.enableDungeonScore270Sound: newly mapped -> dungeon_score, dungeon_score.alert_sound
dungeonScore.enableDungeonScore300Sound: fixed -> dungeon_score.alert_sound is on when either sound was on, also turns the feature on
dungeonScore.enableDungeonCryptsMessage: mapped -> crypt_reminder, newly mapped -> crypt_reminder.crypt_party_chat
  dungeonCryptsMessage: mapped -> crypt_reminder.crypt_message
  dungeonCryptsMessageThreshold: not mapped: score threshold, gsm reminds by run time or boss entry
dungeonChestProfit.enableProfitCalculator: mapped -> chest_profit, reward_chest_profit, count_essence
dungeonChestProfit.croesusProfit: mapped -> chest_profit.croesus_profit, fixed -> also turns the feature on
  includeKismet, neutralThreshold, colors: not mapped: no gsm setting
croesusHelper: mapped -> chest_profit.croesus_run_states, fixed -> also turns the feature on
salvageHelper, sellableItemsHighlighter: mapped -> dungeon_item_helpers.salvage_highlight, sellable_highlight, fixed -> also turn the feature on
  onlyHighlightDonatedItems: not mapped: no gsm setting
bloodCampHelper: mapped -> blood_camp
playerSecretsTracker: mapped -> run_summary, run_summary.parts "Secrets per Player"
classBasedPlayerGlow: mapped -> dungeon_teammates.class_boxes, fixed -> also turns the feature on
starredMobGlow: fixed -> dungeon_highlights.highlight_starred is on when the glow or the boxes were on, also turns the feature on
starredMobBoundingBoxes: newly mapped -> dungeon_highlights, dungeon_highlights.highlight_starred
highlightDoorKeys: mapped -> dungeon_highlights.highlight_keys, fixed -> also turns the feature on
fancyPartyFinder: mapped -> party_finder
dungeonSplits: mapped -> run_timer, run_timer.lines, run_summary (the widget file wins when present)
allowDroppingProtectedItems: not mapped: gsm item protection has no dungeon exception
hideSoulweaverSkulls: not mapped: gsm does not hide soulweaver skulls

## chat

hideAbility, hideAutopet, hideCombo, hideHeal, hideImplosion, hideTeleportPad, hideShowOff, hideDeath: mapped -> chat_filter, chat_filter.hide
hideAds: mapped -> chat_filter, chat_filter.built_in, built_in_hub_only
hideAOTE: newly mapped -> chat_filter, chat_filter.hide "blocks in the way"
hideMoltenWave, hideSpiritSceptre, hideToggleSkyMall, hideToggleLottery, hideToggleBeekeeper: fixed -> were only read into chat_filter.hide, now also turn chat_filter on
hideRareCrops, hideMimicKill, hideMana, hideDungeonBreaker, hideCritterCapture: not mapped: gsm chat filter has no such entry
skyblockXpMessages: not mapped: gsm shows these only inside skill_progress, which would add a skill hud skyblocker never had
confirmationPromptHelper, toastDisplayDuration, chatRuleConfig.announcementLength: not mapped: no gsm equivalent
chat_rules.json: mapped -> chat_ruleset (first three filters and three alerts)

## crimsonIsle

kuudra.supplyWaypoints, ballistaBuildWaypoints: mapped -> kuudra_waypoints.supply_waypoints, build_piles, fixed -> also turn the feature on
kuudra.safeSpotWaypoints, pearlWaypoints: mapped -> kuudra_pearls.safe_spots, pearl_waypoints, fixed -> also turn the feature on
kuudra.noArrowPoisonWarning, dangerWarning: mapped -> kuudra_alerts.arrow_poison_warning, danger_warning, fixed -> also turn the feature on
  arrowPoisonThreshold: newly mapped -> kuudra_alerts.arrow_poison_minimum
kuudra.kuudraGlow: mapped -> kuudra_hitbox
kuudra.fuelWaypoints, suppliesAndFuelWaypointType: not mapped: gsm has no fuel waypoints
dojo (seven helpers): mapped -> dojo_helpers and its matching toggle, fixed -> also turn the feature on
extendNetherFog: mapped -> no_render, no_render.nether_fog_darkening

## mining

enableDrillFuel: mapped -> pickaxe_ability.fuel_bar, fixed -> also turns the feature on
pickobulusHelper.enablePickobulusHelper: mapped -> pickaxe_ability.pickobulus_preview, fixed -> also turns the feature on
  hideHudOnCooldown: not mapped: no gsm setting
callMismyla, redialOnBadSignal: not mapped: gsm has no mismyla call or redial
dwarvenMines.solveFetchur, solvePuzzler: mapped -> dwarven_solvers.fetchur_solver, puzzler_solver, fixed -> also turn the feature on
dwarvenMines.enableCarpetHighlighter: not mapped: gsm has no carpet highlighter
crystalHollows.metalDetectorHelper: mapped -> metal_detector
crystalHollows.chestHighlighter: mapped -> powder_chests
  chestHighlightColor: newly mapped -> powder_chests.color
crystalHollows.enablePowderTracker: mapped -> powder_session (the widget file wins when present)
  countNaturalChestsInTracker, powderTrackerFilter: not mapped: no gsm setting
crystalHollows.nucleusWaypoints: not mapped: gsm has no nucleus waypoints
crystalsHud.enabled: newly mapped -> crystal_hollows (the gsm map shows whenever the feature is on, the widget file wins when present)
  mapScaling: read for the map size, showLocations, locationSize, x, y: not mapped: old fields, position comes from the widget file
crystalsWaypoints.enabled: mapped -> crystal_hollows, newly mapped -> crystal_hollows.mark_areas
crystalsWaypoints.findInChat, wishingCompassSolver: mapped -> crystal_hollows.read_chat, wishing_compass, fixed -> also turn the feature on
crystalsWaypoints.shareFairyGrotto: not mapped: gsm does not share fairy grottos
commissionWaypoints.mode: mapped -> commission_waypoints, dwarven, glacite, base_camp, emissaries, hide_emissaries_with_pigeon. the area that was not picked goes off
  useColor: not mapped: no gsm setting
commissionHighlight: mapped -> commission_waypoints.highlight_done, fixed -> also turns the feature on
glacite.coldOverlay: mapped -> cold.cold_overlay, fixed -> also turns the feature on
glacite.fossilSolver: mapped -> fossil_solver
glacite.solveFossilMuncher: not mapped: gsm has no fossil muncher solver
glacite.enableCorpseFinder: mapped -> mineshaft, mineshaft.corpse_waypoints, fixed -> mineshaft.corpse_chat now comes from here (the corpse finder is what offers the share message)
glacite.enableParsingChatCorpseFinder: fixed -> no longer mapped, it reads corpse coordinates from chat, gsm corpse_chat is the share button
glacite.enableCorpseProfitTracker: newly mapped -> mineshaft (the gsm corpse profit hud has no toggle of its own)
  forceEnglishCorpseProfitTracker: not mapped: no gsm setting
glacite.autoShareCorpses: not mapped: automation
blockBreakPrediction: not mapped: gsm has no block break prediction

## farming

pestHighlighter.enabled: mapped -> pests, pests.highlight_pests, stereo_helper, vinyl, contest
mouseLock.lockMouseGroundOnly: mapped -> farming_mouse_lock.ground_only (feature left as is, the skyblocker lock is key driven)
mouseLock.lockMouseTool: not mapped: full lock while holding a tool, the gsm automatic mode only reduces sensitivity
plotsWidget.enabled: mapped -> plots, plots.parts "Plot Map"
  closeScreenOnPlotClick, x, y: not mapped: no gsm setting
visitorHelper.enabled: mapped -> visitors, show_shopping_list, outside_garden
  showInStacks: not mapped: no gsm setting
greenhouse.enabled: mapped -> greenhouse_helper, mutation_spots

## foraging

enableTreeFelledNotification: mapped -> tree_progress.tree_felled_alert, fixed -> also turns the feature on
moongladeMarsh.solveForestTemplePuzzle, enableLushlilacHighlighter, enableSeaLumiesHighlighter, enableTunerSolver: mapped -> galatea and its matching toggle, fixed -> also turn the feature on
  seaLumiesMinimumCount: newly mapped -> galatea.sea_lumies_minimum
moongladeMarsh.enableTreeBreakProgress, enableSweepDetailsWidget (old fields): mapped -> tree_progress.tree_progress, sweep_details, fixed -> also turn the feature on
torrhusCanyon.solveDesertTemplePuzzles, enableRubyVeilshroomHighlighter, enableHoneyhiveHighlighter: mapped -> torrhus_canyon and its matching toggle, fixed -> also turn the feature on
sweepOverlay.enableSweepOverlay: mapped -> tree_progress.sweep_overlay, fixed -> also turns the feature on
  sweepOverlayColor: newly mapped -> tree_progress.sweep_overlay_color
  enableThrownAbilityOverlay: not mapped: gsm has no thrown ability overlay

## hunting

huntingBox.enabled: mapped -> hunting_menus.hunting_box_helper, fixed -> also turns the feature on
lassoHud.enabled (old field): mapped -> lasso_timer (the widget file wins when present)
moongladeMobs.silencePhantoms: mapped -> galatea.silence_phantoms, fixed -> also turns the feature on
moongladeMobs and torrhusMobs highlights (hideonleaf, shellwise, coralot, invisibug, hideonsun, blue jay): mapped -> shard_mob_highlights and its matching toggle, fixed -> also turn the feature on
  the six glow and highlight colors: newly mapped -> shard_mob_highlights.*_color
floorDrops.highlightFloorDrops: newly mapped -> shard_labels, shard_labels.floor_drop_labels (gsm labels the same floor drops)
  floorDropHighlightColor: not mapped: gsm labels have no color setting
safari (silencePhantoms, highlightSparklingCritters, critterCapsuleHelper): not mapped: gsm silences phantoms on galatea only, has no sparkling critter highlight and no capsule landing preview
cavernBiome, forestBiome, hauntedBiome highlights: not mapped: gsm has no rockmite mound, hideonfloor, duplico or bloodbat highlight
icyBiome.hideColdOverlay: not mapped: no gsm setting

## otherLocations

barn.enableGlowingMushroomHelper: not mapped: gsm has no glowing mushroom highlight
barn.enablePeltAnimalHighlighter: mapped -> trapper_helpers, newly mapped -> trapper_helpers.highlight_animal
barn.enableCallTrevorMessage: mapped -> trapper_helpers.call_trevor, fixed -> also turns the feature on
barn.solveHungryHiker, solveTreasureHunter: mapped -> island_helpers and its matching toggle
rift.mirrorverseWaypoints: mapped -> mirrorverse, mirrorverse_waypoints
rift.blobbercystGlow: mapped -> colosseum.blobbercyst, fixed -> also turns the feature on
rift.enigmaSoulWaypoints, highlightFoundEnigmaSouls: mapped -> enigma_souls, show_found
rift.autoDetectMcGrubber, mcGrubberStacks: not mapped: no gsm equivalent
end.enableEnderNodeHelper: mapped -> zealots_and_nodes, ender_nodes
end.waypoint: mapped -> zealots_and_nodes.protector_waypoint, fixed -> also turns the feature and protector_tracker on
end.hudEnabled, zealotKillsEnabled, protectorLocationEnabled (old fields): mapped -> zealots_and_nodes, zealot_counter, protector_tracker (the widget file wins when present)
end.muteEndermanSounds: newly mapped -> slayer_cleanup, slayer_cleanup.mute_enderman_sounds
end.enderNodeWaypointType: not mapped: no gsm setting
spidersDen.relics: mapped -> spiders_den, show_found_relics

## slayers

enableHud: mapped -> slayer, slayer.quest_tracker, slayer.slayer hud position
bossSpawnAlert: mapped -> slayer.spawn_and_kill_popups (with enableHud)
miniBossSpawnAlert: mapped -> slayer.miniboss_alert, fixed -> also turns the feature on
slainTime, highlightUnclaimedRewards, callMaddox.sendMessageOnFail, sendMessageOnKill: mapped -> slayer.chat_messages, slayer.quest_alerts (with enableHud, gsm only runs them with the quest tracker)
highlightBosses, highlightMinis, highlightColor: mapped -> slayer.highlight_boss, highlight_miniboss, boss_color, miniboss_color, fixed -> also turn the feature on unless OFF
displayBossbar: not mapped: gsm boss hud shows no health bar
alertOtherMinibosses, showMiniBossNameInAlert: not mapped: no gsm setting
hideSlayerMinibossSpawn: mapped -> slayer_cleanup, hide_miniboss_spawn_chat
endermanSlayer.lazerTimer: mapped -> slayer.lazer_timer, fixed -> also turns the feature on
endermanSlayer.enableYangGlyphsNotification: mapped -> slayer.voidgloom_helpers (when all three voidgloom switches agree), fixed -> also turns the feature on
endermanSlayer.highlightBeacons, highlightNukekubiHeads: newly mapped -> slayer, slayer.voidgloom_helpers (were only read, so they never switched off)
blazeSlayer.attunementHighlights: mapped -> slayer.attunement_highlights, fixed -> also turns the feature on
blazeSlayer.hideHellionShield, muteBlazeSounds: mapped -> slayer_cleanup, hide_attunement_spam, mute_blaze_sounds
blazeSlayer.firePillarCountdown: not mapped: enum with sound and visual modes, gsm blaze helpers have no matching setting
wolfSlayer.muteWolfSounds: mapped -> slayer_cleanup, mute_wolf_sounds
wolfSlayer.hideSvenPupNametag: mapped -> slayer_cleanup.hide_sven_pup_names, fixed -> also turns the feature on
spiderSlayer.muteSpiderSounds: mapped -> slayer_cleanup, mute_spider_sounds
vampireSlayer.enableHolyIceIndicator: mapped -> slayer.holy_ice_alert, holy_ice_delay, newly mapped -> slayer.riftstalker_slayer (the gsm gate for the alert), also turns the feature on
vampireSlayer.enableSteakStakeIndicator: newly mapped -> slayer, slayer.riftstalker_slayer (gsm steak alert, it also alerts twinclaws, mania and ichor)
vampireSlayer.enableEffigyWaypoints, enableManiaIndicator, enableHealingMelonIndicator: mapped -> stillgore_chateau, effigy_waypoints, mania_floor, healing_alert, healing_threshold
vampireSlayer.compactEffigyWaypoints and the update frequency options: not mapped: no gsm setting

## quickNav

enableQuickNav: mapped -> inventory_buttons, only when it is on
button1 to button14: mapped -> inventory buttons around the menu, 7 above and 7 below (item and command)
  doubleClick, uiTitle, tooltip: not mapped: gsm buttons have no such options

## misc and debug

misc.richPresence: not mapped: gsm has no rich presence
misc.configBackend, misc.cat, debug: not mapped: not features

## hud_widgets.json

hud_slayer, hud_end, hud_fishing, hud_lasso, powder_mining_tracker, dungeon_splits, terminal_hud, item_pickup, commissions, dungeon_buffs, active_effects: mapped -> position and shown state of the matching gsm hud
hud_crystals: mapped -> crystal_hollows.crystals_map, fixed -> a shown map turns crystal_hollows on
hud_treeprogress, sweep_details: mapped -> tree_progress huds and toggles, fixed -> a shown widget turns tree_progress on
dungeon_deaths: mapped -> dungeon_teammates.death_hud, death_counter, fixed -> a shown widget turns dungeon_teammates on
composter: mapped -> garden_info_hud composter lines, fixed -> no longer drives composter_menu (that is the refill price overlay in the composter menu, and a missing widget switched it off)
pet: newly mapped -> pet_hud, pet_hud.hud
forges: newly mapped -> forge, forge.forge_hud
crop_milestones (garden): newly mapped -> crop_milestones, crop_milestones.crop_milestone
dungeon_puzzles (dungeon): newly mapped -> puzzle_timers, puzzle_timers.puzzle_hud
hud_farming: not mapped: earlier decision kept, no single gsm hud matches it
hud_pickobulus: not mapped: no matching gsm hud
powders, election and the other tab widgets placed on the hud: not mapped: gsm tab hud has one visibility for all of its widgets
widget presence cannot be switched off in skyblocker, the planner only flips `true` switches in skyblocker.json

## status_bars.json

health, intelligence, defense, experience, speed, air: mapped -> status_bars.show_health, show_mana, show_defense, show_experience, show_speed, show_air
vitality: not mapped: gsm has no vitality bar
colors, anchors, sizes: not mapped: gsm bars have their own layout

## shortcuts.json and waypoints.json

commands: mapped -> gsm command aliases
keyBindings: mapped -> gsm command hotkeys (single keys only)
commandArgs: not mapped: gsm aliases have no argument shortcuts
waypoint groups: mapped -> gsm waypoint groups (island, order, color, names)
