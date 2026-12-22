import { test } from "node:test";
import assert from "node:assert/strict";
import { gsmFeatures, readFiles, ruleTarget } from "../engine.ts";
import { convertWith } from "../testing.ts";
import { sba } from "./sba.ts";

type FeatureData = Record<string, unknown>;
type Features = Record<string, FeatureData>;

const CONFIG_PATH = "config/skyblockaddons/configurations.json";
const configFile = (features: Features) => ({ configVersion: 11, lastFeatureId: 267, features });
const convertSba = (features: Features) => convertWith(sba, { [CONFIG_PATH]: configFile(features) });
const claims = (path: string, json: unknown) => sba.read({ path, json }) !== undefined;

const feature = (value: unknown, settings?: Record<string, unknown>): FeatureData => (settings ? { value, settings } : { value });
const placed = (
  value: unknown, anchorPoint: string, coords: [number, number], more: FeatureData = {},
): FeatureData => ({ value, anchorPoint, coords, ...more });
const hudOf = (features: Features, feature: string, setting: string) => {
  const result = convertSba(features);
  assert.deepEqual(result.problems, []);
  assert.equal(result.screenUsed, false);
  return result.config[feature]?.[setting];
};

test("sba claims its config whatever the file is called", () => {
  const config = configFile({ HEALTH_BAR: feature(true), WARNING_TIME: feature(4) });
  assert.ok(claims(CONFIG_PATH, config));
  assert.ok(claims("configurations.json", config));
  assert.ok(claims("my sba backup.json", config));
});

test("sba does not claim files of another shape", () => {
  const features = { HEALTH_BAR: feature(true) };
  assert.equal(claims(CONFIG_PATH, { lastFeatureId: 267, features }), false);
  assert.equal(claims(CONFIG_PATH, { configVersion: "11", features }), false);
  assert.equal(claims(CONFIG_PATH, { configVersion: 11, features: {} }), false);
  assert.equal(claims(CONFIG_PATH, { configVersion: 11, features: [] }), false);
  assert.equal(claims(CONFIG_PATH, { configVersion: 11, features: { HEALTH_BAR: true } }), false);
  assert.equal(claims(CONFIG_PATH, { configVersion: 11, features: { HEALTH_BAR: { coords: [1, 2] } } }), false);
  assert.equal(claims(CONFIG_PATH, { configVersion: 11, features: { healthBar: feature(true) } }), false);
  assert.equal(claims(CONFIG_PATH, [configFile(features)]), false);
  assert.equal(claims(CONFIG_PATH, "configVersion"), false);
});

test("sba does not claim other mods files", () => {
  const others: Record<string, unknown> = {
    "odin-config.json": [{ name: "Dungeon Map", enabled: true, settings: { "Dungeon Map": { x: 10, y: 10, scale: 2, enabled: true } } }],
    "config/skyhanni/config.json": { lastVersion: 97, about: { autoUpdates: true }, gui: { keyBindOpen: 78 } },
    "config/skyblocker.json": { version: 5, general: { enableTips: true }, uiAndVisuals: { fancyCraftingTable: true } },
    "gsm.json": { status_bars: { enabled: true, show_health: false } },
    "config/other/configurations.json": { configVersion: 3, features: { status_bars: { enabled: true } } },
  };
  for (const [path, json] of Object.entries(others)) assert.equal(claims(path, json), false, path);
  const { statuses, inputs } = readFiles([sba], [{ path: "odin-config.json", text: JSON.stringify(others["odin-config.json"]) }]);
  assert.equal(statuses[0].source, undefined);
  assert.deepEqual(inputs, []);
});

test("sba data files next to the config are read without adding anything", () => {
  const persistent = { kills: 12, totalKills: 340, summoningEyeCount: 2, slayerTracker: { slayerKills: {} }, dragonTracker: { eyesPlaced: 0 } };
  const equipment = { equipmentStorage: { someProfile: [] } };
  const pets = { currentPetIdx: 3, petMap: {} };
  const result = convertWith(sba, {
    [CONFIG_PATH]: configFile({ LOCK_SLOTS: feature(true) }),
    "config/skyblockaddons/persistentValues.json": persistent,
    "config/skyblockaddons/equipmentCache.json": equipment,
    "config/skyblockaddons/petCache.json": pets,
  });
  assert.deepEqual(result.config, { slot_lock: { enabled: true } });
  assert.deepEqual(result.unmapped, []);
  assert.deepEqual(result.setupSummary, []);

  assert.equal(sba.read({ path: "persistentValues.json", json: persistent })?.values.size, 0);
  assert.equal(claims("persistentValues.json", { kills: 12 }), false);
  assert.equal(claims("petCache.json", { petMap: {} }), false);
  assert.equal(claims("somewhere/else.json", persistent), false);
  assert.equal(claims("equipmentCache.json", persistent), false);
});

test("sba has no portable data and every rule points at a gsm feature or setting", () => {
  assert.equal(sba.portable, undefined);
  const bad: string[] = [];
  for (const rule of sba.rules) {
    const { featureId, settingId, entry } = ruleTarget(rule.to);
    const target = gsmFeatures.get(featureId);
    const setting = target?.settings.find((s) => s.id === settingId);
    if (!target) bad.push(`${rule.from} to ${rule.to}: no feature`);
    else if (settingId && !setting) bad.push(`${rule.from} to ${rule.to}: no setting`);
    else if (setting?.local) bad.push(`${rule.from} to ${rule.to}: local setting`);
    else if (entry && !setting?.options?.includes(entry)) bad.push(`${rule.from} to ${rule.to}: no entry`);
    else if (!settingId && !target.toggleable) bad.push(`${rule.from} to ${rule.to}: feature cannot be switched`);
  }
  assert.deepEqual(bad, []);
});

test("sba hud rules only write gsm hud settings and no rule reads a key", () => {
  for (const rule of sba.rules) {
    const [featureId, settingId] = rule.to.split(".", 2);
    const kind = gsmFeatures.get(featureId)?.settings.find((s) => s.id === settingId)?.kind;
    assert.equal(rule.from.endsWith(".hud"), kind === "hud", `${rule.from} to ${rule.to}`);
    assert.notEqual(kind, "keybind", rule.to);
  }
});

test("sba bars and stat texts", () => {
  const result = convertSba({
    HEALTH_BAR: feature(false),
    MANA_BAR: feature(true),
    SPEED_PERCENTAGE: feature(true),
    HIDE_FOOD_ARMOR_BAR: feature(false),
    HIDE_HEALTH_BAR: feature(true, { HIDE_ONLY_OUTSIDE_RIFT: false }),
    HEALTH_TEXT: feature(false),
    MANA_TEXT: feature(true, { MANA_TEXT_ICON: false }),
    DEFENCE_TEXT: feature(false),
  });
  assert.deepEqual(result.config.status_bars, {
    enabled: true,
    bars: ["Mana", "Defense", "Experience", "Speed", "Air", "Stats Text"],
    hide: ["Hearts", "Air", "Experience", "Action Bar Stats"],
  });
  assert.deepEqual(result.problems, []);

  const overflow = (manaText: boolean) => convertSba({ MANA_TEXT: feature(manaText), OVERFLOW_MANA: feature(true) });
  assert.deepEqual(overflow(true).config.status_bars, { enabled: true, bars: ["Stats Text"], hide: ["Action Bar Stats"] });
  assert.deepEqual(overflow(true).unmapped, []);
  assert.deepEqual(overflow(false).config.status_bars, {
    bars: ["Health", "Mana", "Defense", "Experience", "Speed", "Air"], hide: ["Hearts", "Hunger", "Armor", "Air", "Experience"],
  });

  const off = convertSba({ HEALTH_BAR: feature(false), MANA_BAR: feature(false), HIDE_FOOD_ARMOR_BAR: feature(false), HIDE_HEALTH_BAR: feature(false) });
  assert.deepEqual(off.config.status_bars, { enabled: false, bars: ["Defense", "Experience", "Speed", "Air"], hide: [] });

  const foodOnly = convertSba({ HEALTH_BAR: feature(true), HIDE_FOOD_ARMOR_BAR: feature(true), HIDE_HEALTH_BAR: feature(false) });
  assert.deepEqual(foodOnly.config.status_bars.hide, ["Hunger", "Armor", "Air", "Experience"]);
});

test("sba vitality bar, overflow mana color and effective health position", () => {
  const { config, problems, unmapped } = convertSba({
    HEALTH_BAR: feature(false),
    MANA_BAR: feature(false),
    VITALITY_BAR: placed(true, "BOTTOM_MIDDLE", [60, -50], { color: 0xaa0000 }),
    MANA_TEXT: feature(true),
    OVERFLOW_MANA: { value: true, color: 0x55ffff },
    EFFECTIVE_HEALTH_TEXT: placed(false, "BOTTOM_MIDDLE", [80, -40], { guiScale: 2 }),
  });
  assert.deepEqual(config.status_bars, {
    enabled: true,
    bars: ["Defense", "Experience", "Speed", "Air", "Vitality", "Stats Text"],
    hide: ["Hearts", "Hunger", "Armor", "Air", "Experience", "Action Bar Stats"],
    vitality: { x: 60, y: -47.5, scale: 0.8, anchor: "BOTTOM_CENTER" },
    vitality_color: 0xaa0000,
    overflow_mana_color: 0x55ffff,
    effective_health: { x: 80, y: -33, scale: 2, anchor: "BOTTOM_CENTER" },
  });
  assert.deepEqual(problems, []);
  assert.deepEqual(unmapped, []);

  const untouched = convertSba({
    VITALITY_BAR: placed(true, "BOTTOM_MIDDLE", [49, -37], { color: -2 }),
    EFFECTIVE_HEALTH_TEXT: placed(false, "BOTTOM_MIDDLE", [114, -27]),
  }).config.status_bars;
  assert.deepEqual(untouched, { enabled: true, bars: ["Health", "Mana", "Defense", "Experience", "Speed", "Air", "Vitality"] });
});

test("sba chat copying only carries ctrl click", () => {
  assert.deepEqual(convertSba({ CHAT_MESSAGE_COPYING: feature(true) }).config.chat_tools, {
    enabled: true, copy_ctrl_click: true, copy_right_click: false, image_preview: false,
  });
  assert.equal(convertSba({ CHAT_MESSAGE_COPYING: feature(false) }).config.chat_tools?.enabled, undefined);
});

test("sba dungeon features", () => {
  const { config, problems } = convertSba({
    DUNGEONS_MAP_DISPLAY: feature(true, { ROTATE_MAP: true, SHOW_PLAYER_HEADS_ON_MAP: false }),
    SHOW_DUNGEON_MILESTONE: feature(true),
    DUNGEONS_COLLECTED_ESSENCES_DISPLAY: feature(false),
    DUNGEON_DEATH_COUNTER: feature(true),
    SHOW_DUNGEON_TEAMMATE_NAME_OVERLAY: feature(false),
    DUNGEONS_SECRETS_DISPLAY: feature(true),
    FIRE_FREEZE_TIMER: feature(true, { FIRE_FREEZE_SOUND: false, FIRE_FREEZE_WHEN_HOLDING: true }),
    DUNGEON_PROFIT_OVERLAY: feature(true, { SHOW_KISMET_FEATHER_LOSS: true }),
    SHOW_BASE_STAT_BOOST_PERCENTAGE: feature(false),
    SHOW_ITEM_DUNGEON_FLOOR: feature(true),
  });
  assert.deepEqual(config.dungeon_map, { enabled: true, player_heads: false });
  assert.deepEqual(config.run_timer, { enabled: true, lines: ["Class Milestone"] });
  assert.deepEqual(config.dungeon_teammates, { enabled: true, class_name_tags: false, class_prefix: false, death_counter: true });
  assert.deepEqual(config.room_info, { enabled: true, room_info: true });
  assert.deepEqual(config.professor_helper, { enabled: true, fire_freeze_alert: false });
  assert.deepEqual(config.chest_profit, { enabled: true, croesus_profit: true, reward_chest_profit: true });
  assert.deepEqual(config.kuudra_profit, { enabled: true, reward_chest_profit: true });
  assert.deepEqual(config.dungeon_item_helpers, { quality_tooltip: true });
  assert.deepEqual(problems, []);
});

test("sba rain timer brings the gsm weather hud without its alert", () => {
  const rain = convertSba({ BIRCH_PARK_RAINMAKER_TIMER: placed(true, "TOP_RIGHT", [-100, 60]) });
  assert.deepEqual(rain.config, {
    weather_alert: { enabled: true, alert_start: false, hud: { x: -81, y: 52, anchor: "TOP_RIGHT" }, show_hud: true },
  });
  assert.deepEqual(rain.problems, []);
  assert.deepEqual(convertSba({ BIRCH_PARK_RAINMAKER_TIMER: feature(false) }).config, {});
});

test("sba slayer, end and fishing features", () => {
  const { config, problems, unmapped } = convertSba({
    REVENANT_SLAYER_TRACKER: feature(false),
    VOIDGLOOM_SLAYER_TRACKER: feature(true),
    BOSS_APPROACH_ALERT: feature(true, { REPEATING_BOSS_APPROACH_ALERT: false }),
    HIDE_SVEN_PUP_NAMETAGS: feature(true),
    ZEALOT_COUNTER: feature(false),
    SHOW_TOTAL_ZEALOT_COUNT: feature(true),
    SHOW_AVERAGE_ZEALOTS_PER_EYE: feature(false),
    ENDSTONE_PROTECTOR_DISPLAY: feature(false),
    REMAINING_BAITS_DISPLAY: feature(true),
    LEGENDARY_SEA_CREATURE_WARNING: feature(true),
    TREVOR_THE_TRAPPER_FEATURES: feature(true, { TREVOR_HIGHLIGHT_TRACKED_ENTITY: false }),
    DRILL_FUEL_BAR: feature(false),
    DRILL_FUEL_TEXT: feature(true),
    DRAGON_STATS_TRACKER: feature(true, { DRAGON_TRACKER_TEXT_MODE: true, DRAGONS_NEST_ONLY: true }),
    THUNDER_BOTTLE_DISPLAY: feature(true, { ABBREVIATE_THUNDER_DISPLAYS_DENOMINATOR: false }),
  });
  assert.deepEqual(config.slayer_profit, { enabled: true, mode: "Total" });
  assert.deepEqual(config.dragon_fight, { enabled: true, dragon_profit: true });
  assert.deepEqual(config.fishing_items, { enabled: true, bottle_charge: true });
  assert.equal(config.slayer, undefined);
  assert.ok(unmapped.some((u) => u.path === "BOSS_APPROACH_ALERT"));
  assert.deepEqual(config.slayer_cleanup, { enabled: true, hidden: ["Sven Pup Nametags"] });
  assert.deepEqual(config.zealots_and_nodes, {
    enabled: true, ender_nodes: false, protector_tracker: false, protector_waypoint: false, special_zealots: false, zealot_counter: true,
  });
  assert.deepEqual(config.fishing_bait, { enabled: true, bait_display: true });
  assert.deepEqual(config.sea_creature_alert, {
    enabled: true, double_hook: false, highlight_rare: false, kill_time: false, rare: true, show_health_hud: false,
  });
  assert.deepEqual(config.trapper_helpers, { enabled: true, highlight_animal: false, rarity_colors: false });
  assert.deepEqual(config.pickaxe_ability, { enabled: true, drill_fuel_hud: true, fuel_bar: true, ready_alert: false });
  assert.deepEqual(problems, []);

  const quiet = convertSba({
    SVEN_SLAYER_TRACKER: feature(false),
    DRAGON_STATS_TRACKER: feature(false),
    TREVOR_THE_TRAPPER_FEATURES: feature(true, { TREVOR_HIGHLIGHT_TRACKED_ENTITY: true }),
  }).config;
  assert.deepEqual(quiet.slayer_profit, { enabled: false });
  assert.deepEqual(quiet.dragon_fight, { enabled: false, dragon_profit: false });
  assert.deepEqual(quiet.trapper_helpers, { enabled: true, highlight_animal: true, rarity_colors: true });
});

test("sba inventory, tooltip and alert features", () => {
  const { config, problems } = convertSba({
    FULL_INVENTORY_WARNING: feature(true, { REPEATING_FULL_INVENTORY_WARNING: true }),
    MINION_FULL_WARNING: feature(false),
    MINION_STOP_WARNING: feature(true),
    SHOW_BACKPACK_PREVIEW: feature(true, { BACKPACK_STYLE: "GUI", PERSONAL_COMPACTOR_PREVIEW: false, ENDER_CHEST_PREVIEW: true }),
    DONT_RESET_CURSOR_INVENTORY: feature(true),
    LOCK_SLOTS: feature(true, { DRAW_LOCK_ONLY_WHEN_HOVERED: false }),
    SHOW_ITEM_COOLDOWNS: feature(false),
    HIDE_EFFECTS_HUD: feature(true),
    DISABLE_EMPTY_GLASS_PANES: feature(false),
    ITEM_PRICES_IN_TOOLTIP: feature(true, {
      NPC_SELL_PRICES_IN_TOOLTIP: true, LOWEST_BIN_PRICES_IN_TOOLTIP: false, BAZAAR_PRICES_IN_TOOLTIP: true,
      LBIN_AVERAGE_PRICES_IN_TOOLTIP: false, LBIN_AVERAGES_TYPE: "ONE_DAY", BAZAAR_PRICES_UPDATE_INTERVAL: 5,
      ALWAYS_SHOW_BULK_PRICE: false,
    }),
    NO_ARROWS_LEFT_ALERT: feature(true),
    OUTBID_ALERT_SOUND: feature(false),
    FETCHUR_TODAY: feature(true),
    WARNING_TIME: feature(6),
    ITEM_PICKUP_LOG: feature(true, { RENDER_ITEM_ON_LOG: true }),
    SKILL_DISPLAY: feature(false),
    PET_DISPLAY: feature(true, { PET_ITEM_STYLE: "SHOW_ITEM" }),
    DEPLOYABLE_STATUS_DISPLAY: feature(true, { DEPLOYABLE_DISPLAY_STYLE: "DETAILED" }),
  });
  assert.deepEqual(config.inventory_alerts, { enabled: true, full_inventory: true, minion_full: false, minion_stopped: true, repeat_full: true });
  assert.deepEqual(config.container_preview, { enabled: true, compactors: false, storage_pages: true });
  assert.deepEqual(config.input_tweaks, { enabled: true, save_cursor: true });
  assert.deepEqual(config.slot_lock, { enabled: true });
  assert.deepEqual(config.item_cooldowns, { enabled: false, slot_overlay: false });
  assert.deepEqual(config.no_render, { enabled: true, menus: [], overlays: ["Status Effect Icons"] });
  assert.deepEqual(config.item_value_tooltip, { enabled: true, avg_bin: false, bazaar: true, lowest_bin: false, npc_sell_price: true });
  assert.deepEqual(config.quiver_hud, { no_arrows_alert: true });
  assert.deepEqual(config.auction_helpers, { outbid_alert: false });
  assert.deepEqual(config.dwarven_solvers, { fetchur_solver: true });
  assert.deepEqual(config.popup_alerts, { duration_sec: 6 });
  assert.deepEqual(config.item_pickup_log, { enabled: true });
  assert.deepEqual(config.skill_progress, { enabled: false });
  assert.deepEqual(config.pet_hud, { enabled: true });
  assert.deepEqual(config.deployables, { enabled: true, show_buffs: true });
  assert.deepEqual(problems, []);

  const compact = convertSba({ DEPLOYABLE_STATUS_DISPLAY: feature(true, { DEPLOYABLE_DISPLAY_STYLE: "COMPACT" }) }).config;
  assert.deepEqual(compact.deployables, { enabled: true, show_buffs: false });

  const bulk = convertSba({ ITEM_PRICES_IN_TOOLTIP: feature(true, { ALWAYS_SHOW_BULK_PRICE: true }) }).config;
  assert.deepEqual(bulk.item_value_tooltip, { enabled: true, stack_total: true });
});

test("sba item texts become gsm slot badges and tooltip lines", () => {
  const { config, unmapped, problems } = convertSba({
    TICKER_CHARGES_DISPLAY: feature(true),
    SPIRIT_SCEPTRE_DISPLAY: feature(false, { DISABLE_SPIRIT_SCEPTRE_MESSAGES: true }),
    SHOW_SWORD_KILLS: feature(true),
    SHOW_STACKING_ENCHANT_PROGRESS: feature(true),
    SHOW_SKYBLOCK_ITEM_ID: feature(true),
    ENCHANTMENT_LORE_PARSING: feature(true, { SHOW_MISSING_ENCHANTS: false }),
  });
  assert.deepEqual(config.item_charge_badges, { enabled: true, sceptre_hits: false, sword_kills: true, tickers: true });
  assert.deepEqual(config.tooltip_info, { enabled: true, missing_enchants: false, stacking_enchant_progress: true });
  assert.deepEqual(config.item_data_copy, { enabled: true, id_in_tooltip: true });
  assert.equal(config.chat_filter, undefined);
  assert.deepEqual(unmapped, []);
  assert.deepEqual(problems, []);

  const off = convertSba({
    TICKER_CHARGES_DISPLAY: feature(false),
    SHOW_STACKING_ENCHANT_PROGRESS: feature(false),
    SHOW_SKYBLOCK_ITEM_ID: feature(false),
  }).config;
  assert.deepEqual(off.item_charge_badges, { enabled: false, tickers: false });
  assert.deepEqual(off.tooltip_info, { enabled: false, stacking_enchant_progress: false });
  assert.deepEqual(off.item_data_copy, { enabled: false, id_in_tooltip: false });
});

test("sba slider values are clamped to the gsm range", () => {
  assert.deepEqual(convertSba({ WARNING_TIME: feature(4) }).config.popup_alerts, { duration_sec: 4 });
  const range = gsmFeatures.get("popup_alerts")!.settings.find((s) => s.id === "duration_sec")!.range!;
  assert.equal(convertSba({ WARNING_TIME: feature(9999) }).config.popup_alerts.duration_sec, range[1]);
  assert.equal(convertSba({ WARNING_TIME: feature("soon") }).config.popup_alerts, undefined);
});

test("sba multi values list only what was switched on", () => {
  const events = (darkAuction: boolean, farming: boolean) =>
    convertSba({ DARK_AUCTION_TIMER: feature(darkAuction), FARM_EVENT_TIMER: feature(farming) }).config.skyblock_events;
  assert.deepEqual(events(true, true), { enabled: true, hud_events: ["Dark Auction", "Jacob's Farming Contest"] });
  assert.deepEqual(events(false, true), { enabled: true, hud_events: ["Jacob's Farming Contest"] });
  assert.deepEqual(events(false, false), { enabled: false });

  const filter = (pads: boolean, sceptre: boolean, sceptreMessages: boolean) => convertSba({
    DISABLE_TELEPORT_PAD_MESSAGES: feature(pads),
    SPIRIT_SCEPTRE_DISPLAY: feature(sceptre, { DISABLE_SPIRIT_SCEPTRE_MESSAGES: sceptreMessages }),
  }).config.chat_filter;
  assert.deepEqual(filter(true, true, true), { enabled: true, hide: ["teleport pads", "ability hit counts"] });
  assert.deepEqual(filter(true, false, true), { enabled: true, hide: ["teleport pads"] });
  assert.deepEqual(filter(false, true, true), { enabled: true, hide: ["ability hit counts"] });
  assert.deepEqual(filter(false, true, false), { enabled: false });
  assert.deepEqual(filter(false, false, true), { enabled: false });
});

test("sba message hiding is taken over from the switch that hides the messages", () => {
  const takenOver = (pads: boolean, sceptre: boolean, sceptreMessages: boolean) => convertSba({
    DISABLE_TELEPORT_PAD_MESSAGES: feature(pads),
    SPIRIT_SCEPTRE_DISPLAY: feature(sceptre, { DISABLE_SPIRIT_SCEPTRE_MESSAGES: sceptreMessages }),
  }).applied.filter((rule) => rule.to === "chat_filter" && rule.value === true).map((rule) => rule.from);
  const sceptreMessages = "SPIRIT_SCEPTRE_DISPLAY.DISABLE_SPIRIT_SCEPTRE_MESSAGES";
  assert.deepEqual(takenOver(true, true, true), ["DISABLE_TELEPORT_PAD_MESSAGES", sceptreMessages]);
  assert.deepEqual(takenOver(true, true, false), ["DISABLE_TELEPORT_PAD_MESSAGES"]);
  assert.deepEqual(takenOver(false, true, true), [sceptreMessages]);
  assert.deepEqual(takenOver(true, false, true), ["DISABLE_TELEPORT_PAD_MESSAGES"]);
  assert.deepEqual(takenOver(false, false, true), []);
});

test("sba colors are argb ints and chroma is not carried over", () => {
  const { config, problems } = convertSba({
    SHOW_HEALING_CIRCLE_WALL: { value: true, color: 0x55ff55, settings: { HEALING_CIRCLE_OPACITY: 0.2 } },
    SHOW_DUNGEON_TEAMMATE_NAME_OVERLAY: feature(true, {
      CLASS_COLORED_TEAMMATE: true, HEALER_COLOR: -43521, MAGE_COLOR: -11141121, BERSERK_COLOR: -5636096, ARCHER_COLOR: -2, TANK_COLOR: -16733696,
    }),
    ENCHANTMENT_LORE_PARSING: feature(true, {
      HIGHLIGHT_ENCHANTMENTS: true, PERFECT_ENCHANT_COLOR: -2, GREAT_ENCHANT_COLOR: -22016, GOOD_ENCHANT_COLOR: -11184641,
      POOR_ENCHANT_COLOR: -5592406, ULTIMATE_ENCHANT_COLOR: -43521, PERFECT_ENCHANT_BOLD: true, SHOW_MISSING_ENCHANTS: true,
    }),
    REPLACE_ROMAN_NUMERALS_WITH_NUMBERS: feature(true),
  });
  assert.deepEqual(config.healing_circle, { enabled: true, circle_color: 0xff55ff55 | 0 });
  assert.deepEqual(config.dungeon_class_colors, { berserk_color: 0xaa0000, healer_color: 0xff55ff, mage_color: 0x55ffff, tank_color: 0x00aa00 });
  assert.deepEqual(config.enchant_colors, {
    enabled: true, arabic_levels: true, bold_perfect: true,
    good_color: -11184641, great_color: -22016, poor_color: -5592406, ultimate_color: -43521,
  });
  assert.deepEqual(config.tooltip_info, { enabled: true, missing_enchants: true });
  assert.deepEqual(problems, []);
});

test("sba sub options only switch a gsm feature while their parent is on", () => {
  const { config } = convertSba({
    ENCHANTMENT_LORE_PARSING: feature(false, { HIGHLIGHT_ENCHANTMENTS: true, SHOW_MISSING_ENCHANTS: true, GREAT_ENCHANT_COLOR: -22016 }),
    SHOW_DUNGEON_TEAMMATE_NAME_OVERLAY: feature(false, { HEALER_COLOR: -43521 }),
  });
  assert.equal(config.enchant_colors.enabled, undefined);
  assert.equal(config.tooltip_info.enabled, undefined);
  assert.equal(config.dungeon_class_colors, undefined);
  assert.deepEqual(config.dungeon_teammates, { enabled: false, class_name_tags: false, class_prefix: false });
});

test("sba switches without a gsm match are listed, its own menu switches are not", () => {
  const result = convertSba({
    FANCY_WARP_MENU: feature(true, { DOUBLE_WARP: true }),
    COMPACT_TAB_LIST: feature(true),
    DISCORD_RPC: feature(true, { DISCORD_RP_STATE: "BITS" }),
    MAKE_DROPPED_ITEMS_GLOW: feature(false),
    ENTITY_OUTLINES: feature(false, { OUTLINE_DUNGEON_TEAMMATES: true, ITEM_GLOW: true }),
    ENABLE_FEATURE_SNAPPING: feature(true),
    SHOW_COLOR_ICONS: feature(true),
    FULL_AUTO_UPDATE: feature(true),
    LOCK_SLOTS: feature(true),
    TEXT_STYLE: feature("STYLE_ONE"),
  });
  assert.deepEqual(result.unmapped.map((u) => u.path).sort(), ["COMPACT_TAB_LIST", "DISCORD_RPC", "FANCY_WARP_MENU", "FANCY_WARP_MENU.DOUBLE_WARP"]);
  assert.deepEqual(result.config, { slot_lock: { enabled: true } });
});

test("sba middle anchors keep their centre based offset", () => {
  assert.deepEqual(
    hudOf({ FIRE_FREEZE_TIMER: placed(true, "TOP_MIDDLE", [30, 120], { guiScale: 2 }) }, "professor_helper", "fire_freeze_hud"),
    { x: 30, y: 104, scale: 2, anchor: "TOP_CENTER" },
  );
  assert.deepEqual(
    hudOf({ SKILL_DISPLAY: placed(true, "BOTTOM_MIDDLE", [10, -100]) }, "skill_progress", "hud"),
    { x: 10, y: -92, anchor: "BOTTOM_CENTER" },
  );
  assert.deepEqual(
    hudOf({ SHOW_DUNGEON_MILESTONE: placed(true, "TOP_MIDDLE", [0, 80]) }, "run_timer", "hud"),
    { y: 71.5, anchor: "TOP_CENTER" },
  );
});

test("sba side anchors move from the element centre to its edge", () => {
  assert.deepEqual(
    hudOf({ DARK_AUCTION_TIMER: placed(true, "TOP_RIGHT", [-100, 60]) }, "skyblock_events", "events_hud"),
    { x: -78, y: 52, anchor: "TOP_RIGHT" },
  );
  assert.deepEqual(
    hudOf({ DARK_AUCTION_TIMER: placed(true, "TOP_RIGHT", [-100, 60], { guiScale: 1.5 }) }, "skyblock_events", "events_hud"),
    { x: -67, y: 48, scale: 1.5, anchor: "TOP_RIGHT" },
  );
  assert.deepEqual(
    hudOf({ DUNGEON_DEATH_COUNTER: placed(true, "TOP_LEFT", [100, 200]) }, "dungeon_teammates", "death_hud"),
    { x: 88, y: 192 },
  );
  assert.deepEqual(
    hudOf({ DUNGEONS_COLLECTED_ESSENCES_DISPLAY: placed(true, "BOTTOM_RIGHT", [-60, -80]) }, "run_timer", "hud"),
    { x: -25.5, y: -35, anchor: "BOTTOM_RIGHT" },
  );
  assert.deepEqual(
    hudOf({ DUNGEONS_SECRETS_DISPLAY: placed(true, "BOTTOM_LEFT", [129, -50]) }, "room_info", "room_info_hud"),
    { x: 100, y: -40.5, anchor: "BOTTOM_LEFT" },
  );
});

test("sba left aligned texts start at the stored x", () => {
  const leftAligned = { settings: { X_ALLIGNMENT: true } };
  assert.deepEqual(
    hudOf({ DUNGEON_DEATH_COUNTER: placed(true, "TOP_LEFT", [100, 200], leftAligned) }, "dungeon_teammates", "death_hud"),
    { x: 100, y: 192 },
  );
  assert.deepEqual(
    hudOf({ DARK_AUCTION_TIMER: placed(true, "TOP_RIGHT", [-100, 60], leftAligned) }, "skyblock_events", "events_hud"),
    { x: -56, y: 52, anchor: "TOP_RIGHT" },
  );
  assert.deepEqual(
    hudOf({ FIRE_FREEZE_TIMER: placed(true, "TOP_MIDDLE", [30, 120], { guiScale: 2, ...leftAligned }) }, "professor_helper", "fire_freeze_hud"),
    { x: 144, y: 104, scale: 2, anchor: "TOP_CENTER" },
  );
  assert.deepEqual(
    hudOf({ MANA_BAR: placed(true, "BOTTOM_MIDDLE", [60, -50], leftAligned) }, "status_bars", "mana"),
    { x: 60, y: -47.5, scale: 0.8, anchor: "BOTTOM_CENTER" },
  );
});

test("sba positions near the top left corner stay on screen", () => {
  assert.deepEqual(hudOf({ DUNGEON_DEATH_COUNTER: placed(true, "TOP_LEFT", [5, 3]) }, "dungeon_teammates", "death_hud"), {});
});

test("sba elements of unknown width keep their anchor and offset", () => {
  assert.deepEqual(
    hudOf({ SKILL_DISPLAY: placed(true, "BOTTOM_LEFT", [200, -100]) }, "skill_progress", "hud"),
    { x: 200, y: -92, anchor: "BOTTOM_LEFT" },
  );
  assert.deepEqual(
    hudOf({ BAIT_LIST: placed(true, "BOTTOM_LEFT", [40, -120]) }, "fishing_bait", "bait_hud"),
    { x: 40, y: -120, anchor: "BOTTOM_LEFT" },
  );
});

test("sba bars keep their on screen width", () => {
  assert.deepEqual(
    hudOf({ MANA_BAR: placed(true, "BOTTOM_MIDDLE", [60, -50]) }, "status_bars", "mana"),
    { x: 60, y: -47.5, scale: 0.8, anchor: "BOTTOM_CENTER" },
  );
  assert.deepEqual(
    hudOf({ HEALTH_BAR: placed(false, "BOTTOM_MIDDLE", [-100, -40], { guiScale: 2, barSizes: [0.5, 1] }) }, "status_bars", "health"),
    { x: -100, y: -35, scale: 0.8, anchor: "BOTTOM_CENTER" },
  );
  assert.deepEqual(
    hudOf({ HEALTH_BAR: placed(true, "BOTTOM_MIDDLE", [-91, -60], { guiScale: 4.5, barSizes: [0.5, 5] }) }, "status_bars", "health"),
    { x: -91, y: -48.75, scale: 1.79, anchor: "BOTTOM_CENTER" },
  );
  assert.deepEqual(
    hudOf({ DRILL_FUEL_BAR: placed(true, "TOP_LEFT", [100, 50], { guiScale: 2, barSizes: [0.5, 0.1] }) }, "pickaxe_ability", "drill_fuel"),
    { x: 64.5, y: 48.75, scale: 2 },
  );
});

test("sba dungeon map keeps its on screen size", () => {
  assert.deepEqual(
    hudOf({ DUNGEONS_MAP_DISPLAY: placed(true, "TOP_LEFT", [100, 100], { guiScale: 1.7 }) }, "dungeon_map", "map_hud"),
    { x: 45.6, y: 45.6, scale: 0.8 },
  );
  assert.deepEqual(
    hudOf({ DUNGEONS_MAP_DISPLAY: placed(true, "TOP_LEFT", [50, 50]) }, "dungeon_map", "map_hud"),
    { x: 18, y: 18, scale: 0.5 },
  );
});

test("sba element height follows the settings that change it", () => {
  const log = (showItems: boolean) => hudOf(
    { ITEM_PICKUP_LOG: placed(true, "TOP_LEFT", [200, 100], { settings: { RENDER_ITEM_ON_LOG: showItems } }) }, "item_pickup_log", "hud");
  assert.deepEqual(log(true), { x: 110.5, y: 77.5 });
  assert.deepEqual(log(false), { x: 119.5, y: 85 });

  const tracker = (textMode: boolean) => hudOf({
    REVENANT_SLAYER_TRACKER: placed(true, "TOP_RIGHT", [-150, 100], { settings: { REVENANT_TRACKER_TEXT_MODE: textMode } }),
  }, "slayer_profit", "profit");
  assert.deepEqual(tracker(false), { x: -150, y: 72, anchor: "TOP_RIGHT" });
  assert.deepEqual(tracker(true), { x: -150, y: 100, anchor: "TOP_RIGHT" });

  const dragons = (textMode: boolean) => hudOf({
    DRAGON_STATS_TRACKER: placed(true, "TOP_LEFT", [200, 150], { settings: { DRAGON_TRACKER_TEXT_MODE: textMode } }),
  }, "dragon_fight", "dragon_hud");
  assert.deepEqual(dragons(false), { x: 150, y: 100 });
  assert.deepEqual(dragons(true), { x: 200, y: 150 });

  const pet = (style: string) => hudOf(
    { PET_DISPLAY: placed(true, "BOTTOM_RIGHT", [-50, -60], { settings: { PET_ITEM_STYLE: style } }) }, "pet_hud", "hud");
  assert.deepEqual(pet("NONE"), { x: -50, y: -52, anchor: "BOTTOM_RIGHT" });
  assert.deepEqual(pet("SHOW_ITEM"), { x: -50, y: -44, anchor: "BOTTOM_RIGHT" });

  const deployable = (style: string) => hudOf({
    DEPLOYABLE_STATUS_DISPLAY: placed(true, "TOP_LEFT", [20, 100], { settings: { DEPLOYABLE_DISPLAY_STYLE: style } }),
  }, "deployables", "hud");
  assert.deepEqual(deployable("COMPACT"), { x: 20, y: 86.5 });
  assert.deepEqual(deployable("DETAILED"), { x: 20, y: 82 });
});

test("sba positions still at a default of any version are skipped", () => {
  const { config, problems } = convertSba({
    HEALTH_BAR: placed(true, "BOTTOM_MIDDLE", [-48, -44]),
    MANA_BAR: placed(true, "BOTTOM_MIDDLE", [49, -43]),
    SPEED_PERCENTAGE: placed(true, "BOTTOM_MIDDLE", [-110, -11]),
    DARK_AUCTION_TIMER: placed(true, "TOP_RIGHT", [-41, 29]),
    FARM_EVENT_TIMER: placed(true, "TOP_RIGHT", [-41, 47.5]),
    DUNGEONS_MAP_DISPLAY: placed(true, "TOP_LEFT", [41.430992, 70.666664], { guiScale: 1.14 }),
    DUNGEONS_COLLECTED_ESSENCES_DISPLAY: placed(true, "BOTTOM_RIGHT", [-93.5, -47.333344]),
    FIRE_FREEZE_TIMER: placed(true, "TOP_MIDDLE", [0, 96], { guiScale: 2 }),
    DRILL_FUEL_TEXT: placed(true, "BOTTOM_MIDDLE", [0, -107.5]),
    PET_DISPLAY: placed(true, "BOTTOM_RIGHT", [-108, -126.25]),
    VOIDGLOOM_SLAYER_TRACKER: placed(true, "TOP_RIGHT", [-216, 87]),
    DRAGON_STATS_TRACKER: placed(true, "TOP_LEFT", [51, 70.76433]),
  });
  assert.equal(config.status_bars.health, undefined);
  assert.equal(config.status_bars.mana, undefined);
  assert.equal(config.status_bars.speed, undefined);
  assert.equal(config.skyblock_events.events_hud, undefined);
  assert.equal(config.dungeon_map.map_hud, undefined);
  assert.deepEqual(config.run_timer, { enabled: true, lines: ["Essence"] });
  assert.equal(config.professor_helper.fire_freeze_hud, undefined);
  assert.equal(config.pickaxe_ability.drill_fuel, undefined);
  assert.equal(config.pet_hud.hud, undefined);
  assert.equal(config.slayer_profit.profit, undefined);
  assert.equal(config.dragon_fight.dragon_hud, undefined);
  assert.deepEqual(problems, []);

  const older = { HEALTH_BAR: placed(true, "BOTTOM_MIDDLE", [-91, -41], { guiScale: 4.5, barSizes: [0.5, 5] }) };
  assert.equal(hudOf(older, "status_bars", "health"), undefined);
  for (const coords of [[49, -36], [0, -115.5], [0, -111.5]] as [number, number][]) {
    assert.equal(hudOf({ DRILL_FUEL_BAR: placed(true, "BOTTOM_MIDDLE", coords) }, "pickaxe_ability", "drill_fuel"), undefined);
  }
});

test("sba default coordinates with another anchor or scale count as moved", () => {
  assert.deepEqual(
    hudOf({ MANA_BAR: placed(true, "BOTTOM_MIDDLE", [49, -43], { guiScale: 1.5 }) }, "status_bars", "mana"),
    { x: 49, y: -39.25, scale: 1.2, anchor: "BOTTOM_CENTER" },
  );
  assert.deepEqual(
    hudOf({ MANA_BAR: placed(true, "BOTTOM_LEFT", [49, -43]) }, "status_bars", "mana"),
    { x: 13.5, y: -40.5, scale: 0.8, anchor: "BOTTOM_LEFT" },
  );
  assert.deepEqual(
    hudOf({ FIRE_FREEZE_TIMER: placed(true, "TOP_MIDDLE", [0, 96]) }, "professor_helper", "fire_freeze_hud"),
    { y: 88, anchor: "TOP_CENTER" },
  );
});

test("sba positions without an anchor use the feature default anchor", () => {
  assert.deepEqual(
    hudOf({ PET_DISPLAY: { value: true, coords: [-50, -60] } }, "pet_hud", "hud"),
    { x: -50, y: -44, anchor: "BOTTOM_RIGHT" },
  );
  assert.equal(hudOf({ PET_DISPLAY: { value: true, coords: [-108, -126.25] } }, "pet_hud", "hud"), undefined);
  assert.equal(hudOf({ PET_DISPLAY: { value: true } }, "pet_hud", "hud"), undefined);
  assert.equal(hudOf({ PET_DISPLAY: { value: true, anchorPoint: "BOTTOM_RIGHT", coords: ["a", 2] } }, "pet_hud", "hud"), undefined);
});

test("sba huds sharing one gsm hud take the position of a display that is on", () => {
  const farm = placed(true, "TOP_RIGHT", [-200, 100]);
  const darkAuction = placed(true, "TOP_RIGHT", [-100, 60]);
  const events = (features: Features) => hudOf(features, "skyblock_events", "events_hud");
  assert.deepEqual(events({ FARM_EVENT_TIMER: farm, DARK_AUCTION_TIMER: darkAuction }), { x: -78, y: 52, anchor: "TOP_RIGHT" });
  assert.deepEqual(events({ FARM_EVENT_TIMER: farm, DARK_AUCTION_TIMER: { ...darkAuction, value: false } }), { x: -178, y: 92, anchor: "TOP_RIGHT" });
  assert.equal(events({ FARM_EVENT_TIMER: { ...farm, value: false }, DARK_AUCTION_TIMER: { ...darkAuction, value: false } }), undefined);

  const end = hudOf({
    ZEALOT_COUNTER: placed(false, "TOP_RIGHT", [-50, 50]),
    ENDSTONE_PROTECTOR_DISPLAY: placed(true, "TOP_RIGHT", [-120, 40]),
  }, "zealots_and_nodes", "end_hud");
  assert.deepEqual(end, { x: -120, y: 32, anchor: "TOP_RIGHT" });

  const fuel = hudOf({
    DRILL_FUEL_BAR: placed(true, "BOTTOM_MIDDLE", [20, -90]),
    DRILL_FUEL_TEXT: placed(true, "BOTTOM_MIDDLE", [20, -100]),
  }, "pickaxe_ability", "drill_fuel");
  assert.deepEqual(fuel, { x: 20, y: -96.5, anchor: "BOTTOM_CENTER" });
});
