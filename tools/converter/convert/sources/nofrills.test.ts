import { test } from "node:test";
import assert from "node:assert/strict";
import { gsmFeatures, gsmSetting, ruleTarget, type ConvertOptions, type Screen, type Source } from "../engine.ts";
import { convertWith } from "../testing.ts";
import { nofrills } from "./nofrills.ts";
import { odin } from "./odin.ts";
import { skyblocker } from "./skyblocker.ts";
import { skyhanni } from "./skyhanni.ts";

const CONFIG_PATH = "config/NoFrills/Configuration.json";
const SCREEN: Screen = { width: 960, height: 540 };

const GREEN = -16711936;
const CYAN = -16711681;
const HALF_GREEN = 0x7f00ff00;
const GREEN_WITHOUT_ALPHA = 0x00ff00;
const RGB = 0xffffff;
const listed = (list: unknown, entry: string) => (list as string[]).includes(entry);

type Config = Record<string, Record<string, unknown>>;

const claims = (source: Source, path: string, json: unknown) => source.read({ path, json }) !== undefined;
const run = (config: Config, options: ConvertOptions = {}) => convertWith(nofrills, { [CONFIG_PATH]: config }, options);

function converted(config: Config, options: ConvertOptions = {}) {
  const result = run(config, options);
  assert.deepEqual(result.problems, []);
  return result.config;
}

function portable(config: Config, screen: Screen = SCREEN) {
  const reading = nofrills.read({ path: CONFIG_PATH, json: config });
  assert.ok(reading);
  return nofrills.portable!(reading.values, { screen, guiScale: 2 });
}

const element = (settings: Record<string, unknown> = {}) => ({ enabled: true, added: true, ...settings });

test("nofrills: every rule points at a gsm feature or setting", () => {
  const bad: string[] = [];
  for (const rule of nofrills.rules) {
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

test("nofrills: the config file is claimed by its path", () => {
  assert.ok(claims(nofrills, CONFIG_PATH, { noLoadingScreen: { enabled: true } }));
  assert.ok(claims(nofrills, "NoFrills/Configuration.json", {}));
  assert.ok(claims(nofrills, "minecraft\\config\\nofrills\\configuration.json", { someNewerFeature: { enabled: false } }));
});

test("nofrills: the right path with the wrong shape is left alone", () => {
  assert.ok(!claims(nofrills, CONFIG_PATH, [{ name: "Auto Sprint", enabled: true }]));
  assert.ok(!claims(nofrills, CONFIG_PATH, "noLoadingScreen"));
  assert.ok(!claims(nofrills, CONFIG_PATH, { noLoadingScreen: true, slotBinding: { enabled: true } }));
  assert.ok(!claims(nofrills, CONFIG_PATH, { configVersion: 3, noLoadingScreen: { enabled: true } }));
});

test("nofrills: a bare upload is claimed by its feature keys", () => {
  const config = { noLoadingScreen: { enabled: true }, slotBinding: { enabled: false }, leapOverlay: { enabled: true } };
  assert.ok(claims(nofrills, "Configuration.json", config));
  assert.ok(claims(nofrills, "my nofrills backup.json", config));

  assert.ok(!claims(nofrills, "Configuration.json", { noLoadingScreen: { enabled: true }, slotBinding: { enabled: false } }));
  assert.ok(!claims(nofrills, "Configuration.json", { ...config, some_other: { enabled: true } }));
  assert.ok(!claims(nofrills, "Configuration.json", {}));
});

test("nofrills: other mods and gsm configs are not claimed", () => {
  const gsm = { fullbright: { enabled: true }, viewmodel: { enabled: true, scale: 0.8 }, waypoints: { enabled: false }, scatha: { enabled: true } };
  const odinModules = [{ name: "Simon Says", enabled: true, settings: { "Block Wrong Clicks": true } }];
  const skyhanniConfig = { lastVersion: 90, storage: { hasPlayedBefore: true }, garden: { plotNameInScoreboard: true }, about: { autoUpdates: true } };
  const skyblockerConfig = { version: 5, general: { enableTips: false }, dungeons: { fancyPartyFinder: true }, slayers: { enableHud: true } };

  assert.ok(!claims(nofrills, "config.json", gsm));
  assert.ok(!claims(nofrills, "odin-config.json", odinModules));
  assert.ok(!claims(nofrills, "config.json", skyhanniConfig));
  assert.ok(!claims(nofrills, "skyblocker.json", skyblockerConfig));
  assert.ok(!claims(nofrills, "config/skyhanni/config.json", { noLoadingScreen: { enabled: true }, slotBinding: {} }));
});

test("nofrills: the other sources do not claim a nofrills file", () => {
  const config = { noLoadingScreen: { enabled: true }, slotBinding: { enabled: false }, leapOverlay: { enabled: true } };
  for (const other of [odin, skyblocker, skyhanni]) {
    assert.ok(!claims(other, CONFIG_PATH, config), other.id);
    assert.ok(!claims(other, "Configuration.json", config), other.id);
  }
});

test("nofrills: general features", () => {
  const config = converted({
    priceTooltips: { enabled: true, auction: true, npc: false, pricePaid: true, mote: true },
    infoTooltips: { enabled: true, hexColor: true, createdDate: true, museumDonated: true },
    partyCommands: { enabled: true, prefixes: "? !", dt: true, coords: "Automatic", warp: "Automatic" },
    chatWaypoints: { enabled: true, allEnabled: true, allDuration: 45, allClearOnArrive: true, partyDuration: 300 },
    noRender: { enabled: true, explosions: true, effectDisplay: true, fireOverlay: false },
    itemProtection: { enabled: true, protectStarred: true, protectValue: true, protectValueMin: 25_000_000 },
    autoRequeue: { enabled: true, delay: 60 },
    fullbright: { enabled: false },
  });

  assert.deepEqual(config.item_value_tooltip, {
    enabled: true, bazaar: false, craft_cost: false, lowest_bin: true, motes_price: true, npc_sell_price: false, obtained_date: true,
  });
  assert.deepEqual(config.price_paid, { enabled: true });
  assert.deepEqual(config.tooltip_info, { enabled: true, dye_hex: true });
  assert.equal(config.item_data_copy.enabled, undefined);
  assert.deepEqual(config.museum_overlay, { enabled: true, donated_tooltip: true });
  assert.deepEqual(config.party_commands, { enabled: true, coordinates: true, downtime: true, help: false, ping: false, prefix: "?" });
  assert.deepEqual(config.waypoints, {
    enabled: true, chat_channels: ["All Chat"], chat_lifetime: 45, color: 0xaa55ffff | 0, read_chat: true, remove_on_arrival: true,
  });
  assert.equal(config.no_render.enabled, true);
  assert.equal(listed(config.no_render.particles, "Explosions"), true);
  assert.equal(listed(config.no_render.overlays, "Status Effect Icons"), true);
  assert.equal(listed(config.no_render.menus, "Effects in Inventory"), true);
  assert.equal(listed(config.no_render.overlays, "Fire"), false);
  assert.equal(config.item_protection.protect_starred, true);
  assert.equal(config.item_protection.value_threshold_millions, 25);
  assert.deepEqual(config.auto_requeue, { enabled: true, delay_sec: 3 });
  assert.deepEqual(config.fullbright, { enabled: false, mode: "Ambient" });
});

test("nofrills: sub options follow their module switch", () => {
  const config = converted({
    priceTooltips: { enabled: false, auction: true, pricePaid: true },
    noRender: { enabled: false, explosions: true },
    soundBlocker: { enabled: false, angryEnderman: true },
    classColors: { enabled: false, mage: CYAN },
    tooltipScale: { enabled: false, mode: "Custom", scale: 1.3 },
  });

  assert.deepEqual(config.item_value_tooltip, {
    enabled: false, bazaar: false, craft_cost: false, lowest_bin: false, motes_price: false, npc_sell_price: false,
  });
  assert.deepEqual(config.price_paid, { enabled: false });
  assert.equal(listed(config.no_render.particles, "Explosions"), false);
  assert.equal(config.slayer_cleanup.enabled, undefined);
  assert.equal(listed(config.slayer_cleanup.muted, "Enderman"), false);
  assert.equal(config.dungeon_class_colors, undefined);
  assert.equal(config.input_tweaks, undefined);
});

test("nofrills: untouched settings use the nofrills defaults", () => {
  const config = converted({
    dianaSolver: { enabled: true },
    lividSolver: { enabled: true },
    noCursorReset: { enabled: true },
    wardrobeKeybinds: { enabled: true },
  });

  assert.deepEqual(config.diana.warps, ["hub", "wizard", "stonks", "museum"]);
  assert.equal(config.floor_boss_solvers.livid_highlight, true);
  assert.equal(config.floor_boss_solvers.livid_title, true);
  assert.equal(config.input_tweaks.save_cursor, true);
  assert.equal(config.input_tweaks.cursor_window, 3000);
  assert.equal(config.wardrobe_keybinds.equip_4, "key.keyboard.4");
  assert.equal(config.wardrobe_keybinds.prevent_unequip, false);
});

test("nofrills: dungeon features", () => {
  const config = converted({
    deviceSolvers: { enabled: true, simonSays: true, simonBlockWrong: true, sharpshooter: true, simonFirstFill: HALF_GREEN },
    terminalSolvers: { enabled: true, panes: true, startsWith: true, select: true, inOrderDrawNumbers: true },
    starredMobHighlight: { enabled: true, style: "Both", color: CYAN, fillColor: HALF_GREEN },
    lividSolver: { enabled: true, style: "Filled", color: CYAN, fillColor: GREEN, title: false },
    mimicMessage: { enabled: true, msg: "/pc mimic dead" },
    bonusScoreMessage: { enabled: true, sendPrince: true, msgPrince: "/pc prince dead", sendBat: true, msgBat: "bat dead" },
    leapMessage: { enabled: true, message: "/pc Leaping to {name}" },
    scoreCalculator: { enabled: true, paulState: "Active", showTitle300: true, sendMsg270: true },
    secretChime: { enabled: true, chestToggle: true },
    witherDragons: { enabled: true, alert: true, health: true, spawnWaypoints: true },
    classColors: { enabled: true, mage: CYAN, bers: GREEN },
    croesusSolver: { enabled: true },
  });

  assert.equal(config.device_solvers.enabled, true);
  assert.equal(listed(config.device_solvers.solvers, "Simon Says"), true);
  assert.equal(config.device_solvers.simon_block_wrong, true);
  assert.equal(listed(config.device_solvers.solvers, "Arrows Device"), true);
  assert.equal(listed(config.device_solvers.solvers, "Arrow Align"), false);
  assert.deepEqual(config.terminal_solvers.solved_terminals, ["Correct Panes", "Starts With", "Select All"]);
  assert.equal(config.terminal_solvers.order_numbers, true);
  assert.equal(config.terminal_solvers.block_wrong, true);
  assert.equal(config.dungeon_highlights.enabled, true);
  assert.equal(listed(config.dungeon_highlights.highlights, "Starred Mobs and Fels"), true);
  assert.equal(config.dungeon_highlights.filled, true);
  assert.equal((config.dungeon_highlights.starred_color as number) & RGB, CYAN & RGB);
  assert.equal((config.floor_boss_solvers.livid_color as number) & RGB, GREEN & RGB);
  assert.equal(config.floor_boss_solvers.livid_highlight, true);
  assert.equal(config.floor_boss_solvers.livid_title, false);
  assert.deepEqual(config.mimic_detector, {
    enabled: true, bat_alerts: true, mimic_text: "mimic dead", party_chat: true, prince_text: "prince dead",
  });
  assert.deepEqual(config.spirit_leap, { enabled: true, party_chat: true, party_message: "Leaping to {name}", vanilla_menu: true });
  const withMenu = converted({ leapMessage: { enabled: true }, leapOverlay: { enabled: true } }).spirit_leap;
  assert.equal(withMenu.party_chat, true);
  assert.equal(withMenu.vanilla_menu, undefined);
  assert.deepEqual(config.dungeon_score, {
    enabled: true, alert_s: true, alert_s_plus: true, message_s: "270", party_chat: true,
  });
  assert.deepEqual(config.secret_clicks, { enabled: true, secret_chime: true });
  assert.equal(config.m7_dragons.spawn_alert, true);
  assert.equal(config.m7_dragons.dragon_health, true);
  assert.equal(config.m7_dragons.priority_tracer, false);
  assert.equal((config.dungeon_class_colors.mage_color as number) & RGB, CYAN & RGB);
  assert.equal((config.dungeon_class_colors.berserk_color as number) & RGB, GREEN & RGB);
  assert.equal(config.dungeon_class_colors.enabled, undefined);
  assert.deepEqual(config.chest_profit, { enabled: true, croesus_profit: true, croesus_run_states: true });
});

test("nofrills: kuudra and slayer features", () => {
  const config = converted({
    freshTimer: { enabled: true, send: true },
    kuudraHitbox: { enabled: true, color: GREEN },
    supplyHighlight: { enabled: false, color: CYAN },
    dropOffHighlight: { enabled: true },
    kuudraChestValue: { enabled: true, petBonus: 12 },
    bossHighlight: { enabled: true, outlineColor: CYAN },
    slayerMinibossAlert: { enabled: true },
    killTimer: { enabled: true },
    beaconTracer: { enabled: true, color: GREEN },
    noAttunementSpam: { enabled: false },
  });

  assert.deepEqual(config.kuudra_splits, { enabled: true, announce_fresh: true, fresh_timer: true });
  assert.equal(config.kuudra_hitbox.enabled, true);
  assert.equal((config.kuudra_hitbox.kuudra_color as number) & RGB, GREEN & RGB);
  assert.equal(config.kuudra_waypoints.enabled, true);
  assert.equal(config.kuudra_waypoints.supply_waypoints, true);
  assert.equal((config.kuudra_waypoints.supply_color as number) & RGB, CYAN & RGB);
  assert.deepEqual(config.kuudra_profit, { enabled: true, kuudra_pet_bonus: 12, reward_chest_profit: true });
  assert.equal(config.slayer.enabled, true);
  assert.equal(listed(config.slayer.highlights, "Boss"), true);
  assert.equal(listed(config.slayer.alerts, "Miniboss"), true);
  assert.equal(config.slayer.quest_tracker, true);
  assert.equal(listed(config.slayer.chat_messages, "Kill Time"), true);
  assert.equal(listed(config.slayer.helpers, "Voidgloom"), true);
  assert.equal(listed(config.slayer.voidgloom, "Beacons and Nukekubi"), true);
  assert.equal(listed(config.slayer.alerts, "Spawn and Kill"), true);
  assert.deepEqual(config.slayer_cleanup, { hidden: [] });
});

test("nofrills: fishing, hunting, mining and farming features", () => {
  const config = converted({
    rareAnnounce: { enabled: true, title: true, sound: false },
    radarSolver: { enabled: true },
    cinderbatHighlight: { enabled: true, color: GREEN },
    fusionKeybinds: { enabled: true, repeat: "key.keyboard.r", confirm: "key.keyboard.unknown" },
    honeycombTimer: { enabled: true, color: CYAN },
    scathaMining: { enabled: true, alert: true },
    endNodeHighlight: { enabled: true, style: "Outline", color: GREEN, outlineColor: CYAN },
    commissionHighlight: { enabled: true },
    mouseLock: { enabled: true, keybind: "key.keyboard.grave.accent" },
    plotBorders: { enabled: true, infested: true, current: false, infestedColor: CYAN },
    wateringHelper: { enabled: true, hideParticles: true },
  });

  assert.deepEqual(config.sea_creature_alert, {
    enabled: true, double_hook: false, highlight_rare: false, kill_time: false, rare: true, show_health_hud: false, sound: false,
  });
  assert.deepEqual(config.fishing_spots, { enabled: true, radar_guess: true });
  assert.equal(listed(config.shard_mob_highlights.mobs, "Cinderbat"), true);
  assert.deepEqual(config.hunting_menus, { enabled: true, repeat_fusion_key: "key.keyboard.r" });
  assert.deepEqual(config.scatha, { enabled: true, cooldown_alert: false, spawn_alert: true });
  assert.equal(config.zealots_and_nodes.ender_nodes, true);
  assert.equal((config.zealots_and_nodes.node_color as number) & RGB, CYAN & RGB);
  assert.deepEqual(config.commission_waypoints, { enabled: true, highlight_done: true });
  assert.deepEqual(config.farming_mouse_lock, { enabled: true, lock_key: "key.keyboard.grave.accent" });
  assert.deepEqual(config.plots, { border_color: 0x55ff55, parts: ["Plot Map"] });
  assert.equal(config.pests.enabled, true);
  assert.equal(listed(config.pests.show, "Infested Plot Borders"), true);
  assert.equal(listed(config.pests.show, "Infested Plot Waypoints"), true);
  assert.equal(listed(config.pests.show, "Vacuum Trail Waypoint"), true);
  assert.equal(listed(config.pests.show, "Pests HUD"), false);
  assert.equal(listed(config.pests.show, "Highlight Pests"), false);
  assert.equal((config.pests.infested_color as number) & RGB, CYAN & RGB);
  assert.deepEqual(config.greenhouse_helper, {
    enabled: true, dna_solver: false, growth_reminder: false, hide_watering_particles: true, mutation_spots: false, phantomleaf_solver: false,
    water_labels: true,
  });
});

test("nofrills: watering labels follow the watering helper switch", () => {
  const config = converted({ wateringHelper: { enabled: false, hideParticles: true }, phantomleafSolver: { enabled: true } });
  assert.deepEqual(config.greenhouse_helper, {
    enabled: true, hide_watering_particles: false, phantomleaf_solver: true, water_labels: false,
  });
});

test("nofrills: features gsm does not have stay listed", () => {
  const result = run({
    honeycombTimer: { enabled: true }, shroomHighlight: { enabled: true }, queueCooldownTimerElement: element(), kickCooldownTimerElement: element(),
    slotBinding: { enabled: true },
  });
  assert.deepEqual(Object.keys(result.config), ["slot_binding"]);
  assert.deepEqual(result.unmapped.map((entry) => entry.path).sort(), [
    "honeycombTimer", "kickCooldownTimerElement", "queueCooldownTimerElement", "shroomHighlight",
  ]);
});

test("nofrills: tweaks", () => {
  const config = converted({
    noLoadingScreen: { enabled: true },
    noFrontPerspective: { enabled: false },
    middleClickFix: { enabled: true },
    noCursorReset: { enabled: true, clearTicks: 20 },
    tooltipScale: { enabled: true, mode: "Custom", scale: 1.25 },
    instantSneak: { enabled: true },
    unfocusedTweaks: { enabled: true, muteSounds: true, limitFps: true, fpsLimit: 30 },
    noGhostPlace: { enabled: true },
    viewmodel: { enabled: true, offsetX: 0.08, offsetZ: -0.22, rotY: 15, scaleX: 0.75, scaleY: 0.75, scaleZ: 0.75, noHaste: true, speed: 16 },
  });

  assert.deepEqual(config.client_tweaks, {
    enabled: true, camera: false, fps_limit: 30, limit_fps: true, mute_audio: true, skip_front_camera: false,
    skip_loading_screens: true, skip_world_loading: true, unfocused: true,
  });
  assert.deepEqual(config.input_tweaks, {
    enabled: true, cursor_window: 1000, middle_click_fix: true, save_cursor: true, tooltip_scale: 1.25,
  });
  assert.equal(config.item_protection.no_ghost_place, true);
  assert.deepEqual(config.viewmodel, {
    enabled: true, fast_crouch: true, ignore_haste: true,
    offset_x: 0.08, offset_y: 0, offset_z: -0.22, rotate_x: 0, rotate_y: 15, rotate_z: 0, scale: 0.75, swing_speed: 0.4,
    swing_x: 1, swing_y: 1, swing_z: 1, apply_to_fist: false,
  });
});

test("nofrills: viewmodel scale is skipped when the axes differ", () => {
  const config = converted({ viewmodel: { enabled: true, scaleX: 0.75, scaleY: 1, scaleZ: 0.75 } });
  assert.equal(config.viewmodel.scale, undefined);
});

test("nofrills: dropdown values", () => {
  const config = converted({
    etherwarpOverlay: { enabled: true, highlightStyle: "Outline" },
    slotLocking: { enabled: true, overlay: true },
    clockElement: element({ format24: true }),
  });
  assert.equal(config.teleport_overlay.box_style, "Outline");
  assert.equal(config.slot_lock.lock_style, "tint");
  assert.equal(config.system_info_hud.clock_format, "24 hour");

  const defaults = converted({ etherwarpOverlay: { enabled: true }, clockElement: element() });
  assert.equal(defaults.teleport_overlay.box_style, "Filled");
  assert.equal(defaults.system_info_hud.clock_format, "12 hour");
});

test("nofrills: colors are argb and never fully transparent", () => {
  const filled = converted({
    etherwarpOverlay: { enabled: true, highlightStyle: "Filled", fillCorrect: HALF_GREEN, outlineCorrect: CYAN, fillWrong: 0x7fff0000 },
  });
  assert.equal(filled.teleport_overlay.color, HALF_GREEN);
  assert.equal(filled.teleport_overlay.fail_color, 0x7fff0000);
  assert.equal(Math.round(filled.teleport_overlay.fill_alpha as number), 50);

  const outlined = converted({
    etherwarpOverlay: { enabled: true, highlightStyle: "Outline", fillCorrect: HALF_GREEN, outlineCorrect: GREEN_WITHOUT_ALPHA },
  });
  assert.equal(outlined.teleport_overlay.color, GREEN);

  const bad = run({ slotBinding: { enabled: true, boundColor: "#00ffff" } });
  assert.deepEqual(bad.problems, []);
  assert.equal(bad.config.slot_binding.bound_color, undefined);
});

test("nofrills: keybinds", () => {
  const config = converted({
    slotBinding: { enabled: true, keybind: "key.keyboard.left.alt" },
    slotLocking: { enabled: true, keybind: "key.mouse.middle" },
    leapOverlay: { enabled: true, firstKey: 49, secondKey: 3, thirdKey: "key.keyboard.unknown", fourthKey: "key.keyboard.4" },
    chatTweaks: { enabled: true, copyKey: "key.keyboard.c" },
    recipeLookup: { enabled: false, bind: "key.keyboard.r" },
    wardrobeKeybinds: { enabled: true, style: "Custom", custom1: "key.keyboard.f1", custom2: "key.keyboard.unknown", noUnequip: true },
  });

  assert.equal(config.slot_binding.bind_key, "key.keyboard.left.alt");
  assert.equal(config.slot_lock.lock_key, "key.mouse.middle");
  assert.equal(config.spirit_leap.slot_1, "key.keyboard.1");
  assert.equal(config.spirit_leap.slot_2, "key.mouse.4");
  assert.equal(config.spirit_leap.slot_3, undefined);
  assert.equal(config.spirit_leap.slot_4, "key.keyboard.4");
  assert.deepEqual(config.chat_tools, {
    enabled: true, copy_ctrl_click: false, copy_key: "key.keyboard.c", copy_right_click: false, image_preview: false, keep_on_disconnect: false,
  });
  assert.equal(config.item_list, undefined);
  assert.equal(config.wardrobe_keybinds.equip_1, "key.keyboard.f1");
  assert.equal(config.wardrobe_keybinds.equip_2, "");
  assert.equal(config.wardrobe_keybinds.equip_3, "");
  assert.equal(config.wardrobe_keybinds.prevent_unequip, true);
});

test("nofrills: multi selects", () => {
  const config = converted({
    dianaSolver: { enabled: true, hubToggle: false, castleToggle: true, daToggle: true },
    spiritMaskTimerElement: element(),
    phoenixPetTimerElement: element(),
    bonzoMaskTimerElement: { enabled: true, added: false },
    powerElement: element(),
  });

  assert.deepEqual(config.diana.warps, ["castle", "wizard", "stonks", "da", "museum"]);
  assert.equal(config.invincibility_hud.enabled, true);
  assert.deepEqual(config.invincibility_hud.shown_items, ["spirit mask", "phoenix pet"]);
  assert.deepEqual(config.blessings_hud, { enabled: true, shown: ["Power"] });
});

test("nofrills: hud elements need to be enabled and added", () => {
  const config = converted({
    fpsElement: element(),
    pingElement: { enabled: true, added: false },
    dayElement: { enabled: false, added: true },
    armorElement: element(),
    inventoryElement: { enabled: true },
    quiverElement: element({ onlyBow: false }),
    tpsElement: element(),
    lagMeterElement: element({ min: 750 }),
    padTimerElement: element(),
    goldorTickTimerElement: { enabled: false, added: true },
    slayerHealthElement: element(),
    slayerCocoonTimerElement: element(),
  });

  assert.equal(config.system_info_hud.enabled, true);
  assert.equal(config.system_info_hud.show_fps, true);
  assert.equal(config.system_info_hud.show_ping, false);
  assert.equal(config.system_info_hud.show_day, false);
  assert.deepEqual(config.armor_hud, { enabled: true });
  assert.deepEqual(config.inventory_hud, { enabled: false, hide_f3: false, hide_in_menus: false });
  assert.deepEqual(config.quiver_hud, { enabled: true, only_with_bow: false });
  assert.equal(config.system_info_hud.show_server_tps, true);
  assert.deepEqual(config.floor_boss_solvers, { enabled: true, goldor_timers: false, storm_pad_timer: true });
  assert.deepEqual(config.slayer, { enabled: true, quest_alerts: ["Boss Soon", "Cocoon"], quest_tracker: true });
});

test("nofrills: a moved hud element keeps its place", () => {
  const result = run({
    armorElement: element({ x: 0.25, y: 0.5, scale: 1.5 }),
    dungeonMapElement: element({ x: 0.75, y: 0.1 }),
    petDisplayElement: { enabled: false, added: false, x: 0.1, y: 0.2, scale: 0.8 },
  });

  assert.deepEqual(result.problems, []);
  assert.equal(result.screenUsed, true);
  assert.deepEqual(result.config.armor_hud.hud, { x: 240, y: 270, scale: 1.5 });
  assert.deepEqual(result.config.dungeon_map.map_hud, { x: 720, y: 54 });
  assert.deepEqual(result.config.pet_hud, { enabled: false, hud: { x: 96, y: 108, scale: 0.8 } });
});

test("nofrills: hud positions follow the given screen size", () => {
  const config = converted({ armorElement: element({ x: 0.25, y: 0.5 }) }, { screen: { width: 640, height: 360 } });
  assert.deepEqual(config.armor_hud.hud, { x: 160, y: 180 });
});

test("nofrills: a hud element still at the nofrills default is skipped", () => {
  const result = run({
    armorElement: element({ x: 0.5, y: 0.5, scale: 1 }),
    inventoryElement: element(),
    quiverElement: element({ x: 0.5, y: 0.5 }),
    fpsElement: element({ x: 0.5, y: 0.5, scale: 1.0 }),
  });

  assert.deepEqual(result.problems, []);
  assert.equal(result.screenUsed, false);
  assert.deepEqual(result.config.armor_hud, { enabled: true });
  assert.deepEqual(result.config.inventory_hud, { enabled: true, hide_f3: false, hide_in_menus: false });
  assert.equal(result.config.quiver_hud.hud, undefined);
  assert.equal(result.config.system_info_hud.system_hud, undefined);
});

test("nofrills: a resized hud element at the default spot is kept", () => {
  const config = converted({ armorElement: element({ scale: 2 }) });
  assert.deepEqual(config.armor_hud.hud, { x: 480, y: 270, scale: 2 });
});

test("nofrills: elements sharing one gsm hud use the first shown one that was moved", () => {
  const config = converted({
    fpsElement: element(),
    pingElement: { enabled: true, added: false, x: 0.9, y: 0.9 },
    dayElement: element({ x: 0.1, y: 0.2 }),
    clockElement: element({ x: 0.3, y: 0.4 }),
    spiritBearTimerElement: { enabled: false, added: false, x: 0.2, y: 0.3 },
  });

  assert.deepEqual(config.system_info_hud.system_hud, { x: 96, y: 108 });
  assert.deepEqual(config.floor_boss_solvers.boss_timer_hud, { x: 192, y: 162 });
});

test("nofrills: chat rules fill the gsm slots", () => {
  const rule = (settings: Record<string, unknown>) => ({
    name: "rule", enabled: true, caseSensitive: false, matchType: "Contains", cancel: false, title: "", sound: "", ...settings,
  });
  const config = converted({
    chatRules: {
      enabled: true,
      data: {
        rules: [
          rule({ match: "[NPC] Sold (x2)", cancel: true }),
          rule({ match: "Party Finder > .* joined", matchType: "Regex", caseSensitive: true, title: "§aJoined", sound: "minecraft:block.note_block.pling" }),
          rule({ match: "You died", matchType: "StartsWith", cancel: true, enabled: false }),
          rule({ match: "", cancel: true }),
          rule({ match: "Boss slain", matchType: "Equals", title: "§cBoss", islandFilterList: ["Crimson Isle"] }),
          rule({ match: "is ready!", matchType: "EndsWith", caseSensitive: true, cancel: true, title: "Ready" }),
          rule({ match: "Sending to server", matchType: "StartsWith", caseSensitive: true, noWhitespace: true, cancel: true }),
          rule({ match: "Warping...", matchType: "Equals", caseSensitive: true, noWhitespace: true, title: "Warp" }),
        ],
      },
    },
  });

  assert.deepEqual(config.chat_ruleset, {
    enabled: true,
    message_rules: true,
    notifications: true,
    notify_1_pattern: "^(?:Party Finder > .* joined)$",
    notify_1_regex: true,
    notify_1_sound: true,
    notify_1_title: "&aJoined",
    notify_2_pattern: "is ready!$",
    notify_2_regex: true,
    notify_2_sound: false,
    notify_2_title: "Ready",
    notify_3_pattern: "^\\s*Warping\\.\\.\\.\\s*$",
    notify_3_regex: true,
    notify_3_sound: false,
    notify_3_title: "Warp",
    rule_1_pattern: "(?iu)\\[NPC\\] Sold \\(x2\\)",
    rule_1_replacement: "",
    rule_2_pattern: "is ready!$",
    rule_2_replacement: "",
    rule_3_pattern: "^\\s*Sending to server",
    rule_3_replacement: "",
  });
});

test("nofrills: blocked sounds", () => {
  const config = converted({
    soundBlocker: {
      enabled: true, angryEnderman: true, reindrakeGifts: false, composter: true,
      data: { custom: ["minecraft:entity.enderman.scream", " entity.ghast.hurt ", "", 4] },
    },
  });

  assert.deepEqual(config.sound_blocker, { enabled: true, sounds: "minecraft:entity.enderman.scream, entity.ghast.hurt" });
  assert.deepEqual(config.slayer_cleanup, { enabled: true, muted: ["Enderman"] });
  assert.deepEqual(config.fishing_cleanup, { mute_reindrake_gifts: false });
  assert.deepEqual(config.composter_menu, { mute_composter_sounds: true });
});

test("nofrills: enabled switches without a gsm counterpart are reported", () => {
  const result = run({
    autoSprint: { enabled: true },
    slotBinding: { enabled: true },
    armorElement: element({ shadow: true, hideInF3: true, useBackground: true }),
    middleClickOverride: { enabled: true },
    witherDragons: { enabled: true, spawnWaypoints: true },
  });

  assert.deepEqual(result.problems, []);
  assert.deepEqual(result.unmapped.map((entry) => entry.path).sort(), ["autoSprint", "middleClickOverride", "witherDragons.spawnWaypoints"]);
});

test("nofrills: command shortcuts become portable shortcuts", () => {
  const data = portable({
    commandShortcuts: {
      enabled: true,
      data: {
        shortcuts: [
          { shortcut: "/dh", message: "/warp dungeon_hub" },
          { shortcut: "pko", message: "/party kickoffline" },
          { shortcut: "/gg", message: "good game" },
          { shortcut: "", message: "/hub" },
          { shortcut: "/x", message: "/" },
        ],
      },
    },
  });

  assert.deepEqual(data.shortcuts, [
    { alias: "dh", command: "warp dungeon_hub" },
    { alias: "pko", command: "party kickoffline" },
  ]);
  assert.deepEqual(data.hotkeys, []);
  assert.deepEqual(data.inventoryButtons, []);
});

test("nofrills: command keybinds become portable hotkeys", () => {
  const bind = (settings: Record<string, unknown>) => ({
    name: "bind", enabled: true, modifier: "None", allowInGui: false, classFilterList: [], islandFilterList: [], ...settings,
  });
  const data = portable({
    customKeybinds: {
      enabled: true,
      data: {
        binds: [
          bind({ key: "key.keyboard.g", command: "/gfs ender_pearl 16" }),
          bind({ key: 295, command: "/pets", modifier: "Any" }),
          bind({ key: "key.mouse.4", command: "/wardrobe" }),
          bind({ key: "key.keyboard.h", command: "/hub", modifier: "Shift" }),
          bind({ key: "key.keyboard.j", command: "hello party" }),
          bind({ key: "key.keyboard.k", command: "/storage", enabled: false }),
          bind({ key: "key.keyboard.l", command: "/equipment", islandFilterList: ["Dungeons"] }),
          bind({ key: "key.keyboard.unknown", command: "/bz" }),
        ],
      },
    },
  });

  assert.deepEqual(data.hotkeys, [
    { key: "key.keyboard.g", command: "gfs ender_pearl 16" },
    { key: "key.keyboard.f6", command: "pets" },
  ]);
});

test("nofrills: inventory buttons are placed against the inventory frame", () => {
  const button = (settings: Record<string, unknown>) => ({
    scaleX: 1, scaleY: 1, model: "", itemId: "", customModel: "", textures: "", tooltip: "", inventoryOnly: false, snapPosition: true, ...settings,
  });
  const config = {
    inventoryButtons: {
      enabled: true,
      data: {
        buttons: [
          button({ x: 0.6, y: 0.4, command: "/storage", model: "minecraft:ender_chest" }),
          { x: 0.3, y: 0.7, scaleX: 1, scaleY: 1, command: "/pets", stack: { id: "minecraft:bone", count: 1 }, snapPosition: true },
          button({ x: 0.5, y: 0.5, command: "/wardrobe", model: "minecraft:leather_chestplate" }),
          button({ x: 0.5, y: 0.5, command: "/craft", snapPosition: false }),
          button({ x: 0.1, y: 0.1, command: "good game" }),
        ],
      },
    },
  };

  assert.deepEqual(portable(config).inventoryButtons, [
    { x: 9, y: 30, anchor: "TOP_RIGHT", icon: "minecraft:ender_chest", command: "storage" },
    { x: -103, y: 26, anchor: "BOTTOM_LEFT", icon: "minecraft:bone", command: "pets" },
    { x: -87, y: 1, anchor: "BOTTOM_RIGHT", icon: "minecraft:leather_chestplate", command: "wardrobe" },
  ]);

  const result = run(config);
  assert.equal(result.screenUsed, true);
  assert.deepEqual(result.config.inventory_buttons, { enabled: true, only_inventory: false });
});

test("nofrills: buttons without a command do not need the screen size", () => {
  const result = run({
    inventoryButtons: { enabled: true, data: { buttons: [{ x: 0.1, y: 0.1, scaleX: 1, scaleY: 1, command: "hello", inventoryOnly: true, snapPosition: true }] } },
  });
  assert.equal(result.screenUsed, false);
  assert.deepEqual(result.config.inventory_buttons, { enabled: true, only_inventory: true });
});

test("nofrills: the experiment solver follows the experiments it solves", () => {
  const sequences = converted({ experimentSolver: { enabled: true, ultrasequencer: true } });
  assert.deepEqual(sequences.experiment_solvers, {
    enabled: true, block_wrong: true, superpairs_highlights: false, superpairs_items: false,
  });

  const pairs = converted({ experimentSolver: { enabled: true, superpairs: true } });
  assert.deepEqual(pairs.experiment_solvers, {
    enabled: true, block_wrong: false, superpairs_highlights: true, superpairs_items: true,
  });

  const nothingSolved = converted({ experimentSolver: { enabled: true } });
  assert.equal(nothingSolved.experiment_solvers.enabled, false);

  const off = converted({ experimentSolver: { enabled: false, chronomatron: true } });
  assert.equal(off.experiment_solvers.enabled, false);
  assert.equal(off.experiment_solvers.block_wrong, false);
});

test("nofrills: chat waypoint channels", () => {
  const both = converted({ chatWaypoints: { enabled: true, partyEnabled: true, allEnabled: true } });
  assert.deepEqual(both.waypoints.chat_channels, ["Party", "All Chat"]);

  const party = converted({ chatWaypoints: { enabled: true, partyEnabled: true } });
  assert.deepEqual(party.waypoints.chat_channels, ["Party"]);

  const none = converted({ chatWaypoints: { enabled: true } });
  assert.equal(none.waypoints.chat_channels, undefined);
  assert.equal(none.waypoints.read_chat, false);
});

test("nofrills: swing duration becomes a swing speed", () => {
  const swing = (speed: number) => converted({ viewmodel: { enabled: true, speed } }).viewmodel.swing_speed;
  assert.equal(swing(12), 0.5);
  assert.equal(swing(6), 1);
  assert.equal(swing(1), 2.5);
  assert.equal(swing(0), undefined);
  assert.equal(converted({ viewmodel: { enabled: true } }).viewmodel.swing_speed, undefined);
});

test("nofrills: the hotbar swap column carries over without its switch", () => {
  const result = run({ hotbarSwap: { enabled: true, override: 5 } });
  assert.deepEqual(result.problems, []);
  assert.deepEqual(result.config.slot_binding, { last_column_slot: 5 });
  assert.deepEqual(result.unmapped.map((entry) => entry.path), ["hotbarSwap"]);

  assert.equal(converted({ hotbarSwap: { enabled: true, override: 9 } }).slot_binding, undefined);
});

test("nofrills: tooltip scale turns on from its own switch", () => {
  const custom = run({ tooltipScale: { enabled: true, mode: "Custom", scale: 1.5 } });
  assert.deepEqual(custom.config.input_tweaks, { enabled: true, tooltip_scale: 1.5 });
  assert.deepEqual(custom.unmapped, []);

  const dynamic = converted({ tooltipScale: { enabled: true, scale: 1.5 } });
  assert.equal(dynamic.input_tweaks, undefined);
});

test("nofrills: melody progress, dragon spawn boxes and score messages", () => {
  const config = converted({
    melodyMessage: { enabled: true, progress: true, progressMsg: "/pc mel {percent}" },
    witherDragons: { enabled: true, stackType: "Advanced" },
    scoreCalculator: { enabled: true, sendMsg300: true, msg270: "/pc S", msg300: "/pc S+ reached" },
    classNametags: { enabled: true },
  });

  assert.equal(config.terminal_times.melody_progress, true);
  assert.equal(config.terminal_times.melody_33_message, "mel 33%");
  assert.equal(config.terminal_times.melody_67_message, "mel 67%");
  assert.equal(config.m7_dragons.statue_waypoints, true);
  assert.equal(config.dungeon_score.message_s, undefined);
  assert.equal(config.dungeon_score.message_s_plus, "S+ reached");
  assert.deepEqual(config.dungeon_teammates, { enabled: true, class_name_tags: true, class_prefix: true });

  const defaults = converted({
    melodyMessage: { enabled: true },
    witherDragons: { enabled: true },
    classNametags: { enabled: false },
  });
  assert.equal(defaults.terminal_times.melody_33_message, "Melody 33%");
  assert.equal(defaults.terminal_times.melody_67_message, "Melody 67%");
  assert.equal(defaults.m7_dragons.statue_waypoints, false);
  assert.deepEqual(defaults.dungeon_teammates, { class_name_tags: false, class_prefix: false });
});

test("nofrills: slayer boss parts", () => {
  const blaze = converted({ bossHighlight: { enabled: true }, spawnAlert: { enabled: true } });
  assert.deepEqual(blaze.slayer, {
    enabled: true,
    alerts: ["Spawn and Kill", "Miniboss"],
    boss_color: CYAN,
    helpers: ["Tarantula", "Voidgloom", "Inferno", "Riftstalker"],
    highlights: ["Boss", "Minibosses", "Big Boys"],
    inferno: ["Attunements and Pillars", "Fire Pits", "Demon HUD", "Dagger Hint", "Attunement Highlights"],
  });

  const allHelpers = ["Tarantula", "Voidgloom", "Inferno", "Riftstalker"];
  const vampire = converted({ chaliceHighlight: { enabled: true }, stakeAlert: { enabled: false } });
  assert.deepEqual(vampire.slayer, { enabled: true, helpers: allHelpers });

  const legacy = run({ stakeAlert: { enabled: true } });
  assert.deepEqual(legacy.config.slayer, { enabled: true, helpers: allHelpers });
  assert.deepEqual(legacy.unmapped, []);

  const off = converted({ bossHighlight: { enabled: false }, spawnAlert: { enabled: false }, chaliceHighlight: { enabled: false } });
  assert.deepEqual(off.slayer, {
    boss_color: CYAN,
    highlights: ["Minibosses", "Big Boys"],
    inferno: ["Attunements and Pillars", "Fire Pits", "Demon HUD", "Dagger Hint"],
  });
});

test("nofrills: inventory and dungeon map element options", () => {
  const config = converted({
    inventoryElement: element({ hideMode: "Inventory", hideInF3: true }),
    dungeonMapElement: element({ playerNameDisplayMode: "LeapOnly" }),
  });
  assert.deepEqual(config.inventory_hud, { enabled: true, hide_f3: true, hide_in_menus: true });
  assert.deepEqual(config.dungeon_map, { enabled: true, player_names: "holding leap" });

  const others = converted({
    inventoryElement: element({ hideMode: "Any" }),
    dungeonMapElement: element({ playerNameDisplayMode: "Always" }),
  });
  assert.equal(others.inventory_hud.hide_in_menus, true);
  assert.equal(others.dungeon_map.player_names, "always");

  assert.equal(converted({ dungeonMapElement: element() }).dungeon_map.player_names, "never");
});

test("nofrills: fullbright keeps its mode", () => {
  for (const mode of ["Ambient", "Gamma", "Potion"]) {
    assert.deepEqual(converted({ fullbright: { enabled: true, mode } }).fullbright, { enabled: true, mode });
  }
  assert.deepEqual(converted({ fullbright: { enabled: true } }).fullbright, { enabled: true, mode: "Ambient" });
});

test("nofrills: centered and right aligned hud elements keep their alignment", () => {
  const hud = (align: string) => converted({ petDisplayElement: element({ x: 0.75, y: 0.1, align }) }).pet_hud.hud;
  assert.deepEqual(hud("Left"), { x: 720, y: 54 });
  assert.deepEqual(hud("Center"), { x: 240, y: 54, anchor: "TOP_CENTER" });
  assert.deepEqual(hud("Right"), { x: -240, y: 54, anchor: "TOP_RIGHT" });
  assert.deepEqual(converted({ armorElement: element({ x: 0.25, y: 0.5, align: "Vertical" }) }).armor_hud.hud, { x: 240, y: 270 });
});

test("nofrills: untouched colors use the nofrills colors", () => {
  const config = converted({
    slotBinding: { enabled: true },
    etherwarpOverlay: { enabled: true },
    starredMobHighlight: { enabled: true },
    minibossHighlight: { enabled: true, style: "Filled" },
    lividSolver: { enabled: true },
    classColors: { enabled: true, mage: GREEN },
    witherKeyHighlight: { enabled: true },
  });
  assert.equal((config.slot_binding.bound_color as number) & RGB, 0x00ffff);
  assert.equal(config.teleport_overlay.color, HALF_GREEN);
  assert.equal(config.teleport_overlay.fail_color, 0x7fff0000);
  assert.equal(Math.round(config.teleport_overlay.fill_alpha as number), 50);
  assert.equal((config.dungeon_highlights.starred_color as number) & RGB, 0x00ffff);
  assert.equal((config.dungeon_highlights.miniboss_color as number) & RGB, 0xffff00);
  assert.equal(config.dungeon_highlights.key_color, undefined);
  assert.equal((config.floor_boss_solvers.livid_color as number) & RGB, 0x00ff00);
  assert.equal((config.dungeon_class_colors.mage_color as number) & RGB, 0x00ff00);
  assert.equal((config.dungeon_class_colors.tank_color as number) & RGB, 0x00aa00);
});

test("nofrills: the rare creature glow carries without the announcement", () => {
  const extras = { double_hook: false, kill_time: false, show_health_hud: false };
  assert.deepEqual(converted({ rareGlow: { enabled: true } }).sea_creature_alert, {
    enabled: true, highlight_rare: true, rare: false, ...extras,
  });
  assert.deepEqual(converted({ rareAnnounce: { enabled: true, title: true, sound: true }, rareGlow: { enabled: true } }).sea_creature_alert, {
    enabled: true, highlight_rare: true, rare: true, sound: true, ...extras,
  });
});

test("nofrills: the pickaxe ability element brings its hud and not the alert", () => {
  assert.deepEqual(converted({ pickaxeAbilityTimerElement: element() }).pickaxe_ability, { enabled: true, cooldown_hud: true, ready_alert: false });
  assert.deepEqual(converted({ pickaxeAbilityTimerElement: element(), abilityAlert: { enabled: true } }).pickaxe_ability, {
    enabled: true, cooldown_hud: true, ready_alert: true,
  });
  assert.deepEqual(converted({ abilityAlert: { enabled: true } }).pickaxe_ability, { enabled: true, ready_alert: true });
});

test("nofrills: the bobber element shows the gsm hud with or without its timer", () => {
  for (const timer of [true, false]) {
    assert.deepEqual(converted({ bobberElement: element({ timer }) }).bobber_timer, { enabled: true, bobber_timer: true });
  }
  assert.deepEqual(converted({ bobberElement: { enabled: true, timer: true } }).bobber_timer, { enabled: false, bobber_timer: false });
});

test("nofrills: score messages switch on the alert gsm sends them with", () => {
  const score = (settings: Record<string, unknown>) => converted({ scoreCalculator: { enabled: true, ...settings } }).dungeon_score;
  assert.deepEqual(score({ sendMsg300: true }), {
    enabled: true, alert_s: false, alert_s_plus: true, message_s_plus: "300", party_chat: true,
  });
  assert.deepEqual(score({ showTitle270: true }), { enabled: true, alert_s: true, alert_s_plus: false, party_chat: false });
});

test("nofrills: simon progress is only announced while the simon solver is on", () => {
  const announced = (simonSays: boolean) =>
    converted({ deviceSolvers: { enabled: true, simonSays, simonProgressSend: true } }).device_solvers.simon_announce;
  assert.equal(announced(true), true);
  assert.equal(announced(false), false);
});
