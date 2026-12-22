import catalogueJson from "./gsm-catalogue.json" with { type: "json" };
import { buildSetups, mergePortable, type PortableData, type SetupId, type SetupSummary } from "./setups.ts";

export type GsmSetting = {
  id: string;
  name: string;
  kind: "toggle" | "slider" | "dropdown" | "color" | "keybind" | "text" | "multi" | "hud";
  group?: string;
  description?: string;
  default?: unknown;
  range?: [number, number];
  step?: number;
  options?: string[];
  alpha?: boolean;
  local?: boolean;
};

export type GsmFeature = {
  id: string;
  name: string;
  description: string;
  category: string;
  defaultEnabled: boolean;
  toggleable: boolean;
  settings: GsmSetting[];
};

const catalogue = catalogueJson as unknown as { features: GsmFeature[] };
export const gsmFeatures = new Map(catalogue.features.map((f) => [f.id, f]));

export function gsmSetting(target: string): GsmSetting | undefined {
  const [featureId, settingId] = target.split(".", 2);
  return gsmFeatures.get(featureId)?.settings.find((s) => s.id === settingId);
}

export type SourceId =
  | "skyhanni" | "skyblocker" | "odin" | "noamm" | "nofrills" | "firmament" | "skyocean" | "feesh" | "sba" | "sbo";

export type SourceValues = Map<string, unknown>;
export type SourceFile = { path: string; json: unknown };
export type Reading = { values: SourceValues; version?: string };

export type Screen = { width: number; height: number };
export const DEFAULT_SCREEN: Screen = { width: 960, height: 540 };
export const DEFAULT_GUI_SCALE = 2;
export type Context = { readonly screen: Screen; readonly guiScale: number };

export const SKIP: unique symbol = Symbol("skip");

export class Refusal {
  readonly reason: string;
  constructor(reason: string) {
    this.reason = reason;
  }
}

export type Convert = (value: unknown, source: SourceValues, context: Context) => unknown;

export type Rule = {
  from: string;
  to: string;
  as?: Convert;
  when?: string[];
  merge?: "combine";
};

export type Source = {
  id: SourceId;
  label: string;
  where: string;
  read(file: SourceFile): Reading | undefined;
  rules: Rule[];
  portable?(values: SourceValues, context: Context): PortableData;
  ignoresUnmapped?(path: string): boolean;
};

export type UploadedFile = { path: string; text: string };
export type FileStatus = { path: string; source?: Source; version?: string; refused?: string };
export type Input = { source: Source; values: SourceValues };

export function parseLenient(text: string): unknown {
  const clean = text.charCodeAt(0) === 0xfeff ? text.slice(1) : text;
  try {
    return JSON.parse(clean);
  } catch {
    return JSON.parse(stripJsonComments(clean));
  }
}

function stripJsonComments(text: string): string {
  let out = "";
  let i = 0;
  while (i < text.length) {
    const c = text[i];
    const n = text[i + 1];
    if (c === '"') {
      const start = i++;
      while (i < text.length && text[i] !== '"') i += text[i] === "\\" ? 2 : 1;
      out += text.slice(start, ++i);
    } else if (c === "/" && n === "/") {
      while (i < text.length && text[i] !== "\n") i++;
    } else if (c === "/" && n === "*") {
      const end = text.indexOf("*/", i + 2);
      i = end < 0 ? text.length : end + 2;
    } else if (c === ",") {
      let j = i + 1;
      while (j < text.length && /\s/.test(text[j])) j++;
      if (text[j] !== "}" && text[j] !== "]") out += c;
      i++;
    } else {
      out += c;
      i++;
    }
  }
  return out;
}

export function fileName(path: string): string {
  return path.replace(/\\/g, "/").split("/").pop()!.toLowerCase();
}

export function pathEndsWith(path: string, tail: string): boolean {
  const clean = "/" + path.replace(/\\/g, "/").toLowerCase();
  return clean.endsWith("/" + tail.toLowerCase());
}

export function isObject(v: unknown): v is Record<string, unknown> {
  return !!v && typeof v === "object" && !Array.isArray(v);
}

export function flattenObject(
  root: Record<string, unknown>, whole: (v: Record<string, unknown>) => boolean = () => false, prefix = "",
): SourceValues {
  const out: SourceValues = new Map();
  const walk = (value: unknown, path: string) => {
    if (isObject(value) && !(path !== prefix && whole(value))) {
      for (const [k, v] of Object.entries(value)) walk(v, path ? `${path}.${k}` : k);
    } else out.set(path, value);
  };
  walk(root, prefix);
  return out;
}

function looksLikeGsmConfig(json: unknown): boolean {
  if (!isObject(json)) return false;
  return json.format === "gsm-config" || (typeof json.v === "number" && isObject(json.config)) ||
    Object.keys(json).some((k) => gsmFeatures.has(k) && isObject(json[k]));
}

export function readFiles(sources: Source[], files: UploadedFile[]): { statuses: FileStatus[]; inputs: Input[] } {
  const statuses: FileStatus[] = [];
  const merged = new Map<SourceId, Input>();
  for (const file of files) {
    let json: unknown;
    try {
      json = parseLenient(file.text);
    } catch {
      statuses.push({ path: file.path, refused: "that file is not json" });
      continue;
    }
    let hit: { source: Source; reading: Reading } | undefined;
    for (const source of sources) {
      const reading = source.read({ path: file.path, json });
      if (reading) {
        hit = { source, reading };
        break;
      }
    }
    if (!hit) {
      statuses.push({ path: file.path, refused: looksLikeGsmConfig(json) ? "that is already a gsm config" : "couldnt tell which mod this file is from" });
      continue;
    }
    statuses.push({ path: file.path, source: hit.source, version: hit.reading.version || undefined });
    const input = merged.get(hit.source.id);
    if (input) for (const [k, v] of hit.reading.values) input.values.set(k, v);
    else merged.set(hit.source.id, { source: hit.source, values: new Map(hit.reading.values) });
  }
  return { statuses, inputs: [...merged.values()] };
}

export type Applied = { mod: SourceId; from: string; to: string; value: unknown };
export type Problem = { mod: SourceId; from: string; to: string; reason: string };

export type Result = {
  config: Record<string, Record<string, unknown>>;
  setups: Record<string, unknown>;
  setupSummary: SetupSummary[];
  applied: Applied[];
  problems: Problem[];
  unmapped: { mod: SourceId; path: string }[];
  screenUsed: boolean;
};

class TrackedValues extends Map<string, unknown> {
  readonly seen = new Set<string>();

  override get(key: string): unknown {
    this.seen.add(key);
    return super.get(key);
  }

  override has(key: string): boolean {
    this.seen.add(key);
    return super.has(key);
  }
}

export type ConvertOptions = { screen?: Screen; guiScale?: number };

const SETUP_FEATURES: [section: SetupId, feature: string][] = [
  ["shortcuts", "command_aliases"],
  ["hotkeys", "command_hotkeys"],
  ["inventory-buttons", "inventory_buttons"],
  ["waypoint-groups", "waypoints"],
];

export function convert(inputs: Input[], options: ConvertOptions = {}): Result {
  const settings = new Map<string, Map<string, unknown>>();
  const enabled = new Map<string, boolean>();
  const applied: Applied[] = [];
  const problems: Problem[] = [];
  const unmapped: Result["unmapped"] = [];
  let portable: PortableData = {};
  let screenUsed = false;
  const screen = options.screen ?? DEFAULT_SCREEN;
  const guiScale = options.guiScale ?? DEFAULT_GUI_SCALE;
  const context: Context = {
    get screen() {
      screenUsed = true;
      return screen;
    },
    get guiScale() {
      screenUsed = true;
      return guiScale;
    },
  };

  const sharedTargets = new Set(inputs.flatMap(({ source }) => source.rules).filter((rule) => rule.merge === "combine").map((rule) => rule.to));
  for (const { source, values: plain } of inputs) {
    const mod = source.id;
    const values = new TrackedValues(plain);
    for (const rule of source.rules) {
      if (!values.has(rule.from)) continue;
      if (rule.when?.some((p) => !truthy(values.get(p)))) continue;
      const raw = values.get(rule.from);
      const value = rule.as ? rule.as(raw, values, context) : raw;
      if (value === SKIP || value === undefined) continue;
      if (value instanceof Refusal) {
        problems.push({ mod, from: rule.from, to: rule.to, reason: value.reason });
        continue;
      }

      const { featureId, settingId, entry } = ruleTarget(rule.to);
      const feature = gsmFeatures.get(featureId);
      if (!feature) {
        problems.push({ mod, from: rule.from, to: rule.to, reason: "gsm has no such feature" });
        continue;
      }
      if (settingId === undefined) {
        if (typeof value !== "boolean") {
          problems.push({ mod, from: rule.from, to: rule.to, reason: "feature switch needs true or false" });
          continue;
        }
        if (!feature.toggleable) continue;
        enabled.set(featureId, (enabled.get(featureId) ?? false) || value);
        applied.push({ mod, from: rule.from, to: rule.to, value });
        continue;
      }
      const setting = feature.settings.find((s) => s.id === settingId);
      if (!setting) {
        problems.push({ mod, from: rule.from, to: rule.to, reason: "gsm has no such setting" });
        continue;
      }
      if (setting.local) continue;
      const checked = entry === undefined ? check(setting, value) : checkEntry(setting, entry, value);
      if (typeof checked === "string") {
        problems.push({ mod, from: rule.from, to: rule.to, reason: checked });
        continue;
      }
      let record = settings.get(featureId);
      if (!record) settings.set(featureId, (record = new Map()));
      const key = entry === undefined ? settingId : `${settingId}[${entry}]`;
      record.set(key, sharedTargets.has(rule.to) ? combined(record.get(key), checked.value) : checked.value);
      applied.push({ mod, from: rule.from, to: rule.to, value: checked.value });
    }
    if (source.portable) portable = mergePortable(portable, source.portable(values, context));
    for (const [path, value] of plain) {
      if (value === true && !values.seen.has(path) && !source.ignoresUnmapped?.(path)) unmapped.push({ mod, path });
    }
  }

  const built = buildSetups(portable);
  for (const [section, feature] of SETUP_FEATURES) {
    if (section in built.setups && !enabled.has(feature)) enabled.set(feature, true);
  }

  for (const [featureId, record] of settings) foldEntries(featureId, record);
  const config: Result["config"] = {};
  const ids = new Set([...settings.keys(), ...enabled.keys()]);
  for (const id of [...ids].sort()) {
    const record: Record<string, unknown> = {};
    const on = enabled.get(id);
    if (on !== undefined) record.enabled = on;
    for (const [k, v] of [...(settings.get(id) ?? new Map())].sort(([a], [b]) => a.localeCompare(b))) record[k] = v;
    config[id] = record;
  }
  return { config, setups: built.setups, setupSummary: built.summary, applied, problems, unmapped, screenUsed };
}

const ENTRY_TARGET = /^([^.[\]]+)\.([^.[\]]+)\[([^[\]]+)\]$/;

export function ruleTarget(to: string): { featureId: string; settingId?: string; entry?: string } {
  const entry = to.match(ENTRY_TARGET);
  if (entry) return { featureId: entry[1], settingId: entry[2], entry: entry[3] };
  const [featureId, settingId] = to.split(".", 2);
  return { featureId, settingId };
}

function checkEntry(s: GsmSetting, entry: string, value: unknown): { value: unknown } | string {
  if (s.kind !== "multi" || !s.options?.includes(entry)) return `gsm has no entry "${entry}"`;
  return typeof value === "boolean" ? { value } : "needs true or false";
}

function foldEntries(featureId: string, record: Map<string, unknown>) {
  const picks = new Map<string, Map<string, boolean>>();
  for (const [key, value] of record) {
    const entry = ruleTarget(`${featureId}.${key}`).entry;
    if (entry === undefined) continue;
    const settingId = key.slice(0, key.indexOf("["));
    if (!picks.has(settingId)) picks.set(settingId, new Map());
    picks.get(settingId)!.set(entry, value === true);
    record.delete(key);
  }
  for (const [settingId, chosen] of picks) {
    const setting = gsmSetting(`${featureId}.${settingId}`)!;
    const base = record.get(settingId) ?? setting.default;
    const listed = Array.isArray(base) ? base : [];
    record.set(settingId, setting.options!.filter((option) => chosen.get(option) ?? listed.includes(option)));
  }
}

function combined(earlier: unknown, value: unknown): unknown {
  if (Array.isArray(earlier) && Array.isArray(value)) return [...new Set([...earlier, ...value])];
  return earlier === true && value === false ? earlier : value;
}

function truthy(v: unknown) {
  return v === true || (typeof v === "number" && v !== 0) || (typeof v === "string" && v !== "" && v !== "false");
}

function check(s: GsmSetting, value: unknown): { value: unknown } | string {
  switch (s.kind) {
    case "toggle":
      return typeof value === "boolean" ? { value } : "needs true or false";
    case "slider": {
      if (typeof value !== "number" || !Number.isFinite(value)) return "needs a number";
      const range = s.range;
      let v = value;
      if (range) v = Math.min(range[1], Math.max(range[0], v));
      const step = typeof s.step === "number" && s.step > 0 ? s.step : 0;
      if (step && range) v = Math.min(range[1], range[0] + Math.round((v - range[0]) / step) * step);
      return { value: Math.round(v * 1e9) / 1e9 };
    }
    case "dropdown": {
      if (typeof value !== "string") return "needs a choice";
      const hit = (s.options ?? []).find((o) => o.toLowerCase() === value.toLowerCase());
      return hit ? { value: hit } : `gsm has no choice "${value}"`;
    }
    case "multi": {
      if (!Array.isArray(value) || !value.every((x) => typeof x === "string")) return "needs a list";
      const options = s.options ?? [];
      const picked = (value as string[])
        .map((x) => options.find((o) => o.toLowerCase() === x.toLowerCase()))
        .filter((x): x is string => x !== undefined);
      return { value: [...new Set(picked)] };
    }
    case "color": {
      if (typeof value !== "number" || !Number.isInteger(value)) return "needs a color";
      return { value: s.alpha ? value | 0 : value & 0xffffff };
    }
    case "keybind": {
      if (typeof value !== "string") return "needs a key";
      if (value === "" || value === "key.keyboard.unknown") return { value: "" };
      return /^(key\.keyboard\.|key\.mouse\.)[a-z0-9._]+$/.test(value) ? { value } : `"${value}" is not a key gsm knows`;
    }
    case "text":
      return typeof value === "string" ? { value } : "needs text";
    case "hud":
      return checkHud(value);
  }
}

export const HUD_ANCHORS = [
  "TOP_LEFT", "TOP_CENTER", "TOP_RIGHT", "CENTER_LEFT", "CENTER", "CENTER_RIGHT", "BOTTOM_LEFT", "BOTTOM_CENTER", "BOTTOM_RIGHT",
] as const;
export type HudAnchor = (typeof HUD_ANCHORS)[number];

export type HudValue = { x: number; y: number; scale: number; anchor: HudAnchor };

export const HUD_SCALE_MIN = 0.5;
export const HUD_SCALE_MAX = 3;

const round2 = (n: number) => Math.round(n * 100) / 100 + 0;

function checkHud(value: unknown): { value: unknown } | string {
  if (!value || typeof value !== "object") return "needs a position";
  const { x, y, scale, anchor } = value as Partial<HudValue>;
  if (typeof x !== "number" || typeof y !== "number" || !Number.isFinite(x) || !Number.isFinite(y)) return "needs a position";
  if (typeof scale !== "number" || !Number.isFinite(scale) || scale <= 0) return "needs a scale";
  const a = anchor ?? "TOP_LEFT";
  if (!HUD_ANCHORS.includes(a)) return `gsm has no anchor "${String(a)}"`;
  const out: Record<string, unknown> = {};
  const rx = round2(x), ry = round2(y), rs = round2(Math.min(HUD_SCALE_MAX, Math.max(HUD_SCALE_MIN, scale)));
  if (rx !== 0) out.x = rx;
  if (ry !== 0) out.y = ry;
  if (rs !== 1) out.scale = rs;
  if (a !== "TOP_LEFT") out.anchor = a;
  return { value: out };
}

export function hudText(value: unknown): string {
  const o = (value && typeof value === "object" ? value : {}) as Record<string, unknown>;
  const anchor = typeof o.anchor === "string" ? o.anchor : "TOP_LEFT";
  const where = anchor === "CENTER" ? "center" : anchor.toLowerCase().replace("_", " ");
  return `x ${o.x ?? 0}, y ${o.y ?? 0}, ${where}, scale ${o.scale ?? 1}`;
}

export const finite = (v: unknown): v is number => typeof v === "number" && Number.isFinite(v);

export type HudBox = { left: number; top: number; width: number; height: number };

function anchorZone(center: number, extent: number): 0 | 1 | 2 {
  return center < extent * 0.47 ? 0 : center > extent * 0.53 ? 2 : 1;
}

export const hud = {
  at(x: number, y: number, scale = 1, anchor: HudAnchor = "TOP_LEFT"): HudValue {
    return { x, y, scale: finite(scale) && scale > 0 ? scale : 1, anchor };
  },
  fromFraction(fx: number, fy: number, scale: number, screen: Screen): HudValue {
    return hud.at(fx * screen.width, fy * screen.height, scale);
  },
  fromBox(box: HudBox, scale: number, screen: Screen): HudValue {
    const column = anchorZone(box.left + box.width / 2, screen.width);
    const row = anchorZone(box.top + box.height / 2, screen.height);
    const anchor = `${["TOP", "CENTER", "BOTTOM"][row]}_${["LEFT", "CENTER", "RIGHT"][column]}`.replace("CENTER_CENTER", "CENTER") as HudAnchor;
    return hud.at(
      box.left - (screen.width - box.width) * (column / 2),
      box.top - (screen.height - box.height) * (row / 2),
      scale,
      anchor,
    );
  },
  unlessAt(x: number, y: number, scale: number, read: Convert): Convert {
    return (v, src, context) => {
      if (isObject(v) && v.x === x && v.y === y && (finite(v.scale) ? v.scale : 1) === scale) return SKIP;
      return read(v, src, context);
    };
  },
};

const clamp255 = (n: number) => Math.max(0, Math.min(255, Math.round(n)));
export const argb = (a: number, r: number, g: number, b: number) =>
  ((clamp255(a) << 24) | (clamp255(r) << 16) | (clamp255(g) << 8) | clamp255(b)) | 0;

export function pick(table: [path: string, option: string][], on: (v: unknown) => boolean = (v) => v === true): Convert {
  return (_, src) => table.filter(([p]) => src.has(p) && on(src.get(p))).map(([, o]) => o);
}

export const as = {
  same: ((v) => v) as Convert,
  not: ((v) => (typeof v === "boolean" ? !v : SKIP)) as Convert,
  bool: ((v) => (typeof v === "boolean" ? v : SKIP)) as Convert,
  num: ((v) => (typeof v === "number" ? v : typeof v === "string" && v.trim() !== "" && !isNaN(+v) ? +v : SKIP)) as Convert,
  scale: (k: number): Convert => (v) => (typeof v === "number" ? v * k : SKIP),
  text: ((v) => (typeof v === "string" ? v : SKIP)) as Convert,
  map: (table: Record<string, unknown>): Convert => (v) => {
    const key = String(v);
    const hit = Object.keys(table).find((k) => k.toLowerCase() === key.toLowerCase());
    return hit === undefined ? SKIP : table[hit];
  },
  index: (options: unknown[]): Convert => (v) =>
    typeof v === "number" && Number.isInteger(v) && v >= 0 && v < options.length ? options[v] : SKIP,
  ifTrue: (yes: unknown, no: unknown = SKIP): Convert => (v) => (v === true ? yes : v === false ? no : SKIP),
  whenOn: (read: Convert, value: unknown): Convert => (v, src, context) => (read(v, src, context) === true ? value : SKIP),
  hexColor: (order: "rgba" | "argb"): Convert => (v) => {
    if (typeof v !== "string") return SKIP;
    const m = v.match(/^#?([0-9a-f]{6}|[0-9a-f]{8})$/i);
    if (!m) return SKIP;
    const digits = m[1].length === 6 ? `ff${m[1]}` : order === "rgba" ? m[1].slice(6) + m[1].slice(0, 6) : m[1];
    return parseInt(digits, 16) | 0;
  },
  intColor: ((v) => {
    if (typeof v === "number" && Number.isInteger(v)) return v | 0;
    if (isObject(v) && typeof v.value === "number") return v.value | 0;
    if (typeof v === "string") {
      const m = v.match(/^#?([0-9a-f]{6}|[0-9a-f]{8})$/i);
      if (m) return (m[1].length === 6 ? 0xff000000 | parseInt(m[1], 16) : parseInt(m[1], 16)) | 0;
    }
    return SKIP;
  }) as Convert,
  opaqueColor: ((v) => (typeof v === "number" && Number.isInteger(v) ? (v | 0xff000000) | 0 : SKIP)) as Convert,
  key: ((v) => {
    if (typeof v === "string") return v.toLowerCase();
    if (typeof v === "number") return keyName(v) ?? SKIP;
    return SKIP;
  }) as Convert,
};

export function defaultWith(target: string, entries: string[], read: Convert = as.bool): Convert {
  return (v, src, context) => {
    const defaults = gsmSetting(target)?.default;
    return Array.isArray(defaults) && read(v, src, context) === true ? [...defaults, ...entries] : SKIP;
  };
}

export type SectionSwitches = { feature: string; switches: string[] };

export function sectionRules(
  sections: SectionSwitches, from: string, on: string[], read: Convert = as.bool, others: Convert = as.whenOn(read, false),
): Rule[] {
  return [
    { from, to: sections.feature, as: as.whenOn(read, true) },
    ...sections.switches.map((id): Rule => ({
      from,
      to: `${sections.feature}.${id}`,
      as: on.includes(id) ? read : others,
      merge: "combine",
    })),
  ];
}

export const PEST_SECTIONS: SectionSwitches = {
  feature: "pests",
  switches: [
    "show[Pests HUD]", "alerts[Pest Spawn]", "alerts[High Pest Count]", "alerts[Crop Fever]", "alerts[Coin Rain Overlay]",
    "show[Highlight Pests]", "show[Stereo Harmony Helper]", "show[Infested Plot Borders]", "show[Infested Plot Waypoints]",
    "show[Vacuum Trail Waypoint]",
  ],
};
export const SACK_SECTIONS: SectionSwitches = { feature: "sacks", switches: ["display", "chat_items"] };
export const PLOT_SECTIONS: SectionSwitches = { feature: "plots", switches: ["parts[Plot Map]", "parts[Plot Border]"] };
export const STATUS_BAR_SECTIONS: SectionSwitches = {
  feature: "status_bars",
  switches: [
    "bars[Health]", "bars[Mana]", "bars[Defense]", "bars[Experience]", "bars[Speed]", "bars[Air]", "bars[Stats Text]",
    "hide[Hearts]", "hide[Hunger]", "hide[Armor]", "hide[Air]", "hide[Experience]", "hide[Action Bar Stats]",
  ],
};
export const SYSTEM_INFO_SECTIONS: SectionSwitches = {
  feature: "system_info_hud",
  switches: ["show_fps", "show_ping", "show_tps", "show_server_tps", "show_cps", "show_coords", "show_facing", "show_clock"],
};
export const FISHING_TRACKER_SECTIONS: SectionSwitches = {
  feature: "fishing_tracker",
  switches: ["parts[Catches Since]", "parts[Sea Creatures]", "parts[Efficiency]", "parts[Personal Bests]"],
};
export const FISHING_EXTRA_SECTIONS: SectionSwitches = {
  feature: "fishing_extras",
  switches: [
    "extras[Lava Bobber Fix]", "extras[Bobbin' Time]", "extras[Frozen Blaze]", "extras[Ink and Rain]", "extras[Lotus Atoll]",
    "extras[Shuriken Mobs]", "extras[Fished Item Names]", "extras[Sulphur Skitter]", "extras[Thunder Sparks]",
  ],
};
export const CHAT_TOOL_SECTIONS: SectionSwitches = { feature: "chat_tools", switches: ["copy_right_click", "copy_ctrl_click", "image_preview"] };

const GLFW_NAMES: Record<number, string> = {
  32: "space", 39: "apostrophe", 44: "comma", 45: "minus", 46: "period", 47: "slash", 59: "semicolon", 61: "equal",
  91: "left.bracket", 92: "backslash", 93: "right.bracket", 96: "grave.accent", 161: "world.1", 162: "world.2",
  256: "escape", 257: "enter", 258: "tab", 259: "backspace", 260: "insert", 261: "delete", 262: "right", 263: "left",
  264: "down", 265: "up", 266: "page.up", 267: "page.down", 268: "home", 269: "end", 280: "caps.lock", 281: "scroll.lock",
  282: "num.lock", 283: "print.screen", 284: "pause", 330: "keypad.decimal", 331: "keypad.divide", 332: "keypad.multiply",
  333: "keypad.subtract", 334: "keypad.add", 335: "keypad.enter", 336: "keypad.equal", 340: "left.shift", 341: "left.control",
  342: "left.alt", 343: "left.win", 344: "right.shift", 345: "right.control", 346: "right.alt", 347: "right.win", 348: "menu",
};

const MOUSE_NAMES = ["left", "right", "middle"];

export function keyName(glfwKey: number): string | undefined {
  if (!Number.isInteger(glfwKey)) return undefined;
  if (glfwKey <= 0) return glfwKey === 0 || glfwKey === -1 ? "key.keyboard.unknown" : undefined;
  if (glfwKey >= 48 && glfwKey <= 57) return `key.keyboard.${glfwKey - 48}`;
  if (glfwKey >= 65 && glfwKey <= 90) return `key.keyboard.${String.fromCharCode(glfwKey + 32)}`;
  if (glfwKey >= 290 && glfwKey <= 314) return `key.keyboard.f${glfwKey - 289}`;
  if (glfwKey >= 320 && glfwKey <= 329) return `key.keyboard.keypad.${glfwKey - 320}`;
  const name = GLFW_NAMES[glfwKey];
  return name ? `key.keyboard.${name}` : undefined;
}

export function mouseName(button: number): string | undefined {
  if (!Number.isInteger(button) || button < 0 || button > 7) return undefined;
  return `key.mouse.${MOUSE_NAMES[button] ?? button + 1}`;
}
