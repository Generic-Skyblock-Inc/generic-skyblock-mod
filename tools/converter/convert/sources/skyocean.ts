import {
  as, fileName, finite, FISHING_EXTRA_SECTIONS, flattenObject, gsmSetting, hud, isObject, PEST_SECTIONS, SACK_SECTIONS, sectionRules, SKIP,
  type Convert, type HudValue, type Reading, type Rule, type Source, type SourceValues,
} from "../engine.ts";
import type { PortableData, PortableHotkey, PortableInventoryButton } from "../setups.ts";

const r = (from: string, to: string, convert?: Convert, when?: string[]): Rule => ({ from, to, as: convert, when });

const turnsOn = (from: string, to: string, convert: Convert = as.bool, when?: string[]): Rule =>
  r(from, to, (v, src, context) => (convert(v, src, context) === true ? true : SKIP), when);

const turnsOnFishingSpots = (from: string, convert: Convert = as.bool): Rule[] => [
  turnsOn(from, "fishing_spots", convert),
  { from, to: "fishing_spots.hotspot_found", as: as.whenOn(convert, false), merge: "combine" },
];

const readAll = (paths: string[], src: SourceValues): unknown[] => paths.map((path) => src.get(path));

const anyOn = (paths: string[]): Convert => (_, src) => readAll(paths, src).includes(true);

const onWith = (path: string): Convert => (v, src) => v === true && src.get(path) === true;

const commaList: Convert = (v) => (Array.isArray(v) && v.every((x) => typeof x === "string") ? v.join(", ") : SKIP);

const lacks = (entry: string): Convert => (v) => (Array.isArray(v) ? !v.includes(entry) : SKIP);

const fullyTransparent: Convert = (v) => (v === 0 ? true : SKIP);

const HOTSPOT_SHAPES = ["fishing.hotspot.circleSurface", "fishing.hotspot.circleOutline", "fishing.hotspot.circleColumn"];
const WORMHOLE_SHAPES = ["fishing.wormhole.circleSurface", "fishing.wormhole.circleOutline", "fishing.wormhole.circleColumn"];
const HOTM_TOOLTIP_LINES = ["mining.hotmTotalProgress", "mining.hotmDisplayShiftCost", "mining.hotmDisplayTotalLeft"];
const HOTF_TOOLTIP_LINES = ["foraging.hotfTotalProgress", "foraging.hotfDisplayShiftCost"];
const CRAFT_HELPER_HIDE_COMPLETED = ["misc.crafthelper.hideCompleted", "misc.crafthelper.rawFormatterHideCompleted"];
const SHAFT_ANNOUNCEMENT = "mining.mineshaft.shaftAnnouncement";

const hotspotParticlesHidden: Convert = (v, src) => readAll(HOTSPOT_SHAPES, src).includes(true) && v === true;

const sharesShaftWithParty: Convert = (v, src) =>
  typeof v === "string" ? src.get(SHAFT_ANNOUNCEMENT) === true && v.toUpperCase() === "PARTY" : SKIP;

const everyShaftTitle: Convert = (v) => (v === true ? gsmSetting("mineshaft.title_types")?.options ?? SKIP : SKIP);

type OverlayAlignment = "START" | "CENTER" | "END";
type OverlayDefault = { x: number; y: number };

const OVERLAY_POSITION_KEYS = new Set(["x", "y", "scale", "alignment"]);

function isOverlayPosition(v: Record<string, unknown>): boolean {
  return finite(v.x) && finite(v.y) && Object.keys(v).every((key) => OVERLAY_POSITION_KEYS.has(key));
}

function overlayAlignment(v: unknown): OverlayAlignment {
  const name = typeof v === "string" ? v.toUpperCase() : "START";
  return name === "CENTER" || name === "END" ? name : "START";
}

function overlayPosition(unmoved: OverlayDefault): Convert {
  return (v, _, context): HudValue | typeof SKIP => {
    if (!isObject(v) || !finite(v.x) || !finite(v.y)) return SKIP;
    const scale = finite(v.scale) && v.scale > 0 ? v.scale : 1;
    const alignment = overlayAlignment(v.alignment);
    if (v.x === unmoved.x && v.y === unmoved.y && scale === 1 && alignment === "START") return SKIP;
    const fromRight = v.x < 0;
    const top = v.y < 0 ? context.screen.height + v.y : v.y;
    switch (alignment) {
      case "START":
        return hud.at(fromRight ? context.screen.width + v.x : v.x, top, scale, "TOP_LEFT");
      case "CENTER":
        return hud.at(fromRight ? context.screen.width / 2 + v.x : v.x - context.screen.width / 2, top, scale, "TOP_CENTER");
      case "END":
        return hud.at(fromRight ? v.x : v.x - context.screen.width, top, scale, "TOP_RIGHT");
    }
  };
}

const CRAFT_HELPER_OVERLAY_DEFAULT: OverlayDefault = { x: 5, y: 200 };

const rules: Rule[] = [
  ...sectionRules(SACK_SECTIONS, "chat.enableSackNotification", ["chat_items"]),
  r("chat.sackNotificationItems", "sacks.items", commaList, ["chat.enableSackNotification"]),

  r("slayer.enableBlazeHighlight", "slayer.inferno[Attunement Highlights]"),
  turnsOn("slayer.enableBlazeHighlight", "slayer"),
  r("slayer.highlightOwnBoss", "slayer.highlights[Boss]"),
  turnsOn("slayer.highlightOwnBoss", "slayer"),
  r("slayer.highlightMini", "slayer.highlights[Minibosses]"),
  turnsOn("slayer.highlightMini", "slayer"),
  r("slayer.highlightBigBoys", "slayer.highlights[Big Boys]", (_, src) => src.get("slayer.highlightMini") === true),

  r("fishing.enableTrophyNumbers", "trophy_fish_tracker.compact_chat"),
  turnsOn("fishing.enableTrophyNumbers", "trophy_fish_tracker"),
  r("fishing.lavaReplacement", "lava_replacement"),
  ...sectionRules(FISHING_EXTRA_SECTIONS, "fishing.fixBobber", ["extras[Lava Bobber Fix]"]),
  r("fishing.bobberTime", "bobber_timer"),
  r("fishing.bobberTime", "bobber_timer.bobber_timer", as.ifTrue(true)),
  r("fishing.hideOtherBobbers", "fishing_cleanup.hide_others_bobbers"),
  turnsOn("fishing.hideOtherBobbers", "fishing_cleanup"),
  r("fishing.hotspot.warning", "fishing_spots.hotspot_gone"),
  ...turnsOnFishingSpots("fishing.hotspot.warning"),
  ...HOTSPOT_SHAPES.flatMap((shape) => [
    r(shape, "fishing_spots.hotspot_circle", anyOn(HOTSPOT_SHAPES)),
    ...turnsOnFishingSpots(shape, anyOn(HOTSPOT_SHAPES)),
  ]),
  r("fishing.hotspot.hideParticles", "fishing_spots.hide_spot_particles", hotspotParticlesHidden),
  r("fishing.wormhole.warning", "fishing_spots.wormhole_gone"),
  { ...turnsOn("fishing.wormhole.warning", "fishing_spots.wormhole_finder"), merge: "combine" },
  ...turnsOnFishingSpots("fishing.wormhole.warning"),
  ...WORMHOLE_SHAPES.flatMap((shape) => [
    r(shape, "fishing_spots.wormhole_finder", anyOn(WORMHOLE_SHAPES)),
    ...turnsOnFishingSpots(shape, anyOn(WORMHOLE_SHAPES)),
  ]),

  r("foraging.hotfStackSize", "hotf.hotf_levels"),
  turnsOn("foraging.hotfStackSize", "hotf"),
  ...HOTF_TOOLTIP_LINES.flatMap((line) => [
    r(line, "hotf.tooltip_details", anyOn(HOTF_TOOLTIP_LINES)),
    turnsOn(line, "hotf", anyOn(HOTF_TOOLTIP_LINES)),
  ]),
  r("foraging.hotfReminder", "hotf.hotf_reminder"),
  turnsOn("foraging.hotfReminder", "hotf"),
  turnsOn("foraging.reminderTitle", "hotf.hotf_reminder", onWith("foraging.hotfReminder")),
  r("foraging.galatea.muteThePhantoms", "galatea.silence_phantoms"),
  turnsOn("foraging.galatea.muteThePhantoms", "galatea"),

  ...sectionRules(PEST_SECTIONS, "garden.pestWarning", ["alerts[High Pest Count]"]),
  r("garden.deskPestHighlight", "garden_menus.desk_pest_highlight"),
  turnsOn("garden.deskPestHighlight", "garden_menus"),

  r("inventory.inventoryButtons", "inventory_buttons"),
  r("inventory.enabled", "item_rarity"),

  r("lore_modifiers.dungeonQuality", "dungeon_item_helpers.quality_tooltip"),
  turnsOn("lore_modifiers.dungeonQuality", "dungeon_item_helpers"),
  r("lore_modifiers.enableStoragePreview", "container_preview"),
  r("lore_modifiers.enableStoragePreview", "container_preview.storage_pages", as.ifTrue(true)),
  r("lore_modifiers.museumDonation", "museum_overlay.donated_tooltip"),
  turnsOn("lore_modifiers.museumDonation", "museum_overlay"),
  r("lore_modifiers.dyeHex", "tooltip_info.dye_hex"),
  turnsOn("lore_modifiers.dyeHex", "tooltip_info"),

  r("mining.modifyCommissions", "commission_waypoints.highlight_done"),
  r("mining.modifyCommissions", "commission_waypoints.highlight_progress"),
  turnsOn("mining.modifyCommissions", "commission_waypoints"),
  r("mining.chAreaWalls", "crystal_hollows.area_walls"),
  turnsOn("mining.chAreaWalls", "crystal_hollows"),
  r("mining.puzzlerSolver", "dwarven_solvers.puzzler_solver"),
  turnsOn("mining.puzzlerSolver", "dwarven_solvers"),
  r("mining.fetchurHelper", "dwarven_solvers.fetchur_solver"),
  turnsOn("mining.fetchurHelper", "dwarven_solvers"),
  r("mining.forgeReminder", "forge.forge_ready_alerts"),
  turnsOn("mining.forgeReminder", "forge"),
  r("mining.forgeReminderDelay", "forge.reminder_delay", as.num),
  r("mining.forgeReminderAction", "forge.reminder_action", as.map({ WARP: "Warp to Forge", CALL_FRED: "Call Fred", BOTH: "Both" })),
  r("mining.forgeReminderBusy", "forge.skip_when_busy"),
  r("mining.hotmStackSize", "hotm_helper.show_levels"),
  turnsOn("mining.hotmStackSize", "hotm_helper"),
  ...HOTM_TOOLTIP_LINES.flatMap((line) => [
    r(line, "hotm_helper.powder_tooltip", anyOn(HOTM_TOOLTIP_LINES)),
    turnsOn(line, "hotm_helper", anyOn(HOTM_TOOLTIP_LINES)),
  ]),
  r("mining.hotmReminder", "hotm_helper.upgrade_reminder"),
  turnsOn("mining.hotmReminder", "hotm_helper"),
  turnsOn("mining.reminderTitle", "hotm_helper.upgrade_reminder", onWith("mining.hotmReminder")),
  r("mining.metalDetectorSolver", "metal_detector"),
  r("mining.showTitleOnFind", "metal_detector.found_alert"),
  turnsOn("mining.playDingOnFind", "metal_detector.found_alert", onWith("mining.showTitleOnFind")),
  r("mining.scatha.wormAnnouncer", "scatha"),
  r("mining.scatha.wormAnnouncer", "scatha.spawn_alert"),
  r("mining.scatha.wormCooldown", "scatha"),
  r("mining.scatha.wormCooldown", "scatha.cooldown_alert"),
  r("mining.scatha.replacePetMessage", "scatha"),
  r("mining.scatha.replacePetMessage", "scatha.replace_pet_message"),
  r("mining.scatha.petDropTitle", "scatha"),
  r("mining.scatha.petDropTitle", "scatha.pet_drop_alert"),
  r(SHAFT_ANNOUNCEMENT, "mineshaft.announce_type"),
  turnsOn(SHAFT_ANNOUNCEMENT, "mineshaft"),
  r("mining.mineshaft.shaftAnnounceType", "mineshaft.share_shaft", sharesShaftWithParty),
  r("mining.mineshaft.showTitle", "mineshaft.title_types", everyShaftTitle, [SHAFT_ANNOUNCEMENT]),
  r("mining.mineshaft.corpseWaypoint", "mineshaft.corpse_waypoints"),
  turnsOn("mining.mineshaft.corpseWaypoint", "mineshaft"),
  r("mining.mineshaft.keyAnnouncement", "mineshaft.missing_keys_alert"),
  turnsOn("mining.mineshaft.keyAnnouncement", "mineshaft"),

  r("hotkeys.enabled", "command_hotkeys"),

  ...["environmental.hideLightning", "misc.hideLightning"].flatMap((path) => [
    r(path, "no_render.world[Lightning]"),
    turnsOn(path, "no_render"),
  ]),
  r("misc.hideEntityFire", "no_render.world[Fire on Entities]"),
  turnsOn("misc.hideEntityFire", "no_render"),
  r("misc.hideImplosions", "no_render.particles[Explosions]"),
  turnsOn("misc.hideImplosions", "no_render"),
  r("misc.transparentArmorSelf", "no_render.players[Own Armor]", fullyTransparent),
  turnsOn("misc.transparentArmorSelf", "no_render", fullyTransparent),
  r("misc.transparentArmorOthers", "no_render.players[Other Players Armor]", fullyTransparent),
  turnsOn("misc.transparentArmorOthers", "no_render", fullyTransparent),
  r("misc.previousServer", "previous_servers.warn_rejoin"),
  turnsOn("misc.previousServer", "previous_servers"),
  r("misc.previousServerTime", "previous_servers.warn_window", as.scale(1 / 60)),
  r("misc.anvilHelper", "anvil_helper.highlight_matches"),
  turnsOn("misc.anvilHelper", "anvil_helper"),
  r("misc.itemStarStacksize", "item_badges.stars"),
  turnsOn("misc.itemStarStacksize", "item_badges"),
  r("misc.showHiddenPetCandy", "pet_extras.candy_count"),
  turnsOn("misc.showHiddenPetCandy", "pet_extras"),

  r("misc.crafthelper.enabled", "craft_helper"),
  turnsOn("misc.crafthelper.enableOverlay", "craft_helper"),
  r("misc.crafthelper.quickSet", "craft_helper.quick_set"),
  ...CRAFT_HELPER_HIDE_COMPLETED.map((path) => r(path, "craft_helper.hide_completed", anyOn(CRAFT_HELPER_HIDE_COMPLETED))),
  r("misc.crafthelper.disallowedSources", "craft_helper.count_sacks", lacks("SACKS")),
  r("misc.crafthelper.disallowedSources", "craft_helper.count_storage", lacks("STORAGE")),

  r("overlays.craftHelper", "craft_helper.hud", overlayPosition(CRAFT_HELPER_OVERLAY_DEFAULT)),
];

const HOTKEYS = "data/hotkeys";
const STORAGE_VERSION = "@skyocean:version";
const STORAGE_DATA = "@skyocean:data";

const leadingSlashes = new RegExp("^/+");

function cleanCommand(raw: unknown): string | undefined {
  if (typeof raw !== "string") return undefined;
  return raw.trim().replace(leadingSlashes, "").trim() || undefined;
}

function namedKey(raw: unknown): string | undefined {
  if (typeof raw !== "string") return undefined;
  const name = raw.toLowerCase();
  if (name === "key.keyboard.unknown") return undefined;
  return name.startsWith("key.keyboard.") || name.startsWith("key.mouse.") ? name : undefined;
}

function plainHotkey(entry: unknown): PortableHotkey | undefined {
  if (!isObject(entry) || entry.enabled === false) return undefined;
  const { keybind, action, condition } = entry;
  if (!isObject(keybind) || !Array.isArray(keybind.keys) || keybind.keys.length !== 1) return undefined;
  if (isObject(keybind.settings) && keybind.settings.context === "GUI") return undefined;
  if (!isObject(condition) || condition.type !== "always") return undefined;
  if (!isObject(action) || action.type !== "command") return undefined;
  const key = namedKey(keybind.keys[0]);
  const command = cleanCommand(action.command);
  return key && command ? { key, command } : undefined;
}

function groupedHotkeys(data: unknown): unknown[] | undefined {
  return isObject(data) && Array.isArray(data.hotkeys) ? data.hotkeys : undefined;
}

function storedHotkeys(path: string, data: unknown): unknown[] | undefined {
  if (Array.isArray(data)) return fileName(path) === "hotkeys.json" ? data : undefined;
  return groupedHotkeys(data);
}

const BUTTON_ROW_LENGTH = 7;
const BUTTON_ROWS = 2;
const BUTTON_TAB_PITCH = 25;
const BUTTON_TAB_INSET = 4;
const BUTTON_TOP_ROW_Y = -20;
const BUTTON_BOTTOM_ROW_Y = 2;

function vanillaIcon(item: unknown): string | undefined {
  if (typeof item !== "string") return undefined;
  const id = item.trim().toLowerCase();
  return id.startsWith("minecraft:") ? id : undefined;
}

function inventoryButtons(values: SourceValues): PortableInventoryButton[] {
  const buttons: PortableInventoryButton[] = [];
  for (let index = 0; index < BUTTON_ROW_LENGTH * BUTTON_ROWS; index++) {
    const slot = `buttons.button${index}`;
    const command = cleanCommand(values.get(`${slot}.command`));
    if (!command || values.get(`${slot}.disabled`) === true) continue;
    const bottom = index >= BUTTON_ROW_LENGTH;
    const button: PortableInventoryButton = {
      x: BUTTON_TAB_INSET + BUTTON_TAB_PITCH * (index % BUTTON_ROW_LENGTH),
      y: bottom ? BUTTON_BOTTOM_ROW_Y : BUTTON_TOP_ROW_Y,
      anchor: bottom ? "BOTTOM_LEFT" : "TOP_LEFT",
      command,
    };
    const icon = vanillaIcon(values.get(`${slot}.item`));
    if (icon) button.icon = icon;
    buttons.push(button);
  }
  return buttons;
}

function portable(values: SourceValues): PortableData {
  const stored = values.get(HOTKEYS);
  const hotkeys = Array.isArray(stored) ? stored : [];
  return {
    hotkeys: hotkeys.map(plainHotkey).filter((hotkey): hotkey is PortableHotkey => hotkey !== undefined),
    inventoryButtons: values.get("inventory.inventoryButtons") === true ? inventoryButtons(values) : [],
  };
}

function isConfig(json: Record<string, unknown>): boolean {
  if (!("rconfig:version" in json)) return false;
  const { misc, mining, overlays } = json;
  const marks = [
    typeof json.prefixGradient === "string",
    typeof json.modifyIndicator === "string",
    isObject(json.lore_modifiers),
    isObject(misc) && isObject(misc.crafthelper),
    isObject(mining) && isObject(mining.scatha),
    isObject(overlays) && isObject(overlays.craftHelper),
  ];
  return marks.filter(Boolean).length >= 2;
}

function readStorage(path: string, json: Record<string, unknown>): Reading {
  const values: SourceValues = new Map();
  const hotkeys = storedHotkeys(path, json[STORAGE_DATA]);
  if (hotkeys) values.set(HOTKEYS, hotkeys);
  return { values };
}

export const skyocean: Source = {
  id: "skyocean",
  label: "SkyOcean",
  where: "config/skyocean/config.jsonc and config/skyocean/data/hotkeys.json",
  read({ path, json }) {
    if (!isObject(json)) return undefined;
    if (STORAGE_VERSION in json && STORAGE_DATA in json) return readStorage(path, json);
    if (!isConfig(json)) return undefined;
    return { values: flattenObject(json, isOverlayPosition), version: String(json["rconfig:version"]) };
  },
  rules,
  portable,
  ignoresUnmapped: (path) => path.startsWith("buttons."),
};
