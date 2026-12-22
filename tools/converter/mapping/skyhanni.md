SkyHanni -> gsm mapping
checked against SkyHanni source of 2026-12-08 (config version 150) and the v127 worklist config
status words: mapped (rule was already there and is right), newly mapped, fixed, not mapped: reason
a feature line names the SkyHanni config path below its category, then the gsm feature[settings]

== dungeon ==
cleanEnd.enabled: mapped -> dungeon_cleanup[on, clean_end]
objectHider.* (superboom, blessing, revive stone, flesh, journal, healer orbs): mapped -> dungeon_cleanup[on, hidden_clutter]
secretChime (enabled, soundPitch): mapped -> secret_clicks[secret_chime, secret_pitch]
clickedBlocks.enabled, lockedChestColor: mapped -> secret_clicks[secret_boxes, locked_box_color]
clickedBlocks.chestColor: newly mapped -> secret_clicks.secret_box_color
showMilestonesDisplay + pos: mapped -> run_timer[on, lines "Class Milestone", hud while it is on]
deathCounterDisplay + pos: mapped -> dungeon_teammates[on, death_counter, death_hud]
lowHealthAlert.enabled: mapped -> dungeon_teammates[on, low_health_alert]
architectNotifier: mapped -> puzzle_timers[on, draft_prompt]
objectHighlighter.starred (highlight, color): mapped -> dungeon_highlights[highlight_starred, starred_color]
partyFinder (markIneligibleGroups, markMissingClass, floorAsStackSize): mapped -> party_finder[highlight_joinable, highlight_missing_classes, show_slot_badges]
lividFinder (enabled, hideWrong): mapped -> floor_boss_solvers[livid_highlight, hide_wrong_livids]
chest.croesusOverlay, croesusUnopenedChestTracker: mapped -> chest_profit[croesus_summary, croesus_run_states]
terminalWaypoints: mapped -> terminal_progress.inactive_waypoints
creationCooldown.enabled + position: mapped -> dungeon_timer_huds[on, requeue_cooldown, requeue_hud]
springBootsNotification: mapped -> dungeon_timer_huds[on, spring_boots]
spiritLeapOverlay.enabled + 4 slot keys: mapped -> spirit_leap[on, slot_1..slot_4]
bloodCampTimer: mapped -> blood_camp[on, watcher_timer]
not mapped: clickedBlocks trapped chest, wither essence and lever colors, showText, randomColor (gsm has two box colors); secretChime sound name and mute options; partyFinder coloredClassLevel, markPaidCarries, markNonPugs, markBelowClassLevel, showMissingClasses; chest.showUsedKismets, kismetStackSize and croesus limit (gsm reroll helper is a different helper); spiritLeapOverlay tile colors and class level (the colors are tile backgrounds, not class colors); dungeonCopilot, dungeonSecretCompass, dungeonsRaceGuide, highlightDeathmites, highlightSkeletonSkull, objectHighlighter.fel, objectHider skeleton skull, healer fairy and soulweaver skulls, messageFilter, tabList, trinityHelper, terracottaPhase, shadowAssassinJumpNotifier, damageSplashBoss, creationCooldown and lowHealthAlert sub options, lividFinder.colorOverride (no gsm counterpart)

== garden ==
visitors.shoppingList (enabled, showPrice, inBazaarAlley, inFarmingAreas, position): mapped -> visitors[on, show_shopping_list, show_prices, outside_garden, shopping_list]
visitors.dropsStatistics (enabled, pos): mapped -> visitors[on, show_stats, visitor_stats]
visitors.dropsStatistics.enabled: fixed -> no longer sets visitors.alert_rarities and visitors.charmed_alert (SkyHanni stats display has no such alerts)
visitors.compactRewardChat, visitors.hideChat: fixed -> visitors[compact_chat, hide_dialogue] now follow their own switch, not the stats display
visitors.inventory.showPrice: mapped -> visitors[on, show_offer_profit]
visitors.rewardWarning (notifyInChat, showOverName): mapped -> visitors.rare_reward_warning
visitors.highlightStatus: newly mapped -> visitors[on, highlight], on for Color Only and Both (the status colors are fixed in both mods)
visitors.timer.enabled: newly mapped -> garden_info_hud[on, lines Visitors and Next Visitor]
visitors.timer.sixthVisitorWarning: mapped -> garden_alerts.visitor_full_alert
composters (displayEnabled, overlay, warnAlmostEmpty, notifyLow.*): mapped -> composter_menu[on, overlay], garden_info_hud[lines], garden_alerts[composter_alerts, low_alert, low_organic_matter, low_fuel]
jacobContest.nextContest.display: newly mapped -> garden_info_hud[on, line Jacob Contest]
jacobContest.nextContest (warn, warnTime): mapped -> garden_alerts[jacob_countdown_alert, alert_lead_minutes]
jacobContest.contestSummary, personalBests.increaseFF: mapped -> jacob_contest_summary[on, chat_summary, personal_best]
jacobContest ffForContest, timesNeeded, zorroCapeProtection, anitaShop.medalProfitEnabled: mapped -> garden_menus[on, contest_targets, zorro_protection, anita_prices]
skyMart.copperPrice: mapped -> garden_menus[on, skymart_prices]
skyMart.brassPrice (current name since config 150): newly mapped -> garden_menus[on, skymart_prices]
rareCropTracker / old armorDropTracker (enabled, hideChat, position): mapped -> rare_crops[on, hide_rare_crop_chat, rare_crops]
moneyPerHours, farmingFortunes, gardenLevels, eliteFarmersLeaderboards WEIGHT: mapped -> garden_info_hud[on, lines, rows]
cropMilestones (progress, next.showOnlyBest, positions): mapped -> crop_milestones[on, best_crop_count, crop_milestone, best_crops]
cropMilestones.text BLOCKS_PER_SECOND with progress, gardenBpsTracker BPS with showDisplay: newly mapped -> garden_info_hud[on, line Blocks per Second], off when neither shows it
optimalSpeeds (showOnHUD, warning): newly mapped -> garden_info_hud[on, line Farming Speed, speed_warning], the line stays on for the warning because gsm warns from it
optimalSpeeds.customSpeed.*: newly mapped -> garden_info_hud.custom_speeds, only crops off the default speed, sunMoonFlower sets sunflower and moonflower
pests (pestFinder, spray, pestSpawn, pestWaypoint, pestTimer.cooldownOverWarning, pestProfitTracker): mapped -> pests[...], plots.parts "Plot Border"
pests.pestTrap.warningConfig.enabledWarnings TRAP_FULL, NO_BAIT: newly mapped -> pests.alerts Pest Trap Full and Pest Trap No Bait
yawPitchDisplay, cropStartLocation, greenhouse, dnaAnalyzerSolver: mapped -> yaw_and_pitch, crop_start_location[mode], greenhouse_helper[phantomleaf_solver, dna_solver, growth_stage]
mouseSensitivityReducer (autoEnable, keybind, reducingPercent, onGround): mapped -> farming_mouse_lock[on, auto_reduce, reduce_key or lock_key, reduced_percent, ground_only]
old sensitivityReducer.enabled: newly mapped -> farming_mouse_lock[on, auto_reduce]
old sensitivityReducer.reducingFactor: newly mapped -> farming_mouse_lock.reduced_percent as 100 / factor
not mapped: optimalSpeeds onlyWarnRanchers and rancher boots overlay, optimalAngles, farmingLane, keyBind (tool key rebinds), noBreakItems, number.* stack sizes, cropMilestones overflow, custom goals, best display layout and mushroomPetPerk, composter upgrade and inventory options, pestTimer display, pestTrap release hotkey, unplaced traps warning and warning style, stereoHarmony, pesthunterShop, mantidDisplay, plotMenuHighlighting, plotIcon, plotPrice, plotBorderKey, gardenCommands hotkeys, atmosphericFilterDisplay, hoeLevelDisplay, cropFeverTracker, seeThroughWindow, tooltipTweak, gardenBpsTracker blocks broken and tracker options, farmingToolkit, helpCarrolyn, showLogBookStats, burrowingSporesNotificationType, copyMilestoneData, visitor charmed and reward warning lists, visitor inventory helpers, highlightStatus Name Only (status text over the head), highlightVisitors outside the garden, leaderboards other than weight, the layout options of the money, fortune, level and contest displays and every separate garden display position (gsm has one garden hud with fixed lines), mouse reducer showGui, onlyPlot and unlockOnTeleport

== fishing ==
trophyFishing.chatMessages (enabled, goldAlert, diamondAlert, duplicateHider, bronzeHider, silverHider): mapped -> trophy_fish_tracker[compact_chat, rarity_alerts, hide_repeats]
trophyFishing.chatMessages.goldAlert and diamondAlert: newly mapped -> also count as taken over by trophy_fish_tracker so the old toggles switch off
trophyFishing.display.enabled: fixed -> trophy_fish_tracker.profile_counts (was session_tracker; the SkyHanni display is the per profile counts table)
trophyFishing.totalFishCaught: fixed -> trophy_fish_tracker.tooltip_counts (the rule read chatMessages.tooltip, which is the chat hover, not the item tooltip)
trophyFishing.display.position: mapped -> trophy_fish_tracker.tracker
compactDoubleHook: fixed -> rule removed (gsm double_hook is a double hook alert, not chat compaction)
geyserOptions, sulphurSkitterBox, goldenFishTimer: mapped -> geyser[...], fishing_extras.extras "Sulphur Skitter", skitter_color, golden_fish[...]
wormholeFinder, guessHotspotRadar: mapped -> fishing_spots[wormhole_finder, wormhole_gone, radar_guess]
thunderSpark, barnTimer, bobberTimer, chumBucketHider, muteBanshee, fishedItemName, fishingBaitDisplay, fishingBaitWarnings: mapped -> fishing_extras.extras "Thunder Sparks", barn_timer, bobber_timer, fishing_cleanup, fishing_extras.extras "Fished Item Names", fishing_bait
rareCatches (alertOwnCatches, alertOtherCatches, announceRareInParty, playSound), seaCreatureKillTimer, shortenFishingMessage, healthDisplay.limit: mapped -> sea_creature_alert[...]
lootshareRange, fishingProfitTracker, seaCreatureTracker, totemOfCorruption, lavaReplacement, sharkFishCounter: mapped -> lootshare_range, fishing_profit, fishing_tracker.parts "Sea Creatures", totem_of_corruption, lava_replacement, fishing_festival
not mapped: trophy display layout options, fishingHookDisplay, healthDisplay.enabled and pos (gsm health rows have no own switch), cocoonSettings, commonSeaCreatureHider, lineToHotspot, guessHotspotRadarPathFind, flayHideDistance, seaCreatureKillTimerOwnMobsOnly, rareCatches highlight and creature list, barnTimer per island and time alert options, compactDoubleHook, lavaReplacement options, tracker settings

== mining ==
miningEvent, powderTracker, flowstateHelper, gemstoneMoneyPerHour, tunnelMaps, metalDetector, coldOverlay: mapped -> mining_events, powder_session, flowstate_helper, gemstone_tracker[sell_as], tunnel_maps[path_color, gemstone_colors, path_width, next_spot], metal_detector, cold
powderChestTimer (enabled, drawTimerOnChest, staticColor): mapped -> powder_chests[on, chest_timer, color]
notifications COLD and MINESHAFT_SPAWN, coldThreshold: mapped -> cold[cold_alert, cold_threshold], mineshaft.mineshaft_alert
darkMonolith highlight and title: mapped -> dark_monolith[dark_monolith, dark_monolith_title]
crystalHollowsAreaWalls.enabled: mapped -> crystal_hollows[on, area_walls]
crystalHighlighter.enabled: newly mapped -> crystal_hollows[on, nucleus_barriers]
crystalNucleusTracker, fossilExcavator solver and profit position, glaciteMineshaft corpse tracker, detection, corpse waypoints and sharing, mineshaftPityDisplay: mapped -> crystal_nucleus, fossil_solver, mineshaft
highlightCommissionMobs, highlightPrecisionMiningParticles, muteHighHeat, hotm.highlightEnabledPerks, hotm.levelStackSize, hotm.skyMallPosition: mapped -> commission_waypoints, pickaxe_ability, mining_qol, hotm_helper, mining_events.sky_mall_hud
not mapped: kingTalisman, hotm token and powder options, powderChestTimer mutes and line options, fallenStarCult, deepCavernsGuide, darkMonolith.beacon, orderedWaypoints, fossilExcavator profit tracker switch (gsm hud has no switch) and scrapGFS, glaciteMineshaft waypoint types, timer and organ donor accessory, commissionsBlocksColor, highlightYourGoldenGoblin, lineToYourGoldenGoblin, crystalHollowsNamesInCore, crystalHighlighter.colors, goblinRaidConfig, donExpressoFeedingReminder, other notification entries, tunnelMaps campfire key and other options, miningEvent layout options; SkyHanni has no forge or scatha feature

== inventory ==
chocolateFactory (enabled, statsDisplay, highlightUpgrades, barnCapacityThreshold, timeTowerReminder, chocolateShopPrice): mapped -> chocolate_factory[...]
chocolateFactory.chocolateUpgradeWarnings.upgradeWarning: newly mapped -> chocolate_factory.upgrade_ready_alert
chocolateFactory.rabbitWarning.rabbitWarningLevel: newly mapped -> chocolate_factory.stray_rabbit_alert (off only for NONE)
cakeTracker.enabled: newly mapped -> reminders.new_year_cake_helper
personalCompactor.enabled: newly mapped -> container_preview[on, compactors]
enchantParsing (colorParsing, bold, five tier colors): mapped -> enchant_colors[...]
enchantParsing.stackingEnchantProgress: newly mapped -> tooltip_info[on, stacking_enchant_progress] while colorParsing is on
evolvingItems.timeHeldInLore, timeLeftInLore: newly mapped -> tooltip_info[on, evolving_item_progress]
itemNumberAsStackSize SKILL_LEVEL or COLLECTION_LEVEL: newly mapped -> item_badges.menu_level on (other entries match gsm defaults or have no badge)
customWardrobe.enabled, wardrobe and loadout slot keys: mapped -> custom_wardrobe, wardrobe_keybinds[equip_1..12]
itemPickupLog, sackDisplay, chestValueConfig, pageScrolling, middleClickFix, anvilCombineHelper, itemAbilities.itemAbilityCooldown: mapped -> item_pickup_log, sacks, chest_value, input_tweaks, anvil_helper, item_cooldowns
auctions (auctionOutbid, autoCopyUnderbidPrice, copyUnderbidKeybind, highlightAuctions): mapped -> auction_helpers[...], market_overlay[highlight_orders]
estimatedItemValues.enabled: mapped -> item_value_tooltip[on, estimated_value]
experimentationTable addons and superpairs items and pairs: mapped -> experiment_solvers[on, block_wrong, superpairs_items, superpairs_highlights]
not mapped: skyblockGuide highlights, auctionsPriceComparison, highlightAuctionsUnderbid, bazaar helpers (purchase, order, best sell, daily limit, max purse), experiments profit tracker, dry streak, superpair data and xp overlay, ultra rare alert, guardian reminder, advanced enchant colors, hideVanillaEnchants, harp helper, tia relay, reforge helper, ability cooldown background and ready mark, chicken head, crown of avarice, fire freeze, depleted masks, wardrobe look options, loadout highlighting, CF keybinds, custom reminder, hoppity collection stats, stray tracker, hitman costs and the remaining CF tooltip options, improvedSBMenus, pickup log line options, craftableItemList, hideNotClickable, focusMode, rngMeter, superCrafting, statsTuning, jacobFarmingContests, sack highlightFull, outsideSackValue, the other estimatedItemValues options (hotkey, hover delay, caps, ignored cosmetics, price source), chest value own inventory and layout, gfs, pocketSackInASack, cake tracker display options, magicalPower, fannCost, attributeOverlay, attributeShards, trade value, npcTrade, hubSelector, highlightWidgets, itemStars, shift click helpers, stonk price, calendar extras, hexAsColorInLore, essenceShopHelper, snake game keys, beacon effect, museum highlight, personal compactor visibility key and on/off badge

== chat ==
filterType (empty, killCombo, watchDog, teleportPads, warping, welcome, profileJoin, guildEventExp, stash added, friendJoinLeft): mapped -> chat_filter[on, hide, hide_join_leave_spam]
hideSkyMall, hideLottery: mapped -> chat_filter.hide entry (approximate: SkyHanni hides them only outside mining and foraging islands, so they do not switch the gsm filter on)
hideSacksChange: mapped -> chat_filter.hide entry; newly mapped -> also switches chat_filter on
dungeonFilteredMessageTypes: newly mapped -> dungeon_cleanup[on, hidden_messages]
playerMessage (enable, useLevelColorForName, playerRankHider): mapped -> player_chat_format[on, level_color_name, ranks]
copyChat, peekChat: mapped -> chat_tools[on, copy_right_click, peek_key]
skyBlockXPInChat: mapped -> skill_progress.skyblock_xp_chat
not mapped: hideFarDeathMessages (gsm hides all deaths), the other filterType entries (powder mining, crystal nucleus, diana, hoppity, fire sale, winter gift and more), onlyHideSacksChangeOnGarden, hideJacob, hideArachneMessages, hideClickableHint, dungeonBossMessages, rareDropMessages, compactPotionMessages, compactBestiaryMessage, compactExperimentationTable, compactJacobClaim, soundResponse, translator, currentChatDisplay, shortenCoinAmounts, showEffectivePowder, darkAuctionItemDisplay, playerMessage partsOrder, chatFilter, hideLevelBrackets, sameChatColor and ignoreYouTube

== misc ==
pets.display / display.general.enabled + position, text nameLevel: mapped -> pet_hud[on, hud, show_level]
pets.hideAutopet: mapped -> chat_filter.hide entry; newly mapped -> also switches chat_filter on
pets highlightInMenu, petExperienceToolTip, petCandy.showCandy: mapped -> pet_extras[active_highlight, exp_progress, candy_count]
lastServers, hideArmor.mode, hideExplosions, hideFireOverlay, hideExpBottles, particleHiders.hideFireBlockParticles: mapped -> previous_servers, no_render[...]
commands.tabComplete warps and gfsSack, betterWiki: mapped -> command_completions, wiki_lookup[on, key]
partyCommands.pingCommand, minions.hopperProfitDisplay, nonGodPotEffect.displayEnabled + position, navigation.pathfinding.startFromEye, hidePiggyScoreboard: mapped -> party_commands, minion_helper, effect_timers, navigation, custom_scoreboard
trevorTheTrapper (solver, mobDiedMessage, readyTitle, dataTracker, position): mapped -> trapper_helpers[...]
patcherCoordsWaypoint (enabled, color, duration): newly mapped -> waypoints[on, read_chat, color, chat_lifetime]
not mapped: kickDuration, glowingMushroomHighlighter, taming sixty helper, other tab completions, reverse party transfer, short party commands, party kick reason, warp shortcuts, command cooldown fixes, other party commands, minion name, upgrade helper, last clicked, emptied time, xp and inferno options, stranded, area navigation list and titles, effect expire warnings, other particle hiders, theodolite circles, trapper warp and accept key and cooldown, teleport pads, quick mod menu switch, highlight party members, bits features, enchanted clock, century party and fruit bowl highlighters, cake soul alert, frog mask, colorful tooltips, glowing dropped items, boop party, auto join skyblock (automation), hideTemporaryArmorStands, brewing stand overlay, skyblock xp bar, xp in inventory, color month names, CH join, movement speed, server restart title, limbo time, lesser orb hider, roman numerals, charge bottle, hideFarEntities, last storage, custom todos, spider relic pathfinder, gfs piggy bank, user luck, npc day limit, coral fish, ex coop, click and particle fixes, tracker global settings

== gui ==
mayorOverlay (enabled, showPerks, position): mapped -> mayor[on + show_hud, show_perks, mayor_hud]
tpsDisplay: mapped -> system_info_hud[on, show_server_tps], the other rows are switched off
  position: not mapped
tabWidget.enabled + display: newly mapped -> tab_hud[on, widgets], only when every shown widget is one of Profile, Players, Pet, Stats, Collection (otherwise SkyHanni keeps drawing the widgets gsm lacks)
customScoreboard.* and timeFormat24h: mapped -> custom_scoreboard[...] (SkyHanni moved the scoreboard to its own mod, newer versions keep the old settings in legacy-custom-scoreboard.json, which is read too)
customScoreboard.scoreboardEntries: newly mapped -> custom_scoreboard[entries, order], gsm has no line for chunked stats, player amount, visiting, cookie and extra
customScoreboard.display.party.maxPartyList: newly mapped -> custom_scoreboard.party_limit plus one, SkyHanni doesn't count you
customScoreboard.position: fixed -> custom_scoreboard.hud from display.alignment and its margin, the saved x or y only counts on an axis set to Don't Align
not mapped: tabWidget.displayPositions (list indexed by widget, gsm keeps its own places), compactTabList, chroma, discordRPC, hotbar, xpBar, actionBar and heldItemTooltip movers, markedPlayers, modifyWords, customTextBox, inGameDate, realTime (gsm clock is one line of system_info_hud), beaconPower, cosmetic, legionBobbinOverlay, keyBindOpen, keyBindReset, widenConfig, globalScale (read for hud scale only)

== combat ==
damageIndicator.enabled: fixed -> rule to mob_health_bars removed (SkyHanni shows boss health and timers over chosen bosses, gsm turns name tag health into a bar; not the same feature)
damageIndicator.enderSlayer.laserPhaseTimer: mapped -> slayer.lazer_timer
quiverConfig, stackDisplayConfig, bestiary.enabled, deployable, flare, endIsland.dragon, mobs.specialZealotHighlighter, instanceChestProfit: mapped -> quiver_hud, crimson_armor_stacks, bestiary_tracker, deployables, dragon_fight, zealots_and_nodes, chest_profit
not mapped: the rest of damageIndicator, ghostCounter, endIsland draconicSacrificeTracker and enderNodeTracker, summonings, mobs highlights, hiders and timers other than special zealots, ferocityDisplay, broodmother, cocoonOverlay, deployable.deployableReminder, hideDamageSplash, flare display options, quiver reminder options, bestiary display options, instanceChestProfit price source, croesus highlight, favorite key and positions

== slayer ==
slayerBossWarning (enabled, percent), timeToKill message (both names), questWarningTitle, questWarning, cocoonTitle: mapped -> slayer[on, boss_soon_alert, boss_soon_percent, kill_time_message, quest_warning, cocoon_alert, quest_tracker]
slayerRemainingKills.display / old remainingKills: newly mapped -> slayer[on, quest_tracker]
slayerMinibossHighlight, endermen beacon and nukekebi helpers, beaconColor, blazes daggers, fire pillar, firePitsWarning, coloredMobs, hellion shield hint, vampire twinClawsTitle, twinclawsDelay, killerSpring.highlight: mapped -> slayer[...]
blazes.hellion.hideDaggerWarning, endermen.hideParticles: mapped -> slayer_cleanup[...]
itemProfitTracker (enabled, pos), itemsOnGround: mapped -> slayer_profit[on, profit, ground_labels, minimum_value]
not mapped: rngMeterDisplay, zombie, spider (egg sacs and more) and the remaining enderman, blaze and vampire options, activeBossTransparency, blockNotSpawnable, slayerMinibossLine, hideMobNames, hideIrrelevantMobs, cocoonDing, spawnParticleHider, damageSplashHider, gummyWarning, slayerTimeMessages other than timeToKill, slayerRemainingKills level and health options, profit tracker settings

== event ==
bingo.bingoCard (enabled, bingoSplashGuide, pos): mapped -> bingo_card[on, goal_tips, card_hud]
diana (warnOnChainComp, highlightRareMobs, color, guess, guessFromArrow, burrowsNearbyDetection, keyBindWarp, clearOnWorldChange, muteBuggedSpade, petWarning, rareMobsSharing, dianaProfitTracker, mythologicalMobtracker.showPercentage): mapped -> diana[...]
diana.burrowCustomization start, mob and treasure colors: newly mapped -> diana[start_color, mob_color, treasure_color]
diana.ignoredWarpsList: newly mapped -> diana.warps (every warp not ignored)
winter frozenTreasureTracker, jyrreTimer, newYearCakeReminder: mapped -> winter_island[frozen_treasure, jyrre_timer, winter_hud], reminders.new_year_cake_reminder
anniversaryCelebration400.highlightDailyTasks: newly mapped -> century_raffle.raffle_tasks
hoppityEggs (hoppityCallWarning, eventSummary, waypoints.enabled, chat.compact, unclaimedEggs.position): mapped -> hoppitys_hunt[...]
spooky.spookyChests, spook.primalFearSolver.math, spook.primalFearTimer + position: mapped -> spooky_festival[...]
carnival zombieShootout and fruitDigging: mapped -> carnival[...]
not mapped: bingo compact chat, community goals and minion craft helper, diana lineToNext, burrow fill and width, mythological mob tracker switch and its chat options, all burrows list, winter treasure highlighter (gsm frozen_treasure is the tracker), island close time, reindrake warp, gifting, hoppity live display, warp menu, stray timer, shared and duplicate waypoint options, unclaimed egg switch and warnings (gsm hud has no switch, alerts fire per egg), hoppity shop helpers, city project, jerry, spook fear stat and time left, public speaking, carnival tickets, goals and token shop, feast, century team finder, year of the seal, pig and witch, stonks auction timers, lobby waypoints

== rift ==
timer (enabled, maxTime, timerPosition), motesOrbs.enabled, cruxTalisman.enabled, motes.motesPerSession, area.mountaintop.ubikReminder: mapped -> rift_info[on, rift_timer, rift_timer_max, motes_orbs, crux_display, motes_display, ubik_reminder, rift_hud]
punchcard.gui: fixed -> rift_info[on, punchcard] (the rule read punchcard.highlight, gsm only counts punched players and highlights nobody)
enigmaSoulWaypoints.enabled: mapped -> enigma_souls[on]
enigmaSoulWaypoints.color: newly mapped -> enigma_souls.missing_color
area.westVillage (verminTracker, gunthersRace, hacking solver and waypoints): mapped -> west_village[...]
area.wyldWoods (shyWarning, larvas, odonata): mapped -> wyld_woods[...]
area.dreadfarm wiltedBerberis, agaricusCap: mapped -> dreadfarm[on, wilted_berberis, agaricus_cap]
area.dreadfarm.voltCrux.voltRange: fixed -> dreadfarm[on, volt_lightning] (the feature stayed off before)
area.dreadfarm.voltCrux.voltMoodMeter: newly mapped -> dreadfarm[on, volt_mood]
area.mirrorverse (craftingRoom, danceRoomHelper + position, lava maze, tubulator, upside down parkour): mapped -> mirrorverse[...]
area.livingCave living metal and suit progress, area.stillgoreChateau effigies and splatter hearts, area.mountaintop sunGecko and timite evolutionTimer, area.colosseum: mapped -> living_cave, stillgore_chateau, mountaintop, colosseum
not mapped: punchcard.highlight and its colors (gsm draws no player highlight), timer percentage and nametag, crux compact and bonuses, soul path finder and buttons helper, larva and odonata colors (gsm has one color for both), vermin highlight and tracker options, race and parkour rainbow, look ahead and color options (rainbow is the SkyHanni default, gsm has one fixed color), hide players options, kloon color guide, voltWarning, berberis particle and sound options, crafting room name and health, dance room formatting, defense blocks, snake helper, bacte phase, effigy respawn options, gecko modifiers and boss highlights, timite helper, expiry timer and tracker, flower pot helper, ubik gui and quick close, motes showPrice and inventory value, highlightGuide, horsezooka hider, temporal pillar dodge, crux, suit and gecko display positions (gsm shows them in one shared rift hud)

== crimsonIsle ==
ashfang gravityOrbs, blazingSouls, freezeCooldown, nextResetCooldown: mapped -> ashfang[...]
reputationHelper (enabled, hideComplete, position), pablo, sirih and avorius helpers: mapped -> crimson_reputation[...]
reputationHelper.rescueMission (hostagePath, variant): mapped -> rescue_mission[on, rescue_variant]
matriarchHelper (highlight while enabled, highlightColor): mapped -> matriarch[on, pearl_color]
volcanoExplosivity, vanquisherShare.enabled, showDojoRankDisplay: mapped -> crimson_bosses.volcano_explosivity, vanquisher_alert.share_vanquisher_coords, dojo_helpers.rank_display
minibossRespawnTimer: newly mapped -> crimson_bosses[on] (position rule was already there)
not mapped: ashfang highlightBlazes and hiders, reputationHelper hotkey and location options, matriarch line and color options, atomHitBox, magmaBossDisplay, vanquisherShare instant, key and global chat options, disableProfileViewerInKuudra (the only kuudra option SkyHanni has)

== foraging ==
tracker, trees.progress, trees.muteBreaking, mutePhantoms, muteFusionMachine, foragingBeacon / old moongladeBeacon, hotf levelStackSize and whispersFor10Levels, honeyhiveReminder: mapped -> foraging_tracker, tree_progress, galatea, hotf, torrhus_canyon
not mapped: starlynContest, tutorialQuest, foragingBeacon alert options, hotf.highlightEnabledPerks (gsm marks affordable perks) and other hotf options, trees cleanView and compactSweepDetails (gsm hides the line instead of compacting it), tracker settings

== hunting ==
lassoDisplay + position, shardTracker, safari.checklist, fusionKeybinds, mobHighlight (birries, hideonleaf, hideonsun, invisibug): mapped -> lasso_timer, hunting_tracker, hunting_menus, shard_mob_highlights
not mapped: huntingProfitTracker, fusionDisplay, shulkerFinder, nextShulkerKeybind, huntrapMisclick, safari hideyhoFinder, critterCapsules and checklist layout options

== skillProgress ==
enabled + displayPosition: mapped -> skill_progress[on, hud]
skillETADisplayConfig.enabled: newly mapped -> skill_progress[on, show_eta]
not mapped: skillProgressBarConfig, overflowConfig, customGoalConfig, allSkillDisplayConfig, hideInActionBar, alwaysShow and the other text options, eta layout options

== about, dev, storage ==
not mapped: mod settings, debug flags and stored data, already ignored by the source

== gsm features SkyHanni has no source for ==
kuudra (alerts, hitbox, pearls, profit, splits, waypoints), dungeon map, score, puzzles, secrets, terminals and m7 helpers, fairy souls, storage and container search, slot lock and binding, item protection, item list, bazaar order tracker, price paid, search overlay, forge, scatha, fetchur and puzzler, status bars, armor hud, soulflow hud, zoom, fullbright, viewmodel, chat tabs, auto gg
