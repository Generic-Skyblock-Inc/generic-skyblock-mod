import {
  argb, as, defaultWith, fileName, finite, flattenObject, hud, isObject, pathEndsWith, PEST_SECTIONS, pick, PLOT_SECTIONS, sectionRules, SKIP,
  type Convert, type HudAnchor, type Rule, type Source, type SourceValues,
} from "../engine.ts";
import type { PortableData, PortableHotkey, PortableInventoryButton, PortableShortcut, PortableWaypointGroup } from "../setups.ts";

// Skyblocker keeps config/skyblocker.json, every field written out (defaults too), enums by name.
// Paths are the dotted json paths. Its keybinds live in Minecraft's options.txt, so none carry over.

const color = as.intColor;
const filtered: Convert = (v) => (v === "PASS" ? false : typeof v === "string" ? true : SKIP);
const notOff: Convert = (v) => (v === "OFF" ? false : typeof v === "string" ? true : SKIP);

const positionFromFields = (yPath: string, scalePath: string, sizeRatio = 1): Convert => (x, src) => {
  const y = src.get(yPath), scale = src.get(scalePath);
  if (!finite(x) || !finite(y)) return SKIP;
  return hud.at(x, y, (finite(scale) ? scale : 1) * sizeRatio);
};

const r = (from: string, to: string, convert?: Convert, when?: string[]): Rule => ({ from, to, as: convert, when });
const joined = (from: string, to: string, convert?: Convert): Rule => ({ from, to, as: convert, merge: "combine" });
const section = (from: string, feature: string, toggle: string): Rule[] =>
  [r(from, feature, as.ifTrue(true)), joined(from, `${feature}.${toggle}`)];
const runSplits = (from: string, read: Convert = as.bool): Rule[] => [
  joined(from, "run_timer.lines", as.whenOn(read, ["Splits"])),
  r(from, "run_summary", as.whenOn(read, true)),
  joined(from, "run_summary.parts", as.whenOn(read, ["Run Time"])),
];

const switches = (src: SourceValues, paths: string[]): boolean[] =>
  paths.map((p) => src.get(p)).filter((v): v is boolean => typeof v === "boolean");
const allOn = (...paths: string[]): Convert => (_, src) => {
  const found = switches(src, paths);
  return found.length === paths.length ? found.every(Boolean) : SKIP;
};
const anyOn = (...paths: string[]): Convert => (_, src) => {
  const found = switches(src, paths);
  return found.length ? found.some(Boolean) : SKIP;
};
const unlessOff = (path: string): Convert => (v, src) =>
  typeof v === "boolean" ? v && src.get(path) !== false : SKIP;
const whenAllAgree = (...paths: string[]): Convert => (_, src) => {
  const found = switches(src, paths);
  return found.length === paths.length && found.every((v) => v === found[0]) ? found[0] : SKIP;
};
const replacing = (placeholder: string, value: string): Convert => (v) =>
  typeof v === "string" ? v.replaceAll(placeholder, value) : SKIP;

const KILL_MESSAGES = ["dungeons.mimicMessage.sendMimicMessage", "dungeons.princeMessage.sendPrinceMessage"];
const LIVID_HIGHLIGHTS = ["dungeons.livid.enableLividColorGlow", "dungeons.livid.enableLividColorBoundingBox"];
const STARRED_MOB_HIGHLIGHTS = ["dungeons.starredMobGlow", "dungeons.starredMobBoundingBoxes"];
const SCORE_MESSAGES = ["dungeons.dungeonScore.enableDungeonScore270Message", "dungeons.dungeonScore.enableDungeonScore300Message"];
const SCORE_SOUNDS = ["dungeons.dungeonScore.enableDungeonScore270Sound", "dungeons.dungeonScore.enableDungeonScore300Sound"];
const scoreAlert = (score: 270 | 300): Rule[] => {
  const parts = ["Title", "Message", "Sound"].map((part) => `dungeons.dungeonScore.enableDungeonScore${score}${part}`);
  return parts.map((from) => r(from, score === 300 ? "dungeon_score.alert_s_plus" : "dungeon_score.alert_s", anyOn(...parts)));
};
const VOIDGLOOM_HELPERS = [
  "slayers.endermanSlayer.enableYangGlyphsNotification", "slayers.endermanSlayer.highlightBeacons",
  "slayers.endermanSlayer.highlightNukekubiHeads",
];
const SLOT_TEXT_MODE = "uiAndVisuals.slotText.slotTextMode";
const shownSlotText = (...ids: string[]): Convert => (mode, src) => {
  const shown = ids.map((id) => src.get(`uiAndVisuals.slotText.textEnabled.${id}`) !== false);
  return mode === "DISABLED" ? SKIP : shown.includes(true);
};
const slotText = (to: string, ...ids: string[]): Rule => r(SLOT_TEXT_MODE, to, shownSlotText(...ids));
const QUICK_QUANTITY_SLOTS = [1, 2, 3].map((slot) => `uiAndVisuals.bazaarQuickQuantities.slot${slot}Quantity`);
const quickQuantities: Convert = (_, src) => {
  const amounts = QUICK_QUANTITY_SLOTS.map((p) => src.get(p));
  return amounts.every((amount) => Number.isInteger(amount) && (amount as number) > 0) ? amounts.join(", ") : SKIP;
};
const FULL_FLAME_HEIGHT = 100;
const loweredFlames: Convert = (height) => (finite(height) ? height < FULL_FLAME_HEIGHT : SKIP);
const storageColumns: Convert = (perRow) => (finite(perRow) && perRow > 0 ? perRow : SKIP);
const FANCY_AUCTION_HOUSE = "uiAndVisuals.fancyAuctionHouse.enabled";
const SECRET_WAYPOINTS = "dungeons.secretWaypoints.enableSecretWaypoints";
const ALWAYS_SHOWN_WAYPOINT_TYPES = ["Secret", "Etherwarp", "Move", "Look", "Block", "None"];
const CUSTOM_WAYPOINT_TYPES: [path: string, option: string][] = [
  ["dungeons.secretWaypoints.enableAotvWaypoints", "AOTV"],
  ["dungeons.secretWaypoints.enablePearlWaypoints", "Pearl"],
  ["dungeons.secretWaypoints.enableSuperboomWaypoints", "Superboom"],
  ["dungeons.secretWaypoints.enableStonkWaypoints", "Stonk"],
  ["dungeons.secretWaypoints.enableEntranceWaypoints", "Entrance"],
  ["dungeons.secretWaypoints.enablePrinceWaypoints", "Prince"],
  ["dungeons.secretWaypoints.enableDefaultWaypoints", "Normal"],
];
const shownWaypointTypes: Convert = (_, src) => [
  ...ALWAYS_SHOWN_WAYPOINT_TYPES,
  ...CUSTOM_WAYPOINT_TYPES.filter(([p]) => src.has(p) && src.get(p) === true).map(([, o]) => o),
];
const eventReminder = (event: string) => `eventNotifications.events.${event}.enabled`;
const DARK_AUCTION_REMINDER = eventReminder("Dark Auction");
const JACOB_CONTEST_REMINDER = eventReminder("Jacob's Farming Contest");
const OTHER_EVENT_REMINDERS: [path: string, option: string][] = [
  ["New Year Celebration", "New Year Celebration"],
  ["Spooky Festival", "Spooky Festival"],
  ["Season of Jerry", "Season of Jerry"],
  ["Traveling Zoo", "Traveling Zoo"],
  ["Cult of the Fallen Star", "Cult of the Fallen Star"],
  ["Bonus Fishing Festival", "Fishing Festival"],
  ["Bonus Mining Fiesta", "Mining Fiesta"],
  ["Election Booth Opens", "Election Booth Opens"],
  ["Mayor Election", "Election Booth Opens"],
  ["Election Over!", "Election Over"],
  ["Harvest Feast Begins", "Harvest Feast"],
  ["Harvest Feast", "Harvest Feast"],
  ["Hoppity's Hunt Begins", "Hoppity's Hunt"],
  ["Hoppity's Hunt", "Hoppity's Hunt"],
  ["Jerry's Workshop Opens", "Jerry's Workshop"],
  ["Jerry's Workshop", "Jerry's Workshop"],
  ["Mayor Jerry", "Mayor Jerry"],
  ["Year of the Pig Begins", "Year of the Pig"],
].map(([event, option]) => [eventReminder(event), option]);
const RARE_DROP_EFFECTS = [
  "general.specialEffects.rareDropEffects",
  "general.specialEffects.rareDungeonDropEffects",
  "general.specialEffects.rareDyeDropEffects",
  "general.specialEffects.trophyDropEffects",
];
const reminderOn: Convert = (v, src) =>
  typeof v === "boolean" ? v && src.get("eventNotifications.criterion") !== "NONE" : SKIP;

const SKYBLOCKER_MAP_PIXELS = 128;
const MILLIS_PER_TICK = 50;
const GSM_MAP_PIXELS = 136;
const SKYBLOCKER_CRYSTALS_MAP_PIXELS = 62;
const GSM_CRYSTALS_MAP_PIXELS = 64;

const RENAMED_PATHS: [before: string, after: string][] = [
  ["foraging.galatea", "foraging.moongladeMarsh"],
  ["hunting.huntingMobs", "hunting.moongladeMobs"],
  ["mining.enablePickobulusHelper", "mining.pickobulusHelper.enablePickobulusHelper"],
  ["farming.garden.pestHighlighter", "farming.pestHighlighter.enabled"],
  ["farming.garden.vinylHighlighter", "farming.pestHighlighter.vinylHighlighter"],
  ["farming.garden.enableStereoHarmonyHelperForContest", "farming.pestHighlighter.enableStereoHarmonyHelperForContest"],
  ["farming.garden.lockMouseGroundOnly", "farming.mouseLock.lockMouseGroundOnly"],
  ["farming.garden.gardenPlotsWidget", "farming.plotsWidget.enabled"],
  ["farming.visitorHelper.visitorHelper", "farming.visitorHelper.enabled"],
  ["farming.visitorHelper.visitorHelperGardenOnly", "farming.visitorHelper.showInGardenOnly"],
];

function withCurrentPaths(values: SourceValues): SourceValues {
  const out: SourceValues = new Map();
  for (const [path, value] of values) {
    const renamed = RENAMED_PATHS.find(([before]) => path === before || path.startsWith(`${before}.`));
    const current = renamed ? renamed[1] + path.slice(renamed[0].length) : path;
    if (!renamed || !values.has(current)) out.set(current, value);
  }
  return out;
}

type Point = { h: number; v: number };
type WidgetPlacement = { location: string; anchoredTo?: string; from: Point; own: Point; x: number; y: number; scale: number; options: Record<string, unknown> };
type InitialPlacement = { from: Point; own: Point; x: number; y: number };
type HudWidget = {
  id: string;
  hud?: string;
  locations?: string[];
  initial?: InitialPlacement;
  sizeRatio?: (src: SourceValues) => number;
  shownAs?: string[];
  enables?: string[];
  options?: Record<string, string[]>;
};

const TOP_LEFT: Point = { h: 0, v: 0 };
const NEW_WIDGET_PLACEMENT: InitialPlacement = { from: TOP_LEFT, own: TOP_LEFT, x: 5, y: 5 };
const HORIZONTAL: Record<string, number> = { LEFT: 0, CENTER: 0.5, RIGHT: 1 };
const VERTICAL: Record<string, number> = { TOP: 0, CENTER: 0.5, BOTTOM: 1 };
const FORAGING_ISLANDS = ["foraging_2", "foraging_3"];

const crystalsMapRatio = (src: SourceValues) => {
  const scaling = src.get("mining.crystalsHud.mapScaling");
  return (finite(scaling) && scaling > 0 ? scaling : 1) * SKYBLOCKER_CRYSTALS_MAP_PIXELS / GSM_CRYSTALS_MAP_PIXELS;
};

const HUD_WIDGETS: HudWidget[] = [
  { id: "hud_slayer", hud: "slayer.slayer", locations: ["combat_1", "combat_3", "crimson_isle", "foraging_1", "hub", "rift"] },
  {
    id: "hud_end", hud: "zealots_and_nodes.end_hud", locations: ["combat_3"], shownAs: ["zealots_and_nodes"],
    options: { zealot_kills: ["zealots_and_nodes.zealot_counter"], protector_location: ["zealots_and_nodes.protector_tracker"] },
  },
  {
    id: "hud_crystals", hud: "crystal_hollows.crystals_map", locations: ["crystal_hollows"], sizeRatio: crystalsMapRatio,
    initial: { from: { h: 1, v: 0 }, own: { h: 1, v: 0 }, x: -5, y: -5 }, enables: ["crystal_hollows"],
  },
  {
    id: "hud_fishing", hud: "barn_timer.timer",
    options: { creature_counter: ["barn_timer"], fishing_timer: ["bobber_timer", "bobber_timer.bobber_timer"] },
  },
  { id: "hud_lasso", hud: "lasso_timer.lasso_hud", locations: FORAGING_ISLANDS, shownAs: ["lasso_timer"] },
  {
    id: "hud_treeprogress", hud: "tree_progress.tree_progress_hud", locations: FORAGING_ISLANDS,
    shownAs: ["tree_progress.tree_progress"], enables: ["tree_progress"],
  },
  {
    id: "sweep_details", hud: "tree_progress.sweep_details_hud", locations: [...FORAGING_ISLANDS, "foraging_1", "garden", "hub"],
    shownAs: ["tree_progress.sweep_details"], enables: ["tree_progress"],
  },
  { id: "powder_mining_tracker", hud: "powder_session.powder_hud", locations: ["crystal_hollows"], shownAs: ["powder_session"] },
  {
    id: "dungeon_splits", hud: "run_timer.hud", locations: ["dungeon"], shownAs: ["run_timer"],
    initial: { from: { h: 0, v: 0.5 }, own: { h: 0, v: 0.5 }, x: 5, y: 0 },
  },
  { id: "terminal_hud", hud: "terminal_progress.terminal_progress", locations: ["dungeon"] },
  { id: "item_pickup", hud: "item_pickup_log.hud", shownAs: ["item_pickup_log"] },
  {
    id: "commissions", hud: "commission_waypoints.commissions", locations: ["crystal_hollows", "mineshaft", "mining_3"],
    shownAs: ["commission_waypoints", "commission_waypoints.show_commissions"],
    initial: { from: { h: 0, v: 1 }, own: TOP_LEFT, x: 5, y: 5 },
  },
  { id: "composter", locations: ["garden"], shownAs: [] },
  { id: "dungeon_buffs", hud: "blessings_hud.hud", locations: ["dungeon"], shownAs: ["blessings_hud"] },
  { id: "active_effects", hud: "effect_timers.hud", shownAs: ["effect_timers"] },
  {
    id: "dungeon_deaths", hud: "dungeon_teammates.death_hud", locations: ["dungeon"],
    shownAs: ["dungeon_teammates.death_counter"], enables: ["dungeon_teammates"],
  },
  { id: "pet", hud: "pet_hud.hud", enables: ["pet_hud"] },
  { id: "forges", hud: "forge.forge_hud", enables: ["forge"] },
  { id: "crop_milestones", hud: "crop_milestones.crop_milestone", locations: ["garden"], enables: ["crop_milestones"] },
  { id: "dungeon_puzzles", hud: "puzzle_timers.puzzle_hud", locations: ["dungeon"], enables: ["puzzle_timers"] },
];

const LEGACY_WIDGET_IDS: Record<string, string> = {
  sweepDetails: "sweep_details", "Lasso HUD": "hud_lasso", "Dungeon Splits": "dungeon_splits", "Item Pickup": "item_pickup",
};
const LEGACY_HUD_LAYER_IDS = ["sweep_details", "powder_mining_tracker", "dungeon_splits", "item_pickup"];

const currentWidgetId = (id: string) => LEGACY_WIDGET_IDS[id] ?? id;

function pointOf(value: unknown): Point | undefined {
  if (!isObject(value)) return undefined;
  const h = HORIZONTAL[String(value.h)], v = VERTICAL[String(value.v)];
  return h === undefined || v === undefined ? undefined : { h, v };
}

function placementOf(location: string, rule: Record<string, unknown>, options: Record<string, unknown>): WidgetPlacement | undefined {
  const from = pointOf(rule.parent_anchor), own = pointOf(rule.this_anchor);
  if (!from || !own || !finite(rule.relative_x) || !finite(rule.relative_y)) return undefined;
  const anchoredTo = typeof rule.parent === "string" && rule.parent !== "screen" ? currentWidgetId(rule.parent) : undefined;
  const scale = finite(options.scale) && options.scale > 0 ? options.scale : 1;
  return { location, anchoredTo, from, own, x: rule.relative_x, y: rule.relative_y, scale, options };
}

function currentHudLayer(location: string, screen: unknown): Map<string, WidgetPlacement | undefined> {
  const layer = new Map<string, WidgetPlacement | undefined>();
  const widgets = isObject(screen) && isObject(screen.hud) ? screen.hud.widgets : undefined;
  if (!isObject(widgets)) return layer;
  for (const [id, widget] of Object.entries(widgets)) {
    const shown = isObject(widget) && isObject(widget.config) && isObject(widget.position);
    layer.set(id, shown ? placementOf(location, widget.position as Record<string, unknown>, widget.config as Record<string, unknown>) : undefined);
  }
  return layer;
}

function legacyHudLayer(location: string, widgets: unknown): Map<string, WidgetPlacement | undefined> {
  const layer = new Map<string, WidgetPlacement | undefined>();
  if (!isObject(widgets)) return layer;
  for (const [legacyId, rule] of Object.entries(widgets)) {
    if (!isObject(rule)) continue;
    const id = currentWidgetId(legacyId);
    const onHud = rule.layer === "HUD" ||
      (rule.layer !== "MAIN_TAB" && rule.layer !== "SECONDARY_TAB" && (id.includes("hud") || LEGACY_HUD_LAYER_IDS.includes(id)));
    if (onHud) layer.set(id, placementOf(location, rule, {}));
  }
  return layer;
}

function readHudWidgets(json: unknown): SourceValues | undefined {
  if (!isObject(json)) return undefined;
  const current = isObject(json.configs);
  const screens = current ? json.configs : json.positions;
  if (!isObject(screens)) return undefined;

  const placements = new Map<string, WidgetPlacement[]>();
  for (const [location, screen] of Object.entries(screens)) {
    const layer = current ? currentHudLayer(location, screen) : legacyHudLayer(location, screen);
    for (const [id, placement] of layer) {
      if (!placement) continue;
      const anchoredTo = placement.anchoredTo !== undefined && layer.has(placement.anchoredTo) ? placement.anchoredTo : undefined;
      placements.set(id, [...(placements.get(id) ?? []), { ...placement, anchoredTo }]);
    }
  }

  const values: SourceValues = new Map();
  for (const [id, placed] of placements) values.set(`hudWidgets.${id}`, placed);
  if (!current) return values;

  for (const [id] of placements) if (!HUD_WIDGETS.some((w) => w.id === id)) values.set(`hudWidgets.${id}.shown`, true);
  for (const widget of HUD_WIDGETS) {
    const shownIn = inOwnLocations(widget, placements.get(widget.id) ?? []);
    if (widget.shownAs || widget.enables) values.set(`hudWidgets.${widget.id}.shown`, shownIn.length > 0);
    for (const option of Object.keys(widget.options ?? {})) {
      values.set(`hudWidgets.${widget.id}.${option}`, shownIn.some((p) => p.options[option] !== false));
    }
  }
  return values;
}

const inOwnLocations = (widget: HudWidget, placed: WidgetPlacement[]) =>
  placed.filter((p) => !widget.locations || widget.locations.includes(p.location));

const samePoint = (a: Point, b: Point) => a.h === b.h && a.v === b.v;
const isInitial = (p: WidgetPlacement, initial: InitialPlacement) =>
  samePoint(p.from, initial.from) && samePoint(p.own, initial.own) && p.x === initial.x && p.y === initial.y;

function mostUsedPlacement(placed: WidgetPlacement[]): WidgetPlacement | undefined {
  const groups = new Map<string, WidgetPlacement[]>();
  for (const p of placed) {
    const key = JSON.stringify([p.from, p.own, p.x, p.y, p.scale]);
    groups.set(key, [...(groups.get(key) ?? []), p]);
  }
  const firstLocation = (group: WidgetPlacement[]) => group.map((p) => p.location).sort()[0];
  return [...groups.values()]
    .sort((a, b) => b.length - a.length || firstLocation(a).localeCompare(firstLocation(b)))[0]?.[0];
}

const ANCHOR_ROWS = ["TOP", "CENTER", "BOTTOM"];
const ANCHOR_COLUMNS = ["LEFT", "CENTER", "RIGHT"];
const anchorAt = (point: Point) =>
  `${ANCHOR_ROWS[point.v * 2]}_${ANCHOR_COLUMNS[point.h * 2]}`.replace("CENTER_CENTER", "CENTER") as HudAnchor;

const widgetPosition = (widget: HudWidget): Convert => (placed, src, context) => {
  if (!Array.isArray(placed)) return SKIP;
  const moved = inOwnLocations(widget, placed as WidgetPlacement[]).filter((p) =>
    p.anchoredTo === undefined && !isInitial(p, NEW_WIDGET_PLACEMENT) && !(widget.initial && isInitial(p, widget.initial)));
  const chosen = mostUsedPlacement(moved);
  if (!chosen) return SKIP;
  const percent = src.get("uiAndVisuals.tabHud.tabHudScale");
  const hudScale = finite(percent) && percent > 0 ? percent / 100 : 1;
  const acrossX = chosen.from.h - chosen.own.h, acrossY = chosen.from.v - chosen.own.v;
  return hud.at(
    chosen.x * hudScale + (acrossX === 0 ? 0 : acrossX * context.screen.width),
    chosen.y * hudScale + (acrossY === 0 ? 0 : acrossY * context.screen.height),
    hudScale * chosen.scale * (widget.sizeRatio?.(src) ?? 1),
    anchorAt(chosen.own),
  );
};

const hudWidgetRules: Rule[] = HUD_WIDGETS.flatMap((widget) => [
  ...(widget.hud ? [r(`hudWidgets.${widget.id}`, widget.hud, widgetPosition(widget))] : []),
  ...(widget.shownAs ?? []).map((to) => r(`hudWidgets.${widget.id}.shown`, to)),
  ...(widget.enables ?? []).map((to) => r(`hudWidgets.${widget.id}.shown`, to, as.ifTrue(true))),
  ...Object.entries(widget.options ?? {}).flatMap(([option, targets]) => targets.map((to) => r(`hudWidgets.${widget.id}.${option}`, to))),
]);

const shownByMainConfig = (widget: string, flag = "shown"): Convert => (shown, src) =>
  src.has(`hudWidgets.${widget}.${flag}`) || typeof shown !== "boolean" ? SKIP : shown;

const QUICK_NAV = "quickNav.enableQuickNav";
const QUICK_NAV_BUTTONS = 14;
const QUICK_NAV_PER_ROW = 7;
const QUICK_NAV_SIZE = 22;
const QUICK_NAV_PITCH = 25;
const QUICK_NAV_EDGE = 2;
const ITEM_ID = new RegExp("^[a-z0-9_.:-]+$");

function quickNavButton(values: SourceValues, index: number): PortableInventoryButton[] {
  const button = `quickNav.button${index + 1}`;
  const command = values.get(`${button}.clickEvent`), item = values.get(`${button}.itemData.item`);
  if (values.get(`${button}.render`) === false || typeof command !== "string" || typeof item !== "string") return [];
  const icon = item.trim().toLowerCase().replace("minecraft:", "");
  const sent = command.trim();
  if (!sent.startsWith("/") || sent.length < 2 || !ITEM_ID.test(icon)) return [];
  const top = index < QUICK_NAV_PER_ROW;
  return [{
    x: QUICK_NAV_EDGE + (index % QUICK_NAV_PER_ROW) * QUICK_NAV_PITCH,
    y: top ? -QUICK_NAV_SIZE - QUICK_NAV_EDGE : QUICK_NAV_EDGE,
    anchor: top ? "TOP_LEFT" : "BOTTOM_LEFT",
    icon,
    command: sent,
    size: QUICK_NAV_SIZE,
  }];
}

function quickNavButtons(values: SourceValues): PortableInventoryButton[] {
  const buttons = Array.from({ length: QUICK_NAV_BUTTONS }, (_, index) => quickNavButton(values, index)).flat();
  return values.get(QUICK_NAV) === true ? buttons : [];
}

type ChatRuleSlots = {
  filters: { pattern: string; replacement: string }[];
  alerts: { pattern: string; regex: boolean; title: string; sound: boolean }[];
};
const GSM_CHAT_RULE_SLOTS = 3;
const REGEX_SPECIAL = new RegExp("[\\\\^$.|?*+()\\[\\]{}]", "g");
const GROUP_REFERENCE = new RegExp("[$\\\\]");

const appliesEverywhere = (locations: unknown) =>
  locations === "" || (Array.isArray(locations) && locations.every((l) => l === "unknown"));

function chatRuleSlots(rules: unknown): ChatRuleSlots {
  const slots: ChatRuleSlots = { filters: [], alerts: [] };
  if (!Array.isArray(rules)) return slots;
  for (const rule of rules) {
    if (!isObject(rule) || rule.enabled !== true || rule.includeFormatting === true || !appliesEverywhere(rule.locations)) continue;
    const filter = rule.filter;
    if (typeof filter !== "string" || filter.trim() === "") continue;
    const ignoreCase = rule.ignoreCase === true, isRegex = rule.regex === true, partial = rule.partialMatch === true;
    const body = isRegex ? (ignoreCase ? filter.toLowerCase() : filter) : filter.replace(REGEX_SPECIAL, "\\$&");
    const pattern = (ignoreCase ? "(?i)" : "") + (partial ? body : `^(?:${body})$`);
    const usable = (text: unknown): text is string =>
      typeof text === "string" && text.trim() !== "" && !GROUP_REFERENCE.test(text);

    if (rule.hideOriginalMessage === true) slots.filters.push({ pattern, replacement: "" });
    else if (usable(rule.chatMessage)) slots.filters.push({ pattern, replacement: rule.chatMessage });

    const announced = isObject(rule.announcementMessage) ? rule.announcementMessage.message : undefined;
    if (!usable(announced)) continue;
    const plain = !isRegex && partial && ignoreCase && filter === filter.trim();
    slots.alerts.push({ pattern: plain ? filter : pattern, regex: !plain, title: announced, sound: rule.customSound != null });
  }
  return slots;
}

const chatFilterSlot = (index: number, field: "pattern" | "replacement"): Convert => (rules) =>
  chatRuleSlots(rules).filters[index]?.[field] ?? SKIP;
const chatAlertSlot = (index: number, field: "pattern" | "regex" | "title" | "sound"): Convert => (rules) =>
  chatRuleSlots(rules).alerts[index]?.[field] ?? SKIP;

const anyChatRuleSlots: Convert = (rules) => {
  const slots = chatRuleSlots(rules);
  return slots.filters.length + slots.alerts.length > 0 ? true : SKIP;
};

const chatRuleRules: Rule[] = [
  r("chatRules", "chat_ruleset", anyChatRuleSlots),
  joined("chatRules", "chat_ruleset.notifications", anyChatRuleSlots),
  joined("chatRules", "chat_ruleset.message_rules", anyChatRuleSlots),
  ...Array.from({ length: GSM_CHAT_RULE_SLOTS }, (_, i) => [
    r("chatRules", `chat_ruleset.rule_${i + 1}_pattern`, chatFilterSlot(i, "pattern")),
    r("chatRules", `chat_ruleset.rule_${i + 1}_replacement`, chatFilterSlot(i, "replacement")),
    r("chatRules", `chat_ruleset.notify_${i + 1}_pattern`, chatAlertSlot(i, "pattern")),
    r("chatRules", `chat_ruleset.notify_${i + 1}_regex`, chatAlertSlot(i, "regex")),
    r("chatRules", `chat_ruleset.notify_${i + 1}_title`, chatAlertSlot(i, "title")),
    r("chatRules", `chat_ruleset.notify_${i + 1}_sound`, chatAlertSlot(i, "sound")),
  ]).flat(),
];

const STANDALONE_SWITCHES: [feature: string, paths: string[]][] = [
  ["floor_boss_solvers", ["dungeons.theProfessor.floor3GuardianHealthDisplay", ...LIVID_HIGHLIGHTS, "dungeons.livid.enableLividColorTitle"]],
  ["terminal_progress", ["dungeons.goldor.enableGoldorWaypoints"]],
  ["mimic_detector", ["dungeons.batMessage.sendBatMessage"]],
  ["dungeon_highlights", ["dungeons.doorHighlight.enableDoorHighlight", ...STARRED_MOB_HIGHLIGHTS, "dungeons.highlightDoorKeys"]],
  ["dungeon_score", [
    "dungeons.dungeonScore.enableDungeonScore270Title", "dungeons.dungeonScore.enableDungeonScore300Title", ...SCORE_MESSAGES, ...SCORE_SOUNDS,
  ]],
  ["chest_profit", ["dungeons.dungeonChestProfit.croesusProfit", "dungeons.croesusHelper"]],
  ["dungeon_item_helpers", ["dungeons.salvageHelper", "dungeons.sellableItemsHighlighter", "general.itemTooltip.dungeonQuality"]],
  ["dungeon_teammates", ["dungeons.classBasedPlayerGlow"]],
  ["item_value_tooltip", ["general.itemTooltip.enableObtainedDate"]],
  ["museum_overlay", ["general.itemTooltip.enableMuseumInfo"]],
  ["container_preview", ["uiAndVisuals.compactorDeletorPreview"]],
  ["reminders", ["helpers.enableNewYearCakesHelper"]],
  ["mayor", ["helpers.jerry.enableJerryTimer"]],
  ["carnival", ["helpers.carnival.zombieShootoutHelper"]],
  ["century_raffle", ["helpers.centuryRaffle.enableRaffleTaskHighlight"]],
  ["barn_timer", ["helpers.fishing.seaCreatureCapNotification"]],
  ["kuudra_waypoints", ["crimsonIsle.kuudra.supplyWaypoints", "crimsonIsle.kuudra.ballistaBuildWaypoints"]],
  ["kuudra_pearls", ["crimsonIsle.kuudra.safeSpotWaypoints", "crimsonIsle.kuudra.pearlWaypoints"]],
  ["kuudra_alerts", ["crimsonIsle.kuudra.noArrowPoisonWarning", "crimsonIsle.kuudra.dangerWarning"]],
  ["dojo_helpers", [
    "enableForceHelper", "enableStaminaHelper", "enableMasteryHelper", "enableDisciplineHelper", "enableSwiftnessHelper",
    "enableControlHelper", "enableTenacityHelper",
  ].map((k) => `crimsonIsle.dojo.${k}`)],
  ["pickaxe_ability", ["mining.enableDrillFuel", "mining.pickobulusHelper.enablePickobulusHelper"]],
  ["dwarven_solvers", ["mining.dwarvenMines.solveFetchur", "mining.dwarvenMines.solvePuzzler"]],
  ["commission_waypoints", ["mining.commissionHighlight"]],
  ["crystal_hollows", ["mining.crystalsWaypoints.findInChat", "mining.crystalsWaypoints.wishingCompassSolver"]],
  ["cold", ["mining.glacite.coldOverlay"]],
  ["tree_progress", ["foraging.enableTreeFelledNotification", "foraging.sweepOverlay.enableSweepOverlay"]],
  ["galatea", [
    "foraging.moongladeMarsh.solveForestTemplePuzzle", "foraging.moongladeMarsh.enableLushlilacHighlighter",
    "foraging.moongladeMarsh.enableSeaLumiesHighlighter", "foraging.moongladeMarsh.enableTunerSolver",
    "hunting.moongladeMobs.silencePhantoms",
  ]],
  ["torrhus_canyon", [
    "solveDesertTemplePuzzles", "enableRubyVeilshroomHighlighter", "enableHoneyhiveHighlighter",
  ].map((k) => `foraging.torrhusCanyon.${k}`)],
  ["hunting_menus", ["hunting.huntingBox.enabled"]],
  ["shard_mob_highlights", [
    "hunting.moongladeMobs.highlightHideonleaf", "hunting.moongladeMobs.highlightShellwise", "hunting.moongladeMobs.highlightCoralot",
    "hunting.moongladeMobs.highlightInvisibug", "hunting.torrhusMobs.highlightHideonsun", "hunting.torrhusMobs.highlightBlueJay",
  ]],
  ["trapper_helpers", ["otherLocations.barn.enableCallTrevorMessage"]],
  ["colosseum", ["otherLocations.rift.blobbercystGlow"]],
  ["zealots_and_nodes", ["otherLocations.end.waypoint"]],
  ["slayer", [
    "slayers.miniBossSpawnAlert", "slayers.endermanSlayer.lazerTimer", "slayers.blazeSlayer.attunementHighlights",
    "slayers.vampireSlayer.enableHolyIceIndicator", "slayers.vampireSlayer.enableSteakStakeIndicator",
  ]],
  ["slayer_cleanup", ["slayers.wolfSlayer.hideSvenPupNametag"]],
];
const standaloneSwitchRules: Rule[] = STANDALONE_SWITCHES.flatMap(([feature, paths]) => paths.map((from) => r(from, feature, as.ifTrue(true))));

const statusBarRules: Rule[] = [
  ["health", "Health"], ["intelligence", "Mana"], ["defense", "Defense"],
  ["experience", "Experience"], ["speed", "Speed"], ["air", "Air"],
].map(([bar, entry]) => joined(`statusBars.${bar}.enabled`, `status_bars.bars[${entry}]`));

const rules: Rule[] = [
  // ---- dungeons ----
  r("dungeons.dungeonMap.enableMap", "dungeon_map"),
  r("dungeons.dungeonMap.fancyMap", "dungeon_map.player_heads"),
  r("dungeons.dungeonMap.showRoomLabels", "dungeon_map.show_room_labels"),
  r("dungeons.dungeonMap.roomLabelType", "dungeon_map.room_text", as.map({
    ROOM_NAME_AND_SECRETS_FOUND: "name and secrets", ROOM_NAME: "name", SECRETS_FOUND: "secrets",
  })),
  r("dungeons.dungeonMap.hideCheckmarks", "dungeon_map.show_checkmarks", (hidden, src) =>
    typeof hidden === "boolean" ? src.get("dungeons.dungeonMap.showRoomLabels") === false || !hidden : SKIP),
  r("dungeons.dungeonMap.showOutline", "dungeon_map.show_border"),

  r("dungeons.leapOverlay.enableLeapOverlay", "spirit_leap"),
  r("dungeons.leapOverlay.enableLeapOverlay", "spirit_leap.vanilla_menu", as.not),
  r("dungeons.leapOverlay.enableLeapMessage", "spirit_leap.party_chat"),
  r("dungeons.leapOverlay.leapMessage", "spirit_leap.party_message", replacing("[name]", "{name}")),
  r("dungeons.leapOverlay.showMap", "spirit_leap.map_leap"),

  r("dungeons.puzzleSolvers.solveTicTacToe", "dungeon_puzzles.solvers[Tic Tac Toe]"),
  r("dungeons.puzzleSolvers.solveThreeWeirdos", "dungeon_puzzles.solvers[Three Weirdos]"),
  r("dungeons.puzzleSolvers.creeperSolver", "dungeon_puzzles.solvers[Creeper Beams]"),
  r("dungeons.puzzleSolvers.waterboardOneFlow", "dungeon_puzzles.solvers[Water Board]"),
  r("dungeons.puzzleSolvers.previewWaterPath", "dungeon_puzzles.lines[Water Path]"),
  r("dungeons.puzzleSolvers.previewLeverEffects", "dungeon_puzzles.lines[Water Preview]"),
  r("dungeons.puzzleSolvers.blazeSolver", "dungeon_puzzles.solvers[Blaze]"),
  r("dungeons.puzzleSolvers.solveBoulder", "dungeon_puzzles.solvers[Boulder]"),
  r("dungeons.puzzleSolvers.solveIceFill", "dungeon_puzzles.solvers[Ice Fill]"),
  r("dungeons.puzzleSolvers.solveSilverfish", "dungeon_puzzles.solvers[Ice Path]"),
  r("dungeons.puzzleSolvers.solveTrivia", "dungeon_puzzles.solvers[Quiz]"),
  r("dungeons.puzzleSolvers.solveTeleportMaze", "dungeon_puzzles.solvers[Teleport Maze]"),
  ...["solveTicTacToe", "solveThreeWeirdos", "creeperSolver", "waterboardOneFlow", "blazeSolver", "solveBoulder", "solveIceFill",
    "solveSilverfish", "solveTrivia", "solveTeleportMaze"].map((k) => r(`dungeons.puzzleSolvers.${k}`, "dungeon_puzzles")),

  r("dungeons.theProfessor.fireFreezeStaffTimer", "professor_helper"),
  r("dungeons.theProfessor.fireFreezeStaffTimer", "professor_helper.fire_freeze_alert"),
  r("dungeons.theProfessor.floor3GuardianHealthDisplay", "floor_boss_solvers.guardian_health"),

  ...LIVID_HIGHLIGHTS.map((from) => r(from, "floor_boss_solvers.livid_highlight", anyOn(...LIVID_HIGHLIGHTS))),
  r("dungeons.livid.enableLividColorTitle", "floor_boss_solvers.livid_title"),
  r("dungeons.livid.customColor", "floor_boss_solvers.livid_color", color, ["dungeons.livid.enableSolidColor"]),

  ...["solveColor", "solveSameColor", "solveOrder", "solveStartsWith"].map((k) => r(`dungeons.terminals.${k}`, "terminal_solvers")),
  r("dungeons.terminals.solveColor", "terminal_solvers.solved_terminals", pick([
    ["dungeons.terminals.solveColor", "Correct Panes"],
    ["dungeons.terminals.solveSameColor", "Change Colors"],
    ["dungeons.terminals.solveOrder", "Click in Order"],
    ["dungeons.terminals.solveStartsWith", "Starts With"],
    ["dungeons.terminals.solveColor", "Select All"],
  ])),
  r("dungeons.terminals.blockIncorrectClicks", "terminal_solvers.block_wrong"),

  r("dungeons.devices.solveSimonSays", "device_solvers.solvers[Simon Says]"),
  r("dungeons.devices.solveLightsOn", "device_solvers.solvers[Lights On]"),
  r("dungeons.devices.solveArrowAlign", "device_solvers.solvers[Arrow Align]"),
  r("dungeons.devices.solveTargetPractice", "device_solvers.solvers[Arrows Device]"),
  ...["solveSimonSays", "solveLightsOn", "solveArrowAlign", "solveTargetPractice"].map((k) => r(`dungeons.devices.${k}`, "device_solvers")),

  r("dungeons.terminalHud.enableTerminalHud", "terminal_progress"),
  r("dungeons.goldor.enableGoldorWaypoints", "terminal_progress.inactive_waypoints"),

  r("dungeons.secretWaypoints.enableSecretWaypoints", "secret_waypoints"),
  r("dungeons.secretWaypoints.showSecretText", "secret_waypoints.labels"),
  r("dungeons.secretWaypoints.enableChestWaypoints", "secret_waypoints.secrets[Chests]"),
  r("dungeons.secretWaypoints.enableItemWaypoints", "secret_waypoints.secrets[Items]"),
  r("dungeons.secretWaypoints.enableBatWaypoints", "secret_waypoints.secrets[Bats]"),
  r("dungeons.secretWaypoints.enableWitherWaypoints", "secret_waypoints.secrets[Wither Essence]"),
  r("dungeons.secretWaypoints.enableRedstoneKeyWaypoints", "secret_waypoints.secrets[Redstone Keys]"),
  r("dungeons.secretWaypoints.enableLeverWaypoints", "secret_waypoints.secrets[Levers]"),
  r("dungeons.secretWaypoints.enableFairySoulWaypoints", "secret_waypoints.secrets[Fairy Souls]"),
  r("dungeons.secretWaypoints.adaptiveBoxSize", "secret_waypoints.adaptive_box_size"),
  r("dungeons.secretWaypoints.waypointType", "secret_waypoints.filled", as.map({
    WAYPOINT: true, HIGHLIGHT: true, OUTLINED_WAYPOINT: true, OUTLINED_HIGHLIGHT: true, OUTLINE: false,
  })),
  ...CUSTOM_WAYPOINT_TYPES.flatMap(([from]) => [
    r(from, "dungeon_waypoints", as.ifTrue(true), [SECRET_WAYPOINTS]),
    r(from, "dungeon_waypoints.shown_types", shownWaypointTypes),
  ]),

  r("dungeons.rareRoomAlert.enabled", "room_info"),
  r("dungeons.rareRoomAlert.enabled", "room_info.rare_room_alert"),
  r("dungeons.mimicMessage.sendMimicMessage", "mimic_detector"),
  r("dungeons.mimicMessage.sendMimicMessage", "mimic_detector.party_chat"),
  r("dungeons.princeMessage.sendPrinceMessage", "mimic_detector"),
  r("dungeons.princeMessage.sendPrinceMessage", "mimic_detector.party_chat", anyOn(...KILL_MESSAGES)),
  r("dungeons.batMessage.sendBatMessage", "mimic_detector.bat_alerts"),
  r("dungeons.doorHighlight.enableDoorHighlight", "dungeon_highlights.highlights[Wither and Blood Doors]"),

  r("dungeons.dungeonScore.enableScoreHUD", "dungeon_score"),
  ...scoreAlert(270),
  ...SCORE_MESSAGES.map((from) => r(from, "dungeon_score.party_chat", anyOn(...SCORE_MESSAGES))),
  r("dungeons.dungeonScore.dungeonScore270Message", "dungeon_score.message_s", replacing("[score]", "270")),
  ...scoreAlert(300),
  r("dungeons.dungeonScore.dungeonScore300Message", "dungeon_score.message_s_plus", replacing("[score]", "300")),
  ...SCORE_SOUNDS.map((from) => r(from, "dungeon_score.alert_sound", anyOn(...SCORE_SOUNDS))),
  r("dungeons.dungeonScore.enableDungeonCryptsMessage", "crypt_reminder"),
  r("dungeons.dungeonScore.enableDungeonCryptsMessage", "crypt_reminder.crypt_party_chat"),
  r("dungeons.dungeonScore.dungeonCryptsMessage", "crypt_reminder.crypt_message", (v) =>
    typeof v === "string" ? v.replace(/\[crypts\]/gi, "{crypts}") : SKIP),

  r("dungeons.dungeonChestProfit.enableProfitCalculator", "chest_profit"),
  r("dungeons.dungeonChestProfit.enableProfitCalculator", "chest_profit.reward_chest_profit"),
  r("dungeons.dungeonChestProfit.croesusProfit", "chest_profit.croesus_profit"),
  r("dungeons.dungeonChestProfit.includeEssence", "chest_profit.count_essence"),
  r("dungeons.croesusHelper", "chest_profit.croesus_run_states"),

  r("dungeons.salvageHelper", "dungeon_item_helpers.salvage_highlight"),
  r("dungeons.sellableItemsHighlighter", "dungeon_item_helpers.sellable_highlight"),
  r("dungeons.bloodCampHelper", "blood_camp"),
  r("dungeons.playerSecretsTracker", "run_summary", as.ifTrue(true)),
  r("dungeons.playerSecretsTracker", "run_summary.player_secrets", as.ifTrue(true)),
  joined("dungeons.playerSecretsTracker", "run_summary.parts", as.ifTrue(["Secrets per Player"])),
  r("dungeons.classBasedPlayerGlow", "dungeon_teammates.class_boxes"),
  ...STARRED_MOB_HIGHLIGHTS.map((from) => r(from, "dungeon_highlights.highlights[Starred Mobs and Fels]", anyOn(...STARRED_MOB_HIGHLIGHTS))),
  r("dungeons.highlightDoorKeys", "dungeon_highlights.highlights[Dropped Keys]"),
  r("dungeons.fancyPartyFinder", "party_finder"),
  r("dungeons.dungeonSplits", "run_timer", shownByMainConfig("dungeon_splits")),
  ...runSplits("dungeons.dungeonSplits", shownByMainConfig("dungeon_splits")),
  ...runSplits("hudWidgets.dungeon_splits.shown"),
  r("hudWidgets.composter.shown", "garden_info_hud", as.ifTrue(true)),
  joined(
    "hudWidgets.composter.shown", "garden_info_hud.lines",
    defaultWith("garden_info_hud.lines", ["Composter", "Composter Levels"]),
  ),

  // ---- chat ----
  r("chat.hideAbility", "chat_filter.hide", pick([
    ["chat.hideAbility", "Ability cooldowns"],
    ["chat.hideAutopet", "Autopet"],
    ["chat.hideCombo", "Kill combos"],
    ["chat.hideHeal", "heals"],
    ["chat.hideImplosion", "ability hit counts"],
    ["chat.hideMoltenWave", "ability hit counts"],
    ["chat.hideSpiritSceptre", "ability hit counts"],
    ["chat.hideTeleportPad", "teleport pads"],
    ["chat.hideToggleSkyMall", "sky mall, lottery and beekeeper"],
    ["chat.hideToggleLottery", "sky mall, lottery and beekeeper"],
    ["chat.hideToggleBeekeeper", "sky mall, lottery and beekeeper"],
    ["chat.hideShowOff", "show off"],
    ["chat.hideDeath", "deaths"],
    ["chat.hideAOTE", "blocks in the way"],
  ], (v) => v !== "PASS" && typeof v === "string")),
  ...["hideAbility", "hideAds", "hideAutopet", "hideCombo", "hideHeal", "hideImplosion", "hideTeleportPad", "hideShowOff",
    "hideDeath", "hideAOTE", "hideMoltenWave", "hideSpiritSceptre", "hideToggleSkyMall", "hideToggleLottery", "hideToggleBeekeeper"]
    .map((k) => r(`chat.${k}`, "chat_filter", filtered)),
  r("chat.hideAds", "chat_filter.built_in", (v) => (v === "PASS" ? [] : typeof v === "string" ? ["Trade ads", "Lowballing"] : SKIP)),
  r("chat.hideAds", "chat_filter.built_in_hub_only", (v) => (typeof v === "string" && v !== "PASS" ? false : SKIP)),

  // ---- general and ui ----
  r("general.quiverWarning.enableQuiverWarning", "quiver_hud"),
  r("general.quiverWarning.enableQuiverWarning", "quiver_hud.low_arrows_alert"),
  r("general.quiverWarning.enableQuiverWarning", "quiver_hud.no_arrows_alert"),
  r("general.itemList.enableItemList", "item_list"),
  r("general.itemTooltip.enableNPCPrice", "item_value_tooltip.npc_sell_price"),
  r("general.itemTooltip.enableMotesPrice", "item_value_tooltip.motes_price"),
  r("general.itemTooltip.enableAvgBIN", "item_value_tooltip.avg_bin"),
  r("general.itemTooltip.enableLowestBIN", "item_value_tooltip.lowest_bin"),
  r("general.itemTooltip.enableBazaarPrice", "item_value_tooltip.bazaar"),
  r("general.itemTooltip.enableObtainedDate", "item_value_tooltip.obtained_date"),
  r("general.itemTooltip.enableEstimatedItemValue", "item_value_tooltip.estimated_value"),
  r("general.itemTooltip.enableCraftingCost", "item_value_tooltip.craft_cost", notOff),
  r("general.itemTooltip.enableCraftingCost", "item_value_tooltip", as.whenOn(notOff, true)),
  ...["enableNPCPrice", "enableMotesPrice", "enableAvgBIN", "enableLowestBIN", "enableBazaarPrice", "enableEstimatedItemValue"]
    .map((k) => r(`general.itemTooltip.${k}`, "item_value_tooltip")),
  r("general.itemTooltip.enableGeorgePrice", "pet_extras"),
  r("general.itemTooltip.enableGeorgePrice", "pet_extras.george_price"),
  r("general.itemTooltip.enableStackingEnchantProgress", "tooltip_info"),
  r("general.itemTooltip.enableStackingEnchantProgress", "tooltip_info.stacking_enchant_progress"),
  r("general.itemTooltip.enableEvolvingItemProgress", "tooltip_info"),
  r("general.itemTooltip.enableEvolvingItemProgress", "tooltip_info.evolving_item_progress"),
  r("general.itemTooltip.enableExoticTooltip", "tooltip_info"),
  r("general.itemTooltip.enableExoticTooltip", "tooltip_info.exotic_tooltip"),
  r("general.itemTooltip.dungeonQuality", "dungeon_item_helpers.quality_tooltip"),
  r("general.itemTooltip.enableMuseumInfo", "museum_overlay.donated_tooltip"),
  r("general.shortcuts.enableCommandShortcuts", "command_aliases",
    allOn("general.shortcuts.enableShortcuts", "general.shortcuts.enableCommandShortcuts")),
  r("general.shortcuts.enableKeyBindingShortcuts", "command_hotkeys",
    allOn("general.shortcuts.enableShortcuts", "general.shortcuts.enableKeyBindingShortcuts")),
  r("general.itemInfoDisplay.itemRarityBackgrounds", "item_rarity"),
  r("general.itemInfoDisplay.itemBackgroundOpacity", "item_rarity.opacity", as.num),
  r("general.wikiLookup.enableWikiLookup", "wiki_lookup"),
  ...RARE_DROP_EFFECTS.map((from) => r(from, "rare_drop_popup", as.ifTrue(true))),
  r("general.specialEffects.displayItemName", "rare_drop_popup.item_animation_name"),

  r("uiAndVisuals.compactorDeletorPreview", "container_preview.compactors"),
  r("uiAndVisuals.fancyCraftingTable", "fancy_crafting_table"),
  r("uiAndVisuals.hideStatusEffectOverlay", "no_render"),
  r("uiAndVisuals.hideStatusEffectOverlay", "no_render.overlays[Status Effect Icons]"),
  r("uiAndVisuals.hideEmptyTooltips", "no_render"),
  r("uiAndVisuals.hideEmptyTooltips", "no_render.menus[Blank Tooltips]"),
  r("crimsonIsle.extendNetherFog", "no_render"),
  r("crimsonIsle.extendNetherFog", "no_render.overlays[Nether Fog Darkening]"),
  r("uiAndVisuals.flameOverlay.flameHeight", "no_render", as.whenOn(loweredFlames, true)),
  r("uiAndVisuals.flameOverlay.flameHeight", "no_render.overlays[Lower Fire]", loweredFlames),
  r("uiAndVisuals.chestValue.enableChestValue", "chest_value"),
  r("uiAndVisuals.itemCooldown.enableItemCooldowns", "item_cooldowns"),
  r("uiAndVisuals.museumOverlay", "museum_overlay"),
  r("uiAndVisuals.storageOverlay.enabled", "storage_overlay"),
  r("uiAndVisuals.storageOverlay.storagesPerRow", "storage_overlay.columns", storageColumns),
  r("uiAndVisuals.inventorySearch.enabled", "container_search", notOff),
  r("uiAndVisuals.inventorySearch.ctrlK", "container_search.focus_key", as.ifTrue("key.keyboard.k", "key.keyboard.f")),
  r("uiAndVisuals.tabHud.tabHudEnabled", "tab_hud", (shown, src) =>
    typeof shown === "boolean" ? shown && src.get("uiAndVisuals.tabHud.showVanillaTabByDefault") !== true : SKIP),
  r("uiAndVisuals.tabHud.tabHudEnabled", "tab_hud.visibility", as.ifTrue("While holding Tab")),
  r("uiAndVisuals.fancyAuctionHouse.enabled", "fancy_auction_house"),
  r("uiAndVisuals.fancyAuctionHouse.highlightCheapBIN", "market_overlay", undefined, [FANCY_AUCTION_HOUSE]),
  r("uiAndVisuals.fancyAuctionHouse.highlightCheapBIN", "market_overlay.highlight_ah_deals", undefined, [FANCY_AUCTION_HOUSE]),
  r("uiAndVisuals.bars.enableBars", "status_bars"),
  r("uiAndVisuals.waypoints.enableWaypoints", "waypoints"),
  r("uiAndVisuals.waypoints.enableChatWaypoints", "waypoints.read_chat"),
  r("uiAndVisuals.waypoints.waypointType", "waypoints.beacon", as.map({
    WAYPOINT: true, OUTLINED_WAYPOINT: true, HIGHLIGHT: false, OUTLINED_HIGHLIGHT: false, OUTLINE: false,
  })),
  r("uiAndVisuals.waypoints.waypointActivationRadius", "waypoints.route_reach", as.num),
  r("uiAndVisuals.teleportOverlay.enableTeleportOverlays", "teleport_overlay"),
  r("uiAndVisuals.teleportOverlay.teleportOverlayColor", "teleport_overlay.color", color),
  r("uiAndVisuals.teleportOverlay.enableWitherImpact", "teleport_overlay.wither_impact"),
  r("uiAndVisuals.teleportOverlay.enableSinrecallTransmission", "teleport_overlay.sinseeker_scythe"),
  r("uiAndVisuals.teleportOverlay.enableEtherTransmission", "teleport_overlay.transmission", (_, src) => {
    const ether = src.get("uiAndVisuals.teleportOverlay.enableEtherTransmission") === true;
    const instant = src.get("uiAndVisuals.teleportOverlay.enableInstantTransmission") === true;
    return instant ? "etherwarp and instant transmission" : ether ? "etherwarp" : "none";
  }),
  r("uiAndVisuals.teleportOverlay.highlightType", "teleport_overlay.box_style", as.map({
    HIGHLIGHT: "Filled", OUTLINE: "Outline", OUTLINED_HIGHLIGHT: "Both",
  })),
  ...["enableWeirdTransmission", "enableInstantTransmission", "enableEtherTransmission", "enableSinrecallTransmission",
    "enableWitherImpact"].flatMap((k) => [
    r(`uiAndVisuals.smoothAOTE.${k}`, "client_tweaks", as.ifTrue(true)),
    joined(`uiAndVisuals.smoothAOTE.${k}`, "client_tweaks.smooth_teleport"),
  ]),
  r("uiAndVisuals.searchOverlay.enableBazaar", "search_overlay"),
  r("uiAndVisuals.searchOverlay.enableAuctionHouse", "search_overlay"),
  r("uiAndVisuals.searchOverlay.enableBazaar", "search_overlay.bazaar"),
  r("uiAndVisuals.searchOverlay.enableAuctionHouse", "search_overlay.auction_house"),
  r("uiAndVisuals.searchOverlay.maxSuggestions", "search_overlay.suggestions", as.num),
  r("uiAndVisuals.bazaarQuickQuantities.enabled", "bazaar_quick_quantities"),
  r("uiAndVisuals.bazaarQuickQuantities.closeSignOnUse", "bazaar_quick_quantities.close_sign_on_use"),
  r("uiAndVisuals.bazaarQuickQuantities.slot1Quantity", "bazaar_quick_quantities.amounts", quickQuantities),
  r("uiAndVisuals.inputCalculator.enabled", "input_calculator"),
  r("uiAndVisuals.inputCalculator.requiresEquals", "input_calculator.require_equals"),
  r("uiAndVisuals.inputCalculator.closeSignsWithEnter", "input_calculator.close_with_enter"),
  r("uiAndVisuals.compactDamage.enabled", "compact_damage"),
  r("uiAndVisuals.compactDamage.maxPrecision", "compact_damage.precision", as.num),
  r("uiAndVisuals.healthBars.enabled", "mob_health_bars"),
  r("uiAndVisuals.healthBars.hideFullHealth", "mob_health_bars.skip_full_health"),
  r("uiAndVisuals.healthBars.removeHealthFromName", "mob_health_bars.keep_numbers", (_, src) => {
    const removed = switches(src, ["uiAndVisuals.healthBars.removeHealthFromName", "uiAndVisuals.healthBars.removeMaxHealthFromName"]);
    return removed.length ? !removed.every(Boolean) : SKIP;
  }),
  r("uiAndVisuals.itemPickup.enabled", "item_pickup_log", shownByMainConfig("item_pickup")),
  r(SLOT_TEXT_MODE, "item_badges", as.map({ ENABLED: true, DISABLED: false })),
  slotText("item_badges.pet_level", "pet_level"),
  slotText("item_badges.book_tier", "enchantment_level"),
  slotText("item_badges.book_initials", "enchantment_abbreviation"),
  slotText("item_badges.minion_and_cake", "minion_level", "potion_level", "new_year_cake_year"),
  slotText("item_badges.menu_level", "skill_level", "collection"),
  r(SLOT_TEXT_MODE, "hotm_helper", as.whenOn(shownSlotText("hotm_perk_level"), true)),
  slotText("hotm_helper.show_levels", "hotm_perk_level"),
  r(SLOT_TEXT_MODE, "hotf", as.whenOn(shownSlotText("hotf_perk_level"), true)),
  slotText("hotf.hotf_levels", "hotf_perk_level"),
  r("uiAndVisuals.gyroOverlay.gyroOverlayMode", "gyrokinetic_wand", as.whenOn(notOff, true)),
  r("uiAndVisuals.gyroOverlay.gyroOverlayMode", "gyrokinetic_wand.gyro_preview", notOff),
  r("uiAndVisuals.gyroOverlay.gyroOverlayColor", "gyrokinetic_wand.gyro_ready_color", color),

  // ---- helpers ----
  r("helpers.enableNewYearCakesHelper", "reminders.new_year_cake_helper"),
  r("helpers.enableBitsTooltip", "bits_shop_value"),
  r("helpers.enableWardrobeHelper", "wardrobe_keybinds"),
  r("helpers.enableAnvilHelper", "anvil_helper"),
  ...section("helpers.enableCopyUnderbidPrice", "auction_helpers", "auto_copy_underbid"),
  r("helpers.mythologicalRitual.enableMythologicalRitualHelper", "diana"),
  ...["enableChronomatronSolver", "enableSuperpairsSolver", "enableUltrasequencerSolver"]
    .map((k) => r(`helpers.experiments.${k}`, "experiment_solvers")),
  r("helpers.experiments.blockIncorrectClicks", "experiment_solvers.block_wrong"),
  r("helpers.experiments.enableSuperpairsSolver", "experiment_solvers.superpairs_items"),
  r("helpers.experiments.enableSuperpairsSolver", "experiment_solvers.superpairs_highlights"),
  r("helpers.enableAccessoriesHelperWidget", "accessory_helper",
    allOn("helpers.enableAccessoriesHelperWidget", "general.itemTooltip.enableAccessoriesHelper")),
  r("helpers.enableDateCalculator", "tooltip_info"),
  r("helpers.enableDateCalculator", "tooltip_info.countdown_ends"),
  r("helpers.jerry.enableJerryTimer", "mayor.hidden_jerry_timer"),
  r("helpers.fishing.enableFishingHelper", "bobber_timer"),
  r("helpers.fishing.enableFishingHelper", "bobber_timer.bite_title"),
  r("helpers.fishing.enableFishingTimer", "bobber_timer", shownByMainConfig("hud_fishing", "fishing_timer")),
  r("helpers.fishing.enableFishingTimer", "bobber_timer.bobber_timer", shownByMainConfig("hud_fishing", "fishing_timer")),
  r("helpers.fishing.hideOtherPlayersRods", "fishing_cleanup"),
  r("helpers.fishing.seaCreatureTimerNotification", "barn_timer"),
  r("helpers.fishing.seaCreatureCapNotification", "barn_timer.personal_cap_alert"),
  r("helpers.fairySouls.enableFairySoulsHelper", "fairy_souls"),
  r("helpers.fairySouls.highlightFoundSouls", "fairy_souls.show_found"),
  r("helpers.chocolateFactory.enableChocolateFactoryHelper", "chocolate_factory"),
  r("helpers.chocolateFactory.enableTimeTowerReminder", "chocolate_factory.time_tower_reminder"),
  r("helpers.chocolateFactory.straySound", "chocolate_factory.stray_rabbit_sound"),
  r("helpers.chocolateFactory.enableEggFinder", "hoppitys_hunt"),
  r("helpers.carnival.zombieShootoutHelper", "carnival.shootout_highlight"),
  r("helpers.bazaar.enableOrderTracker", "bazaar_order_tracker"),
  r("helpers.bazaar.enableBazaarHelper", "market_overlay"),
  r("helpers.bazaar.enableBazaarHelper", "market_overlay.highlight_orders"),
  r("helpers.bazaar.enableBazaarMax", "bazaar_quick_quantities"),
  r("helpers.bazaar.enableBazaarMax", "bazaar_quick_quantities.bazaar_max"),
  r("helpers.bazaar.enableReorderHelper", "bazaar_quick_quantities"),
  r("helpers.bazaar.enableReorderHelper", "bazaar_quick_quantities.reorder_helper"),
  r(DARK_AUCTION_REMINDER, "skyblock_events", reminderOn),
  r(DARK_AUCTION_REMINDER, "skyblock_events.dark_auction_alert"),
  ...OTHER_EVENT_REMINDERS.flatMap(([from]) => [
    r(from, "skyblock_events", reminderOn),
    r(from, "skyblock_events.other_event_alerts", pick(OTHER_EVENT_REMINDERS)),
  ]),
  r("eventNotifications.reminderSound", "skyblock_events.alert_sound", (v) => (typeof v === "string" ? v !== "NONE" : SKIP)),
  r(JACOB_CONTEST_REMINDER, "garden_alerts", as.whenOn(reminderOn, true)),
  r(JACOB_CONTEST_REMINDER, "garden_alerts.jacob_countdown_alert", reminderOn),
  ...section("helpers.greatSpookEvent.enableMathTeacherHelper", "spooky_festival", "math_solver"),
  r("helpers.centuryRaffle.enableRaffleTaskHighlight", "century_raffle.raffle_tasks"),

  // ---- crimson isle ----
  r("crimsonIsle.kuudra.supplyWaypoints", "kuudra_waypoints.supply_waypoints"),
  r("crimsonIsle.kuudra.ballistaBuildWaypoints", "kuudra_waypoints.build_piles"),
  r("crimsonIsle.kuudra.safeSpotWaypoints", "kuudra_pearls.safe_spots"),
  r("crimsonIsle.kuudra.pearlWaypoints", "kuudra_pearls.pearl_waypoints"),
  r("crimsonIsle.kuudra.noArrowPoisonWarning", "kuudra_alerts.arrow_poison_warning"),
  r("crimsonIsle.kuudra.arrowPoisonThreshold", "kuudra_alerts.arrow_poison_minimum", as.num),
  r("crimsonIsle.kuudra.dangerWarning", "kuudra_alerts.danger_warning"),
  r("crimsonIsle.kuudra.kuudraGlow", "kuudra_hitbox"),
  r("crimsonIsle.dojo.enableForceHelper", "dojo_helpers.force_helper"),
  r("crimsonIsle.dojo.enableStaminaHelper", "dojo_helpers.stamina_helper"),
  r("crimsonIsle.dojo.enableMasteryHelper", "dojo_helpers.mastery_helper"),
  r("crimsonIsle.dojo.enableDisciplineHelper", "dojo_helpers.discipline_helper"),
  r("crimsonIsle.dojo.enableSwiftnessHelper", "dojo_helpers.swiftness_helper"),
  r("crimsonIsle.dojo.enableControlHelper", "dojo_helpers.control_helper"),
  r("crimsonIsle.dojo.enableTenacityHelper", "dojo_helpers.tenacity_helper"),

  // ---- mining ----
  r("mining.enableDrillFuel", "pickaxe_ability.fuel_bar"),
  r("mining.pickobulusHelper.enablePickobulusHelper", "pickaxe_ability.pickobulus_preview"),
  r("mining.dwarvenMines.solveFetchur", "dwarven_solvers.fetchur_solver"),
  r("mining.dwarvenMines.solvePuzzler", "dwarven_solvers.puzzler_solver"),
  r("mining.crystalHollows.metalDetectorHelper", "metal_detector"),
  r("mining.crystalHollows.chestHighlighter", "powder_chests"),
  r("mining.crystalHollows.chestHighlightColor", "powder_chests.color", as.opaqueColor),
  r("mining.crystalHollows.enablePowderTracker", "powder_session", shownByMainConfig("powder_mining_tracker")),
  r("mining.commissionHighlight", "commission_waypoints.highlight_done"),
  r("mining.crystalsHud.enabled", "crystal_hollows", as.whenOn(shownByMainConfig("hud_crystals"), true)),
  r("mining.crystalsWaypoints.enabled", "crystal_hollows"),
  r("mining.crystalsWaypoints.enabled", "crystal_hollows.mark_areas"),
  r("mining.crystalsWaypoints.findInChat", "crystal_hollows.read_chat"),
  r("mining.crystalsWaypoints.wishingCompassSolver", "crystal_hollows.wishing_compass"),
  r("mining.commissionWaypoints.mode", "commission_waypoints", notOff),
  r("mining.commissionWaypoints.mode", "commission_waypoints.dwarven", as.map({ OFF: false, DWARVEN: true, GLACITE: false, BOTH: true })),
  r("mining.commissionWaypoints.mode", "commission_waypoints.glacite", as.map({ OFF: false, DWARVEN: false, GLACITE: true, BOTH: true })),
  r("mining.commissionWaypoints.showBaseCamp", "commission_waypoints.base_camp"),
  r("mining.commissionWaypoints.showEmissary", "commission_waypoints.emissaries"),
  r("mining.commissionWaypoints.hideEmissaryOnPigeon", "commission_waypoints.hide_emissaries_with_pigeon"),
  r("mining.glacite.coldOverlay", "cold.cold_overlay"),
  r("mining.glacite.fossilSolver", "fossil_solver"),
  r("mining.glacite.enableCorpseFinder", "mineshaft"),
  r("mining.glacite.enableCorpseFinder", "mineshaft.corpse_waypoints"),
  r("mining.glacite.enableCorpseFinder", "mineshaft.corpse_chat"),
  r("mining.glacite.enableCorpseProfitTracker", "mineshaft", as.ifTrue(true)),

  // ---- farming, foraging, hunting ----
  ...sectionRules(PEST_SECTIONS, "farming.pestHighlighter.enabled", ["show[Highlight Pests]"]),
  joined(
    "farming.pestHighlighter.enabled", "pests.show[Stereo Harmony Helper]",
    unlessOff("farming.pestHighlighter.enableStereoHarmonyHelperForContest"),
  ),
  r("farming.pestHighlighter.vinylHighlighter", "pests.highlight_colors[Vinyl]"),
  r("farming.pestHighlighter.contestHighlighter", "pests.highlight_colors[Contest Crop]"),
  joined(
    "farming.pestHighlighter.enableStereoHarmonyHelperForContest", "pests.show[Stereo Harmony Helper]",
    allOn("farming.pestHighlighter.enabled", "farming.pestHighlighter.enableStereoHarmonyHelperForContest"),
  ),
  r("farming.mouseLock.lockMouseGroundOnly", "farming_mouse_lock.ground_only"),
  ...sectionRules(PLOT_SECTIONS, "farming.plotsWidget.enabled", ["parts[Plot Map]"]),
  ...section("farming.visitorHelper.enabled", "visitors", "show_shopping_list"),
  r("farming.visitorHelper.showInGardenOnly", "visitors.outside_garden", as.not),
  r("farming.greenhouse.enabled", "greenhouse_helper"),
  r("farming.greenhouse.showMutationSlot", "greenhouse_helper.mutation_spots"),
  r("foraging.enableTreeFelledNotification", "tree_progress.tree_felled_alert"),
  r("foraging.moongladeMarsh.solveForestTemplePuzzle", "galatea.forest_temple_solver"),
  r("foraging.moongladeMarsh.enableLushlilacHighlighter", "galatea.lushlilac_highlight"),
  r("foraging.moongladeMarsh.enableSeaLumiesHighlighter", "galatea.sea_lumies_highlight"),
  r("foraging.moongladeMarsh.seaLumiesMinimumCount", "galatea.sea_lumies_minimum", as.num),
  r("foraging.moongladeMarsh.enableTunerSolver", "galatea.tuner_solver"),
  r("foraging.moongladeMarsh.enableTreeBreakProgress", "tree_progress", as.whenOn(shownByMainConfig("hud_treeprogress"), true)),
  r("foraging.moongladeMarsh.enableTreeBreakProgress", "tree_progress.tree_progress", shownByMainConfig("hud_treeprogress")),
  r("foraging.moongladeMarsh.enableSweepDetailsWidget", "tree_progress", as.whenOn(shownByMainConfig("sweep_details"), true)),
  r("foraging.moongladeMarsh.enableSweepDetailsWidget", "tree_progress.sweep_details", shownByMainConfig("sweep_details")),
  r("foraging.torrhusCanyon.solveDesertTemplePuzzles", "torrhus_canyon.desert_temple_solver"),
  r("foraging.torrhusCanyon.enableRubyVeilshroomHighlighter", "torrhus_canyon.ruby_veilshroom_highlight"),
  r("foraging.torrhusCanyon.enableHoneyhiveHighlighter", "torrhus_canyon.honeyhive_highlight"),
  r("foraging.sweepOverlay.enableSweepOverlay", "tree_progress.sweep_overlay"),
  r("foraging.sweepOverlay.sweepOverlayColor", "tree_progress.sweep_overlay_color", as.opaqueColor),
  r("hunting.huntingBox.enabled", "hunting_menus.hunting_box_helper"),
  r("hunting.lassoHud.enabled", "lasso_timer", shownByMainConfig("hud_lasso")),
  r("hunting.moongladeMobs.silencePhantoms", "galatea.silence_phantoms"),
  r("hunting.moongladeMobs.highlightHideonleaf", "shard_mob_highlights.mobs[Hideonleaf]"),
  r("hunting.moongladeMobs.highlightShellwise", "shard_mob_highlights.mobs[Shellwise]"),
  r("hunting.moongladeMobs.highlightCoralot", "shard_mob_highlights.mobs[Coralot]"),
  r("hunting.moongladeMobs.highlightInvisibug", "shard_mob_highlights.mobs[Invisibug]"),
  r("hunting.torrhusMobs.highlightHideonsun", "shard_mob_highlights.mobs[Hideonsun]"),
  r("hunting.torrhusMobs.highlightBlueJay", "shard_mob_highlights.mobs[Blue Jay]"),
  ...section("hunting.floorDrops.highlightFloorDrops", "shard_labels", "floor_drop_labels"),

  // ---- other islands ----
  r("otherLocations.barn.enablePeltAnimalHighlighter", "trapper_helpers"),
  r("otherLocations.barn.enablePeltAnimalHighlighter", "trapper_helpers.highlight_animal"),
  r("otherLocations.barn.enableCallTrevorMessage", "trapper_helpers.call_trevor"),
  ...["solveHungryHiker", "solveTreasureHunter"].map((k) => r(`otherLocations.barn.${k}`, "island_helpers")),
  r("otherLocations.barn.solveHungryHiker", "island_helpers.hungry_hiker"),
  r("otherLocations.barn.solveTreasureHunter", "island_helpers.treasure_hunter"),
  r("otherLocations.rift.mirrorverseWaypoints", "mirrorverse"),
  r("otherLocations.rift.mirrorverseWaypoints", "mirrorverse.mirrorverse_waypoints"),
  r("otherLocations.rift.blobbercystGlow", "colosseum.blobbercyst"),
  r("otherLocations.rift.enigmaSoulWaypoints", "enigma_souls"),
  r("otherLocations.rift.highlightFoundEnigmaSouls", "enigma_souls.show_found"),
  r("otherLocations.end.enableEnderNodeHelper", "zealots_and_nodes"),
  r("otherLocations.end.enableEnderNodeHelper", "zealots_and_nodes.ender_nodes"),
  r("otherLocations.end.waypoint", "zealots_and_nodes.protector_waypoint"),
  joined("otherLocations.end.waypoint", "zealots_and_nodes.protector_tracker", as.ifTrue(true)),
  r("otherLocations.end.hudEnabled", "zealots_and_nodes", shownByMainConfig("hud_end")),
  r("otherLocations.end.zealotKillsEnabled", "zealots_and_nodes.zealot_counter", shownByMainConfig("hud_end", "zealot_kills")),
  r("otherLocations.end.protectorLocationEnabled", "zealots_and_nodes.protector_tracker", shownByMainConfig("hud_end", "protector_location")),
  r("otherLocations.end.muteEndermanSounds", "slayer_cleanup"),
  r("otherLocations.end.muteEndermanSounds", "slayer_cleanup.muted[Enderman]"),
  r("otherLocations.spidersDen.relics.enableRelicsHelper", "spiders_den"),
  r("otherLocations.spidersDen.relics.highlightFoundRelics", "spiders_den.show_found_relics"),

  // ---- slayers ----
  ...section("slayers.enableHud", "slayer", "quest_tracker"),
  r(
    "slayers.bossSpawnAlert", "slayer.alerts[Spawn and Kill]",
    as.whenOn(allOn("slayers.enableHud", "slayers.bossSpawnAlert"), true),
  ),
  r("slayers.slainTime", "slayer.chat_messages[Kill Time]", unlessOff("slayers.enableHud")),
  r("slayers.highlightUnclaimedRewards", "slayer.quest_alerts[Unclaimed Rewards]", unlessOff("slayers.enableHud")),
  r("slayers.callMaddox.sendMessageOnFail", "slayer.chat_messages[Maddox on Fail]", unlessOff("slayers.enableHud")),
  r("slayers.callMaddox.sendMessageOnKill", "slayer.chat_messages[Maddox After Kill]", unlessOff("slayers.enableHud")),
  r("slayers.hideSlayerMinibossSpawn", "slayer_cleanup.hidden[Miniboss Spawn Messages]", filtered),
  r("slayers.blazeSlayer.hideHellionShield", "slayer_cleanup.hidden[Attunement and Hellion Chat]", filtered),
  r("slayers.blazeSlayer.muteBlazeSounds", "slayer_cleanup.muted[Blaze]"),
  r("slayers.wolfSlayer.muteWolfSounds", "slayer_cleanup.muted[Wolf]"),
  r("slayers.wolfSlayer.hideSvenPupNametag", "slayer_cleanup.hidden[Sven Pup Nametags]"),
  r("slayers.spiderSlayer.muteSpiderSounds", "slayer_cleanup.muted[Spider]"),
  ...["hideSlayerMinibossSpawn", "blazeSlayer.hideHellionShield"].map((k) => r(`slayers.${k}`, "slayer_cleanup", filtered)),
  ...["blazeSlayer.muteBlazeSounds", "wolfSlayer.muteWolfSounds", "spiderSlayer.muteSpiderSounds"]
    .map((k) => r(`slayers.${k}`, "slayer_cleanup")),
  ...["highlightBosses", "highlightMinis"].map((k) => r(`slayers.${k}`, "slayer", as.whenOn(notOff, true))),
  r("slayers.highlightBosses", "slayer.highlights[Boss]", notOff),
  r("slayers.highlightMinis", "slayer.highlights[Minibosses]", notOff),
  r("slayers.highlightColor", "slayer.boss_color", color),
  r("slayers.highlightColor", "slayer.miniboss_color", color),
  r("slayers.miniBossSpawnAlert", "slayer.alerts[Miniboss]"),
  r("slayers.endermanSlayer.lazerTimer", "slayer.voidgloom[Lazer Timer]"),
  ...VOIDGLOOM_HELPERS.flatMap((from) => [
    r(from, "slayer", as.whenOn(whenAllAgree(...VOIDGLOOM_HELPERS), true)),
    r(from, "slayer.voidgloom[Beacons and Nukekubi]", whenAllAgree(...VOIDGLOOM_HELPERS)),
  ]),
  r("slayers.blazeSlayer.attunementHighlights", "slayer.inferno[Attunement Highlights]"),
  ...["enableHolyIceIndicator", "enableSteakStakeIndicator"]
    .map((k) => r(`slayers.vampireSlayer.${k}`, "slayer.helpers[Riftstalker]", as.ifTrue(true))),
  r("slayers.vampireSlayer.enableHolyIceIndicator", "slayer.riftstalker[Holy Ice]"),
  r("slayers.vampireSlayer.holyIceIndicatorTickDelay", "slayer.holy_ice_delay", as.scale(MILLIS_PER_TICK)),
  ...["enableEffigyWaypoints", "enableManiaIndicator", "enableHealingMelonIndicator"]
    .map((k) => r(`slayers.vampireSlayer.${k}`, "stillgore_chateau")),
  r("slayers.vampireSlayer.enableEffigyWaypoints", "stillgore_chateau.effigy_waypoints"),
  r("slayers.vampireSlayer.enableManiaIndicator", "stillgore_chateau.mania_floor"),
  r("slayers.vampireSlayer.enableHealingMelonIndicator", "stillgore_chateau.healing_alert"),
  r("slayers.vampireSlayer.healingMelonHealthThreshold", "stillgore_chateau.healing_threshold", as.num),
  ...standaloneSwitchRules,

  // ---- hud positions ----
  r("dungeons.dungeonMap.mapX", "dungeon_map.map_hud",
    positionFromFields("dungeons.dungeonMap.mapY", "dungeons.dungeonMap.mapScaling", SKYBLOCKER_MAP_PIXELS / GSM_MAP_PIXELS)),
  r("dungeons.dungeonScore.scoreX", "dungeon_score.position", positionFromFields("dungeons.dungeonScore.scoreY", "dungeons.dungeonScore.scoreScaling")),
  ...hudWidgetRules,
  r(QUICK_NAV, "inventory_buttons", as.ifTrue(true)),
  ...chatRuleRules,
  ...statusBarRules,
];

const SKYBLOCKER_FOLDER_FILES = ["waypoints.json", "chat_rules.json"];
const inSkyblockerFolder = (path: string) => SKYBLOCKER_FOLDER_FILES.some((name) => pathEndsWith(path, `skyblocker/${name}`));

function readShortcuts(json: unknown): SourceValues | undefined {
  if (!isObject(json) || !isObject(json.commands) || !isObject(json.commandArgs)) return undefined;
  return new Map<string, unknown>([
    ["shortcuts.commands", json.commands],
    ["shortcuts.commandArgs", json.commandArgs],
    ["shortcuts.keyBindings", isObject(json.keyBindings) ? json.keyBindings : {}],
  ]);
}

const isStoredWaypoint = (v: unknown): v is Record<string, unknown> & { pos: number[] } =>
  isObject(v) && Array.isArray(v.pos) && v.pos.length === 3 && v.pos.every(finite) && Array.isArray(v.colorComponents);
const isStoredGroup = (v: unknown): v is Record<string, unknown> & { island: string; waypoints: unknown[] } =>
  isObject(v) && typeof v.name === "string" && typeof v.island === "string" && Array.isArray(v.waypoints) &&
  v.waypoints.every(isStoredWaypoint);

function readWaypoints(json: unknown, path: string): SourceValues | undefined {
  if (!Array.isArray(json) || !json.every(isStoredGroup)) return undefined;
  if (json.length === 0 && !inSkyblockerFolder(path)) return undefined;
  return new Map([["waypointGroups", json]]);
}

const isStoredChatRule = (v: unknown) => isObject(v) && typeof v.filter === "string" && typeof v.enabled === "boolean" && "partialMatch" in v;

function readChatRules(json: unknown, path: string): SourceValues | undefined {
  if (!isObject(json) || !Array.isArray(json.rules) || !json.rules.every(isStoredChatRule)) return undefined;
  if (json.rules.length === 0 && !inSkyblockerFolder(path)) return undefined;
  return new Map([["chatRules", json.rules]]);
}

function readStatusBars(json: unknown): SourceValues | undefined {
  if (!isObject(json)) return undefined;
  const bars = Object.entries(json).filter(([, bar]) => isObject(bar) && "icon_position" in bar && "text_position" in bar);
  if (!bars.length) return undefined;
  return new Map(bars.map(([name, bar]) => [`statusBars.${name}.enabled`, (bar as Record<string, unknown>).enabled]));
}

const OTHER_FILES: Record<string, (json: unknown, path: string) => SourceValues | undefined> = {
  "hud_widgets.json": readHudWidgets,
  "shortcuts.json": readShortcuts,
  "waypoints.json": readWaypoints,
  "chat_rules.json": readChatRules,
  "status_bars.json": readStatusBars,
};

const isCommand = (text: unknown): text is string => typeof text === "string" && text.startsWith("/") && text.trim().length > 1;
const SINGLE_KEY = new RegExp("^key\\.(keyboard|mouse)\\.[a-z0-9.]+$");

function storedShortcuts(commands: unknown): PortableShortcut[] {
  if (!isObject(commands)) return [];
  return Object.entries(commands).flatMap(([alias, command]) => (isCommand(alias) && isCommand(command) ? [{ alias, command }] : []));
}

function storedHotkeys(keyBindings: unknown): PortableHotkey[] {
  if (!isObject(keyBindings)) return [];
  return Object.entries(keyBindings).flatMap(([key, command]) =>
    SINGLE_KEY.test(key) && key !== "key.keyboard.unknown" && isCommand(command) ? [{ key, command }] : []);
}

function plainText(component: unknown): string {
  if (typeof component === "string") return component;
  if (Array.isArray(component)) return component.map(plainText).join("");
  if (!isObject(component)) return "";
  return (typeof component.text === "string" ? component.text : "") + plainText(component.extra ?? []);
}

const COLOR_CHANNEL_MAX = 255;
const waypointColor = (components: unknown): number | undefined =>
  Array.isArray(components) && components.length === 3 && components.every(finite)
    ? argb(COLOR_CHANNEL_MAX, components[0] * COLOR_CHANNEL_MAX, components[1] * COLOR_CHANNEL_MAX, components[2] * COLOR_CHANNEL_MAX)
    : undefined;

function storedWaypointGroups(groups: unknown): PortableWaypointGroup[] {
  if (!Array.isArray(groups)) return [];
  return groups.filter(isStoredGroup).flatMap((group) => {
    const points = group.waypoints.filter(isStoredWaypoint);
    const shown = points.filter((point) => point.shouldRender !== false);
    const kept = shown.length ? shown : points;
    if (!kept.length) return [];
    const colors = [...new Set(kept.map((point) => waypointColor(point.colorComponents)))];
    return [{
      name: String(group.name),
      island: group.island,
      ordered: group.ordered === true,
      enabled: shown.length > 0,
      ...(colors.length === 1 && colors[0] !== undefined ? { color: colors[0] } : {}),
      waypoints: kept.map((point) => {
        const name = plainText(point.name).trim();
        return { x: point.pos[0], y: point.pos[1], z: point.pos[2], ...(name ? { name } : {}) };
      }),
    }];
  });
}

export const skyblocker: Source = {
  id: "skyblocker",
  label: "Skyblocker",
  where: "config/skyblocker.json and the config/skyblocker folder",
  read({ path, json }) {
    if (isObject(json) && ("uiAndVisuals" in json || ("helpers" in json && "quickNav" in json))) {
      return { values: withCurrentPaths(flattenObject(json)), version: String(json.version ?? "") };
    }
    const values = OTHER_FILES[fileName(path)]?.(json, path);
    return values ? { values } : undefined;
  },
  rules,
  portable(values): PortableData {
    return {
      shortcuts: storedShortcuts(values.get("shortcuts.commands")),
      hotkeys: storedHotkeys(values.get("shortcuts.keyBindings")),
      waypointGroups: storedWaypointGroups(values.get("waypointGroups")),
      inventoryButtons: quickNavButtons(values),
    };
  },
};
