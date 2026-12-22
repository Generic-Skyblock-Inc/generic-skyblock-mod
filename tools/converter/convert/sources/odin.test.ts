import { test } from "node:test";
import assert from "node:assert/strict";
import type { ConvertOptions } from "../engine.ts";
import { convertWith } from "../testing.ts";
import { odin } from "./odin.ts";

type Settings = Record<string, unknown>;
const mod = (name: string, enabled: boolean, settings: Settings = {}) => ({ name, enabled, settings });
const convertOdin = (modules: ReturnType<typeof mod>[], options: ConvertOptions = {}) =>
  convertWith(odin, { "odin-config.json": modules }, { screen: { width: 960, height: 540 }, ...options });

const labelEra = mod("Performance HUD", false, { Direction: "Horizontal" });
const enumEra = mod("Performance HUD", false, { Direction: "HORIZONTAL" });

test("odin huds left at their default are skipped for every odin version", () => {
  const result = convertOdin([
    labelEra,
    mod("Dungeon Map", true, { "Dungeon Map": { x: 10, y: 10, scale: 2, enabled: true } }),
    mod("Blessing Display", true, { "Blessing Display": { x: 10, y: 10, scale: 1, enabled: true } }),
    mod("Quiver Display", true, { "Quiver HUD": { relX: 0.01, relY: 0.01, width: 60, height: 9, scale: 1, enabled: true } }),
    mod("Splits", true, { "Splits Display HUD": { relX: 10 / 880, relY: 10 / 500, width: 80, height: 40, scale: 1, enabled: true } }),
  ]);
  assert.equal(result.config.dungeon_map.map_hud, undefined);
  assert.equal(result.config.blessings_hud.hud, undefined);
  assert.equal(result.config.quiver_hud.hud, undefined);
  assert.equal(result.config.run_timer.hud, undefined);
  assert.deepEqual(result.problems, []);
});

test("odin dev hud positions are fractions of the free screen space", () => {
  const result = convertOdin([
    mod("Dungeon Map", true, { "Dungeon Map": { relX: 0.25, relY: 0.5, width: 100, height: 100, scale: 1.2, enabled: true } }),
    mod("Quiver Display", true, { "Quiver HUD": { relX: 1, relY: 1, width: 60, height: 10, scale: 2, enabled: true } }),
    mod("Puzzle HUD", true, { "Puzzle HUD": { relX: 0.5, relY: 0.1, scale: 1, enabled: true } }),
    mod("Blessing Display", true, { "Blessing Display": { x: 40, y: 60, width: 0, height: 0, scale: 1, enabled: true } }),
  ]);
  assert.deepEqual(result.config.dungeon_map.map_hud, { x: 210, scale: 1.2, anchor: "CENTER_LEFT" });
  assert.deepEqual(result.config.quiver_hud.hud, { scale: 2, anchor: "BOTTOM_RIGHT" });
  assert.deepEqual(result.config.puzzle_timers.puzzle_hud, { y: 54, anchor: "TOP_CENTER" });
  assert.deepEqual(result.config.blessings_hud.hud, { x: 40, y: 60 });
  assert.equal(result.screenUsed, true);
  assert.deepEqual(result.problems, []);
});

test("odin positions from before 0.3.6 are window pixels and are divided by the gui scale", () => {
  const moved = { x: 400, y: 300, scale: 2, enabled: true };
  const old = [labelEra, mod("Dungeon Map", true, { "Dungeon Map": moved })];

  const assumed = convertOdin(old);
  assert.deepEqual(assumed.config.dungeon_map.map_hud, { x: 200, y: 150 });
  assert.equal(assumed.screenUsed, true);
  assert.deepEqual(assumed.problems, []);

  const given = convertOdin(old, { guiScale: 3 });
  assert.deepEqual(given.config.dungeon_map.map_hud, { x: 133.33, y: 100, scale: 0.67 });
  assert.equal(given.screenUsed, true);

  const unmoved = convertOdin([labelEra, mod("Dungeon Map", true, { "Dungeon Map": { x: 10, y: 10, scale: 2, enabled: true } })], { guiScale: 3 });
  assert.equal(unmoved.config.dungeon_map.map_hud, undefined);
  assert.equal(unmoved.screenUsed, false);

  const migrated = convertOdin([labelEra, mod("Dungeon Map", true, { "Dungeon Map": { ...moved, scaled: true } })], { guiScale: 3 });
  assert.deepEqual(migrated.config.dungeon_map.map_hud, { x: 400, y: 300, scale: 2 });
  assert.equal(migrated.screenUsed, false);

  const current = convertOdin([enumEra, mod("Dungeon Map", true, { "Dungeon Map": moved })], { guiScale: 3 });
  assert.deepEqual(current.config.dungeon_map.map_hud, { x: 400, y: 300, scale: 2 });
  assert.equal(current.screenUsed, false);
  assert.deepEqual(current.problems, []);
});

test("odin selectors read as label or as enum constant", () => {
  const labels = convertOdin([
    mod("Leap Menu", true, { Sorting: "A-Z Class" }),
    mod("Puzzle Solvers", true, { "Beams Style": "Filled Outline", "Boulder Style": "Outline" }),
    mod("Highlight", true, { "Render Style": "Filled" }),
    mod("Etherwarp", true, { "Render Style": "Filled Outline" }),
    mod("Dungeon Map", true, { "Room Text": "Room Name" }),
    mod("Invincibility Timer", true, { Show: "When Active" }),
  ]).config;
  assert.equal(labels.spirit_leap.sort, "class");
  assert.equal(labels.dungeon_puzzles.filled_boxes, false);
  assert.equal(labels.dungeon_highlights.filled, true);
  assert.equal(labels.teleport_overlay.box_style, "Both");
  assert.equal(labels.dungeon_map.room_text, "name");
  assert.equal(labels.invincibility_hud.hide_when_idle, true);

  const constants = convertOdin([
    mod("Leap Menu", true, { Sorting: "NAME" }),
    mod("Puzzle Solvers", true, { "Beams Style": "FILLED_OUTLINE", "Boulder Style": "FILLED" }),
    mod("Etherwarp", true, { "Box Style": "OUTLINE" }),
    mod("Invincibility Timer", true, { Show: "ALWAYS" }),
    mod("Terminals Status", true, { Show: "TermsAndLevers" }),
  ]).config;
  assert.equal(constants.spirit_leap.sort, "alphabetical");
  assert.equal(constants.dungeon_puzzles.filled_boxes, true);
  assert.equal(constants.teleport_overlay.box_style, "Outline");
  assert.equal(constants.invincibility_hud.hide_when_idle, false);
  assert.deepEqual(constants.terminal_progress.waypoint_kinds, ["terminals", "levers"]);

  assert.equal(convertOdin([mod("Leap Menu", true, { Sorting: "CLASS" })]).config.spirit_leap.sort, "class");
  assert.equal(convertOdin([mod("Leap Menu", true, { Sorting: "Custom sorting" })]).config.spirit_leap.sort, "custom");
  assert.equal(convertOdin([mod("Leap Menu", true, { Sorting: "NONE" })]).config.spirit_leap.sort, "menu order");
  assert.equal(convertOdin([mod("Leap Menu", true, { Sorting: "No Sorting" })]).config.spirit_leap.sort, "menu order");
});

test("only odin's custom gui render type turns on the gsm custom terminal gui", () => {
  const customGui = (settings: Settings) => convertOdin([mod("Terminal Solver", true, settings)]).config.terminal_solvers.custom_gui;
  assert.equal(customGui({ "Render type": "ODIN" }), false);
  assert.equal(customGui({ "Render type": "Odin" }), false);
  assert.equal(customGui({ "Render type": "NORMAL" }), false);
  assert.equal(customGui({ "Render type": "CUSTOM_GUI" }), true);
  assert.equal(customGui({ "Render type": "Custom GUI" }), true);
  assert.equal(customGui({ Mode: "Custom GUI" }), true);
  assert.equal(customGui({ Mode: "Normal" }), false);
});

test("odin settings convert under their old and new names", () => {
  const old = convertOdin([
    mod("Inactive Waypoints", true, { Color: "#FFFF5566", "Hide Default": true, "Show Terminals": true, "Show Devices": false, "Show Levers": true }),
    mod("Blood Camp", true, { "Move Prediction": true, "Move Message": false, "Kill Title": true, "Watcher Bar": true, "Move HUD": { x: 10, y: 10, scale: 2, enabled: true } }),
    mod("Map Info", true, { "300 Score Title": false, "Print Score Time": true, "Paul Settings": "Force Enable" }),
    mod("Puzzle Solvers", true, { "Blaze Solver Lines": 4 }),
    mod("Etherwarp", true, { Color: "#FFAA007F", "Render Style": "Outline" }),
    mod("Waypoints", true, { "From Party Chat": false }),
    mod("Secret Clicked", true, { Color: "#FFAA0066" }),
    mod("Key Highlight", true, { "Wither Color": "#000000CC" }),
  ]).config;
  assert.equal(old.terminal_progress.inactive_waypoints, true);
  assert.equal(old.terminal_progress.waypoint_color, 0x66ffff55);
  assert.equal(old.terminal_progress.hide_hypixel_labels, true);
  assert.deepEqual(old.terminal_progress.waypoint_kinds, ["terminals", "levers"]);
  assert.equal(old.blood_camp.watcher_alert, true);
  assert.equal(old.blood_camp.watcher_timer, true);
  assert.equal(old.dungeon_score.alert_s_plus, false);
  assert.equal(old.dungeon_score.alert_time, true);
  assert.equal(old.dungeon_puzzles.blaze_count, 4);
  assert.equal(old.teleport_overlay.color, 0x7fffaa00);
  assert.equal(old.teleport_overlay.box_style, "Outline");
  assert.equal(old.waypoints.read_chat, false);
  assert.equal(old.secret_clicks.secret_box_color, 0x66ffaa00);
  assert.equal((old.dungeon_highlights.highlights as string[]).includes("Dropped Keys"), true);
  assert.equal(old.dungeon_highlights.key_color, 0xcc000000 | 0);

  const current = convertOdin([
    mod("Terminals Status", true, { "Waypoint color": "#FFFF55FF", "Hide Default": false }),
    mod("Blood Camp", true, { "Move alert": false, "Move HUD": { x: 10, y: 10, scale: 1, enabled: false } }),
    mod("Map Info", true, { "300 Score Alert": true }),
    mod("Puzzle Solvers", true, { "Blaze Solver Line": 2 }),
    mod("Etherwarp", true, { "Success Color": "#55FF55FF", "Box Style": "FILLED" }),
    mod("Temporary Waypoints", true, { "From Party Chat": true }),
    mod("Waypoints", false),
  ]).config;
  assert.equal(current.terminal_progress.inactive_waypoints, true);
  assert.equal(current.terminal_progress.waypoint_color, 0xffffff55 | 0);
  assert.equal(current.terminal_progress.hide_hypixel_labels, false);
  assert.equal(current.blood_camp.watcher_alert, false);
  assert.equal(current.blood_camp.watcher_timer, false);
  assert.equal(current.dungeon_score.alert_s_plus, true);
  assert.equal(current.dungeon_score.alert_time, true);
  assert.equal(current.dungeon_puzzles.blaze_count, 2);
  assert.equal(current.teleport_overlay.color, 0xff55ff55 | 0);
  assert.equal(current.teleport_overlay.box_style, "Filled");
  assert.equal(current.waypoints.enabled, true);
  assert.equal(current.waypoints.read_chat, true);
});

test("odin etherwarp sound, mimic, map and terminal extras convert", () => {
  const c = convertOdin([
    mod("Etherwarp", true, {
      "Show Guess": false, "Show when failed": false, "Custom Sounds": true, "Etherwarp Sound": "entity.blaze.hurt",
      "Etherwarp Sound Pitch": 0.3, "Etherwarp Sound Volume": 0.8,
    }),
    mod("Mimic", true, { "Mark Trapped Chests": false, "Toggle Mimic Message": true, "Mimic Message": "Mimic Killed!" }),
    mod("Dungeon Map", true, { "Text Scaling": 0.45000000670552254, "Player Names Scaling": 1.5, "Own Player Head": false }),
    mod("Terminal Titles", true, { "Replace Terminal": true, "Replace Lever": false, "Replace Device": true, "Custom Title": "&a{name}" }),
    mod("Terminal Solver", true, { "Show Numbers": false }),
  ]).config;
  assert.equal(c.teleport_overlay.transmission, "none");
  assert.equal(c.teleport_overlay.hide_invalid, true);
  assert.equal(c.teleport_overlay.custom_sound, true);
  assert.equal(c.teleport_overlay.sound_id, "minecraft:entity.blaze.hurt");
  assert.equal(c.teleport_overlay.sound_pitch, 0.5);
  assert.equal(c.teleport_overlay.sound_volume, 0.8);
  assert.equal(c.mimic_detector.trapped_chests, false);
  assert.equal(c.mimic_detector.party_chat, true);
  assert.equal(c.mimic_detector.mimic_text, "Mimic Killed!");
  assert.equal(c.dungeon_map.room_text_scale, 1);
  assert.equal(c.dungeon_map.name_scale, 2);
  assert.equal(c.dungeon_map.player_heads, undefined);
  assert.deepEqual(c.terminal_progress.replaced_kinds, ["terminal", "device"]);
  assert.equal(c.terminal_progress.title_format, "&a{name}");
  assert.equal(c.terminal_solvers.order_numbers, false);
});

test("odin keybinds land on gsm keybind settings", () => {
  const c = convertOdin([
    mod("Wardrobe Keybinds", true, { "Wardrobe 1": "key.keyboard.q", "Wardrobe 9": "key.mouse.4", "Next Page": "key.keyboard.right" }),
    mod("Loadout Keybinds", false, { "Loadout 1": "key.keyboard.z", "Loadout 12": "key.keyboard.equal", "Next Page": "key.keyboard.x" }),
    mod("Leap Menu", true, {
      Mode: "CLASS", "Top Left": "key.keyboard.1", Archer: "key.keyboard.a", Berserker: "key.keyboard.b",
      Healer: "key.keyboard.h", Mage: "key.keyboard.m", Tank: "key.keyboard.unknown",
    }),
    mod("Slot Binds", true, { "Bind set key": "key.keyboard.left.alt", "Line Color": "#FFAA00FF" }),
  ]).config;
  assert.equal(c.wardrobe_keybinds.equip_1, "key.keyboard.q");
  assert.equal(c.wardrobe_keybinds.equip_9, "key.mouse.4");
  assert.equal(c.wardrobe_keybinds.equip_12, "key.keyboard.equal");
  assert.equal(c.wardrobe_keybinds.next_page, "key.keyboard.right");
  assert.equal(c.spirit_leap.slot_1, "");
  assert.equal(c.spirit_leap.class_archer, "key.keyboard.a");
  assert.equal(c.spirit_leap.class_berserk, "key.keyboard.b");
  assert.equal(c.spirit_leap.class_healer, "key.keyboard.h");
  assert.equal(c.spirit_leap.class_mage, "key.keyboard.m");
  assert.equal(c.spirit_leap.class_tank, "");
  assert.equal(c.slot_binding.bind_key, "key.keyboard.left.alt");
  assert.equal(c.slot_binding.bound_color, 0xffffaa00 | 0);

  const corners = convertOdin([mod("Leap Menu", true, { Mode: "Corners", "Top Left": "key.keyboard.q", Archer: "key.keyboard.a" })]).config;
  assert.equal(corners.spirit_leap.slot_1, "key.keyboard.q");
  assert.equal(corners.spirit_leap.class_archer, undefined);

  const loadoutsOnly = convertOdin([
    mod("Wardrobe Keybinds", false, { "Wardrobe 1": "key.keyboard.q", "Next Page": "key.keyboard.right" }),
    mod("Loadout Keybinds", true, { "Loadout 1": "key.keyboard.z", "Next Page": "key.keyboard.x" }),
  ]).config;
  assert.equal(loadoutsOnly.wardrobe_keybinds.enabled, true);
  assert.equal(loadoutsOnly.wardrobe_keybinds.equip_1, "key.keyboard.z");
  assert.equal(loadoutsOnly.wardrobe_keybinds.next_page, "key.keyboard.x");
});

test("odin command keybinds become gsm hotkeys while the module is on", () => {
  const keys = { Pets: "key.keyboard.p", "Armor Wardrobe": "key.keyboard.unknown", "Dungeon Hub": "key.mouse.5" };
  const on = convertOdin([mod("Command Keybinds", true, keys)]);
  assert.deepEqual(on.setups, { hotkeys: { hotkeys: [
    { key: "key.keyboard.p", command: "pets", islands: [] },
    { key: "key.mouse.5", command: "warp dungeon_hub", islands: [] },
  ] } });
  assert.deepEqual(convertOdin([mod("Command Keybinds", false, keys)]).setups, {});
});

test("odin settings of a module that is off do not switch on gsm behaviour", () => {
  const c = convertOdin([
    mod("Terminal Solver", true),
    mod("Terminal Sounds", false, { "Click Sounds": true, "Complete Sounds": true }),
    mod("Splits", true, { Location: "DUNGEONS_ONLY" }),
    mod("Fresh Tools", false, { "Notify Fresh": true }),
    mod("Supply Helper", false, { "Send Supply Time": true }),
    mod("Melody Message", false, { "Melody Progress": true }),
    mod("Better Party Finder", false, { "Stats display": true }),
    mod("Kuudra Info", true, { "Highlight Kuudra": false }),
    mod("Player Display", true),
  ]).config;
  assert.equal(c.terminal_solvers.click_sound, false);
  assert.equal(c.terminal_solvers.complete_sound, false);
  assert.deepEqual(c.run_timer, { enabled: true, lines: ["Splits"] });
  assert.deepEqual(c.run_summary, { enabled: true, parts: ["Run Time"] });
  assert.equal(c.kuudra_splits.enabled, false);
  assert.equal(c.kuudra_splits.announce_fresh, false);
  assert.equal(c.kuudra_splits.supply_times, false);
  assert.equal(c.kuudra_splits.announce_supply_time, undefined);
  assert.equal(c.terminal_times.melody_progress, false);
  assert.equal(c.terminal_times.melody_announce, false);
  assert.equal(c.party_finder.join_stats, false);
  assert.equal(c.kuudra_hitbox.enabled, false);
  assert.deepEqual(c.status_bars, { enabled: true, bars: ["Stats Text"], hide: ["Action Bar Stats"] });
});

const shownHud = { relX: 0.01, relY: 0.01, width: 40, height: 9, scale: 1, enabled: true };
const hiddenHud = { ...shownHud, enabled: false };
const converted = (modules: ReturnType<typeof mod>[]) => {
  const result = convertOdin(modules);
  assert.deepEqual(result.problems, []);
  return result.config;
};

test("odin terminal sounds move over only together with the terminal solver", () => {
  const sounds = mod("Terminal Sounds", true, { "Click Sounds": true, "Complete Sounds": false });
  const both = converted([mod("Terminal Solver", true, { "Stop Melody Solver": true }), sounds]);
  assert.equal(both.terminal_solvers.enabled, true);
  assert.equal(both.terminal_solvers.click_sound, true);
  assert.equal(both.terminal_solvers.complete_sound, false);
  assert.deepEqual(both.terminal_solvers.solved_terminals, ["Correct Panes", "Change Colors", "Click in Order", "Starts With", "Select All"]);

  const soundsOnly = converted([mod("Terminal Solver", false, { "Stop Melody Solver": false }), sounds]);
  assert.equal(soundsOnly.terminal_solvers.enabled, false);
  assert.equal(soundsOnly.terminal_solvers.click_sound, false);
  assert.equal(soundsOnly.terminal_solvers.solved_terminals, undefined);
});

test("odin modules that only feed a gsm sub setting switch its feature on too", () => {
  const c = converted([
    mod("Terminals Status", true),
    mod("Terminal Times", false, { "Terminal Times": true, "Terminal Splits": true }),
    mod("Melody Message", true, { "Melody Progress": true, "Melody Send Coords": false }),
    mod("Puzzle Solvers", true, { "Puzzle Timers": false, "Draft prompt": true }),
    mod("Spring Boots", true, { "Spring Boots": shownHud }),
    mod("Dungeon Queue", true, { "Warp Cooldown": shownHud, "Announce Kick": false, "Auto Requeue": false }),
    mod("Map Info", true, { "Room Secrets": shownHud }),
    mod("Room Clear", false),
    mod("Secrets Counter", true),
    mod("Better Party Finder", true, { "Stats display": true }),
    mod("Camera", true),
    mod("No Cursor Reset", true, { "Unhook Timeout": 150 }),
    mod("Command Keybinds", true),
  ]);
  assert.deepEqual(c.terminal_progress, { enabled: true, inactive_waypoints: true });
  assert.deepEqual(c.terminal_times, {
    enabled: true, solve_times: false, section_splits: false, terminal_timestamps: false, melody_progress: true, melody_announce: false,
  });
  assert.deepEqual(c.puzzle_timers, { enabled: true, puzzle_times: false, draft_prompt: true });
  assert.deepEqual(c.dungeon_timer_huds, { enabled: true, requeue_cooldown: true, spring_boots: true });
  assert.equal(c.auto_requeue.enabled, false);
  assert.deepEqual(c.room_info, { enabled: true, room_cleared_alert: false, room_info: true });
  assert.deepEqual(c.run_summary, { enabled: true, player_secrets: true, parts: ["Secrets per Player"] });
  assert.deepEqual(c.party_finder, { enabled: true, join_stats: true });
  assert.deepEqual(c.client_tweaks, { enabled: true, camera: true, skip_front_camera: true });
  assert.deepEqual(c.input_tweaks, { enabled: true, save_cursor: true, cursor_window: 150 });
  assert.equal(c.command_hotkeys.enabled, true);
});

test("odin melody start message is only announced for versions that had it", () => {
  const old = converted([mod("Melody Message", true, { "Send Melody Message": true, "Melody Message": "melody!", "Melody Progress": false })]);
  assert.deepEqual(old.terminal_times, { enabled: true, melody_progress: false, melody_message: "melody!", melody_announce: true });

  const muted = converted([mod("Melody Message", true, { "Send Melody Message": false, "Melody Progress": false })]);
  assert.deepEqual(muted.terminal_times, { melody_progress: false, melody_announce: false });

  const hudOnly = converted([mod("Melody Message", true, { "Melody Progress": false, "Progress GUI": shownHud })]);
  assert.equal(hudOnly.terminal_times.enabled, undefined);
  assert.equal(hudOnly.terminal_times.melody_announce, false);
});

test("odin tick timers follow the huds odin shows", () => {
  const timers = (huds: Settings) => converted([mod("Tick Timers", true, huds)]).floor_boss_solvers;
  assert.deepEqual(timers({
    "Goldor Hud": shownHud, "Storm Tick Hud": hiddenHud, "Storm PY Hud": hiddenHud, "Storm Pad Hud": hiddenHud, "Storm Lightning Hud": shownHud,
  }), { enabled: true, goldor_timers: true, storm_timers: false, storm_pad_timer: true, necron_timer: true });
  assert.deepEqual(timers({
    "Goldor Hud": hiddenHud, "Storm Tick Hud": hiddenHud, "Storm PY Hud": shownHud, "Storm Pad Hud": hiddenHud, "Storm Lightning Hud": hiddenHud,
  }), { enabled: true, goldor_timers: false, storm_timers: true, storm_pad_timer: false, necron_timer: true });

  const hidden = converted([
    mod("Spring Boots", true, { "Spring Boots": hiddenHud }),
    mod("Dungeon Queue", true, { "Warp Cooldown": hiddenHud }),
  ]);
  assert.deepEqual(hidden.dungeon_timer_huds, { requeue_cooldown: false, spring_boots: false });

  const announcesKicks = converted([mod("Dungeon Queue", true, { "Warp Cooldown": shownHud, "Announce Kick": true })]);
  assert.deepEqual(announcesKicks.dungeon_timer_huds, { enabled: true, requeue_cooldown: true });
});

test("odin huds bring their own on and off", () => {
  const huds = (hud: Settings) => converted([
    mod("Map Info", true, { "Full Hud": hud }),
    mod("Invincibility Timer", true, { "Invincibility Timer": hud }),
    mod("Wither Dragons", true, { "Dragon Timer HUD": hud }),
    mod("Terminals Status", true, { "Term Info": hud }),
    mod("Melody Message", true, { "Melody Progress": true, "Progress GUI": hud }),
    mod("Splits", true, { "Splits Display HUD": hud }),
    mod("Puzzle Solvers", true, { "Quiz Timer Hud": hud, "Puzzle Timers": true }),
    mod("Puzzle HUD", hud.enabled === true),
  ]);
  for (const [hud, shown] of [[shownHud, true], [hiddenHud, false]] as const) {
    const c = huds(hud);
    assert.equal(c.dungeon_score.show_hud, shown);
    assert.equal(c.invincibility_hud.show_hud, shown);
    assert.equal(c.m7_dragons.show_hud, shown);
    assert.equal(c.terminal_progress.show_hud, shown);
    assert.equal(c.terminal_times.show_melody_hud, shown);
    assert.equal(c.kuudra_splits.show_hud, shown);
    assert.equal(c.dungeon_puzzles.quiz_timer, shown);
    assert.equal(c.puzzle_timers.show_hud, shown);
    assert.equal(c.puzzle_timers.enabled, true);
  }
});

test("gsm extras that odin never had stay off", () => {
  const c = converted([
    mod("Map Info", true, { "300 Score Alert": true }),
    mod("Performance HUD", true, { "Show FPS": true, "Show TPS": false, "Show Ping": true }),
    mod("Leap Menu", true),
  ]);
  assert.deepEqual(c.dungeon_score, { enabled: true, alert_s: false, alert_s_plus: true, alert_time: true });
  assert.deepEqual(c.system_info_hud, { enabled: true, show_coords: false, show_facing: false, show_fps: true, show_ping: true, show_tps: false });
  assert.deepEqual(c.spirit_leap, { enabled: true, map_leap: false });
});

test("a changed odin puzzle color wins over default colors and solvers that are off", () => {
  const puzzles = converted([mod("Puzzle Solvers", true, {
    "Water Board Solver": true, "Tracer Color First": "#0000FFFF", "Tracer Color Second": "#FFAA00FF",
    "Ice Fill Solver": false, "Ice Fill Color": "#FF0000FF",
    "Boulder Solver": true, "Boulder Color": "#55FF55FF",
  })]).dungeon_puzzles;
  assert.equal(puzzles.do_now_color, 0x0000ff);
  assert.equal(puzzles.do_next_color, undefined);
});

test("odin kuudra helpers hand over only the parts gsm has", () => {
  const partial = converted([
    mod("Pre-Spot Alert", true, { "Show Crate Priority": false }),
    mod("Build Helper", true, { "Unfinished Waypoints": true, "Stun Percent": 93 }),
    mod("Supply Helper", false, { "Supplies Waypoints": true, "Supply Drop Waypoints": true, "Send Supply Time": true }),
  ]);
  assert.deepEqual(partial.kuudra_pearls, { enabled: false, crate_priority: false });
  assert.deepEqual(partial.kuudra_waypoints, { enabled: true, supply_waypoints: false, build_piles: true });
  assert.deepEqual(partial.kuudra_splits, { supply_times: false });

  const supplies = converted([
    mod("Pre-Spot Alert", true, { "Show Crate Priority": true }),
    mod("Build Helper", true, { "Unfinished Waypoints": false }),
    mod("Supply Helper", true, { "Supplies Waypoints": false, "Supply Drop Waypoints": true, "Send Supply Time": true }),
  ]);
  assert.deepEqual(supplies.kuudra_pearls, { enabled: true, crate_priority: true });
  assert.deepEqual(supplies.kuudra_waypoints, { enabled: true, supply_waypoints: true, build_piles: false });
  assert.deepEqual(supplies.kuudra_splits, { enabled: true, supply_times: true });
});

test("odin party commands move over one command at a time", () => {
  const commands = { "Coords (coords)": true, Ping: false, FPS: true, DT: true, Warp: true };
  const on = converted([mod("Chat Commands", true, { "Party Commands": true, ...commands })]);
  assert.deepEqual(on.party_commands, { enabled: true, coordinates: true, ping: false, fps: true, downtime: true });

  const noPartyChat = converted([mod("Chat Commands", true, { "Party Commands": false, ...commands })]);
  assert.deepEqual(noPartyChat.party_commands, { coordinates: false, ping: false, fps: false, downtime: false });

  const moduleOff = converted([mod("Chat Commands", false, { "Party Commands": true, ...commands })]);
  assert.equal(moduleOff.party_commands.enabled, undefined);
  assert.equal(moduleOff.party_commands.coordinates, false);
});

test("odin chat waypoints keep their channels and saved waypoints stay with odin", () => {
  const chat = converted([mod("Temporary Waypoints", true, { "From Party Chat": false, "From All Chat": true })]);
  assert.deepEqual(chat.waypoints, { enabled: true, read_chat: true, chat_channels: ["All Chat"] });

  const silent = converted([mod("Temporary Waypoints", true, { "From Party Chat": false, "From All Chat": false })]);
  assert.deepEqual(silent.waypoints, { enabled: true, read_chat: false, chat_channels: [] });

  const saved = converted([mod("Waypoints", true, { "Text Scale": 1, "Show Through Walls": false, Waypoints: [] })]);
  assert.equal(saved.waypoints, undefined);
});

test("odin map and secret click extras convert", () => {
  const c = converted([
    mod("Dungeon Map", true, { "Player Head Scale": 1.5, "Background Color": "#00000080" }),
    mod("Secret Clicked", true, { "Chime Sound": "entity.experience_orb.pickup", "Chime Sound Pitch": 0.8, "Close Chest On Input": true }),
  ]);
  assert.equal(c.dungeon_map.marker_scale, 1.5);
  assert.equal(c.dungeon_map.background_color, 0x80000000 | 0);
  assert.equal(c.secret_clicks.secret_pitch, 0.8);
  assert.equal(c.secret_clicks.any_key_closes_chest, true);

  const otherSound = converted([mod("Secret Clicked", true, { "Chime Sound": "entity.blaze.hurt", "Chime Sound Pitch": 0.8 })]);
  assert.equal(otherSound.secret_clicks.secret_pitch, undefined);
});

test("odin kuudra tracker switches on the gsm kuudra tracker", () => {
  assert.equal(converted([mod("Kuudra Tracker", true, { Lines: 10 })]).kuudra_tracker.enabled, true);
  assert.equal(converted([mod("Kuudra Tracker", false, { Lines: 10 })]).kuudra_tracker.enabled, false);
});
