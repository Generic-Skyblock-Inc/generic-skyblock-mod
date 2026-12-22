import { test } from "node:test";
import assert from "node:assert/strict";
import { gsmFeatures, gsmSetting, readFiles, ruleTarget, type Source } from "../engine.ts";
import { convertWith } from "../testing.ts";
import { feesh } from "./feesh.ts";
import { sbo } from "./sbo.ts";

const CONFIG = "config/feesh/config.jsonc";
const COORDS = "config/feesh/overlayCoordsData.json";
const DATA = "config/feesh/data.json";
const CATCH_SOUNDS = "config/feesh/userCatchSounds.json";
const DROP_SOUNDS = "config/feesh/userDropSounds.json";

const claims = (source: Source, path: string, json: unknown) => source.read({ path, json }) !== undefined;

const config = (categories: Record<string, Record<string, unknown>>) => ({ "rconfig:version": 1, ...categories });

const coords = (x: number, y: number, scale = 1, alignment = "LEFT") => ({ x, y, scale, alignment });

const trackerData = (viewModes: Record<string, string> = {}) => ({
  isWelcomeMessageShown: true,
  lastChangelogShown: "1.20.0",
  seaCreatures: { Squid: { amount: 3, percent: 100 } },
  ...Object.fromEntries(Object.entries(viewModes).map(([tracker, viewMode]) => [tracker, { viewMode, session: {}, total: {} }])),
});

const sboConfig = { "rconfig:version": 2, Burrows: { spadeGuess: true }, General: { bobberOverlay: true } };
const sboOverlays = { overlays: { pickuplog: { x: 5, y: 5, scale: 1 }, bobberOverlay: { x: 40, y: 80, scale: 1 } } };

test("feesh: every rule points at a gsm feature or setting", () => {
  const bad: string[] = [];
  for (const rule of feesh.rules) {
    const { featureId, settingId, entry } = ruleTarget(rule.to);
    const feature = gsmFeatures.get(featureId);
    const setting = gsmSetting(`${featureId}.${settingId}`);
    if (!feature) bad.push(`${rule.from} to ${rule.to}: no feature`);
    else if (!settingId && !feature.toggleable) bad.push(`${rule.from} to ${rule.to}: feature cannot be switched`);
    else if (settingId && !setting) bad.push(`${rule.from} to ${rule.to}: no setting`);
    else if (setting?.local) bad.push(`${rule.from} to ${rule.to}: local setting`);
    else if (entry && !setting?.options?.includes(entry)) bad.push(`${rule.from} to ${rule.to}: no entry`);
  }
  assert.deepEqual(bad, []);
  assert.ok(feesh.label);
});

test("feesh: its files are claimed", () => {
  assert.ok(claims(feesh, CONFIG, config({ General: { soundMode: "NORMAL" } })));
  assert.ok(claims(feesh, "config.jsonc", config({ Alerts: { alertOnRareSeaCreatures: true } })));
  assert.ok(claims(feesh, "minecraft\\config\\Feesh\\config.jsonc", config({})));
  assert.ok(claims(feesh, COORDS, {}));
  assert.ok(claims(feesh, COORDS, { seaCreaturesTracker: coords(10, 10) }));
  assert.ok(claims(feesh, "positions.json", { baitTracker: coords(30, 40), fishingHookTimer: coords(480, 300, 1, "CENTER") }));
  assert.ok(claims(feesh, DATA, trackerData()));
  assert.ok(claims(feesh, "config/feesh/userCatchSounds.json", { THUNDER: { source: "custom/thunder.ogg", volume: 1 } }));
  assert.ok(claims(feesh, "config/feesh/userDropSounds.json", {}));
});

test("feesh: other mods' files are left alone", () => {
  assert.ok(!claims(feesh, "config/sbo/config.jsonc", sboConfig));
  assert.ok(!claims(feesh, "config.jsonc", sboConfig));
  assert.ok(!claims(feesh, "config/sbo/overlayData.json", sboOverlays));
  assert.ok(!claims(feesh, "config/othermod/config.jsonc", { "rconfig:version": 1, General: { enabled: true }, Overlays: { scale: 1 } }));
  assert.ok(!claims(feesh, "config.jsonc", { General: { soundMode: "NORMAL" }, Alerts: { alertOnRareSeaCreatures: true } }));
  assert.ok(!claims(feesh, "positions.json", {}));
  assert.ok(!claims(feesh, "positions.json", { someHud: coords(1, 2), baitTracker: coords(3, 4) }));
  assert.ok(!claims(feesh, "data.json", { isWelcomeMessageShown: true }));
  assert.ok(!claims(feesh, "sounds.json", { THUNDER: { source: "custom/thunder.ogg" } }));
  assert.ok(!claims(feesh, CONFIG, [1, 2]));
});

test("feesh and sbo configs are told apart", () => {
  const files = [
    { path: "config/feesh/config.jsonc", text: JSON.stringify(config({ Alerts: { alertOnRareSeaCreatures: true } })) },
    { path: "config/feesh/overlayCoordsData.json", text: JSON.stringify({ baitTracker: coords(30, 40) }) },
    { path: "config/sbo/config.jsonc", text: JSON.stringify(sboConfig) },
    { path: "config/sbo/overlayData.json", text: JSON.stringify(sboOverlays) },
    { path: "config/othermod/config.jsonc", text: JSON.stringify({ "rconfig:version": 1, General: { enabled: true } }) },
  ];
  for (const order of [[feesh, sbo], [sbo, feesh]]) {
    const { statuses } = readFiles(order, files);
    assert.deepEqual(statuses.map((s) => s.source?.id), ["feesh", "feesh", "sbo", "sbo", undefined]);
  }
  const bare = [
    { path: "config.jsonc", text: JSON.stringify(config({ Overlays: { seaCreaturesTrackerOverlay: false } })) },
    { path: "config (1).jsonc", text: JSON.stringify(sboConfig) },
  ];
  assert.deepEqual(readFiles([sbo, feesh], bare).statuses.map((s) => s.source?.id), ["feesh", "sbo"]);
});

test("feesh: alerts convert", () => {
  const result = convertWith(feesh, { [CONFIG]: config({
    General: { soundMode: "OFF" },
    Alerts: {
      alertOnRareSeaCreatures: true,
      alertOnSeaCreaturesList: ["THUNDER", "LORD_JAWBUS", "JUMPIN_JACK", "THE_LOCH_EMPEROR", "VANQUISHER"],
      alertOnRareDrops: false,
      alertOnNessieDestination: true,
      alertOnAnyReindrake: false,
      alertOnDayNight: true,
      alertOnDayNightOnlyWhenFishing: true,
      alertOnTrophyFishDiscovered: false,
      alertOnGoldenFishSpawn: true,
      alertOnHotspotSeen: false,
      alertOnHotspotGone: true,
      alertOnSeaCreaturesPersonalCap: false,
      alertOnSeaCreaturesTimerThreshold: true,
      alertOnDeployableExpiresSoon: true,
      alertOnWeatherStartingSoon: true,
      alertOnWeatherEventTypes: ["ACID_RAIN", "TROPICAL_RAIN", "THUNDERSTORM"],
      alertOnFishingFestivalEnded: true,
      trackPersonalBestFishingFestival: true,
      alertOnBaitChanged: false,
      alertOnSpiritMaskUsed: true,
    },
    Chat: {
      shareRareSeaCreatures: true,
      compactSeaCreaturesMessages: true,
      hideTrophyFishCatches: true,
      hideTrophyCatchRarities: ["BRONZE", "SILVER"],
    },
  }) });
  const c = result.config;
  assert.equal(c.sea_creature_alert.enabled, true);
  assert.equal(c.sea_creature_alert.rare, true);
  assert.deepEqual(c.sea_creature_alert.creatures, ["Thunder", "Lord Jawbus", "Jumpin' Jack", "The Loch Emperor"]);
  assert.equal(c.sea_creature_alert.sound, false);
  assert.equal(c.sea_creature_alert.share_rare_sc_coords, true);
  assert.equal(c.sea_creature_alert.catch_chat, "short");
  assert.equal(c.rare_drop_popup, undefined);
  assert.equal(c.fishing_alerts.enabled, true);
  assert.deepEqual(c.fishing_alerts.world, [
    "Day and Night Start", "Out of Air", "Nessie Destination", "Lootshare Drop", "Jawbus Invuln and Death",
  ]);
  assert.equal(c.fishing_alerts.day_night_fishing_only, true);
  assert.equal(c.trophy_fish_tracker.enabled, true);
  assert.equal(c.trophy_fish_tracker.discovery_alert, false);
  assert.deepEqual(c.trophy_fish_tracker.hide_repeats, ["bronze", "silver"]);
  assert.deepEqual(c.golden_fish, { enabled: true, golden_fish_spawn_alert: true });
  assert.deepEqual(c.fishing_spots, { enabled: true, hotspot_found: false, hotspot_gone: true });
  assert.deepEqual(c.vanquisher_alert, { enabled: true });
  assert.deepEqual(c.barn_timer, { enabled: true, personal_cap_alert: false, warning_seconds: 60 });
  assert.deepEqual(c.deployables, { enabled: true, expiry_alert: true });
  assert.deepEqual(c.weather_alert, {
    enabled: true, alert_soon: true, alert_start: false, events: ["Acid Rain", "Tropical Rain", "Thunderstorm"],
  });
  assert.deepEqual(c.fishing_festival, { enabled: true, festival_summary: true });
  assert.deepEqual(c.fishing_tracker, { enabled: true, parts: ["Personal Bests"] });
  assert.deepEqual(c.fishing_bait, { enabled: false, bait_change_warning: false });
  assert.deepEqual(result.problems, []);
  assert.deepEqual(c.invincibility_hud, { enabled: true, proc_alert: true });
  assert.deepEqual(result.unmapped.map((u) => u.path), []);
});

test("feesh: overlays, items and world rendering convert", () => {
  const result = convertWith(feesh, { [CONFIG]: config({
    Overlays: {
      seaCreaturesTrackerOverlay: true,
      seaCreaturesTrackerOverlayCustomStyle: true,
      showSeaCreaturesPercentage: false,
      seaCreaturesTrackerShowTop: 12,
      seaCreaturesHpOverlay: true,
      seaCreaturesHpOverlayMaxCount: 45,
      barnFishingTimerOverlay: true,
      deployablesTimerOverlay: false,
      weatherTimerOverlay: true,
      fishingFestivalTrackerOverlay: true,
      baitTrackerOverlay: true,
      fishingProfitTrackerOverlay: true,
      fishingHookTimerOverlay: true,
      efficiencyTrackerOverlay: false,
      nearbyEntitiesCounterOverlay: true,
      nearbyEntitiesCounterTypes: ["LEGION", "BOBBING_TIME"],
      archfiendDiceProfitTrackerOverlay: true,
      bayouTrackerOverlay: false,
      crimsonIsleTrackerOverlay: true,
      overlaysBackground: true,
      overlaysBackgroundColor1: 0x80000000 | 0,
    },
    Items: {
      trashBooksHighlighter: true,
      trashBooksHighlighterNames: ["Corruption I", " Frail VI ", ""],
      katWrongPetsHighlighter: false,
      showThunderBottleProgress: true,
    },
    "World Rendering": {
      replaceLavaWithWater: true,
      lavaReplacementWorlds: ["CRIMSON_ISLE", "CRYSTAL_HOLLOWS"],
      tintReplacedLava: true,
      lavaTintColor: 0x003f76e4,
      hideOtherPlayersFishingHooks: true,
      hidePlayersNearBobber: false,
      muteJadeDragon: true,
    },
  }) });
  const c = result.config;
  assert.deepEqual(c.fishing_tracker, { enabled: true, parts: ["Catches Since", "Sea Creatures"], max_rows: 12, show_share: false });
  assert.deepEqual(c.sea_creature_alert, { enabled: true, health_rows: 20, highlight_rare: false, kill_time: false, show_health_hud: true });
  assert.deepEqual(c.barn_timer, { enabled: true, show_hud: true });
  assert.deepEqual(c.deployables, { enabled: false, show_hud: false });
  assert.deepEqual(c.weather_alert, { enabled: true, alert_start: false, show_hud: true });
  assert.deepEqual(c.fishing_festival, { enabled: true, show_hud: true });
  assert.deepEqual(c.fishing_bait, { enabled: true, bait_display: true });
  assert.equal(c.fishing_profit.enabled, true);
  assert.equal(c.bobber_timer.enabled, true);
  assert.equal(c.fishing_extras.enabled, true);
  assert.equal(c.archfiend_dice.enabled, true);
  assert.ok(Math.abs(Number(c.gsm_settings.hud_opacity) - 128 / 255) < 0.01);
  assert.equal(c.gsm_settings.enabled, undefined);
  assert.deepEqual(c.fishing_items, {
    enabled: true, bottle_charge: true, kat_wrong_pets: false, trash_book_names: "Corruption I,Frail VI", trash_books: true,
  });
  assert.deepEqual(c.lava_replacement, { enabled: true, islands: ["crimson isle"], tint: true, tint_color: 0xff3f76e4 | 0 });
  assert.deepEqual(c.fishing_cleanup, { enabled: true, hide_nearby_players: false, hide_others_bobbers: true, mute_jade_dragon: true });
  assert.deepEqual(result.problems, []);
  assert.deepEqual(result.unmapped, []);
  assert.deepEqual(result.setups, {});
});

test("feesh: switches that mean something else in gsm stay off", () => {
  const result = convertWith(feesh, { [CONFIG]: config({
    Overlays: {
      nearbyEntitiesCounterOverlay: true,
      nearbyEntitiesCounterTypes: ["LEGION"],
      overlaysBackground: false,
      overlaysBackgroundColor1: 0x46000000,
      rainTimerOverlay: true,
    },
    "World Rendering": { replaceLavaWithWater: true, lavaReplacementWorlds: ["CRYSTAL_HOLLOWS"] },
    Chat: { hideTrophyFishCatches: false, hideTrophyCatchRarities: ["BRONZE"], compactSeaCreaturesMessages: false },
    Alerts: { alertOnRareDrops: true, alertOnSeaCreaturesTimerThreshold: false },
  }) });
  const c = result.config;
  assert.deepEqual(c.fishing_extras, { enabled: false });
  assert.equal(c.gsm_settings, undefined);
  assert.deepEqual(c.weather_alert, { enabled: true, alert_start: false, show_hud: true });
  assert.deepEqual(c.lava_replacement, { enabled: false });
  assert.deepEqual(c.trophy_fish_tracker, { hide_repeats: [] });
  assert.equal(c.sea_creature_alert, undefined);
  assert.deepEqual(c.rare_drop_popup, { enabled: true });
  assert.deepEqual(c.barn_timer, { enabled: false, warning_seconds: 0 });
  assert.deepEqual(result.problems, []);
});

test("feesh: tracker view modes come from data.json", () => {
  const overlays = { magmaCoreFishingTrackerOverlay: false, treasureFishingTrackerOverlay: true, archfiendDiceProfitTrackerOverlay: true };
  const result = convertWith(feesh, {
    [CONFIG]: config({ Overlays: overlays }),
    [DATA]: trackerData({ magmaCoreFishing: "SESSION", treasureFishing: "TOTAL", archfiendDiceProfit: "SESSION" }),
  });
  assert.deepEqual(result.config.fishing_tracker, { enabled: true, parts: ["Catches Since"], view: "total" });
  assert.deepEqual(result.config.archfiend_dice, { enabled: true, view: "session" });
  assert.deepEqual(result.problems, []);
});

test("feesh: overlay positions carry over by alignment", () => {
  const screen = { width: 800, height: 450 };
  const result = convertWith(feesh, {
    [CONFIG]: config({ Overlays: {
      seaCreaturesTrackerOverlay: true, nearbyEntitiesCounterOverlay: true, nearbyEntitiesCounterTypes: ["BOBBING_TIME"],
    } }),
    [COORDS]: {
      seaCreaturesTracker: coords(24, 130, 1.5),
      fishingProfitTracker: coords(790, 60, 1, "RIGHT"),
      baitTracker: coords(400, 300, 0.2, "CENTER"),
      fishingHookTimer: coords(430, 260, 2, "LEFT"),
      barnFishingTimer: coords(10, 10),
      deployablesTimer: coords(10, 10, 1, "RIGHT"),
      weatherTimer: { x: 10, y: 12 },
      nearbyEntitiesCounter: coords(5, 200),
      consumablesTimer: coords(300, 20),
    },
  }, { screen });
  const c = result.config;
  assert.deepEqual(c.fishing_tracker.sea_creature_hud, { x: 24, y: 130, scale: 1.5 });
  assert.deepEqual(c.fishing_profit.profit, { x: -10, y: 60, anchor: "TOP_RIGHT" });
  assert.deepEqual(c.fishing_bait.bait_hud, { y: 300, scale: 0.5, anchor: "TOP_CENTER" });
  assert.deepEqual(c.bobber_timer.bobber_hud, { x: 30, y: 260, scale: 2, anchor: "TOP_CENTER" });
  assert.equal(c.barn_timer, undefined);
  assert.equal(c.deployables, undefined);
  assert.deepEqual(c.weather_alert.hud, { x: 10, y: 12 });
  assert.deepEqual(c.fishing_extras.bobbin_hud, { x: 5, y: 200 });
  assert.equal(result.screenUsed, true);
  assert.deepEqual(result.problems, []);
  assert.deepEqual(result.setups, {});
});

test("feesh: left aligned overlays need no screen size", () => {
  const result = convertWith(feesh, { [COORDS]: { seaCreaturesTracker: coords(24, 130), barnFishingTimer: coords(10, 10) } });
  assert.deepEqual(result.config, { fishing_tracker: { sea_creature_hud: { x: 24, y: 130 } } });
  assert.equal(result.screenUsed, false);
});

test("feesh: the area trackers share one gsm tracker position", () => {
  const positions = { bayouTracker: coords(300, 40), crimsonIsleTracker: coords(50, 60), jerryWorkshopTracker: coords(70, 80) };
  const shown = (overlays: Record<string, boolean>) =>
    convertWith(feesh, { [CONFIG]: config({ Overlays: overlays }), [COORDS]: positions }).config.fishing_tracker;
  assert.deepEqual(
    shown({ bayouTrackerOverlay: true, crimsonIsleTrackerOverlay: true }),
    { enabled: true, parts: ["Catches Since"], tracker: { x: 300, y: 40 } },
  );
  assert.deepEqual(
    shown({ bayouTrackerOverlay: false, crimsonIsleTrackerOverlay: true }),
    { enabled: true, parts: ["Catches Since"], tracker: { x: 50, y: 60 } },
  );
  assert.deepEqual(shown({ bayouTrackerOverlay: false, crimsonIsleTrackerOverlay: false }), { parts: ["Sea Creatures", "Efficiency", "Personal Bests"] });
  assert.equal(convertWith(feesh, { [COORDS]: positions }).config.fishing_tracker, undefined);
});

test("feesh: the bobber counter position needs the bobbin time counter", () => {
  const position = { nearbyEntitiesCounter: coords(5, 200) };
  const overlays = { nearbyEntitiesCounterOverlay: true, nearbyEntitiesCounterTypes: ["LEGION", "CHUMCAP_BUCKETS"] };
  const result = convertWith(feesh, { [CONFIG]: config({ Overlays: overlays }), [COORDS]: position });
  assert.deepEqual(result.config.fishing_extras, { enabled: false });
});

test("feesh: consumable, threshold, spirit mask ready, trophy shares and profit tracker toggles convert", () => {
  const result = convertWith(feesh, { [CONFIG]: config({
    Alerts: {
      alertOnConsumableExpiresSoon: true,
      alertOnSpiritMaskBack: true,
      alertOnTrophyFrogDiscovered: true,
      alertOnSeaCreaturesCountThreshold: true,
      seaCreaturesCountThreshold_Hub: 45,
      seaCreaturesCountThreshold_CrimsonIsle: 18,
      seaCreaturesCountThreshold_CrystalHollows: 15,
      seaCreaturesCountThreshold_Galatea: 25,
      seaCreaturesCountThreshold_Default: 40,
    },
    Chat: {
      shareTrophyFishDiscovered: true,
      shareTrophyFrogDiscovered: false,
    },
    Overlays: {
      fishingProfitTrackerOverlay: true,
      shouldShowCostsInFishingProfitTracker: true,
      shouldShowNetProfitInFishingProfitTracker: true,
      shouldShowCatchesInFishingProfitTracker: false,
    },
  }) });
  const c = result.config;
  assert.deepEqual(c.fishing_alerts, {
    enabled: true,
    gear: ["Bait Sack Disabled", "No Fishing Armor", "Bottle Charged", "Chum Bucket Full", "Salt Expired", "Consumable Expiring Soon"],
  });
  assert.deepEqual(c.invincibility_hud, { enabled: true, ready_alert: true });
  assert.deepEqual(c.trophy_fish_tracker, {
    enabled: true,
    frog_discovery_alert: true,
    share_fish_discovery: true,
    share_frog_discovery: false,
  });
  assert.deepEqual(c.barn_timer, {
    enabled: true,
    global_cap_alert: true,
    threshold_crimson_isle: 18,
    threshold_crystal_hollows: 15,
    threshold_galatea: 25,
    threshold_hub: 45,
    threshold_other: 40,
  });
  assert.deepEqual(c.fishing_profit, {
    enabled: true,
    show_catches: false,
    show_costs: true,
    show_net_profit: true,
  });
  assert.deepEqual(result.problems, []);
  assert.deepEqual(result.unmapped, []);
});

test("feesh: alerts that work without their overlay turn the gsm feature on without its hud", () => {
  const overlaysOff = {
    barnFishingTimerOverlay: false, deployablesTimerOverlay: false, weatherTimerOverlay: false, fishingFestivalTrackerOverlay: false,
    seaCreaturesHpOverlay: false,
  };
  const alertsOn = convertWith(feesh, { [CONFIG]: config({
    Overlays: overlaysOff,
    Alerts: {
      alertOnRareSeaCreatures: true,
      alertOnSeaCreaturesPersonalCap: true,
      alertOnSeaCreaturesCountThreshold: true,
      alertOnSeaCreaturesTimerThreshold: true,
      alertOnDeployableExpiresSoon: true,
      alertOnWeatherStartingSoon: true,
      alertOnFishingFestivalEnded: true,
    },
  }) });
  assert.deepEqual(alertsOn.config.sea_creature_alert, {
    enabled: true, highlight_rare: false, kill_time: false, rare: true, show_health_hud: false,
  });
  assert.deepEqual(alertsOn.config.barn_timer, {
    enabled: true, global_cap_alert: true, personal_cap_alert: true, show_hud: false, warning_seconds: 60,
  });
  assert.deepEqual(alertsOn.config.deployables, { enabled: true, expiry_alert: true, show_hud: false });
  assert.deepEqual(alertsOn.config.weather_alert, { enabled: true, alert_soon: true, alert_start: false, show_hud: false });
  assert.deepEqual(alertsOn.config.fishing_festival, { enabled: true, festival_summary: true, show_hud: false });
  assert.deepEqual(alertsOn.problems, []);
  assert.deepEqual(alertsOn.unmapped, []);

  const onlyTimerWarning = convertWith(feesh, { [CONFIG]: config({
    Overlays: overlaysOff,
    Alerts: { alertOnSeaCreaturesPersonalCap: false, alertOnSeaCreaturesCountThreshold: false, alertOnSeaCreaturesTimerThreshold: true },
  }) });
  assert.deepEqual(onlyTimerWarning.config.barn_timer, {
    enabled: true, global_cap_alert: false, personal_cap_alert: false, show_hud: false, warning_seconds: 60,
  });

  const alertsOff = convertWith(feesh, { [CONFIG]: config({
    Overlays: overlaysOff,
    Alerts: { alertOnDeployableExpiresSoon: false, alertOnWeatherStartingSoon: false, alertOnFishingFestivalEnded: false },
  }) });
  assert.deepEqual(alertsOff.config.deployables, { enabled: false, expiry_alert: false, show_hud: false });
  assert.deepEqual(alertsOff.config.weather_alert, { enabled: false, alert_soon: false, show_hud: false });
  assert.deepEqual(alertsOff.config.fishing_festival, { enabled: false, festival_summary: false, show_hud: false });
});

test("feesh: either weather overlay keeps the gsm weather hud", () => {
  const shown = (weatherTimerOverlay: boolean, rainTimerOverlay: boolean) =>
    convertWith(feesh, { [CONFIG]: config({ Overlays: { weatherTimerOverlay, rainTimerOverlay } }) }).config.weather_alert;
  assert.deepEqual(shown(true, false), { enabled: true, alert_start: false, show_hud: true });
  assert.deepEqual(shown(false, true), { enabled: true, alert_start: false, show_hud: true });
  assert.deepEqual(shown(false, false), { enabled: false, show_hud: false });
});

test("feesh: an alert that is off never switches off a gsm feature that does more", () => {
  const off = convertWith(feesh, { [CONFIG]: config({
    Alerts: { alertOnSpiritMaskUsed: false, alertOnSpiritMaskBack: false, alertOnTrophyFishDiscovered: false, alertOnTrophyFrogDiscovered: false },
    Chat: { shareTrophyFishDiscovered: false, hideTrophyFishCatches: false },
    Items: { showAutoRecombFlag: false, showExpertiseKillsTooltip: false },
  }) });
  assert.deepEqual(off.config.invincibility_hud, { proc_alert: false, ready_alert: false });
  assert.deepEqual(off.config.trophy_fish_tracker, {
    discovery_alert: false, frog_discovery_alert: false, hide_repeats: [], share_fish_discovery: false,
  });
  assert.equal(off.config.item_badges, undefined);
  assert.equal(off.config.tooltip_info, undefined);

  const on = convertWith(feesh, { [CONFIG]: config({
    Alerts: { alertOnTrophyFishDiscovered: true },
    Chat: { hideTrophyFishCatches: true, hideTrophyCatchRarities: ["GOLD"] },
    Items: { showAutoRecombFlag: true, showExpertiseKillsTooltip: true },
  }) });
  assert.deepEqual(on.config.trophy_fish_tracker, { enabled: true, discovery_alert: true, hide_repeats: ["gold"] });
  assert.deepEqual(on.config.item_badges, { enabled: true, recomb_indicator: true });
  assert.deepEqual(on.config.tooltip_info, { enabled: true, stacking_enchant_progress: true });
  assert.deepEqual(on.problems, []);
  assert.deepEqual(on.unmapped, []);
});

test("feesh: the hotspot alert and the hotspot message share one gsm found alert", () => {
  const found = (alertOnHotspotSeen: boolean, messageOnHotspotFound: boolean) =>
    convertWith(feesh, { [CONFIG]: config({ Alerts: { alertOnHotspotSeen }, Chat: { messageOnHotspotFound } }) });
  assert.deepEqual(found(false, true).config.fishing_spots, { enabled: true, hotspot_found: true });
  assert.deepEqual(found(true, false).config.fishing_spots, { enabled: true, hotspot_found: true });
  assert.deepEqual(found(false, false).config.fishing_spots, { enabled: false, hotspot_found: false });
  assert.deepEqual(found(false, true).unmapped, []);
  const messageOnly = convertWith(feesh, { [CONFIG]: config({ Chat: { messageOnHotspotFound: true } }) });
  assert.deepEqual(messageOnly.config.fishing_spots, { enabled: true, hotspot_found: true });
});

test("feesh: coords are shared only while the creature alert is on", () => {
  const shared = (alertOnRareSeaCreatures: boolean) =>
    convertWith(feesh, { [CONFIG]: config({ Alerts: { alertOnRareSeaCreatures }, Chat: { shareRareSeaCreatures: true } }) }).config.sea_creature_alert;
  assert.deepEqual(shared(true), { enabled: true, highlight_rare: false, kill_time: false, rare: true, share_rare_sc_coords: true });
  assert.deepEqual(shared(false), { enabled: false, rare: false });
});

test("feesh: renamed creatures keep their alert and the vanquisher goes to its own gsm alert", () => {
  const listed = (alertOnRareSeaCreatures: boolean, shareRareSeaCreatures: boolean, shareSeaCreaturesList: string[]) =>
    convertWith(feesh, { [CONFIG]: config({
      Alerts: { alertOnRareSeaCreatures, alertOnSeaCreaturesList: ["HUB_GUARDIAN", "OUTPOST_PROTECTOR", "VANQUISHER", "YETI"] },
      Chat: { shareRareSeaCreatures, shareSeaCreaturesList },
    }) });
  const on = listed(true, true, ["THUNDER", "VANQUISHER"]);
  assert.deepEqual(on.config.sea_creature_alert.creatures, ["Guardian Defender", "Deep Sea Protector", "Yeti"]);
  assert.deepEqual(on.config.vanquisher_alert, { enabled: true, share_vanquisher_coords: true });
  assert.deepEqual(on.problems, []);
  assert.deepEqual(listed(true, false, ["VANQUISHER"]).config.vanquisher_alert, { enabled: true, share_vanquisher_coords: false });
  assert.deepEqual(listed(true, true, ["THUNDER"]).config.vanquisher_alert, { enabled: true, share_vanquisher_coords: false });
  assert.deepEqual(listed(false, true, ["VANQUISHER"]).config.vanquisher_alert, { share_vanquisher_coords: true });
  const unlisted = convertWith(feesh, { [CONFIG]: config({ Alerts: { alertOnRareSeaCreatures: true, alertOnSeaCreaturesList: ["THUNDER"] } }) });
  assert.equal(unlisted.config.vanquisher_alert, undefined);
});

test("feesh: custom catch sounds of alerted creatures carry over in meme sound mode", () => {
  const sounds = {
    THUNDER: { source: "boom.ogg" },
    "JUMPIN' JACK": { source: "feesh_wow.ogg" },
    "HUB GUARDIAN": { source: " Guard.OGG " },
    "LORD JAWBUS": { source: "jawbus.ogg" },
    VANQUISHER: { source: "vanquisher.ogg" },
    YETI: { source: "yeti.mp3" },
    NESSIE: { source: "a,b.ogg" },
    "THE LOCH EMPEROR": { source: "../emperor.ogg" },
  };
  const alerted = ["THUNDER", "JUMPIN_JACK", "HUB_GUARDIAN", "VANQUISHER", "YETI", "NESSIE", "THE_LOCH_EMPEROR"];
  const carried = (soundMode: string, alertOnRareSeaCreatures = true) => convertWith(feesh, {
    [CONFIG]: config({ General: { soundMode }, Alerts: { alertOnRareSeaCreatures, alertOnSeaCreaturesList: alerted } }),
    [CATCH_SOUNDS]: sounds,
    [DROP_SOUNDS]: { "FLASH;1": { source: "flash.ogg" } },
  });
  const meme = carried("MEME");
  assert.equal(meme.config.sea_creature_alert.custom_sounds, true);
  assert.equal(meme.config.sea_creature_alert.custom_sound_rules, "thunder=boom.ogg, guardian defender=Guard.OGG");
  assert.equal(meme.config.sea_creature_alert.sound, true);
  assert.deepEqual(meme.problems, []);
  assert.deepEqual(meme.unmapped, []);
  for (const result of [carried("NORMAL"), carried("MEME", false)]) {
    assert.equal(result.config.sea_creature_alert.custom_sounds, undefined);
    assert.equal(result.config.sea_creature_alert.custom_sound_rules, undefined);
  }
  const bundledOnly = convertWith(feesh, {
    [CONFIG]: config({ General: { soundMode: "MEME" }, Alerts: { alertOnRareSeaCreatures: true, alertOnSeaCreaturesList: ["THUNDER"] } }),
    [CATCH_SOUNDS]: { THUNDER: { source: "feesh_notification.ogg" } },
  });
  assert.equal(bundledOnly.config.sea_creature_alert.custom_sounds, undefined);
  assert.equal(convertWith(feesh, { [CATCH_SOUNDS]: sounds }).config.sea_creature_alert, undefined);
});

test("feesh: custom catch sounds are read from the config since feesh moved them there", () => {
  const sounds = { THUNDER: "boom.ogg", HUB_GUARDIAN: " Guard.OGG ", YETI: "feesh_notification.ogg", LORD_JAWBUS: "jawbus.ogg" };
  const settings = (customSeaCreatureAlertSounds: unknown) => config({
    General: { soundMode: "MEME" },
    Alerts: { alertOnRareSeaCreatures: true, alertOnSeaCreaturesList: ["THUNDER", "HUB_GUARDIAN", "YETI"], customSeaCreatureAlertSounds },
  });
  const moved = convertWith(feesh, { [CONFIG]: settings(sounds) });
  assert.equal(moved.config.sea_creature_alert.custom_sounds, true);
  assert.equal(moved.config.sea_creature_alert.custom_sound_rules, "thunder=boom.ogg, guardian defender=Guard.OGG");
  assert.deepEqual(moved.problems, []);
  assert.deepEqual(moved.unmapped, []);

  const oldFile = convertWith(feesh, { [CONFIG]: settings({}), [CATCH_SOUNDS]: { THUNDER: { source: "old.ogg" } } });
  assert.equal(oldFile.config.sea_creature_alert.custom_sound_rules, "thunder=old.ogg");
});
