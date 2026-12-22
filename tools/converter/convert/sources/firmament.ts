import {
  argb, as, CHAT_TOOL_SECTIONS, finite, hud as hudValue, isObject, keyName, mouseName, sectionRules, SKIP,
  type Convert, type Reading, type Rule, type Source, type SourceValues,
} from "../engine.ts";
import type { PortableData, PortableHotkey, PortableInventoryButton } from "../setups.ts";

const CONFIG_PROPERTIES: Record<string, string[]> = {
  "anniversary": ["shiny-pigs", "pig-hud"],
  "auto-completions": ["warp-complete", "warp-is"],
  "block-zapper-overlay": ["block-zapper-overlay", "color", "undo-key"],
  "bonemerang-overlay": ["bonemerang-overlay", "bonemerang-overlay-hud", "highlight-hit-entities"],
  "carnival": ["bombs-solver", "tutorials"],
  "centuryraffle": ["highlight-cake-players"],
  "chat-links": ["links-enabled", "image-enabled", "allow-all-hosts", "allowed-hosts", "position"],
  "commissions": ["highlight-completed"],
  "composter": ["no-more-noises"],
  "configconfig": ["enable-yacl", "enable-moulconfig", "wide-moulconfig"],
  "copy-chat": ["copy-chat"],
  "custom-skyblock-textures": [
    "enabled", "skulls-enabled", "cache-forever", "cache-duration", "model-overrides", "armor-overrides", "block-overrides",
    "legacy-minecraft-path-support", "legacy-cit", "recolor-text", "screen-layouts",
  ],
  "developer": ["auto-rebuild"],
  "developer-capes": ["show-cape"],
  "diana": ["ancestral-spade", "ancestral-teleport", "nearby-waypoints"],
  "etherwarp-overlay": [
    "etherwarp-overlay", "only-show-while-sneaking", "cube", "cube-colour", "cube-colour-fail", "cube-colour-tooclose",
    "cube-colour-toofar", "wireframe", "failure-text",
  ],
  "fairy-souls": ["show"],
  "fixes": [
    "player-skins", "auto-sprint", "auto-sprint-keybinding", "auto-sprint-underwater", "auto-sprint-hud-toggle", "auto-sprint-hud",
    "peek-chat", "peek-chat-scroll", "hide-mob-effects", "hide-potion-effects-hud", "disable-hurt-cam", "hide-slot-highlights",
    "hide-recipe-book", "hide-off-hand",
  ],
  "hud": ["day-count", "day-count-hud", "fps-count", "fps-count-hud", "ping-count", "ping-count-hud"],
  "inventory-buttons-config": ["hover-text", "only-inv"],
  "item-hotkeys": ["global-trade-interface"],
  "item-rarity-cosmetics": ["background", "background-hotbar"],
  "jade-integration": ["progress", "blocks"],
  "junk-highlighter": ["regex", "highlight"],
  "lore-timers": ["show", "show-creation", "format"],
  "missing-enchantments": ["enabled", "show-missing-enchantments", "show-upgradable-enchantments", "show-conflicting-enchantments"],
  "party-commands": ["enable", "cooldown", "ignore-own"],
  "pets": ["highlight-pet", "pet-overlay", "pet-overlay-hud", "pet-overlay-hud-style"],
  "pickaxe-info": [
    "ability-cooldown", "disable-in-dungeons", "show-on-tools", "ability-scale", "ability-colour", "ability-cooldown-toast", "fuel-bar",
  ],
  "power-user": [
    "show-item-id", "copy-item-id", "copy-texture-pack-id", "copy-nbt-data", "copy-lore", "copy-skull-texture", "entity-data",
    "copy-item-stack", "copy-title", "export-item-stack", "export-recipe", "export-npc-location", "highlight-non-overlay",
    "dont-highlight-semicolon-items", "slot-numbers", "copy-animated-skins",
  ],
  "price-data": ["enable-always", "enable-keybind", "stack-size-keybind", "avg-lowest-bin-days", "bz-price-type"],
  "pristine-profit": ["timeout", "position", "fine-gemstones"],
  "quick-commands": ["join", "dh"],
  "repo": [
    "username", "reponame", "branch", "autoUpdate", "enable-rei", "disable-item-groups", "enable-super-craft",
    "warn-for-missing-item-list-mod", "perfect-renders",
  ],
  "save-cursor-position": ["enable", "tolerance"],
  "slot-locking": [
    "lock", "lock-uuid", "bind", "lock-bind", "require-quick-move", "bind-render", "bind-only-in-inv", "multi-bind", "hunting-box",
    "drop-in-dungeons", "drop-message", "drop-sound",
  ],
  "storage-overlay": [
    "always-replace", "outline-active-page", "outline-active-page-colour", "inactive-page-tooltips", "rows", "height", "retain-scroll",
    "scroll-speed", "inverse-scroll", "padding", "margin", "block-item-scrolling", "highlight-search-results",
    "highlight-search-results-colour",
  ],
  "wardrobe-keybinds": [
    "wardrobe-keybinds", "change-page", "next-page", "previous-page", "slot-1", "slot-2", "slot-3", "slot-4", "slot-5", "slot-6",
    "slot-7", "slot-8", "slot-9", "allow-unequipping",
  ],
  "waypoints": ["temp-waypoint-duration", "show-index", "skip-to-nearest", "reset-order-on-swap"],
};

const MACROS = "storage.macros.comboActions";
const BUTTONS = "storage.inventory-buttons.buttons";
const LOCK_KEY = "slot-locking.lock";
const LEGACY_BACKUP_FOLDER = "firmament-legacy-config-";

const UNBOUND = "";

function gsmKey(binding: unknown): string | undefined {
  if (!isObject(binding) || !isObject(binding.modifiers) || binding.modifiers.modifiers !== 0) return undefined;
  const button = binding.button;
  if (button === null) return UNBOUND;
  if (!isObject(button)) return undefined;
  const name = finite(button.keyCode) ? keyName(button.keyCode) : finite(button.mouse) ? mouseName(button.mouse) : undefined;
  return name === "key.keyboard.unknown" ? UNBOUND : name;
}

const key: Convert = (v) => gsmKey(v) ?? SKIP;

const bound: Convert = (v) => {
  const name = gsmKey(v);
  return name === undefined ? SKIP : name !== UNBOUND;
};

const unlessChatToolsOn: Convert = (v, source, context) =>
  source.get("copy-chat.copy-chat") === true || bound(source.get("fixes.peek-chat"), source, context) === true
    ? SKIP
    : as.whenOn(as.bool, false)(v, source, context);

const onlyWhileShiftHeld: Convert = (v) => {
  const name = gsmKey(v);
  if (name === UNBOUND) return false;
  return name === "key.keyboard.left.shift" || name === "key.keyboard.right.shift" ? true : SKIP;
};

const offWhenUnbound: Convert = (v) => (gsmKey(v) === UNBOUND ? false : SKIP);

const trueOnlyWith = (switchPath: string): Convert => (v, src) =>
  typeof v !== "boolean" || (v && src.get(switchPath) !== true) ? SKIP : v;

const bindKeyApartFromLock: Convert = (v, src) => {
  const name = gsmKey(v);
  if (name === undefined) return SKIP;
  return name !== UNBOUND && name === gsmKey(src.get(LOCK_KEY)) ? SKIP : name;
};

const bindsApartFromLock: Convert = (v, src, context) => {
  const name = bindKeyApartFromLock(v, src, context);
  return name === SKIP ? SKIP : name !== UNBOUND;
};

type StaticColour = { alpha: number; red: number; green: number; blue: number };

const f32 = Math.fround;
const channel = (level: number) => Math.floor(f32(f32(level * 255) + 0.5));

function hsbToRgb(hue: number, saturation: number, brightness: number): [number, number, number] {
  if (saturation === 0) return [channel(brightness), channel(brightness), channel(brightness)];
  const sector = f32(f32(hue - Math.floor(hue)) * 6);
  const within = f32(sector - Math.floor(sector));
  const low = f32(brightness * f32(1 - saturation));
  const falling = f32(brightness * f32(1 - f32(saturation * within)));
  const rising = f32(brightness * f32(1 - f32(saturation * f32(1 - within))));
  const mixes: [number, number, number][] = [
    [brightness, rising, low], [falling, brightness, low], [low, brightness, rising],
    [low, falling, brightness], [rising, low, brightness], [brightness, low, falling],
  ];
  const [red, green, blue] = mixes[Math.floor(sector) % 6];
  return [channel(red), channel(green), channel(blue)];
}

function staticColour(v: unknown): StaticColour | undefined {
  if (!isObject(v) || !finite(v.h) || !finite(v.s) || !finite(v.b) || !finite(v.a) || v.c !== 0) return undefined;
  const [red, green, blue] = hsbToRgb(f32(v.h), f32(v.s), f32(v.b));
  return { alpha: v.a, red, green, blue };
}

const colour: Convert = (v) => {
  const c = staticColour(v);
  return c && c.alpha > 0 ? argb(c.alpha, c.red, c.green, c.blue) : SKIP;
};

const opaqueColour: Convert = (v) => {
  const c = staticColour(v);
  return c ? argb(255, c.red, c.green, c.blue) : SKIP;
};

const opacityPercent: Convert = (v) => {
  const c = staticColour(v);
  return c ? (c.alpha / 255) * 100 : SKIP;
};

const etherwarpBoxStyle: Convert = (cube, src) => {
  const wireframe = src.get("etherwarp-overlay.wireframe");
  if (cube === true) return wireframe === true ? "Both" : "Filled";
  return cube === false && wireframe === true ? "Outline" : SKIP;
};

const positive: Convert = (v) => (finite(v) ? v > 0 : SKIP);
const secondsWhenPositive: Convert = (v) => (finite(v) && v > 0 ? v / 1000 : SKIP);

const COUNTER_TEXT_OFFSET = { x: 36, y: 9 };

const position = (inset = { x: 0, y: 0 }): Convert => hudValue.unlessAt(0, 0, 1, (v) => {
  if (!isObject(v) || !finite(v.x) || !finite(v.y) || !Number.isInteger(v.x) || !Number.isInteger(v.y)) return SKIP;
  const scale = finite(v.scale) && v.scale > 0 ? v.scale : 1;
  return hudValue.at(v.x + inset.x * scale, v.y + inset.y * scale, scale);
});

function hotkeysFrom(combos: unknown): PortableHotkey[] {
  if (!Array.isArray(combos)) return [];
  const hotkeys: PortableHotkey[] = [];
  for (const combo of combos) {
    if (!isObject(combo) || !isObject(combo.action) || combo.action.type !== "command") continue;
    const sequence = combo.keySequence;
    if (typeof combo.action.command !== "string" || !Array.isArray(sequence) || sequence.length !== 1) continue;
    const name = gsmKey(sequence[0]);
    const command = combo.action.command.trim().replace(/^\/+/, "").trim();
    if (name && command) hotkeys.push({ key: name, command });
  }
  return hotkeys;
}

const VANILLA_ITEM_ID = /^(minecraft:)?[a-z0-9_]+$/;

function vanillaIcon(icon: string): string | undefined {
  const words = icon.trim().split(/\s+/);
  const spec = (words[0] === "give" || words[0] === "/give") && words.length > 2 ? words[2] : icon.trim();
  const id = spec.split("[")[0];
  return VANILLA_ITEM_ID.test(id) ? id : undefined;
}

type FirmamentButton = { x: number; y: number; anchorRight: boolean; anchorBottom: boolean; icon?: unknown; command?: unknown; isGigantic?: unknown };

function isButton(v: unknown): v is FirmamentButton {
  return isObject(v) && finite(v.x) && finite(v.y) && typeof v.anchorRight === "boolean" && typeof v.anchorBottom === "boolean";
}

function buttonsFrom(buttons: unknown): PortableInventoryButton[] {
  if (!Array.isArray(buttons)) return [];
  const out: PortableInventoryButton[] = [];
  for (const button of buttons) {
    if (!isButton(button) || button.isGigantic === true) continue;
    if (typeof button.icon !== "string" || typeof button.command !== "string" || !button.icon.trim()) continue;
    const command = button.command.trim().replace(/^\/+/, "").trim();
    if (!command) continue;
    const icon = vanillaIcon(button.icon);
    out.push({
      x: button.x,
      y: button.y,
      anchor: `${button.anchorBottom ? "BOTTOM" : "TOP"}_${button.anchorRight ? "RIGHT" : "LEFT"}`,
      ...(icon ? { icon } : {}),
      command,
    });
  }
  return out;
}

const hasHotkeys: Convert = (v) => (hotkeysFrom(v).length ? true : SKIP);
const hasButtons: Convert = (v) => (buttonsFrom(v).length ? true : SKIP);

const r = (from: string, to: string, convert?: Convert, when?: string[]): Rule => ({ from, to, as: convert, when });
const both = (from: string, feature: string, setting: string): Rule[] => [r(from, feature), r(from, `${feature}.${setting}`)];
const boundKey = (from: string, feature: string, setting: string): Rule[] => [r(from, feature, bound), r(from, `${feature}.${setting}`, key)];

const WARDROBE_SLOTS = [1, 2, 3, 4, 5, 6, 7, 8, 9];

const onlyParts = (from: string, feature: string, kept: string[], dropped: string[], read: Convert = as.bool): Rule[] => [
  r(from, feature, as.whenOn(read, true)),
  ...kept.map((part) => r(from, `${feature}.${part}`, read)),
  ...dropped.map((part) => r(from, `${feature}.${part}`, as.whenOn(read, false))),
];

const COMMISSION_WAYPOINT_PARTS = ["dwarven", "glacite", "emissaries", "base_camp", "highlight_progress"];
const SYSTEM_INFO_WITHOUT_COUNTER = ["show_tps", "show_coords", "show_facing"];

const rules: Rule[] = [
  r("copy-chat.copy-chat", "chat_tools"),
  { from: "copy-chat.copy-chat", to: "chat_tools.copy_right_click", merge: "combine" },
  ...boundKey("fixes.peek-chat", "chat_tools", "peek_key"),
  r("fixes.peek-chat-scroll", "chat_tools.peek_scroll"),
  ...sectionRules(CHAT_TOOL_SECTIONS, "chat-links.image-enabled", ["image_preview"], as.bool, unlessChatToolsOn),
  r("chat-links.allowed-hosts", "chat_tools.image_hosts", as.text),
  r("auto-completions.warp-complete", "command_completions"),
  r("quick-commands.dh", "shortcuts", as.ifTrue(true)),
  r("quick-commands.dh", "shortcuts.warp_commands", as.ifTrue(true)),
  r("quick-commands.dh", "shortcuts.disabled_defaults", as.ifTrue(SKIP, ["dh"])),

  r("carnival.bombs-solver", "carnival", as.ifTrue(true)),
  r("carnival.bombs-solver", "carnival.fruit_solver"),
  ...both("diana.ancestral-spade", "diana", "burrows[Spade Guess]"),
  ...both("diana.nearby-waypoints", "diana", "burrows[Burrow Waypoints]"),
  r("diana.ancestral-teleport", "diana.warp_key", key),
  ...onlyParts("composter.no-more-noises", "composter_menu", ["mute_composter_sounds"], ["overlay"]),

  ...both("fixes.hide-potion-effects-hud", "no_render", "overlays[Status Effect Icons]"),
  ...both("fixes.hide-mob-effects", "no_render", "menus[Effects in Inventory]"),
  ...both("fixes.disable-hurt-cam", "no_render", "overlays[Hurt Cam]"),
  ...both("fixes.hide-recipe-book", "no_render", "menus[Recipe Book Button]"),

  ...both("missing-enchantments.enabled", "tooltip_info", "missing_enchants"),
  r("missing-enchantments.show-missing-enchantments", "tooltip_info.missing_on_shift", onlyWhileShiftHeld),
  ...both("lore-timers.show", "tooltip_info", "countdown_ends"),
  r("lore-timers.show-creation", "item_value_tooltip.obtained_date", trueOnlyWith("price-data.enable-always")),
  r("price-data.enable-always", "item_value_tooltip"),
  r("price-data.enable-keybind", "item_value_tooltip.only_on_shift", onlyWhileShiftHeld),
  r("price-data.stack-size-keybind", "item_value_tooltip.stack_total", offWhenUnbound),
  r("price-data.avg-lowest-bin-days", "item_value_tooltip.avg_bin", as.map({
    OFF: false, ONEDAYAVGLOWESTBIN: true, THREEDAYAVGLOWESTBIN: true, SEVENDAYAVGLOWESTBIN: true,
  })),
  ...both("save-cursor-position.enable", "input_tweaks", "save_cursor"),
  r("save-cursor-position.tolerance", "input_tweaks.cursor_window", as.num),
  r("item-rarity-cosmetics.background", "item_rarity"),
  r("item-rarity-cosmetics.background-hotbar", "item_rarity.hotbar", trueOnlyWith("item-rarity-cosmetics.background")),
  ...onlyParts("item-hotkeys.global-trade-interface", "search_overlay", [], ["auction_house", "bazaar"], bound),
  r("item-hotkeys.global-trade-interface", "search_overlay.market_lookup_key", key),

  r("wardrobe-keybinds.wardrobe-keybinds", "wardrobe_keybinds"),
  ...WARDROBE_SLOTS.map((slot) => r(`wardrobe-keybinds.slot-${slot}`, `wardrobe_keybinds.equip_${slot}`, key)),
  r("wardrobe-keybinds.next-page", "wardrobe_keybinds.next_page", key),
  r("wardrobe-keybinds.previous-page", "wardrobe_keybinds.previous_page", key),
  r("wardrobe-keybinds.allow-unequipping", "wardrobe_keybinds.prevent_unequip", as.not),

  ...boundKey(LOCK_KEY, "slot_lock", "lock_key"),
  r("slot-locking.bind", "slot_binding", bindsApartFromLock),
  r("slot-locking.bind", "slot_binding.bind_key", bindKeyApartFromLock),
  r("slot-locking.lock-uuid", "item_protection.protect_key", key),

  r("pets.highlight-pet", "pet_extras", as.ifTrue(true)),
  r("pets.highlight-pet", "pet_extras.active_highlight"),
  r("pets.pet-overlay", "pet_hud"),
  r("pets.pet-overlay-hud", "pet_hud.hud", position()),

  r("inventory-buttons-config.only-inv", "inventory_buttons.only_inventory"),
  r(BUTTONS, "inventory_buttons", hasButtons),
  r(MACROS, "command_hotkeys", hasHotkeys),

  r("storage-overlay.always-replace", "storage_overlay"),
  r("storage-overlay.rows", "storage_overlay.columns", as.num),
  r("storage-overlay.scroll-speed", "storage_overlay.scroll_speed", as.num),
  r("storage-overlay.inverse-scroll", "storage_overlay.invert_scroll", trueOnlyWith("storage-overlay.always-replace")),
  r("storage-overlay.retain-scroll", "storage_overlay.keep_scroll", trueOnlyWith("storage-overlay.always-replace")),

  ...onlyParts("commissions.highlight-completed", "commission_waypoints", ["highlight_done"], COMMISSION_WAYPOINT_PARTS),
  ...both("pickaxe-info.ability-cooldown", "pickaxe_ability", "crosshair_cooldown"),
  ...both("pickaxe-info.ability-cooldown-toast", "pickaxe_ability", "ready_alert"),
  ...both("pickaxe-info.fuel-bar", "pickaxe_ability", "fuel_bar"),
  r("pickaxe-info.ability-colour", "pickaxe_ability.crosshair_color", colour),
  r("pristine-profit.timeout", "gemstone_tracker", positive),
  r("pristine-profit.fine-gemstones", "gemstone_tracker.sell_as", as.ifTrue("Fine", "Flawed")),
  r("pristine-profit.position", "gemstone_tracker.gemstone_hud", position()),

  ...both("fairy-souls.show", "fairy_souls", "show_found"),
  r("waypoints.temp-waypoint-duration", "waypoints", positive),
  r("waypoints.temp-waypoint-duration", "waypoints.read_chat", positive),
  r("waypoints.temp-waypoint-duration", "waypoints.chat_lifetime", secondsWhenPositive),
  r("waypoints.show-index", "waypoints.number_points"),

  r("etherwarp-overlay.etherwarp-overlay", "teleport_overlay"),
  r("etherwarp-overlay.cube", "teleport_overlay.box_style", etherwarpBoxStyle),
  r("etherwarp-overlay.cube-colour", "teleport_overlay.color", opaqueColour),
  r("etherwarp-overlay.cube-colour", "teleport_overlay.fill_alpha", opacityPercent),
  r("etherwarp-overlay.cube-colour-fail", "teleport_overlay.fail_color", opaqueColour),

  ...[["day-count", "show_day"], ["ping-count", "show_ping"], ["fps-count", "show_fps"]].flatMap(([counter, line]) => [
    ...both(`hud.${counter}`, "system_info_hud", line),
    ...SYSTEM_INFO_WITHOUT_COUNTER.map((other): Rule => (
      { from: `hud.${counter}`, to: `system_info_hud.${other}`, as: as.whenOn(as.bool, false), merge: "combine" }
    )),
  ]),
  r("hud.day-count-hud", "system_info_hud.system_hud", position(COUNTER_TEXT_OFFSET), ["hud.day-count"]),
  r("hud.ping-count-hud", "system_info_hud.system_hud", position(COUNTER_TEXT_OFFSET), ["hud.ping-count"]),
  r("hud.fps-count-hud", "system_info_hud.system_hud", position(COUNTER_TEXT_OFFSET), ["hud.fps-count"]),

  r("power-user.show-item-id", "item_data_copy"),
  r("power-user.show-item-id", "item_data_copy.id_in_tooltip"),
  ...boundKey("power-user.copy-item-id", "item_data_copy", "copy_id_key"),
  ...boundKey("power-user.copy-lore", "item_data_copy", "copy_lore_key"),
  ...boundKey("power-user.copy-nbt-data", "item_data_copy", "copy_data_key"),
  ...boundKey("power-user.copy-skull-texture", "item_data_copy", "copy_skull_key"),
];

type Place = { folder: "config" | "storage" | "loose"; name: string };

function place(path: string): Place | undefined {
  const parts = path.replaceAll("\\", "/").split("/").filter(Boolean);
  const file = parts.pop();
  if (!file || !file.toLowerCase().endsWith(".json")) return undefined;
  const name = file.slice(0, -".json".length);
  if (parts.some((p) => p.toLowerCase().startsWith(LEGACY_BACKUP_FOLDER))) return undefined;
  const root = parts.map((p) => p.toLowerCase()).lastIndexOf("firmament");
  if (root < 0) return { folder: "loose", name };
  const inside = parts.slice(root + 1);
  if (inside.length === 0) return { folder: "config", name };
  return inside.length === 1 && inside[0] === "storage" ? { folder: "storage", name } : undefined;
}

function hasOnlyKeys(json: Record<string, unknown>, known: string[]): boolean {
  const keys = Object.keys(json);
  return keys.length > 0 && keys.every((k) => known.includes(k));
}

function readStorage(name: string, json: unknown): Reading | undefined {
  if (!isObject(json)) return undefined;
  if (name === "macros" && hasOnlyKeys(json, ["comboActions", "wheels"]) && Object.values(json).every(Array.isArray)) {
    return { values: new Map([[MACROS, json.comboActions ?? []]]) };
  }
  if (name === "inventory-buttons" && hasOnlyKeys(json, ["buttons"]) && Array.isArray(json.buttons) && json.buttons.every(isButton)) {
    return { values: new Map([[BUTTONS, json.buttons]]) };
  }
  return undefined;
}

function readConfig(name: string, json: Record<string, unknown>): Reading {
  const values: SourceValues = new Map();
  for (const [property, value] of Object.entries(json)) values.set(`${name}.${property}`, value);
  return { values };
}

const UNCONVERTIBLE_CONFIGS = ["configconfig.", "developer.", "repo."];

export const firmament: Source = {
  id: "firmament",
  label: "Firmament",
  where: "config/firmament as a zip",
  read({ path, json }) {
    const spot = place(path);
    if (!spot) return undefined;
    const stored = readStorage(spot.name, json);
    if (stored || spot.folder === "storage" || !isObject(json)) return stored;
    if (spot.folder === "config") return readConfig(spot.name, json);
    const known = CONFIG_PROPERTIES[spot.name];
    return known && hasOnlyKeys(json, known) ? readConfig(spot.name, json) : undefined;
  },
  rules,
  portable(values): PortableData {
    return { hotkeys: hotkeysFrom(values.get(MACROS)), inventoryButtons: buttonsFrom(values.get(BUTTONS)) };
  },
  ignoresUnmapped: (path) => UNCONVERTIBLE_CONFIGS.some((prefix) => path.startsWith(prefix)),
};
