import {
  as, CHAT_TOOL_SECTIONS, finite, gsmSetting, hud as hudValue, isObject, pathEndsWith, pick, sectionRules, SKIP, STATUS_BAR_SECTIONS,
  type Convert, type HudAnchor, type Rule, type Source, type SourceValues,
} from "../engine.ts";

type SbaAnchor = "TOP_LEFT" | "TOP_MIDDLE" | "TOP_RIGHT" | "BOTTOM_LEFT" | "BOTTOM_MIDDLE" | "BOTTOM_RIGHT";

const SBA_ANCHORS: readonly string[] = ["TOP_LEFT", "TOP_MIDDLE", "TOP_RIGHT", "BOTTOM_LEFT", "BOTTOM_MIDDLE", "BOTTOM_RIGHT"];
const ANCHOR_WHEN_NONE_STORED: SbaAnchor = "BOTTOM_MIDDLE";

type Placement = {
  anchor: SbaAnchor | undefined;
  x: number;
  y: number;
  scale: number;
  barStretch: { x: number; y: number };
  leftAligned: boolean;
};

type Extent = { width?: number; height?: number };

type Element = {
  extent: Extent | ((source: SourceValues) => Extent);
  leftAlignable?: boolean;
  stretchesWithBarSizes?: boolean;
  gsmWidthAtScaleOne?: number;
};

type DefaultSpot = [anchor: SbaAnchor, x: number, y: number, scale: number];

const DEFAULT_SPOTS: Record<string, DefaultSpot[]> = {
  HEALTH_BAR: [["BOTTOM_MIDDLE", -48, -44, 1], ["BOTTOM_MIDDLE", -91, -41, 4.5]],
  MANA_BAR: [["BOTTOM_MIDDLE", 49, -43, 1]],
  VITALITY_BAR: [["BOTTOM_MIDDLE", 49, -37, 1]],
  EFFECTIVE_HEALTH_TEXT: [["BOTTOM_MIDDLE", 114, -27, 1]],
  SPEED_PERCENTAGE: [["BOTTOM_MIDDLE", -110, -11, 1]],
  DARK_AUCTION_TIMER: [["TOP_RIGHT", -41, 29, 1]],
  FARM_EVENT_TIMER: [["TOP_RIGHT", -41, 47.5, 1]],
  ITEM_PICKUP_LOG: [["TOP_LEFT", 84.5, 17, 1]],
  SKILL_DISPLAY: [["BOTTOM_MIDDLE", 0, -84, 1]],
  DEPLOYABLE_STATUS_DISPLAY: [["TOP_LEFT", 142, 70.479996, 1]],
  ZEALOT_COUNTER: [["TOP_RIGHT", -71, 135, 1]],
  ENDSTONE_PROTECTOR_DISPLAY: [["TOP_RIGHT", -184, 11, 1]],
  BIRCH_PARK_RAINMAKER_TIMER: [["TOP_MIDDLE", 0, 35, 1]],
  DUNGEONS_MAP_DISPLAY: [["TOP_LEFT", 41.430992, 70.666664, 1.14]],
  SHOW_DUNGEON_MILESTONE: [["TOP_MIDDLE", 0, 51.5, 1]],
  DUNGEONS_COLLECTED_ESSENCES_DISPLAY: [["BOTTOM_RIGHT", -93.5, -47.333344, 1]],
  DUNGEON_DEATH_COUNTER: [["TOP_LEFT", 41.5, 143, 1]],
  DUNGEONS_SECRETS_DISPLAY: [["TOP_LEFT", 41.48, 120.96, 1]],
  REVENANT_SLAYER_TRACKER: [["TOP_RIGHT", -189, 31, 1]],
  TARANTULA_SLAYER_TRACKER: [["TOP_RIGHT", -180, 31, 1]],
  SVEN_SLAYER_TRACKER: [["TOP_RIGHT", -172, 31, 1]],
  VOIDGLOOM_SLAYER_TRACKER: [["TOP_RIGHT", -216, 87, 1]],
  INFERNO_SLAYER_TRACKER: [["TOP_RIGHT", -216, 87, 1]],
  RIFTSTALKER_SLAYER_TRACKER: [["TOP_RIGHT", -167, 31, 1]],
  DRAGON_STATS_TRACKER: [["TOP_LEFT", 51, 70.76433, 1]],
  DRILL_FUEL_BAR: [["BOTTOM_MIDDLE", 49, -36, 1], ["BOTTOM_MIDDLE", 0, -115.5, 1], ["BOTTOM_MIDDLE", 0, -111.5, 1]],
  DRILL_FUEL_TEXT: [["BOTTOM_MIDDLE", 49, -33, 1], ["BOTTOM_MIDDLE", 0, -111.5, 1], ["BOTTOM_MIDDLE", 0, -107.5, 1]],
  TREVOR_THE_TRAPPER_FEATURES: [["BOTTOM_MIDDLE", 158, -50, 1]],
  CRIMSON_ARMOR_ABILITY_STACKS: [["BOTTOM_MIDDLE", 0, -98.5, 1]],
  FIRE_FREEZE_TIMER: [["TOP_MIDDLE", 0, 96, 2]],
  PET_DISPLAY: [["BOTTOM_RIGHT", -108, -126.25, 1]],
  REMAINING_BAITS_DISPLAY: [["BOTTOM_LEFT", 15.5, -164, 1]],
  BAIT_LIST: [["BOTTOM_LEFT", 15.5, -164, 1]],
};

const COORDINATE_TOLERANCE = 0.01;
const SCALE_TOLERANCE = 0.001;

function isPlacement(value: unknown): value is Placement {
  return isObject(value) && finite(value.x) && finite(value.y) && finite(value.scale) &&
    isObject(value.barStretch) && typeof value.leftAligned === "boolean";
}

function anchorOf(feature: string, placement: Placement): SbaAnchor {
  return placement.anchor ?? DEFAULT_SPOTS[feature]?.[0]?.[0] ?? ANCHOR_WHEN_NONE_STORED;
}

function neverMoved(feature: string, anchor: SbaAnchor, placement: Placement): boolean {
  return (DEFAULT_SPOTS[feature] ?? []).some(([defaultAnchor, x, y, scale]) =>
    defaultAnchor === anchor && Math.abs(placement.x - x) < COORDINATE_TOLERANCE &&
    Math.abs(placement.y - y) < COORDINATE_TOLERANCE && Math.abs(placement.scale - scale) < SCALE_TOLERANCE);
}

function horizontalOffset(column: "LEFT" | "CENTER" | "RIGHT", x: number, width: number | undefined, leftAligned: boolean): number {
  const half = (width ?? 0) / 2;
  if (column === "LEFT") return Math.max(0, leftAligned ? x : x - half);
  if (column === "RIGHT") return x + (leftAligned ? width ?? 0 : half);
  return x + (leftAligned ? half : 0);
}

function verticalOffset(row: "TOP" | "BOTTOM", y: number, height: number | undefined): number {
  const half = (height ?? 0) / 2;
  return row === "TOP" ? Math.max(0, y - half) : y + half;
}

function position(feature: string, element: Element): Convert {
  return (value, source) => {
    if (!isPlacement(value)) return SKIP;
    const anchor = anchorOf(feature, value);
    if (neverMoved(feature, anchor, value)) return SKIP;
    const extent = typeof element.extent === "function" ? element.extent(source) : element.extent;
    const stretch = element.stretchesWithBarSizes ? value.barStretch : { x: 1, y: 1 };
    const width = extent.width === undefined ? undefined : extent.width * value.scale * stretch.x;
    const height = extent.height === undefined ? undefined : extent.height * value.scale * stretch.y;
    const column = anchor.endsWith("LEFT") ? "LEFT" : anchor.endsWith("RIGHT") ? "RIGHT" : "CENTER";
    const row = anchor.startsWith("TOP") ? "TOP" : "BOTTOM";
    return hudValue.at(
      horizontalOffset(column, value.x, width, element.leftAlignable === true && value.leftAligned),
      verticalOffset(row, value.y, height),
      width !== undefined && element.gsmWidthAtScaleOne ? width / element.gsmWidthAtScaleOne : value.scale,
      `${row}_${column}` as HudAnchor,
    );
  };
}

const TEXT_HEIGHT = 7;
const ICON_ROW_HEIGHT = 16;
const ICON_WIDTH = 18;
const MINUTES_AND_SECONDS_WIDTH = 26;
const SHORT_COUNTDOWN_WIDTH = 20;
const THREE_DIGIT_PERCENT_WIDTH = 24;
const ONE_DIGIT_WIDTH = 6;
const SECRETS_LABEL_WIDTH = 40;
const FIRE_FREEZE_LABEL_WIDTH = 96;
const PICKUP_LOG_LINE_WIDTH = 161;
const PICKUP_LOG_LINES = 3;
const SBA_MAP_SIDE = 64;
const GSM_STATUS_BAR_WIDTH = 89;

const gsmMapSide = gsmSetting("dungeon_map.map_size")?.default;

const text = (extent: Extent | ((source: SourceValues) => Extent)): Element => ({ extent, leftAlignable: true });

const FUEL_BAR: Element = { extent: { width: 71, height: 5 }, stretchesWithBarSizes: true };
const STATUS_BAR: Element = { ...FUEL_BAR, gsmWidthAtScaleOne: GSM_STATUS_BAR_WIDTH };
const ICON_AND_CLOCK = text({ width: ICON_WIDTH + MINUTES_AND_SECONDS_WIDTH, height: ICON_ROW_HEIGHT });
const ICON_AND_TEXT = text({ height: ICON_ROW_HEIGHT });
const SLAYER_TRACKER = (textMode: string) => text((source) => (source.get(textMode) === true ? {} : { height: 56 }));
const DRAGON_TRACKER = text((source) =>
  (source.get("DRAGON_STATS_TRACKER.DRAGON_TRACKER_TEXT_MODE") === true ? {} : { width: 100, height: 100 }));

const PICKUP_LOG: Element = {
  extent: (source) => source.get("ITEM_PICKUP_LOG.RENDER_ITEM_ON_LOG") === false
    ? { width: PICKUP_LOG_LINE_WIDTH, height: 10 * PICKUP_LOG_LINES }
    : { width: PICKUP_LOG_LINE_WIDTH + ICON_WIDTH, height: 15 * PICKUP_LOG_LINES },
};

const DUNGEON_MAP: Element = {
  extent: { width: SBA_MAP_SIDE, height: SBA_MAP_SIDE },
  gsmWidthAtScaleOne: finite(gsmMapSide) && gsmMapSide > 0 ? gsmMapSide : undefined,
};

const DEPLOYABLE = text((source) =>
  ({ height: source.get("DEPLOYABLE_STATUS_DISPLAY.DEPLOYABLE_DISPLAY_STYLE") === "DETAILED" ? 36 : 27 }));

const PET = text((source) => ({ height: source.get("PET_DISPLAY.PET_ITEM_STYLE") === "NONE" ? 16 : 32 }));

const CHROMA_COLOR = -2;
const SLAYER_TRACKER_MODE = "Total";

const sbaColor: Convert = (v) =>
  typeof v === "number" && Number.isInteger(v) && v !== CHROMA_COLOR ? (v | 0xff000000) | 0 : SKIP;

const readEach = (paths: string[], source: SourceValues): boolean[] => paths.map((path) => source.get(path) === true);

const allOn = (paths: string[], source: SourceValues) => !readEach(paths, source).includes(false);
const anyOn = (paths: string[]): Convert => (_, source) => readEach(paths, source).includes(true);

const ACTION_BAR_TEXT = ["bars[Stats Text]", "hide[Action Bar Stats]"];
const HIDDEN_VANILLA_BARS = ["HIDE_FOOD_ARMOR_BAR", "HIDE_HEALTH_BAR"];
const VANILLA_BARS: [bar: string, hiding: string[]][] = [
  ["Hearts", ["HIDE_HEALTH_BAR"]],
  ["Hunger", ["HIDE_FOOD_ARMOR_BAR"]],
  ["Armor", ["HIDE_FOOD_ARMOR_BAR"]],
  ["Air", HIDDEN_VANILLA_BARS],
  ["Experience", HIDDEN_VANILLA_BARS],
];
const overflowManaText: Convert = (v, source) => (source.get("MANA_TEXT") === true && typeof v === "boolean" ? v : SKIP);
const unlessBarsShown = (read: Convert): Convert => (v, source, context) =>
  readEach(["HEALTH_BAR", "MANA_BAR", "VITALITY_BAR"], source).includes(true) ? SKIP : as.whenOn(read, false)(v, source, context);

const EVENT_TIMERS: [path: string, option: string][] = [
  ["DARK_AUCTION_TIMER", "Dark Auction"],
  ["FARM_EVENT_TIMER", "Jacob's Farming Contest"],
];
const RUN_TIMER_LINES: [path: string, line: string][] = [
  ["SHOW_DUNGEON_MILESTONE", "Class Milestone"],
  ["DUNGEONS_COLLECTED_ESSENCES_DISPLAY", "Essence"],
];
const eventsOnHud = pick(EVENT_TIMERS);
const shownEvents: Convert = (value, source, context) => {
  const events = eventsOnHud(value, source, context);
  return Array.isArray(events) && events.length > 0 ? events : SKIP;
};

const r = (from: string, to: string, convert?: Convert, when?: string[]): Rule => ({ from, to, as: convert, when });
const on = (from: string, to: string, when?: string[]): Rule => r(from, to, as.bool, when);
const switches = (from: string, feature: string, setting: string): Rule[] => [on(from, feature), on(from, `${feature}.${setting}`)];
const joined = (rule: Rule): Rule => ({ ...rule, merge: "combine" });
const neverHad = (from: string, feature: string, ...settings: string[]): Rule[] =>
  settings.map((setting) => joined(r(from, `${feature}.${setting}`, as.ifTrue(false))));

type HiddenMessages = { option: string; switch: string; parents: string[] };

const HIDDEN_MESSAGES: HiddenMessages[] = [
  { option: "teleport pads", switch: "DISABLE_TELEPORT_PAD_MESSAGES", parents: [] },
  { option: "ability hit counts", switch: "SPIRIT_SCEPTRE_DISPLAY.DISABLE_SPIRIT_SCEPTRE_MESSAGES", parents: ["SPIRIT_SCEPTRE_DISPLAY"] },
];

const hiddenOptions = (source: SourceValues) =>
  HIDDEN_MESSAGES.filter((hidden) => allOn([...hidden.parents, hidden.switch], source)).map(({ option }) => option);
const hiddenMessages: Convert = (_, source) => {
  const options = hiddenOptions(source);
  return options.length > 0 ? options : SKIP;
};

const anyOf = (paths: string[], to: string): Rule[] => paths.map((from) => r(from, to, anyOn(paths)));
const hud = (feature: string, to: string, element: Element, when?: string[]): Rule =>
  r(`${feature}.hud`, to, position(feature, element), when);
const hudWhileOn = (feature: string, to: string, element: Element): Rule => hud(feature, to, element, [feature]);

const ZEALOT_COUNTERS = ["ZEALOT_COUNTER", "SHOW_TOTAL_ZEALOT_COUNT", "SHOW_AVERAGE_ZEALOTS_PER_EYE"];
const DRILL_FUEL_DISPLAYS = ["DRILL_FUEL_BAR", "DRILL_FUEL_TEXT"];
const BAIT_DISPLAYS = ["BAIT_LIST", "REMAINING_BAITS_DISPLAY"];
const SLAYER_TRACKERS = ["REVENANT", "TARANTULA", "SVEN", "VOIDGLOOM", "INFERNO", "RIFTSTALKER"];
const ENCHANT_TIERS = ["PERFECT", "GREAT", "GOOD", "POOR", "ULTIMATE"];
const DUNGEON_CLASSES = ["HEALER", "MAGE", "BERSERK", "ARCHER", "TANK"];
const ENCHANTS = "ENCHANTMENT_LORE_PARSING";
const TEAMMATE_NAMES = "SHOW_DUNGEON_TEAMMATE_NAME_OVERLAY";
const PRICES = "ITEM_PRICES_IN_TOOLTIP";

const rules: Rule[] = [
  on("HEALTH_BAR", "status_bars"),
  joined(on("HEALTH_BAR", "status_bars.bars[Health]")),
  on("MANA_BAR", "status_bars"),
  joined(on("MANA_BAR", "status_bars.bars[Mana]")),
  on("VITALITY_BAR", "status_bars"),
  joined(on("VITALITY_BAR", "status_bars.bars[Vitality]")),
  joined(on("SPEED_PERCENTAGE", "status_bars.bars[Speed]")),
  ...HIDDEN_VANILLA_BARS.flatMap((path) =>
    VANILLA_BARS.map(([bar, hiding]) => joined(r(path, `status_bars.hide[${bar}]`, anyOn(hiding))))),
  ...["HEALTH_TEXT", "MANA_TEXT", "DEFENCE_TEXT"].flatMap((name) =>
    sectionRules(STATUS_BAR_SECTIONS, name, ACTION_BAR_TEXT, as.bool, unlessBarsShown(as.bool))),
  ...sectionRules(STATUS_BAR_SECTIONS, "OVERFLOW_MANA", ACTION_BAR_TEXT, overflowManaText, unlessBarsShown(overflowManaText)),
  r("VITALITY_BAR.color", "status_bars.vitality_color", sbaColor),
  r("OVERFLOW_MANA.color", "status_bars.overflow_mana_color", sbaColor),

  ...EVENT_TIMERS.flatMap(([timer]) => [on(timer, "skyblock_events"), r(timer, "skyblock_events.hud_events", shownEvents)]),
  r("BIRCH_PARK_RAINMAKER_TIMER", "weather_alert", as.ifTrue(true)),
  joined(r("BIRCH_PARK_RAINMAKER_TIMER", "weather_alert.show_hud", as.ifTrue(true))),
  ...neverHad("BIRCH_PARK_RAINMAKER_TIMER", "weather_alert", "alert_start"),

  on("ITEM_PICKUP_LOG", "item_pickup_log"),
  on("SKILL_DISPLAY", "skill_progress"),
  on("PET_DISPLAY", "pet_hud"),
  on("CRIMSON_ARMOR_ABILITY_STACKS", "crimson_armor_stacks"),
  on("DEPLOYABLE_STATUS_DISPLAY", "deployables"),
  r("DEPLOYABLE_STATUS_DISPLAY.DEPLOYABLE_DISPLAY_STYLE", "deployables.show_buffs", as.map({ DETAILED: true, COMPACT: false })),
  ...DRILL_FUEL_DISPLAYS.map((name) => on(name, "pickaxe_ability")),
  ...anyOf(DRILL_FUEL_DISPLAYS, "pickaxe_ability.fuel_bar"),
  ...anyOf(DRILL_FUEL_DISPLAYS, "pickaxe_ability.drill_fuel_hud"),
  ...DRILL_FUEL_DISPLAYS.flatMap((name) => neverHad(name, "pickaxe_ability", "ready_alert")),
  ...BAIT_DISPLAYS.map((name) => on(name, "fishing_bait")),
  ...anyOf(BAIT_DISPLAYS, "fishing_bait.bait_display"),
  on("TREVOR_THE_TRAPPER_FEATURES", "trapper_helpers"),
  on("ENTITY_OUTLINES.TREVOR_HIGHLIGHT_TRACKED_ENTITY", "trapper_helpers.highlight_animal"),
  on("TREVOR_THE_TRAPPER_FEATURES.TREVOR_HIGHLIGHT_TRACKED_ENTITY", "trapper_helpers.highlight_animal"),
  on("TREVOR_THE_TRAPPER_FEATURES.TREVOR_HIGHLIGHT_TRACKED_ENTITY", "trapper_helpers.rarity_colors"),

  ...[...ZEALOT_COUNTERS, "ENDSTONE_PROTECTOR_DISPLAY"].flatMap((name) => [
    on(name, "zealots_and_nodes"),
    ...neverHad(name, "zealots_and_nodes", "ender_nodes", "special_zealots", "protector_waypoint"),
  ]),
  ...anyOf(ZEALOT_COUNTERS, "zealots_and_nodes.zealot_counter"),
  on("ENDSTONE_PROTECTOR_DISPLAY", "zealots_and_nodes.protector_tracker"),
  ...switches("DRAGON_STATS_TRACKER", "dragon_fight", "dragon_profit"),
  ...SLAYER_TRACKERS.flatMap((boss) => [
    on(`${boss}_SLAYER_TRACKER`, "slayer_profit"),
    r(`${boss}_SLAYER_TRACKER`, "slayer_profit.mode", as.ifTrue(SLAYER_TRACKER_MODE)),
  ]),
  ...switches("HIDE_SVEN_PUP_NAMETAGS", "slayer_cleanup", "hidden[Sven Pup Nametags]"),

  on("DUNGEONS_MAP_DISPLAY", "dungeon_map"),
  on("DUNGEONS_MAP_DISPLAY.SHOW_PLAYER_HEADS_ON_MAP", "dungeon_map.player_heads"),
  ...RUN_TIMER_LINES.flatMap(([display, line]) => [
    r(display, "run_timer", as.ifTrue(true)),
    joined(r(display, "run_timer.lines", as.ifTrue([line]))),
  ]),
  ...switches("DUNGEON_DEATH_COUNTER", "dungeon_teammates", "death_counter"),
  ...switches(TEAMMATE_NAMES, "dungeon_teammates", "class_name_tags"),
  on(TEAMMATE_NAMES, "dungeon_teammates.class_prefix"),
  ...DUNGEON_CLASSES.map((name) =>
    r(`${TEAMMATE_NAMES}.${name}_COLOR`, `dungeon_class_colors.${name.toLowerCase()}_color`, sbaColor, [TEAMMATE_NAMES])),
  ...switches("DUNGEONS_SECRETS_DISPLAY", "room_info", "room_info"),
  on("FIRE_FREEZE_TIMER", "professor_helper"),
  on("FIRE_FREEZE_TIMER.FIRE_FREEZE_SOUND", "professor_helper.fire_freeze_alert"),
  on("SHOW_HEALING_CIRCLE_WALL", "healing_circle"),
  r("SHOW_HEALING_CIRCLE_WALL.color", "healing_circle.circle_color", sbaColor),
  ...anyOf(["SHOW_BASE_STAT_BOOST_PERCENTAGE", "SHOW_ITEM_DUNGEON_FLOOR"], "dungeon_item_helpers.quality_tooltip"),
  ...switches("DUNGEON_PROFIT_OVERLAY", "chest_profit", "reward_chest_profit"),
  on("DUNGEON_PROFIT_OVERLAY", "chest_profit.croesus_profit"),
  ...switches("DUNGEON_PROFIT_OVERLAY", "kuudra_profit", "reward_chest_profit"),

  ...switches("FULL_INVENTORY_WARNING", "inventory_alerts", "full_inventory"),
  on("FULL_INVENTORY_WARNING.REPEATING_FULL_INVENTORY_WARNING", "inventory_alerts.repeat_full"),
  ...switches("MINION_FULL_WARNING", "inventory_alerts", "minion_full"),
  ...switches("MINION_STOP_WARNING", "inventory_alerts", "minion_stopped"),
  ...switches("SHOW_BACKPACK_PREVIEW", "container_preview", "storage_pages"),
  on("SHOW_BACKPACK_PREVIEW.PERSONAL_COMPACTOR_PREVIEW", "container_preview.compactors"),
  ...switches("DONT_RESET_CURSOR_INVENTORY", "input_tweaks", "save_cursor"),
  on("LOCK_SLOTS", "slot_lock"),
  ...switches("SHOW_ITEM_COOLDOWNS", "item_cooldowns", "slot_overlay"),
  ...switches("TICKER_CHARGES_DISPLAY", "item_charge_badges", "tickers"),
  ...switches("SPIRIT_SCEPTRE_DISPLAY", "item_charge_badges", "sceptre_hits"),
  ...switches("SHOW_SWORD_KILLS", "item_charge_badges", "sword_kills"),
  ...switches("THUNDER_BOTTLE_DISPLAY", "fishing_items", "bottle_charge"),
  ...switches("HIDE_EFFECTS_HUD", "no_render", "overlays[Status Effect Icons]"),
  ...switches("DISABLE_EMPTY_GLASS_PANES", "no_render", "menus[Blank Tooltips]"),

  on(`${ENCHANTS}.HIGHLIGHT_ENCHANTMENTS`, "enchant_colors", [ENCHANTS]),
  ...ENCHANT_TIERS.map((tier) => r(`${ENCHANTS}.${tier}_ENCHANT_COLOR`, `enchant_colors.${tier.toLowerCase()}_color`, sbaColor)),
  on(`${ENCHANTS}.PERFECT_ENCHANT_BOLD`, "enchant_colors.bold_perfect"),
  on("REPLACE_ROMAN_NUMERALS_WITH_NUMBERS", "enchant_colors.arabic_levels"),
  on(`${ENCHANTS}.SHOW_MISSING_ENCHANTS`, "tooltip_info", [ENCHANTS]),
  on(`${ENCHANTS}.SHOW_MISSING_ENCHANTS`, "tooltip_info.missing_enchants"),
  ...switches("SHOW_STACKING_ENCHANT_PROGRESS", "tooltip_info", "stacking_enchant_progress"),
  ...switches("SHOW_SKYBLOCK_ITEM_ID", "item_data_copy", "id_in_tooltip"),
  on(PRICES, "item_value_tooltip"),
  on(`${PRICES}.NPC_SELL_PRICES_IN_TOOLTIP`, "item_value_tooltip.npc_sell_price"),
  on(`${PRICES}.LOWEST_BIN_PRICES_IN_TOOLTIP`, "item_value_tooltip.lowest_bin"),
  on(`${PRICES}.BAZAAR_PRICES_IN_TOOLTIP`, "item_value_tooltip.bazaar"),
  on(`${PRICES}.LBIN_AVERAGE_PRICES_IN_TOOLTIP`, "item_value_tooltip.avg_bin"),
  r(`${PRICES}.ALWAYS_SHOW_BULK_PRICE`, "item_value_tooltip.stack_total", as.ifTrue(true)),

  ...sectionRules(CHAT_TOOL_SECTIONS, "CHAT_MESSAGE_COPYING", ["copy_ctrl_click"]),
  ...HIDDEN_MESSAGES.flatMap((hidden) => [
    on(hidden.switch, "chat_filter", hidden.parents),
    r(hidden.switch, "chat_filter.hide", hiddenMessages),
  ]),
  ...switches("LEGENDARY_SEA_CREATURE_WARNING", "sea_creature_alert", "rare"),
  ...neverHad("LEGENDARY_SEA_CREATURE_WARNING", "sea_creature_alert", "double_hook", "highlight_rare", "kill_time", "show_health_hud"),
  on("NO_ARROWS_LEFT_ALERT", "quiver_hud.no_arrows_alert"),
  on("OUTBID_ALERT_SOUND", "auction_helpers.outbid_alert"),
  on("FETCHUR_TODAY", "dwarven_solvers.fetchur_solver"),
  r("WARNING_TIME", "popup_alerts.duration_sec", as.num),

  hud("HEALTH_BAR", "status_bars.health", STATUS_BAR),
  hud("MANA_BAR", "status_bars.mana", STATUS_BAR),
  hud("VITALITY_BAR", "status_bars.vitality", STATUS_BAR),
  hud("SPEED_PERCENTAGE", "status_bars.speed", text({ width: THREE_DIGIT_PERCENT_WIDTH, height: TEXT_HEIGHT })),
  hud("EFFECTIVE_HEALTH_TEXT", "status_bars.effective_health", text({ height: TEXT_HEIGHT })),
  hudWhileOn("FARM_EVENT_TIMER", "skyblock_events.events_hud", ICON_AND_CLOCK),
  hudWhileOn("DARK_AUCTION_TIMER", "skyblock_events.events_hud", ICON_AND_CLOCK),
  hudWhileOn("BIRCH_PARK_RAINMAKER_TIMER", "weather_alert.hud", text({ width: ICON_WIDTH + SHORT_COUNTDOWN_WIDTH, height: ICON_ROW_HEIGHT })),
  hud("ITEM_PICKUP_LOG", "item_pickup_log.hud", PICKUP_LOG),
  hud("SKILL_DISPLAY", "skill_progress.hud", ICON_AND_TEXT),
  hud("PET_DISPLAY", "pet_hud.hud", PET),
  hud("CRIMSON_ARMOR_ABILITY_STACKS", "crimson_armor_stacks.crimson_stacks_hud", text({ height: TEXT_HEIGHT })),
  hud("DEPLOYABLE_STATUS_DISPLAY", "deployables.hud", DEPLOYABLE),
  hudWhileOn("DRILL_FUEL_BAR", "pickaxe_ability.drill_fuel", FUEL_BAR),
  hudWhileOn("DRILL_FUEL_TEXT", "pickaxe_ability.drill_fuel", text({ height: TEXT_HEIGHT })),
  hud("BAIT_LIST", "fishing_bait.bait_hud", text({})),
  hud("REMAINING_BAITS_DISPLAY", "fishing_bait.bait_hud", ICON_AND_TEXT),
  hud("TREVOR_THE_TRAPPER_FEATURES", "trapper_helpers.trapper_hud", { extent: { width: 42, height: 9 } }),
  hudWhileOn("ENDSTONE_PROTECTOR_DISPLAY", "zealots_and_nodes.end_hud", ICON_AND_TEXT),
  hudWhileOn("ZEALOT_COUNTER", "zealots_and_nodes.end_hud", ICON_AND_TEXT),
  ...SLAYER_TRACKERS.map((boss) =>
    hudWhileOn(`${boss}_SLAYER_TRACKER`, "slayer_profit.profit", SLAYER_TRACKER(`${boss}_SLAYER_TRACKER.${boss}_TRACKER_TEXT_MODE`))),
  hud("DRAGON_STATS_TRACKER", "dragon_fight.dragon_hud", DRAGON_TRACKER),
  hud("DUNGEONS_MAP_DISPLAY", "dungeon_map.map_hud", DUNGEON_MAP),
  hudWhileOn("SHOW_DUNGEON_MILESTONE", "run_timer.hud", text({ height: 17 })),
  hudWhileOn("DUNGEONS_COLLECTED_ESSENCES_DISPLAY", "run_timer.hud", text({ width: 69, height: 90 })),
  hud("DUNGEON_DEATH_COUNTER", "dungeon_teammates.death_hud", text({ width: ICON_WIDTH + ONE_DIGIT_WIDTH, height: ICON_ROW_HEIGHT })),
  hud("DUNGEONS_SECRETS_DISPLAY", "room_info.room_info_hud", text({ width: ICON_WIDTH + SECRETS_LABEL_WIDTH, height: 19 })),
  hud("FIRE_FREEZE_TIMER", "professor_helper.fire_freeze_hud", text({ width: ICON_WIDTH + FIRE_FREEZE_LABEL_WIDTH, height: ICON_ROW_HEIGHT })),
];

const LEFT_ALIGN_SETTING = "X_ALLIGNMENT";
const MIN_BAR_STRETCH = 0.25;
const MAX_BAR_STRETCH = 1;

const barStretch = (v: unknown) => (finite(v) ? Math.min(MAX_BAR_STRETCH, Math.max(MIN_BAR_STRETCH, v)) : 1);

function placementOf(data: Record<string, unknown>, settings: Record<string, unknown>): Placement | undefined {
  const coords = data.coords;
  if (!Array.isArray(coords) || !finite(coords[0]) || !finite(coords[1])) return undefined;
  const sizes: unknown[] = Array.isArray(data.barSizes) ? data.barSizes : [];
  return {
    anchor: typeof data.anchorPoint === "string" && SBA_ANCHORS.includes(data.anchorPoint) ? (data.anchorPoint as SbaAnchor) : undefined,
    x: coords[0],
    y: coords[1],
    scale: finite(data.guiScale) && data.guiScale > 0 ? data.guiScale : 1,
    barStretch: { x: barStretch(sizes[0]), y: barStretch(sizes[1]) },
    leftAligned: settings[LEFT_ALIGN_SETTING] === true,
  };
}

function flatten(features: Record<string, Record<string, unknown>>): SourceValues {
  const out: SourceValues = new Map();
  for (const [name, data] of Object.entries(features)) {
    const settings = isObject(data.settings) ? data.settings : {};
    out.set(name, data.value);
    if (typeof data.color === "number") out.set(`${name}.color`, data.color);
    const placement = placementOf(data, settings);
    if (placement) out.set(`${name}.hud`, placement);
    for (const [setting, value] of Object.entries(settings)) {
      if (setting !== LEFT_ALIGN_SETTING) out.set(`${name}.${setting}`, value);
    }
  }
  return out;
}

const FEATURE_NAME = new RegExp("^[A-Z][A-Z0-9_]*$");

function isFeatureMap(features: unknown): features is Record<string, Record<string, unknown>> {
  if (!isObject(features)) return false;
  const entries = Object.entries(features);
  return entries.length > 0 && entries.every(([name, data]) => FEATURE_NAME.test(name) && isObject(data) && "value" in data);
}

const OWN_MENU_SWITCHES = new Set([
  "EDIT_LOCATIONS", "GENERAL_SETTINGS", "RESET_LOCATION", "RESCALE_FEATURES", "ENABLE_FEATURE_SNAPPING", "SHOW_COLOR_ICONS",
  "SBA_BUTTON_IN_PAUSE_MENU", "NUMBER_SEPARATORS", "FULL_AUTO_UPDATE", "DEVELOPER_MODE", "TURN_ALL_FEATURES_CHROMA",
  "TURN_ALL_TEXTS_CHROMA",
]);

const SETTINGS_NOTHING_READS = new Set(["ENTITY_OUTLINES.OUTLINE_DUNGEON_TEAMMATES", "ENTITY_OUTLINES.ITEM_GLOW"]);

type DataFile = { name: string; keys: Record<string, "number" | "object"> };

const DATA_FILES: DataFile[] = [
  { name: "persistentValues.json", keys: { summoningEyeCount: "number", slayerTracker: "object", dragonTracker: "object" } },
  { name: "equipmentCache.json", keys: { equipmentStorage: "object" } },
  { name: "petCache.json", keys: { currentPetIdx: "number", petMap: "object" } },
];

function isDataFile(path: string, json: Record<string, unknown>): boolean {
  return DATA_FILES.some(({ name, keys }) => pathEndsWith(path, name) &&
    Object.entries(keys).every(([key, kind]) => (kind === "object" ? isObject(json[key]) : typeof json[key] === kind)));
}

export const sba: Source = {
  id: "sba",
  label: "SkyblockAddons",
  where: "config/skyblockaddons/configurations.json",
  read({ path, json }) {
    if (!isObject(json)) return undefined;
    if (isDataFile(path, json)) return { values: new Map() };
    if (typeof json.configVersion !== "number" || !isFeatureMap(json.features)) return undefined;
    return { values: flatten(json.features) };
  },
  rules,
  ignoresUnmapped: (path) => OWN_MENU_SWITCHES.has(path.split(".", 1)[0]) || SETTINGS_NOTHING_READS.has(path),
};
