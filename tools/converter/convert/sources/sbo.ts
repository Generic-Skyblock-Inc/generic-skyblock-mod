import {
  as, finite, FISHING_EXTRA_SECTIONS, hud as hudValue, isObject, pathEndsWith, sectionRules, SKIP,
  type Convert, type Rule, type Source, type SourceValues,
} from "../engine.ts";

const OVERLAY_POSITION = "overlay.";
const VERSION_KEY = "rconfig:version";
const DISABLED_SUBS_KEY = "sbo:disabledSubs";
const SORTED_CATEGORIES_VERSION = 4;

const r = (from: string, to: string, convert?: Convert, when?: string[]): Rule => ({ from, to, as: convert, when });
const both = (from: string, feature: string, setting: string): Rule[] => [r(from, feature), r(from, `${feature}.${setting}`)];

const turnsOn = as.ifTrue(true);

const dianaPart = (from: string, setting: string): Rule[] => [r(from, "diana", turnsOn), r(from, `diana.${setting}`)];

const selected = (v: unknown): string[] => (Array.isArray(v) ? v.filter((x): x is string => typeof x === "string").map((x) => x.toLowerCase()) : []);

const GSM_MOB_NAMES: Record<string, string> = { inq: "Minos Inquisitor", manticore: "Manticore", king: "King Minos", sphinx: "Sphinx" };

const mobNames: Convert = (v) => (Array.isArray(v) ? selected(v).flatMap((mob) => GSM_MOB_NAMES[mob] ?? []) : SKIP);

const ownedWarps: Convert = (v) => (Array.isArray(v) ? ["hub", ...selected(v)] : SKIP);

const GSM_HIDDEN_MESSAGES: Record<string, string[]> = {
  diana: ["Ability cooldowns", "warping", "blocks in the way"],
  autopet: ["Autopet"],
  implosion: ["ability hit counts"],
  sacks: ["sack changes"],
  kill_combo: ["Kill combos"],
  warping: ["warping"],
};

const GSM_HIDDEN_SPADE_MESSAGES = [["cooldown", "Ability cooldowns"], ["blocks_in_way", "blocks in the way"]];

const picks = (list: unknown, message: string): boolean => !Array.isArray(list) || selected(list).includes(message);

const hiddenInGsm = (v: unknown, src: SourceValues): string[] => selected(v).flatMap((group) =>
  group === "spade"
    ? GSM_HIDDEN_SPADE_MESSAGES.filter(([message]) => picks(src.get("hideSpadeMessages"), message)).map(([, option]) => option)
    : GSM_HIDDEN_MESSAGES[group] ?? []);

const hiddenMessages: Convert = (v, src) => {
  const hidden = hiddenInGsm(v, src);
  return hidden.length ? hidden : SKIP;
};

const hidesMessages: Convert = (v, src) => (Array.isArray(v) ? hiddenInGsm(v, src).length > 0 : SKIP);

const hidesMobDigs: Convert = (v, src) => (selected(v).includes("burrows") && picks(src.get("hideBurrowMessages"), "mob_dug") ? true : SKIP);

const trackerShown = (mode: unknown): boolean => typeof mode === "string" && mode !== "" && mode.toLowerCase() !== "off";

const lootInTracker: Convert = (v, src) => {
  if (trackerShown(v)) return true;
  return trackerShown(src.get("mobTracker")) ? false : SKIP;
};

const SPAWN_TITLE_TIMES = ["rareMobTitleFadeInTime", "rareMobTitleStayTime", "rareMobTitleFadeOutTime"];

const spawnTitleShown: Convert = (_v, src) => {
  const ticks = SPAWN_TITLE_TIMES.map((id) => src.get(id)).filter(finite);
  return ticks.length ? src.get("rareMobSpawnTitle") !== false && ticks.some((time) => time > 0) : SKIP;
};

const spadeTitleShown: Convert = (v, src) => (typeof v === "boolean" ? src.get("spadeTitles") !== false && v : SKIP);

type OverlayDefault = { x: number; y: number; scale: number };

function overlayPosition(defaults: OverlayDefault, shown: (src: SourceValues) => boolean = () => true): Convert {
  return (v, src) => {
    if (!isObject(v) || !finite(v.x) || !finite(v.y) || !shown(src)) return SKIP;
    const scale = finite(v.scale) && v.scale > 0 ? v.scale : 1;
    if (v.x === defaults.x && v.y === defaults.y && scale === defaults.scale) return SKIP;
    return hudValue.at(v.x, v.y, scale);
  };
}

const TOP_LEFT_TEN: OverlayDefault = { x: 10, y: 10, scale: 1 };
const PICKUP_LOG_DEFAULT: OverlayDefault = { x: 5, y: 5, scale: 1 };

const LOADOUT_SLOTS = Array.from({ length: 12 }, (_, index) => index + 1);
const LOADOUT_KEYS_ON = ["loadoutKeybinds"];
const CHAIN_END_TITLE_ON = ["showTitleWhenChainEnds"];

const rules: Rule[] = [
  ...dianaPart("spadeGuess", "burrows[Spade Guess]"),
  ...dianaPart("arrowGuess", "burrows[Arrow Guess]"),
  ...dianaPart("closeBurrowDetection", "burrows[Burrow Waypoints]"),
  r("showBeaconBeam", "diana.burrows[Beacon Line]"),
  r("showTitleWhenChainEnds", "diana.burrows[Use Spade Reminder]", spadeTitleShown),
  r("showTitleWhenFailure", "diana.burrows[Use Spade Reminder]", as.whenOn(spadeTitleShown, true), CHAIN_END_TITLE_ON),
  ...dianaPart("muteBuggedSpadeSounds", "hide[Spade Sounds]"),
  r("StartColor", "diana.start_color", as.opaqueColor),
  r("MobColor", "diana.mob_color", as.opaqueColor),
  r("TreasureColor", "diana.treasure_color", as.opaqueColor),
  r("ClosestGuessColor", "diana.guess_color", as.opaqueColor),
  r("RareMobColor", "diana.inquisitor_color", as.opaqueColor),
  r("guessWarpKey", "diana.warp_key", as.key),
  r("allowedWarps", "diana.warps", ownedWarps),
  ...dianaPart("sphinxSolver", "alerts[Sphinx Answer]"),
  ...dianaPart("HighlightRareMobs", "rare_mobs[Highlight]"),
  ...dianaPart("shareRareMob", "rare_mobs[Share Coordinates]"),
  r("ShareMobs", "diana.shared_mob_types", mobNames),
  ...dianaPart("receiveRareMob", "rare_mobs[Waypoints from Party]"),
  r("ReceiveMobs", "diana.received_mob_types", mobNames),
  r("rareMobTitleStayTime", "diana.rare_mobs[Popup]", spawnTitleShown),
  r("lootTracker", "diana.tracker_lines[Loot]", lootInTracker),
  r(`${OVERLAY_POSITION}Diana Loot`, "diana.diana_hud", overlayPosition(TOP_LEFT_TEN, (src) => trackerShown(src.get("lootTracker")))),
  r(`${OVERLAY_POSITION}Diana Mobs`, "diana.diana_hud", overlayPosition(TOP_LEFT_TEN, (src) => trackerShown(src.get("mobTracker")))),

  r("hideMessages", "chat_filter", hidesMessages),
  r("hideMessages", "chat_filter.hide", hiddenMessages),
  r("hideMessages", "diana.hide[Common Mob Dig Messages]", hidesMobDigs),

  ...both("patcherWaypoints", "waypoints", "read_chat"),
  r("showBeaconBeam", "waypoints.beacon"),
  r("OtherWaypointColor", "waypoints.color", as.opaqueColor),

  ...sectionRules(FISHING_EXTRA_SECTIONS, "bobberOverlay", ["extras[Bobbin' Time]"]),
  r(`${OVERLAY_POSITION}bobberOverlay`, "fishing_extras.bobbin_hud", overlayPosition(TOP_LEFT_TEN)),
  r("pickuplogOverlay", "item_pickup_log"),
  r(`${OVERLAY_POSITION}pickuplog`, "item_pickup_log.hud", overlayPosition(PICKUP_LOG_DEFAULT)),

  r("sendCoordsKey", "shortcuts.key_send_coords", as.key),

  r("loadoutKeybinds", "wardrobe_keybinds", as.ifTrue(true)),
  r("loadoutNextPageKey", "wardrobe_keybinds.next_page", as.key, LOADOUT_KEYS_ON),
  r("loadoutPreviousPageKey", "wardrobe_keybinds.previous_page", as.key, LOADOUT_KEYS_ON),
  ...LOADOUT_SLOTS.map((slot) => r(`loadout${slot}`, `wardrobe_keybinds.equip_${slot}`, as.key, LOADOUT_KEYS_ON)),
];

const RENAMED_SETTINGS: Record<string, string> = {
  dianaBurrowGuess: "spadeGuess",
  dianaBurrowDetect: "closeBurrowDetection",
  guessColor: "ClosestGuessColor",
};

const HIDE_MESSAGE_SWITCHES: Record<string, string> = {
  dianaMessageHider: "diana",
  hideAutoPetMSG: "autopet",
  hideImplosionMSG: "implosion",
  hideSacksMSG: "sacks",
};

type SubSwitches = Record<string, Record<string, string[]>>;

const OLD_SUB_SWITCHES: SubSwitches = {
  Burrows: {
    "Burrow Detection": ["spadeGuess", "arrowGuess", "closeBurrowDetection"],
    Guesses: ["showTitleWhenChainEnds", "showTitleWhenFailure"],
    Spade: ["muteBuggedSpadeSounds"],
  },
  Waypoints: {
    "Beacon Beam": ["showBeaconBeam"],
    "Other Waypoints": ["patcherWaypoints"],
  },
  "Rare Mobs": {
    Sharing: ["shareRareMob", "receiveRareMob"],
    Highlight: ["HighlightRareMobs"],
    Sphinx: ["sphinxSolver"],
  },
  Trackers: {
    Trackers: ["lootTracker", "mobTracker"],
  },
  General: {
    Overlays: ["bobberOverlay", "pickuplogOverlay"],
  },
  Keybinds: {
    Diana: ["guessWarpKey", "sendCoordsKey"],
    Loadouts: ["loadoutKeybinds"],
  },
};

const SUB_SWITCHES: SubSwitches = {
  Burrows: {
    Guesses: ["spadeGuess", "arrowGuess", "closeBurrowDetection"],
    Spade: ["muteBuggedSpadeSounds", "spadeTitles", "showTitleWhenChainEnds", "showTitleWhenFailure"],
    Waypoints: ["showBeaconBeam"],
  },
  Spade: {
    "Spade Guess": ["spadeGuess", "muteBuggedSpadeSounds"],
    Titles: ["spadeTitles", "showTitleWhenChainEnds", "showTitleWhenFailure"],
  },
  "Rare Mobs": { ...OLD_SUB_SWITCHES["Rare Mobs"], "Spawn Title": ["rareMobSpawnTitle"] },
  Trackers: OLD_SUB_SWITCHES.Trackers,
  Chat: {
    "Chat Waypoints": ["patcherWaypoints"],
  },
  Tools: OLD_SUB_SWITCHES.General,
  Keybinds: OLD_SUB_SWITCHES.Keybinds,
};

const selectedTitles = (v: unknown): string[] => (Array.isArray(v) ? v.filter((x): x is string => typeof x === "string") : []);

function switchOff(values: SourceValues, setting: string) {
  if (typeof values.get(setting) === "boolean") values.set(setting, false);
  else values.delete(setting);
}

function readCategory(values: SourceValues, subs: SubSwitches, category: string, settings: Record<string, unknown>): string[] {
  const switchedOff: string[] = [];
  for (const [id, value] of Object.entries(settings)) {
    if (id === DISABLED_SUBS_KEY) {
      for (const title of selectedTitles(value)) switchedOff.push(...(subs[category]?.[title] ?? []));
    } else if (isObject(value)) switchedOff.push(...readCategory(values, subs, id, value));
    else values.set(id, value);
  }
  return switchedOff;
}

function migrate(values: SourceValues) {
  for (const [old, current] of Object.entries(RENAMED_SETTINGS)) {
    if (!values.has(old)) continue;
    if (!values.has(current)) values.set(current, values.get(old));
    values.delete(old);
  }
  const switches = Object.keys(HIDE_MESSAGE_SWITCHES).filter((id) => values.has(id));
  if (switches.length && !values.has("hideMessages")) {
    values.set("hideMessages", switches.filter((id) => values.get(id) === true).map((id) => HIDE_MESSAGE_SWITCHES[id]));
  }
  for (const id of switches) values.delete(id);
}

function configValues(json: Record<string, unknown>): SourceValues {
  const values: SourceValues = new Map();
  const switchedOff: string[] = [];
  const version = json[VERSION_KEY];
  const subs = finite(version) && version >= SORTED_CATEGORIES_VERSION ? SUB_SWITCHES : OLD_SUB_SWITCHES;
  for (const [category, settings] of Object.entries(json)) {
    if (isObject(settings)) switchedOff.push(...readCategory(values, subs, category, settings));
  }
  migrate(values);
  for (const setting of switchedOff) switchOff(values, setting);
  return values;
}

const CONFIG_ANCHORS: [category: string, setting: string][] = [
  ["Burrows", "spadeGuess"],
  ["Rare Mobs", "shareRareMob"],
  ["Trackers", "mobTracker"],
  ["Diana", "mobTracker"],
  ["Party Commands", "dianaPartyCommands"],
];

function isSboConfig(path: string, json: Record<string, unknown>): boolean {
  if (!(VERSION_KEY in json)) return false;
  if (pathEndsWith(path, "sbo/config.jsonc")) return true;
  return CONFIG_ANCHORS.some(([category, setting]) => {
    const section = json[category];
    return isObject(section) && setting in section;
  });
}

const OVERLAY_NAMES = new Set([
  "pickuplog", "bobberOverlay", "legionOverlay", "Diana Mobs", "Diana Loot", "Diana Stats", "Diana Chains", "Diana MagicFind",
  "Diana Crown Of Avarice", "lootshareParty", "mythosMobHp", "noShuriken",
]);

function isOverlayData(path: string, json: Record<string, unknown>): boolean {
  const overlays = json.overlays;
  if (!isObject(overlays) || Object.keys(json).length !== 1) return false;
  if (!Object.values(overlays).every((overlay) => isObject(overlay) && finite(overlay.x) && finite(overlay.y))) return false;
  return pathEndsWith(path, "sbo/overlayData.json") || Object.keys(overlays).some((name) => OVERLAY_NAMES.has(name));
}

function overlayValues(overlays: Record<string, unknown>): SourceValues {
  return new Map(Object.entries(overlays).map(([name, overlay]) => [`${OVERLAY_POSITION}${name}`, overlay]));
}

const STATE_FILES = [
  "SboData.json", "sbo_achievements.json", "pastDianaEvents.json", "dianaTrackerTotal.json", "dianaTrackerSession.json",
  "dianaTrackerMayor.json", "dianaStats.json", "partyFinderConfigState.json", "soundSettingsData.json", "sbocustomizer.json",
];

const ACCOUNT_FOLDER = /(?:^|\/)sbo\/[0-9a-f]{32}\//;

const PRESET_FOLDER = /(?:^|\/)sbo\/configs\//;

const isInFolder = (path: string, folder: RegExp): boolean => folder.test(path.replace(/\\/g, "/").toLowerCase());

function isStateFile(path: string, json: Record<string, unknown>): boolean {
  if ("resetVersion" in json && "mobsSinceInq" in json && "inqsSinceChim" in json) return true;
  return isInFolder(path, ACCOUNT_FOLDER) || STATE_FILES.some((name) => pathEndsWith(path, `sbo/${name}`));
}

export const sbo: Source = {
  id: "sbo",
  label: "SBO",
  where: "config/sbo/config.jsonc and config/sbo/overlayData.json",
  read({ path, json }) {
    if (!isObject(json)) return undefined;
    if (isSboConfig(path, json)) return { values: isInFolder(path, PRESET_FOLDER) ? new Map() : configValues(json) };
    if (isOverlayData(path, json)) return { values: overlayValues(json.overlays as Record<string, unknown>) };
    if (isStateFile(path, json)) return { values: new Map() };
    return undefined;
  },
  rules,
};
