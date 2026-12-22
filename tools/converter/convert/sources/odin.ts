import {
  argb, as, finite, hud as hudValue, isObject, pick, sectionRules, SKIP, STATUS_BAR_SECTIONS,
  type Context, type Convert, type Rule, type Source, type SourceValues,
} from "../engine.ts";
import type { PortableData, PortableHotkey } from "../setups.ts";

// Odin keeps config/odin/odin-config.json: [{ name, enabled, settings: { "Setting Name": value } }].
// Paths here are "Module Name" for the module switch and "Module Name/Setting Name" for a setting.
// A module switch may feed several gsm features (gsm merges some Odin modules into one feature),
// and every gsm feature switch is on when any module feeding it is on.

type Names = string | string[];
type Entry = [setting: Names, to: string, convert?: Convert];

function module(names: Names, features: string | string[], settings: Entry[] = []): Rule[] {
  const rules: Rule[] = [];
  for (const name of [names].flat()) {
    for (const f of [features].flat()) rules.push({ from: name, to: f });
    for (const [setting, to, convert] of settings) {
      // a setting that switches a whole gsm feature only counts while its Odin module is on
      const when = to.includes(".") ? undefined : [name];
      for (const alias of [setting].flat()) rules.push({ from: `${name}/${alias}`, to, as: convert, when });
    }
  }
  return rules;
}

const odinColor: Convert = (v) => {
  if (typeof v !== "string") return SKIP;
  const m = v.match(/^#?([0-9a-f]{2})([0-9a-f]{2})([0-9a-f]{2})([0-9a-f]{2})?$/i);
  if (!m) return SKIP;
  return argb(m[4] ? parseInt(m[4], 16) : 255, parseInt(m[1], 16), parseInt(m[2], 16), parseInt(m[3], 16));
};

const solverColor = (solver: string, odinDefault: number): Convert => (v, src, context) => {
  const picked = odinColor(v, src, context);
  const solverOff = src.get(`puzzle solvers/${solver.toLowerCase()}`) === false;
  return solverOff || (typeof picked === "number" && (picked & 0xffffff) === odinDefault) ? SKIP : picked;
};

const MIMIC_PARTY_MESSAGES = ["mimic/send mimic message", "mimic/toggle mimic message", "mimic/send prince message"];
const announcesKills: Convert = (v, src) =>
  typeof v === "boolean" ? MIMIC_PARTY_MESSAGES.some((path) => src.get(path) === true) : SKIP;

const MELODY_START_SWITCH = "melody message/send melody message";
const MELODY_START_SETTINGS = [MELODY_START_SWITCH, "melody message/melody message"];
const announcesMelodyStart: Convert = (v, src) =>
  typeof v === "boolean"
    ? v && src.get(MELODY_START_SWITCH) !== false && MELODY_START_SETTINGS.some((path) => src.has(path))
    : SKIP;

const plain = (name: string) => name.toLowerCase().replace(/[^a-z0-9]+/g, "");

function choice(table: Record<string, unknown>): Convert {
  const byName = new Map(Object.entries(table).map(([name, value]) => [plain(name), value]));
  return (v) => (typeof v === "string" && byName.has(plain(v)) ? byName.get(plain(v)) : SKIP);
}

const filledStyle = choice({ Filled: true, "Filled Outline": true, Outline: false });

const whileOn = (...switches: string[]): Convert => (v, src) =>
  typeof v === "boolean" ? v && switches.every((path) => src.get(path.toLowerCase()) === true) : SKIP;

const whileAnyOn = (module: string, ...settings: string[]): Convert => (v, src) => {
  const owner = module.toLowerCase();
  return typeof v === "boolean"
    ? src.get(owner) === true && settings.some((setting) => src.get(`${owner}/${setting.toLowerCase()}`) === true)
    : SKIP;
};

const hudEnabled = (src: SourceValues, hud: string) => {
  const saved = src.get(hud.toLowerCase());
  return !(isObject(saved) && saved.enabled === false);
};

const whileShown = (...huds: string[]): Convert => (v, src) =>
  typeof v === "boolean" ? v && huds.some((hud) => hudEnabled(src, hud)) : SKIP;

const SOLVED_WITHOUT_MELODY = ["Correct Panes", "Change Colors", "Click in Order", "Starts With", "Select All"];
const ORB_PICKUP_SOUNDS: unknown[] = ["entity.experience_orb.pickup", "minecraft:entity.experience_orb.pickup"];
const partyCommandOn = whileOn("Chat Commands", "Chat Commands/Party Commands");
const melodyProgressOn = whileOn("Melody Message/Melody Progress");

const LABEL_ERA_SELECTORS = [
  "performance hud/direction", "wither dragons/timer style", "leap menu/sorting", "terminal solver/render type", "terminal solver/mode",
];

function savedByLabelEra(src: SourceValues): boolean {
  return LABEL_ERA_SELECTORS.some((path) => {
    const value = src.get(path);
    return typeof value === "string" && value !== value.toUpperCase();
  });
}

const UNMOVED_PIXELS = 10;
const UNMOVED_FRACTION = 0.01;
const UNMOVED_SCALES = [1, 2];

const near = (a: number, b: number) => Math.abs(a - b) < 1e-4;
const unmoved = (x: number, y: number, scale: number) =>
  Math.round(x) === UNMOVED_PIXELS && Math.round(y) === UNMOVED_PIXELS && UNMOVED_SCALES.includes(scale);

const odinHud: Convert = (v, src, context) => {
  if (!isObject(v)) return SKIP;
  const scale = finite(v.scale) && v.scale > 0 ? v.scale : 1;
  if (finite(v.relX) && finite(v.relY)) {
    if (near(v.relX, UNMOVED_FRACTION) && near(v.relY, UNMOVED_FRACTION) && scale === 1) return SKIP;
    const { screen } = context;
    const width = finite(v.width) && v.width > 0 ? v.width * scale : 0;
    const height = finite(v.height) && v.height > 0 ? v.height * scale : 0;
    const left = v.relX * Math.max(0, screen.width - width);
    const top = v.relY * Math.max(0, screen.height - height);
    if (unmoved(left, top, scale)) return SKIP;
    return hudValue.fromBox({ left, top, width, height }, scale, screen);
  }
  if (!finite(v.x) || !finite(v.y)) return SKIP;
  if (unmoved(v.x, v.y, scale)) return SKIP;
  if (v.scaled !== true && savedByLabelEra(src)) {
    const { guiScale } = context;
    return hudValue.at(v.x / guiScale, v.y / guiScale, scale / guiScale);
  }
  return hudValue.at(v.x, v.y, scale);
};

const odinHudEnabled: Convert = (v) => (isObject(v) && typeof v.enabled === "boolean" ? v.enabled : SKIP);

const color = odinColor;
const key = as.key;

const timesDefault = (odinDefault: number): Convert => (v) =>
  typeof v === "number" ? Math.round((v / odinDefault) * 100) / 100 : SKIP;

const soundId: Convert = (v) => (typeof v !== "string" || v.trim() === "" ? SKIP : v.includes(":") ? v.trim() : `minecraft:${v.trim()}`);

const loadoutKeysOnly = (src: SourceValues) => src.get("loadout keybinds") === true && src.get("wardrobe keybinds") !== true;

const wardrobeKey = (loadoutSetting: string): Convert => (v, src, context) =>
  key(loadoutKeysOnly(src) ? src.get(`loadout keybinds/${loadoutSetting.toLowerCase()}`) ?? v : v, src, context);

const leapKeyMode = (src: SourceValues) => plain(String(src.get("leap menu/mode") ?? ""));
const leapCornerKey: Convert = (v, src, context) => (leapKeyMode(src) === "class" ? "" : key(v, src, context));
const leapClassKey: Convert = (v, src, context) => (leapKeyMode(src) === "corners" ? SKIP : key(v, src, context));

const splitsShown = (hidden: string): Convert => (v, src) => {
  if (typeof v !== "boolean") return SKIP;
  const location = src.get("splits/location") ?? src.get("splits/split location");
  return v && plain(String(location ?? "")) !== plain(hidden);
};

const dungeonSplitsShown = splitsShown("Kuudra Only");
const whenSplitsSent = (value: unknown): Convert => (_, src, context) =>
  src.get("splits/send splits") !== false && dungeonSplitsShown(src.get("splits"), src, context) === true ? value : SKIP;

const rules: Rule[] = [
  // ---- dungeon puzzles ----
  ...module("Puzzle Solvers", "dungeon_puzzles", [
    ["Water Board Solver", "dungeon_puzzles.solvers[Water Board]"],
    ["Optimized Solutions", "dungeon_puzzles.water_optimized"],
    [["Water Tracer", "Show Tracer"], "dungeon_puzzles.lines[Next Lever]"],
    ["Tracer Color First", "dungeon_puzzles.do_now_color", solverColor("Water Board Solver", 0x55ff55)],
    ["Tracer Color Second", "dungeon_puzzles.do_next_color", solverColor("Water Board Solver", 0xffaa00)],
    ["TP Maze Solver", "dungeon_puzzles.solvers[Teleport Maze]"],
    ["Color for one", "dungeon_puzzles.do_now_color", solverColor("TP Maze Solver", 0x55ff55)],
    ["Color for multiple", "dungeon_puzzles.do_next_color", solverColor("TP Maze Solver", 0xffaa00)],
    ["Color for visited", "dungeon_puzzles.tp_maze_visited_color", color],
    ["Maze Tracer", "dungeon_puzzles.lines[Best Pad]"],
    ["Tracer Color", "dungeon_puzzles.do_now_color", solverColor("TP Maze Solver", 0x55ffff)],
    ["Ice Fill Solver", "dungeon_puzzles.solvers[Ice Fill]"],
    ["Ice Fill Color", "dungeon_puzzles.do_now_color", solverColor("Ice Fill Solver", 0xff55ff)],
    ["Use Optimized Patterns", "dungeon_puzzles.ice_fill_optimized"],
    ["Blaze Solver", "dungeon_puzzles.solvers[Blaze]"],
    ["Blaze Solver Next Line", "dungeon_puzzles.lines[Second Blaze]"],
    [["Blaze Solver Line", "Blaze Solver Lines"], "dungeon_puzzles.blaze_count", as.num],
    ["First Color", "dungeon_puzzles.do_now_color", solverColor("Blaze Solver", 0x55ff55)],
    ["Second Color", "dungeon_puzzles.do_next_color", solverColor("Blaze Solver", 0xffaa00)],
    ["Other Color", "dungeon_puzzles.other_color", color],
    ["Send Complete", "dungeon_puzzles.blaze_done_party"],
    ["Creeper Beams Solver", "dungeon_puzzles.solvers[Creeper Beams]"],
    ["Beams Style", "dungeon_puzzles.filled_boxes", filledStyle],
    ["Beams Tracer", "dungeon_puzzles.lines[Next Lantern]"],
    ["Weirdos Solver", "dungeon_puzzles.solvers[Three Weirdos]"],
    ["Weirdos Correct Color", "dungeon_puzzles.do_now_color", solverColor("Weirdos Solver", 0x55ff55)],
    ["Quiz Solver", "dungeon_puzzles.solvers[Quiz]"],
    ["Quiz Color", "dungeon_puzzles.do_now_color", solverColor("Quiz Solver", 0x55ff55)],
    ["Boulder Solver", "dungeon_puzzles.solvers[Boulder]"],
    ["Show All Boulder Clicks", "dungeon_puzzles.boulder_all"],
    ["Boulder Style", "dungeon_puzzles.filled_boxes", filledStyle],
    ["Boulder Color", "dungeon_puzzles.do_now_color", solverColor("Boulder Solver", 0x55ff55)],
  ]),
  // Odin keeps its puzzle timers and the architect draft prompt inside Puzzle Solvers
  { from: "Puzzle Solvers/Puzzle Timers", to: "puzzle_timers", when: ["Puzzle Solvers"] },
  { from: "Puzzle Solvers/Puzzle Timers", to: "puzzle_timers.puzzle_times" },
  { from: "Puzzle Solvers/Draft prompt", to: "puzzle_timers", when: ["Puzzle Solvers"] },
  { from: "Puzzle Solvers/Draft prompt", to: "puzzle_timers.draft_prompt" },
  ...module("Puzzle HUD", ["puzzle_timers", "puzzle_timers.show_hud"], [["Show Player Names", "puzzle_timers.show_players"]]),

  // ---- f7 devices and terminals ----
  ...module("Simon Says", ["device_solvers", "device_solvers.solvers[Simon Says]"], [
    ["First Color", "device_solvers.next_color", color],
    ["Second Color", "device_solvers.second_color", color],
    ["Third Color", "device_solvers.later_color", color],
    ["Announce Progress", "device_solvers.simon_announce"],
    ["Block Wrong Clicks", "device_solvers.simon_block_wrong"],
  ]),
  ...module("Arrow Align", ["device_solvers", "device_solvers.solvers[Arrow Align]"]),
  ...module("Arrows Device", ["device_solvers", "device_solvers.solvers[Arrows Device]"], [
    ["Marked Position", "device_solvers.arrows_marked_color", color],
    ["Target Position", "device_solvers.arrows_target_color", color],
    ["Device complete alert", "device_solvers.arrows_complete_alert"],
    ["Show Aim Positions", "device_solvers.arrows_aims"],
    ["First Aim Position", "device_solvers.next_color", color],
    ["Second Aim Position", "device_solvers.second_color", color],
    ["Third Aim Position", "device_solvers.later_color", color],
  ]),
  ...module("Terminal Solver", "terminal_solvers", [
    [["Render type", "Mode"], "terminal_solvers.custom_gui", choice({ Odin: false, Normal: false, "Custom GUI": true })],
    [["Term Size", "Custom Term Size"], "terminal_solvers.custom_gui_size", as.num],
    ["Client Prediction", "terminal_solvers.ping_queue"],
    ["Show Numbers", "terminal_solvers.order_numbers"],
    ["Panes", "terminal_solvers.solution_color", color],
    ["Stop Melody Solver", "terminal_solvers.solved_terminals", as.ifTrue(SOLVED_WITHOUT_MELODY)],
  ]),
  ...([["Click Sounds", "click_sound"], ["Complete Sounds", "complete_sound"]] as const).flatMap(([setting, target]): Rule[] => [
    { from: "Terminal Sounds", to: `terminal_solvers.${target}`, as: whileOn("Terminal Solver", `Terminal Sounds/${setting}`) },
    { from: `Terminal Sounds/${setting}`, to: `terminal_solvers.${target}`, as: whileOn("Terminal Sounds", "Terminal Solver") },
  ]),
  ...module("Terminal Times", ["terminal_times"], [
    ["Terminal Times", "terminal_times.solve_times", whileOn("Terminal Times")],
    ["Terminal Splits", "terminal_times.section_splits", whileOn("Terminal Times")],
    ["Terminal Splits", "terminal_times.terminal_timestamps", whileOn("Terminal Times")],
  ]),
  ...module("Terminal Titles", ["terminal_progress", "terminal_progress.custom_titles"], [
    ["Self Only", "terminal_progress.own_titles_only"],
    ["Custom Title", "terminal_progress.title_format", as.text],
  ]),
  { from: "Terminal Titles/Replace Terminal", to: "terminal_progress.replaced_kinds", as: pick([
    ["terminal titles/replace terminal", "terminal"],
    ["terminal titles/replace lever", "lever"],
    ["terminal titles/replace device", "device"],
  ]) },
  ...module(["Terminals Status", "Inactive Waypoints"], ["terminal_progress", "terminal_progress.inactive_waypoints"], [
    [["Waypoint color", "Color"], "terminal_progress.waypoint_color", color],
    ["Hide Default", "terminal_progress.hide_hypixel_labels"],
    ["Show", "terminal_progress.waypoint_kinds", choice({
      All: ["terminals", "device", "levers"],
      "Terms & Levers": ["terminals", "levers"],
      TermsAndLevers: ["terminals", "levers"],
      Terminals: ["terminals"],
      Devices: ["device"],
      Levers: ["levers"],
    })],
  ]),
  { from: "Inactive Waypoints/Show Terminals", to: "terminal_progress.waypoint_kinds", as: pick([
    ["inactive waypoints/show terminals", "terminals"],
    ["inactive waypoints/show devices", "device"],
    ["inactive waypoints/show levers", "levers"],
  ]) },
  ...module("Melody Message", [], [
    ["Melody Progress", "terminal_times.melody_progress", whileOn("Melody Message")],
    ["Melody Message", "terminal_times.melody_message", as.text],
  ]),
  { from: "Melody Message", to: "terminal_times.melody_announce", as: announcesMelodyStart },
  { from: "Melody Message", to: "terminal_times.melody_progress", as: melodyProgressOn },
  { from: "Melody Message", to: "terminal_times", as: as.whenOn(announcesMelodyStart, true) },
  { from: "Melody Message", to: "terminal_times", as: as.whenOn(melodyProgressOn, true) },

  // ---- bosses ----
  ...module("Wither Dragons", "m7_dragons", [
    ["Dragon Timer", "m7_dragons.spawn_timer_3d"],
    ["Dragon Boxes", "m7_dragons.statue_waypoints"],
    [["Target Tracer", "Dragon Tracer"], "m7_dragons.priority_tracer"],
    ["Dragon Title", "m7_dragons.spawn_alert"],
    ["Send Dragon Time Alive", "m7_dragons.kill_times"],
    ["Send Ice Sprayed", "m7_dragons.ice_spray_alerts"],
    ["Dragon Health", "m7_dragons.dragon_health"],
    ["Purple Solo Debuff", "m7_dragons.solo_debuff", choice({ Tank: "Tank", Healer: "Healer" })],
  ]),
  ...module("King Relic", "king_relics", [
    ["Relic Time", "king_relics.relic_spawn_timer"],
    ["Relic Beacon", "king_relics.cauldron_waypoints"],
  ]),
  ...module("Livid Solver", ["floor_boss_solvers", "floor_boss_solvers.livid_highlight"], [
    ["Highlight Color", "floor_boss_solvers.livid_color", color],
  ]),
  ...module("Spirit Bear", ["floor_boss_solvers", "floor_boss_solvers.spirit_bear_timer"]),
  ...module("Terracotta Timer", ["floor_boss_solvers", "floor_boss_solvers.terracotta_timers"]),
  ...module("Tick Timers", ["floor_boss_solvers"], [
    ["Display in Ticks", "floor_boss_solvers.timer_format", as.ifTrue("ticks", "seconds and ticks")],
  ]),
  { from: "Tick Timers", to: "floor_boss_solvers.goldor_timers", as: whileShown("Tick Timers/Goldor Hud") },
  { from: "Tick Timers", to: "floor_boss_solvers.storm_timers", as: whileShown("Tick Timers/Storm Tick Hud", "Tick Timers/Storm PY Hud") },
  { from: "Tick Timers", to: "floor_boss_solvers.storm_pad_timer", as: whileShown("Tick Timers/Storm Pad Hud", "Tick Timers/Storm Lightning Hud") },
  { from: "Tick Timers", to: "floor_boss_solvers.necron_timer" },

  // ---- dungeon run ----
  ...module("Blessing Display", "blessings_hud", [
    ["Power Color", "blessings_hud.power_color", color],
    ["Time Color", "blessings_hud.time_color", color],
    ["Stone Color", "blessings_hud.stone_color", color],
    ["Life Color", "blessings_hud.life_color", color],
    ["Wisdom Color", "blessings_hud.wisdom_color", color],
  ]),
  { from: "Blessing Display", to: "blessings_hud.shown", as: (_, src) => {
    const on = (b: string) => src.get(`blessing display/${b.toLowerCase()} blessing`) === true;
    return ["Power", "Wisdom", "Life", "Stone", "Time"].filter(on);
  } },
  ...module("Blood Camp", "blood_camp", [
    [["Move alert", "Kill Title"], "blood_camp.watcher_alert"],
    ["Blood Camp Assist", "blood_camp.blood_landing"],
    ["Position Color", "blood_camp.blood_landing_color", color],
  ]),
  { from: "Blood Camp/Move HUD", to: "blood_camp.watcher_timer", as: (v, src) =>
    isObject(v) && typeof v.enabled === "boolean" ? v.enabled && src.get("blood camp/move prediction") !== false : SKIP },
  { from: "Breaker Display", to: "item_cooldowns", as: as.ifTrue(true) },
  { from: "Breaker Display", to: "item_cooldowns.breaker_charges" },
  ...module("Croesus", "chest_profit", [
    ["Highlight State", "chest_profit.croesus_run_states"],
    ["Highlight Profitable", "chest_profit.croesus_profit"],
    ["Include Essence", "chest_profit.count_essence"],
  ]),
  ...module("Door Highlight", ["dungeon_highlights", "dungeon_highlights.highlights[Wither and Blood Doors]", "dungeon_highlights.highlights[Dropped Keys]"], [
    ["Door Highlight Color", "dungeon_highlights.locked_door_color", color],
    ["Openable Door Color", "dungeon_highlights.openable_door_color", color],
    ["Announce Key Spawn", "dungeon_highlights.key_toast"],
    ["Wither Color", "dungeon_highlights.key_color", color],
    ["Blood Color", "dungeon_highlights.blood_key_color", color],
  ]),
  ...module("Key Highlight", ["dungeon_highlights", "dungeon_highlights.highlights[Dropped Keys]"], [
    ["Announce Key Spawn", "dungeon_highlights.key_toast"],
    ["Wither Color", "dungeon_highlights.key_color", color],
    ["Blood Color", "dungeon_highlights.blood_key_color", color],
  ]),
  ...module("Dungeon Queue", [], [
    ["Auto Requeue", "auto_requeue"],
    ["Requeue Delay", "auto_requeue.delay_sec", as.num],
    ["Disable on leave/kick", "auto_requeue.abort_on_leave"],
  ]),
  { from: "Dungeon Queue", to: "dungeon_timer_huds.requeue_cooldown", as: (v, src, context) => {
    const shown = odinHudEnabled(src.get("dungeon queue/warp cooldown"), src, context) === true;
    return v === true && shown && src.get("dungeon queue/announce kick") !== true ? true : SKIP;
  } },
  { from: "Dungeon Queue/Warp Cooldown", to: "dungeon_timer_huds", as: as.whenOn(odinHudEnabled, true), when: ["Dungeon Queue"] },
  { from: "Spring Boots", to: "dungeon_timer_huds", as: as.whenOn(whileShown("Spring Boots/Spring Boots"), true) },
  { from: "Spring Boots", to: "dungeon_timer_huds.spring_boots", as: whileShown("Spring Boots/Spring Boots") },
  ...module("Highlight", ["dungeon_highlights"], [
    ["Highlight Starred Mobs", "dungeon_highlights.highlights[Starred Mobs and Fels]"],
    ["Highlight color", "dungeon_highlights.starred_color", color],
    ["Render Style", "dungeon_highlights.filled", filledStyle],
    ["Hide non-starred names", "dungeon_cleanup.hide_non_star_nametags"],
    ["Teammate Class Glow", "dungeon_teammates.class_boxes"],
  ]),
  { from: "Highlight/Hide non-starred names", to: "dungeon_cleanup", when: ["Highlight"] },
  { from: "Highlight/Teammate Class Glow", to: "dungeon_teammates", when: ["Highlight"] },
  ...module("Invincibility Timer", "invincibility_hud", [
    ["Invincibility Alert", "invincibility_hud.proc_alert"],
    ["Announce Invincibility", "invincibility_hud.announce_proc_in_party"],
    ["Only In Dungeons", "invincibility_hud.dungeons_only"],
    ["Show In Boss", "invincibility_hud.boss_only"],
    ["Show", "invincibility_hud.hide_when_idle", choice({ Always: false, Any: true, "When Active": true, "On Cooldown": true })],
  ]),
  { from: "Invincibility Timer", to: "invincibility_hud.shown_items", as: (_, src) => {
    const items: [string, string][] = [["show bonzo mask", "bonzo mask"], ["show spirit mask", "spirit mask"], ["show phoenix pet", "phoenix pet"]];
    return items.filter(([k]) => src.get(`invincibility timer/${k}`) !== false).map(([, v]) => v);
  } },
  ...module("Leap Menu", "spirit_leap", [
    ["Leap Announce", "spirit_leap.party_chat"],
    ["Sorting", "spirit_leap.sort", choice({
      Odin: "class", "Odin Sorting": "class",
      Class: "class", "A-Z Class": "class",
      Name: "alphabetical", "A-Z Name": "alphabetical",
      Custom: "custom", "Custom sorting": "custom",
      None: "menu order", "No Sorting": "menu order",
    })],
    ["Top Left", "spirit_leap.slot_1", leapCornerKey],
    ["Top Right", "spirit_leap.slot_2", leapCornerKey],
    ["Bottom Left", "spirit_leap.slot_3", leapCornerKey],
    ["Bottom Right", "spirit_leap.slot_4", leapCornerKey],
    ["Archer", "spirit_leap.class_archer", leapClassKey],
    ["Berserker", "spirit_leap.class_berserk", leapClassKey],
    ["Healer", "spirit_leap.class_healer", leapClassKey],
    ["Mage", "spirit_leap.class_mage", leapClassKey],
    ["Tank", "spirit_leap.class_tank", leapClassKey],
  ]),
  { from: "Leap Menu", to: "spirit_leap.map_leap", as: as.ifTrue(false), merge: "combine" },
  ...module("Mage Beam", "mage_beam", [
    ["Duration", "mage_beam.duration_ms", as.scale(50)],
    ["Color", "mage_beam.beam_color", color],
    ["Hide Particles", "mage_beam.cancel_beam"],
  ]),
  ...module("Map Info", "dungeon_score", [
    [["300 Score Alert", "300 Score Title"], "dungeon_score.alert_s_plus"],
    [["300 Score Alert", "Print Score Time"], "dungeon_score.alert_time"],
    ["Disable in boss", "dungeon_score.hide_in_boss"],
  ]),
  { from: "Map Info", to: "dungeon_score.alert_s", as: as.ifTrue(false), merge: "combine" },
  ...module("Mimic", "mimic_detector", [
    [["Send Mimic Message", "Toggle Mimic Message"], "mimic_detector.party_chat"],
    ["Send Prince Message", "mimic_detector.party_chat", announcesKills],
    ["Mimic Message", "mimic_detector.mimic_text", as.text],
    ["Prince Message", "mimic_detector.prince_text", as.text],
    ["Send Bat Message", "mimic_detector.bat_alerts"],
    ["Mark Trapped Chests", "mimic_detector.trapped_chests"],
  ]),
  ...module("Better Party Finder", [], [
    ["Stats display", "party_finder", as.ifTrue(true)],
    ["Stats display", "party_finder.join_stats", whileOn("Better Party Finder")],
  ]),
  ...module("Room Clear", ["room_info", "room_info.room_cleared_alert"]),
  { from: "Map Info/Room Secrets", to: "room_info", as: as.whenOn(odinHudEnabled, true), when: ["Map Info"] },
  { from: "Secrets Counter", to: "run_summary", as: as.ifTrue(true) },
  { from: "Secrets Counter", to: "run_summary.player_secrets", as: as.ifTrue(true) },
  { from: "Secrets Counter", to: "run_summary.parts", as: as.ifTrue(["Secrets per Player"]), merge: "combine" },
  ...module("Secret Clicked", "secret_clicks", [
    ["Secret Boxes", "secret_clicks.secret_boxes"],
    [["Box color", "Color"], "secret_clicks.secret_box_color", color],
    ["Locked Color", "secret_clicks.locked_box_color", color],
    ["Time To Stay", "secret_clicks.secret_box_seconds", as.num],
    ["Secret Chime", "secret_clicks.secret_chime"],
    ["Chime Sound Pitch", "secret_clicks.secret_pitch", (v, src, context) =>
      ORB_PICKUP_SOUNDS.includes(src.get("secret clicked/chime sound")) ? as.num(v, src, context) : SKIP],
    ["Close Chest On Input", "secret_clicks.any_key_closes_chest"],
  ]),
  ...module("Dungeon Waypoints", "dungeon_waypoints", [
    ["Filled", "dungeon_waypoints.filled"],
    ["None Color", "dungeon_waypoints.none_color", color],
    ["Normal Color", "dungeon_waypoints.normal_color", color],
    ["Secret Color", "dungeon_waypoints.secret_color", color],
    ["Etherwarp Color", "dungeon_waypoints.etherwarp_color", color],
    ["Cycle Waypoint", "dungeon_waypoints.cycle_key", key],
    ["Waypoint Type", "dungeon_waypoints.type", choice({ None: "None", Normal: "Normal", Secret: "Secret", Etherwarp: "Etherwarp" })],
    ["Title Scale", "dungeon_waypoints.label_scale", as.num],
    ["Render Title", "dungeon_waypoints.labels"],
  ]),
  ...module("Dungeon Map", "dungeon_map", [
    ["Disable in Boss", "dungeon_map.hide_in_boss"],
    ["Room Text", "dungeon_map.room_text", choice({ Both: "name and secrets", "Room Name": "name", "Room Secrets": "secrets" })],
    ["Text Scaling", "dungeon_map.room_text_scale", timesDefault(0.45)],
    ["Player Names Scaling", "dungeon_map.name_scale", timesDefault(0.75)],
    ["Player Head Scale", "dungeon_map.marker_scale", as.num],
    ["Background Color", "dungeon_map.background_color", color],
    ["Normal Room", "dungeon_map.normal_color", color],
    ["Puzzle Room", "dungeon_map.puzzle_color", color],
    ["Trap Room", "dungeon_map.trap_color", color],
    ["Blood Room", "dungeon_map.blood_color", color],
    ["Entrance Room", "dungeon_map.entrance_color", color],
    ["Fairy Room", "dungeon_map.fairy_color", color],
    ["Champion Room", "dungeon_map.yellow_color", color],
    ["Unknown Room", "dungeon_map.unexplored_color", color],
    ["Normal Door", "dungeon_map.normal_door_color", color],
    ["Wither Door", "dungeon_map.wither_door_color", color],
    ["Blood Door", "dungeon_map.blood_door_color", color],
  ]),
  { from: "Splits", to: "run_timer", as: dungeonSplitsShown },
  { from: "Splits", to: "run_timer.lines", as: as.whenOn(dungeonSplitsShown, ["Splits"]), merge: "combine" },
  { from: "Splits", to: "kuudra_splits", as: splitsShown("Dungeons Only") },
  ...["Splits", "Splits/Send Splits"].flatMap((from): Rule[] => [
    { from, to: "run_summary", as: whenSplitsSent(true) },
    { from, to: "run_summary.parts", as: whenSplitsSent(["Run Time"]), merge: "combine" },
  ]),
  ...module("Ragnarock", "ragnarock", [
    ["Cast alert", "item_cooldowns.ragnarock_timer", whileOn("Ragnarock")],
    ["Cancel alert", "ragnarock.ragnarock_cancel_alert"],
    ["Strength gained", "ragnarock.ragnarock_popup"],
  ]),

  // ---- kuudra ----
  ...module("Kuudra Info", [], [
    ["Highlight Kuudra", "kuudra_hitbox"],
    ["Kuudra Color", "kuudra_hitbox.kuudra_color", color],
  ]),
  ...module("Fresh Tools", ["kuudra_splits", "kuudra_splits.fresh_timer"], [
    ["Notify Fresh", "kuudra_splits.announce_fresh", whileOn("Fresh Tools")],
  ]),
  ...module("Pearl Waypoints", "kuudra_pearls", [
    ["Preset Waypoints", "kuudra_pearls.pearl_waypoints", whileOn("Pearl Waypoints")],
    ["Dynamic Waypoints", "kuudra_pearls.dynamic_pearls"],
    ["Hide Far Waypoints", "kuudra_pearls.hide_far_pearls"],
  ]),
  ...module("Pre-Spot Alert", [], [
    ["Show Crate Priority", "kuudra_pearls"],
    ["Show Crate Priority", "kuudra_pearls.crate_priority", whileOn("Pre-Spot Alert")],
  ]),
  ...module("Supply Helper", ["kuudra_waypoints"], [
    [
      ["Supplies Waypoints", "Supply Drop Waypoints"],
      "kuudra_waypoints.supply_waypoints",
      whileAnyOn("Supply Helper", "Supplies Waypoints", "Supply Drop Waypoints"),
    ],
    ["Supply Waypoint Color", "kuudra_waypoints.supply_color", color],
    ["Send Supply Time", "kuudra_splits"],
    ["Send Supply Time", "kuudra_splits.supply_times", whileOn("Supply Helper")],
  ]),
  ...module("Build Helper", [], [
    ["Unfinished Waypoints", "kuudra_waypoints"],
    ["Unfinished Waypoints", "kuudra_waypoints.build_piles", whileOn("Build Helper")],
  ]),
  ...module("Vesuvius", ["kuudra_profit", "kuudra_profit.vesuvius_solver"], [
    ["Kuudra Pet Bonus", "kuudra_profit.kuudra_pet_bonus", as.num],
    ["Lava Leech Bonus", "kuudra_profit.lava_leech_bonus", as.num],
  ]),
  ...module("Kuudra Tracker", "kuudra_tracker"),

  // ---- render ----
  ...module("Etherwarp", "teleport_overlay", [
    ["Show Guess", "teleport_overlay.transmission", as.ifTrue(SKIP, "none")],
    [["Success Color", "Color"], "teleport_overlay.color", color],
    ["Fail Color", "teleport_overlay.fail_color", color],
    [["Box Style", "Render Style"], "teleport_overlay.box_style", choice({ Filled: "Filled", Outline: "Outline", "Filled Outline": "Both" })],
    ["Show when failed", "teleport_overlay.hide_invalid", as.not],
    ["Full Block", "teleport_overlay.use_block_shape", as.not],
    ["Custom Sounds", "teleport_overlay.custom_sound"],
    ["Etherwarp Sound", "teleport_overlay.sound_id", soundId],
    ["Etherwarp Sound Pitch", "teleport_overlay.sound_pitch", as.num],
    ["Etherwarp Sound Volume", "teleport_overlay.sound_volume", as.num],
  ]),
  ...module("Gyro Wand", ["gyrokinetic_wand", "gyrokinetic_wand.gyro_preview"], [
    ["Color", "gyrokinetic_wand.gyro_ready_color", color],
    ["Show Cooldown", "item_cooldowns.gyro_timer", whileOn("Gyro Wand")],
    ["Cooldown Color", "gyrokinetic_wand.gyro_cooldown_color", color],
  ]),
  ...module("Performance HUD", "system_info_hud", [
    ["Show FPS", "system_info_hud.show_fps"],
    ["Show TPS", "system_info_hud.show_tps"],
    ["Show Ping", "system_info_hud.show_ping"],
  ]),
  ...["show_coords", "show_facing"].map((row): Rule => ({
    from: "Performance HUD", to: `system_info_hud.${row}`, as: as.ifTrue(false), merge: "combine",
  })),
  ...module("Render Optimizer", "no_render", [
    ["Hide Falling Blocks", "no_render.world[Falling Blocks]"],
    ["Hide Lightning", "no_render.world[Lightning]"],
    ["Hide Experience Orbs", "no_render.world[Exp Orbs]"],
    [["Hide Death Animation", "Hide Dying Mobs"], "no_render.world[Dying Mobs]"],
    ["Hide Explosion Particles", "no_render.particles[Explosions]"],
    ["Hide Fire Overlay", "no_render.overlays[Fire]"],
  ]),
  ...module("Temporary Waypoints", "waypoints", [
    [["From Party Chat", "From All Chat"], "waypoints.read_chat", whileAnyOn("Temporary Waypoints", "From Party Chat", "From All Chat")],
  ]),
  { from: "Temporary Waypoints/From Party Chat", to: "waypoints.chat_channels", as: pick([
    ["temporary waypoints/from party chat", "Party"],
    ["temporary waypoints/from all chat", "All Chat"],
  ]) },
  { from: "Waypoints", to: "waypoints", as: (v, src) =>
    typeof v === "boolean" && src.has("waypoints/from party chat") ? v : SKIP },
  { from: "Waypoints/From Party Chat", to: "waypoints.read_chat" },
  { from: "Camera", to: "client_tweaks", as: as.ifTrue(true) },
  { from: "Camera", to: "client_tweaks.camera", merge: "combine" },
  { from: "Camera", to: "client_tweaks.skip_front_camera" },
  ...module("Click GUI", [], [["Color", "gsm_settings.accent_color", color]]),

  // ---- skyblock ----
  ...([["Coords (coords)", "coordinates"], ["Ping", "ping"], ["FPS", "fps"], ["DT", "downtime"]] as const).flatMap(([setting, target]): Rule[] => [
    { from: `Chat Commands/${setting}`, to: "party_commands", as: as.whenOn(partyCommandOn, true) },
    { from: `Chat Commands/${setting}`, to: `party_commands.${target}`, as: partyCommandOn },
  ]),
  { from: "Command Keybinds", to: "command_hotkeys", as: as.ifTrue(true) },
  ...module("No Cursor Reset", ["input_tweaks", "input_tweaks.save_cursor"], [
    ["Unhook Timeout", "input_tweaks.cursor_window", as.num],
  ]),
  ...module(["Wardrobe Keybinds", "Loadout Keybinds"], "wardrobe_keybinds"),
  ...module("Wardrobe Keybinds", [], [
    ["Next Page", "wardrobe_keybinds.next_page", wardrobeKey("Next Page")],
    ["Previous Page", "wardrobe_keybinds.previous_page", wardrobeKey("Previous Page")],
    ["Disable Unequip", "wardrobe_keybinds.prevent_unequip"],
    ...[1, 2, 3, 4, 5, 6, 7, 8, 9].map((slot): Entry => [`Wardrobe ${slot}`, `wardrobe_keybinds.equip_${slot}`, wardrobeKey(`Loadout ${slot}`)]),
  ]),
  ...module("Loadout Keybinds", [], [10, 11, 12].map((slot): Entry => [`Loadout ${slot}`, `wardrobe_keybinds.equip_${slot}`, key])),
  ...module("Quiver Display", "quiver_hud"),
  ...module("Slot Binds", "slot_binding", [
    ["Bind set key", "slot_binding.bind_key", key],
    [["Bind Color", "Line Color"], "slot_binding.bound_color", color],
  ]),
  ...sectionRules(STATUS_BAR_SECTIONS, "Player Display", ["bars[Stats Text]", "hide[Action Bar Stats]"]),
  // ---- hud positions ----
  // A toggleable Odin HUD's own on/off is carried only where gsm has the same switch.
  ...hud("Dungeon Map", "Dungeon Map", "dungeon_map.map_hud"),
  ...hud("Map Info", "Full Hud", "dungeon_score.position", "dungeon_score.show_hud"),
  ...hud("Map Info", "Room Secrets", "room_info.room_info_hud", "room_info.room_info"),
  ...hud("Puzzle HUD", ["Puzzle HUD", "Puzzle HUD Position"], "puzzle_timers.puzzle_hud"),
  ...hud("Puzzle Solvers", "Quiz Timer Hud", "dungeon_puzzles.quiz_timer_hud", "dungeon_puzzles.quiz_timer"),
  ...hud("Splits", "Splits Display HUD", "run_timer.hud"),
  ...hud("Splits", "Splits Display HUD", "kuudra_splits.splits_position", "kuudra_splits.show_hud"),
  ...hud("Blessing Display", "Blessing Display", "blessings_hud.hud"),
  ...hud("Blood Camp", "Move HUD", "blood_camp.watcher_hud"),
  ...hud("Breaker Display", "Breaker Display", "item_cooldowns.hud"),
  ...hud("Invincibility Timer", "Invincibility Timer", "invincibility_hud.hud", "invincibility_hud.show_hud"),
  ...hud("Quiver Display", "Quiver HUD", "quiver_hud.hud"),
  ...hud("King Relic", "Relic Hud", "king_relics.relic_hud"),
  ...hud("Wither Dragons", "Dragon Timer HUD", "m7_dragons.dragon_hud", "m7_dragons.show_hud"),
  ...hud("Spring Boots", "Spring Boots", "dungeon_timer_huds.spring_hud", "dungeon_timer_huds.spring_boots"),
  ...hud("Dungeon Queue", "Warp Cooldown", "dungeon_timer_huds.requeue_hud", "dungeon_timer_huds.requeue_cooldown"),
  ...hud("Dungeon Waypoints", "Editor HUD", "dungeon_waypoints.edit_hud"),
  ...hud("Performance HUD", "Performance HUD", "system_info_hud.system_hud"),
  ...hud("Melody Message", "Progress GUI", "terminal_times.melody_hud", "terminal_times.show_melody_hud"),
  ...hud(["Terminals Status", "Inactive Waypoints"], "Term Info", "terminal_progress.terminal_progress", "terminal_progress.show_hud"),
  ...hud("Tick Timers", "Fire Freeze Hud", "professor_helper.fire_freeze_hud", "professor_helper"),
];

/** an Odin HUD's position, and its on/off (while its module is on) where gsm has the same switch */
function hud(modules: Names, names: Names, to: string, toggle?: string): Rule[] {
  const rules: Rule[] = [];
  for (const owner of [modules].flat()) {
    for (const name of [names].flat()) {
      rules.push({ from: `${owner}/${name}`, to, as: odinHud });
      if (toggle) rules.push({ from: `${owner}/${name}`, to: toggle, as: odinHudEnabled, when: [owner] });
    }
  }
  return rules;
}

const COMMAND_KEYBINDS: [setting: string, command: string][] = [
  ["pets", "pets"], ["storage", "storage"], ["wardrobe", "wardrobe"], ["armor wardrobe", "armor"],
  ["equipment", "equipment"], ["equip wardrobe", "equipment"], ["loadouts", "loadout"], ["stats", "stats"],
  ["dungeon hub", "warp dungeon_hub"], ["potion bag", "potionbag"],
];

function commandHotkeys(values: SourceValues, context: Context): PortableData {
  if (values.get("command keybinds") !== true) return {};
  const hotkeys: PortableHotkey[] = [];
  for (const [setting, command] of COMMAND_KEYBINDS) {
    const bound = key(values.get(`command keybinds/${setting}`), values, context);
    if (typeof bound === "string" && bound !== "key.keyboard.unknown") hotkeys.push({ key: bound, command });
  }
  return { hotkeys };
}

type OdinModule = { name: string; enabled: boolean; settings?: Record<string, unknown> };

function flatten(modules: OdinModule[]): SourceValues {
  const out: SourceValues = new Map();
  for (const m of modules) {
    if (typeof m.name !== "string") continue;
    const name = m.name.toLowerCase();
    out.set(name, m.enabled === true);
    for (const [k, v] of Object.entries(m.settings ?? {})) out.set(`${name}/${k.toLowerCase()}`, v);
  }
  return out;
}

export const odin: Source = {
  id: "odin",
  label: "Odin",
  where: "config/odin/odin-config.json",
  read({ json }) {
    if (!Array.isArray(json) || !json.length) return undefined;
    if (!json.every((m) => isObject(m) && "name" in m && "enabled" in m)) return undefined;
    return { values: flatten(json as OdinModule[]) };
  },
  rules: rules.map((rule) => ({ ...rule, from: rule.from.toLowerCase(), when: rule.when?.map((p) => p.toLowerCase()) })),
  portable: commandHotkeys,
};
