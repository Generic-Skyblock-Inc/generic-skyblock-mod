import { test } from "node:test";
import assert from "node:assert/strict";
import { DEFAULT_SCREEN, gsmFeatures, gsmSetting, ruleTarget, type Context, type Result, type Source } from "../engine.ts";
import { convertWith } from "../testing.ts";
import { odin } from "./odin.ts";
import { skyblocker } from "./skyblocker.ts";
import { skyhanni } from "./skyhanni.ts";
import { skyocean } from "./skyocean.ts";

const CONFIG_PATH = "config/skyocean/config.jsonc";
const HOTKEYS_PATH = "config/skyocean/data/hotkeys.json";

type Json = Record<string, unknown>;

const config = (categories: Json = {}): Json => ({
  "rconfig:version": 15,
  prefixGradient: "DEFAULT",
  clickablePrefix: false,
  modifyIndicator: "PREFIX",
  ...categories,
});

const stored = (data: unknown, version = 1): Json => ({ "@skyocean:version": version, "@skyocean:data": data });

const claims = (source: Source, path: string, json: unknown) => source.read({ path, json }) !== undefined;

const fixedScreen: Context = { screen: DEFAULT_SCREEN, guiScale: 2 };

function portableOf(files: Record<string, unknown>) {
  const values = new Map<string, unknown>();
  for (const [path, json] of Object.entries(files)) {
    const reading = skyocean.read({ path, json });
    assert.ok(reading, `${path} was not read`);
    for (const [key, value] of reading.values) values.set(key, value);
  }
  return skyocean.portable!(values, fixedScreen);
}

const always = { type: "always" };
const keybind = (keys: string[], context = "GLOBAL") => ({
  keys,
  settings: { order_sensitive: false, allow_extra_keys: true, priority: 0, context },
});
const hotkey = (keys: string[], command: string, extra: Json = {}): Json => ({
  keybind: keybind(keys),
  action: { type: "command", command, allow_client_commands: true },
  condition: always,
  name: command,
  enabled: true,
  ...extra,
});

const button = (item: string, command: string, disabled = false) => ({ item, command, title: command, tooltip: "", disabled });

const takenOverBy = (result: Result, from: string): string[] =>
  result.applied.filter((rule) => rule.from === from && rule.value === true).map((rule) => rule.to).sort();

test("skyocean: every rule points at a gsm feature or setting", () => {
  const bad: string[] = [];
  for (const rule of skyocean.rules) {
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
});

test("skyocean: the config and its data files are claimed", () => {
  const reading = skyocean.read({ path: CONFIG_PATH, json: config({ lore_modifiers: { dyeHex: true } }) });
  assert.equal(reading?.version, "15");
  assert.equal(reading?.values.get("lore_modifiers.dyeHex"), true);

  assert.ok(claims(skyocean, "config.jsonc", config()));
  assert.ok(claims(skyocean, "renamed.json", { "rconfig:version": 11, misc: { crafthelper: {} }, mining: { scatha: {} } }));
  assert.ok(claims(skyocean, HOTKEYS_PATH, stored({ categories: [], hotkeys: [] })));
  assert.ok(claims(skyocean, "config/skyocean/data/default_enabled_messages.json", stored({ shown: ["hotkeys"] })));

  const profileData = skyocean.read({ path: "config/skyocean/data/uuid/profile/craft_helper.json", json: stored({ item: "HYPERION" }) });
  assert.deepEqual([...(profileData?.values ?? [])], []);
});

test("skyocean: a wrong shape is not claimed", () => {
  assert.ok(!claims(skyocean, CONFIG_PATH, { "rconfig:version": 15 }));
  assert.ok(!claims(skyocean, CONFIG_PATH, { "rconfig:version": 1, profileSpying: true, modifyIndicator: "PREFIX" }));
  assert.ok(!claims(skyocean, CONFIG_PATH, { prefixGradient: "DEFAULT", modifyIndicator: "PREFIX", lore_modifiers: {} }));
  assert.ok(!claims(skyocean, CONFIG_PATH, { "rconfig:version": 15, prefixGradient: 3, modifyIndicator: 1, lore_modifiers: [] }));
  assert.ok(!claims(skyocean, CONFIG_PATH, [config()]));
  assert.ok(!claims(skyocean, CONFIG_PATH, "skyocean"));
  assert.ok(!claims(skyocean, HOTKEYS_PATH, { categories: [], hotkeys: [] }));
  assert.ok(!claims(skyocean, HOTKEYS_PATH, { "@skyocean:version": 1 }));
});

test("skyocean: other mods' files are not claimed, and skyocean files are not claimed by them", () => {
  const odinConfig = [{ name: "Dungeon Map", enabled: true, settings: {} }];
  const skyhanniConfig = { dungeon: { cleanEnd: { enabled: true } }, garden: {}, lastVersion: 100 };
  const skyblockerConfig = { version: 3, general: {}, uiAndVisuals: {}, dungeons: {} };
  const skyblockPvConfig = { "rconfig:version": 1, profileSpying: true, alignCategoryButtonsLeft: false, theme: "skyblock-pv:themes/default" };
  assert.ok(!claims(skyocean, "odin-config.json", odinConfig));
  assert.ok(!claims(skyocean, "config/skyhanni/config.json", skyhanniConfig));
  assert.ok(!claims(skyocean, "skyblocker.json", skyblockerConfig));
  assert.ok(!claims(skyocean, "config/skyblockpv/config.jsonc", skyblockPvConfig));

  const ours: [string, unknown][] = [
    [CONFIG_PATH, config({ lore_modifiers: {}, mining: { scatha: {} }, misc: { crafthelper: { enabled: true } } })],
    [HOTKEYS_PATH, stored({ categories: [], hotkeys: [hotkey(["key.keyboard.h"], "warp hub")] })],
  ];
  for (const [path, json] of ours) {
    for (const other of [odin, skyblocker, skyhanni]) assert.ok(!claims(other, path, json), `${other.id} claimed ${path}`);
  }
});

test("skyocean: the commented jsonc the mod writes is read", () => {
  const comment = "/".repeat(2);
  const text = [
    "{",
    `    ${comment} The version of the config file. Do not change this unless you know what you are doing.`,
    '    "rconfig:version": 11,',
    `    ${comment} Valid Values: DEFAULT, RAINBOW, DISABLED`,
    '    "prefixGradient": "DEFAULT",',
    '    "modifyIndicator": "PREFIX",',
    '    "hotkeys": { "enabled": true }',
    "}",
  ].join("\n");
  const result = convertWith(skyocean, { [CONFIG_PATH]: text });
  assert.deepEqual(result.config, { command_hotkeys: { enabled: true } });
  assert.deepEqual(result.problems, []);
});

test("skyocean: chat, slayer and fishing convert", () => {
  const result = convertWith(skyocean, {
    [CONFIG_PATH]: config({
      chat: { enableSackNotification: true, sackNotificationItems: ["Glossy Gemstone", "Enchanted Titanium"] },
      slayer: { enableBlazeHighlight: true, highlightOwnBoss: true, highlightMini: false, highlightBigBoys: true },
      fishing: {
        enableTrophyNumbers: true, lavaReplacement: false, fixBobber: true, bobberTime: true, hideOtherBobbers: false,
        hotspot: { warning: false, circleSurface: false, circleOutline: true, circleColumn: false, hideParticles: true },
        wormhole: { warning: true, circleSurface: false, circleOutline: false, circleColumn: false },
      },
    }),
  });
  const c = result.config;
  assert.deepEqual(c.sacks, { enabled: true, chat_items: true, display: false, items: "Glossy Gemstone, Enchanted Titanium" });
  assert.deepEqual(c.slayer, {
    enabled: true,
    highlights: ["Boss"],
    inferno: ["Attunements and Pillars", "Fire Pits", "Demon HUD", "Dagger Hint", "Attunement Highlights"],
  });
  assert.deepEqual(c.trophy_fish_tracker, { enabled: true, compact_chat: true });
  assert.deepEqual(c.lava_replacement, { enabled: false });
  assert.deepEqual(c.fishing_extras, {
    enabled: true, extras: ["Lava Bobber Fix", "Bobbin' Time", "Frozen Blaze", "Ink and Rain", "Lotus Atoll", "Shuriken Mobs"],
  });
  assert.deepEqual(c.bobber_timer, { enabled: true, bobber_timer: true });
  assert.deepEqual(c.fishing_cleanup, { hide_others_bobbers: false });
  assert.deepEqual(c.fishing_spots, {
    enabled: true, hide_spot_particles: true, hotspot_circle: true, hotspot_gone: false, wormhole_finder: false, wormhole_gone: true,
  });
  assert.deepEqual(result.problems, []);
  assert.deepEqual(result.unmapped, []);
  assert.equal(result.screenUsed, false);
});

test("skyocean: big boys follow the miniboss highlight and hidden hotspot particles need a circle", () => {
  const result = convertWith(skyocean, {
    [CONFIG_PATH]: config({
      slayer: { highlightMini: true, highlightBigBoys: false },
      fishing: { hotspot: { circleSurface: false, circleOutline: false, hideParticles: true } },
    }),
  });
  assert.deepEqual(result.config.slayer, { enabled: true, highlights: ["Boss", "Minibosses", "Big Boys"] });
  assert.deepEqual(result.config.fishing_spots, { hide_spot_particles: false, hotspot_circle: false });
});

test("skyocean: foraging, garden, inventory and lore convert", () => {
  const result = convertWith(skyocean, {
    [CONFIG_PATH]: config({
      foraging: {
        hotfStackSize: false, hotfTotalProgress: false, hotfDisplayShiftCost: true, hotfDisplayTotalLeft: false, hotfReminder: true,
        reminderTitle: false, galatea: { muteThePhantoms: true },
      },
      garden: { deskPestHighlight: true, pestWarning: true },
      inventory: { inventoryButtons: false, enabled: true, sampleAmount: 4 },
      lore_modifiers: { dungeonQuality: true, enableStoragePreview: true, museumDonation: false, dyeHex: true },
    }),
  });
  const c = result.config;
  assert.deepEqual(c.hotf, { enabled: true, hotf_levels: false, hotf_reminder: true, tooltip_details: true });
  assert.deepEqual(c.galatea, { enabled: true, silence_phantoms: true });
  assert.deepEqual(c.pests, { enabled: true, alerts: ["High Pest Count", "Pest Trap Full", "Pest Trap No Bait"], show: ["Spray Bait Targets"] });
  assert.deepEqual(c.garden_menus, { enabled: true, desk_pest_highlight: true });
  assert.deepEqual(c.inventory_buttons, { enabled: false });
  assert.deepEqual(c.item_rarity, { enabled: true });
  assert.deepEqual(c.dungeon_item_helpers, { enabled: true, quality_tooltip: true });
  assert.deepEqual(c.container_preview, { enabled: true, storage_pages: true });
  assert.deepEqual(c.museum_overlay, { donated_tooltip: false });
  assert.deepEqual(c.tooltip_info, { enabled: true, dye_hex: true });
  assert.deepEqual(result.problems, []);
  assert.deepEqual(result.unmapped, []);
});

test("skyocean: a pest warning that is off leaves the other pest sections alone", () => {
  const result = convertWith(skyocean, { [CONFIG_PATH]: config({ garden: { pestWarning: false } }) });
  assert.deepEqual(result.config.pests, { alerts: ["Pest Spawn", "Pest Trap Full", "Pest Trap No Bait", "Crop Fever", "Coin Rain Overlay"] });
});

test("skyocean: the crop fever effects and the trap bait panel have no gsm match", () => {
  const result = convertWith(skyocean, {
    [CONFIG_PATH]: config({
      garden: { pestBaitType: true, crop_fever_effect: { enabled: true, startingSound: true, hueShiftingShader: true, coinRain: true } },
    }),
  });
  assert.deepEqual(result.config, {});
  assert.deepEqual(result.unmapped.map((u) => u.path).sort(), [
    "garden.crop_fever_effect.coinRain", "garden.crop_fever_effect.enabled", "garden.crop_fever_effect.hueShiftingShader",
    "garden.crop_fever_effect.startingSound", "garden.pestBaitType",
  ]);
});

test("skyocean: any hotspot or wormhole shape draws the gsm circle and is taken over", () => {
  for (const shape of ["circleSurface", "circleOutline", "circleColumn"]) {
    const result = convertWith(skyocean, {
      [CONFIG_PATH]: config({
        fishing: {
          hotspot: { circleSurface: false, circleOutline: false, circleColumn: false, [shape]: true },
          wormhole: { circleSurface: false, circleOutline: false, circleColumn: false, [shape]: true },
        },
      }),
    });
    assert.deepEqual(result.config.fishing_spots, { enabled: true, hotspot_circle: true, wormhole_finder: true });
    assert.deepEqual(takenOverBy(result, `fishing.hotspot.${shape}`), ["fishing_spots", "fishing_spots.hotspot_circle"]);
    assert.deepEqual(takenOverBy(result, `fishing.wormhole.${shape}`), ["fishing_spots", "fishing_spots.wormhole_finder"]);
    assert.deepEqual(result.unmapped, []);
  }
});

test("skyocean: every heart of the mountain tooltip line keeps the gsm powder tooltip", () => {
  for (const line of ["hotmTotalProgress", "hotmDisplayShiftCost", "hotmDisplayTotalLeft"]) {
    const result = convertWith(skyocean, {
      [CONFIG_PATH]: config({ mining: { hotmTotalProgress: false, hotmDisplayShiftCost: false, hotmDisplayTotalLeft: false, [line]: true } }),
    });
    assert.deepEqual(result.config.hotm_helper, { enabled: true, powder_tooltip: true });
    assert.deepEqual(takenOverBy(result, `mining.${line}`), ["hotm_helper", "hotm_helper.powder_tooltip"]);
    assert.deepEqual(result.unmapped, []);
  }
});

test("skyocean: the heart of the forest tooltip follows the two lines gsm shows", () => {
  const shiftCost = convertWith(skyocean, {
    [CONFIG_PATH]: config({ foraging: { hotfTotalProgress: false, hotfDisplayShiftCost: true, hotfDisplayTotalLeft: false } }),
  });
  assert.deepEqual(shiftCost.config.hotf, { enabled: true, tooltip_details: true });
  assert.deepEqual(takenOverBy(shiftCost, "foraging.hotfDisplayShiftCost"), ["hotf", "hotf.tooltip_details"]);

  const totalLeft = convertWith(skyocean, {
    [CONFIG_PATH]: config({ foraging: { hotfTotalProgress: false, hotfDisplayShiftCost: false, hotfDisplayTotalLeft: true } }),
  });
  assert.deepEqual(totalLeft.config.hotf, { tooltip_details: false });
  assert.deepEqual(totalLeft.unmapped.map((u) => u.path), ["foraging.hotfDisplayTotalLeft"]);
});

test("skyocean: reminder titles and the find ding go with the alert they belong to", () => {
  const withAlert = convertWith(skyocean, {
    [CONFIG_PATH]: config({
      foraging: { hotfReminder: true, reminderTitle: true },
      mining: { hotmReminder: true, reminderTitle: true, showTitleOnFind: true, playDingOnFind: true },
    }),
  });
  assert.deepEqual(withAlert.config.hotf, { enabled: true, hotf_reminder: true });
  assert.deepEqual(withAlert.config.hotm_helper, { enabled: true, upgrade_reminder: true });
  assert.deepEqual(withAlert.config.metal_detector, { found_alert: true });
  assert.deepEqual(takenOverBy(withAlert, "foraging.reminderTitle"), ["hotf.hotf_reminder"]);
  assert.deepEqual(takenOverBy(withAlert, "mining.reminderTitle"), ["hotm_helper.upgrade_reminder"]);
  assert.deepEqual(takenOverBy(withAlert, "mining.playDingOnFind"), ["metal_detector.found_alert"]);
  assert.deepEqual(withAlert.unmapped, []);

  const alone = convertWith(skyocean, {
    [CONFIG_PATH]: config({
      foraging: { hotfReminder: false, reminderTitle: true },
      mining: { hotmReminder: false, reminderTitle: true, showTitleOnFind: false, playDingOnFind: true },
    }),
  });
  assert.deepEqual(alone.config.hotf, { hotf_reminder: false });
  assert.deepEqual(alone.config.hotm_helper, { upgrade_reminder: false });
  assert.deepEqual(alone.config.metal_detector, { found_alert: false });
  for (const path of ["foraging.reminderTitle", "mining.reminderTitle", "mining.playDingOnFind"]) assert.deepEqual(takenOverBy(alone, path), []);
});

test("skyocean: a single ported option switches its gsm feature on", () => {
  const features: [category: string, option: string, feature: string][] = [
    ["slayer", "enableBlazeHighlight", "slayer"],
    ["slayer", "highlightOwnBoss", "slayer"],
    ["slayer", "highlightMini", "slayer"],
    ["fishing", "enableTrophyNumbers", "trophy_fish_tracker"],
    ["foraging", "hotfStackSize", "hotf"],
    ["foraging", "hotfReminder", "hotf"],
    ["lore_modifiers", "dungeonQuality", "dungeon_item_helpers"],
    ["mining", "modifyCommissions", "commission_waypoints"],
    ["misc", "itemStarStacksize", "item_badges"],
    ["misc", "showHiddenPetCandy", "pet_extras"],
    ["misc", "hideImplosions", "no_render"],
  ];
  for (const [category, option, feature] of features) {
    const on = convertWith(skyocean, { [CONFIG_PATH]: config({ [category]: { [option]: true } }) });
    assert.equal(on.config[feature]?.enabled, true, `${category}.${option} left ${feature} off`);
    assert.ok(takenOverBy(on, `${category}.${option}`).includes(feature), `${category}.${option} does not take over`);
    const off = convertWith(skyocean, { [CONFIG_PATH]: config({ [category]: { [option]: false } }) });
    assert.ok(!("enabled" in (off.config[feature] ?? {})), `${category}.${option} switched ${feature}`);
  }
  const bigBoysOnly = convertWith(skyocean, { [CONFIG_PATH]: config({ slayer: { highlightMini: false, highlightBigBoys: true } }) });
  assert.deepEqual(bigBoysOnly.config.slayer, { highlights: ["Boss"] });
});

test("skyocean: mining converts with its dropdown, sliders and shaft titles", () => {
  const result = convertWith(skyocean, {
    [CONFIG_PATH]: config({
      mining: {
        modifyCommissions: true, chAreaWalls: true, puzzlerSolver: false, fetchurHelper: true,
        forgeReminder: true, forgeReminderDelay: 45, forgeReminderAction: "CALL_FRED", forgeReminderBusy: true,
        hotmStackSize: true, hotmTotalProgress: false, hotmDisplayShiftCost: false, hotmDisplayTotalLeft: false, hotmReminder: false,
        metalDetectorSolver: true, showTitleOnFind: false,
        scatha: { wormAnnouncer: false, wormCooldown: true, replacePetMessage: false, petDropTitle: false },
        mineshaft: {
          shaftAnnouncement: true, shaftAnnounceType: "PARTY", showTitle: true, corpseWaypoint: false, keyAnnouncement: true,
        },
      },
    }),
  });
  const c = result.config;
  assert.deepEqual(c.commission_waypoints, { enabled: true, highlight_done: true, highlight_progress: true });
  assert.deepEqual(c.crystal_hollows, { enabled: true, area_walls: true });
  assert.deepEqual(c.dwarven_solvers, { enabled: true, fetchur_solver: true, puzzler_solver: false });
  assert.deepEqual(c.forge, {
    enabled: true, forge_ready_alerts: true, reminder_action: "Call Fred", reminder_delay: gsmSetting("forge.reminder_delay")!.range![1],
    skip_when_busy: true,
  });
  assert.ok(gsmSetting("forge.reminder_delay")!.range![1] < 45);
  assert.deepEqual(c.hotm_helper, { enabled: true, powder_tooltip: false, show_levels: true, upgrade_reminder: false });
  assert.deepEqual(c.metal_detector, { enabled: true, found_alert: false });
  assert.deepEqual(c.scatha, {
    enabled: true, cooldown_alert: true, pet_drop_alert: false, replace_pet_message: false, spawn_alert: false,
  });
  assert.deepEqual(c.mineshaft, {
    enabled: true, announce_type: true, corpse_waypoints: false, missing_keys_alert: true, share_shaft: true,
    title_types: gsmSetting("mineshaft.title_types")!.options,
  });
  assert.ok(gsmSetting("mineshaft.title_types")!.options!.length > 1);
  assert.deepEqual(result.problems, []);
  assert.deepEqual(result.unmapped, []);
});

test("skyocean: each forge reminder action is a gsm choice", () => {
  const actions = { WARP: "Warp to Forge", CALL_FRED: "Call Fred", BOTH: "Both" };
  for (const [action, choice] of Object.entries(actions)) {
    const result = convertWith(skyocean, { [CONFIG_PATH]: config({ mining: { forgeReminderAction: action } }) });
    assert.deepEqual(result.config.forge, { reminder_action: choice });
    assert.deepEqual(result.problems, []);
  }
});

test("skyocean: a chat only shaft announcement shares nothing and adds no titles", () => {
  const chatOnly = convertWith(skyocean, {
    [CONFIG_PATH]: config({ mining: { mineshaft: { shaftAnnouncement: true, shaftAnnounceType: "CHAT", showTitle: false } } }),
  });
  assert.deepEqual(chatOnly.config.mineshaft, { enabled: true, announce_type: true, share_shaft: false });

  const silent = convertWith(skyocean, {
    [CONFIG_PATH]: config({
      mining: { mineshaft: { shaftAnnouncement: false, shaftAnnounceType: "PARTY", showTitle: true, keyAnnouncement: true } },
    }),
  });
  assert.deepEqual(silent.config.mineshaft, { enabled: true, announce_type: false, missing_keys_alert: true, share_shaft: false });
});

test("skyocean: misc and the craft helper convert", () => {
  const result = convertWith(skyocean, {
    [CONFIG_PATH]: config({
      hotkeys: { enabled: true },
      environmental: { hideLightning: true },
      misc: {
        hideEntityFire: false, hideImplosions: true, transparentArmorSelf: 0, transparentArmorOthers: 40,
        previousServer: true, previousServerTime: 900, anvilHelper: true, itemStarStacksize: true, showHiddenPetCandy: false,
        crafthelper: {
          enabled: true, quickSet: false, hideCompleted: false, rawFormatterHideCompleted: true, disallowedSources: ["SACKS", "ACCESSORY_BAG"],
        },
      },
    }),
  });
  const c = result.config;
  assert.deepEqual(c.command_hotkeys, { enabled: true });
  assert.deepEqual(c.no_render, { enabled: true, particles: ["Explosions"], players: ["Own Armor"], world: ["Lightning"] });
  assert.deepEqual(c.previous_servers, { enabled: true, warn_rejoin: true, warn_window: 15 });
  assert.deepEqual(c.anvil_helper, { enabled: true, highlight_matches: true });
  assert.deepEqual(c.item_badges, { enabled: true, stars: true });
  assert.deepEqual(c.pet_extras, { candy_count: false });
  assert.deepEqual(c.craft_helper, { enabled: true, count_sacks: false, count_storage: true, hide_completed: true, quick_set: false });
  assert.deepEqual(result.problems, []);
  assert.deepEqual(result.unmapped, []);
});

test("skyocean: the craft helper overlay alone turns the gsm craft helper on", () => {
  const overlayOnly = convertWith(skyocean, {
    [CONFIG_PATH]: config({ misc: { crafthelper: { enabled: false, enableOverlay: true, hideCompleted: false, rawFormatterHideCompleted: true } } }),
  });
  assert.deepEqual(overlayOnly.config.craft_helper, { enabled: true, hide_completed: true });
  assert.deepEqual(takenOverBy(overlayOnly, "misc.crafthelper.enableOverlay"), ["craft_helper"]);
  assert.deepEqual(takenOverBy(overlayOnly, "misc.crafthelper.rawFormatterHideCompleted"), ["craft_helper.hide_completed"]);
  assert.deepEqual(takenOverBy(overlayOnly, "misc.crafthelper.hideCompleted"), ["craft_helper.hide_completed"]);
  assert.deepEqual(overlayOnly.unmapped, []);

  const neither = convertWith(skyocean, { [CONFIG_PATH]: config({ misc: { crafthelper: { enabled: false, enableOverlay: false } } }) });
  assert.deepEqual(neither.config.craft_helper, { enabled: false });
});

test("skyocean: lightning is read from the place older configs kept it", () => {
  const result = convertWith(skyocean, { [CONFIG_PATH]: { ...config({ misc: { hideLightning: true } }), "rconfig:version": 11 } });
  assert.deepEqual(result.config.no_render, { enabled: true, world: ["Lightning"] });
  assert.deepEqual(result.unmapped, []);
});

test("skyocean: a switched off option never switches a wider gsm feature off", () => {
  const result = convertWith(skyocean, {
    [CONFIG_PATH]: config({
      fishing: { fixBobber: false, hideOtherBobbers: false },
      mining: { forgeReminder: false, hotmReminder: false, chAreaWalls: false },
      misc: { hideEntityFire: false, anvilHelper: false, previousServer: false, transparentArmorSelf: 100 },
    }),
  });
  for (const [id, record] of Object.entries(result.config)) assert.ok(!("enabled" in record), `${id} was switched`);
  assert.deepEqual(result.config.no_render, { world: [] });
});

test("skyocean: switches with no gsm match are listed and inventory buttons are not", () => {
  const result = convertWith(skyocean, {
    [CONFIG_PATH]: config({
      clickablePrefix: true,
      gambling: { dungeonsGambling: true, vanguardGambling: true },
      inventory: { accessoriesHelper: true },
      misc: { queueEstimation: true, crafthelper: { parentAmount: true } },
      buttons: { button0: { ...button("minecraft:compass", "warp hub"), disabled: true } },
    }),
  });
  assert.deepEqual(result.unmapped.map((u) => u.path).sort(), [
    "clickablePrefix", "gambling.dungeonsGambling", "gambling.vanguardGambling", "inventory.accessoriesHelper",
    "misc.crafthelper.parentAmount", "misc.queueEstimation",
  ]);
  assert.deepEqual(result.config, {});
});

const craftHelperAt = (position: Json, screen = DEFAULT_SCREEN) =>
  convertWith(skyocean, { [CONFIG_PATH]: config({ overlays: { craftHelper: position, cropFeverCoinRain: { x: 0, y: 0, scale: 1 } } }) }, { screen });

test("skyocean: a moved craft helper overlay keeps its place", () => {
  const moved = craftHelperAt({ x: 40, y: 60, scale: 1.5 });
  assert.deepEqual(moved.config, { craft_helper: { hud: { x: 40, y: 60, scale: 1.5 } } });
  assert.equal(moved.screenUsed, false);
  assert.deepEqual(moved.problems, []);

  const aligned = craftHelperAt({ x: 40, y: 60, scale: 1, alignment: "START" });
  assert.deepEqual(aligned.config.craft_helper, { hud: { x: 40, y: 60 } });
});

test("skyocean: an overlay still at the default is skipped", () => {
  assert.deepEqual(craftHelperAt({ x: 5, y: 200, scale: 1 }).config, {});
  assert.deepEqual(craftHelperAt({ x: 5, y: 200, scale: 1, alignment: "START" }).config, {});
  assert.deepEqual(craftHelperAt({ x: 5, y: 200 }).config, {});
  assert.equal(craftHelperAt({ x: 5, y: 200, scale: 1 }).screenUsed, false);

  const rescaled = craftHelperAt({ x: 5, y: 200, scale: 0.8 });
  assert.deepEqual(rescaled.config.craft_helper, { hud: { x: 5, y: 200, scale: 0.8 } });
});

test("skyocean: negative overlay offsets count from the far edge of the window", () => {
  const result = craftHelperAt({ x: -120, y: -80, scale: 1 }, { width: 1280, height: 720 });
  assert.deepEqual(result.config.craft_helper, { hud: { x: 1160, y: 640 } });
  assert.equal(result.screenUsed, true);

  const assumed = craftHelperAt({ x: -120, y: 30, scale: 1 });
  assert.deepEqual(assumed.config.craft_helper, { hud: { x: DEFAULT_SCREEN.width - 120, y: 30 } });
  assert.equal(assumed.screenUsed, true);
});

test("skyocean: end and center aligned overlays use the matching gsm anchor", () => {
  const fromRight = craftHelperAt({ x: -10, y: 30, scale: 2, alignment: "END" });
  assert.deepEqual(fromRight.config.craft_helper, { hud: { x: -10, y: 30, scale: 2, anchor: "TOP_RIGHT" } });
  assert.equal(fromRight.screenUsed, false);

  const fromLeft = craftHelperAt({ x: 900, y: 30, scale: 1, alignment: "END" });
  assert.deepEqual(fromLeft.config.craft_helper, { hud: { x: 900 - DEFAULT_SCREEN.width, y: 30, anchor: "TOP_RIGHT" } });
  assert.equal(fromLeft.screenUsed, true);

  const centered = craftHelperAt({ x: 500, y: 10, scale: 1, alignment: "CENTER" });
  assert.deepEqual(centered.config.craft_helper, { hud: { x: 500 - DEFAULT_SCREEN.width / 2, y: 10, anchor: "TOP_CENTER" } });

  const centeredFromRight = craftHelperAt({ x: -100, y: 10, scale: 1, alignment: "CENTER" });
  assert.deepEqual(centeredFromRight.config.craft_helper, { hud: { x: DEFAULT_SCREEN.width / 2 - 100, y: 10, anchor: "TOP_CENTER" } });

  const defaultSpotRealigned = craftHelperAt({ x: 5, y: 200, scale: 1, alignment: "END" });
  assert.deepEqual(defaultSpotRealigned.config.craft_helper, { hud: { x: 5 - DEFAULT_SCREEN.width, y: 200, anchor: "TOP_RIGHT" } });
});

test("skyocean: overlay scale is kept inside the gsm range", () => {
  assert.deepEqual(craftHelperAt({ x: 40, y: 60, scale: 5 }).config.craft_helper, { hud: { x: 40, y: 60, scale: 3 } });
  assert.deepEqual(craftHelperAt({ x: 40, y: 60, scale: 0.2 }).config.craft_helper, { hud: { x: 40, y: 60, scale: 0.5 } });
});

test("skyocean: plain command hotkeys are carried over", () => {
  const data = portableOf({
    [HOTKEYS_PATH]: stored({
      categories: [{ name: "warps", id: "a" }],
      hotkeys: [
        hotkey(["key.keyboard.h"], "warp hub"),
        hotkey(["key.mouse.4"], "/pets"),
        hotkey(["key.keyboard.left.shift", "key.keyboard.g"], "warp garden"),
        hotkey(["key.keyboard.j"], "warp dungeon_hub", { enabled: false }),
        hotkey(["key.keyboard.k"], "warp forge", { condition: { type: "island", islands: ["DWARVEN_MINES"] } }),
        hotkey(["key.keyboard.l"], "storage", { keybind: keybind(["key.keyboard.l"], "GUI") }),
        hotkey(["key.keyboard.m"], "   "),
        hotkey(["key.keyboard.n"], "bz", { action: { type: "message", command: "bz" } }),
        hotkey(["key.keyboard.unknown"], "ah"),
        hotkey(["scancode.42"], "ah"),
        hotkey(["key.keyboard.o"], "wardrobe", { keybind: keybind(["key.keyboard.o"], "IN_GAME") }),
      ],
    }),
  });
  assert.deepEqual(data.hotkeys, [
    { key: "key.keyboard.h", command: "warp hub" },
    { key: "key.mouse.4", command: "pets" },
    { key: "key.keyboard.o", command: "wardrobe" },
  ]);
  assert.deepEqual(data.inventoryButtons, []);
});

test("skyocean: hotkeys saved before categories existed are read from hotkeys.json only", () => {
  const legacy = stored([hotkey(["key.keyboard.h"], "warp hub")]);
  assert.deepEqual(portableOf({ [HOTKEYS_PATH]: legacy }).hotkeys, [{ key: "key.keyboard.h", command: "warp hub" }]);
  assert.deepEqual(portableOf({ "config/skyocean/data/other.json": legacy }).hotkeys, []);
  assert.deepEqual(portableOf({ "config/skyocean/data/text_replacements.json": stored({ categories: [], replacements: [] }) }).hotkeys, []);
});

test("skyocean: hotkeys reach the gsm hotkey setup", () => {
  const result = convertWith(skyocean, {
    [CONFIG_PATH]: config({ hotkeys: { enabled: true } }),
    [HOTKEYS_PATH]: stored({ categories: [], hotkeys: [hotkey(["key.keyboard.h"], "warp hub"), hotkey(["key.mouse.4"], "pets")] }),
  });
  assert.deepEqual(result.setups.hotkeys, {
    hotkeys: [
      { key: "key.keyboard.h", command: "warp hub", islands: [] },
      { key: "key.mouse.4", command: "pets", islands: [] },
    ],
  });
  assert.deepEqual(result.setupSummary, [{ id: "hotkeys", kept: 2, dropped: 0 }]);
  assert.deepEqual(result.config, { command_hotkeys: { enabled: true } });
  assert.deepEqual(result.problems, []);
});

test("skyocean: inventory buttons keep their tab slot", () => {
  const data = portableOf({
    [CONFIG_PATH]: config({
      inventory: { inventoryButtons: true },
      buttons: {
        button0: button("minecraft:compass", "warp hub"),
        button1: button("RUNEBOOK", "/runes"),
        button2: button("minecraft:barrier", "pets", true),
        button3: button("minecraft:paper", ""),
        button6: button("Minecraft:Ender_Chest", "ec"),
        button7: button("minecraft:chest", "storage"),
        button13: button("minecraft:emerald", "bz"),
      },
    }),
  });
  assert.deepEqual(data.inventoryButtons, [
    { x: 4, y: -20, anchor: "TOP_LEFT", command: "warp hub", icon: "minecraft:compass" },
    { x: 29, y: -20, anchor: "TOP_LEFT", command: "runes" },
    { x: 154, y: -20, anchor: "TOP_LEFT", command: "ec", icon: "minecraft:ender_chest" },
    { x: 4, y: 2, anchor: "BOTTOM_LEFT", command: "storage", icon: "minecraft:chest" },
    { x: 154, y: 2, anchor: "BOTTOM_LEFT", command: "bz", icon: "minecraft:emerald" },
  ]);
  assert.deepEqual(data.hotkeys, []);
});

test("skyocean: inventory buttons are left behind while the feature is off", () => {
  const buttons = { button0: button("minecraft:compass", "warp hub") };
  assert.deepEqual(portableOf({ [CONFIG_PATH]: config({ inventory: { inventoryButtons: false }, buttons }) }).inventoryButtons, []);
  assert.deepEqual(portableOf({ [CONFIG_PATH]: config({ buttons }) }).inventoryButtons, []);

  const result = convertWith(skyocean, { [CONFIG_PATH]: config({ inventory: { inventoryButtons: true }, buttons }) });
  assert.deepEqual(result.setups["inventory-buttons"], {
    buttons: [{ x: 4, y: -20, anchor: "TOP_LEFT", icon: "minecraft:compass", command: "warp hub" }],
  });
  assert.deepEqual(result.config, { inventory_buttons: { enabled: true } });
});
