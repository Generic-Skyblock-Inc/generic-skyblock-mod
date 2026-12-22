import {
  as, fileName, finite, FISHING_TRACKER_SECTIONS, flattenObject, hud as hudValue, isObject, pathEndsWith, sectionRules, SKIP,
  type Convert, type Rule, type Source, type SourceValues,
} from "../engine.ts";

const ALERTS = "Alerts.";
const CHAT = "Chat.";
const OVERLAYS = "Overlays.";
const ITEMS = "Items.";
const WORLD = "World Rendering.";
const GENERAL = "General.";
const OVERLAY_POSITION = "overlay.";
const DATA = "data.";
const CATCH_SOUNDS = "sounds.catch";
const RARE_CREATURE_ALERT = `${ALERTS}alertOnRareSeaCreatures`;
const ALERTED_CREATURES = `${ALERTS}alertOnSeaCreaturesList`;
const RARE_CREATURE_SHARE = `${CHAT}shareRareSeaCreatures`;
const SOUND_MODE = `${GENERAL}soundMode`;
const CUSTOM_SOUND_MODE = "MEME";
const VANQUISHER = "VANQUISHER";
const BUNDLED_SOUND_PREFIX = "feesh_";
const SOUND_RULE_BREAKERS = /[,=/\\:]/;

const r = (from: string, to: string, convert?: Convert, when?: string[]): Rule => ({ from, to, as: convert, when });
const both = (from: string, feature: string, setting: string): Rule[] => [r(from, feature), r(from, `${feature}.${setting}`)];
const sharedSwitch = (from: string, feature: string, setting: string): Rule[] =>
  [r(from, feature), { from, to: `${feature}.${setting}`, merge: "combine" }];
const neverHad = (from: string, feature: string, ...settings: string[]): Rule[] =>
  settings.map((setting): Rule => ({ from, to: `${feature}.${setting}`, as: as.ifTrue(false), merge: "combine" }));
const turnsOn = (from: string, feature: string): Rule => r(from, feature, as.ifTrue(true));
const turnsOnWith = (from: string, feature: string, setting: string, convert?: Convert): Rule[] =>
  [turnsOn(from, feature), r(from, `${feature}.${setting}`, convert)];

const selected = (v: unknown): string[] => (Array.isArray(v) ? v.filter((x): x is string => typeof x === "string") : []);

const GSM_CREATURE_NAMES: Record<string, string> = {
  JUMPIN_JACK: "Jumpin' Jack",
  HUB_GUARDIAN: "Guardian Defender",
  OUTPOST_PROTECTOR: "Deep Sea Protector",
};

const enumWords = (name: string) => name.toLowerCase().replace(/_/g, " ");

const fishingCreatures = (v: unknown): string[] =>
  selected(v).filter((name) => name !== VANQUISHER).map((name) => GSM_CREATURE_NAMES[name] ?? enumWords(name));

const creatureNames: Convert = (v) => (Array.isArray(v) ? fishingCreatures(v) : SKIP);

const vanquisherListed = (onSwitch: string): Convert => (v, src) =>
  Array.isArray(v) ? selected(v).includes(VANQUISHER) && src.get(onSwitch) === true : SKIP;

const alertedCreatures = (src: SourceValues): Set<string> =>
  new Set(src.get(RARE_CREATURE_ALERT) === true ? fishingCreatures(src.get(ALERTED_CREATURES)).map((name) => name.toLowerCase()) : []);

function soundListCreature(key: string): string {
  const feeshName = key.toUpperCase().replace(/'/g, "").replace(/ /g, "_");
  return (GSM_CREATURE_NAMES[feeshName] ?? enumWords(feeshName)).toLowerCase();
}

const isCustomSoundFile = (source: string): boolean =>
  source.toLowerCase().endsWith(".ogg") && !source.startsWith(BUNDLED_SOUND_PREFIX) && !SOUND_RULE_BREAKERS.test(source);

function customCatchSounds(v: unknown, src: SourceValues): string[] {
  if (src.get(SOUND_MODE) !== CUSTOM_SOUND_MODE || !isObject(v)) return [];
  const alerted = alertedCreatures(src);
  return Object.entries(v).flatMap(([key, sound]) => {
    const creature = soundListCreature(key);
    const file = isObject(sound) ? sound.source : sound;
    const source = typeof file === "string" ? file.trim() : undefined;
    return source !== undefined && alerted.has(creature) && isCustomSoundFile(source) ? [`${creature}=${source}`] : [];
  });
}

const hasCustomCatchSounds: Convert = (v, src) => (customCatchSounds(v, src).length > 0 ? true : SKIP);

const customCatchSoundRules: Convert = (v, src) => {
  const sounds = customCatchSounds(v, src);
  return sounds.length > 0 ? sounds.join(", ") : SKIP;
};

const enumNames: Convert = (v) => (Array.isArray(v) ? selected(v).map(enumWords) : SKIP);

const joinedNames: Convert = (v) => {
  if (typeof v === "string") return v;
  if (!Array.isArray(v)) return SKIP;
  return selected(v).map((name) => name.trim()).filter((name) => name !== "").join(",");
};

const hiddenTrophyRarities: Convert = (v, src) =>
  typeof v === "boolean" ? (v ? selected(src.get(`${CHAT}hideTrophyCatchRarities`)).map(enumWords) : []) : SKIP;

const BARN_DESPAWN_WARNING_SECONDS = 60;

const backgroundOpacity: Convert = (v) => (typeof v === "number" && Number.isInteger(v) ? (v >>> 24) / 255 : SKIP);

const countsBobbers: Convert = (v, src) =>
  typeof v === "boolean" ? v && selected(src.get(`${OVERLAYS}nearbyEntitiesCounterTypes`)).includes("BOBBING_TIME") : SKIP;

const LAVA_WORLDS = `${WORLD}lavaReplacementWorlds`;
const CRIMSON_ISLE_LAVA = "CRIMSON_ISLE";

const replacesCrimsonLava = (src: SourceValues): boolean =>
  !src.has(LAVA_WORLDS) || selected(src.get(LAVA_WORLDS)).includes(CRIMSON_ISLE_LAVA);

const lavaReplaced: Convert = (v, src) => (typeof v === "boolean" ? v && replacesCrimsonLava(src) : SKIP);

const lavaIslands: Convert = (v) => (selected(v).includes(CRIMSON_ISLE_LAVA) ? ["crimson isle"] : SKIP);

const viewMode = as.map({ SESSION: "session", TOTAL: "total" });

type Alignment = "LEFT" | "CENTER" | "RIGHT";

const DEFAULT_OVERLAY_X = 10;
const DEFAULT_OVERLAY_Y = 10;
const DEFAULT_OVERLAY_SCALE = 1;

function readAlignment(v: unknown): Alignment {
  const name = typeof v === "string" ? v.toUpperCase() : "LEFT";
  return name === "CENTER" || name === "RIGHT" ? name : "LEFT";
}

function overlayPosition(fixedAlignment?: Alignment): Convert {
  return (v, _src, context) => {
    if (!isObject(v) || !finite(v.x) || !finite(v.y)) return SKIP;
    const scale = finite(v.scale) && v.scale > 0 ? v.scale : DEFAULT_OVERLAY_SCALE;
    if (v.x === DEFAULT_OVERLAY_X && v.y === DEFAULT_OVERLAY_Y && scale === DEFAULT_OVERLAY_SCALE) return SKIP;
    const alignment = fixedAlignment ?? readAlignment(v.alignment);
    if (alignment === "CENTER") return hudValue.at(v.x - context.screen.width / 2, v.y, scale, "TOP_CENTER");
    if (alignment === "RIGHT") return hudValue.at(v.x - context.screen.width, v.y, scale, "TOP_RIGHT");
    return hudValue.at(v.x, v.y, scale);
  };
}

const position = (overlay: string, to: string, fixedAlignment?: Alignment, when?: string[]): Rule =>
  r(`${OVERLAY_POSITION}${overlay}`, to, overlayPosition(fixedAlignment), when);

const bobberCounterPosition: Convert = (v, src, context) =>
  countsBobbers(src.get(`${OVERLAYS}nearbyEntitiesCounterOverlay`), src, context) === true ? overlayPosition()(v, src, context) : SKIP;

const WEATHER_OVERLAYS = [`${OVERLAYS}weatherTimerOverlay`, `${OVERLAYS}rainTimerOverlay`];
const weatherOverlayShown: Convert = (v, src) =>
  typeof v === "boolean" ? WEATHER_OVERLAYS.some((overlay) => src.get(overlay) === true) : SKIP;

const AREA_TRACKERS: [overlay: string, toggle: string][] = [
  ["magmaCoreFishingTracker", "magmaCoreFishingTrackerOverlay"],
  ["treasureFishingTracker", "treasureFishingTrackerOverlay"],
  ["torrhusCanyonTracker", "torrhusCanyonTrackerOverlay"],
  ["lotusAtollTracker", "lotusAtollTrackerOverlay"],
  ["galateaWaterTracker", "galateaWaterTrackerOverlay"],
  ["jerryWorkshopTracker", "jerryWorkshopTrackerOverlay"],
  ["waterHotspotsTracker", "waterHotspotsTrackerOverlay"],
  ["crimsonIsleTracker", "crimsonIsleTrackerOverlay"],
  ["bayouTracker", "bayouTrackerOverlay"],
];

const FISHING_ALERTS: [setting: string, alert: string][] = [
  ["alertOnNessieDestination", "world[Nessie Destination]"],
  ["alertOnSaltExpired", "gear[Salt Expired]"],
  ["alertOnPetLevelUp", "pets[Pet Maxed]"],
  ["showPetLevelUpPrice", "pets[Maxed Pet Price]"],
  ["alertOnDayNight", "world[Day and Night Start]"],
  ["alertOnFishingBagDisabled", "gear[Bait Sack Disabled]"],
  ["alertOnAnyReindrake", "world[Any Reindrake]"],
  ["alertOnPlayerDeath", "world[Player Death While Fishing]"],
  ["alertOnNonFishingArmor", "gear[No Fishing Armor]"],
  ["alertOnChumBucketAutoPickup", "gear[Chum Bucket Picked Up]"],
  ["alertOnThunderBottleCharged", "gear[Bottle Charged]"],
  ["alertOnOutOfAir", "world[Out of Air]"],
  ["alertOnConsumableExpiresSoon", "gear[Consumable Expiring Soon]"],
];

const SLOT_TEXTS: [setting: string, label: string][] = [
  ["trashBooksHighlighter", "trash_books"],
  ["katWrongPetsHighlighter", "kat_wrong_pets"],
  ["showThunderBottleProgress", "bottle_charge"],
  ["showMobyDuckProgress", "moby_duck"],
  ["showRodPartsSlotText", "rod_parts"],
];

const CLEANUPS: [setting: string, cleanup: string][] = [
  ["hideOtherPlayersFishingHooks", "hide_others_bobbers"],
  ["hidePlayersNearBobber", "hide_nearby_players"],
  ["hideTadgangNametags", "hide_tadgang_nametags"],
  ["muteJadeDragon", "mute_jade_dragon"],
  ["muteReindrakeGifts", "mute_reindrake_gifts"],
];

const rules: Rule[] = [
  ...both(RARE_CREATURE_ALERT, "sea_creature_alert", "rare"),
  ...neverHad(RARE_CREATURE_ALERT, "sea_creature_alert", "highlight_rare", "kill_time"),
  r(ALERTED_CREATURES, "sea_creature_alert.creatures", creatureNames),
  r(SOUND_MODE, "sea_creature_alert.sound", as.map({ OFF: false, NORMAL: true, [CUSTOM_SOUND_MODE]: true })),
  r(RARE_CREATURE_SHARE, "sea_creature_alert.share_rare_sc_coords", undefined, [RARE_CREATURE_ALERT]),
  r(`${CHAT}compactSeaCreaturesMessages`, "sea_creature_alert.catch_chat", as.ifTrue("short")),
  ...both(`${OVERLAYS}seaCreaturesHpOverlay`, "sea_creature_alert", "show_health_hud"),
  ...neverHad(`${OVERLAYS}seaCreaturesHpOverlay`, "sea_creature_alert", "highlight_rare", "kill_time"),
  r(`${OVERLAYS}seaCreaturesHpOverlayMaxCount`, "sea_creature_alert.health_rows", as.num),
  position("seaCreaturesHpTracker", "sea_creature_alert.own_health"),
  r(CATCH_SOUNDS, "sea_creature_alert.custom_sounds", hasCustomCatchSounds),
  r(CATCH_SOUNDS, "sea_creature_alert.custom_sound_rules", customCatchSoundRules),

  r(ALERTED_CREATURES, "vanquisher_alert", as.whenOn(vanquisherListed(RARE_CREATURE_ALERT), true)),
  r(`${CHAT}shareSeaCreaturesList`, "vanquisher_alert.share_vanquisher_coords", vanquisherListed(RARE_CREATURE_SHARE)),

  turnsOn(`${ALERTS}alertOnRareDrops`, "rare_drop_popup"),

  ...FISHING_ALERTS.flatMap(([setting, alert]) => both(`${ALERTS}${setting}`, "fishing_alerts", alert)),
  r(`${ALERTS}alertOnDayNightOnlyWhenFishing`, "fishing_alerts.day_night_fishing_only"),
  ...turnsOnWith(`${ALERTS}alertOnSpiritMaskUsed`, "invincibility_hud", "proc_alert"),
  ...turnsOnWith(`${ALERTS}alertOnSpiritMaskBack`, "invincibility_hud", "ready_alert"),

  ...turnsOnWith(`${ALERTS}alertOnTrophyFishDiscovered`, "trophy_fish_tracker", "discovery_alert"),
  ...turnsOnWith(`${ALERTS}alertOnTrophyFrogDiscovered`, "trophy_fish_tracker", "frog_discovery_alert"),
  ...turnsOnWith(`${CHAT}shareTrophyFishDiscovered`, "trophy_fish_tracker", "share_fish_discovery"),
  ...turnsOnWith(`${CHAT}shareTrophyFrogDiscovered`, "trophy_fish_tracker", "share_frog_discovery"),
  ...turnsOnWith(`${CHAT}hideTrophyFishCatches`, "trophy_fish_tracker", "hide_repeats", hiddenTrophyRarities),

  ...both(`${ALERTS}alertOnGoldenFishSpawn`, "golden_fish", "golden_fish_spawn_alert"),

  ...sharedSwitch(`${ALERTS}alertOnHotspotSeen`, "fishing_spots", "hotspot_found"),
  ...sharedSwitch(`${CHAT}messageOnHotspotFound`, "fishing_spots", "hotspot_found"),
  ...both(`${ALERTS}alertOnHotspotGone`, "fishing_spots", "hotspot_gone"),
  ...both(`${ALERTS}alertOnWormholeGone`, "fishing_spots", "wormhole_gone"),

  ...both(`${OVERLAYS}barnFishingTimerOverlay`, "barn_timer", "show_hud"),
  ...both(`${ALERTS}alertOnSeaCreaturesPersonalCap`, "barn_timer", "personal_cap_alert"),
  ...both(`${ALERTS}alertOnSeaCreaturesCountThreshold`, "barn_timer", "global_cap_alert"),
  r(`${ALERTS}seaCreaturesCountThreshold_Hub`, "barn_timer.threshold_hub", as.num),
  r(`${ALERTS}seaCreaturesCountThreshold_CrimsonIsle`, "barn_timer.threshold_crimson_isle", as.num),
  r(`${ALERTS}seaCreaturesCountThreshold_CrystalHollows`, "barn_timer.threshold_crystal_hollows", as.num),
  r(`${ALERTS}seaCreaturesCountThreshold_Galatea`, "barn_timer.threshold_galatea", as.num),
  r(`${ALERTS}seaCreaturesCountThreshold_Default`, "barn_timer.threshold_other", as.num),
  r(`${ALERTS}alertOnSeaCreaturesTimerThreshold`, "barn_timer"),
  r(`${ALERTS}alertOnSeaCreaturesTimerThreshold`, "barn_timer.warning_seconds", as.ifTrue(BARN_DESPAWN_WARNING_SECONDS, 0)),
  position("barnFishingTimer", "barn_timer.timer"),

  ...both(`${OVERLAYS}deployablesTimerOverlay`, "deployables", "show_hud"),
  ...both(`${ALERTS}alertOnDeployableExpiresSoon`, "deployables", "expiry_alert"),
  position("deployablesTimer", "deployables.hud"),

  ...WEATHER_OVERLAYS.flatMap((overlay) => [
    r(overlay, "weather_alert"),
    r(overlay, "weather_alert.show_hud", weatherOverlayShown),
    ...neverHad(overlay, "weather_alert", "alert_start"),
  ]),
  ...both(`${ALERTS}alertOnWeatherStartingSoon`, "weather_alert", "alert_soon"),
  ...neverHad(`${ALERTS}alertOnWeatherStartingSoon`, "weather_alert", "alert_start"),
  r(`${ALERTS}alertOnWeatherEventTypes`, "weather_alert.events", enumNames),
  position("weatherTimer", "weather_alert.hud"),

  ...both(`${OVERLAYS}fishingFestivalTrackerOverlay`, "fishing_festival", "show_hud"),
  ...both(`${ALERTS}alertOnFishingFestivalEnded`, "fishing_festival", "festival_summary"),
  ...sectionRules(FISHING_TRACKER_SECTIONS, `${ALERTS}trackPersonalBestFishingFestival`, ["parts[Personal Bests]"]),
  position("fishingFestivalTracker", "fishing_festival.festival_hud"),

  ...both(`${OVERLAYS}baitTrackerOverlay`, "fishing_bait", "bait_display"),
  ...both(`${ALERTS}alertOnBaitChanged`, "fishing_bait", "bait_change_warning"),
  position("baitTracker", "fishing_bait.bait_hud"),

  ...sectionRules(FISHING_TRACKER_SECTIONS, `${OVERLAYS}seaCreaturesTrackerOverlay`, ["parts[Sea Creatures]"]),
  r(`${OVERLAYS}showSeaCreaturesPercentage`, "fishing_tracker.show_share"),
  r(`${OVERLAYS}seaCreaturesTrackerShowTop`, "fishing_tracker.max_rows", as.num),
  position("seaCreaturesTracker", "fishing_tracker.sea_creature_hud"),

  r(`${OVERLAYS}fishingProfitTrackerOverlay`, "fishing_profit"),
  r(`${OVERLAYS}shouldShowCostsInFishingProfitTracker`, "fishing_profit.show_costs"),
  r(`${OVERLAYS}shouldShowNetProfitInFishingProfitTracker`, "fishing_profit.show_net_profit"),
  r(`${OVERLAYS}shouldShowCatchesInFishingProfitTracker`, "fishing_profit.show_catches"),
  position("fishingProfitTracker", "fishing_profit.profit"),

  r(`${OVERLAYS}fishingHookTimerOverlay`, "bobber_timer"),
  position("fishingHookTimer", "bobber_timer.bobber_hud", "CENTER"),

  ...sectionRules(FISHING_TRACKER_SECTIONS, `${OVERLAYS}efficiencyTrackerOverlay`, ["parts[Efficiency]"]),
  position("efficiencyTracker", "fishing_tracker.efficiency_hud"),

  r(`${OVERLAYS}nearbyEntitiesCounterOverlay`, "fishing_extras", countsBobbers),
  r(`${OVERLAY_POSITION}nearbyEntitiesCounter`, "fishing_extras.bobbin_hud", bobberCounterPosition),

  r(`${OVERLAYS}archfiendDiceProfitTrackerOverlay`, "archfiend_dice"),
  r(`${DATA}archfiendDiceProfit.viewMode`, "archfiend_dice.view", viewMode),
  position("archfiendDiceProfitTracker", "archfiend_dice.tracker"),

  ...AREA_TRACKERS.flatMap(([, toggle]) => sectionRules(FISHING_TRACKER_SECTIONS, `${OVERLAYS}${toggle}`, ["parts[Catches Since]"])),
  ...AREA_TRACKERS.map(([overlay, toggle]) => position(overlay, "fishing_tracker.tracker", undefined, [`${OVERLAYS}${toggle}`])),
  r(`${DATA}magmaCoreFishing.viewMode`, "fishing_tracker.view", viewMode, [`${OVERLAYS}magmaCoreFishingTrackerOverlay`]),
  r(`${DATA}treasureFishing.viewMode`, "fishing_tracker.view", viewMode, [`${OVERLAYS}treasureFishingTrackerOverlay`]),

  r(`${OVERLAYS}overlaysBackgroundColor1`, "gsm_settings.hud_opacity", backgroundOpacity, [`${OVERLAYS}overlaysBackground`]),

  ...SLOT_TEXTS.flatMap(([setting, label]) => both(`${ITEMS}${setting}`, "fishing_items", label)),
  r(`${ITEMS}trashBooksHighlighterNames`, "fishing_items.trash_book_names", joinedNames),
  ...turnsOnWith(`${ITEMS}showAutoRecombFlag`, "item_badges", "recomb_indicator", as.ifTrue(true)),
  ...turnsOnWith(`${ITEMS}showExpertiseKillsTooltip`, "tooltip_info", "stacking_enchant_progress", as.ifTrue(true)),

  r(`${WORLD}replaceLavaWithWater`, "lava_replacement", lavaReplaced),
  r(LAVA_WORLDS, "lava_replacement.islands", lavaIslands),
  r(`${WORLD}tintReplacedLava`, "lava_replacement.tint"),
  r(`${WORLD}lavaTintColor`, "lava_replacement.tint_color", as.opaqueColor),

  ...CLEANUPS.flatMap(([setting, cleanup]) => both(`${WORLD}${setting}`, "fishing_cleanup", cleanup)),
];

const CONFIG_ANCHORS: [category: string, setting: string][] = [
  ["Alerts", "alertOnRareSeaCreatures"],
  ["Overlays", "seaCreaturesTrackerOverlay"],
  ["Chat", "shareRareSeaCreatures"],
  ["World Rendering", "hideOtherPlayersFishingHooks"],
];

function configCatchSounds(json: Record<string, unknown>): [string, unknown][] {
  const sounds = isObject(json.Alerts) ? json.Alerts.customSeaCreatureAlertSounds : undefined;
  return isObject(sounds) && Object.keys(sounds).length > 0 ? [[CATCH_SOUNDS, sounds]] : [];
}

function isFeeshConfig(path: string, json: Record<string, unknown>): boolean {
  if (!("rconfig:version" in json)) return false;
  if (pathEndsWith(path, "feesh/config.jsonc")) return true;
  return CONFIG_ANCHORS.some(([category, setting]) => {
    const section = json[category];
    return isObject(section) && setting in section;
  });
}

const OVERLAY_KEYS = new Set([
  "seaCreaturesTracker", "fishingProfitTracker", "nearbyEntitiesCounter", "barnFishingTimer", "deployablesTimer", "consumablesTimer",
  "seaCreaturesHpTracker", "fishingHookTimer", "baitTracker", "efficiencyTracker", "weatherTimer", "fishingFestivalTracker",
  "jerryWorkshopTracker", "bayouTracker", "waterHotspotsTracker", "crimsonIsleTracker", "galateaWaterTracker", "torrhusCanyonTracker",
  "lotusAtollTracker", "treasureFishingTracker", "magmaCoreFishingTracker", "archfiendDiceProfitTracker",
]);

const hasCoords = (v: unknown): boolean => isObject(v) && finite(v.x) && finite(v.y);

function isOverlayCoordsFile(path: string, json: Record<string, unknown>): boolean {
  const entries = Object.entries(json);
  if (!entries.every(([, coords]) => hasCoords(coords))) return false;
  if (fileName(path) === "overlaycoordsdata.json") return true;
  return entries.length > 0 && entries.every(([overlay]) => OVERLAY_KEYS.has(overlay));
}

function overlayValues(json: Record<string, unknown>): SourceValues {
  return new Map(Object.entries(json).map(([overlay, coords]) => [`${OVERLAY_POSITION}${overlay}`, coords]));
}

const VIEW_MODE_TRACKERS = ["treasureFishing", "magmaCoreFishing", "archfiendDiceProfit"];

function isTrackerData(json: Record<string, unknown>): boolean {
  return "isWelcomeMessageShown" in json && "lastChangelogShown" in json && isObject(json.seaCreatures);
}

function trackerDataValues(json: Record<string, unknown>): SourceValues {
  const values: SourceValues = new Map();
  for (const tracker of VIEW_MODE_TRACKERS) {
    const data = json[tracker];
    if (isObject(data) && typeof data.viewMode === "string") values.set(`${DATA}${tracker}.viewMode`, data.viewMode);
  }
  return values;
}

const CATCH_SOUND_LIST = "usercatchsounds.json";

const SOUND_LISTS = [CATCH_SOUND_LIST, "userdropsounds.json"];

function isSoundList(path: string, json: Record<string, unknown>): boolean {
  if (!SOUND_LISTS.includes(fileName(path))) return false;
  return Object.values(json).every((sound) => isObject(sound) && typeof sound.source === "string");
}

const soundListValues = (path: string, json: Record<string, unknown>): SourceValues =>
  new Map(fileName(path) === CATCH_SOUND_LIST ? [[CATCH_SOUNDS, json]] : []);

export const feesh: Source = {
  id: "feesh",
  label: "Feesh",
  where: "config/feesh/config.jsonc and config/feesh/overlayCoordsData.json",
  read({ path, json }) {
    if (!isObject(json)) return undefined;
    if (isFeeshConfig(path, json)) return { values: new Map([...flattenObject(json), ...configCatchSounds(json)]) };
    if (isTrackerData(json)) return { values: trackerDataValues(json) };
    if (isSoundList(path, json)) return { values: soundListValues(path, json) };
    if (isOverlayCoordsFile(path, json)) return { values: overlayValues(json) };
    return undefined;
  },
  rules,
  ignoresUnmapped: (path) => path.endsWith("CustomStyle"),
};
