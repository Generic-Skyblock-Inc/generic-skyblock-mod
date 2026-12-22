export const SETUP_IDS = [
  "shortcuts", "hotkeys", "chat-tabs", "inventory-buttons", "item-favourites", "waypoint-groups", "dungeon-waypoints", "secret-routes",
] as const;
export type SetupId = (typeof SETUP_IDS)[number];

export type PortableShortcut = { alias: string; command: string };
export type PortableHotkey = { key: string; command: string };
export type PortableWaypoint = { x: number; y: number; z: number; name?: string };
export type PortableWaypointGroup = {
  name: string;
  island: string;
  color?: number;
  ordered?: boolean;
  enabled?: boolean;
  waypoints: PortableWaypoint[];
};
export type PortableInventoryButton = {
  x: number;
  y: number;
  anchor?: "TOP_LEFT" | "TOP_RIGHT" | "BOTTOM_LEFT" | "BOTTOM_RIGHT";
  icon?: string;
  command: string;
  size?: number;
};

export type PortableData = {
  shortcuts?: PortableShortcut[];
  hotkeys?: PortableHotkey[];
  waypointGroups?: PortableWaypointGroup[];
  inventoryButtons?: PortableInventoryButton[];
};

export type SetupSummary = { id: SetupId; kept: number; dropped: number };

export type ShortcutSection = Record<string, string>;
export type SavedHotkey = { key: string; command: string; islands: string[] };
export type HotkeySection = { hotkeys: SavedHotkey[] };
export type ButtonAnchor = "TOP_LEFT" | "TOP_RIGHT" | "BOTTOM_LEFT" | "BOTTOM_RIGHT";
export type SavedInventoryButton = { x: number; y: number; anchor: ButtonAnchor; icon: string; command: string; size?: number };
export type InventoryButtonSection = { buttons: SavedInventoryButton[] };
export type SavedWaypoint = { x: number; y: number; z: number; name?: string };
export type SavedWaypointGroup = {
  name: string;
  island: string;
  enabled: boolean;
  color: number;
  waypoints: SavedWaypoint[];
  ordered: boolean;
};
export type WaypointGroupSection = { groups: SavedWaypointGroup[] };

export type Setups = {
  shortcuts?: ShortcutSection;
  hotkeys?: HotkeySection;
  "inventory-buttons"?: InventoryButtonSection;
  "waypoint-groups"?: WaypointGroupSection;
};

export function mergePortable(a: PortableData, b: PortableData): PortableData {
  return {
    shortcuts: [...(a.shortcuts ?? []), ...(b.shortcuts ?? [])],
    hotkeys: [...(a.hotkeys ?? []), ...(b.hotkeys ?? [])],
    waypointGroups: [...(a.waypointGroups ?? []), ...(b.waypointGroups ?? [])],
    inventoryButtons: [...(a.inventoryButtons ?? []), ...(b.inventoryButtons ?? [])],
  };
}

type CodeRange = readonly [first: number, last: number];

const SECTION_SIGN = String.fromCharCode(0xa7);
const ISO_CONTROL_RANGES: readonly CodeRange[] = [[0x00, 0x1f], [0x7f, 0x9f]];
const KOTLIN_WHITESPACE_RANGES: readonly CodeRange[] = [
  [0x09, 0x0d], [0x1c, 0x20], [0xa0, 0xa0], [0x1680, 0x1680], [0x2000, 0x200a], [0x2028, 0x2029], [0x202f, 0x202f], [0x205f, 0x205f],
  [0x3000, 0x3000],
];
const JAVA_REGEX_LINE_TERMINATORS: readonly number[] = [0x0a, 0x0d, 0x85, 0x2028, 0x2029];
const GSM_LINE_BREAKS: readonly number[] = [0x0a, 0x0b, 0x0c, 0x0d, 0x85, 0x2028, 0x2029];
const loneSurrogates = /\p{Surrogate}/gu;

function inRanges(char: string, ranges: readonly CodeRange[]): boolean {
  const code = char.charCodeAt(0);
  return ranges.some(([first, last]) => code >= first && code <= last);
}

const isIsoControl = (char: string): boolean => inRanges(char, ISO_CONTROL_RANGES);
const isWhitespace = (char: string): boolean => inRanges(char, KOTLIN_WHITESPACE_RANGES);
const isSlashOrWhitespace = (char: string): boolean => char === "/" || isWhitespace(char);
const isSectionSignOrControl = (char: string): boolean => char === SECTION_SIGN || isIsoControl(char);
const isGsmLineBreak = (char: string): boolean => GSM_LINE_BREAKS.includes(char.charCodeAt(0));

function withoutChars(text: string, drop: (char: string) => boolean): string {
  let kept = "";
  for (let index = 0; index < text.length; index++) {
    if (!drop(text[index])) kept += text[index];
  }
  return kept;
}

function trimStartWhile(text: string, drop: (char: string) => boolean): string {
  let start = 0;
  while (start < text.length && drop(text[start])) start++;
  return text.slice(start);
}

function trimEndWhile(text: string, drop: (char: string) => boolean): string {
  let end = text.length;
  while (end > 0 && drop(text[end - 1])) end--;
  return text.slice(0, end);
}

function trim(text: string): string {
  return trimEndWhile(trimStartWhile(text, isWhitespace), isWhitespace);
}

function withoutLoneSurrogates(text: string): string {
  return text.replace(loneSurrogates, "");
}

function take(text: string, length: number): string {
  return withoutLoneSurrogates(text.slice(0, length));
}

function stripFormatting(text: string): string {
  let plain = "";
  let index = 0;
  while (index < text.length) {
    const formatted = text[index] === SECTION_SIGN ? text.codePointAt(index + 1) : undefined;
    if (formatted !== undefined && !JAVA_REGEX_LINE_TERMINATORS.includes(formatted)) {
      index += 1 + String.fromCodePoint(formatted).length;
    } else {
      plain += text[index];
      index++;
    }
  }
  return plain;
}

const MINECRAFT_MAX_USER_INPUT_COMMAND_LENGTH = 32500;

function sanitizeCommand(raw: string): string | undefined {
  const visible = withoutChars(stripFormatting(withoutLoneSurrogates(raw)), isSectionSignOrControl);
  const clean = trimEndWhile(trimStartWhile(visible, isSlashOrWhitespace), isWhitespace);
  return clean === "" ? undefined : clean;
}

function typedCommand(raw: unknown): string | undefined {
  if (typeof raw !== "string") return undefined;
  const clean = sanitizeCommand(raw);
  return clean !== undefined && clean.length <= MINECRAFT_MAX_USER_INPUT_COMMAND_LENGTH ? clean : undefined;
}

const GSM_COMMAND = "gsm";
const aliasPattern = /^[a-z0-9_-]+$/;

function aliasName(raw: unknown): string | undefined {
  if (typeof raw !== "string") return undefined;
  const typed = trim(raw);
  const name = trim(typed.startsWith("/") ? typed.slice(1) : typed).toLowerCase();
  return aliasPattern.test(name) && name !== GSM_COMMAND ? name : undefined;
}

function shortcutAliases(shortcuts: readonly PortableShortcut[]): Map<string, string> {
  const aliases = new Map<string, string>();
  for (const shortcut of shortcuts) {
    const name = aliasName(shortcut.alias);
    const command = typedCommand(shortcut.command);
    if (name === undefined || command === undefined || aliases.has(name)) continue;
    aliases.set(name, command);
  }
  return aliases;
}

function numbered(prefix: string, first: number, last: number): string[] {
  return Array.from({ length: last - first + 1 }, (_, offset) => `${prefix}${first + offset}`);
}

const KEYBOARD_KEYS: readonly string[] = [
  ..."0123456789abcdefghijklmnopqrstuvwxyz",
  ...numbered("f", 1, 24),
  ...numbered("keypad.", 0, 9),
  "keypad.add", "keypad.decimal", "keypad.enter", "keypad.equal", "keypad.multiply", "keypad.divide", "keypad.subtract",
  "num.lock", "down", "left", "right", "up",
  "apostrophe", "backslash", "comma", "equal", "grave.accent", "left.bracket", "minus", "period", "right.bracket", "semicolon", "slash",
  "space", "tab",
  "left.alt", "left.control", "left.shift", "left.win", "right.alt", "right.control", "right.shift", "right.win",
  "enter", "escape", "backspace", "delete", "end", "home", "insert", "page.down", "page.up",
  "caps.lock", "pause", "scroll.lock", "menu", "print.screen", "world.1", "world.2",
];
const MOUSE_BUTTONS: readonly string[] = ["left", "right", "middle", "4", "5", "6", "7", "8"];
const BINDABLE_KEYS: ReadonlySet<string> = new Set([
  ...KEYBOARD_KEYS.map((key) => `key.keyboard.${key}`),
  ...MOUSE_BUTTONS.map((button) => `key.mouse.${button}`),
]);

function bindableKey(raw: unknown): string | undefined {
  if (typeof raw !== "string") return undefined;
  const name = trim(raw).toLowerCase();
  return BINDABLE_KEYS.has(name) ? name : undefined;
}

function savedHotkeys(hotkeys: readonly PortableHotkey[]): SavedHotkey[] {
  const saved: SavedHotkey[] = [];
  const seen = new Set<string>();
  for (const hotkey of hotkeys) {
    const key = bindableKey(hotkey.key);
    const command = typedCommand(hotkey.command);
    if (key === undefined || command === undefined) continue;
    const identity = JSON.stringify([key, command]);
    if (seen.has(identity)) continue;
    seen.add(identity);
    saved.push({ key, command, islands: [] });
  }
  return saved;
}

const MAX_BUTTONS = 64;
const MAX_BUTTON_COMMAND_LENGTH = 256;
const MAX_SENT_COMMAND_LENGTH = 255;
const MAX_BUTTON_OFFSET = 4096;
const DEFAULT_BUTTON_ICON = "barrier";
const DEFAULT_BUTTON_SIZE = 18;
const MIN_BUTTON_SIZE = 12;
const MAX_BUTTON_SIZE = 64;
const BUTTON_ANCHORS: readonly ButtonAnchor[] = ["TOP_LEFT", "TOP_RIGHT", "BOTTOM_LEFT", "BOTTOM_RIGHT"];
const vanillaItemId = /^(?:minecraft:)?[a-z0-9_]+$/;

function isSentByGsm(command: string): boolean {
  if (withoutChars(command, isGsmLineBreak) !== command) return false;
  const outgoing = trim(withoutChars(stripFormatting(command), isSectionSignOrControl));
  const sent = trimStartWhile(outgoing, isSlashOrWhitespace);
  return sent !== "" && sent.length <= MAX_SENT_COMMAND_LENGTH;
}

function buttonCommand(raw: unknown): string | undefined {
  if (typeof raw !== "string") return undefined;
  const command = trimStartWhile(trim(withoutChars(withoutLoneSurrogates(raw), isIsoControl)), isSlashOrWhitespace);
  return command.length <= MAX_BUTTON_COMMAND_LENGTH && isSentByGsm(command) ? command : undefined;
}

function buttonIcon(raw: unknown): string {
  if (typeof raw !== "string") return DEFAULT_BUTTON_ICON;
  const icon = trim(raw).toLowerCase();
  return vanillaItemId.test(icon) ? icon : DEFAULT_BUTTON_ICON;
}

function buttonOffset(raw: unknown): number | undefined {
  if (typeof raw !== "number" || !Number.isFinite(raw)) return undefined;
  return Math.min(MAX_BUTTON_OFFSET, Math.max(-MAX_BUTTON_OFFSET, Math.round(raw))) + 0;
}

function savedButtons(buttons: readonly PortableInventoryButton[]): SavedInventoryButton[] {
  const saved: SavedInventoryButton[] = [];
  const seen = new Set<string>();
  for (const button of buttons) {
    if (saved.length === MAX_BUTTONS) break;
    const x = buttonOffset(button.x);
    const y = buttonOffset(button.y);
    const anchor = button.anchor ?? "TOP_LEFT";
    const command = buttonCommand(button.command);
    if (x === undefined || y === undefined || command === undefined || !BUTTON_ANCHORS.includes(anchor)) continue;
    const size = Math.min(MAX_BUTTON_SIZE, Math.max(MIN_BUTTON_SIZE, button.size ?? DEFAULT_BUTTON_SIZE));
    const clean: SavedInventoryButton = {
      x, y, anchor, icon: buttonIcon(button.icon), command, ...(size === DEFAULT_BUTTON_SIZE ? {} : { size }),
    };
    const identity = JSON.stringify(clean);
    if (seen.has(identity)) continue;
    seen.add(identity);
    saved.push(clean);
  }
  return saved;
}

type GsmIsland = { island: string; mode: string; names: readonly string[] };

const GSM_ISLANDS: readonly GsmIsland[] = [
  { island: "PRIVATE_ISLAND", mode: "dynamic", names: ["Private Island", "Your Island"] },
  {
    island: "HUB", mode: "hub",
    names: [
      "Hub", "Village", "Bazaar Alley", "Bank", "Carnival", "Coal Mine", "Forest", "Foraging Camp", "Graveyard", "Mountain", "Ruins",
      "Wilderness", "Fisherman's Hut", "Farmhouse", "Mining District", "Unincorporated",
    ],
  },
  { island: "DARK_AUCTION", mode: "dark_auction", names: ["Dark Auction"] },
  {
    island: "FARMING_ISLANDS", mode: "farming_1",
    names: [
      "The Farming Islands", "Farming Islands", "The Barn", "Mushroom Desert", "Desert Settlement", "Desert Mountain", "Oasis",
      "Mushroom Gorge", "Glowing Mushroom Cave", "Overgrown Mushroom Cave",
    ],
  },
  { island: "THE_PARK", mode: "foraging_1", names: ["The Park", "Birch Park", "Spruce Woods", "Dark Thicket", "Savanna Woodland", "Jungle Island"] },
  { island: "GOLD_MINE", mode: "mining_1", names: ["Gold Mine"] },
  {
    island: "DEEP_CAVERNS", mode: "mining_2",
    names: ["Deep Caverns", "Gunpowder Mines", "Lapis Quarry", "Pigmen's Den", "Slimehill", "Diamond Reserve", "Obsidian Sanctuary"],
  },
  {
    island: "DWARVEN_MINES", mode: "mining_3",
    names: [
      "Dwarven Mines", "Dwarven Village", "The Mist", "Royal Palace", "The Forge", "Forge Basin", "Royal Mines", "Upper Mines",
      "Cliffside Veins", "Far Reserve", "Goblin Burrows", "Great Ice Wall", "Lava Springs", "Rampart's Quarry",
    ],
  },
  {
    island: "CRYSTAL_HOLLOWS", mode: "crystal_hollows",
    names: [
      "Crystal Hollows", "Mithril Deposits", "Goblin Holdout", "Jungle", "Precursor Remnants", "Magma Fields", "Crystal Nucleus",
      "Mines of Divan", "Jungle Temple", "Lost Precursor City", "Goblin Queen's Den", "Fairy Grotto", "Khazad-dûm",
    ],
  },
  { island: "GLACITE_TUNNELS", mode: "mining_3", names: ["Glacite Tunnels", "Great Glacite Lake", "Dwarven Base Camp", "Fossil Research Center"] },
  { island: "MINESHAFT", mode: "mineshaft", names: ["Mineshaft", "Glacite Mineshafts"] },
  { island: "SPIDERS_DEN", mode: "combat_1", names: ["Spider's Den", "Arachne's Sanctuary", "Arachne's Burrow", "Spider Mound", "Gravel Mines"] },
  { island: "THE_END", mode: "combat_3", names: ["The End", "Dragon's Nest", "Void Sepulture", "Void Slate", "Zealot Bruiser Hideout"] },
  {
    island: "CRIMSON_ISLE", mode: "crimson_isle",
    names: [
      "Crimson Isle", "Stronghold", "Barbarian Outpost", "Scarleton", "Scarleton Plaza", "Dragontail", "Burning Desert",
      "Blazing Volcano", "Cathedral", "Crimson Fields", "Dojo", "Magma Chamber", "Mystic Marsh", "Smoldering Tomb", "The Bastion",
      "The Wasteland",
    ],
  },
  { island: "GARDEN", mode: "garden", names: ["Garden", "The Garden", "Garden Guest"] },
  { island: "DUNGEON_HUB", mode: "dungeon_hub", names: ["Dungeon Hub"] },
  { island: "CATACOMBS", mode: "dungeon", names: ["Catacombs", "The Catacombs", "Dungeon", "Dungeons"] },
  { island: "KUUDRA", mode: "kuudra", names: ["Kuudra", "Kuudra's Hollow"] },
  {
    island: "RIFT", mode: "rift",
    names: [
      "The Rift", "Rift", "Rift Dimension", "Wyld Woods", "Black Lagoon", "Village Plaza", "West Village", "Living Cave",
      "Living Stillness", "Dreadfarm", "Mirrorverse", "Mountaintop", "Photon Pathway", "Rift Gallery", "Stillgore Château",
      "Walk of Fame",
    ],
  },
  { island: "BACKWATER_BAYOU", mode: "fishing_1", names: ["Backwater Bayou"] },
  { island: "LOTUS_ATOLL", mode: "lotus_atoll", names: ["Lotus Atoll", "Lotus Highlands", "Lotus Eater's Cave", "Tewtil Tunnel"] },
  {
    island: "GALATEA", mode: "foraging_2",
    names: [
      "Galatea", "Moonglade Marsh", "Moonglade's Edge", "Tangleburg", "Tangleburg's Path", "Ancient Ruins", "Dive-Ember Pass",
      "Driptoad Delve", "Driptoad Pass", "Drowned Reliquary", "Evergreen Plateau", "Forest Temple", "Kelpwoven Tunnels",
      "Murkwater Depths", "Murkwater Loch", "Murkwater Shallows", "North Reaches", "North Wetlands", "Reefguard Pass",
      "Side-Ember Way", "South Wetlands", "Southern Reaches", "Squid Cave", "Stride-Ember Fissure", "Tomb Floodway", "Tranquil Pass",
      "Verdant Summit", "West Reaches", "Westbound Wetlands", "Wyrmgrove Tomb",
    ],
  },
  {
    island: "TORRHUS_CANYON", mode: "foraging_3",
    names: [
      "Torrhus Canyon", "Torrhus Springs", "Torrhus Heights", "Desert Temple", "Ant's Cave", "Hotspot Haven", "Spring Depths",
      "Spring Path", "Spring Shallows", "Critter Safari Entrance",
    ],
  },
  {
    island: "JERRYS_WORKSHOP", mode: "winter",
    names: ["Jerry's Workshop", "Jerry Pond", "Sunken Jerry Pond", "Mount Jerry", "Glacial Cave", "Hot Springs", "Reflective Pond"],
  },
  { island: "CRITTER_SAFARI", mode: "safari", names: ["Critter Safari", "Safari", "Cavern Biome", "Forest Biome", "Haunted Biome", "Icy Biome"] },
];

const OTHER_MOD_ISLAND_NAMES: Readonly<Record<string, string>> = {
  instanced: "kuudra",
  PRIVATE_ISLAND_GUEST: "dynamic",
  Home: "dynamic",
  THE_FARMING_ISLAND: "farming_1",
  FarmingIsland: "farming_1",
  Park: "foraging_1",
  GOLD_MINES: "mining_1",
  SPIDER_DEN: "combat_1",
  End: "combat_3",
  WINTER_ISLAND: "winter",
  JerryWorkshop: "winter",
  KUUDRA_ARENA: "kuudra",
  KuudraHollow: "kuudra",
};

const notLetterOrDigit = /[^\p{L}\p{N}]+/gu;

function islandKey(name: string): string {
  return stripFormatting(name).toLowerCase().replace(notLetterOrDigit, "");
}

function islandModesByKey(): Map<string, string> {
  const modes = new Map<string, string>();
  const add = (name: string, mode: string): void => {
    const key = islandKey(name);
    const known = modes.get(key);
    if (known !== undefined && known !== mode) throw new Error(`island name ${name} means both ${known} and ${mode}`);
    modes.set(key, mode);
  };
  for (const { island, mode, names } of GSM_ISLANDS) {
    add(mode, mode);
    add(island, mode);
    for (const name of names) add(name, mode);
  }
  for (const [name, mode] of Object.entries(OTHER_MOD_ISLAND_NAMES)) add(name, mode);
  return modes;
}

const ISLAND_MODES = islandModesByKey();

export function resolveIslandMode(island: string): string | undefined {
  return ISLAND_MODES.get(islandKey(island));
}

const DEFAULT_GROUP_COLOR = 0xff55ff55 | 0;
const OPAQUE = 0xff000000 | 0;
const MAX_LABEL_LENGTH = 48;
const MAX_GROUP_NAME_LENGTH = 32;
const MAX_WAYPOINTS = 2000;
const UNNAMED_GROUP = "imported";
const MAX_XZ = 30_000_000;
const MAX_Y = 2048;
const MIN_COLOR = -0x80000000;
const MAX_COLOR = 0xffffffff;

function cleanLabel(raw: string): string | undefined {
  const label = take(trim(withoutChars(stripFormatting(withoutLoneSurrogates(raw)), isIsoControl)), MAX_LABEL_LENGTH);
  return label === "" ? undefined : label;
}

function cleanGroupName(raw: string): string | undefined {
  const label = cleanLabel(raw);
  if (label === undefined) return undefined;
  const name = trim(take(label, MAX_GROUP_NAME_LENGTH));
  return name === "" ? undefined : name;
}

function blockCoordinate(raw: unknown, limit: number): number | undefined {
  if (typeof raw !== "number" || !Number.isFinite(raw)) return undefined;
  const block = Math.floor(raw) + 0;
  return block >= -limit && block <= limit ? block : undefined;
}

function savedWaypoint(point: PortableWaypoint): SavedWaypoint | undefined {
  const x = blockCoordinate(point.x, MAX_XZ);
  const y = blockCoordinate(point.y, MAX_Y);
  const z = blockCoordinate(point.z, MAX_XZ);
  if (x === undefined || y === undefined || z === undefined) return undefined;
  const name = typeof point.name === "string" ? cleanLabel(point.name) : undefined;
  return name === undefined ? { x, y, z } : { x, y, z, name };
}

function savedWaypoints(points: readonly PortableWaypoint[]): SavedWaypoint[] {
  const saved: SavedWaypoint[] = [];
  for (const point of points) {
    if (saved.length === MAX_WAYPOINTS) break;
    const waypoint = savedWaypoint(point);
    if (waypoint !== undefined) saved.push(waypoint);
  }
  return saved;
}

function groupColor(raw: unknown): number {
  const usable = typeof raw === "number" && Number.isInteger(raw) && raw >= MIN_COLOR && raw <= MAX_COLOR;
  return usable ? raw | OPAQUE : DEFAULT_GROUP_COLOR;
}

function cleanGroup(group: PortableWaypointGroup): SavedWaypointGroup | undefined {
  const island = typeof group.island === "string" ? resolveIslandMode(group.island) : undefined;
  if (island === undefined || !Array.isArray(group.waypoints)) return undefined;
  const waypoints = savedWaypoints(group.waypoints);
  if (waypoints.length === 0) return undefined;
  const name = typeof group.name === "string" ? cleanGroupName(group.name) : undefined;
  return {
    name: name ?? UNNAMED_GROUP,
    island,
    enabled: group.enabled !== false,
    color: groupColor(group.color),
    waypoints,
    ordered: group.ordered === true,
  };
}

function savedGroups(groups: readonly PortableWaypointGroup[]): SavedWaypointGroup[] {
  const saved: SavedWaypointGroup[] = [];
  const seen = new Set<string>();
  const takenNames = new Set<string>();
  const nameKey = (island: string, name: string): string => JSON.stringify([island, trim(name).toLowerCase()]);
  for (const group of groups) {
    const clean = cleanGroup(group);
    if (clean === undefined) continue;
    const identity = JSON.stringify(clean);
    if (seen.has(identity)) continue;
    seen.add(identity);
    let name = clean.name;
    for (let copy = 2; takenNames.has(nameKey(clean.island, name)); copy++) name = `${clean.name} ${copy}`;
    takenNames.add(nameKey(clean.island, name));
    saved.push({ ...clean, name });
  }
  return saved;
}

export function buildSetups(data: PortableData): { setups: Setups; summary: SetupSummary[] } {
  const setups: Setups = {};
  const summary: SetupSummary[] = [];
  const count = (id: SetupId, offered: number, kept: number): void => {
    if (offered > 0) summary.push({ id, kept, dropped: offered - kept });
  };

  const shortcuts = data.shortcuts ?? [];
  const aliases = shortcutAliases(shortcuts);
  if (aliases.size > 0) setups.shortcuts = Object.fromEntries(aliases);
  count("shortcuts", shortcuts.length, aliases.size);

  const hotkeys = data.hotkeys ?? [];
  const keptHotkeys = savedHotkeys(hotkeys);
  if (keptHotkeys.length > 0) setups.hotkeys = { hotkeys: keptHotkeys };
  count("hotkeys", hotkeys.length, keptHotkeys.length);

  const buttons = data.inventoryButtons ?? [];
  const keptButtons = savedButtons(buttons);
  if (keptButtons.length > 0) setups["inventory-buttons"] = { buttons: keptButtons };
  count("inventory-buttons", buttons.length, keptButtons.length);

  const groups = data.waypointGroups ?? [];
  const keptGroups = savedGroups(groups);
  if (keptGroups.length > 0) setups["waypoint-groups"] = { groups: keptGroups };
  count("waypoint-groups", groups.length, keptGroups.length);

  return { setups, summary };
}
