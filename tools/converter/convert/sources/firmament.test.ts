import { test } from "node:test";
import assert from "node:assert/strict";
import { DEFAULT_SCREEN, gsmFeatures, gsmSetting, readFiles, ruleTarget, type Source } from "../engine.ts";
import { convertWith } from "../testing.ts";
import { firmament } from "./firmament.ts";
import { odin } from "./odin.ts";
import { skyblocker } from "./skyblocker.ts";
import { skyhanni } from "./skyhanni.ts";

const unbound = { button: null, modifiers: { modifiers: 0 } };
const keyboard = (keyCode: number, modifiers = 0) => ({ button: { keyCode }, modifiers: { modifiers } });
const mouse = (button: number) => ({ button: { mouse: button }, modifiers: { modifiers: 0 } });
const colour = (h: number, s: number, b: number, a: number, c = 0) => ({ h, s, b, a, c });
const at = (x: number, y: number, scale = 1) => ({ x, y, scale });

const SHIFT = 1;
const GLFW = { a: 65, d: 68, k: 75, l: 76, p: 80, f6: 295, leftShift: 340, leftControl: 341 };

const claims = (source: Source, path: string, json: unknown) => source.read({ path, json }) !== undefined;

test("firmament: every rule points at a gsm feature or setting", () => {
  const bad: string[] = [];
  for (const rule of firmament.rules) {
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

test("firmament: files inside a firmament folder are claimed by their path", () => {
  assert.ok(claims(firmament, "config/firmament/hud.json", { "fps-count": true }));
  assert.ok(claims(firmament, "firmament/hud.json", { "fps-count": true }));
  assert.ok(claims(firmament, "minecraft\\config\\Firmament\\fairy-souls.json", { show: true }));
  assert.ok(claims(firmament, "config/firmament/some-newer-config.json", { enabled: true }));
  assert.ok(claims(firmament, "config/firmament/storage/macros.json", { comboActions: [], wheels: [] }));
  assert.ok(claims(firmament, "config/firmament/storage/inventory-buttons.json", { buttons: [] }));
  assert.ok(claims(firmament, "config/firmament/macros.json", { comboActions: [], wheels: [] }));
});

test("firmament: profile data and unknown storage are left alone", () => {
  const profile = "config/firmament/profiles/11111111-2222-3333-4444-555555555555";
  assert.ok(!claims(firmament, `${profile}/locked-slots.json`, { lockedUUIDs: [], overworld: { lockedSlots: [3], boundSlots: [] } }));
  assert.ok(!claims(firmament, `${profile}/pristine-profit.json`, { maxMoneyPerSecond: 1, maxCollectionPerSecond: 1 }));
  assert.ok(!claims(firmament, "config/firmament/storage/DebugLogs.json", []));
  assert.ok(!claims(firmament, "config/firmament/storage/waypoints.json", { route: { label: "route", waypoints: [] } }));
  assert.ok(!claims(firmament, "config/firmament/hud.json", [1, 2]));
});

test("firmament: the backup of the old config layout is not read", () => {
  const backup = "config/firmament-legacy-config-1764000000000";
  assert.ok(!claims(firmament, `${backup}/hud.json`, { "fps-count": true }));
  assert.ok(!claims(firmament, `${backup}/macros.json`, { comboActions: [], wheels: [] }));
  assert.ok(!claims(firmament, `${backup}/inventory-buttons.json`, { buttons: [] }));
  assert.ok(!claims(firmament, `${backup}/profiles/locked-slots/11111111-2222-3333-4444-555555555555.json`, { lockedUUIDs: [] }));
  assert.ok(claims(firmament, "config/firmament/hud.json", { "fps-count": true }));
});

test("firmament: a bare file needs a firmament config name and that config's keys", () => {
  assert.ok(claims(firmament, "hud.json", { "fps-count": true, "fps-count-hud": at(4, 5) }));
  assert.ok(claims(firmament, "slot-locking.json", { lock: keyboard(GLFW.l), "lock-bind": false }));
  assert.ok(claims(firmament, "macros.json", { comboActions: [], wheels: [] }));
  assert.ok(claims(firmament, "inventory-buttons.json", { buttons: [{ x: 2, y: 2, anchorRight: false, anchorBottom: false }] }));

  assert.ok(!claims(firmament, "hud.json", { enabled: true, x: 10, y: 10 }));
  assert.ok(!claims(firmament, "hud.json", { "fps-count": true, somethingElse: 1 }));
  assert.ok(!claims(firmament, "hud.json", {}));
  assert.ok(!claims(firmament, "config.json", { "fps-count": true }));
  assert.ok(!claims(firmament, "waypoints.json", { enabled: true, waypoints: [] }));
  assert.ok(!claims(firmament, "pristine-profit.json", { maxMoneyPerSecond: 1, maxCollectionPerSecond: 1 }));
  assert.ok(!claims(firmament, "inventory-buttons.json", { buttons: [{ label: "bank", command: "bank" }] }));
  assert.ok(!claims(firmament, "macros.json", { macros: [] }));
  assert.ok(!claims(firmament, "locked-slots.json", { lockedUUIDs: [] }));
});

test("firmament: other mods' files are not claimed, and firmament files are not claimed by them", () => {
  const odinConfig = [{ name: "Dungeon Map", enabled: true, settings: {} }];
  const skyhanniConfig = { dungeon: { cleanEnd: { enabled: true } }, garden: {}, lastVersion: 100 };
  const skyblockerConfig = { version: 3, general: {}, uiAndVisuals: {}, dungeons: {} };
  assert.ok(!claims(firmament, "odin-config.json", odinConfig));
  assert.ok(!claims(firmament, "config.json", skyhanniConfig));
  assert.ok(!claims(firmament, "skyblocker.json", skyblockerConfig));
  assert.ok(!claims(firmament, "config/skyhanni/config.json", skyhanniConfig));

  const ours: [string, unknown][] = [
    ["config/firmament/hud.json", { "fps-count": true, "fps-count-hud": at(4, 5) }],
    ["config/firmament/fixes.json", { "auto-sprint": true }],
    ["config/firmament/storage/macros.json", { comboActions: [], wheels: [] }],
    ["hud.json", { "fps-count": true }],
  ];
  for (const [path, json] of ours) {
    for (const other of [odin, skyblocker, skyhanni]) assert.ok(!claims(other, path, json), `${other.id} claimed ${path}`);
  }
});

test("firmament: switches and settings convert", () => {
  const result = convertWith(firmament, {
    "config/firmament/fixes.json": {
      "auto-sprint": true, "auto-sprint-underwater": false, "peek-chat": keyboard(GLFW.p), "peek-chat-scroll": true,
      "hide-mob-effects": true, "hide-potion-effects-hud": false, "disable-hurt-cam": true, "hide-recipe-book": false,
      "hide-off-hand": true,
    },
    "config/firmament/copy-chat.json": { "copy-chat": false },
    "config/firmament/chat-links.json": { "links-enabled": true, "image-enabled": true, "allowed-hosts": "i.imgur.com,example.org" },
    "config/firmament/auto-completions.json": { "warp-complete": false, "warp-is": true },
    "config/firmament/quick-commands.json": { join: true, dh: false },
    "config/firmament/save-cursor-position.json": { enable: true, tolerance: 4500 },
    "config/firmament/storage-overlay.json": {
      "always-replace": true, rows: 10, "scroll-speed": 30, "inverse-scroll": true, "retain-scroll": false,
    },
    "config/firmament/waypoints.json": { "temp-waypoint-duration": 45000, "show-index": true },
    "config/firmament/pristine-profit.json": { timeout: 30000, "fine-gemstones": true },
    "config/firmament/price-data.json": {
      "enable-always": true, "enable-keybind": keyboard(GLFW.leftShift), "avg-lowest-bin-days": "OFF",
    },
    "config/firmament/missing-enchantments.json": { enabled: true, "show-missing-enchantments": unbound },
    "config/firmament/lore-timers.json": { show: false, "show-creation": true },
    "config/firmament/pickaxe-info.json": { "ability-cooldown": false, "ability-cooldown-toast": false, "fuel-bar": true },
    "config/firmament/wardrobe-keybinds.json": { "wardrobe-keybinds": true, "allow-unequipping": false },
    "config/firmament/configconfig.json": { "enable-moulconfig": true },
  });
  const c = result.config;
  assert.deepEqual(c.chat_tools, {
    enabled: true, copy_right_click: false, image_hosts: "i.imgur.com,example.org", image_preview: true, peek_key: "key.keyboard.p",
    peek_scroll: true,
  });
  assert.equal(c.command_completions.enabled, false);
  assert.deepEqual(c.shortcuts, { disabled_defaults: ["dh"] });
  assert.deepEqual(c.no_render, { enabled: true, menus: ["Effects in Inventory"], overlays: ["Hurt Cam"] });
  assert.deepEqual(c.input_tweaks, { enabled: true, cursor_window: 3000, save_cursor: true });
  assert.deepEqual(c.storage_overlay, { enabled: true, columns: 8, invert_scroll: true, keep_scroll: false, scroll_speed: 30 });
  assert.deepEqual(c.waypoints, { enabled: true, chat_lifetime: 45, number_points: true, read_chat: true });
  assert.deepEqual(c.gemstone_tracker, { enabled: true, sell_as: "Fine" });
  assert.deepEqual(c.item_value_tooltip, { enabled: true, avg_bin: false, obtained_date: true, only_on_shift: true });
  assert.deepEqual(c.tooltip_info, { enabled: true, countdown_ends: false, missing_enchants: true, missing_on_shift: false });
  assert.deepEqual(c.pickaxe_ability, { enabled: true, crosshair_cooldown: false, fuel_bar: true, ready_alert: false });
  assert.deepEqual(c.wardrobe_keybinds, { enabled: true, prevent_unequip: true });
  assert.deepEqual(result.problems, []);
  assert.equal(result.screenUsed, false);
  assert.deepEqual(result.unmapped.map((u) => u.path).sort(), [
    "auto-completions.warp-is", "chat-links.links-enabled", "fixes.auto-sprint", "fixes.hide-off-hand", "quick-commands.join",
  ]);
});

test("firmament: a zero duration turns chat waypoints and the gemstone tracker off", () => {
  const result = convertWith(firmament, {
    "config/firmament/waypoints.json": { "temp-waypoint-duration": 0 },
    "config/firmament/pristine-profit.json": { timeout: 0, "fine-gemstones": false },
    "config/firmament/quick-commands.json": { dh: true },
  });
  assert.deepEqual(result.config.waypoints, { enabled: false, read_chat: false });
  assert.deepEqual(result.config.gemstone_tracker, { enabled: false, sell_as: "Flawed" });
  assert.deepEqual(result.config.shortcuts, { enabled: true, warp_commands: true });
});

test("firmament: keybinds carry the key, never a modifier combo", () => {
  const result = convertWith(firmament, {
    "config/firmament/wardrobe-keybinds.json": {
      "wardrobe-keybinds": true, "next-page": keyboard(GLFW.d), "previous-page": mouse(3), "slot-1": unbound,
      "slot-2": keyboard(GLFW.f6, SHIFT), "slot-3": { button: { scanCode: 86 }, modifiers: { modifiers: 0 } },
    },
    "config/firmament/diana.json": { "ancestral-spade": true, "nearby-waypoints": false, "ancestral-teleport": mouse(2) },
    "config/firmament/slot-locking.json": {
      lock: keyboard(GLFW.l), bind: keyboard(GLFW.k), "lock-uuid": keyboard(GLFW.l, SHIFT),
    },
    "config/firmament/power-user.json": {
      "show-item-id": false, "copy-item-id": keyboard(GLFW.leftControl), "copy-lore": unbound, "copy-nbt-data": unbound,
    },
    "config/firmament/item-hotkeys.json": { "global-trade-interface": keyboard(GLFW.a) },
    "config/firmament/price-data.json": { "enable-always": true, "enable-keybind": keyboard(GLFW.a) },
  });
  const c = result.config;
  assert.deepEqual(c.wardrobe_keybinds, {
    enabled: true, equip_1: "", next_page: "key.keyboard.d", previous_page: "key.mouse.4",
  });
  assert.deepEqual(c.diana, {
    enabled: true, burrows: ["Spade Guess", "Arrow Guess", "Beacon Line", "Use Spade Reminder"], warp_key: "key.mouse.middle",
  });
  assert.deepEqual(c.slot_lock, { enabled: true, lock_key: "key.keyboard.l" });
  assert.deepEqual(c.slot_binding, { enabled: true, bind_key: "key.keyboard.k" });
  assert.equal(c.item_protection, undefined);
  assert.deepEqual(c.item_data_copy, {
    enabled: true, copy_data_key: "", copy_id_key: "key.keyboard.left.control", copy_lore_key: "", id_in_tooltip: false,
  });
  assert.deepEqual(c.search_overlay, { enabled: true, auction_house: false, bazaar: false, market_lookup_key: "key.keyboard.a" });
  assert.deepEqual(c.item_value_tooltip, { enabled: true });
  assert.deepEqual(result.problems, []);
});

test("firmament: lock and bind on the same key keep only the lock", () => {
  const result = convertWith(firmament, {
    "config/firmament/slot-locking.json": { lock: keyboard(GLFW.l), "lock-uuid": keyboard(GLFW.p), bind: keyboard(GLFW.l) },
  });
  assert.deepEqual(result.config.slot_lock, { enabled: true, lock_key: "key.keyboard.l" });
  assert.equal(result.config.slot_binding, undefined);
  assert.deepEqual(result.config.item_protection, { protect_key: "key.keyboard.p" });

  const noLock = convertWith(firmament, { "config/firmament/slot-locking.json": { lock: unbound, bind: unbound } });
  assert.deepEqual(noLock.config.slot_lock, { enabled: false, lock_key: "" });
  assert.deepEqual(noLock.config.slot_binding, { enabled: false, bind_key: "" });
});

test("firmament: colours convert from hue, saturation and brightness", () => {
  const result = convertWith(firmament, {
    "config/firmament/etherwarp-overlay.json": {
      "etherwarp-overlay": true, cube: true, wireframe: true,
      "cube-colour": colour(0.779085, 1, 1, 60), "cube-colour-fail": colour(0, 0, 0.5019608, 255),
    },
    "config/firmament/pickaxe-info.json": { "ability-colour": colour(0.011655013, 0.7647059, 0.73333335, 128) },
  });
  assert.deepEqual(result.config.teleport_overlay, {
    enabled: true, box_style: "Both", color: 0xffac00ff | 0, fail_color: 0xff808080 | 0, fill_alpha: 23.529411765,
  });
  assert.equal(result.config.pickaxe_ability.crosshair_color, 0x80bb362c | 0);
  assert.deepEqual(result.problems, []);
});

test("firmament: animated colours and an overlay with no box are skipped", () => {
  const result = convertWith(firmament, {
    "config/firmament/etherwarp-overlay.json": {
      "etherwarp-overlay": true, cube: false, wireframe: false, "cube-colour": colour(0.5, 1, 1, 60, 4000),
    },
    "config/firmament/pickaxe-info.json": { "ability-colour": colour(0.5, 1, 1, 0) },
  });
  assert.deepEqual(result.config.teleport_overlay, { enabled: true });
  assert.equal(result.config.pickaxe_ability, undefined);

  const outline = convertWith(firmament, { "config/firmament/etherwarp-overlay.json": { cube: false, wireframe: true } });
  assert.equal(outline.config.teleport_overlay.box_style, "Outline");
  const filled = convertWith(firmament, { "config/firmament/etherwarp-overlay.json": { cube: true, wireframe: false } });
  assert.equal(filled.config.teleport_overlay.box_style, "Filled");
});

test("firmament: hud positions are top left pixels and a default one is skipped", () => {
  const result = convertWith(firmament, {
    "config/firmament/pets.json": { "highlight-pet": false, "pet-overlay": true, "pet-overlay-hud": at(612, 27, 1.5) },
    "config/firmament/pristine-profit.json": { timeout: 30000, position: at(0, 0) },
    "config/firmament/hud.json": {
      "day-count": true, "day-count-hud": at(300, 300), "fps-count": false, "fps-count-hud": at(200, 200),
      "ping-count": true, "ping-count-hud": at(10, 20, 2),
    },
  });
  const c = result.config;
  assert.deepEqual(c.pet_hud, { enabled: true, hud: { x: 612, y: 27, scale: 1.5 } });
  assert.deepEqual(c.pet_extras, { active_highlight: false });
  assert.deepEqual(c.gemstone_tracker, { enabled: true });
  assert.deepEqual(c.system_info_hud, {
    enabled: true, show_coords: false, show_day: true, show_facing: false, show_fps: false, show_ping: true, show_tps: false,
    system_hud: { x: 82, y: 38, scale: 2 },
  });
  assert.deepEqual(result.problems, []);
  assert.equal(result.screenUsed, false);
});

test("firmament: the fps counter position wins, scale is kept in gsm's range and broken positions are skipped", () => {
  const result = convertWith(firmament, {
    "config/firmament/hud.json": {
      "fps-count": true, "fps-count-hud": at(4, 5), "ping-count": true, "ping-count-hud": at(90, 90),
    },
    "config/firmament/pets.json": { "pet-overlay-hud": at(0, 0, 4) },
    "config/firmament/pristine-profit.json": { position: { x: 0.25, y: 0.5, scale: 1 } },
  });
  assert.deepEqual(result.config.system_info_hud.system_hud, { x: 40, y: 14 });
  assert.deepEqual(result.config.pet_hud.hud, { scale: 3 });
  assert.equal(result.config.gemstone_tracker, undefined);

  const untouched = convertWith(firmament, { "config/firmament/hud.json": { "fps-count": true, "fps-count-hud": at(0, 0) } });
  assert.deepEqual(untouched.config.system_info_hud, {
    enabled: true, show_coords: false, show_facing: false, show_fps: true, show_tps: false,
  });

  const off = convertWith(firmament, { "config/firmament/hud.json": { "fps-count": false } });
  assert.deepEqual(off.config.system_info_hud, { enabled: false, show_fps: false });
});

const command = (text: string, ...keySequence: unknown[]) => ({ action: { type: "command", command: text }, keySequence });

test("firmament: single key macros become hotkeys", () => {
  const { inputs } = readFiles([firmament], [{
    path: "config/firmament/storage/macros.json",
    text: JSON.stringify({
      comboActions: [
        command("warp hub", keyboard(GLFW.f6)),
        command("/pets", mouse(4)),
        command("wardrobe", keyboard(GLFW.a), keyboard(GLFW.d)),
        command("equipment", keyboard(GLFW.k, SHIFT)),
        command("storage", unbound),
        command("  ", keyboard(GLFW.p)),
      ],
      wheels: [{ keyBinding: keyboard(GLFW.l), options: [{ type: "command", command: "bank" }] }],
    }),
  }]);
  const portable = firmament.portable!(inputs[0].values, { screen: DEFAULT_SCREEN, guiScale: 2 });
  assert.deepEqual(portable.hotkeys, [
    { key: "key.keyboard.f6", command: "warp hub" },
    { key: "key.mouse.5", command: "pets" },
  ]);
  assert.deepEqual(portable.inventoryButtons, []);
  assert.equal(portable.waypointGroups, undefined);
});

test("firmament: inventory buttons keep their corner, offset and command", () => {
  const button = (x: number, y: number, anchorRight: boolean, anchorBottom: boolean, icon: string, text: string, isGigantic = false) =>
    ({ x, y, anchorRight, anchorBottom, icon, command: text, isGigantic });
  const { inputs } = readFiles([firmament], [{
    path: "config/firmament/storage/inventory-buttons.json",
    text: JSON.stringify({
      buttons: [
        button(-20, 4, false, false, "minecraft:ender_chest", "ec"),
        button(2, -18, true, true, "ASPECT_OF_THE_END", "/warp hub"),
        button(2, 20, true, false, "skull:1a2b3c", "pets"),
        button(-20, -40, false, true, "/give @p diamond_sword[enchantment_glint_override=true] 1", "wardrobe"),
        button(60, 60, false, false, "minecraft:chest", "storage", true),
        button(80, 80, false, false, "", "bank"),
        button(90, 90, false, false, "minecraft:paper", ""),
      ],
    }),
  }]);
  const portable = firmament.portable!(inputs[0].values, { screen: DEFAULT_SCREEN, guiScale: 2 });
  assert.deepEqual(portable.inventoryButtons, [
    { x: -20, y: 4, anchor: "TOP_LEFT", icon: "minecraft:ender_chest", command: "ec" },
    { x: 2, y: -18, anchor: "BOTTOM_RIGHT", command: "warp hub" },
    { x: 2, y: 20, anchor: "TOP_RIGHT", command: "pets" },
    { x: -20, y: -40, anchor: "BOTTOM_LEFT", icon: "diamond_sword", command: "wardrobe" },
  ]);
  assert.deepEqual(portable.hotkeys, []);
});

test("firmament: stored buttons and macros switch their gsm features on", () => {
  const result = convertWith(firmament, {
    "config/firmament/inventory-buttons-config.json": { "hover-text": true, "only-inv": true },
    "config/firmament/storage/inventory-buttons.json": {
      buttons: [{ x: 2, y: 2, anchorRight: true, anchorBottom: false, icon: "minecraft:chest", command: "storage", isGigantic: false }],
    },
    "config/firmament/storage/macros.json": { comboActions: [command("warp hub", keyboard(GLFW.f6))], wheels: [] },
  });
  assert.deepEqual(result.config.inventory_buttons, { enabled: true, only_inventory: true });
  assert.deepEqual(result.config.command_hotkeys, { enabled: true });

  const empty = convertWith(firmament, {
    "config/firmament/storage/inventory-buttons.json": { buttons: [] },
    "config/firmament/storage/macros.json": { comboActions: [], wheels: [] },
  });
  assert.deepEqual(empty.config, {});
});

test("firmament: bare uploads convert like the folder", () => {
  const result = convertWith(firmament, {
    "fairy-souls.json": { show: true },
    "item-rarity-cosmetics.json": { background: true, "background-hotbar": false },
    "commissions.json": { "highlight-completed": false },
    "carnival.json": { "bombs-solver": false, tutorials: false },
    "composter.json": { "no-more-noises": true },
  });
  assert.deepEqual(result.config, {
    carnival: { fruit_solver: false },
    commission_waypoints: { highlight_done: false },
    composter_menu: { enabled: true, mute_composter_sounds: true, overlay: false },
    fairy_souls: { enabled: true, show_found: true },
    item_rarity: { enabled: true, hotbar: false },
  });
});

test("firmament: a switch that is one part of a gsm feature turns that feature on with only that part", () => {
  const on = convertWith(firmament, {
    "config/firmament/composter.json": { "no-more-noises": true },
    "config/firmament/commissions.json": { "highlight-completed": true },
    "config/firmament/carnival.json": { "bombs-solver": true, tutorials: true },
    "config/firmament/pets.json": { "highlight-pet": true },
    "config/firmament/quick-commands.json": { join: true, dh: true },
    "config/firmament/fairy-souls.json": { show: false },
  });
  assert.deepEqual(on.config.composter_menu, { enabled: true, mute_composter_sounds: true, overlay: false });
  assert.deepEqual(on.config.commission_waypoints, {
    enabled: true, base_camp: false, dwarven: false, emissaries: false, glacite: false, highlight_done: true, highlight_progress: false,
  });
  assert.deepEqual(on.config.carnival, { enabled: true, fruit_solver: true });
  assert.deepEqual(on.config.pet_extras, { enabled: true, active_highlight: true });
  assert.deepEqual(on.config.shortcuts, { enabled: true, warp_commands: true });
  assert.deepEqual(on.config.fairy_souls, { enabled: false, show_found: false });
  assert.deepEqual(on.problems, []);
  assert.deepEqual(on.unmapped.map((u) => u.path).sort(), ["carnival.tutorials", "quick-commands.join"]);

  const off = convertWith(firmament, {
    "config/firmament/composter.json": { "no-more-noises": false },
    "config/firmament/commissions.json": { "highlight-completed": false },
    "config/firmament/carnival.json": { "bombs-solver": false },
    "config/firmament/pets.json": { "highlight-pet": false },
  });
  assert.deepEqual(off.config, {
    carnival: { fruit_solver: false },
    commission_waypoints: { highlight_done: false },
    composter_menu: { mute_composter_sounds: false },
    pet_extras: { active_highlight: false },
  });
});

test("firmament: a setting is only carried as on when the feature it belongs to is on too", () => {
  const withoutFeature = convertWith(firmament, {
    "config/firmament/lore-timers.json": { show: false, "show-creation": true },
    "config/firmament/price-data.json": { "enable-always": false },
    "config/firmament/item-rarity-cosmetics.json": { background: false, "background-hotbar": true },
    "config/firmament/storage-overlay.json": { "always-replace": false, "retain-scroll": true, "inverse-scroll": true, rows: 5 },
  });
  assert.deepEqual(withoutFeature.config.item_value_tooltip, { enabled: false });
  assert.deepEqual(withoutFeature.config.item_rarity, { enabled: false });
  assert.deepEqual(withoutFeature.config.storage_overlay, { enabled: false, columns: 5 });

  const withFeature = convertWith(firmament, {
    "config/firmament/lore-timers.json": { show: false, "show-creation": true },
    "config/firmament/price-data.json": { "enable-always": true },
    "config/firmament/item-rarity-cosmetics.json": { background: true, "background-hotbar": true },
    "config/firmament/storage-overlay.json": { "always-replace": true, "retain-scroll": true, "inverse-scroll": false },
  });
  assert.deepEqual(withFeature.config.item_value_tooltip, { enabled: true, obtained_date: true });
  assert.deepEqual(withFeature.config.item_rarity, { enabled: true, hotbar: true });
  assert.deepEqual(withFeature.config.storage_overlay, { enabled: true, invert_scroll: false, keep_scroll: true });

  const turnedOff = convertWith(firmament, {
    "config/firmament/lore-timers.json": { "show-creation": false },
    "config/firmament/item-rarity-cosmetics.json": { background: false, "background-hotbar": false },
    "config/firmament/storage-overlay.json": { "always-replace": false, "retain-scroll": false },
  });
  assert.deepEqual(turnedOff.config.item_value_tooltip, { obtained_date: false });
  assert.deepEqual(turnedOff.config.item_rarity, { enabled: false, hotbar: false });
  assert.deepEqual(turnedOff.config.storage_overlay, { enabled: false, keep_scroll: false });
});

test("firmament: an unbound key leaves the stack total and the market search off", () => {
  const unboundKeys = convertWith(firmament, {
    "config/firmament/price-data.json": { "enable-always": true, "stack-size-keybind": unbound },
    "config/firmament/item-hotkeys.json": { "global-trade-interface": unbound },
  });
  assert.deepEqual(unboundKeys.config.item_value_tooltip, { enabled: true, stack_total: false });
  assert.deepEqual(unboundKeys.config.search_overlay, { market_lookup_key: "" });

  const boundKeys = convertWith(firmament, {
    "config/firmament/price-data.json": { "enable-always": true, "stack-size-keybind": keyboard(GLFW.leftShift) },
    "config/firmament/item-hotkeys.json": { "global-trade-interface": keyboard(GLFW.k, SHIFT) },
  });
  assert.deepEqual(boundKeys.config.item_value_tooltip, { enabled: true });
  assert.equal(boundKeys.config.search_overlay, undefined);
});

test("firmament: image preview alone switches on only that part of chat tools", () => {
  const chatTools = (files: Record<string, unknown>) => convertWith(firmament, files).config.chat_tools;
  assert.deepEqual(chatTools({ "config/firmament/chat-links.json": { "image-enabled": true } }), {
    enabled: true, copy_ctrl_click: false, copy_right_click: false, image_preview: true,
  });
  assert.deepEqual(chatTools({
    "config/firmament/chat-links.json": { "image-enabled": true },
    "config/firmament/copy-chat.json": { "copy-chat": true },
  }), { enabled: true, copy_right_click: true, image_preview: true });
  assert.deepEqual(chatTools({ "config/firmament/chat-links.json": { "image-enabled": false } }), { image_preview: false });
});
