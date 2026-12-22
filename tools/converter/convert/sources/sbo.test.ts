import { test } from "node:test";
import assert from "node:assert/strict";
import { gsmFeatures, gsmSetting, ruleTarget, type Source } from "../engine.ts";
import { convertWith } from "../testing.ts";
import { sbo } from "./sbo.ts";

const CONFIG = "config/sbo/config.jsonc";
const OVERLAYS = "config/sbo/overlayData.json";

const claims = (source: Source, path: string, json: unknown) => source.read({ path, json }) !== undefined;

const config = (categories: Record<string, Record<string, unknown>>) => ({ "rconfig:version": 2, ...categories });

const overlays = (positions: Record<string, { x: number; y: number; scale?: number }>) => ({ overlays: positions });

const at = (x: number, y: number, scale = 1) => ({ x, y, scale });

const EXTRAS_WITHOUT_BOBBIN = ["Lava Bobber Fix", "Frozen Blaze", "Ink and Rain", "Lotus Atoll", "Shuriken Mobs"];

const OPAQUE_GREEN = 0xff55ff55 | 0;
const OPAQUE_PURPLE = 0xff9933cc | 0;

test("sbo: every rule points at a gsm feature or setting", () => {
  const bad: string[] = [];
  for (const rule of sbo.rules) {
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
  assert.ok(sbo.label && sbo.where);
});

test("sbo: its files are claimed", () => {
  assert.ok(claims(sbo, CONFIG, config({ General: { bobberOverlay: false } })));
  assert.ok(claims(sbo, "minecraft\\config\\SBO\\config.jsonc", config({})));
  assert.ok(claims(sbo, "config.jsonc", config({ Burrows: { spadeGuess: true } })));
  assert.ok(claims(sbo, "config.jsonc", config({ "Party Commands": { dianaPartyCommands: true } })));
  assert.ok(claims(sbo, "config.jsonc", { "rconfig:version": 0, Diana: { dianaBurrowGuess: true, mobTracker: "OFF" } }));
  assert.ok(claims(sbo, OVERLAYS, overlays({})));
  assert.ok(claims(sbo, "overlayData.json", overlays({ "Diana Mobs": at(10, 10), pickuplog: at(5, 5) })));
  assert.ok(claims(sbo, "config/sbo/SboData.json", { resetVersion: "0.1.3", mobsSinceInq: 12, inqsSinceChim: 3 }));
  assert.ok(claims(sbo, "SboData.json", { resetVersion: "0.1.3", mobsSinceInq: 12, inqsSinceChim: 3 }));
  assert.ok(claims(sbo, "config/sbo/dianaTrackerTotal.json", { items: {}, mobs: {} }));
  assert.ok(claims(sbo, "config/sbo/sbocustomizer.json", { selected: 0, presets: [] }));
});

test("sbo: files in an account folder are claimed", () => {
  const account = "config/sbo/0123456789abcdef0123456789abcdef";
  assert.ok(claims(sbo, `${account}/dianaStats.json`, { mobsSinceInq: 4 }));
  assert.ok(claims(sbo, `${account}/alpha/dianaTrackerTotal.json`, { items: {}, mobs: {} }));
  assert.ok(claims(sbo, "config\\SBO\\0123456789ABCDEF0123456789ABCDEF\\pastDianaEvents.json", { events: [] }));
  assert.ok(!claims(sbo, "config/sbo/themes/example.json", { colors: {} }));
  assert.ok(!claims(sbo, "config/feesh/0123456789abcdef0123456789abcdef/data.json", { seaCreatures: {} }));
  const result = convertWith(sbo, {
    [CONFIG]: config({ General: { pickuplogOverlay: true } }),
    [`${account}/overlayData.json`]: overlays({ pickuplog: at(120, 300) }),
  });
  assert.deepEqual(result.config.item_pickup_log, { enabled: true, hud: { x: 120, y: 300 } });
});

test("sbo: other mods' files are left alone", () => {
  const feeshConfig = { "rconfig:version": 1, General: { soundMode: "NORMAL" }, Alerts: { alertOnRareSeaCreatures: true } };
  assert.ok(!claims(sbo, "config/feesh/config.jsonc", feeshConfig));
  assert.ok(!claims(sbo, "config.jsonc", feeshConfig));
  assert.ok(!claims(sbo, "config/feesh/overlayCoordsData.json", { seaCreaturesTracker: { x: 10, y: 10, scale: 1, alignment: "LEFT" } }));
  assert.ok(!claims(sbo, "config/feesh/overlayCoordsData.json", {}));
  assert.ok(!claims(sbo, "config/feesh/data.json", { isWelcomeMessageShown: true, lastChangelogShown: "1.20.0", seaCreatures: {} }));
  assert.ok(!claims(sbo, "config/othermod/config.jsonc", { "rconfig:version": 1, General: { bobberOverlay: true } }));
  assert.ok(!claims(sbo, "config.jsonc", { Burrows: { spadeGuess: true } }));
  assert.ok(!claims(sbo, "overlayData.json", overlays({ someHud: at(1, 2) })));
  assert.ok(!claims(sbo, "overlayData.json", { overlays: { pickuplog: at(5, 5) }, version: 3 }));
  assert.ok(!claims(sbo, "dianaTrackerTotal.json", { items: {}, mobs: {} }));
  assert.ok(!claims(sbo, CONFIG, [1, 2]));
});

test("sbo: diana settings convert", () => {
  const result = convertWith(sbo, { [CONFIG]: config({
    Burrows: {
      "sbo:disabledSubs": [],
      spadeGuess: true,
      arrowGuess: false,
      closeBurrowDetection: true,
      showTitleWhenChainEnds: false,
      muteBuggedSpadeSounds: true,
      curveSpadeGuess: true,
    },
    Waypoints: {
      showBeaconBeam: false,
      ClosestGuessColor: OPAQUE_PURPLE,
      StartColor: OPAQUE_GREEN,
      MobColor: 0x00ff5555,
      TreasureColor: 0xffffaa00 | 0,
      patcherWaypoints: true,
      RareMobColor: 0xffffd600 | 0,
      OtherWaypointColor: 0xff00aaff | 0,
    },
    Warps: { allowedWarps: ["wizard", "da", "castle"] },
    "Rare Mobs": {
      shareRareMob: true,
      ShareMobs: ["inq", "king"],
      receiveRareMob: false,
      ReceiveMobs: ["inq", "manticore", "king", "sphinx"],
      HighlightRareMobs: true,
      sphinxSolver: true,
    },
    Trackers: { lootTracker: "event", mobTracker: "off" },
  }) });
  assert.deepEqual(result.config.diana, {
    alerts: ["Griffin Pet Warning", "Sphinx Answer"],
    burrows: ["Burrow Waypoints", "Spade Guess"],
    enabled: true,
    guess_color: OPAQUE_PURPLE,
    hide: ["Spade Sounds"],
    inquisitor_color: 0xffffd600 | 0,
    mob_color: 0xffff5555 | 0,
    rare_mobs: ["Popup", "Highlight", "Share Coordinates"],
    received_mob_types: ["Minos Inquisitor", "Manticore", "King Minos", "Sphinx"],
    shared_mob_types: ["Minos Inquisitor", "King Minos"],
    start_color: OPAQUE_GREEN,
    tracker_lines: ["Loot"],
    treasure_color: 0xffffaa00 | 0,
    warps: ["hub", "wizard", "da", "castle"],
  });
  assert.deepEqual(result.config.waypoints, { enabled: true, beacon: false, color: 0xff00aaff | 0, read_chat: true });
  assert.deepEqual(result.problems, []);
  assert.deepEqual(result.unmapped.map((u) => u.path), ["curveSpadeGuess"]);
  assert.deepEqual(result.setups, {});
});

const gsmSwitches = (result: ReturnType<typeof convertWith>, from: string) =>
  result.applied.filter((rule) => rule.from === from && rule.value === true).map((rule) => rule.to);

test("sbo: switches gsm takes over point at the diana feature", () => {
  const result = convertWith(sbo, { [CONFIG]: config({
    Burrows: { spadeGuess: true, arrowGuess: false, closeBurrowDetection: true, muteBuggedSpadeSounds: true },
    "Rare Mobs": { shareRareMob: true, receiveRareMob: true, HighlightRareMobs: true, sphinxSolver: true },
  }) });
  assert.deepEqual(gsmSwitches(result, "spadeGuess"), ["diana", "diana.burrows[Spade Guess]"]);
  assert.deepEqual(gsmSwitches(result, "arrowGuess"), []);
  assert.deepEqual(gsmSwitches(result, "closeBurrowDetection"), ["diana", "diana.burrows[Burrow Waypoints]"]);
  assert.deepEqual(gsmSwitches(result, "muteBuggedSpadeSounds"), ["diana", "diana.hide[Spade Sounds]"]);
  assert.deepEqual(gsmSwitches(result, "shareRareMob"), ["diana", "diana.rare_mobs[Share Coordinates]"]);
  assert.deepEqual(gsmSwitches(result, "receiveRareMob"), ["diana", "diana.rare_mobs[Waypoints from Party]"]);
  assert.deepEqual(gsmSwitches(result, "HighlightRareMobs"), ["diana", "diana.rare_mobs[Highlight]"]);
  assert.deepEqual(gsmSwitches(result, "sphinxSolver"), ["diana", "diana.alerts[Sphinx Answer]"]);
  assert.deepEqual(result.problems, []);
  assert.deepEqual(result.unmapped, []);
});

test("sbo: switched off diana settings leave the gsm feature alone", () => {
  const result = convertWith(sbo, { [CONFIG]: config({
    Burrows: { spadeGuess: false, arrowGuess: false, closeBurrowDetection: false, muteBuggedSpadeSounds: false },
    "Rare Mobs": { shareRareMob: false, sphinxSolver: false },
  }) });
  assert.deepEqual(result.config.diana, {
    alerts: ["Griffin Pet Warning"],
    burrows: ["Beacon Line", "Use Spade Reminder"],
    hide: [],
    rare_mobs: ["Popup", "Highlight", "Waypoints from Party"],
  });
  assert.deepEqual(result.problems, []);
});

test("sbo: the failure title is taken over only with the chain end title", () => {
  const titles = (showTitleWhenChainEnds: boolean, showTitleWhenFailure: boolean) =>
    convertWith(sbo, { [CONFIG]: config({ Burrows: { showTitleWhenChainEnds, showTitleWhenFailure } }) });
  const both = titles(true, true);
  const allBurrows = ["Burrow Waypoints", "Spade Guess", "Arrow Guess", "Beacon Line", "Use Spade Reminder"];
  assert.deepEqual(both.config.diana, { burrows: allBurrows });
  assert.deepEqual(gsmSwitches(both, "showTitleWhenFailure"), ["diana.burrows[Use Spade Reminder]"]);
  const chainEndOnly = titles(true, false);
  assert.deepEqual(chainEndOnly.config.diana, { burrows: allBurrows });
  assert.deepEqual(gsmSwitches(chainEndOnly, "showTitleWhenFailure"), []);
  const failureOnly = titles(false, true);
  assert.deepEqual(failureOnly.config.diana, { burrows: ["Burrow Waypoints", "Spade Guess", "Arrow Guess", "Beacon Line"] });
  assert.deepEqual(gsmSwitches(failureOnly, "showTitleWhenFailure"), []);
  assert.deepEqual(failureOnly.unmapped, []);
});

test("sbo: spawn title times decide the rare mob popup", () => {
  const popup = (times: Record<string, unknown>) =>
    convertWith(sbo, { [CONFIG]: config({ "Rare Mobs": times }) }).config.diana;
  const shown = { rare_mobs: ["Popup", "Highlight", "Waypoints from Party"] };
  const hidden = { rare_mobs: ["Highlight", "Waypoints from Party"] };
  assert.deepEqual(popup({ rareMobTitleFadeInTime: 0, rareMobTitleStayTime: 60, rareMobTitleFadeOutTime: 0 }), shown);
  assert.deepEqual(popup({ rareMobTitleFadeInTime: 0, rareMobTitleStayTime: 0, rareMobTitleFadeOutTime: 0 }), hidden);
  assert.deepEqual(popup({ rareMobTitleFadeInTime: 5, rareMobTitleStayTime: 0, rareMobTitleFadeOutTime: 0 }), shown);
  assert.deepEqual(popup({ rareMobTitleStayTime: 0 }), hidden);
  assert.equal(popup({ rareMobTitleStayTime: "long" }), undefined);
  assert.equal(popup({ rareMobTitleFadeInTime: 5 }), undefined);
});

test("sbo: overlays, hidden messages and keys convert", () => {
  const result = convertWith(sbo, { [CONFIG]: config({
    General: {
      bobberOverlay: true, legionOverlay: false, pickuplogOverlay: true, hideMessages: ["diana", "sacks", "kill_combo", "lootshare", "charm"],
      fastAotv: false,
    },
    Keybinds: {
      guessWarpKey: "key.keyboard.g",
      sendCoordsKey: "key.mouse.4",
      sphinxSolverKey: "key.keyboard.unknown",
      loadoutKeybinds: true,
      loadoutNextPageKey: "key.keyboard.right",
      loadoutPreviousPageKey: "key.keyboard.left",
      loadout1: "key.keyboard.1",
      loadout11: "key.keyboard.minus",
      loadout12: "key.keyboard.unknown",
    },
  }) });
  const c = result.config;
  assert.deepEqual(c.fishing_extras, { enabled: true, extras: ["Bobbin' Time"] });
  assert.deepEqual(c.item_pickup_log, { enabled: true });
  assert.deepEqual(c.chat_filter, {
    enabled: true, hide: ["Ability cooldowns", "warping", "blocks in the way", "sack changes", "Kill combos"],
  });
  assert.deepEqual(c.diana, { warp_key: "key.keyboard.g" });
  assert.deepEqual(c.shortcuts, { key_send_coords: "key.mouse.4" });
  assert.deepEqual(c.wardrobe_keybinds, {
    enabled: true, equip_1: "key.keyboard.1", equip_11: "key.keyboard.minus", equip_12: "",
    next_page: "key.keyboard.right", previous_page: "key.keyboard.left",
  });
  assert.deepEqual(result.problems, []);
  assert.deepEqual(result.unmapped, []);
});

test("sbo: switched off subs count as off", () => {
  const result = convertWith(sbo, { [CONFIG]: config({
    Burrows: {
      "sbo:disabledSubs": ["Burrow Detection", "Chains", "Spade"],
      spadeGuess: true, arrowGuess: true, showTitleWhenChainEnds: true, muteBuggedSpadeSounds: true,
    },
    "Rare Mobs": { "sbo:disabledSubs": ["Sharing"], shareRareMob: true, receiveRareMob: true, sphinxSolver: true },
    General: { "sbo:disabledSubs": ["Overlays"], bobberOverlay: true, hideMessages: [] },
    Keybinds: {
      "sbo:disabledSubs": ["Diana", "Loadouts"],
      guessWarpKey: "key.keyboard.g",
      sendCoordsKey: "key.keyboard.c",
      loadoutKeybinds: true,
      loadout1: "key.keyboard.q",
    },
  }) });
  const c = result.config;
  assert.deepEqual(c.diana, {
    alerts: ["Griffin Pet Warning", "Sphinx Answer"],
    burrows: ["Burrow Waypoints", "Beacon Line", "Use Spade Reminder"],
    enabled: true,
    hide: [],
    rare_mobs: ["Popup", "Highlight"],
  });
  assert.deepEqual(c.fishing_extras, { extras: EXTRAS_WITHOUT_BOBBIN });
  assert.deepEqual(c.chat_filter, { enabled: false });
  assert.equal(c.shortcuts, undefined);
  assert.equal(c.wardrobe_keybinds, undefined);
  assert.deepEqual(result.problems, []);
  assert.deepEqual(result.unmapped, []);
});

test("sbo: subs of the sorted categories switch off their own settings", () => {
  const result = convertWith(sbo, { [CONFIG]: {
    "rconfig:version": 9,
    Burrows: {
      "sbo:disabledSubs": ["Guesses", "Waypoints"],
      spadeGuess: true, arrowGuess: true, closeBurrowDetection: true, muteBuggedSpadeSounds: true, spadeTitles: true,
      showTitleWhenChainEnds: true, showBeaconBeam: true,
    },
    "Rare Mobs": { "sbo:disabledSubs": ["Spawn Title"], rareMobSpawnTitle: true, rareMobTitleStayTime: 60, HighlightRareMobs: true },
    Chat: { "sbo:disabledSubs": ["Chat Waypoints"], patcherWaypoints: true },
    Tools: { "sbo:disabledSubs": ["Overlays"], bobberOverlay: true, pickuplogOverlay: true },
  } });
  const c = result.config;
  assert.deepEqual(c.diana, {
    burrows: ["Use Spade Reminder"], enabled: true, hide: ["Spade Sounds"], rare_mobs: ["Highlight", "Waypoints from Party"],
  });
  assert.deepEqual(c.waypoints, { enabled: false, beacon: false, read_chat: false });
  assert.deepEqual(c.item_pickup_log, { enabled: false });
  assert.deepEqual(c.fishing_extras, { extras: EXTRAS_WITHOUT_BOBBIN });
  assert.deepEqual(result.problems, []);
  assert.deepEqual(result.unmapped, []);
});

test("sbo: the spade titles and spawn title switches decide over what is below them", () => {
  const diana = (burrows: Record<string, unknown>, rareMobs: Record<string, unknown>) => {
    const result = convertWith(sbo, { [CONFIG]: { "rconfig:version": 9, Burrows: burrows, "Rare Mobs": rareMobs } });
    assert.deepEqual(result.unmapped, []);
    return result.config.diana;
  };
  const titles = { showTitleWhenChainEnds: true, showTitleWhenFailure: true };
  assert.deepEqual(diana({ spadeTitles: false, ...titles }, { rareMobSpawnTitle: false, rareMobTitleStayTime: 60 }), {
    burrows: ["Burrow Waypoints", "Spade Guess", "Arrow Guess", "Beacon Line"], rare_mobs: ["Highlight", "Waypoints from Party"],
  });
  assert.deepEqual(diana({ spadeTitles: true, ...titles }, { rareMobSpawnTitle: true, rareMobTitleStayTime: 60 }), {
    burrows: ["Burrow Waypoints", "Spade Guess", "Arrow Guess", "Beacon Line", "Use Spade Reminder"],
    rare_mobs: ["Popup", "Highlight", "Waypoints from Party"],
  });
  assert.ok(diana({ spadeTitles: true, showTitleWhenChainEnds: false }, {}));
});

test("sbo: the message groups of 0.8.1 hide what gsm knows of them", () => {
  const hidden = (chat: Record<string, unknown>) => {
    const { chat_filter, diana } = convertWith(sbo, { [CONFIG]: { "rconfig:version": 9, Chat: chat } }).config;
    return { chat_filter, diana };
  };
  assert.deepEqual(hidden({ hideMessages: ["spade", "warping"] }), {
    chat_filter: { enabled: true, hide: ["Ability cooldowns", "blocks in the way", "warping"] }, diana: undefined,
  });
  assert.deepEqual(hidden({ hideMessages: ["spade"], hideSpadeMessages: ["arrow_hint", "cooldown"] }), {
    chat_filter: { enabled: true, hide: ["Ability cooldowns"] }, diana: undefined,
  });
  assert.deepEqual(hidden({ hideMessages: ["spade"], hideSpadeMessages: ["arrow_hint"] }), { chat_filter: { enabled: false }, diana: undefined });
  assert.deepEqual(hidden({ hideMessages: ["burrows"] }), {
    chat_filter: { enabled: false }, diana: { hide: ["Common Mob Dig Messages"] },
  });
  assert.deepEqual(hidden({ hideMessages: ["burrows"], hideBurrowMessages: ["burrow_dug"] }), { chat_filter: { enabled: false }, diana: undefined });
});

test("sbo: a saved preset is known but does not count as the config", () => {
  const preset = config({ Burrows: { spadeGuess: true }, General: { pickuplogOverlay: true } });
  for (const path of ["config/sbo/configs/diana.jsonc", "minecraft\\config\\SBO\\configs\\diana.jsonc"]) {
    assert.equal(sbo.read({ path, json: preset })?.values.size, 0);
  }
  const result = convertWith(sbo, {
    [CONFIG]: config({ General: { pickuplogOverlay: false } }),
    "config/sbo/configs/diana.jsonc": preset,
  });
  assert.deepEqual(result.config, { item_pickup_log: { enabled: false } });
});

test("sbo: switched off title and tracker subs count as off", () => {
  const result = convertWith(sbo, {
    [CONFIG]: config({
      Burrows: { "sbo:disabledSubs": ["Guesses"], showTitleWhenChainEnds: true, showTitleWhenFailure: true },
      Trackers: { "sbo:disabledSubs": ["Trackers"], lootTracker: "event", mobTracker: "total" },
    }),
    [OVERLAYS]: overlays({ "Diana Loot": at(640, 48), "Diana Mobs": at(30, 90) }),
  });
  assert.deepEqual(result.config.diana, { burrows: ["Burrow Waypoints", "Spade Guess", "Arrow Guess", "Beacon Line"] });
  assert.deepEqual(gsmSwitches(result, "showTitleWhenFailure"), []);
  assert.deepEqual(result.problems, []);
  assert.deepEqual(result.unmapped, []);
});

test("sbo: the old layout converts like the new one", () => {
  const result = convertWith(sbo, { [CONFIG]: {
    "rconfig:version": 0,
    General: { bobberOverlay: false, patcherWaypoints: false },
    Diana: {
      dianaBurrowGuess: true,
      dianaBurrowDetect: false,
      allowedWarps: ["WIZARD", "DA"],
      mobTracker: "TOTAL",
      lootTracker: "OFF",
      shareRareMob: true,
      ShareMobs: ["INQ", "SPHINX"],
      ReceiveMobs: ["MANTICORE", "OTHER"],
    },
    Customization: { guessColor: 0xff00f6ff | 0, StartColor: OPAQUE_GREEN },
    QOL: { pickuplogOverlay: true, dianaMessageHider: true, hideAutoPetMSG: true, hideImplosionMSG: false, hideSacksMSG: false },
  } });
  const c = result.config;
  assert.deepEqual(c.diana, {
    burrows: ["Spade Guess", "Arrow Guess", "Beacon Line", "Use Spade Reminder"],
    enabled: true,
    guess_color: 0xff00f6ff | 0,
    rare_mobs: ["Popup", "Highlight", "Share Coordinates", "Waypoints from Party"],
    received_mob_types: ["Manticore"],
    shared_mob_types: ["Minos Inquisitor", "Sphinx"],
    start_color: OPAQUE_GREEN,
    tracker_lines: [],
    warps: ["hub", "wizard", "da"],
  });
  assert.deepEqual(c.chat_filter, { enabled: true, hide: ["Ability cooldowns", "warping", "blocks in the way", "Autopet"] });
  assert.deepEqual(c.waypoints, { enabled: false, read_chat: false });
  assert.deepEqual(c.item_pickup_log, { enabled: true });
  assert.deepEqual(c.fishing_extras, { extras: EXTRAS_WITHOUT_BOBBIN });
  assert.deepEqual(result.problems, []);
  assert.deepEqual(result.unmapped, []);
});

test("sbo: overlay positions carry over, defaults are skipped", () => {
  const result = convertWith(sbo, {
    [CONFIG]: config({ Trackers: { lootTracker: "session", mobTracker: "off" } }),
    [OVERLAYS]: overlays({
      pickuplog: at(120, 300, 1.5),
      bobberOverlay: at(10, 10),
      legionOverlay: at(200, 20),
      "Diana Loot": at(640, 48, 0.8),
      "Diana Mobs": at(30, 90),
      noShuriken: at(400, 200, 3),
    }),
  });
  assert.deepEqual(result.config.item_pickup_log, { hud: { x: 120, y: 300, scale: 1.5 } });
  assert.equal(result.config.fishing_extras, undefined);
  assert.deepEqual(result.config.diana, { diana_hud: { x: 640, y: 48, scale: 0.8 }, tracker_lines: ["Loot"] });
  assert.equal(result.screenUsed, false);
  assert.deepEqual(result.problems, []);
  assert.deepEqual(result.setups, {});
});

test("sbo: the mob tracker position wins and a hidden tracker has none", () => {
  const positions = overlays({ pickuplog: at(5, 5), bobberOverlay: at(44, 66), "Diana Loot": at(640, 48), "Diana Mobs": at(30, 90) });
  const trackers = (lootTracker: string, mobTracker: string) =>
    convertWith(sbo, { [CONFIG]: config({ Trackers: { lootTracker, mobTracker } }), [OVERLAYS]: positions }).config;
  assert.deepEqual(trackers("total", "event").diana, { diana_hud: { x: 30, y: 90 }, tracker_lines: ["Loot"] });
  assert.deepEqual(trackers("off", "event").diana, { diana_hud: { x: 30, y: 90 }, tracker_lines: [] });
  const hidden = trackers("off", "off");
  assert.equal(hidden.diana, undefined);
  assert.equal(hidden.item_pickup_log, undefined);
  assert.deepEqual(hidden.fishing_extras, { bobbin_hud: { x: 44, y: 66 } });
  assert.equal(convertWith(sbo, { [OVERLAYS]: positions }).config.diana, undefined);
});
