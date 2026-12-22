import {
  argb, as, fileName, finite, gsmSetting, hud, isObject, keyName, mouseName, sectionRules, SKIP, STATUS_BAR_SECTIONS, SYSTEM_INFO_SECTIONS,
  type Convert, type Reading, type Rule, type SectionSwitches, type Source, type SourceFile, type SourceValues,
} from "../engine.ts";
import type { PortableShortcut } from "../setups.ts";

const DORMANT = "off:";
const HUD = "hud/";
const SHORTCUT = "shortcut/";
const SHORTCUT_FILE = "commandshortcuts.json";
const SOUND_FILE = "noammaddons_sounds.json";
const SOUND_VOLUMES = "sound manager/volumes";

const lower = (text: string) => text.toLowerCase();
const settingPath = (module: string, setting: string) => lower(`${module}/${setting}`);

function settingOf(src: SourceValues, module: string, setting: string): unknown {
  const path = settingPath(module, setting);
  return src.has(path) ? src.get(path) : src.get(DORMANT + path);
}

type ModuleEntry = { name: string; enabled: boolean; settings: [key: string, value: unknown][] };

function settingsOf(raw: unknown): [string, unknown][] | undefined {
  if (isObject(raw)) return Object.entries(raw);
  if (!Array.isArray(raw)) return undefined;
  const settings: [string, unknown][] = [];
  for (const item of raw) {
    if (!isObject(item)) return undefined;
    const first = Object.entries(item)[0];
    if (first) settings.push(first);
  }
  return settings;
}

type ConfigFile = { modules: ModuleEntry[]; hudElements: unknown };

function configOf(json: unknown): ConfigFile | undefined {
  if (!isObject(json) || !Array.isArray(json.config) || json.config.length === 0) return undefined;
  const modules: ModuleEntry[] = [];
  for (const entry of json.config) {
    if (!isObject(entry) || typeof entry.name !== "string" || typeof entry.enabled !== "boolean") return undefined;
    const settings = settingsOf(entry.configSettings);
    if (!settings) return undefined;
    modules.push({ name: entry.name, enabled: entry.enabled, settings });
  }
  return { modules, hudElements: json.hud };
}

function isChecklist(value: unknown): value is Record<string, boolean> {
  if (!isObject(value)) return false;
  const marks = Object.values(value);
  return marks.length > 0 && marks.every((mark) => typeof mark === "boolean");
}

function configValues({ modules, hudElements }: ConfigFile): SourceValues {
  const values: SourceValues = new Map();
  for (const module of modules) {
    const name = lower(module.name);
    values.set(name, module.enabled);
    const prefix = module.enabled ? "" : DORMANT;
    for (const [key, value] of module.settings) {
      const path = `${prefix}${name}/${lower(key)}`;
      if (isChecklist(value)) for (const [label, on] of Object.entries(value)) values.set(`${path}/${lower(label)}`, on);
      else values.set(path, value);
    }
  }
  if (Array.isArray(hudElements)) {
    for (const element of hudElements) {
      if (isObject(element) && typeof element.name === "string") values.set(HUD + lower(element.name), element);
    }
  }
  return values;
}

function shortcutValues(file: SourceFile): SourceValues | undefined {
  if (fileName(file.path) !== SHORTCUT_FILE || !isObject(file.json)) return undefined;
  const shortcuts = Object.entries(file.json);
  if (!shortcuts.every(([, command]) => typeof command === "string")) return undefined;
  return new Map(shortcuts.map(([name, command]) => [SHORTCUT + name, command]));
}

function soundVolumeValues(file: SourceFile): SourceValues | undefined {
  if (fileName(file.path) !== SOUND_FILE || !isObject(file.json)) return undefined;
  if (!Object.values(file.json).every((multiplier) => finite(multiplier))) return undefined;
  return new Map([[SOUND_VOLUMES, file.json]]);
}

function read(file: SourceFile): Reading | undefined {
  const shortcuts = shortcutValues(file);
  if (shortcuts) return { values: shortcuts };
  const soundVolumes = soundVolumeValues(file);
  if (soundVolumes) return { values: soundVolumes };
  const config = configOf(file.json);
  return config ? { values: configValues(config) } : undefined;
}

type Entry = [setting: string | string[], to: string, convert?: Convert];
type Scope = "own" | "shared";

const offWithModule: Convert = (v) => (v === false ? false : SKIP);

const joined = (from: string, to: string, convert?: Convert, when?: string[]): Rule => ({ from, to, as: convert, when, merge: "combine" });

const offWhileDormant = (convert: Convert | undefined): Convert => (v, src, context) => {
  const value = convert ? convert(v, src, context) : v;
  return typeof value === "boolean" ? false : value;
};

const ALWAYS_ON_IN_GSM = "class colors";

function module(names: string | string[], targets: string | string[], entries: Entry[] = [], scope: Scope = "own"): Rule[] {
  const rules: Rule[] = [];
  for (const name of [names].flat()) {
    for (const to of [targets].flat()) rules.push({ from: name, to });
    const fedFeatures = new Set<string>();
    for (const [settings, to, convert] of entries) {
      for (const setting of [settings].flat()) {
        const from = `${name}/${setting}`;
        if (to.includes(".")) {
          rules.push({ from, to, as: convert });
          rules.push({ from: DORMANT + from, to, as: scope === "shared" ? offWhileDormant(convert) : convert });
          continue;
        }
        if (!fedFeatures.has(to)) {
          fedFeatures.add(to);
          rules.push({ from: name, to, as: offWithModule });
        }
        rules.push({ from, to, as: convert, when: [name] });
      }
    }
  }
  return rules;
}

const turnsOn = (from: string, to: string): Rule => ({ from, to, as: as.ifTrue(true) });

const whileAnyOn = (module: string, settings: string[]): Convert => (v, src) =>
  v === true && settings.some((setting) => settingOf(src, module, setting) === true) ? true : SKIP;

const replacedWhile = (module: string, settings: string[], to: string): Rule => ({ from: module, to, as: whileAnyOn(module, settings) });

const SDL_KEY_RUNS: [firstSdl: number, lastSdl: number, firstGlfw: number][] = [
  [4, 29, 65], [30, 38, 49], [58, 69, 290], [104, 115, 302], [89, 97, 321],
];

const SDL_KEYS: Record<number, number> = {
  39: 48, 44: 32, 52: 39, 54: 44, 45: 45, 55: 46, 56: 47, 51: 59, 46: 61, 47: 91, 49: 92, 48: 93, 53: 96,
  41: 256, 40: 257, 43: 258, 42: 259, 73: 260, 76: 261, 79: 262, 80: 263, 81: 264, 82: 265, 75: 266, 78: 267,
  74: 268, 77: 269, 57: 280, 71: 281, 83: 282, 70: 283, 72: 284, 98: 320, 99: 330, 84: 331, 85: 332, 86: 333,
  87: 334, 88: 335, 103: 336, 225: 340, 224: 341, 226: 342, 227: 343, 229: 344, 228: 345, 230: 346, 231: 347, 118: 348,
};

function glfwKeyFromSdl(scancode: number): number | undefined {
  for (const [firstSdl, lastSdl, firstGlfw] of SDL_KEY_RUNS) {
    if (scancode >= firstSdl && scancode <= lastSdl) return firstGlfw + scancode - firstSdl;
  }
  return SDL_KEYS[scancode];
}

function glfwButtonFromSdl(button: number): number | undefined {
  if (button === 1) return 0;
  if (button === 2) return 2;
  if (button === 3) return 1;
  return button >= 4 && button <= 8 ? button - 1 : undefined;
}

const noammKey: Convert = (v) => {
  if (!isObject(v) || typeof v.key !== "number" || !Number.isInteger(v.key)) return SKIP;
  const sdl = v.inputSystem === "SDL";
  if (sdl ? v.key === 0 : v.key < 0) return "";
  if (v.isMouse === true) {
    const button = sdl ? glfwButtonFromSdl(v.key) : v.key;
    return button === undefined ? SKIP : mouseName(button) ?? SKIP;
  }
  const key = sdl ? glfwKeyFromSdl(v.key) : v.key;
  return key === undefined || key === 0 ? SKIP : keyName(key) ?? SKIP;
};

const CODE_COLORS: Record<string, number> = {
  "0": 0x000000, "1": 0x0000aa, "2": 0x00aa00, "3": 0x00aaaa, "4": 0xaa0000, "5": 0xaa00aa, "6": 0xffaa00, "7": 0xaaaaaa,
  "8": 0x555555, "9": 0x5555ff, a: 0x55ff55, b: 0x55ffff, c: 0xff5555, d: 0xff55ff, e: 0xffff55, f: 0xffffff,
};

const codeColor: Convert = (v) => {
  const rgb = typeof v === "string" ? CODE_COLORS[lower(v)] : undefined;
  return rgb === undefined ? SKIP : (0xff000000 | rgb) | 0;
};

const color = as.intColor;
const alphaOf = (argbColor: number) => (argbColor >>> 24) & 0xff;
const alphaShare = (scale: number): Convert => (v) => (typeof v === "number" && Number.isInteger(v) ? (alphaOf(v) / 255) * scale : SKIP);
const argbInt = (value: unknown): number | undefined => (typeof value === "number" && Number.isInteger(value) ? value | 0 : undefined);

function tintFor(to: string): Convert {
  const fallback = gsmSetting(to)?.default;
  const alpha = typeof fallback === "number" ? alphaOf(fallback) : 0xff;
  return (v) => {
    const picked = argbInt(v);
    return picked === undefined ? SKIP : ((alpha << 24) | (picked & 0xffffff)) | 0;
  };
}

const tinted = (setting: string | string[], to: string): Entry => [setting, to, tintFor(to)];

const FILL_ONLY = 1;

function drawnColor(module: string, to: string): Entry {
  const tint = tintFor(to);
  return ["Mode", to, (v, src, context) => tint(settingOf(src, module, v === FILL_ONLY ? "Fill Color" : "Outline Color"), src, context)];
}

function fillOnlyColor(module: string, setting: string, to: string): Entry {
  const tint = tintFor(to);
  return [setting, to, (v, src, context) => (settingOf(src, module, "Mode") === FILL_ONLY ? tint(v, src, context) : SKIP)];
}

const eitherOn = (module: string, other: string): Convert => (v, src) =>
  typeof v === "boolean" ? v || settingOf(src, module, other) === true : SKIP;

const ACTION_BAR_STATS = ["Health", "Defense", "Mana"];

const hiddenWhileShownAsHud: Convert = (v, src) =>
  v === true && ACTION_BAR_STATS.some((stat) => settingOf(src, "Player HUD", `Elements/${stat}`) === true) ? true : SKIP;

const onlyWhen = (module: string, setting: string, expected: unknown, convert: Convert): Convert => (v, src, context) =>
  settingOf(src, module, setting) === expected ? convert(v, src, context) : SKIP;

const onUnless = (module: string, blocker: string, blocked: unknown): Convert => (v, src) =>
  typeof v === "boolean" ? v && settingOf(src, module, blocker) !== blocked : SKIP;

const whenSplitsPrinted = (value: unknown): Convert => (_, src) =>
  src.get(lower("Run Splits")) === true && settingOf(src, "Run Splits", "Print Splits") !== false ? value : SKIP;

function checked(module: string, table: [setting: string, option: string][]): Convert {
  return (_, src) => {
    const known = table.filter(([setting]) => typeof settingOf(src, module, setting) === "boolean");
    if (known.length === 0) return SKIP;
    return known.filter(([setting]) => settingOf(src, module, setting) === true).map(([, option]) => option);
  };
}

const COLOR_CODE = /[&§][0-9a-fk-or]/gi;
const plainText: Convert = (v) => (typeof v === "string" ? v.replace(COLOR_CODE, "").trim() : SKIP);

const scoreChatText = (titleSwitch: string, chatSwitch: string): Convert => (v, src, context) => {
  const chatOnly = settingOf(src, "Score Calculator", titleSwitch) !== true && settingOf(src, "Score Calculator", chatSwitch) === true;
  return chatOnly ? plainText(v, src, context) : SKIP;
};

const ORB_PICKUP_SOUND = "minecraft:entity.experience_orb.pickup";

const batKillAnnounced: Convert = (v, src) => {
  const gsmAnnouncesWith = ["Send Mimic Message", "Send Prince Message"];
  return typeof v === "boolean" ? v && gsmAnnouncesWith.some((setting) => settingOf(src, "Score Calculator", setting) === true) : SKIP;
};

const bossBarHealthShown: Convert = (v, src) => {
  const gsmBosses = ["Thorn", "F7 Withers"];
  return typeof v === "boolean" ? v && gsmBosses.some((boss) => settingOf(src, "Bossbar Health", boss) !== false) : SKIP;
};

const FULL_VOLUME_PERCENT = 100;
const MAX_VOLUME_PERCENT = 200;
const SOUND_RULE_SYNTAX = /[,=*]/;

const soundRules: Convert = (v) => {
  const rules: string[] = [];
  for (const [rawId, multiplier] of isObject(v) ? Object.entries(v) : []) {
    const id = rawId.trim();
    if (!finite(multiplier) || id === "" || SOUND_RULE_SYNTAX.test(id)) continue;
    const percent = Math.min(Math.max(Math.round(multiplier * 100), 0), MAX_VOLUME_PERCENT);
    if (percent !== FULL_VOLUME_PERCENT) rules.push(percent === 0 ? id : `${id}=${percent}`);
  }
  return rules.length ? rules.join(", ") : SKIP;
};

const slotKey = (module: string): Convert => (v, src, context) =>
  settingOf(src, module, "Use Hotbar Binds") === true ? SKIP : noammKey(v, src, context);

const WARDROBE_SLOTS = [1, 2, 3, 4, 5, 6, 7, 8, 9];
const LOADOUT_SLOTS = [...WARDROBE_SLOTS, 10, 11, 12];

function loadoutKey(slot: number): Convert {
  const key = slotKey("Loadout Keybinds");
  return (v, src, context) => {
    const wardrobeOwnsSlot = WARDROBE_SLOTS.includes(slot) &&
      (src.get(lower("Wardrobe Keybinds")) === true || src.get(lower("Loadout Keybinds")) !== true);
    return wardrobeOwnsSlot ? SKIP : key(v, src, context);
  };
}

const TICK_MS = 50;
const PERCENT = 0.01;

const solverSwitch = (position: number) => `Enabled${" ".repeat(position)}`;

const solverColor = (solver: number, noammDefault: number): Convert => (v, src, context) => {
  const picked = color(v, src, context);
  const solverOff = settingOf(src, "Puzzle Solvers", solverSwitch(solver)) === false;
  return solverOff || (typeof picked === "number" && (picked & 0xffffff) === noammDefault) ? SKIP : picked;
};

type LeapKeys = "off" | "corners" | "class";
const CLASS_KEYS = 1;

function leapKeys(src: SourceValues): LeapKeys {
  if (settingOf(src, "Leap Menu", "Leap Keybinds") !== true) return "off";
  return settingOf(src, "Leap Menu", "Mode") === CLASS_KEYS ? "class" : "corners";
}

const leapKey = (keys: LeapKeys): Convert => (v, src, context) => (leapKeys(src) === keys ? noammKey(v, src, context) : "");

const customLeapOrder: Convert = (v) => {
  const order = Array.isArray(v) ? v.filter((token) => typeof token === "string") : [];
  return order.length ? order.join(", ") : SKIP;
};

const melodyProgress = (thirds: string, percent: string): Convert => (v, src) =>
  typeof v === "string" ? `${v} ${settingOf(src, "Melody Alert", "Progress Mode") === 0 ? thirds : percent}` : SKIP;

const REAL_TIME = 6;
const timeOverridden = onUnless("Time Changer", "Time", REAL_TIME);
const SCOREBOARD_SHADE = 15;
const TERMINAL_TIME_SECTIONS: SectionSwitches = {
  feature: "terminal_times", switches: ["solve_times", "section_splits", "terminal_timestamps", "show_splits_hud", "show_melody_hud"],
};
const INFO_LINES = ["FPS Display", "Ping Display", "CPS Display", "Clock Display", "TPS Display"];

const rules: Rule[] = [
  ...module("Puzzle Solvers", "dungeon_puzzles", [
    [solverSwitch(0), "dungeon_puzzles.solvers[Blaze]"],
    ["Blaze Done Message", "dungeon_puzzles.blaze_done_party"],
    ["Blazes to Highlight", "dungeon_puzzles.blaze_count", as.num],
    ["First Blaze", "dungeon_puzzles.do_now_color", solverColor(0, 0x00ff00)],
    ["Second Blaze", "dungeon_puzzles.do_next_color", solverColor(0, 0xffff00)],
    ["Other Blazes", "dungeon_puzzles.other_color", color],
    [solverSwitch(1), "dungeon_puzzles.solvers[Boulder]"],
    ["Show All Moves", "dungeon_puzzles.boulder_all"],
    ["Boulder Click color", "dungeon_puzzles.do_now_color", solverColor(1, 0xff0000)],
    [solverSwitch(2), "dungeon_puzzles.solvers[Creeper Beams]"],
    ["Render Lines", "dungeon_puzzles.lines[Beam Pairs]"],
    [solverSwitch(3), "dungeon_puzzles.solvers[Quiz]"],
    ["Answer Color", "dungeon_puzzles.do_now_color", solverColor(3, 0x00ffff)],
    ["Quiz Timer", "dungeon_puzzles.quiz_timer"],
    ["Block Wrong Clicks", "dungeon_puzzles.block_wrong[Quiz]"],
    [solverSwitch(4), "dungeon_puzzles.solvers[Teleport Maze]"],
    ["Tracer", "dungeon_puzzles.lines[Best Pad]"],
    ["Correct Pad Color", "dungeon_puzzles.do_now_color", solverColor(4, 0x00ff00)],
    ["Wrong Pad Color", "dungeon_puzzles.tp_maze_visited_color", color],
    [solverSwitch(5), "dungeon_puzzles.solvers[Three Weirdos]"],
    ["Correct Chest Color", "dungeon_puzzles.do_now_color", solverColor(5, 0x00ff00)],
    [solverSwitch(6), "dungeon_puzzles.solvers[Tic Tac Toe]"],
    ["Prevent Miss Click", "dungeon_puzzles.block_wrong[Tic Tac Toe]"],
    ["Highlight Color", "dungeon_puzzles.do_now_color", solverColor(6, 0x00ff00)],
    [solverSwitch(7), "dungeon_puzzles.solvers[Water Board]"],
    ["Water Board Click Color", "dungeon_puzzles.do_now_color", solverColor(7, 0x00ff00)],
    ["Next Click Color", "dungeon_puzzles.do_next_color", solverColor(7, 0xffff00)],
    [solverSwitch(8), "dungeon_puzzles.solvers[Ice Fill]"],
    ["Ice Fill Line Color", "dungeon_puzzles.do_now_color", solverColor(8, 0x00ff00)],
    [solverSwitch(9), "dungeon_puzzles.solvers[Ice Path]"],
  ]),
  ...module("Architect Draft", [], [["Announce Draft", "puzzle_timers.draft_announce"]], "shared"),
  turnsOn("Architect Draft/Announce Draft", "puzzle_timers"),

  ...module("Livid Solver", ["floor_boss_solvers", "floor_boss_solvers.livid_highlight"], [
    ["Hide Wrong", "floor_boss_solvers.hide_wrong_livids"],
    tinted("Highlight Color", "floor_boss_solvers.livid_color"),
    ["Ice Spray Timer", "floor_boss_solvers.livid_ice_spray"],
    ["Invulnerability Timer", "floor_boss_solvers.livid_ice_spray"],
  ], "shared"),
  ...module("Tick Timers", [], [
    [["Goldor Death Ticks", "Storm Pad Timer", "Storm PY Timer"], "floor_boss_solvers"],
    ["Goldor Death Ticks", "floor_boss_solvers.goldor_timers"],
    ["Storm Pad Timer", "floor_boss_solvers.storm_pad_timer"],
    ["Storm PY Timer", "floor_boss_solvers.storm_timers"],
    ["Format", "floor_boss_solvers.timer_format", as.index(["seconds", "ticks"])],
  ], "shared"),
  ...module("F4 Features", [], [
    ["Spirit Bear HUD", "floor_boss_solvers"],
    ["Spirit Bear HUD", "floor_boss_solvers.spirit_bear_timer"],
    ["Spirit Bear HUD", "floor_boss_solvers.spirit_bear_kills"],
    ["ESP Spirit Bow", "floor_boss_solvers"],
    ["ESP Spirit Bow", "floor_boss_solvers.spirit_bow_box"],
  ], "shared"),
  ...module("Terracotta Timer", ["floor_boss_solvers", "floor_boss_solvers.terracotta_timers"]),
  ...module("Maxors Crystals", [], [
    [["Spawn Timer", "Place Alert", "Place Timer"], "floor_boss_solvers"],
    ["Spawn Timer", "floor_boss_solvers.maxor_timers"],
    ["Place Alert", "floor_boss_solvers.maxor_crystal_alert", eitherOn("Maxors Crystals", "Place Timer")],
  ], "shared"),
  replacedWhile("Maxors Crystals", ["Spawn Timer", "Place Alert", "Place Timer"], "floor_boss_solvers"),
  ...module("Wither ESP", ["floor_boss_solvers", "floor_boss_solvers.wither_highlight"], [
    tinted("Highlight Color", "floor_boss_solvers.wither_color"),
  ], "shared"),
  { from: "Bossbar Health", to: "dungeon_boss.boss_bar_health", as: bossBarHealthShown },

  ...module(["Blood Room", "Blood Camp"], "blood_camp", [
    ["Blood Camp Helper", "blood_camp.blood_landing"],
    tinted("Box Color", "blood_camp.blood_landing_color"),
    ["Move Timer", "blood_camp.watcher_timer"],
    ["Kill Title", "blood_camp.watcher_alert"],
  ]),
  ...module("Chest Profit", "chest_profit", [
    ["HUD Display", "chest_profit.reward_chest_profit"],
    ["Includes Essence", "chest_profit.count_essence"],
    ["Croesus Chests Profit", "chest_profit.croesus_profit"],
    ["Highlight Croesus Chests", "chest_profit.croesus_run_states"],
  ]),
  ...module("Score Calculator", [], [
    [["HUD Element", "270 score Title", "300 score Title", "270 score message", "300 score message"], "dungeon_score"],
    ["HUD Element", "dungeon_score.show_hud"],
    ["Hide in Boss", "dungeon_score.hide_in_boss"],
    ["270 score Title", "dungeon_score.alert_s", eitherOn("Score Calculator", "270 score message")],
    ["Title Message", "dungeon_score.message_s", plainText],
    ["Message", "dungeon_score.message_s", scoreChatText("270 score Title", "270 score message")],
    ["300 score Title", "dungeon_score.alert_s_plus", eitherOn("Score Calculator", "300 score message")],
    ["Title Message ", "dungeon_score.message_s_plus", plainText],
    ["Message ", "dungeon_score.message_s_plus", scoreChatText("300 score Title", "300 score message")],
    ["270 score message", "dungeon_score.party_chat", eitherOn("Score Calculator", "300 score message")],
    [["Send Mimic Message", "Send Prince Message"], "mimic_detector"],
    ["Send Mimic Message", "mimic_detector.party_chat", eitherOn("Score Calculator", "Send Prince Message")],
    ["Send Bat Message", "mimic_detector.bat_alerts", batKillAnnounced],
  ]),
  replacedWhile(
    "Score Calculator",
    ["HUD Element", "270 score Title", "300 score Title", "270 score message", "300 score message"],
    "dungeon_score.alert_time",
  ),
  ...module("Secrets", [], [
    [["Highlight Clicked Secret", "Secret Sound"], "secret_clicks"],
    ["Highlight Clicked Secret", "secret_clicks.secret_boxes"],
    ["Highlight Time", "secret_clicks.secret_box_seconds", as.num],
    tinted("Highlight Color", "secret_clicks.secret_box_color"),
    ["Secret Sound", "secret_clicks.secret_chime"],
    ["Pitch", "secret_clicks.secret_pitch", onlyWhen("Secrets", "Sound", ORB_PICKUP_SOUND, as.num)],
    ["Secret HUD", "room_info"],
    ["Secret HUD", "room_info.room_info"],
  ], "shared"),
  ...module("Room Alerts", [], [
    [["Cleared", "Secrets Done"], "room_info"],
    ["Cleared", "room_info.room_cleared_alert"],
    ["Secrets Done", "room_info.room_secrets_alert"],
  ], "shared"),
  replacedWhile("Room Alerts", ["Cleared", "Secrets Done"], "room_info"),
  ...module("Dungeon Waypoints", "dungeon_waypoints", [
    ["Secret Waypoints", "secret_waypoints"],
    ["Mode", "secret_waypoints.filled", as.index([true, false, true])],
    ["Line Width", "secret_waypoints.line_width", as.num],
    ["Chest Waypoints", "secret_waypoints.secrets[Chests]"],
    ["Item Waypoints", "secret_waypoints.secrets[Items]"],
    ["Bat Waypoints", "secret_waypoints.secrets[Bats]"],
    ["Essence Waypoints", "secret_waypoints.secrets[Wither Essence]"],
    ["Redstone Key Waypoints", "secret_waypoints.secrets[Redstone Keys]"],
    ["Lever Waypoints", "secret_waypoints.secrets[Levers]"],
    ["Chest Color", "secret_waypoints.chest_color", color],
    ["Item Color", "secret_waypoints.item_color", color],
    ["Bat Color", "secret_waypoints.bat_color", color],
    [["Essance Color", "Essence Color"], "secret_waypoints.essence_color", color],
    ["Redstone Key Color", "secret_waypoints.redstone_key_color", color],
    ["Lever Color", "secret_waypoints.lever_color", color],
  ]),

  { from: "Dungeon Map", to: "dungeon_map", as: onUnless("Dungeon Map", "Map Enabled", false) },
  ...module("Dungeon Map", [], [
    ["Hide In Boss", "dungeon_map.hide_in_boss"],
    ["Show Extra Info Under Map", "dungeon_map.show_score_footer"],
    ["Show Player Names", "dungeon_map.player_names", as.index(["never", "holding leap", "always"])],
    ["Player Names Class Base", "dungeon_map.class_colored_names"],
    ["Vanilla Head Marker", "dungeon_map.player_heads", as.not],
    ["Map Text Scale", "dungeon_map.room_text_scale", as.num],
    ["Map Checkmark Scale", "dungeon_map.checkmark_scale", as.num],
    ["Player Heads Scale", "dungeon_map.marker_scale", as.num],
    ["Checkmark Style", "dungeon_map.show_checkmarks", as.index([true, false, false, false, false])],
    ["Checkmark Style", "dungeon_map.show_room_labels", as.index([false, true, true, true, true])],
    ["Checkmark Style", "dungeon_map.room_text", as.index([SKIP, "secrets", "name", "name and secrets", "secrets"])],
    ["Map Background Color", "dungeon_map.background_color", color],
    ["Blood Room", "dungeon_map.blood_color", color],
    ["Entrance Room", "dungeon_map.entrance_color", color],
    ["Fairy Room", "dungeon_map.fairy_color", color],
    ["Miniboss Room", "dungeon_map.yellow_color", color],
    ["Normal Room", "dungeon_map.normal_color", color],
    ["Puzzle Room", "dungeon_map.puzzle_color", color],
    ["Trap Room", "dungeon_map.trap_color", color],
    ["Unopened Room", "dungeon_map.unexplored_color", color],
    ["Blood Door", "dungeon_map.blood_door_color", color],
    ["Entrance Door", "dungeon_map.entrance_door_color", color],
    ["Normal Door", "dungeon_map.normal_door_color", color],
    ["Wither Door", "dungeon_map.wither_door_color", color],
  ]),
  ...module("Dungeon Map", [], [
    ["Box Wither Doors", "dungeon_highlights"],
    ["Box Wither Doors", "dungeon_highlights.highlights[Wither and Blood Doors]"],
    tinted(["No Key Color", "No Key Color "], "dungeon_highlights.locked_door_color"),
    tinted(["Has Key Color", "Has Key Color "], "dungeon_highlights.openable_door_color"),
  ], "shared"),
  ...module("Dungeon Map", [], [
    ["Mimic ESP", "mimic_detector"],
    ["Mimic ESP", "mimic_detector.trapped_chests"],
    tinted("Mimic ESP Color", "mimic_detector.trapped_color"),
  ], "shared"),
  ...module("Star Mob ESP", ["dungeon_highlights", "dungeon_highlights.highlights[Starred Mobs and Fels]"], [
    ["Highlight Bats", "dungeon_highlights.highlights[Secret Bats]"],
    tinted("Star Mob Color", "dungeon_highlights.starred_color"),
    tinted("Bat Color", "dungeon_highlights.bat_color"),
  ], "shared"),
  ...module("Door Keys", [], [
    [["Wither Key", "Blood Key"], "dungeon_highlights"],
    ["Wither Key", "dungeon_highlights.highlights[Dropped Keys]", eitherOn("Door Keys", "Blood Key")],
    tinted("Wither Key Color", "dungeon_highlights.key_color"),
    tinted("Blood Key Color", "dungeon_highlights.blood_key_color"),
  ], "shared"),
  replacedWhile("Door Keys", ["Wither Key", "Blood Key"], "dungeon_highlights"),
  ...module("Door ESP", [], [
    ["Blood rush doors", "dungeon_highlights"],
    ["Blood rush doors", "dungeon_highlights.highlights[Wither and Blood Doors]"],
    tinted("No Key Color ", "dungeon_highlights.locked_door_color"),
    tinted("Has Key Color ", "dungeon_highlights.openable_door_color"),
  ], "shared"),
  ...module("Teammate ESP", [], [
    [["Highlight Teammates", "Show Teammate Name"], "dungeon_teammates"],
    ["Highlight Teammates", "dungeon_teammates.class_boxes"],
    ["Show Teammate Name", "dungeon_teammates.class_name_tags"],
    ["Show Teammate Name", "dungeon_teammates.class_prefix"],
  ]),
  replacedWhile("Teammate ESP", ["Highlight Teammates", "Show Teammate Name"], "dungeon_teammates"),

  ...module("Wither Dragons", "m7_dragons", [
    ["Dragon Timer ", "m7_dragons.spawn_timer_3d"],
    ["Dragon Tracer", "m7_dragons.priority_tracer"],
    ["Tracer Width", "m7_dragons.tracer_width", as.num],
    ["Dragon Health", "m7_dragons.dragon_health"],
    ["Send Dragon Time Alive", "m7_dragons.kill_times"],
    ["Send Ice Sprayed", "m7_dragons.ice_spray_alerts"],
    ["Send Arrows Hit", "m7_dragons.arrow_hits"],
  ]),
  ...module("M7 Relics", "king_relics", [
    ["Box Relics", "king_relics.cauldron_waypoints"],
    ["Spawn Timer", "king_relics.relic_spawn_timer"],
    ["Place Timer", "king_relics.relic_pbs"],
  ]),
  ...module("Simon Says", ["device_solvers", "device_solvers.solvers[Simon Says]"], [
    ["Block Wrong Clicks", "device_solvers.simon_block_wrong"],
    tinted("First Color", "device_solvers.next_color"),
    tinted("Second Color", "device_solvers.second_color"),
    tinted("Other Color", "device_solvers.later_color"),
  ], "shared"),
  ...module("Arrow Align", ["device_solvers", "device_solvers.solvers[Arrow Align]"]),
  ...module("I4 Helper", ["device_solvers", "device_solvers.solvers[Arrows Device]"], [
    tinted("Target Color", "device_solvers.arrows_target_color"),
    tinted(["Complate Color", "Complete Color"], "device_solvers.arrows_marked_color"),
  ], "shared"),
  ...module("Terminal Solver", ["terminal_solvers", "terminal_solvers.custom_gui"], [
    tinted(["Generic Solution", "Solution Color"], "terminal_solvers.solution_color"),
    [["Numbers: Show Numbers", "Show Numbers"], "terminal_solvers.order_numbers"],
    ["Terminal Sounds", "terminal_solvers.click_sound"],
    ["Terminal Sounds", "terminal_solvers.complete_sound"],
  ]),
  {
    from: "Terminal Solver",
    to: "terminal_solvers.solved_terminals",
    as: checked("Terminal Solver", [
      ["Red-Green", "Correct Panes"], ["Rubix", "Change Colors"], ["Numbers", "Click in Order"],
      ["Start-With", "Starts With"], ["Colors", "Select All"], ["Melody", "Melody"],
    ]),
  },
  ...sectionRules(TERMINAL_TIME_SECTIONS, "Terminal Solver/Terminal Times", ["solve_times"]),
  ...module("Terminal Titles", ["terminal_progress", "terminal_progress.custom_titles"]),
  ...module("F7 Titles", [], [
    ["Terminal Titles", "terminal_progress"],
    ["Terminal Titles", "terminal_progress.custom_titles"],
  ], "shared"),
  ...module("Terminal ESP", ["terminal_progress", "terminal_progress.inactive_waypoints"], [
    drawnColor("Terminal ESP", "terminal_progress.waypoint_color"),
  ], "shared"),
  { from: "Terminal ESP", to: "terminal_progress.waypoint_kinds", as: as.ifTrue(["terminals"]) },
  ...module("Gate Highlight", ["terminal_progress", "terminal_progress.gate_highlight"], [
    drawnColor("Gate Highlight", "terminal_progress.gate_color"),
  ], "shared"),
  ...module("Melody Alert", ["terminal_times.melody_announce", "terminal_times.melody_progress"], [
    ["Melody Message", "terminal_times.melody_message", as.text],
    ["Melody Message", "terminal_times.melody_33_message", melodyProgress("1/3", "33%")],
    ["Melody Message", "terminal_times.melody_67_message", melodyProgress("2/3", "66%")],
  ]),
  ...sectionRules(TERMINAL_TIME_SECTIONS, "Melody Alert", []),
  ...sectionRules(TERMINAL_TIME_SECTIONS, "Melody Display", ["show_melody_hud"]),

  ...module("Auto Requeue", "auto_requeue", [["Delay", "auto_requeue.delay_sec", as.num]]),
  ...module("Ragnarock", "ragnarock", [
    ["Alert Cancelled", "ragnarock.ragnarock_cancel_alert"],
    ["Strength Gained", "ragnarock.ragnarock_popup"],
  ]),
  ...module("Leap Menu", "spirit_leap", [
    ["Leap Menu", "spirit_leap.vanilla_menu", as.not],
    ["Announce Leap", "spirit_leap.party_chat"],
    ["Leap Message", "spirit_leap.party_message", as.text],
    ["Show Last Door Opener", "spirit_leap.door_opener"],
    ["Leap Order", "spirit_leap.sort", as.index(["class", "alphabetical", "class", "custom", "menu order"])],
    ["Custom Leap Order", "spirit_leap.custom_order", customLeapOrder],
    ["Map Leap", "spirit_leap.map_leap"],
    ["Render Mode", "spirit_leap.map_leap", as.index([false, true, false])],
    ["Slot 1", "spirit_leap.slot_1", leapKey("corners")],
    ["Slot 2", "spirit_leap.slot_2", leapKey("corners")],
    ["Slot 3", "spirit_leap.slot_3", leapKey("corners")],
    ["Slot 4", "spirit_leap.slot_4", leapKey("corners")],
    ["Archer", "spirit_leap.class_archer", leapKey("class")],
    ["Berserk", "spirit_leap.class_berserk", leapKey("class")],
    ["Healer", "spirit_leap.class_healer", leapKey("class")],
    ["Mage", "spirit_leap.class_mage", leapKey("class")],
    ["Tank", "spirit_leap.class_tank", leapKey("class")],
  ]),
  ...module("Mask Timers", "invincibility_hud", [
    ["Dungeons Only", "invincibility_hud.dungeons_only"],
    ["Proc Notification", "invincibility_hud.proc_alert"],
    ["Proc Message", "invincibility_hud.announce_proc_in_party"],
    ["Always Show", "invincibility_hud.hide_when_idle", as.not],
    ["Ready Notification", "invincibility_hud.ready_alert"],
  ]),
  { from: "Spring Boots", to: "dungeon_timer_huds", as: as.whenOn(onUnless("Spring Boots", "Show in HUD", false), true) },
  { from: "Spring Boots", to: "dungeon_timer_huds.spring_boots", as: onUnless("Spring Boots", "Show in HUD", false) },
  turnsOn("Warp Cooldown", "dungeon_timer_huds"),
  ...module("Warp Cooldown", "dungeon_timer_huds.requeue_cooldown"),
  ...module("Mage Beam", "mage_beam", [
    tinted("Primary Color", "mage_beam.beam_color"),
    ["Line Width", "mage_beam.line_width", as.num],
    ["Duration", "mage_beam.duration_ms", as.scale(TICK_MS)],
    ["Fade", "mage_beam.fade"],
    ["Hide Sheep", "mage_beam.hide_sheep"],
  ]),
  turnsOn("Mage Beam", "mage_beam.cancel_beam"),
  ...module("Tac Timer", ["tactical_insertion", "item_cooldowns.tac_timer"], [
    ["Start Waypoint", "tactical_insertion.tac_start_box"],
    drawnColor("Tac Timer", "tactical_insertion.tac_box_color"),
  ]),
  ...module("Salvage Overlay", ["dungeon_item_helpers", "dungeon_item_helpers.salvage_highlight"], [
    tinted(["Hightlight Color", "Highlight Color"], "dungeon_item_helpers.highlight_color"),
  ], "shared"),
  ...module("Party Finder", "party_finder", [["Join Stats", "party_finder.join_stats"]]),
  ...module("Blessing Display", "blessings_hud", [
    ["Power Color", "blessings_hud.power_color", color],
    ["Time Color", "blessings_hud.time_color", color],
    ["Wisdom Color", "blessings_hud.wisdom_color", color],
    ["Red Color", "blessings_hud.life_color", color],
    ["Stone Color", "blessings_hud.stone_color", color],
  ]),
  {
    from: "Blessing Display",
    to: "blessings_hud.shown",
    as: checked("Blessing Display", [
      ["Power Blessing", "Power"], ["Time Blessing", "Time"], ["Wisdom Blessing", "Wisdom"],
      ["Life Blessing", "Life"], ["Stone Blessing", "Stone"],
    ]),
  },
  { from: "Run Splits", to: "run_timer" },
  { from: "Run Splits", to: "run_timer.lines", as: as.ifTrue(["Splits"]), merge: "combine" },
  joined("Run Splits/Show Time Lost", "run_timer.lines", as.ifTrue(["Lag"])),
  ...["Run Splits", "Run Splits/Print Splits"].flatMap((from): Rule[] => [
    { from, to: "run_summary", as: whenSplitsPrinted(true) },
    { from, to: "run_summary.parts", as: whenSplitsPrinted(["Run Time"]), merge: "combine" },
  ]),

  ...module("Class Colors", [], [
    ["Archer Code", "dungeon_class_colors.archer_color", codeColor],
    ["Berserk Code", "dungeon_class_colors.berserk_color", codeColor],
    ["Healer Code", "dungeon_class_colors.healer_color", codeColor],
    ["Mage Code", "dungeon_class_colors.mage_color", codeColor],
    ["Tank Code", "dungeon_class_colors.tank_color", codeColor],
    ["arch", "dungeon_class_colors.archer_color", color],
    ["bers", "dungeon_class_colors.berserk_color", color],
    ["heal", "dungeon_class_colors.healer_color", color],
    ["mage", "dungeon_class_colors.mage_color", color],
    ["tank", "dungeon_class_colors.tank_color", color],
  ]),
  ...module("Click Gui", [], [["Accent Color", "gsm_settings.accent_color", color]]),
  ...module("Chat", [], [["Ctrl Click to Copy", "chat_tools"]]),
  joined("Chat/Ctrl Click to Copy", "chat_tools.copy_ctrl_click"),
  joined(DORMANT + "Chat/Ctrl Click to Copy", "chat_tools.copy_ctrl_click"),
  ...module("Enchant Colors", "enchant_colors", [
    ["Levels as Numbers", "enchant_colors.arabic_levels"],
    ["Bold Max Level", "enchant_colors.bold_perfect"],
    tinted("Max Level Color", "enchant_colors.perfect_color"),
    tinted("High Level Color", "enchant_colors.great_color"),
    tinted("Normal Level Color", "enchant_colors.good_color"),
    tinted("Bad Level Color", "enchant_colors.poor_color"),
  ]),
  ...module("Gyro Helper", "gyrokinetic_wand", [
    ["Draw Sucking Range", "gyrokinetic_wand.gyro_preview"],
    ["Ring Color", "gyrokinetic_wand.gyro_ready_color", color],
  ]),
  ...module("Party Helper", [], [
    ["Party Commands", "party_commands"],
    ["Enabled Commands/!dt", "party_commands.downtime"],
    ["Enabled Commands/!ping", "party_commands.ping"],
    ["Enabled Commands/!fps", "party_commands.fps"],
    ["Enabled Commands/!coords", "party_commands.coordinates"],
  ]),
  ...module("Protect Item", "item_protection", [
    ["Protect Key", "item_protection.protect_key", noammKey],
    ["Protect Starred", "item_protection.protect_starred"],
    ["Protect Recombobulated", "item_protection.protect_recombobulated"],
  ], "shared"),
  ...module("No Item Place", ["item_protection", "item_protection.block_skyblock_skulls"]),
  ...module("Slot Binding", "slot_binding", [
    ["Binding key", "slot_binding.bind_key", noammKey],
    tinted("Border Color", "slot_binding.bound_color"),
  ]),
  ...module("Wardrobe Keybinds", "wardrobe_keybinds", [
    ["Prevent Unequip", "wardrobe_keybinds.prevent_unequip"],
    ...WARDROBE_SLOTS.map((slot): Entry => [`Wardrobe Slot ${slot}`, `wardrobe_keybinds.equip_${slot}`, slotKey("Wardrobe Keybinds")]),
  ]),
  ...module("Loadout Keybinds", "wardrobe_keybinds", LOADOUT_SLOTS.map((slot): Entry => [
    `Loadout Slot ${slot}`, `wardrobe_keybinds.equip_${slot}`, loadoutKey(slot),
  ])),
  ...module("Storage Overlay", "storage_overlay", [
    ["Columns", "storage_overlay.columns", as.num],
    ["Retain Scroll", "storage_overlay.keep_scroll"],
  ]),
  ...module("Command Shortcuts", "command_aliases"),
  ...module("Warp Shortcuts", "shortcuts.warp_commands"),
  ...module("Sound Manager", "sound_blocker"),
  { from: SOUND_VOLUMES, to: "sound_blocker.sounds", as: soundRules },
  ...module("Trevor Helper", [], [
    [["Cooldown Timer", "Animal ESP"], "trapper_helpers"],
    ["Animal ESP", "trapper_helpers.highlight_animal"],
    ["Animal ESP", "trapper_helpers.rarity_colors", as.ifTrue(true)],
  ], "shared"),

  ...module("Etherwarp Overlay", "teleport_overlay"),
  ...module("Etherwarp", [], [["Etherwarp Overlay", "teleport_overlay"]]),
  ...["Etherwarp Overlay", "Etherwarp"].flatMap((name) => module(name, [], [
    ["Mode", "teleport_overlay.box_style", as.index(["Outline", "Filled", "Both"])],
    ["Line Width", "teleport_overlay.line_width", as.num],
    ["Show Fail", "teleport_overlay.hide_invalid", as.not],
    ["Full Block", "teleport_overlay.use_block_shape", as.not],
    ["Fill Color", "teleport_overlay.fill_alpha", alphaShare(100)],
    tinted("Outline Color", "teleport_overlay.color"),
    fillOnlyColor(name, "Fill Color", "teleport_overlay.color"),
    tinted("Invalid Outline Color ", "teleport_overlay.fail_color"),
    fillOnlyColor(name, "Invalid Fill Color ", "teleport_overlay.fail_color"),
  ])),
  ...module("Etherwarp Sound", "teleport_overlay.custom_sound"),
  ...module("Etherwarp", [], [
    ["Etherwarp Sound", "teleport_overlay.custom_sound", onUnless("Etherwarp", "Etherwarp Overlay", false)],
  ], "shared"),
  ...["Etherwarp Sound", "Etherwarp"].flatMap((name) => module(name, [], [
    ["Sound", "teleport_overlay.sound_id", as.text],
    ["Volume", "teleport_overlay.sound_volume", as.num],
    ["Pitch", "teleport_overlay.sound_pitch", as.num],
  ])),

  turnsOn("Arrow Fix", "client_tweaks"),
  joined("Arrow Fix", "client_tweaks.arrow_fix"),
  ...module("Block Overlay", "block_overlay", [
    ["Mode", "block_overlay.style", as.index(["outline", "filled", "both"])],
    ["Fill Color", "block_overlay.fill_color", color],
    tinted("Outline Color", "block_overlay.stroke_color"),
    ["Line Width", "block_overlay.line_width", as.num],
  ]),
  ...module("Box3D", "glow_boxes", [
    ["Mode", "glow_boxes.fill", as.index([false, true, true])],
    ["Line Width", "glow_boxes.line_width", as.num],
    ["Fill Opacity", "glow_boxes.fill_opacity", as.scale(PERCENT)],
  ]),
  ...module("Camera", [], [
    ["Full Bright", "fullbright"],
    ["Disable Front Camera", "client_tweaks.skip_front_camera"],
    ["Camera Distance", "client_tweaks.third_person_distance", onlyWhen("Camera", "Custom Camera Distance", true, as.num)],
    [["Hide Fire Overlay", "Hide Water Overlay", "Hide Block Overlay", "Disable Blindness", "Disable Nausea"], "no_render"],
    ["Hide Fire Overlay", "no_render.overlays[Fire]"],
    ["Hide Water Overlay", "no_render.overlays[Underwater]"],
    ["Hide Block Overlay", "no_render.overlays[In Wall]"],
    ["Disable Blindness", "no_render.overlays[Blindness]"],
    ["Disable Blindness", "no_render.overlays[Darkness]"],
    ["Disable Nausea", "no_render.overlays[Nausea and Portal Wobble]"],
  ], "shared"),
  joined("Camera", "client_tweaks.camera", offWithModule),
  ...["Camera/Disable Front Camera", "Camera/Custom Camera Distance"].flatMap((cameraTweak): Rule[] => [
    { from: cameraTweak, to: "client_tweaks", as: as.ifTrue(true), when: ["Camera"] },
    joined(cameraTweak, "client_tweaks.camera", undefined, ["Camera"]),
  ]),
  ...module("Render Optimizer", [], [
    [["Hide Falling Blocks", "Hide Lightning Bolts", "Hide Dead Mobs", "Hide XP Orbs", "Hide Fire On Entities"], "no_render"],
    ["Hide Falling Blocks", "no_render.world[Falling Blocks]"],
    ["Hide Lightning Bolts", "no_render.world[Lightning]"],
    ["Hide Dead Mobs", "no_render.world[Dying Mobs]"],
    ["Hide XP Orbs", "no_render.world[Exp Orbs]"],
    ["Hide Fire On Entities", "no_render.world[Fire on Entities]"],
    ["Hide Non Star Mob's Nametag", "dungeon_cleanup.hide_non_star_nametags"],
  ], "shared"),
  turnsOn("Render Optimizer/Hide Non Star Mob's Nametag", "dungeon_cleanup"),
  ...module("Hide Recipe Book", ["no_render", "no_render.menus[Recipe Book Button]"]),
  ...module("Tweaks", [], [
    [["Hide Recipe Book", "Hide Hotbar Tooltips"], "no_render"],
    ["Hide Recipe Book", "no_render.menus[Recipe Book Button]"],
    ["Hide Hotbar Tooltips", "no_render.overlays[Held Item Name]"],
  ], "shared"),
  ...module("Inventory Search", "container_search", [
    ["Search Lore", "container_search.search_lore"],
    tinted("Highlight Color", "container_search.match_color"),
  ]),
  { from: "Time Changer", to: "client_tweaks", as: as.whenOn(timeOverridden, true) },
  joined("Time Changer", "client_tweaks.time_override", timeOverridden),
  ...module("Time Changer", [], [
    ["Time", "client_tweaks.preset", as.index(["day", "noon", "sunset", "night", "midnight", "dawn", SKIP, "custom"])],
    ["Custom Time", "client_tweaks.custom_ticks", as.num],
  ]),
  ...module("Scrollable Tooltip", ["input_tweaks", "input_tweaks.scroll_tooltips"], [
    ["Tooltip Scale", "input_tweaks.tooltip_scale", as.scale(PERCENT)],
  ], "shared"),
  ...module("No Cursor Reset", ["input_tweaks", "input_tweaks.save_cursor"]),
  ...module("Item Tooltip", [], [
    ["Scrollable Tooltips", "input_tweaks"],
    ["Scrollable Tooltips", "input_tweaks.scroll_tooltips"],
    ["Tooltip Scale", "input_tweaks.tooltip_scale", as.scale(PERCENT)],
    ["Item Prices", "item_value_tooltip"],
    ["NPC Sell Price", "item_value_tooltip.npc_sell_price"],
    ["Item Quality", "dungeon_item_helpers.quality_tooltip"],
  ], "shared"),
  replacedWhile("Item Tooltip", ["Scrollable Tooltips"], "input_tweaks"),
  replacedWhile("Item Tooltip", ["Item Prices"], "item_value_tooltip"),
  replacedWhile("Item Tooltip", ["Item Quality"], "dungeon_item_helpers.quality_tooltip"),
  ...module("Item Overlays", [], [
    ["Cake Numbers", "item_badges.minion_and_cake", as.ifTrue(true)],
    ["Enchanted Book Abbreviation", "item_badges.book_initials"],
    ["Enchanted Book Level", "item_badges.book_tier"],
  ], "shared"),
  replacedWhile("Item Overlays", ["Cake Numbers", "Enchanted Book Abbreviation", "Enchanted Book Level"], "item_badges"),
  ...module("Item Rarity", "item_rarity", [
    ["Draw on Hotbar", "item_rarity.hotbar"],
    ["Rarity Opacity", "item_rarity.opacity", as.scale(PERCENT)],
    ["Rarity Style", "item_rarity.border", as.index([false, true, true, false])],
  ]),
  ...module("Item Rarity", [], [["Show Item Quality", "dungeon_item_helpers.quality_tooltip"]], "shared"),
  ...module("Animations", "viewmodel", [
    ["Item Scale", "viewmodel.scale", (v) => (typeof v === "number" ? Math.round((1 + v) * 100) / 100 : SKIP)],
    ["X", "viewmodel.offset_x", as.num],
    ["Y", "viewmodel.offset_y", as.num],
    ["Z", "viewmodel.offset_z", as.num],
    ["Rotation X", "viewmodel.rotate_x", as.num],
    ["Rotation Y", "viewmodel.rotate_y", as.num],
    ["Rotation Z", "viewmodel.rotate_z", as.num],
    ["swingX", "viewmodel.swing_x", as.num],
    ["swingY", "viewmodel.swing_y", as.num],
    ["swingZ", "viewmodel.swing_z", as.num],
    ["Swing Speed", "viewmodel.swing_speed", (v) => (typeof v === "number" ? Math.round(Math.exp(v) * 100) / 100 : SKIP)],
    ["Ignore Haste", "viewmodel.ignore_haste"],
    ["Disable hand movement", "viewmodel.no_hand_sway"],
  ]),
  ...module("Lava To Water", "lava_replacement", [
    ["Color Tint", "lava_replacement.tint"],
    ["Tint Color", "lava_replacement.tint_color", color],
    ["Hide fog", "lava_replacement.hide_lava_fog"],
  ]),
  { from: "Lava To Water", to: "lava_replacement.islands", as: as.ifTrue(["crimson isle", "kuudra", "dungeons"]) },
  { from: "Damage Splash", to: "compact_damage", as: onUnless("Damage Splash", "Hide Damage Nametag", true) },

  ...module("Freeze Display", ["system_info_hud", "system_info_hud.show_server_tps"]),
  ...module("Tps Display", ["system_info_hud", "system_info_hud.show_server_tps"]),
  ...module("Fps Display", ["system_info_hud", "system_info_hud.show_fps"]),
  ...module("Clock Display", ["system_info_hud", "system_info_hud.show_clock"]),
  ...module("Cps Display", ["system_info_hud", "system_info_hud.show_cps"]),
  ...module("Info Display", [], [
    [INFO_LINES, "system_info_hud"],
    ["FPS Display", "system_info_hud.show_fps"],
    ["Ping Display", "system_info_hud.show_ping"],
    ["CPS Display", "system_info_hud.show_cps"],
    ["Clock Display", "system_info_hud.show_clock"],
    ["12 Hour Clock", "system_info_hud.clock_format", as.ifTrue("12 hour", "24 hour")],
    ["TPS Display", "system_info_hud.show_server_tps"],
  ], "shared"),
  ...["Freeze Display", "Tps Display", "Fps Display", "Clock Display", "Cps Display"].flatMap((display) =>
    sectionRules(SYSTEM_INFO_SECTIONS, display, [])),
  ...sectionRules(SYSTEM_INFO_SECTIONS, "Info Display", [], whileAnyOn("Info Display", INFO_LINES)),
  ...module("Pet Display", [], [
    ["Pet Display", "pet_hud"],
    ["Display Options/Pet Level", "pet_hud.show_level"],
  ]),
  ...module("Pet Display", [], [["Highlight Active pet", "pet_extras.active_highlight"]], "shared"),
  ...ACTION_BAR_STATS.flatMap((stat) => sectionRules(STATUS_BAR_SECTIONS, `Player HUD/Elements/${stat}`, ["bars[Stats Text]"]))
    .map((rule) => ({ ...rule, when: ["Player HUD"] })),
  ...ACTION_BAR_STATS.map((stat) =>
    joined(`Player HUD/Hide from Actionbar/${stat}`, "status_bars.hide[Action Bar Stats]", hiddenWhileShownAsHud, ["Player HUD"])),
  turnsOn("Arrow Poison", "quiver_hud"),
  ...module("Arrow Poison", "quiver_hud.arrow_poison"),
  ...module("Scoreboard", "custom_scoreboard", [
    ["Background Opacity", "custom_scoreboard.background", (v) => (typeof v === "number" ? v > 0 : SKIP)],
    ["Background Opacity", "custom_scoreboard.background_color", (v) =>
      typeof v === "number" ? argb(v * PERCENT * 255, SCOREBOARD_SHADE, SCOREBOARD_SHADE, SCOREBOARD_SHADE) : SKIP],
  ]),
];

type Spot = { x: number; y: number; scale: number };
type HudShape = "corner" | "centered" | "scoreboard";

const REFERENCE_SCREEN = { width: 960, height: 540 };
const UNTOUCHED_SPOTS: Spot[] = [{ x: 0, y: 0, scale: 1 }, { x: 20, y: 20, scale: 1 }];
const SCOREBOARD_GAP = 5;
const SEARCH_BAR_RAISE = 41;
const NOAMM_MAP_SIDE = 128;

function spotOf(value: unknown): Spot | undefined {
  if (!isObject(value) || !finite(value.x) || !finite(value.y)) return undefined;
  return { x: value.x, y: value.y, scale: finite(value.scale) && value.scale > 0 ? value.scale : 1 };
}

const sameSpot = (a: Spot, b: Spot) =>
  Math.abs(a.x - b.x) < 0.01 && Math.abs(a.y - b.y) < 0.01 && Math.abs(a.scale - b.scale) < 0.01;

function placed(shape: HudShape, untouched: Spot[] = [], sizeRatio = 1): Convert {
  const defaults = [...UNTOUCHED_SPOTS, ...untouched];
  return (value, _, context) => {
    const spot = spotOf(value);
    if (!spot || defaults.some((d) => sameSpot(spot, d))) return SKIP;
    const screen = context.screen;
    const unit = Math.min(screen.width / REFERENCE_SCREEN.width, screen.height / REFERENCE_SCREEN.height);
    const scale = spot.scale * unit * sizeRatio;
    if (shape === "centered") return hud.at(spot.x * unit - screen.width / 2, spot.y * unit, scale, "TOP_CENTER");
    if (shape === "scoreboard") {
      const rightEdge = (spot.x - SCOREBOARD_GAP * spot.scale) * unit;
      return hud.at(rightEdge - screen.width, spot.y * unit - screen.height / 2, scale, "CENTER_RIGHT");
    }
    return hud.at(spot.x * unit, spot.y * unit, scale);
  };
}

function position(names: string | string[], to: string, shape: HudShape = "corner", untouched: Spot[] = [], sizeRatio = 1): Rule[] {
  return [names].flat().map((name) => ({ from: HUD + name, to, as: placed(shape, untouched, sizeRatio) }));
}

const gsmMapSide = gsmSetting("dungeon_map.map_size")?.default;
const mapSizeRatio = finite(gsmMapSide) && gsmMapSide > 0 ? NOAMM_MAP_SIDE / gsmMapSide : 1;
const screenMiddle = REFERENCE_SCREEN.width / 2;

const hudRules: Rule[] = [
  ...position("Dungeon Map", "dungeon_map.map_hud", "corner", [], mapSizeRatio),
  ...position("ScoreCalculator", "dungeon_score.position"),
  ...position("Secret Hud", "room_info.room_info_hud"),
  ...position("Quiz Timer", "dungeon_puzzles.quiz_timer_hud", "centered", [{ x: 20, y: 20, scale: 3 }]),
  ...position("Tick Timers", "floor_boss_solvers.boss_timer_hud", "centered"),
  ...position("BloodCamp-MoveTimer", "blood_camp.watcher_hud", "centered"),
  ...position("Dragon Spawn Timer", "m7_dragons.dragon_hud", "centered", [
    { x: screenMiddle, y: REFERENCE_SCREEN.height * 0.4, scale: 3 },
  ]),
  ...position("Relic Spawn Timer", "king_relics.relic_hud", "centered"),
  ...position("Melody Display", "terminal_times.melody_hud", "centered"),
  ...position("Mask Timers", "invincibility_hud.hud"),
  ...position("Spring Boots Display", "dungeon_timer_huds.spring_hud"),
  ...position("Spring Boots HUD", "dungeon_timer_huds.spring_hud", "centered"),
  ...position("WarpCooldown", "dungeon_timer_huds.requeue_hud"),
  ...position("BlessingDisplay", "blessings_hud.hud"),
  ...position("Run Splits", "run_timer.hud"),
  ...position("Inventory Search", "container_search.bar", "centered", [
    { x: screenMiddle, y: REFERENCE_SCREEN.height - SEARCH_BAR_RAISE, scale: 1 },
  ]),
  ...position("ClockDisplay", "system_info_hud.system_hud"),
  ...position("CPS Display", "system_info_hud.system_hud", "centered"),
  ...position(["PingDisplay", "FpsDisplay"], "system_info_hud.system_hud"),
  ...position(["PetDisplay", "Pet Display"], "pet_hud.hud"),
  ...position("Arrow Poison", "quiver_hud.poison_hud"),
  ...position("Scoreboard", "custom_scoreboard.hud", "scoreboard", [{ x: 200, y: 200, scale: 1 }]),
  ...position("Trevor Helper - Cooldown timer", "trapper_helpers.trapper_hud"),
];

function shortcutsFrom(values: SourceValues): PortableShortcut[] {
  const shortcuts: PortableShortcut[] = [];
  for (const [path, command] of values) {
    if (path.startsWith(SHORTCUT) && typeof command === "string") shortcuts.push({ alias: path.slice(SHORTCUT.length), command });
  }
  return shortcuts;
}

export const noamm: Source = {
  id: "noamm",
  label: "NoammAddons",
  where: "config/NoammAddons/config.json, commandShortcuts.json and noammaddons_sounds.json",
  read,
  rules: [...rules, ...hudRules].map((rule) => ({ ...rule, from: lower(rule.from), when: rule.when?.map(lower) })),
  portable: (values) => ({ shortcuts: shortcutsFrom(values) }),
  ignoresUnmapped: (path) => path.startsWith(DORMANT) || path.startsWith("comp test/") || path === ALWAYS_ON_IN_GSM,
};
