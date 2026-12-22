Feesh -> gsm mapping
checked against Feesh source commit de153dc (2026-12-09) and the worklist from the real config
214 settings in source: 91 mapped, 3 read by another rule, 22 CustomStyle (ignored), 98 not mapped

General
- soundMode: mapped -> sea_creature_alert.sound (OFF off, NORMAL and MEME on)
- auctionPriceApi: not mapped: gsm has one price source

Alerts
- alertOnRareSeaCreatures: mapped -> sea_creature_alert, sea_creature_alert.rare. highlight_rare and kill_time are switched off, feesh has neither
  - alertOnSeaCreaturesList: fixed -> sea_creature_alert.creatures. HUB_GUARDIAN now goes to Guardian Defender and OUTPOST_PROTECTOR to Deep Sea Protector (hypixel renamed them, they were dropped before). VANQUISHER is no longer sent to the creature list (it gave a "gsm has no choice" warning)
  - alertOnSeaCreaturesList with VANQUISHER: newly mapped -> vanquisher_alert (only while alertOnRareSeaCreatures is on)
  - alertOnSeaCreaturesIncludeCocooned: not mapped: gsm has no cocoon alert
  - alertOnRareSeaCreaturesSource: not mapped: gsm does not read party chat catch calls, its others_rare spots creatures in the world
  - ownSeaCreatureAlertTemplates, partySeaCreatureAlertTemplates, seaCreatureAlertDurationTicks, catch/doubleHook/cocoon title templates: not mapped: gsm titles are fixed
- alertOnRareDrops: mapped -> rare_drop_popup (on only, never turns the gsm popup off)
  - alertOnRareDropTypes, alertOnRareDropsSource, alertOnRareDropsPriceMode, own/partyRareDropAlertTemplates, rareDropAlertDurationTicks, drop title templates: not mapped: gsm popup filters by value, no item list, party source or templates
- alertOnNessieDestination: mapped -> fishing_alerts, fishing_alerts.world "Nessie Destination"
  - autoShareNessieDestination: not mapped: gsm does not auto send it
- alertOnPuddleJumperTimer, puddleJumperTimerSeconds: not mapped: gsm has no puddle jumper timer
- alertOnTrophyFishDiscovered: fixed -> trophy_fish_tracker, trophy_fish_tracker.discovery_alert (had no feature rule, so the feesh switch stayed on)
- alertOnTrophyFrogDiscovered: fixed -> trophy_fish_tracker, trophy_fish_tracker.frog_discovery_alert (same)
- alertOnSpiritMaskUsed: fixed -> invincibility_hud, invincibility_hud.proc_alert (off no longer switches gsm Invincibility Timers off)
- alertOnSpiritMaskBack: fixed -> invincibility_hud, invincibility_hud.ready_alert (same)
- alertOnSeaCreaturesPersonalCap: fixed -> barn_timer, barn_timer.personal_cap_alert (alert works without the feesh overlay, it now turns barn_timer on)
- alertOnSeaCreaturesCountThreshold: fixed -> barn_timer, barn_timer.global_cap_alert (same)
  - seaCreaturesCountThreshold_Hub/CrimsonIsle/CrystalHollows/Galatea/Default: mapped -> barn_timer.threshold_*
- alertOnSeaCreaturesTimerThreshold: fixed -> barn_timer, barn_timer.warning_seconds (60 on, 0 off; now turns barn_timer on)
- alertOnDeployableExpiresSoon: fixed -> deployables, deployables.expiry_alert (now turns deployables on)
  - alertOnDeployableTypes, deployableExpiresSoonSeconds, shortLivingDeployableExpiresSoonSeconds: not mapped: gsm warns for every deployable at a fixed time
- alertOnConsumableExpiresSoon: mapped -> fishing_alerts, fishing_alerts.gear "Consumable Expiring Soon"
- alertOnSaltExpired: mapped -> fishing_alerts, fishing_alerts.gear "Salt Expired"
- alertOnPetLevelUp, showPetLevelUpPrice: mapped -> fishing_alerts, fishing_alerts.pets "Pet Maxed", "Maxed Pet Price"
- alertOnHotspotSeen: fixed -> fishing_spots, fishing_spots.hotspot_found (now combined with messageOnHotspotFound, either one keeps the gsm found alert on)
- alertOnHotspotGone: mapped -> fishing_spots, fishing_spots.hotspot_gone
- alertOnWormholeGone: mapped -> fishing_spots, fishing_spots.wormhole_gone
- alertOnWeatherStartingSoon: fixed -> weather_alert, weather_alert.alert_soon (now turns weather_alert on). alert_start is switched off, feesh only warns before the event
  - alertOnWeatherEventTypes: mapped -> weather_alert.events
  - alertOnWeatherEndingSoon: not mapped: gsm alerts when weather starts, not when it ends
- alertOnDayNight, alertOnDayNightOnlyWhenFishing: mapped -> fishing_alerts, fishing_alerts.world "Day and Night Start", day_night_fishing_only
- alertOnFishingFestivalEnded: fixed -> fishing_festival, fishing_festival.festival_summary (now turns fishing_festival on)
- trackPersonalBestFishingFestival: mapped -> fishing_tracker.parts "Personal Bests"
- alertOnFishingBagDisabled: mapped -> fishing_alerts, fishing_alerts.gear "Bait Sack Disabled"
- alertOnBaitChanged: mapped -> fishing_bait, fishing_bait.bait_change_warning
- alertOnBaitRunningOut: not mapped: gsm only warns when there is no bait at all
- alertOnAnyReindrake: mapped -> fishing_alerts, fishing_alerts.world "Any Reindrake"
- alertOnPlayerDeath: mapped -> fishing_alerts, fishing_alerts.world "Player Death While Fishing"
- alertOnNonFishingArmor: mapped -> fishing_alerts, fishing_alerts.gear "No Fishing Armor"
- alertOnLootshareMessage: not mapped: gsm lootshare_alert reacts to the LOOT SHARE reward line, not to a party lootshare call
- alertOnChumBucketAutoPickup: mapped -> fishing_alerts, fishing_alerts.gear "Chum Bucket Picked Up"
- alertOnGoldenFishSpawn: mapped -> golden_fish, golden_fish.golden_fish_spawn_alert
- alertOnThunderBottleCharged: mapped -> fishing_alerts, fishing_alerts.gear "Bottle Charged"
- alertOnOutOfAir: mapped -> fishing_alerts, fishing_alerts.world "Out of Air"
- alertOnWormTheFishCaught: not mapped: gsm has no worm the fish alert
- alertOnFishingWithWrongTool: not mapped: gsm has no wrong tool alert
- alertOnSackDropsIntoInventory (worklist only, removed from feesh): not mapped: gsm has none

Chat
- shareRareSeaCreatures: fixed -> sea_creature_alert.share_rare_sc_coords (only while alertOnRareSeaCreatures is on, gsm shares nothing with the alert off)
  - shareSeaCreaturesList with VANQUISHER: newly mapped -> vanquisher_alert.share_vanquisher_coords (needs shareRareSeaCreatures on)
  - shareSeaCreaturesList other entries: not mapped: gsm shares the creatures of its alert list, it has no second list
  - shareSeaCreaturesIncludeCocooned: not mapped: no cocoon sharing
  - shareRareSeaCreaturesAllChat, shareRareSeaCreaturesTypesAllChat: not mapped: gsm shares to party only
- messageOnPlayerDeath: not mapped: gsm sends no party message on death
- messageOnRareDrops, messageOnRareDropTypes, includeDropNumberIntoDropMessage, includeMagicFindIntoRareDropMessage: not mapped: gsm rare_drop_popup.announce_in_party goes by value for every skyblock drop, not a fishing drop list
- compactSeaCreaturesMessages: mapped -> sea_creature_alert.catch_chat (short when on)
  - compactSeaCreaturesMessagesUseGradientColors, compactDoubleHookMessageTemplate, compactCatchMessageTemplate: not mapped: gsm short message is fixed
- enablePartyCommands: not mapped: different commands, gsm answers !since !streak !sc !drop and not the feesh ones
- messageOnHotspotFound: newly mapped -> fishing_spots, fishing_spots.hotspot_found (gsm found alert is a title plus the click to share chat line)
  - autoMessageOnHotspotFound, autoMessageOnHotspotFoundSource: not mapped: gsm never sends it on its own
- shareTrophyFishDiscovered: fixed -> trophy_fish_tracker, trophy_fish_tracker.share_fish_discovery (feature rule added)
- shareTrophyFrogDiscovered: fixed -> trophy_fish_tracker, trophy_fish_tracker.share_frog_discovery (feature rule added)
- hideTrophyFishCatches: fixed -> trophy_fish_tracker, trophy_fish_tracker.hide_repeats from hideTrophyCatchRarities (feature rule added so feesh gets switched off; gsm still shows the first catch of a fish and rarity)
- hideTrophyFrogCatches: not mapped: gsm only hides repeat trophy fish
- hideLootshareMessagesInFrozenBlaze: not mapped: gsm has none

Overlays
- overlaysBackground, overlaysBackgroundColor1: mapped -> gsm_settings.hud_opacity (alpha of colour 1, only while the background is on)
  - overlaysBackgroundColor2, overlaysBorder, overlaysBorderColor, overlaysBorderWidth, every *CustomStyle: not mapped: gsm huds share one background, no gradient, border or per hud style
- overlayButtonsRequireCtrlClick, bulkResetTrackersList: not mapped: gsm huds have no buttons
- trackersAutoPauseSeconds: not mapped: gsm pause time is fixed
- seaCreaturesTrackerOverlay: mapped -> fishing_tracker.parts "Sea Creatures", show_share, max_rows, sea_creature_hud
  - seaCreaturesTrackerMode, seaCreaturesTrackerSorting, countCocoonedSeaCreatures, showCocoonedStatistics, showSeaCreaturesDoubleHookStatistics, resetSeaCreaturesTrackerSessionOnGameClosed: not mapped: gsm tracker is session only, sorted by count, no cocoon or double hook columns
- fishingProfitTrackerOverlay: mapped -> fishing_profit, show_costs, show_net_profit, show_catches, position
  - price modes, HideCheaperThan, HideCheaperThanTotal, ShowTop, shouldShowTotalProfit, shouldAnnounceRareDropsWhenPickup, shouldBeInactiveWhenInTrophyArmor, shouldHideTimerInTotal, reset on game closed: not mapped: no such option in gsm
- nearbyEntitiesCounterOverlay: mapped -> fishing_extras, fishing_extras.bobbin_hud (only when BOBBING_TIME is counted)
  - LEGION and CHUMCAP_BUCKETS counters: not mapped: gsm only counts bobbers
- barnFishingTimerOverlay: mapped -> barn_timer, barn_timer.show_hud, position
- deployablesTimerOverlay: mapped -> deployables, deployables.show_hud, position
  - deployablesOverlayTypes: not mapped: gsm shows every deployable
- consumablesTimerOverlay and its position: not mapped: gsm has no consumables timer hud (only the expiring alert)
- seaCreaturesHpOverlay: mapped -> sea_creature_alert, show_health_hud, health_rows, own_health position. highlight_rare and kill_time are switched off
  - seaCreaturesHpTrackedList: not mapped: gsm lists your own rare creatures, no list
- fishingHookTimerOverlay: mapped -> bobber_timer, position
  - fishingHookTimerMode, fishingHookFishArrivedTemplate, fishingHookFishTimerTemplate: not mapped: gsm shows cast timer and bite countdown with fixed text
- baitTrackerOverlay: mapped -> fishing_bait, fishing_bait.bait_display, position
- efficiencyTrackerOverlay: mapped -> fishing_tracker.parts "Efficiency", efficiency_hud
  - efficiencyTrackerStats: not mapped: gsm lines are fixed
- weatherTimerOverlay (and old rainTimerOverlay): mapped -> weather_alert, weather_alert.show_hud (on when either is), position. alert_start is switched off
- fishingFestivalTrackerOverlay: mapped -> fishing_festival, fishing_festival.show_hud, position
- jerryWorkshop, bayou, waterHotspots, crimsonIsle, galateaWater, torrhusCanyon, lotusAtoll, treasureFishing, magmaCoreFishing tracker overlays: mapped -> fishing_tracker.parts "Catches Since" (one gsm tracker that follows the island), position of the first one that is on
  - fishing_tracker.shown is left on auto: picking one tracker would show it on every island
  - magmaCoreFishingTrackerPriceMode, reset on game closed: not mapped: no such option in gsm
- archfiendDiceProfitTrackerOverlay: mapped -> archfiend_dice, position, view

Items
- trashBooksHighlighter, trashBooksHighlighterNames: mapped -> fishing_items, trash_books, trash_book_names
- showThunderBottleProgress: mapped -> fishing_items, bottle_charge
- showMobyDuckProgress: mapped -> fishing_items, moby_duck
- showRodPartsSlotText: mapped -> fishing_items, rod_parts
  - showRodPartsSlotTextList: not mapped: gsm labels every part
- showAutoRecombFlag: newly mapped -> item_badges, item_badges.recomb_indicator (on only; gsm marks every recombobulated item, not just fishing drops)
- showExpertiseKillsTooltip: newly mapped -> tooltip_info, tooltip_info.stacking_enchant_progress (on only; gsm shows kills toward the next level for every stacking enchant, and tooltip_info brings its other default lines)
- compactRodPartTooltip: not mapped: gsm has none
- katWrongPetsHighlighter (worklist only, removed in feesh 1.20.0): mapped -> fishing_items, kat_wrong_pets

World Rendering
- replaceLavaWithWater, lavaReplacementWorlds, tintReplacedLava, lavaTintColor: mapped -> lava_replacement (crimson isle only), islands, tint, tint_color
- highlightSeaCreatures, highlightSeaCreaturesList: not mapped: gsm has no glow for a chosen creature list
- hideOtherPlayersFishingHooks: mapped -> fishing_cleanup, hide_others_bobbers
- hidePlayersNearBobber: mapped -> fishing_cleanup, hide_nearby_players
  - hidePlayersNearBobberDistance: not mapped: gsm radius is measured from you, not from the bobber
  - hidePlayersNearBobberUnhideDelay: not mapped: no delay in gsm
- hideTadgangNametags: mapped -> fishing_cleanup, hide_tadgang_nametags
- muteJadeDragon: mapped -> fishing_cleanup, mute_jade_dragon
- muteReindrakeGifts: mapped -> fishing_cleanup, mute_reindrake_gifts

Commands
- gearCraftPrices, fearMongererShopPrices, junkerJoelShopPrices, terryShopPrices price modes: not mapped: gsm has no such commands

Data files
- overlayCoordsData.json: mapped -> hud positions for all 21 overlays gsm has (x, y, scale, alignment). consumablesTimer: not mapped: no gsm hud. the real file is {} so nothing moves for this config
- data.json: mapped -> view mode of treasure, magma core and archfiend dice trackers. tracker totals, sea creature counts and personal bests: not mapped: counted data, not settings
- userCatchSounds.json, in newer feesh Alerts.customSeaCreatureAlertSounds: newly mapped -> sea_creature_alert.custom_sounds, sea_creature_alert.custom_sound_rules. only in MEME sound mode, only your own .ogg files, only creatures of the alert list. sounds bundled in feesh (feesh_*.ogg) cannot carry. the import does not copy the .ogg files: they have to be moved from config/feesh/sounds to config/gsm/sounds, until then gsm plays its normal sound. the real file only names bundled sounds, so nothing carries for this config
- userDropSounds.json: not mapped: feesh keys are item ids, gsm rules go by the item name in the rare drop chat line
- keybinds: none in the feesh config, they live in minecraft options.txt
