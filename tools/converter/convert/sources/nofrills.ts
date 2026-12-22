import {
  as, CHAT_TOOL_SECTIONS, finite, gsmFeatures, hud as hudValue, isObject, keyName, mouseName, pathEndsWith, PEST_SECTIONS, PLOT_SECTIONS, sectionRules, SKIP,
  type Context, type Convert, type Rule, type Screen, type Source, type SourceValues,
} from "../engine.ts";
import type { PortableData, PortableHotkey, PortableInventoryButton, PortableShortcut } from "../setups.ts";

const fallbacks = new Map<string, unknown>();

function known(path: string, fallback: unknown): string {
  if (fallback !== undefined) fallbacks.set(path, fallback);
  return path;
}

const isOn = (src: SourceValues, key: string) => src.get(key) === true;
const featureKey = (path: string) => path.split(".", 1)[0];

function core(key: string, ...targets: string[]): Rule[] {
  return targets.map((to) => ({ from: key, to }));
}

function part(key: string, feature: string, ...settings: string[]): Rule[] {
  return [
    { from: key, to: feature, as: as.ifTrue(true) },
    ...settings.map((setting) => ({ from: key, to: `${feature}.${setting}` })),
  ];
}

const joined = (from: string, to: string, convert?: Convert): Rule => ({ from, to, as: convert, merge: "combine" });

const neverHad = (key: string, feature: string, ...settings: string[]): Rule[] =>
  settings.map((setting) => joined(key, `${feature}.${setting}`, as.ifTrue(false)));

function questPart(key: string, ...settings: string[]): Rule[] {
  return [...part(key, "slayer", ...settings), joined(key, "slayer.quest_tracker", as.ifTrue(true))];
}

function clientTweak(key: string, groupSwitch: string, ...settings: string[]): Rule[] {
  return [...part(key, "client_tweaks", ...settings), joined(key, `client_tweaks.${groupSwitch}`)];
}

function bossPart(key: string, boss: string, ...settings: string[]): Rule[] {
  return [...part(key, "slayer", ...settings), { from: key, to: `slayer.${boss}`, as: as.ifTrue(true) }];
}

function flag(key: string, name: string, fallback: boolean, to: string): Rule {
  return { from: known(`${key}.${name}`, fallback), to, as: (v, src) => isOn(src, key) && v === true };
}

function flagOn(key: string, name: string, fallback: boolean, feature: string, setting: string): Rule[] {
  const from = known(`${key}.${name}`, fallback);
  return [
    { from, to: feature, as: (v, src) => (isOn(src, key) && v === true ? true : SKIP) },
    flag(key, name, fallback, `${feature}.${setting}`),
  ];
}

function value(key: string, name: string, fallback: unknown, to: string, convert: Convert = as.same): Rule {
  return { from: known(`${key}.${name}`, fallback), to, as: convert };
}

function anyOn(keys: string[], to: string): Rule[] {
  return keys.map((key) => ({ from: key, to, as: (_, src) => keys.some((k) => isOn(src, k)) }));
}

function visibleArgb(v: unknown): number | typeof SKIP {
  if (typeof v !== "number" || !Number.isInteger(v)) return SKIP;
  return (v >>> 24 === 0 ? v | 0xff000000 : v) | 0;
}

const argbColor: Convert = (v) => visibleArgb(v);

const UNBOUND = "key.keyboard.unknown";

function keyOf(v: unknown): string | undefined {
  if (typeof v === "number") return v >= 0 && v <= 7 ? mouseName(v) : keyName(v);
  return typeof v === "string" ? v.toLowerCase() : undefined;
}

const boundKey: Convert = (v) => {
  const name = keyOf(v);
  return name === undefined || name === UNBOUND ? SKIP : name;
};

const color = (key: string, name: string, fallback: number | undefined, to: string) => value(key, name, fallback, to, argbColor);
const bind = (key: string, name: string, to: string) => value(key, name, undefined, to, boundKey);

const partyText: Convert = (v) => {
  if (typeof v !== "string") return SKIP;
  const sent = v.match(/^\/(?:pc|p chat|party chat)\s+(.+)$/i);
  return sent ? sent[1].trim() : SKIP;
};

const filledStyle = as.map({ Filled: true, Both: true, Outline: false });

function styledColor(
  key: string, style: string, styleFallback: string, outline: string, outlineFallback: number, fill: string, fillFallback: number, to: string,
): Rule[] {
  known(`${key}.${style}`, styleFallback);
  const pick = (wanted: "outline" | "fill"): Convert => (v, src) => {
    const filled = src.get(`${key}.${style}`) === "Filled";
    return (wanted === "fill") === filled ? visibleArgb(v) : SKIP;
  };
  return [
    { from: known(`${key}.${outline}`, outlineFallback), to, as: pick("outline") },
    { from: known(`${key}.${fill}`, fillFallback), to, as: pick("fill") },
  ];
}

const elementShown = (src: SourceValues, key: string) => isOn(src, key) && src.get(`${key}.added`) === true;

function shown(key: string, to: string): Rule {
  known(`${key}.added`, false);
  return { from: key, to, as: (_, src) => elementShown(src, key) };
}

function shownOnly(key: string, to: string): Rule {
  known(`${key}.added`, false);
  return { from: key, to, as: (_, src) => (elementShown(src, key) ? true : SKIP) };
}

function anyShown(keys: string[], to: string): Rule[] {
  for (const key of keys) known(`${key}.added`, false);
  return keys.map((key) => ({ from: key, to, as: (_, src) => keys.some((k) => elementShown(src, k)) }));
}

type Placement = { x: number; y: number; scale: number };

const ELEMENT_START = { x: 0.5, y: 0.5, scale: 1 };

function placement(src: SourceValues, key: string): Placement | undefined {
  const x = src.get(`${key}.x`);
  const y = src.get(`${key}.y`);
  const stored = src.get(`${key}.scale`);
  if (!finite(x) || !finite(y)) return undefined;
  const scale = finite(stored) && stored > 0 ? stored : ELEMENT_START.scale;
  if (x === ELEMENT_START.x && y === ELEMENT_START.y && scale === ELEMENT_START.scale) return undefined;
  return { x, y, scale };
}

function aligned(at: Placement, align: unknown, screen: Screen) {
  if (align === "Center") return hudValue.at((at.x - 0.5) * screen.width, at.y * screen.height, at.scale, "TOP_CENTER");
  if (align === "Right") return hudValue.at((at.x - 1) * screen.width, at.y * screen.height, at.scale, "TOP_RIGHT");
  return hudValue.fromFraction(at.x, at.y, at.scale, screen);
}

function position(keys: string[], to: string): Rule[] {
  for (const key of keys) {
    known(`${key}.added`, false);
    known(`${key}.x`, ELEMENT_START.x);
    known(`${key}.y`, ELEMENT_START.y);
    known(`${key}.scale`, ELEMENT_START.scale);
  }
  const moved = (src: SourceValues) =>
    [...keys.filter((k) => elementShown(src, k)), ...keys.filter((k) => !elementShown(src, k))].find((k) => placement(src, k));
  return keys.map((key) => ({
    from: `${key}.x`,
    to,
    as: (_, src, context) => {
      if (moved(src) !== key) return SKIP;
      const at = placement(src, key);
      return at ? aligned(at, src.get(`${key}.align`), context.screen) : SKIP;
    },
  }));
}

function element(key: string, feature: string, to: string): Rule[] {
  return [shown(key, feature), ...position([key], to)];
}

function list(v: unknown, name: string): unknown[] {
  return isObject(v) && Array.isArray(v[name]) ? v[name] : [];
}

function unfiltered(entry: Record<string, unknown>): boolean {
  const empty = (items: unknown, legacy: unknown) =>
    (!Array.isArray(items) || items.length === 0) && (typeof legacy !== "string" || legacy.trim() === "");
  return empty(entry.classFilterList, entry.classFilter) && empty(entry.islandFilterList, entry.islandFilter);
}

function commandOf(v: unknown): string | undefined {
  if (typeof v !== "string") return undefined;
  const text = v.trim();
  if (!text.startsWith("/")) return undefined;
  const command = text.replace(/^\/+/, "").trim();
  return command === "" ? undefined : command;
}

type ChatRule = { pattern: string; hides: boolean; title: string; sound: boolean };

const escapeRegex = (text: string) => text.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");

function chatPattern(rule: Record<string, unknown>): string | undefined {
  const match = rule.match;
  if (typeof match !== "string" || match === "") return undefined;
  const flags = rule.caseSensitive === true ? "" : "(?iu)";
  const literal = escapeRegex(match);
  const padding = rule.noWhitespace === true ? "\\s*" : "";
  switch (rule.matchType) {
    case "Contains": return `${flags}${literal}`;
    case "StartsWith": return `${flags}^${padding}${literal}`;
    case "EndsWith": return `${flags}${literal}${padding}$`;
    case "Regex": return `${flags}^(?:${match})$`;
    default: return `${flags}^${padding}${literal}${padding}$`;
  }
}

function chatRules(data: unknown): ChatRule[] {
  const rules: ChatRule[] = [];
  for (const rule of list(data, "rules")) {
    if (!isObject(rule) || rule.enabled === false || !unfiltered(rule)) continue;
    const pattern = chatPattern(rule);
    if (pattern === undefined) continue;
    const title = typeof rule.title === "string" ? rule.title.replace(/§/g, "&") : "";
    const sound = typeof rule.sound === "string" && rule.sound.trim() !== "";
    rules.push({ pattern, hides: rule.cancel === true, title, sound });
  }
  return rules;
}

const CHAT_RULE_SLOTS = [1, 2, 3];

function chatRuleSlots(): Rule[] {
  const from = "chatRules.data";
  const hidden = (v: unknown, slot: number) => chatRules(v).filter((r) => r.hides)[slot - 1];
  const alerting = (v: unknown, slot: number) => chatRules(v).filter((r) => r.title !== "" || r.sound)[slot - 1];
  return CHAT_RULE_SLOTS.flatMap((slot): Rule[] => [
    { from, to: `chat_ruleset.rule_${slot}_pattern`, as: (v) => hidden(v, slot)?.pattern ?? SKIP },
    { from, to: `chat_ruleset.rule_${slot}_replacement`, as: (v) => (hidden(v, slot) ? "" : SKIP) },
    { from, to: `chat_ruleset.notify_${slot}_pattern`, as: (v) => alerting(v, slot)?.pattern ?? SKIP },
    { from, to: `chat_ruleset.notify_${slot}_regex`, as: (v) => (alerting(v, slot) ? true : SKIP) },
    { from, to: `chat_ruleset.notify_${slot}_title`, as: (v) => alerting(v, slot)?.title ?? SKIP },
    { from, to: `chat_ruleset.notify_${slot}_sound`, as: (v) => alerting(v, slot)?.sound ?? SKIP },
  ]);
}

const blockedSounds: Convert = (v) => {
  const ids = list(v, "custom")
    .filter((id): id is string => typeof id === "string")
    .map((id) => id.trim())
    .filter((id) => id !== "" && !/[,=*]/.test(id));
  return ids.length ? ids.join(", ") : SKIP;
};

const WARDROBE_SLOTS = [1, 2, 3, 4, 5, 6, 7, 8, 9];

function wardrobeSlots(): Rule[] {
  known("wardrobeKeybinds.style", "Simple");
  return WARDROBE_SLOTS.flatMap((slot): Rule[] => [
    {
      from: "wardrobeKeybinds.style",
      to: `wardrobe_keybinds.equip_${slot}`,
      as: (v) => (v === "Simple" ? `key.keyboard.${slot}` : SKIP),
    },
    {
      from: known(`wardrobeKeybinds.custom${slot}`, UNBOUND),
      to: `wardrobe_keybinds.equip_${slot}`,
      as: (v, src) => (src.get("wardrobeKeybinds.style") === "Custom" ? keyOf(v) ?? SKIP : SKIP),
    },
  ]);
}

function chatWaypointChannel(src: SourceValues): "party" | "all" | undefined {
  if (src.get("chatWaypoints.partyEnabled") === true) return "party";
  return src.get("chatWaypoints.allEnabled") === true ? "all" : undefined;
}

const CHAT_WAYPOINT_CHANNELS: [toggle: string, channel: string][] = [["partyEnabled", "Party"], ["allEnabled", "All Chat"]];

function chatWaypointChannels(): Rule[] {
  const channels: Convert = (_, src) => {
    const read = CHAT_WAYPOINT_CHANNELS.filter(([toggle]) => src.get(`chatWaypoints.${toggle}`) === true).map(([, channel]) => channel);
    return read.length ? read : SKIP;
  };
  return CHAT_WAYPOINT_CHANNELS.map(([toggle]) => ({ from: `chatWaypoints.${toggle}`, to: "waypoints.chat_channels", as: channels }));
}

function chatWaypointSetting(name: string, partyFallback: unknown, allFallback: unknown, to: string, convert: Convert): Rule[] {
  return ([["party", partyFallback], ["all", allFallback]] as const).map(([channel, fallback]) => ({
    from: known(`chatWaypoints.${channel}${name}`, fallback),
    to,
    as: (v, src, context) => (chatWaypointChannel(src) === channel ? convert(v, src, context) : SKIP),
  }));
}

const DIANA_WARPS: [toggle: string, fallback: boolean, warp: string][] = [
  ["hubToggle", true, "hub"], ["castleToggle", false, "castle"], ["wizardToggle", true, "wizard"], ["cryptToggle", false, "crypt"],
  ["stonksToggle", true, "stonks"], ["daToggle", false, "da"], ["museumToggle", true, "museum"],
];

function dianaWarps(): Rule[] {
  for (const [toggle, fallback] of DIANA_WARPS) known(`dianaSolver.${toggle}`, fallback);
  const owned: Convert = (_, src) => DIANA_WARPS.filter(([toggle]) => src.get(`dianaSolver.${toggle}`) === true).map(([, , warp]) => warp);
  return DIANA_WARPS.map(([toggle]) => ({ from: `dianaSolver.${toggle}`, to: "diana.warps", as: owned }));
}

const TERMINALS: [toggle: string, terminal: string][] = [
  ["panes", "Correct Panes"], ["colors", "Change Colors"], ["inOrder", "Click in Order"], ["startsWith", "Starts With"], ["select", "Select All"],
];

function solvedTerminals(): Rule[] {
  for (const [toggle] of TERMINALS) known(`terminalSolvers.${toggle}`, false);
  const solved: Convert = (_, src) => TERMINALS.filter(([toggle]) => src.get(`terminalSolvers.${toggle}`) === true).map(([, terminal]) => terminal);
  return TERMINALS.map(([toggle]) => ({ from: `terminalSolvers.${toggle}`, to: "terminal_solvers.solved_terminals", as: solved }));
}

const VANILLA_SWING_TICKS = 6;

const swingSpeed: Convert = (v) => (finite(v) && v > 0 ? VANILLA_SWING_TICKS / v : SKIP);

const EXPERIMENTS = ["chronomatron", "ultrasequencer", "superpairs"];
const CLICK_ORDER_EXPERIMENTS = ["chronomatron", "ultrasequencer"];

function experimentSolver(): Rule[] {
  for (const experiment of EXPERIMENTS) known(`experimentSolver.${experiment}`, false);
  const solves = (src: SourceValues, solved: string[]) =>
    isOn(src, "experimentSolver") && solved.some((experiment) => src.get(`experimentSolver.${experiment}`) === true);
  return [
    { from: "experimentSolver", to: "experiment_solvers", as: (_, src) => solves(src, EXPERIMENTS) },
    { from: "experimentSolver", to: "experiment_solvers.block_wrong", as: (_, src) => solves(src, CLICK_ORDER_EXPERIMENTS) },
  ];
}

function melodyProgressText(percent: string): Convert {
  return (v, src, context) => {
    const text = partyText(v, src, context);
    return typeof text === "string" ? text.replace("{percent}", percent) : SKIP;
  };
}

function scoreAlert(title: string, send: string, to: string): Rule {
  return value("scoreCalculator", title, false, to, (_, src) =>
    isOn(src, "scoreCalculator") && [title, send].some((name) => src.get(`scoreCalculator.${name}`) === true));
}

function scoreMessage(send: string, message: string, fallback: string, to: string): Rule {
  return value("scoreCalculator", message, fallback, to, (v, src, context) =>
    isOn(src, "scoreCalculator") && src.get(`scoreCalculator.${send}`) === true ? partyText(v, src, context) : SKIP);
}

const CLASS_COLORS: [name: string, fallback: number, to: string][] = [
  ["healer", 0xffffaa00, "healer_color"], ["mage", 0xff1793c4, "mage_color"], ["bers", 0xffe7413c, "berserk_color"],
  ["arch", 0xff4a14b7, "archer_color"], ["tank", 0xff00aa00, "tank_color"],
];

const CHIMES = ["itemsToggle", "chestToggle", "essenceToggle", "batToggle", "leverToggle"];

function secretChime(): Rule[] {
  for (const chime of CHIMES) known(`secretChime.${chime}`, false);
  const chimes = (src: SourceValues) => isOn(src, "secretChime") && CHIMES.some((chime) => src.get(`secretChime.${chime}`) === true);
  return [
    { from: "secretChime", to: "secret_clicks", as: (_, src) => (chimes(src) ? true : SKIP) },
    { from: "secretChime", to: "secret_clicks.secret_chime", as: (_, src) => chimes(src) },
  ];
}

const INVINCIBILITY_TIMERS: [key: string, item: string][] = [
  ["bonzoMaskTimerElement", "bonzo mask"], ["spiritMaskTimerElement", "spirit mask"], ["phoenixPetTimerElement", "phoenix pet"],
];

function invincibilityTimers(): Rule[] {
  const keys = INVINCIBILITY_TIMERS.map(([key]) => key);
  const items: Convert = (_, src) => INVINCIBILITY_TIMERS.filter(([key]) => elementShown(src, key)).map(([, item]) => item);
  return [
    ...keys.map((key) => shown(key, "invincibility_hud")),
    ...keys.map((key): Rule => ({ from: key, to: "invincibility_hud.shown_items", as: items })),
    ...position(keys, "invincibility_hud.hud"),
  ];
}

const SYSTEM_ELEMENTS = ["fpsElement", "pingElement", "dayElement", "clockElement"];
const LAG_ELEMENTS = ["tpsElement", "lagMeterElement"];
const SLAYER_ELEMENTS = ["slayerHealthElement", "slayerTimerElement"];
const GOLDOR_ELEMENTS = ["goldorTickTimerElement", "terminalStartTimerElement"];
const BOSS_TIMER_ELEMENTS = [...GOLDOR_ELEMENTS, "padTimerElement", "spiritBearTimerElement"];

const rules: Rule[] = [
  ...core("slotBinding", "slot_binding"),
  bind("slotBinding", "keybind", "slot_binding.bind_key"),
  color("slotBinding", "boundColor", 0xff00ffff, "slot_binding.bound_color"),
  value("hotbarSwap", "override", 8, "slot_binding.last_column_slot", (v) => (finite(v) && v >= 1 && v <= 8 ? v : SKIP)),

  ...core("slotLocking", "slot_lock"),
  bind("slotLocking", "keybind", "slot_lock.lock_key"),
  color("slotLocking", "color", 0x54ffff55, "slot_lock.lock_color"),
  value("slotLocking", "overlay", true, "slot_lock.lock_style", as.ifTrue("tint")),

  ...core("priceTooltips", "item_value_tooltip"),
  flag("priceTooltips", "auction", false, "item_value_tooltip.lowest_bin"),
  flag("priceTooltips", "bazaar", false, "item_value_tooltip.bazaar"),
  flag("priceTooltips", "npc", false, "item_value_tooltip.npc_sell_price"),
  flag("priceTooltips", "craftCost", false, "item_value_tooltip.craft_cost"),
  flag("priceTooltips", "mote", false, "item_value_tooltip.motes_price"),
  flag("priceTooltips", "pricePaid", false, "price_paid"),

  flag("infoTooltips", "createdDate", false, "item_value_tooltip.obtained_date"),
  flag("infoTooltips", "dungeonQuality", false, "dungeon_item_helpers.quality_tooltip"),
  ...flagOn("infoTooltips", "hexColor", false, "tooltip_info", "dye_hex"),
  ...flagOn("infoTooltips", "skyblockId", false, "item_data_copy", "id_in_tooltip"),
  ...flagOn("infoTooltips", "museumDonated", false, "museum_overlay", "donated_tooltip"),

  ...core("wardrobeKeybinds", "wardrobe_keybinds"),
  flag("wardrobeKeybinds", "noUnequip", false, "wardrobe_keybinds.prevent_unequip"),
  ...wardrobeSlots(),

  ...core("chatWaypoints", "waypoints"),
  value("chatWaypoints", "partyEnabled", false, "waypoints.read_chat", (_, src) => chatWaypointChannel(src) !== undefined),
  value("chatWaypoints", "allEnabled", false, "waypoints.read_chat", (_, src) => chatWaypointChannel(src) !== undefined),
  ...chatWaypointChannels(),
  ...chatWaypointSetting("Duration", 120, 60, "waypoints.chat_lifetime", as.num),
  ...chatWaypointSetting("ClearOnArrive", false, false, "waypoints.remove_on_arrival", as.bool),
  ...chatWaypointSetting("Color", 0xaa5555ff, 0xaa55ffff, "waypoints.color", argbColor),

  ...core("etherwarpOverlay", "teleport_overlay"),
  value("etherwarpOverlay", "highlightStyle", "Filled", "teleport_overlay.box_style", as.map({ Filled: "Filled", Outline: "Outline", Both: "Both" })),
  ...styledColor("etherwarpOverlay", "highlightStyle", "Filled", "outlineCorrect", 0xff00ff00, "fillCorrect", 0x7f00ff00, "teleport_overlay.color"),
  ...styledColor("etherwarpOverlay", "highlightStyle", "Filled", "outlineWrong", 0xffff0000, "fillWrong", 0x7fff0000, "teleport_overlay.fail_color"),
  value("etherwarpOverlay", "fillCorrect", undefined, "teleport_overlay.fill_alpha", (v) => (typeof v === "number" ? ((v >>> 24) / 255) * 100 : SKIP)),
  flag("etherwarpOverlay", "doSound", false, "teleport_overlay.custom_sound"),
  value("etherwarpOverlay", "sound", "minecraft:block.note_block.pling", "teleport_overlay.sound_id", as.text),
  value("etherwarpOverlay", "volume", 1, "teleport_overlay.sound_volume", as.num),
  value("etherwarpOverlay", "pitch", 1, "teleport_overlay.sound_pitch", as.num),

  ...core("fullbright", "fullbright"),
  value("fullbright", "mode", "Ambient", "fullbright.mode", as.text),

  ...core("noRender", "no_render"),
  flag("noRender", "explosions", false, "no_render.particles[Explosions]"),
  flag("noRender", "emptyTooltips", false, "no_render.menus[Blank Tooltips]"),
  flag("noRender", "fireOverlay", false, "no_render.overlays[Fire]"),
  flag("noRender", "effectDisplay", false, "no_render.overlays[Status Effect Icons]"),
  flag("noRender", "effectDisplay", false, "no_render.menus[Effects in Inventory]"),
  flag("noRender", "recipeBook", false, "no_render.menus[Recipe Book Button]"),
  flag("noRender", "selectedItemName", false, "no_render.overlays[Held Item Name]"),
  flag("noRender", "deadEntities", false, "no_render.world[Dying Mobs]"),
  flag("noRender", "lightning", false, "no_render.world[Lightning]"),
  flag("noRender", "fallingBlocks", false, "no_render.world[Falling Blocks]"),
  flag("noRender", "entityFire", false, "no_render.world[Fire on Entities]"),
  flag("noRender", "nausea", false, "no_render.overlays[Nausea and Portal Wobble]"),
  flag("noRender", "expOrbs", false, "no_render.world[Exp Orbs]"),
  flag("noRender", "stuckArrows", false, "no_render.players[Stuck Arrows and Stingers]"),
  ...part("instantFog", "no_render", "overlays[Water Fog Fade]"),

  ...core("partyCommands", "party_commands"),
  ...neverHad("partyCommands", "party_commands", "ping", "help"),
  value("partyCommands", "prefixes", "! ?", "party_commands.prefix", (v) => (typeof v === "string" ? v.trim().split(/\s+/)[0] || SKIP : SKIP)),
  flag("partyCommands", "dt", false, "party_commands.downtime"),
  value("partyCommands", "coords", "Disabled", "party_commands.coordinates", (v, src) => isOn(src, "partyCommands") && v === "Automatic"),

  ...core("viewmodel", "viewmodel"),
  flag("viewmodel", "noHaste", false, "viewmodel.ignore_haste"),
  value("viewmodel", "speed", 0, "viewmodel.swing_speed", swingSpeed),
  value("viewmodel", "offsetX", 0, "viewmodel.offset_x", as.num),
  value("viewmodel", "offsetY", 0, "viewmodel.offset_y", as.num),
  value("viewmodel", "offsetZ", 0, "viewmodel.offset_z", as.num),
  value("viewmodel", "rotX", 0, "viewmodel.rotate_x", as.num),
  value("viewmodel", "rotY", 0, "viewmodel.rotate_y", as.num),
  value("viewmodel", "rotZ", 0, "viewmodel.rotate_z", as.num),
  value("viewmodel", "swingX", 1, "viewmodel.swing_x", as.num),
  value("viewmodel", "swingY", 1, "viewmodel.swing_y", as.num),
  value("viewmodel", "swingZ", 1, "viewmodel.swing_z", as.num),
  flag("viewmodel", "applyToHand", false, "viewmodel.apply_to_fist"),
  value("viewmodel", "scaleX", 1, "viewmodel.scale", (v, src) =>
    finite(v) && v === src.get(known("viewmodel.scaleY", 1)) && v === src.get(known("viewmodel.scaleZ", 1)) ? v : SKIP),
  ...part("instantSneak", "viewmodel", "fast_crouch"),

  ...core("customKeybinds", "command_hotkeys"),
  ...core("commandShortcuts", "command_aliases"),
  ...core("inventoryButtons", "inventory_buttons"),
  value("inventoryButtons", "data", undefined, "inventory_buttons.only_inventory", (v) => {
    const buttons = list(v, "buttons").filter(isObject);
    return buttons.length ? buttons.every((button) => button.inventoryOnly === true) : SKIP;
  }),

  { from: "chatRules", to: "chat_ruleset", as: as.ifTrue(true) },
  joined("chatRules", "chat_ruleset.notifications"),
  joined("chatRules", "chat_ruleset.message_rules"),
  ...chatRuleSlots(),

  ...sectionRules(CHAT_TOOL_SECTIONS, "chatTweaks", []),
  bind("chatTweaks", "copyKey", "chat_tools.copy_key"),
  flag("chatTweaks", "keepHistory", false, "chat_tools.keep_on_disconnect"),
  value("chatTweaks", "lines", 1000, "chat_tools.history_lines", (v, src) =>
    isOn(src, "chatTweaks") && src.get(known("chatTweaks.extraLines", false)) === true && finite(v) ? v : SKIP),

  ...core("itemProtection", "item_protection"),
  bind("itemProtection", "uuidKey", "item_protection.protect_key"),
  flag("itemProtection", "protectStarred", false, "item_protection.protect_starred"),
  flag("itemProtection", "protectRarityUpgraded", false, "item_protection.protect_recombobulated"),
  value("itemProtection", "protectValueMin", 5_000_000, "item_protection.value_threshold_millions", (v, src) => {
    if (!finite(v)) return SKIP;
    return isOn(src, "itemProtection") && src.get(known("itemProtection.protectValue", false)) === true ? v / 1_000_000 : 0;
  }),
  ...part("noGhostPlace", "item_protection", "no_ghost_place"),
  ...part("noAbilityPlace", "item_protection", "no_ghost_place"),
  ...part("noSkullPlace", "item_protection", "block_skyblock_skulls"),

  ...core("skillTracker", "skill_progress"),
  shownOnly("skillTrackerElement", "skill_progress"),
  ...position(["skillTrackerElement"], "skill_progress.hud"),

  ...clientTweak("noLoadingScreen", "skip_loading_screens", "skip_world_loading"),
  ...clientTweak("noFrontPerspective", "camera", "skip_front_camera"),
  ...part("middleClickFix", "input_tweaks", "middle_click_fix"),
  ...part("hotbarScrollLock", "input_tweaks", "no_hotbar_wrap"),
  ...part("noCursorReset", "input_tweaks", "save_cursor"),
  value("noCursorReset", "clearTicks", 200, "input_tweaks.cursor_window", (v) => (finite(v) ? (v > 0 ? v * 50 : 3000) : SKIP)),
  { from: "tooltipScale", to: "input_tweaks", as: (v, src) => (v === true && src.get(known("tooltipScale.mode", "Dynamic")) === "Custom" ? true : SKIP) },
  value("tooltipScale", "scale", 1, "input_tweaks.tooltip_scale", (v, src) =>
    isOn(src, "tooltipScale") && src.get("tooltipScale.mode") === "Custom" && finite(v) ? v : SKIP),

  ...clientTweak("unfocusedTweaks", "unfocused"),
  flag("unfocusedTweaks", "muteSounds", false, "client_tweaks.mute_audio"),
  flag("unfocusedTweaks", "limitFps", false, "client_tweaks.limit_fps"),
  value("unfocusedTweaks", "fpsLimit", 20, "client_tweaks.fps_limit", (v) => (finite(v) && v > 0 ? v : SKIP)),

  value("recipeLookup", "bind", undefined, "item_list.recipe_key", (v, src, context) => (isOn(src, "recipeLookup") ? boundKey(v, src, context) : SKIP)),

  ...core("autoRequeue", "auto_requeue"),
  value("autoRequeue", "delay", 100, "auto_requeue.delay_sec", as.scale(1 / 20)),

  ...core("soundBlocker", "sound_blocker"),
  value("soundBlocker", "data", undefined, "sound_blocker.sounds", blockedSounds),
  ...flagOn("soundBlocker", "angryEnderman", false, "slayer_cleanup", "muted[Enderman]"),
  ...flagOn("soundBlocker", "reindrakeGifts", false, "fishing_cleanup", "mute_reindrake_gifts"),
  flag("soundBlocker", "composter", false, "composter_menu.mute_composter_sounds"),
  ...part("muteEnderman", "slayer_cleanup", "muted[Enderman]"),
  ...part("muteDrake", "fishing_cleanup", "mute_reindrake_gifts"),

  ...experimentSolver(),
  flag("experimentSolver", "superpairs", false, "experiment_solvers.superpairs_items"),
  flag("experimentSolver", "superpairs", false, "experiment_solvers.superpairs_highlights"),
  ...part("calendarDate", "tooltip_info", "countdown_ends"),
  ...part("dianaSolver", "diana", "burrows[Spade Guess]", "burrows[Burrow Waypoints]"),
  color("dianaSolver", "guessColor", 0xaaffffff, "diana.guess_color"),
  color("dianaSolver", "treasureColor", 0xaaffaa00, "diana.treasure_color"),
  color("dianaSolver", "enemyColor", 0xaaff5555, "diana.mob_color"),
  color("dianaSolver", "startColor", 0xaa55ff55, "diana.start_color"),
  bind("dianaSolver", "warpKey", "diana.warp_key"),
  ...dianaWarps(),
  ...part("hoppitySolver", "hoppitys_hunt", "egg_locator"),
  ...part("beaconTuningSolver", "galatea", "tuner_solver"),
  ...core("anvilHelper", "anvil_helper", "anvil_helper.highlight_matches"),
  ...part("activePetHighlight", "pet_extras", "active_highlight"),

  ...core("rareAnnounce", "sea_creature_alert"),
  flag("rareAnnounce", "title", false, "sea_creature_alert.rare"),
  flag("rareAnnounce", "sound", false, "sea_creature_alert.sound"),
  ...neverHad("rareAnnounce", "sea_creature_alert", "double_hook", "highlight_rare", "kill_time", "show_health_hud"),
  ...part("rareGlow", "sea_creature_alert", "highlight_rare"),
  ...neverHad("rareGlow", "sea_creature_alert", "rare", "double_hook", "kill_time", "show_health_hud"),
  ...part("radarSolver", "fishing_spots", "radar_guess"),

  ...part("invisibugHighlight", "shard_mob_highlights", "mobs[Invisibug]"),
  ...part("cinderbatHighlight", "shard_mob_highlights", "mobs[Cinderbat]"),
  ...part("fusionKeybinds", "hunting_menus"),
  bind("fusionKeybinds", "repeat", "hunting_menus.repeat_fusion_key"),
  bind("fusionKeybinds", "confirm", "hunting_menus.confirm_fusion_key"),
  ...part("lassoAlert", "lasso_timer", "lasso_reel_alert"),
  ...part("shardTracker", "hunting_tracker", "shard_tracker"),
  shownOnly("shardTrackerElement", "hunting_tracker"),
  ...position(["shardTrackerElement"], "hunting_tracker.shard_hud"),

  ...core("deviceSolvers", "device_solvers"),
  flag("deviceSolvers", "simonSays", false, "device_solvers.solvers[Simon Says]"),
  flag("deviceSolvers", "simonBlockWrong", false, "device_solvers.simon_block_wrong"),
  value("deviceSolvers", "simonProgressSend", false, "device_solvers.simon_announce", (_, src) =>
    isOn(src, "deviceSolvers") && ["simonSays", "simonProgressSend"].every((name) => src.get(`deviceSolvers.${name}`) === true)),
  color("deviceSolvers", "simonFirstFill", 0x7f55ff55, "device_solvers.next_color"),
  color("deviceSolvers", "simonSecondFill", 0x7fffaa00, "device_solvers.second_color"),
  color("deviceSolvers", "simonThirdFill", 0x7fff5555, "device_solvers.later_color"),
  flag("deviceSolvers", "arrowAlign", false, "device_solvers.solvers[Arrow Align]"),
  flag("deviceSolvers", "sharpshooter", false, "device_solvers.solvers[Arrows Device]"),
  flag("deviceSolvers", "sharpDoneAlert", false, "device_solvers.arrows_complete_alert"),
  color("deviceSolvers", "sharpTargetColor", 0xff55ff55, "device_solvers.arrows_target_color"),
  color("deviceSolvers", "sharpHitColor", 0xffff5555, "device_solvers.arrows_marked_color"),

  ...part("starredMobHighlight", "dungeon_highlights", "highlights[Starred Mobs and Fels]"),
  value("starredMobHighlight", "style", "Outline", "dungeon_highlights.filled", (v, src, context) =>
    isOn(src, "starredMobHighlight") ? filledStyle(v, src, context) : SKIP),
  ...styledColor("starredMobHighlight", "style", "Outline", "color", 0xff00ffff, "fillColor", 0x7f00ffff, "dungeon_highlights.starred_color"),
  ...part("minibossHighlight", "dungeon_highlights", "highlights[Minibosses]"),
  ...styledColor("minibossHighlight", "style", "Outline", "color", 0xffffff00, "fillColor", 0x7fffff00, "dungeon_highlights.miniboss_color"),
  ...part("secretBatHighlight", "dungeon_highlights", "highlights[Secret Bats]"),
  ...styledColor("secretBatHighlight", "style", "Outline", "color", 0xff55ff55, "fillColor", 0x7f55ff55, "dungeon_highlights.bat_color"),
  ...part("witherKeyHighlight", "dungeon_highlights", "highlights[Dropped Keys]"),
  color("witherKeyHighlight", "color", undefined, "dungeon_highlights.key_color"),
  ...part("dungeonKeyAlert", "dungeon_boss", "key_alerts"),

  ...core("leapOverlay", "spirit_leap"),
  bind("leapOverlay", "firstKey", "spirit_leap.slot_1"),
  bind("leapOverlay", "secondKey", "spirit_leap.slot_2"),
  bind("leapOverlay", "thirdKey", "spirit_leap.slot_3"),
  bind("leapOverlay", "fourthKey", "spirit_leap.slot_4"),
  ...part("leapMessage", "spirit_leap", "party_chat"),
  { from: "leapMessage", to: "spirit_leap.vanilla_menu", as: (v, src) => (v === true && !isOn(src, "leapOverlay") ? true : SKIP) },
  value("leapMessage", "message", "/pc Leaped to {name}!", "spirit_leap.party_message", partyText),

  ...core("terminalSolvers", "terminal_solvers", "terminal_solvers.block_wrong"),
  ...solvedTerminals(),
  color("terminalSolvers", "panesColor", 0xff5ca0bf, "terminal_solvers.solution_color"),
  flag("terminalSolvers", "inOrderDrawNumbers", false, "terminal_solvers.order_numbers"),
  flag("terminalSolvers", "soundOnClick", false, "terminal_solvers.click_sound"),
  ...part("melodyMessage", "terminal_times", "melody_announce"),
  value("melodyMessage", "msg", "/pc Melody Terminal start!", "terminal_times.melody_message", partyText),
  flag("melodyMessage", "progress", false, "terminal_times.melody_progress"),
  value("melodyMessage", "progressMsg", "/pc Melody {percent}", "terminal_times.melody_33_message", melodyProgressText("33%")),
  value("melodyMessage", "progressMsg", "/pc Melody {percent}", "terminal_times.melody_67_message", melodyProgressText("67%")),

  ...core("witherDragons", "m7_dragons"),
  flag("witherDragons", "alert", false, "m7_dragons.spawn_alert"),
  flag("witherDragons", "tracers", false, "m7_dragons.priority_tracer"),
  flag("witherDragons", "timer", false, "m7_dragons.spawn_timer_3d"),
  flag("witherDragons", "health", false, "m7_dragons.dragon_health"),
  flag("witherDragons", "trackIceSpray", false, "m7_dragons.ice_spray_alerts"),
  flag("witherDragons", "trackArrowHits", false, "m7_dragons.arrow_hits"),
  value("witherDragons", "stackType", "Disabled", "m7_dragons.statue_waypoints", (v, src) =>
    isOn(src, "witherDragons") && (v === "Simple" || v === "Advanced")),
  ...part("relicHighlight", "king_relics", "cauldron_waypoints"),

  ...part("spiritBowHighlight", "floor_boss_solvers", "spirit_bow_box"),
  ...part("terracottaTimer", "floor_boss_solvers", "terracotta_timers"),
  ...part("spiritBearTimer", "floor_boss_solvers", "spirit_bear_timer"),
  ...part("lividSolver", "floor_boss_solvers"),
  flag("lividSolver", "highlight", true, "floor_boss_solvers.livid_highlight"),
  flag("lividSolver", "title", true, "floor_boss_solvers.livid_title"),
  ...styledColor("lividSolver", "style", "Outline", "color", 0xff00ff00, "fillColor", 0x7f00ff00, "floor_boss_solvers.livid_color"),

  ...core("mimicMessage", "mimic_detector", "mimic_detector.party_chat"),
  value("mimicMessage", "msg", "/pc Mimic Killed!", "mimic_detector.mimic_text", partyText),
  ...[known("bonusScoreMessage.sendPrince", false), "princeMessage"].flatMap((from): Rule[] => {
    const announces: Convert = (v, src) => (v === true && isOn(src, featureKey(from)) ? true : SKIP);
    return [
      { from, to: "mimic_detector", as: announces },
      { from, to: "mimic_detector.party_chat", as: announces },
    ];
  }),
  value("bonusScoreMessage", "msgPrince", "/pc Prince Killed!", "mimic_detector.prince_text", partyText),
  value("princeMessage", "msg", "/pc Prince Killed!", "mimic_detector.prince_text", partyText),
  flag("bonusScoreMessage", "sendBat", false, "mimic_detector.bat_alerts"),
  value("bonusScoreMessage", "msgBat", "/pc Bat Killed!", "mimic_detector.bat_text", partyText),

  ...secretChime(),
  ...part("quickClose", "secret_clicks", "any_key_closes_chest"),
  ...part("dungeonChestValue", "chest_profit", "reward_chest_profit"),
  ...part("croesusSolver", "chest_profit", "croesus_profit", "croesus_run_states"),
  ...part("dupeClassAlert", "dungeon_teammates", "dupe_class_alert"),
  ...part("classNametags", "dungeon_teammates", "class_name_tags", "class_prefix"),

  ...core("scoreCalculator", "dungeon_score"),
  scoreAlert("showTitle270", "sendMsg270", "dungeon_score.alert_s"),
  scoreAlert("showTitle300", "sendMsg300", "dungeon_score.alert_s_plus"),
  ...["sendMsg270", "sendMsg300"].map((name): Rule => ({
    from: known(`scoreCalculator.${name}`, false),
    to: "dungeon_score.party_chat",
    as: (_, src) => isOn(src, "scoreCalculator") && (src.get("scoreCalculator.sendMsg270") === true || src.get("scoreCalculator.sendMsg300") === true),
  })),
  scoreMessage("sendMsg270", "msg270", "/pc 270", "dungeon_score.message_s"),
  scoreMessage("sendMsg300", "msg300", "/pc 300", "dungeon_score.message_s_plus"),
  shownOnly("dungeonScoreElement", "dungeon_score"),
  ...position(["dungeonScoreElement"], "dungeon_score.position"),

  ...CLASS_COLORS.map(([name, fallback, to]): Rule =>
    ({ ...color("classColors", name, fallback, `dungeon_class_colors.${to}`), when: ["classColors"] })),

  ...part("freshTimer", "kuudra_splits", "fresh_timer"),
  flag("freshTimer", "send", false, "kuudra_splits.announce_fresh"),
  shownOnly("freshToolsTimerElement", "kuudra_splits"),
  shownOnly("freshToolsTimerElement", "kuudra_splits.fresh_timer"),
  ...core("kuudraHitbox", "kuudra_hitbox"),
  color("kuudraHitbox", "color", 0xffffff00, "kuudra_hitbox.kuudra_color"),
  ...core("kuudraWaypoints", "kuudra_waypoints"),
  color("kuudraWaypoints", "supplyColor", undefined, "kuudra_waypoints.supply_color"),
  color("kuudraWaypoints", "buildColor", undefined, "kuudra_waypoints.pile_color"),
  ...part("buildPileHighlight", "kuudra_waypoints", "build_piles"),
  color("buildPileHighlight", "color", 0x7fff0000, "kuudra_waypoints.pile_color"),
  ...["supplyHighlight", "dropOffHighlight"].map((key): Rule => ({ from: key, to: "kuudra_waypoints", as: as.ifTrue(true) })),
  ...anyOn(["supplyHighlight", "dropOffHighlight"], "kuudra_waypoints.supply_waypoints"),
  color("supplyHighlight", "color", 0xaa00ffff, "kuudra_waypoints.supply_color"),
  ...part("cratePriority", "kuudra_pearls", "crate_priority"),
  ...part("kuudraChestValue", "kuudra_profit", "reward_chest_profit"),
  value("kuudraChestValue", "petBonus", 0, "kuudra_profit.kuudra_pet_bonus", as.num),
  ...part("vesuviusSolver", "kuudra_profit", "vesuvius_solver"),

  ...bossPart("bossHighlight", "helpers[Inferno]", "highlights[Boss]", "inferno[Attunement Highlights]"),
  color("bossHighlight", "outlineColor", 0xff00ffff, "slayer.boss_color"),
  ...part("slayerMinibossHighlight", "slayer", "highlights[Minibosses]"),
  color("slayerMinibossHighlight", "outlineColor", 0xff00ffff, "slayer.miniboss_color"),
  ...part("slayerMinibossAlert", "slayer", "alerts[Miniboss]"),
  ...SLAYER_ELEMENTS.map((key) => shownOnly(key, "slayer")),
  ...position(SLAYER_ELEMENTS, "slayer.boss_hud"),
  ...bossPart("pillarAlert", "helpers[Inferno]", "inferno[Attunements and Pillars]"),
  ...part("noAttunementSpam", "slayer_cleanup", "hidden[Attunement and Hellion Chat]"),
  ...part("noSlayerBossParticles", "slayer_cleanup", "hidden[Particles During Your Boss]"),
  ...questPart("killTimer", "chat_messages[Kill Time]"),
  ...questPart("spawnTimer", "chat_messages[Spawn Time]"),
  ...part("spawnAlert", "slayer"),
  { from: "spawnAlert", to: "slayer.alerts[Spawn and Kill]", as: as.ifTrue(true) },
  ...questPart("cocoonAlert", "quest_alerts[Cocoon]"),
  shownOnly("slayerCocoonTimerElement", "slayer"),
  { ...shownOnly("slayerCocoonTimerElement", "slayer.quest_tracker"), merge: "combine" },
  shown("slayerCocoonTimerElement", "slayer.quest_alerts[Cocoon]"),
  ...bossPart("eggHitsDisplay", "helpers[Tarantula]", "tarantula[Egg Sac Hits]"),
  ...bossPart("beaconTracer", "helpers[Voidgloom]", "voidgloom[Beacons and Nukekubi]"),
  color("beaconTracer", "color", 0xff00ffff, "slayer.beacon_color"),
  ...bossPart("iceAlert", "helpers[Riftstalker]", "riftstalker[Holy Ice]"),
  ...bossPart("chaliceHighlight", "helpers[Riftstalker]"),
  ...bossPart("stakeAlert", "helpers[Riftstalker]"),

  ...part("abilityAlert", "pickaxe_ability", "ready_alert"),
  shownOnly("pickaxeAbilityTimerElement", "pickaxe_ability"),
  shown("pickaxeAbilityTimerElement", "pickaxe_ability.cooldown_hud"),
  joined("pickaxeAbilityTimerElement", "pickaxe_ability.ready_alert", (_, src) => (elementShown(src, "pickaxeAbilityTimerElement") ? false : SKIP)),
  ...position(["pickaxeAbilityTimerElement"], "pickaxe_ability.cooldown"),
  ...part("corpseHighlight", "mineshaft", "corpse_waypoints"),
  ...core("scathaMining", "scatha"),
  flag("scathaMining", "alert", false, "scatha.spawn_alert"),
  flag("scathaMining", "cooldown", false, "scatha.cooldown_alert"),
  ...part("endNodeHighlight", "zealots_and_nodes", "ender_nodes"),
  ...styledColor("endNodeHighlight", "style", "Filled", "outlineColor", 0xff00ff00, "color", 0xff00ff00, "zealots_and_nodes.node_color"),
  ...part("gemstoneDesyncFix", "mining_qol", "gemstone_desync_fix"),
  ...part("breakResetFix", "mining_qol", "break_reset_fix"),
  ...part("commissionHighlight", "commission_waypoints", "highlight_done"),

  ...core("mouseLock", "farming_mouse_lock"),
  bind("mouseLock", "keybind", "farming_mouse_lock.lock_key"),
  ...sectionRules(PLOT_SECTIONS, known("plotBorders.current", false), ["parts[Plot Border]"], (v, src) => isOn(src, "plotBorders") && v === true),
  color("plotBorders", "currentColor", 0xff55ff55, "plots.border_color"),
  ...sectionRules(PEST_SECTIONS, "plotBorders", ["show[Infested Plot Waypoints]"]),
  joined("plotBorders", "pests.show[Vacuum Trail Waypoint]", (v, src) => v === true && src.get("vacuumSolver") !== false),
  { ...flag("plotBorders", "infested", false, "pests.show[Infested Plot Borders]"), merge: "combine" },
  color("plotBorders", "infestedColor", 0xffff5555, "pests.infested_color"),
  ...sectionRules(PEST_SECTIONS, "vacuumSolver", ["show[Vacuum Trail Waypoint]", "show[Infested Plot Waypoints]"]),
  ...part("wateringHelper", "greenhouse_helper"),
  ...neverHad("wateringHelper", "greenhouse_helper", "mutation_spots", "growth_reminder", "dna_solver", "phantomleaf_solver"),
  flag("wateringHelper", "betterVisibility", true, "greenhouse_helper.water_labels"),
  flag("wateringHelper", "hideParticles", false, "greenhouse_helper.hide_watering_particles"),
  ...part("phantomleafSolver", "greenhouse_helper", "phantomleaf_solver"),

  ...SYSTEM_ELEMENTS.map((key) => shown(key, "system_info_hud")),
  shown("fpsElement", "system_info_hud.show_fps"),
  shown("pingElement", "system_info_hud.show_ping"),
  shown("dayElement", "system_info_hud.show_day"),
  shown("clockElement", "system_info_hud.show_clock"),
  value("clockElement", "format24", false, "system_info_hud.clock_format", as.ifTrue("24 hour", "12 hour")),
  ...position(SYSTEM_ELEMENTS, "system_info_hud.system_hud"),

  ...LAG_ELEMENTS.map((key) => shown(key, "system_info_hud")),
  ...anyShown(LAG_ELEMENTS, "system_info_hud.show_server_tps"),

  ...element("armorElement", "armor_hud", "armor_hud.hud"),
  ...element("inventoryElement", "inventory_hud", "inventory_hud.hud"),
  value("inventoryElement", "hideMode", "Disabled", "inventory_hud.hide_in_menus", as.map({ Disabled: false, Inventory: true, Any: true })),
  value("inventoryElement", "hideInF3", false, "inventory_hud.hide_f3", as.bool),
  ...element("quiverElement", "quiver_hud", "quiver_hud.hud"),
  value("quiverElement", "onlyBow", true, "quiver_hud.only_with_bow", as.bool),
  ...element("petDisplayElement", "pet_hud", "pet_hud.hud"),
  ...element("dungeonMapElement", "dungeon_map", "dungeon_map.map_hud"),
  value("dungeonMapElement", "playerNameDisplayMode", "Disabled", "dungeon_map.player_names", as.map({ Always: "always", LeapOnly: "holding leap", Disabled: "never" })),
  ...element("seaCreaturesElement", "barn_timer", "barn_timer.timer"),
  ...element("bobberElement", "bobber_timer", "bobber_timer.bobber_hud"),
  value("bobberElement", "timer", false, "bobber_timer.bobber_timer", (_, src) => elementShown(src, "bobberElement")),
  ...element("fishingBagElement", "fishing_bait", "fishing_bait.bait_hud"),
  shown("fishingBagElement", "fishing_bait.bait_display"),
  shownOnly("bobbinTimeElement", "fishing_extras"),
  ...position(["bobbinTimeElement"], "fishing_extras.bobbin_hud"),

  ...element("powerElement", "blessings_hud", "blessings_hud.hud"),
  { from: "powerElement", to: "blessings_hud.shown", as: (_, src) => (elementShown(src, "powerElement") ? ["Power"] : SKIP) },
  ...invincibilityTimers(),

  ...BOSS_TIMER_ELEMENTS.map((key) => shownOnly(key, "floor_boss_solvers")),
  ...anyShown(GOLDOR_ELEMENTS, "floor_boss_solvers.goldor_timers"),
  shown("padTimerElement", "floor_boss_solvers.storm_pad_timer"),
  shown("spiritBearTimerElement", "floor_boss_solvers.spirit_bear_timer"),
  ...position(BOSS_TIMER_ELEMENTS, "floor_boss_solvers.boss_timer_hud"),
];

const FEATURE_KEY = /^[a-z][A-Za-z0-9]*$/;
const DETECTION_MINIMUM = 3;
const HUD_FRAME_SETTING = /\.(added|shadow|hideInTablist|hideInF3|useBackground)$/;

const ownKeys = new Set([...rules.map((rule) => featureKey(rule.from))].filter((key) => !gsmFeatures.has(key)));

function flatten(features: [string, Record<string, unknown>][]): SourceValues {
  const values: SourceValues = new Map();
  for (const [key, settings] of features) {
    values.set(key, settings.enabled === true);
    for (const [name, setting] of Object.entries(settings)) {
      if (name !== "enabled") values.set(`${key}.${name}`, setting);
    }
  }
  for (const [path, fallback] of fallbacks) {
    if (values.has(featureKey(path)) && !values.has(path)) values.set(path, fallback);
  }
  return values;
}

function shortcuts(data: unknown): PortableShortcut[] {
  const out: PortableShortcut[] = [];
  for (const entry of list(data, "shortcuts")) {
    if (!isObject(entry) || typeof entry.shortcut !== "string") continue;
    const alias = entry.shortcut.trim().replace(/^\/+/, "").trim();
    const command = commandOf(entry.message);
    if (alias !== "" && command !== undefined) out.push({ alias, command });
  }
  return out;
}

const KEYBOARD_KEY = "key.keyboard.";
const MODIFIER_FREE = new Set(["Any", "None"]);

function hotkeys(data: unknown): PortableHotkey[] {
  const out: PortableHotkey[] = [];
  for (const entry of list(data, "binds")) {
    if (!isObject(entry) || entry.enabled === false || !unfiltered(entry)) continue;
    if (typeof entry.modifier === "string" && !MODIFIER_FREE.has(entry.modifier)) continue;
    const key = keyOf(entry.key);
    const command = commandOf(entry.command);
    if (key === undefined || key === UNBOUND || !key.startsWith(KEYBOARD_KEY) || command === undefined) continue;
    out.push({ key, command });
  }
  return out;
}

const INVENTORY_FRAME = { width: 176, height: 166 };
const SOURCE_BUTTON_SIZE = 20;
const BUTTON_SIZE = 18;

type Box = { left: number; top: number; width: number; height: number };

const overlaps = (a: Box, b: Box) =>
  a.left < b.left + b.width && a.left + a.width > b.left && a.top < b.top + b.height && a.top + a.height > b.top;

function inventoryButton(raw: Record<string, unknown>, command: string, screen: Screen): PortableInventoryButton | undefined {
  if (!finite(raw.x) || !finite(raw.y)) return undefined;
  const scaleX = finite(raw.scaleX) && raw.scaleX > 0 ? raw.scaleX : 1;
  const scaleY = finite(raw.scaleY) && raw.scaleY > 0 ? raw.scaleY : 1;
  const frame: Box = {
    left: Math.trunc((screen.width - INVENTORY_FRAME.width) / 2),
    top: Math.trunc((screen.height - INVENTORY_FRAME.height) / 2),
    ...INVENTORY_FRAME,
  };
  const width = Math.trunc(SOURCE_BUTTON_SIZE * scaleX);
  const height = Math.trunc(SOURCE_BUTTON_SIZE * scaleY);
  const left = Math.trunc(raw.x * screen.width);
  let top = raw.y * screen.height;
  if (raw.snapPosition !== false && overlaps({ left, top: Math.trunc(top), width, height }, frame)) {
    const above = Math.floor(frame.top - SOURCE_BUTTON_SIZE * scaleX) - 1;
    const below = frame.top + frame.height;
    top = Math.abs(top - above) <= Math.abs(top - below) ? above : below;
  }
  const box: Box = {
    left: left + Math.round((width - BUTTON_SIZE) / 2),
    top: Math.trunc(top) + Math.round((height - BUTTON_SIZE) / 2),
    width: BUTTON_SIZE,
    height: BUTTON_SIZE,
  };
  if (overlaps(box, frame)) return undefined;
  const right = box.left + BUTTON_SIZE / 2 > frame.left + frame.width / 2;
  const bottom = box.top + BUTTON_SIZE / 2 > frame.top + frame.height / 2;
  const item = raw.model ?? (isObject(raw.stack) ? raw.stack.id : undefined);
  const icon = typeof item === "string" && item.trim() !== "" ? item.trim().toLowerCase() : undefined;
  return {
    x: box.left - (right ? frame.left + frame.width : frame.left),
    y: box.top - (bottom ? frame.top + frame.height : frame.top),
    anchor: `${bottom ? "BOTTOM" : "TOP"}_${right ? "RIGHT" : "LEFT"}`,
    ...(icon ? { icon } : {}),
    command,
  };
}

function inventoryButtons(data: unknown, context: Context): PortableInventoryButton[] {
  const out: PortableInventoryButton[] = [];
  for (const entry of list(data, "buttons")) {
    if (!isObject(entry)) continue;
    const command = commandOf(entry.command);
    if (command === undefined) continue;
    const button = inventoryButton(entry, command, context.screen);
    if (button) out.push(button);
  }
  return out;
}

export const nofrills: Source = {
  id: "nofrills",
  label: "NoFrills",
  where: "config/NoFrills/Configuration.json",
  read({ path, json }) {
    if (!isObject(json)) return undefined;
    const features = Object.entries(json);
    if (!features.every((entry): entry is [string, Record<string, unknown>] => isObject(entry[1]))) return undefined;
    if (!pathEndsWith(path, "nofrills/configuration.json")) {
      if (!features.every(([key]) => FEATURE_KEY.test(key))) return undefined;
      if (features.filter(([key]) => ownKeys.has(key)).length < DETECTION_MINIMUM) return undefined;
    }
    return { values: flatten(features) };
  },
  rules,
  portable(values, context): PortableData {
    return {
      shortcuts: shortcuts(values.get("commandShortcuts.data")),
      hotkeys: hotkeys(values.get("customKeybinds.data")),
      inventoryButtons: inventoryButtons(values.get("inventoryButtons.data"), context),
    };
  },
  ignoresUnmapped: (path) => HUD_FRAME_SETTING.test(path) || path.endsWith("Vanilla"),
};
