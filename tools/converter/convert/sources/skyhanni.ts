import {
  argb, as, defaultWith, fileName, finite, flattenObject, hud as hudValue, isObject, keyName, mouseName, PEST_SECTIONS, pick,
  FISHING_EXTRA_SECTIONS, FISHING_TRACKER_SECTIONS, PLOT_SECTIONS, Refusal, SACK_SECTIONS, sectionRules, SKIP, SYSTEM_INFO_SECTIONS,
  type Convert, type HudAnchor, type HudValue, type Rule, type Source,
} from "../engine.ts";

const skyhanniColor: Convert = (v) => {
  if (typeof v !== "string") return SKIP;
  const parts = v.split(":").map(Number);
  if (parts.length !== 5 || parts.some((n) => !Number.isFinite(n))) return SKIP;
  const [, a, r, g, b] = parts;
  return argb(a, r, g, b);
};

const skyhanniHud: Convert = (v, src) => {
  if (!isObject(v) || !finite(v.x) || !finite(v.y)) return SKIP;
  const own = finite(v.scale) && v.scale > 0 ? v.scale : 1;
  const global = src.get("gui.globalScale");
  const scale = v.ignoreCustomScale === true ? 1 : Math.min(10, Math.max(0.1, own * (finite(global) ? global : 1)));
  const anchor = `${v.y < 0 ? "BOTTOM" : "TOP"}_${v.x < 0 ? "RIGHT" : "LEFT"}` as HudAnchor;
  return hudValue.at(v.x, v.y, scale, anchor);
};

const color = skyhanniColor;

const UNBOUND_KEY_CODE = -1;
const LAST_MOUSE_BUTTON_CODE = 5;
const UNBOUND_KEY_NAME = "key.keyboard.unknown";
const KEY_CODES = 349;
const MOUSE_BUTTONS = 8;
const UNKNOWN_KEY_CODE = new Refusal("GSM has no name for this key code, bind it again in GSM");
const KEY_NAMES = new Set<unknown>([
  ...Array.from({ length: KEY_CODES }, (_, code) => keyName(code)), ...Array.from({ length: MOUSE_BUTTONS }, (_, button) => mouseName(button)),
  "key.keyboard.keypad.period", "key.keyboard.application",
]);

const skyhanniKey: Convert = (v) => {
  if (v === UNBOUND_KEY_NAME) return "";
  if (typeof v === "string") return KEY_NAMES.has(v) ? v : UNKNOWN_KEY_CODE;
  if (typeof v !== "number" || !Number.isInteger(v)) return SKIP;
  if (v === UNBOUND_KEY_CODE) return "";
  if (v < UNBOUND_KEY_CODE) return UNKNOWN_KEY_CODE;
  return (v <= LAST_MOUSE_BUTTON_CODE ? mouseName(v) : keyName(v)) ?? UNKNOWN_KEY_CODE;
};

const MINECRAFT_COLORS: Record<string, number> = {
  BLACK: 0x000000, DARK_BLUE: 0x0000aa, DARK_GREEN: 0x00aa00, DARK_AQUA: 0x00aaaa, DARK_RED: 0xaa0000,
  DARK_PURPLE: 0xaa00aa, GOLD: 0xffaa00, GRAY: 0xaaaaaa, DARK_GRAY: 0x555555, BLUE: 0x5555ff, GREEN: 0x55ff55,
  AQUA: 0x55ffff, RED: 0xff5555, LIGHT_PURPLE: 0xff55ff, YELLOW: 0xffff55, WHITE: 0xffffff,
};

const namedColor: Convert = (v) => {
  const rgb = typeof v === "string" ? MINECRAFT_COLORS[v] : undefined;
  return rgb === undefined ? SKIP : argb(255, (rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255);
};

const anyOn = (paths: string[]): Convert => (_v, src) => paths.some((path) => src.get(path) === true);
const whileOn = (...switches: string[]): Convert => (v, src) =>
  typeof v === "boolean" ? v && switches.every((path) => src.get(path) === true) : SKIP;
const whileAnyOn = (switches: string[]): Convert => (v, src) =>
  typeof v === "boolean" ? v && switches.some((path) => src.get(path) === true) : SKIP;
const oneOf = (...names: string[]): Convert => (v) => (typeof v === "string" ? names.includes(v) : SKIP);
const noneOf = (...names: string[]): Convert => (v) => (typeof v === "string" ? !names.includes(v) : SKIP);
const listsEntry = (entry: string, ...switches: string[]): Convert => (v, src) =>
  Array.isArray(v) ? v.includes(entry) && switches.every((path) => src.get(path) === true) : SKIP;
const bound: Convert = (v) => {
  if (typeof v === "string") return KEY_NAMES.has(v) ? v !== UNBOUND_KEY_NAME : SKIP;
  return typeof v === "number" ? v !== UNBOUND_KEY_CODE : SKIP;
};
const negative: Convert = (v) => (typeof v === "number" ? -Math.abs(v) : SKIP);
const ampersandColors: Convert = (v) => (typeof v === "string" ? v.replaceAll("&&", "&") : SKIP);
const listsAny = (entries: string[]): Convert => (v) => (Array.isArray(v) ? v.some((entry) => entries.includes(entry)) : SKIP);
const entriesAs = (table: Record<string, string>): Convert => (v) =>
  Array.isArray(v)
    ? [...new Set(v.flatMap((entry) => (typeof entry === "string" && Object.hasOwn(table, entry) ? [table[entry]] : [])))]
    : SKIP;
const percentOfFactor: Convert = (v) => (finite(v) && v > 0 ? 100 / v : SKIP);

const DUNGEON_MESSAGES = "chat.dungeonFilteredMessageTypes";
const DUNGEON_MESSAGE_NAMES: Record<string, string> = {
  PREPARE: "prep and start", START: "prep and start", AMBIENCE: "ambience", PICKUP: "pickups",
  REMINDER: "key reminders", BUFF: "blessings and buffs", NOT_POSSIBLE: "cant do that", DAMAGE: "damage taken",
  ABILITY: "abilities", PUZZLE: "puzzle chatter", END: "essence rewards",
};

const TAB_WIDGETS_ON = "gui.tabWidget.enabled";
const TAB_WIDGETS = "gui.tabWidget.display";
const TAB_WIDGET_NAMES: Record<string, string> = {
  PROFILE: "Profile", PLAYER_LIST: "Players", PET: "Pet", STATS: "Stats", COLLECTION: "Collection",
};
const showsOnlyPortedTabWidgets: Convert = (v, src) => {
  if (typeof v !== "boolean") return SKIP;
  const shown = src.get(TAB_WIDGETS);
  return v && Array.isArray(shown) && shown.length > 0
    && shown.every((entry) => typeof entry === "string" && Object.hasOwn(TAB_WIDGET_NAMES, entry));
};

const DIANA_WARPS = ["hub", "castle", "wizard", "crypt", "stonks", "da", "taylor", "museum"];
const warpsNotIgnored: Convert = (v) =>
  (Array.isArray(v) ? DIANA_WARPS.filter((warp) => !v.includes(warp.toUpperCase())) : SKIP);

const LEAP_OVERLAY = "dungeon.spiritLeapOverlay.enabled";
const LEAP_KEYS = "dungeon.spiritLeapOverlay.spiritLeapKeybindConfig";
const leapKey: Convert = (v, src, context) => {
  if (src.get(LEAP_OVERLAY) !== true) return SKIP;
  return src.get(`${LEAP_KEYS}.enableKeybind`) === true ? skyhanniKey(v, src, context) : "";
};

const WARDROBE_KEYS = "inventory.customWardrobe.keybinds";
const LOADOUT_KEYS = "inventory.customLoadout.keybinds";
const WARDROBE_KEYS_ON = ["inventory.customWardrobe.enabled", `${WARDROBE_KEYS}.slotKeybindsToggle`];
const LOADOUT_KEYS_ON = [`${LOADOUT_KEYS}.slotKeybindsToggle`];
const WARDROBE_SLOTS = [1, 2, 3, 4, 5, 6, 7, 8, 9];
const LOADOUT_ONLY_SLOTS = [10, 11, 12];
const loadoutKeyUnlessWardrobe: Convert = (v, src, context) =>
  WARDROBE_KEYS_ON.every((path) => src.get(path) === true) ? SKIP : skyhanniKey(v, src, context);

const MOUSE_REDUCER_PATHS = ["garden.mouseSensitivityReducer", "garden.sensitivityReducer"];
const mouseKey = (locks: boolean): Convert => (v, src, context) => {
  const lockMouse = MOUSE_REDUCER_PATHS.some((path) => src.get(`${path}.lockMouse`) === true);
  return lockMouse === locks ? skyhanniKey(v, src, context) : SKIP;
};

const VOIDGLOOM_HELPERS = [
  "slayer.endermen.beacon.highlightBeacon", "slayer.endermen.beacon.showWarning", "slayer.endermen.highlightNukekebi",
];
const CORPSE_WAYPOINTS = [
  "mining.glaciteMineshaft.corpseLocator.enabled", "mining.glaciteMineshaft.waypointsConfig.types.foundCorpse",
];
const CORPSE_SHARING = [
  "mining.glaciteMineshaft.corpseLocator.autoSendLocation", "mining.glaciteMineshaft.waypointsConfig.autoShareCorpses",
];
const WYLD_WOODS = [
  "rift.area.wyldWoods.shyWarning", "rift.area.wyldWoods.larvas.highlight", "rift.area.wyldWoods.odonata.highlight",
];
const COLOSSEUM = [
  "rift.area.colosseum.highlightBlobbercysts", "rift.area.colosseum.killZoneWarning", "rift.area.colosseum.tentacleWaypoints",
];
const GARDEN_MENUS = [
  "garden.skyMart.copperPrice", "garden.skyMart.brassPrice", "garden.anitaShop.medalProfitEnabled",
  "garden.jacobContest.ffForContest", "garden.jacobContest.timesNeeded.enabled", "garden.jacobContest.zorroCapeProtection",
];
const SKYMART_PRICES = ["garden.skyMart.copperPrice", "garden.skyMart.brassPrice"];
const CONTEST_TARGETS = ["garden.jacobContest.ffForContest", "garden.jacobContest.timesNeeded.enabled"];
const MIRRORVERSE_PARKOUR = [
  "rift.area.mirrorverse.lavaMazeConfig.enabled", "rift.area.mirrorverse.tubulatorConfig.enabled",
  "rift.area.mirrorverse.upsideDownParkour.enabled",
];
const EXPERIMENT_ADDONS = "inventory.experimentationTable.addons.enabled";
const GREENHOUSE = ["garden.greenhouse.showDisplay", "garden.greenhouse.phantomleafSolver", "garden.dnaAnalyzerSolver.enabled"];
const PEST_TRACKER = ["garden.pests.pestFinder.showDisplay", "garden.pests.spray.displayEnabled"];
const PEST_TRACKER_SECTIONS = ["show[Pests HUD]", "alerts[High Pest Count]", "alerts[Crop Fever]", "alerts[Coin Rain Overlay]"];
const PEST_PLOT_BORDERS = "garden.pests.pestFinder.showPlotInWorld";
const PEST_VACUUM_GUESS = "garden.pests.pestWaypoint.enabled";
const VISITOR_STATS = "garden.visitors.dropsStatistics.enabled";
const COMPOSTER_SWITCHES = ["garden.composters.displayEnabled", "garden.composters.overlay"];
const PEST_TRAP_WARNINGS = "garden.pests.pestTrap.warningConfig.enabledWarnings";
const VISITOR_HIGHLIGHT = "garden.visitors.highlightStatus";
const visitorColors = oneOf("COLOR", "BOTH");
const MILESTONE_TEXT = "garden.cropMilestones.text";
const BPS_TRACKER_TEXT = "garden.gardenBpsTracker.uptimeDisplayText";
const listHas = (list: unknown, entry: string) => Array.isArray(list) && list.includes(entry);
const blocksPerSecondShown: Convert = (_v, src) =>
  (src.get("garden.cropMilestones.progress") === true && listHas(src.get(MILESTONE_TEXT), "BLOCKS_PER_SECOND"))
  || (src.get("garden.gardenBpsTracker.showDisplay") === true && listHas(src.get(BPS_TRACKER_TEXT), "BPS"));
const SPEED_LINE = ["garden.optimalSpeeds.showOnHUD", "garden.optimalSpeeds.warning"];
const CUSTOM_SPEED = "garden.optimalSpeeds.customSpeed";
const MAX_FARMING_SPEED = 500;
const CROP_SPEEDS: [string, number, string[]][] = [
  ["wheat", 93, ["wheat"]], ["carrot", 93, ["carrot"]], ["potato", 93, ["potato"]],
  ["netherWart", 93, ["nether wart"]], ["pumpkin", 155, ["pumpkin"]], ["melon", 155, ["melon"]],
  ["cocoaBeans", 155, ["cocoa beans"]], ["sugarCane", 328, ["sugar cane"]],
  ["sunMoonFlower", 328, ["sunflower", "moonflower"]], ["wildRose", 328, ["wild rose"]],
  ["cactus", 464, ["cactus"]], ["mushroom", 233, ["mushroom"]],
];
const customSpeeds: Convert = (_v, src) => {
  const changed = CROP_SPEEDS.flatMap(([field, fallback, names]) => {
    const raw = src.get(`${CUSTOM_SPEED}.${field}`);
    const speed = finite(raw) ? Math.trunc(raw) : undefined;
    return speed === undefined || speed < 1 || speed > MAX_FARMING_SPEED || speed === fallback ? [] : names.map((name) => `${name} ${speed}`);
  });
  return changed.length === 0 ? SKIP : changed.join(", ");
};
const DIANA_MOBS: [string, string][] = [
  ["minosInquisitor", "Minos Inquisitor"], ["sphinx", "Sphinx"], ["kingMinos", "King Minos"], ["manticore", "Manticore"],
];
const dianaMobs = (toggles: string): [string, string][] =>
  DIANA_MOBS.map(([mob, name]) => [`event.diana.rareMobsSharing.${toggles}.${mob}`, name]);
const AUCTION_HELPERS = ["inventory.auctions.auctionOutbid", "inventory.auctions.autoCopyUnderbidPrice"];
const ENCHANT_TIERS: [string, string][] = [
  ["perfect", "perfect_color"], ["great", "great_color"], ["good", "good_color"], ["poor", "poor_color"],
  ["ultimate", "ultimate_color"],
];
const SCOREBOARD = "gui.customScoreboard";
const LEGACY_SCOREBOARD_FILE = "legacy-custom-scoreboard.json";
const NUMBER_STYLES = {
  TEXT_COLOR_NUMBER: "label first", COLOR_TEXT_NUMBER: "colored label", COLOR_NUMBER_TEXT: "number first",
  COLOR_NUMBER_RESET_TEXT: "number first, white label",
};
const ALIGNMENTS = { LEFT: "left", CENTER: "center", RIGHT: "right" };
const scoreboardLines = entriesAs({
  TITLE: "Title", LOBBY_CODE: "Lobby", DATE: "Date", TIME: "Time", ISLAND: "Island", LOCATION: "Location", PROFILE: "Profile",
  PURSE: "Purse", BANK: "Bank", BITS: "Bits", GEMS: "Gems", COPPER: "Copper", MOTES: "Motes", NORTH_STARS: "North stars",
  SOWDUST: "Sowdust", SOULFLOW: "Soulflow", SKYBLOCK_XP: "Skyblock level", POWER: "Maxwell power", TUNING: "Maxwell tunings",
  QUIVER: "Quiver", HEAT: "Heat", COLD: "Cold", POWDER: "Powder", OBJECTIVE: "Objective", SLAYER: "Slayer quest", MAYOR: "Mayor",
  PARTY: "Party", EVENTS: "Events", FOOTER: "Footer",
});
const scoreboardOrder: Convert = (v, src, context) => {
  const lines = scoreboardLines(v, src, context);
  return Array.isArray(lines) ? lines.join(", ") : SKIP;
};
const partyLinesWithYou: Convert = (v) => (finite(v) ? v + 1 : SKIP);
const SCOREBOARD_ALIGNMENT = `${SCOREBOARD}.display.alignment`;
const aligned = (alignment: unknown, margin: number, near: string, far: string, saved: number): [number, string] => {
  if (alignment === near) return [margin, near];
  if (alignment === "CENTER") return [0, "CENTER"];
  if (alignment === far) return [-margin, far];
  return [saved, saved < 0 ? far : near];
};
const scoreboardHud: Convert = (v, src, context) => {
  const saved = skyhanniHud(v, src, context);
  if (saved === SKIP) return SKIP;
  const { x: savedX, y: savedY, scale } = saved as HudValue;
  const savedMargin = src.get(`${SCOREBOARD_ALIGNMENT}.margin`);
  const margin = finite(savedMargin) ? savedMargin : 0;
  const [x, column] = aligned(src.get(`${SCOREBOARD_ALIGNMENT}.horizontalAlignment`), margin, "LEFT", "RIGHT", savedX);
  const [y, row] = aligned(src.get(`${SCOREBOARD_ALIGNMENT}.verticalAlignment`), margin, "TOP", "BOTTOM", savedY);
  return hudValue.at(x, y, scale, (row === column ? "CENTER" : `${row}_${column}`) as HudAnchor);
};
const HUNTING_MOBS = ["birries", "hideonleaf", "hideonsun", "invisibug"];
const SLAYER_TRACKER = [
  "slayer.slayerBossWarning.enabled", "slayer.timeToKillMessage", "slayer.slayerTimeMessages.timeToKill",
  "slayer.questWarningTitle", "slayer.questWarning", "slayer.cocoonTitle", "slayer.remainingKills", "slayer.slayerRemainingKills.display",
];
const EVOLVING_ITEM_TIMES = ["inventory.evolvingItems.timeHeldInLore", "inventory.evolvingItems.timeLeftInLore"];
const STACKING_ENCHANT_PROGRESS = "inventory.enchantParsing.stackingEnchantProgress";
const LEVELED_MENU_ITEMS = ["SKILL_LEVEL", "COLLECTION_LEVEL"];
const CHAT_WAYPOINTS = "misc.patcherCoordsWaypoint";
const OWN_VAMPIRE_BOSS = ["slayer.vampire.ownBoss", "slayer.vampire.boss"];

const r = (from: string, to: string, convert?: Convert, when?: string[]): Rule => ({ from, to, as: convert, when });
const either = (froms: string[], to: string, convert?: Convert, when?: string[]): Rule[] =>
  froms.map((from) => r(from, to, convert, when));
const any = (froms: string[], to: string): Rule[] => either(froms, to, anyOn(froms));
/** the same source switch turns on the gsm feature and one of its settings */
const both = (from: string, feature: string, setting: string): Rule[] => [r(from, feature), r(from, `${feature}.${setting}`)];
const joined = (from: string, to: string, convert?: Convert): Rule => ({ from, to, as: convert, merge: "combine" });
const section = (from: string, feature: string, toggle: string): Rule[] =>
  [r(from, feature, as.ifTrue(true)), joined(from, `${feature}.${toggle}`)];
const gardenLines = (from: string, lines: string[], read: Convert = as.bool): Rule[] => [
  r(from, "garden_info_hud", as.whenOn(read, true)),
  joined(from, "garden_info_hud.lines", defaultWith("garden_info_hud.lines", lines, read)),
];
const gardenLine = (froms: string[], line: string, shown: Convert = anyOn(froms)): Rule[] =>
  froms.flatMap((from) => [r(from, "garden_info_hud", as.whenOn(shown, true)), r(from, `garden_info_hud.lines[${line}]`, shown)]);

const rules: Rule[] = [
  // ---- dungeons ----
  r("dungeon.cleanEnd.enabled", "dungeon_cleanup"),
  r("dungeon.cleanEnd.enabled", "dungeon_cleanup.clean_end"),
  ...["hideSuperboomTNT", "hideBlessing", "hideReviveStone", "hidePremiumFlesh", "hideJournalEntry", "hideHealerOrbs"]
    .map((k) => r(`dungeon.objectHider.${k}`, "dungeon_cleanup")),
  r("dungeon.objectHider.hideSuperboomTNT", "dungeon_cleanup.hidden_clutter", pick([
    ["dungeon.objectHider.hideReviveStone", "revive stones"],
    ["dungeon.objectHider.hideBlessing", "blessings"],
    ["dungeon.objectHider.hideHealerOrbs", "healer orbs"],
    ["dungeon.objectHider.hideSuperboomTNT", "superboom tnt"],
    ["dungeon.objectHider.hidePremiumFlesh", "premium flesh"],
    ["dungeon.objectHider.hideJournalEntry", "journal entries"],
  ])),
  r(DUNGEON_MESSAGES, "dungeon_cleanup", listsAny(Object.keys(DUNGEON_MESSAGE_NAMES))),
  r(DUNGEON_MESSAGES, "dungeon_cleanup.hidden_messages", entriesAs(DUNGEON_MESSAGE_NAMES)),
  r("dungeon.secretChime.enabled", "secret_clicks.secret_chime"),
  r("dungeon.clickedBlocks.enabled", "secret_clicks.secret_boxes"),
  r("dungeon.clickedBlocks.chestColor", "secret_clicks.secret_box_color", color),
  r("dungeon.clickedBlocks.lockedChestColor", "secret_clicks.locked_box_color", color),
  r("dungeon.secretChime.soundPitch", "secret_clicks.secret_pitch", as.num),
  r("dungeon.showMilestonesDisplay", "run_timer", as.ifTrue(true)),
  joined("dungeon.showMilestonesDisplay", "run_timer.lines", as.ifTrue(["Class Milestone"])),
  r("dungeon.deathCounterDisplay", "dungeon_teammates.death_counter"),
  r("dungeon.deathCounterDisplay", "dungeon_teammates"),
  r("dungeon.architectNotifier", "puzzle_timers.draft_prompt"),
  r("dungeon.architectNotifier", "puzzle_timers"),
  r("dungeon.objectHighlighter.starred.highlight", "dungeon_highlights.highlights[Starred Mobs and Fels]"),
  r("dungeon.objectHighlighter.starred.color", "dungeon_highlights.starred_color", color),
  r("dungeon.partyFinder.markIneligibleGroups", "party_finder.highlight_joinable"),
  r("dungeon.partyFinder.markMissingClass", "party_finder.highlight_missing_classes"),
  r("dungeon.partyFinder.floorAsStackSize", "party_finder.show_slot_badges"),
  r("dungeon.lividFinder.enabled", "floor_boss_solvers.livid_highlight"),
  r("dungeon.lividFinder.hideWrong", "floor_boss_solvers.hide_wrong_livids"),
  r("dungeon.chest.croesusOverlay", "chest_profit.croesus_summary"),
  r("dungeon.croesusUnopenedChestTracker", "chest_profit.croesus_run_states"),
  r("dungeon.terminalWaypoints", "terminal_progress.inactive_waypoints"),
  r("dungeon.creationCooldown.enabled", "dungeon_timer_huds.requeue_cooldown"),
  r("dungeon.creationCooldown.enabled", "dungeon_timer_huds"),
  r("dungeon.lowHealthAlert.enabled", "dungeon_teammates.low_health_alert"),
  r("dungeon.lowHealthAlert.enabled", "dungeon_teammates"),
  r(LEAP_OVERLAY, "spirit_leap"),
  ...[1, 2, 3, 4].map((slot) => r(`${LEAP_KEYS}.keybindOption${slot}`, `spirit_leap.slot_${slot}`, leapKey)),
  r("dungeon.springBootsNotification", "dungeon_timer_huds.spring_boots"),
  r("dungeon.springBootsNotification", "dungeon_timer_huds"),
  r("dungeon.bloodCampTimer", "blood_camp"),
  r("dungeon.bloodCampTimer", "blood_camp.watcher_timer"),
  r("combat.instanceChestProfit.enabled", "chest_profit"),
  r("combat.instanceChestProfit.enabled", "chest_profit.reward_chest_profit"),
  r("combat.instanceChestProfit.croesusAllChestsOverlay", "chest_profit.croesus_profit"),

  // ---- chat ----
  r("chat.filterType.empty", "chat_filter"),
  r("chat.filterType.empty", "chat_filter.hide", pick([
    ["chat.filterType.empty", "Empty lines"],
    ["chat.filterType.killCombo", "Kill combos"],
    ["chat.filterType.watchDog", "Watchdog"],
    ["chat.filterType.teleportPads", "teleport pads"],
    ["chat.filterType.warping", "warping"],
    ["chat.filterType.welcome", "profile and welcome"],
    ["chat.filterType.profileJoin", "profile and welcome"],
    ["chat.filterType.guildEventExp", "guild exp"],
    ["chat.filterType.stashMessages.hideAddedMessages", "stash"],
    ["chat.hideSkyMall", "sky mall, lottery and beekeeper"],
    ["chat.hideLottery", "sky mall, lottery and beekeeper"],
    ["chat.hideSacksChange", "sack changes"],
    ["misc.pets.hideAutopet", "Autopet"],
  ])),
  ...["killCombo", "teleportPads", "warping", "welcome", "profileJoin", "guildEventExp"]
    .map((k) => r(`chat.filterType.${k}`, "chat_filter")),
  r("chat.filterType.friendJoinLeft", "chat_filter.hide_join_leave_spam"),
  r("chat.filterType.friendJoinLeft", "chat_filter"),
  r("chat.filterType.watchDog", "chat_filter"),
  r("chat.hideSacksChange", "chat_filter"),
  r("misc.pets.hideAutopet", "chat_filter"),
  r("chat.playerMessage.enable", "player_chat_format"),
  r("chat.playerMessage.useLevelColorForName", "player_chat_format.level_color_name"),
  r("chat.playerMessage.playerRankHider", "player_chat_format.ranks", as.ifTrue("hide")),
  r("chat.copyChat", "chat_tools"),
  r("chat.peekChat", "chat_tools", bound),
  joined("chat.copyChat", "chat_tools.copy_right_click"),
  r("chat.peekChat", "chat_tools.peek_key", skyhanniKey),
  r("chat.skyBlockXPInChat", "skill_progress.skyblock_xp_chat"),

  // ---- combat and slayers ----
  r("combat.quiverConfig.quiverDisplay.enabled", "quiver_hud"),
  r("combat.quiverConfig.lowQuiverNotification", "quiver_hud.low_arrows_alert"),
  r("combat.quiverConfig.quiverDisplay.whenToShow", "quiver_hud.only_with_bow", oneOf("ONLY_BOW_HAND")),
  r("combat.stackDisplayConfig.enabled", "crimson_armor_stacks"),
  r("combat.bestiary.enabled", "bestiary_tracker"),
  r("combat.deployable.enabled", "deployables"),
  r("combat.flare.enabled", "deployables"),
  r("combat.flare.expireSound", "deployables.expiry_alert"),
  r("combat.endIsland.dragon.display", "dragon_fight"),
  r("combat.endIsland.dragon.display", "dragon_fight.dragon_info"),
  r("combat.endIsland.dragon.chat", "dragon_fight.dragon_weight_chat"),
  r("combat.endIsland.dragon.superiorNotify", "dragon_fight.superior_alert"),
  r("combat.endIsland.dragon.dragonProfitTracker.enabled", "dragon_fight"),
  r("combat.endIsland.dragon.dragonProfitTracker.enabled", "dragon_fight.dragon_profit"),
  r("combat.mobs.specialZealotHighlighter", "zealots_and_nodes"),
  r("combat.mobs.specialZealotHighlighter", "zealots_and_nodes.special_zealots"),
  r("slayer.slayerBossWarning.enabled", "slayer.quest_alerts[Boss Soon]"),
  r("slayer.slayerBossWarning.percent", "slayer.boss_soon_percent", as.num),
  ...either(["slayer.timeToKillMessage", "slayer.slayerTimeMessages.timeToKill"], "slayer.chat_messages[Kill Time]"),
  r("slayer.questWarningTitle", "slayer.quest_alerts[Quest Warning]"),
  r("slayer.questWarning", "slayer.quest_alerts[Quest Warning]"),
  r("slayer.cocoonTitle", "slayer.quest_alerts[Cocoon]"),
  ...SLAYER_TRACKER.flatMap((from) => section(from, "slayer", "quest_tracker")),
  r("slayer.blazes.hellion.hideDaggerWarning", "slayer_cleanup.hidden[Attunement and Hellion Chat]"),
  r("slayer.endermen.hideParticles", "slayer_cleanup.hidden[Particles During Your Boss]"),
  r("slayer.blazes.hellion.hideDaggerWarning", "slayer_cleanup"),
  r("slayer.endermen.hideParticles", "slayer_cleanup"),
  r("slayer.slayerMinibossHighlight", "slayer.highlights[Minibosses]"),
  r("slayer.itemProfitTracker.enabled", "slayer_profit"),
  r("slayer.itemsOnGround.enabled", "slayer_profit.ground_labels"),
  r("slayer.itemsOnGround.minimumPrice", "slayer_profit.minimum_value", as.num),
  ...any(VOIDGLOOM_HELPERS, "slayer.voidgloom[Beacons and Nukekubi]"),
  r("slayer.endermen.beacon.beaconColor", "slayer.beacon_color", color),
  r("combat.damageIndicator.enderSlayer.laserPhaseTimer", "slayer.voidgloom[Lazer Timer]", whileOn("combat.damageIndicator.enabled")),
  ...any(["slayer.blazes.hellion.daggers", "slayer.blazes.firePillarDisplay"], "slayer.inferno[Attunements and Pillars]"),
  r("slayer.blazes.firePitsWarning", "slayer.inferno[Fire Pits]"),
  r("slayer.blazes.hellion.markRightHellionShield", "slayer.inferno[Dagger Hint]", whileOn("slayer.blazes.hellion.daggers")),
  r("slayer.blazes.hellion.coloredMobs", "slayer.inferno[Attunement Highlights]"),
  ...either(OWN_VAMPIRE_BOSS.map((boss) => `${boss}.twinClawsTitle`), "slayer.riftstalker[Holy Ice]"),
  r("slayer.vampire.twinclawsDelay", "slayer.holy_ice_delay", as.num),
  r("slayer.vampire.killerSpring.highlight", "slayer.riftstalker[Killer Springs]"),

  // ---- fishing ----
  r("fishing.trophyFishing.chatMessages.enabled", "trophy_fish_tracker.compact_chat"),
  r("fishing.trophyFishing.totalFishCaught", "trophy_fish_tracker.tooltip_counts"),
  r("fishing.trophyFishing.display.enabled", "trophy_fish_tracker.profile_counts", as.ifTrue(true)),
  ...["goldAlert", "diamondAlert"]
    .map((alert) => r(`fishing.trophyFishing.chatMessages.${alert}`, "trophy_fish_tracker", as.ifTrue(true))),
  r("fishing.trophyFishing.chatMessages.goldAlert", "trophy_fish_tracker.rarity_alerts", pick([
    ["fishing.trophyFishing.chatMessages.goldAlert", "gold"],
    ["fishing.trophyFishing.chatMessages.diamondAlert", "diamond"],
  ])),
  r("fishing.trophyFishing.chatMessages.duplicateHider", "trophy_fish_tracker.hide_repeats", pick([
    ["fishing.trophyFishing.chatMessages.bronzeHider", "bronze"],
    ["fishing.trophyFishing.chatMessages.silverHider", "silver"],
  ]), ["fishing.trophyFishing.chatMessages.duplicateHider"]),
  r("fishing.trophyFishing.geyserOptions.drawBox", "geyser"),
  r("fishing.trophyFishing.geyserOptions.hideParticles", "geyser"),
  r("fishing.trophyFishing.geyserOptions.drawBox", "geyser.geyser_box"),
  r("fishing.trophyFishing.geyserOptions.boxColor", "geyser.geyser_color", color),
  r("fishing.trophyFishing.geyserOptions.onlyWithRod", "geyser.geyser_only_fishing"),
  r("fishing.trophyFishing.geyserOptions.hideParticles", "geyser.hide_geyser_particles"),
  ...sectionRules(FISHING_EXTRA_SECTIONS, "fishing.trophyFishing.sulphurSkitterBox.enabled", ["extras[Sulphur Skitter]"]),
  r("fishing.trophyFishing.sulphurSkitterBox.boxColor", "fishing_extras.skitter_color", color),
  r("fishing.trophyFishing.goldenFishTimer.enabled", "golden_fish"),
  r("fishing.trophyFishing.goldenFishTimer.enabled", "golden_fish.golden_fish_timer"),
  r("fishing.trophyFishing.goldenFishTimer.highlight", "golden_fish.golden_fish_highlight"),
  r("fishing.trophyFishing.goldenFishTimer.throwRodWarning", "golden_fish.throw_warning"),
  r("fishing.trophyFishing.goldenFishTimer.throwRodWarningTime", "golden_fish.throw_warning_seconds", as.num),
  r("fishing.wormholeFinder.enabled", "fishing_spots"),
  r("fishing.wormholeFinder.enabled", "fishing_spots.wormhole_finder"),
  r("fishing.wormholeFinder.departureAlert", "fishing_spots.wormhole_gone"),
  r("fishing.guessHotspotRadar", "fishing_spots"),
  r("fishing.guessHotspotRadar", "fishing_spots.radar_guess"),
  ...sectionRules(FISHING_EXTRA_SECTIONS, "fishing.thunderSpark.highlight", ["extras[Thunder Sparks]"]),
  r("fishing.thunderSpark.color", "fishing_extras.spark_color", color),
  r("fishing.barnTimer.enabled", "barn_timer"),
  r("fishing.barnTimer.warnPersonalCap", "barn_timer.personal_cap_alert"),
  r("fishing.barnTimer.warnGlobalCap", "barn_timer.global_cap_alert"),
  r("fishing.bobberTimer.enabled", "bobber_timer"),
  r("fishing.bobberTimer.startOnLiquidTouch", "bobber_timer.start_on_liquid"),
  r("fishing.chumBucketHider.enabled", "fishing_cleanup"),
  r("fishing.chumBucketHider.enabled", "fishing_cleanup.hide_chum_buckets"),
  r("fishing.muteBanshee", "fishing_cleanup.mute_banshee"),
  r("fishing.muteBanshee", "fishing_cleanup"),
  ...sectionRules(FISHING_EXTRA_SECTIONS, "fishing.fishedItemName.enabled", ["extras[Fished Item Names]"]),
  r("fishing.fishedItemName.showBaits", "fishing_extras.show_baits"),
  r("fishing.fishingBaitDisplay.enabled", "fishing_bait"),
  r("fishing.fishingBaitDisplay.enabled", "fishing_bait.bait_display"),
  r("fishing.fishingBaitWarnings.noBaitWarning", "fishing_bait.no_bait_warning"),
  r("fishing.fishingBaitWarnings.baitChangeWarning", "fishing_bait.bait_change_warning"),
  r("fishing.rareCatches.alertOwnCatches", "sea_creature_alert"),
  r("fishing.rareCatches.alertOwnCatches", "sea_creature_alert.rare"),
  r("fishing.rareCatches.alertOtherCatches", "sea_creature_alert.others_rare"),
  r("fishing.rareCatches.announceRareInParty", "sea_creature_alert.party_chat"),
  r("fishing.rareCatches.playSound", "sea_creature_alert.sound"),
  r("fishing.lootshareRange", "lootshare_range"),
  r("fishing.healthDisplay.limit", "sea_creature_alert.health_rows", as.num),
  r("fishing.seaCreatureKillTimer", "sea_creature_alert.kill_time"),
  r("fishing.shortenFishingMessage", "sea_creature_alert.catch_chat", as.ifTrue("short")),
  r("fishing.fishingProfitTracker.enabled", "fishing_profit"),
  ...sectionRules(FISHING_TRACKER_SECTIONS, "fishing.seaCreatureTracker.enabled", ["parts[Sea Creatures]"]),
  r("fishing.seaCreatureTracker.showPercentage", "fishing_tracker.show_share"),
  r("fishing.seaCreatureTracker.countDouble", "fishing_tracker.count_double_hooks"),
  r("fishing.totemOfCorruption.showOverlay", "totem_of_corruption"),
  r("fishing.totemOfCorruption.outlineType", "totem_of_corruption", noneOf("NONE")),
  r("fishing.totemOfCorruption.showOverlay", "totem_of_corruption.totem_overlay"),
  r("fishing.totemOfCorruption.ownTotemOnly", "totem_of_corruption.totem_own_only"),
  r("fishing.totemOfCorruption.distanceThreshold", "totem_of_corruption.totem_max_distance", as.num),
  r("fishing.totemOfCorruption.outlineType", "totem_of_corruption.totem_range", noneOf("NONE")),
  r("fishing.totemOfCorruption.color", "totem_of_corruption.totem_color", color),
  r("fishing.totemOfCorruption.warnWhenAboutToExpire", "totem_of_corruption.totem_warning_seconds", as.num),
  r("fishing.totemOfCorruption.hideParticles", "totem_of_corruption.totem_hide_particles"),
  r("fishing.lavaReplacement.enabled", "lava_replacement"),
  r("fishing.sharkFishCounter", "fishing_festival"),

  // ---- mining ----
  r("mining.miningEvent.enabled", "mining_events"),
  r("mining.powderTracker.enabled", "powder_session"),
  r("mining.powderChestTimer.enabled", "powder_chests"),
  r("mining.powderChestTimer.drawTimerOnChest", "powder_chests.chest_timer"),
  r("mining.powderChestTimer.staticColor", "powder_chests.color", color, ["mining.powderChestTimer.useStaticColor"]),
  r("mining.muteHighHeat", "mining_qol.mute_high_heat"),
  r("mining.darkMonolith.highlight.enabled", "dark_monolith.dark_monolith"),
  r("mining.darkMonolith.title.enabled", "dark_monolith.dark_monolith_title"),
  r("mining.crystalHollowsAreaWalls.enabled", "crystal_hollows.area_walls"),
  r("mining.crystalHollowsAreaWalls.enabled", "crystal_hollows"),
  ...both("mining.crystalHighlighter.enabled", "crystal_hollows", "nucleus_barriers"),
  r("mining.crystalNucleusTracker.enabled", "crystal_nucleus.nucleus_profit"),
  r("mining.crystalNucleusTracker.professorUsage", "crystal_nucleus.professor_payment", as.map({
    ROBOT_PARTS: "Robot parts", PRECURSOR_APPARATUS: "Precursor apparatus",
  })),
  r("mining.metalDetector.metalDetectorSolver", "metal_detector"),
  r("mining.metalDetector.showTimeTaken", "metal_detector.time_taken"),
  r("mining.metalDetector.muteMetalDetectorSound", "metal_detector.mute_detector"),
  r("mining.coldOverlay.enabled", "cold"),
  r("mining.coldOverlay.enabled", "cold.cold_overlay"),
  r("mining.coldOverlay.coldThreshold", "cold.cold_overlay_start", as.num),
  r("mining.coldOverlay.maxAlpha", "cold.cold_overlay_opacity", as.num),
  r("mining.notifications.notifications", "cold", listsEntry("COLD", "mining.notifications.enabled")),
  r("mining.notifications.notifications", "cold.cold_alert", listsEntry("COLD", "mining.notifications.enabled")),
  r("mining.notifications.coldThreshold", "cold.cold_threshold", negative),
  r("mining.fossilExcavator.solver.enabled", "fossil_solver"),
  r("mining.fossilExcavator.solver.showPercentage", "fossil_solver.show_chances"),
  r("mining.fossilExcavator.tooltipHider.hideDirt", "fossil_solver.hide_dirt_tooltips"),
  r("mining.glaciteMineshaft.corpseTracker.enabled", "mineshaft"),
  r("mining.glaciteMineshaft.mineshaftDetectionConfig.mineshaftDetection", "mineshaft"),
  r("mining.glaciteMineshaft.mineshaftDetectionConfig.mineshaftDetection", "mineshaft.announce_type"),
  ...either(CORPSE_WAYPOINTS, "mineshaft"),
  ...either(CORPSE_WAYPOINTS, "mineshaft.corpse_waypoints"),
  ...either(CORPSE_SHARING, "mineshaft.corpse_chat"),
  r("mining.notifications.notifications", "mineshaft.mineshaft_alert", listsEntry("MINESHAFT_SPAWN", "mining.notifications.enabled")),
  r("mining.mineshaftPityDisplay.enabled", "mineshaft.pity_counter"),
  r("mining.tunnelMaps.enable", "tunnel_maps"),
  r("mining.tunnelMaps.pathColor", "tunnel_maps.path_color", color),
  r("mining.tunnelMaps.dynamicPathColor", "tunnel_maps.gemstone_colors"),
  r("mining.tunnelMaps.pathWidth", "tunnel_maps.path_width", as.num),
  r("mining.tunnelMaps.nextSpotHotkey", "tunnel_maps.next_spot", skyhanniKey),
  r("mining.flowstateHelper.enabled", "flowstate_helper"),
  r("mining.gemstoneMoneyPerHour.enabled", "gemstone_tracker"),
  r("mining.gemstoneMoneyPerHour.gemstoneType", "gemstone_tracker.sell_as", as.text),
  r("mining.highlightCommissionMobs", "commission_waypoints.highlight_mobs"),
  r("mining.highlightCommissionMobs", "commission_waypoints"),
  r("mining.highlightPrecisionMiningParticles", "pickaxe_ability.precision_mining"),
  r("mining.highlightPrecisionMiningParticles", "pickaxe_ability"),
  r("mining.hotm.highlightEnabledPerks", "hotm_helper"),
  r("mining.hotm.highlightEnabledPerks", "hotm_helper.highlight_perks"),
  r("mining.hotm.levelStackSize", "hotm_helper.show_levels"),

  // ---- crimson isle ----
  r("crimsonIsle.ashfang.gravityOrbs.enabled", "ashfang.ashfang_gravity_orbs"),
  r("crimsonIsle.ashfang.blazingSouls.enabled", "ashfang.ashfang_blazing_souls"),
  r("crimsonIsle.ashfang.freezeCooldown", "ashfang.ashfang_freeze"),
  r("crimsonIsle.ashfang.nextResetCooldown", "ashfang.ashfang_reset"),
  r("crimsonIsle.reputationHelper.enabled", "crimson_reputation.reputation_helper"),
  r("crimsonIsle.reputationHelper.hideComplete", "crimson_reputation.hide_ready_quests"),
  r("crimsonIsle.matriarchHelper.highlight", "matriarch", whileOn("crimsonIsle.matriarchHelper.enabled")),
  r("crimsonIsle.matriarchHelper.highlightColor", "matriarch.pearl_color", color),
  ...any(["crimsonIsle.pabloHelper", "crimsonIsle.sirihHelper", "crimsonIsle.avoriusHelper"], "crimson_reputation.npc_sack_hints"),
  r("crimsonIsle.reputationHelper.rescueMission.hostagePath", "rescue_mission"),
  r("crimsonIsle.reputationHelper.rescueMission.variant", "rescue_mission.rescue_variant", as.map({ ONE: "1", TWO: "2" })),
  r("crimsonIsle.volcanoExplosivity", "crimson_bosses.volcano_explosivity"),
  r("crimsonIsle.minibossRespawnTimer", "crimson_bosses", as.ifTrue(true)),
  r("crimsonIsle.vanquisherShare.enabled", "vanquisher_alert.share_vanquisher_coords"),
  r("crimsonIsle.showDojoRankDisplay", "dojo_helpers.rank_display"),

  // ---- rift ----
  ...["timer.enabled", "motesOrbs.enabled", "cruxTalisman.enabled", "punchcard.gui", "motes.motesPerSession", "area.mountaintop.ubikReminder"]
    .map((k) => r(`rift.${k}`, "rift_info")),
  r("rift.motes.motesPerSession", "rift_info.motes_display"),
  r("rift.area.mountaintop.ubikReminder", "rift_info.ubik_reminder"),
  r("rift.timer.enabled", "rift_info.rift_timer"),
  r("rift.timer.maxTime", "rift_info.rift_timer_max"),
  r("rift.motesOrbs.enabled", "rift_info.motes_orbs"),
  r("rift.cruxTalisman.enabled", "rift_info.crux_display"),
  r("rift.punchcard.gui", "rift_info.punchcard"),
  r("rift.enigmaSoulWaypoints.enabled", "enigma_souls"),
  r("rift.enigmaSoulWaypoints.color", "enigma_souls.missing_color", color),
  r("rift.area.westVillage.verminTracker.enabled", "west_village.vermin_counter"),
  r("rift.area.westVillage.gunthersRace.enabled", "west_village.gunther_race"),
  r("rift.area.westVillage.hacking.solver", "west_village.kloon_hacking"),
  r("rift.area.westVillage.hacking.waypoints", "west_village.kloon_waypoints"),
  ...["verminTracker.enabled", "gunthersRace.enabled", "hacking.solver", "hacking.waypoints"]
    .map((k) => r(`rift.area.westVillage.${k}`, "west_village")),
  ...WYLD_WOODS.map((from) => r(from, "wyld_woods")),
  r("rift.area.wyldWoods.shyWarning", "wyld_woods.shy_warning"),
  r("rift.area.wyldWoods.larvas.highlight", "wyld_woods.larva_highlight"),
  r("rift.area.wyldWoods.odonata.highlight", "wyld_woods.odonata_highlight"),
  r("rift.area.dreadfarm.wiltedBerberis.enabled", "dreadfarm"),
  r("rift.area.dreadfarm.wiltedBerberis.enabled", "dreadfarm.wilted_berberis"),
  r("rift.area.dreadfarm.agaricusCap", "dreadfarm"),
  r("rift.area.dreadfarm.agaricusCap", "dreadfarm.agaricus_cap"),
  ...both("rift.area.dreadfarm.voltCrux.voltRange", "dreadfarm", "volt_lightning"),
  ...both("rift.area.dreadfarm.voltCrux.voltMoodMeter", "dreadfarm", "volt_mood"),
  r("rift.area.mirrorverse.craftingRoom.enabled", "mirrorverse"),
  r("rift.area.mirrorverse.craftingRoom.enabled", "mirrorverse.crafting_room"),
  r("rift.area.mirrorverse.danceRoomHelper.enabled", "mirrorverse"),
  r("rift.area.mirrorverse.danceRoomHelper.enabled", "mirrorverse.dance_room"),
  ...MIRRORVERSE_PARKOUR.map((from) => r(from, "mirrorverse")),
  ...any(MIRRORVERSE_PARKOUR, "mirrorverse.mirrorverse_waypoints"),
  r("rift.area.livingCave.livingMetal.enabled", "living_cave"),
  r("rift.area.livingCave.livingMetal.enabled", "living_cave.living_metal"),
  r("rift.area.livingCave.livingMetalSuitProgress.enabled", "living_cave.living_metal_suit"),
  r("rift.area.stillgoreChateau.bloodEffigies.enabled", "stillgore_chateau"),
  r("rift.area.stillgoreChateau.bloodEffigies.enabled", "stillgore_chateau.effigy_waypoints"),
  r("rift.area.stillgoreChateau.highlightSplatterHearts", "stillgore_chateau"),
  r("rift.area.stillgoreChateau.highlightSplatterHearts", "stillgore_chateau.splatter_hearts"),
  r("rift.area.mountaintop.sunGecko.enabled", "mountaintop"),
  r("rift.area.mountaintop.sunGecko.enabled", "mountaintop.sun_gecko"),
  r("rift.area.mountaintop.timite.evolutionTimer", "mountaintop.timite_timer"),
  ...COLOSSEUM.map((from) => r(from, "colosseum")),
  r("rift.area.colosseum.highlightBlobbercysts", "colosseum.blobbercyst"),
  r("rift.area.colosseum.killZoneWarning", "colosseum.kill_zone"),
  r("rift.area.colosseum.tentacleWaypoints", "colosseum.tentacle_hits"),

  // ---- garden ----
  ...section("garden.visitors.shoppingList.enabled", "visitors", "show_shopping_list"),
  r("garden.visitors.shoppingList.showPrice", "visitors.show_prices"),
  ...any(["garden.visitors.shoppingList.inBazaarAlley", "garden.visitors.shoppingList.inFarmingAreas"], "visitors.outside_garden"),
  ...section(VISITOR_STATS, "visitors", "show_stats"),
  r("garden.visitors.compactRewardChat", "visitors.compact_chat"),
  r("garden.visitors.hideChat", "visitors.hide_dialogue"),
  ...section("garden.visitors.inventory.showPrice", "visitors", "show_offer_profit"),
  ...any(["garden.visitors.rewardWarning.notifyInChat", "garden.visitors.rewardWarning.showOverName"], "visitors.rare_reward_warning"),
  r(VISITOR_HIGHLIGHT, "visitors", as.whenOn(visitorColors, true)),
  joined(VISITOR_HIGHLIGHT, "visitors.highlight", visitorColors),
  r("garden.visitors.timer.sixthVisitorWarning", "garden_alerts.visitor_full_alert", whileOn("garden.visitors.timer.enabled")),
  ...gardenLines("garden.visitors.timer.enabled", ["Visitors", "Next Visitor"]),
  ...COMPOSTER_SWITCHES.flatMap((from) => [r(from, "composter_menu"), ...gardenLines(from, ["Composter", "Composter Levels"])]),
  r("garden.composters.overlay", "composter_menu.overlay"),
  r("garden.composters.warnAlmostEmpty", "garden_alerts.composter_alerts"),
  r("garden.composters.notifyLow.enabled", "garden_alerts.low_alert"),
  r("garden.composters.notifyLow.organicMatter", "garden_alerts.low_organic_matter", as.scale(0.001)),
  r("garden.composters.notifyLow.fuel", "garden_alerts.low_fuel", as.scale(0.001)),
  ...gardenLines("garden.jacobContest.nextContest.display", ["Jacob Contest"]),
  r("garden.jacobContest.nextContest.warn", "garden_alerts.jacob_countdown_alert"),
  r("garden.jacobContest.nextContest.warnTime", "garden_alerts.alert_lead_minutes", as.scale(1 / 60)),
  ...either(["garden.armorDropTracker.enabled", "garden.rareCropTracker.enabled"], "rare_crops"),
  ...either(["garden.armorDropTracker.hideChat", "garden.rareCropTracker.hideChat"], "rare_crops.hide_rare_crop_chat"),
  r("garden.jacobContest.contestSummary.enabled", "jacob_contest_summary"),
  r("garden.jacobContest.contestSummary.enabled", "jacob_contest_summary.chat_summary"),
  ...GARDEN_MENUS.map((from) => r(from, "garden_menus")),
  ...either(SKYMART_PRICES, "garden_menus.skymart_prices"),
  r("garden.anitaShop.medalProfitEnabled", "garden_menus.anita_prices"),
  ...any(CONTEST_TARGETS, "garden_menus.contest_targets"),
  ...both("garden.jacobContest.personalBests.increaseFF", "jacob_contest_summary", "personal_best"),
  r("garden.jacobContest.zorroCapeProtection", "garden_menus.zorro_protection"),
  ...gardenLines("garden.moneyPerHours.display", ["Money per Crop"]),
  r("garden.moneyPerHours.showOnlyBest", "garden_info_hud.rows", as.num),
  r("garden.cropMilestones.next.showOnlyBest", "crop_milestones.best_crop_count", as.num),
  ...gardenLines("garden.farmingFortunes.display", ["Farming Fortune", "Crop Fortune"]),
  ...gardenLines(
    "garden.eliteFarmersLeaderboards.display", ["Farming Weight"], listsEntry("WEIGHT", "garden.eliteFarmersLeaderboards.enabled"),
  ),
  ...gardenLines("garden.gardenLevels.display", ["Garden Level"]),
  r("garden.cropMilestones.progress", "crop_milestones"),
  ...gardenLine([MILESTONE_TEXT, BPS_TRACKER_TEXT], "Blocks per Second", blocksPerSecondShown),
  ...gardenLine(SPEED_LINE, "Farming Speed"),
  r("garden.optimalSpeeds.warning", "garden_info_hud.speed_warning"),
  ...either(CROP_SPEEDS.map(([field]) => `${CUSTOM_SPEED}.${field}`), "garden_info_hud.custom_speeds", customSpeeds),
  ...PEST_TRACKER.flatMap((from) => sectionRules(PEST_SECTIONS, from, PEST_TRACKER_SECTIONS)),
  joined("garden.pests.pestSpawn.showTitle", "pests.alerts[Pest Spawn]", whileAnyOn(PEST_TRACKER)),
  r("garden.pests.spray.expiryNotification", "pests.alerts[Spray Expired]", whileAnyOn(PEST_TRACKER)),
  ...sectionRules(PLOT_SECTIONS, PEST_PLOT_BORDERS, ["parts[Plot Border]"]),
  ...sectionRules(PEST_SECTIONS, PEST_PLOT_BORDERS, ["show[Infested Plot Borders]", "show[Infested Plot Waypoints]"]),
  ...sectionRules(PLOT_SECTIONS, PEST_VACUUM_GUESS, ["parts[Plot Border]"]),
  ...sectionRules(PEST_SECTIONS, PEST_VACUUM_GUESS, ["show[Vacuum Trail Waypoint]", "show[Infested Plot Waypoints]"]),
  r("garden.pests.pestTimer.cooldownOverWarning", "pests.alerts[Pest Cooldown]", whileAnyOn(PEST_TRACKER)),
  r(PEST_TRAP_WARNINGS, "pests.alerts[Pest Trap Full]", listsEntry("TRAP_FULL")),
  r(PEST_TRAP_WARNINGS, "pests.alerts[Pest Trap No Bait]", listsEntry("NO_BAIT")),
  ...sectionRules(PEST_SECTIONS, "garden.pests.pestProfitTracker.enabled", []),
  r("garden.pests.pestProfitTracker.enabled", "pests.show[Profit Tracker]"),
  r("garden.pests.pestProfitTracker.hideChat", "pests.hide_chat"),
  r("garden.yawPitchDisplay.enabled", "yaw_and_pitch"),
  r("garden.cropStartLocation.enabled", "crop_start_location"),
  r("garden.cropStartLocation.mode", "crop_start_location.mode", as.map({ START: "start", LAST_FARMED: "last farmed", BOTH: "both" })),
  ...GREENHOUSE.map((from) => r(from, "greenhouse_helper")),
  r("garden.greenhouse.phantomleafSolver", "greenhouse_helper.phantomleaf_solver"),
  r("garden.dnaAnalyzerSolver.enabled", "greenhouse_helper.dna_solver"),
  ...MOUSE_REDUCER_PATHS.flatMap((path) => [
    r(`${path}.keybind`, "farming_mouse_lock", bound),
    r(`${path}.autoEnable`, "farming_mouse_lock"),
    r(`${path}.autoEnable`, "farming_mouse_lock.auto_reduce"),
    r(`${path}.keybind`, "farming_mouse_lock.reduce_key", mouseKey(false)),
    r(`${path}.keybind`, "farming_mouse_lock.lock_key", mouseKey(true)),
    r(`${path}.reducingPercent`, "farming_mouse_lock.reduced_percent", as.num),
    r(`${path}.onGround`, "farming_mouse_lock.ground_only"),
  ]),
  ...both("garden.sensitivityReducer.enabled", "farming_mouse_lock", "auto_reduce"),
  r("garden.sensitivityReducer.reducingFactor", "farming_mouse_lock.reduced_percent", percentOfFactor),

  // ---- events ----
  r("event.bingo.bingoCard.enabled", "bingo_card"),
  r("event.bingo.bingoCard.bingoSplashGuide", "bingo_card.goal_tips"),
  r("event.diana.warnOnChainComp", "diana.burrows[Use Spade Reminder]"),
  r("event.diana.highlightRareMobs", "diana.rare_mobs[Highlight]"),
  r("event.diana.color", "diana.inquisitor_color", color),
  r("event.diana.guess", "diana.burrows[Spade Guess]"),
  r("event.diana.guessFromArrow", "diana.burrows[Arrow Guess]"),
  r("event.diana.burrowsNearbyDetection", "diana.burrows[Burrow Waypoints]"),
  r("event.diana.keyBindWarp", "diana.warp_key", skyhanniKey),
  r("event.diana.clearOnWorldChange", "diana.clear_on_world_change"),
  r("event.diana.muteBuggedSpade", "diana.hide[Spade Sounds]"),
  r("event.diana.dianaProfitTracker.enabled", "diana.tracker_lines[Loot]"),
  r("event.diana.mythologicalMobtracker.showPercentage", "diana.tracker_lines[Rare Mob Percentages]"),
  r("event.diana.rareMobsSharing.shareMobToggles.minosInquisitor", "diana.shared_mob_types", pick(dianaMobs("shareMobToggles"))),
  r("event.diana.rareMobsSharing.receiveMobToggles.minosInquisitor", "diana.received_mob_types", pick(dianaMobs("receiveMobToggles"))),
  r("event.diana.petWarning", "diana.alerts[Griffin Pet Warning]"),
  ...["start", "mob", "treasure"]
    .map((burrow) => r(`event.diana.burrowCustomization.${burrow}BurrowColor`, `diana.${burrow}_color`, color)),
  r("event.diana.ignoredWarpsList", "diana.warps", warpsNotIgnored),
  r("event.diana.rareMobsSharing.enabled", "diana.rare_mobs[Share Coordinates]"),
  r("event.winter.frozenTreasureTracker.enabled", "winter_island.frozen_treasure"),
  r("event.winter.jyrreTimer.enabled", "winter_island.jyrre_timer"),
  r("event.winter.newYearCakeReminder", "reminders.new_year_cake_reminder"),
  r("inventory.cakeTracker.enabled", "reminders.new_year_cake_helper"),
  r("event.anniversaryCelebration400.highlightDailyTasks", "century_raffle.raffle_tasks"),
  r("event.hoppityEggs.hoppityCallWarning.enabled", "hoppitys_hunt.call_warning"),
  r("event.hoppityEggs.eventSummary.enabled", "hoppitys_hunt.event_summary"),
  r("event.hoppityEggs.waypoints.enabled", "hoppitys_hunt.egg_locator"),
  r("event.hoppityEggs.chat.compact", "hoppitys_hunt.compact_chat"),
  r("event.spooky.spookyChests.enabled", "spooky_festival.spooky_chest_alert"),
  r("event.spooky.spookyChests.playSound", "spooky_festival.spooky_chest_sound"),
  joined("event.spook.primalFearSolver.math", "spooky_festival.math_solver"),
  r("event.spook.primalFearTimer", "spooky_festival.primal_fear_alert"),
  r("event.carnival.zombieShootout.enabled", "carnival.shootout_highlight"),
  r("event.carnival.zombieShootout.zombieTimer", "carnival.shootout_timers"),
  r("event.carnival.zombieShootout.highestOnly", "carnival.shootout_highest_only"),
  r("event.carnival.fruitDigging.enabled", "carnival.fruit_solver"),
  r("inventory.chocolateFactory.enabled", "chocolate_factory"),
  r("inventory.chocolateFactory.statsDisplay", "chocolate_factory.show_stats"),
  r("inventory.chocolateFactory.highlightUpgrades", "chocolate_factory.factory_best_upgrade"),
  r("inventory.chocolateFactory.barnCapacityThreshold", "chocolate_factory.barn_warning_space", as.num),
  r("inventory.chocolateFactory.timeTowerReminder", "chocolate_factory.time_tower_reminder"),
  r("inventory.chocolateFactory.chocolateShopPrice.enabled", "chocolate_factory.shop_price"),
  r("inventory.chocolateFactory.chocolateUpgradeWarnings.upgradeWarning", "chocolate_factory.upgrade_ready_alert"),
  r("inventory.chocolateFactory.rabbitWarning.rabbitWarningLevel", "chocolate_factory.stray_rabbit_alert", noneOf("NONE")),
  ...section("gui.mayorOverlay.enabled", "mayor", "show_hud"),
  r("gui.mayorOverlay.showPerks", "mayor.show_perks"),

  // ---- inventory and gui ----
  r("inventory.customWardrobe.enabled", "custom_wardrobe"),
  ...WARDROBE_SLOTS.flatMap((slot) => [
    r(`${WARDROBE_KEYS}.slot${slot}`, `wardrobe_keybinds.equip_${slot}`, skyhanniKey, WARDROBE_KEYS_ON),
    r(`${LOADOUT_KEYS}.slot${slot}`, `wardrobe_keybinds.equip_${slot}`, loadoutKeyUnlessWardrobe, LOADOUT_KEYS_ON),
  ]),
  ...LOADOUT_ONLY_SLOTS.map((slot) => r(`${LOADOUT_KEYS}.slot${slot}`, `wardrobe_keybinds.equip_${slot}`, skyhanniKey, LOADOUT_KEYS_ON)),
  r("inventory.itemPickupLog.enabled", "item_pickup_log"),
  r("inventory.itemPickupLog.expireAfter", "item_pickup_log.display_seconds", as.num),
  ...sectionRules(SACK_SECTIONS, "inventory.sackDisplay.enabled", ["display"]),
  r("inventory.sackDisplay.showPrice", "sacks.show_value"),
  r("inventory.chestValueConfig.enabled", "chest_value"),
  r("inventory.chestValueConfig.enableInDungeons", "chest_value.in_dungeons"),
  r("inventory.chestValueConfig.itemToShow", "chest_value.top_items", as.num),
  r("inventory.chestValueConfig.hideBelow", "chest_value.minimum_value", as.num),
  ...section("inventory.estimatedItemValues.enabled", "item_value_tooltip", "estimated_value"),
  r("inventory.pageScrolling.enable", "input_tweaks"),
  r("inventory.pageScrolling.enable", "input_tweaks.page_scroll"),
  r("inventory.pageScrolling.invertScroll", "input_tweaks.invert_page_scroll"),
  ...AUCTION_HELPERS.map((from) => r(from, "auction_helpers")),
  r("inventory.auctions.auctionOutbid", "auction_helpers.outbid_alert"),
  joined("inventory.auctions.autoCopyUnderbidPrice", "auction_helpers.auto_copy_underbid"),
  r("inventory.auctions.copyUnderbidKeybind", "auction_helpers.copy_underbid_key", skyhanniKey),
  r("inventory.anvilCombineHelper", "anvil_helper"),
  r("inventory.anvilCombineHelper", "anvil_helper.highlight_matches"),
  r("inventory.itemAbilities.itemAbilityCooldown", "item_cooldowns"),
  r("inventory.enchantParsing.colorParsing", "enchant_colors"),
  r("inventory.enchantParsing.boldPerfectEnchant", "enchant_colors.bold_perfect"),
  ...ENCHANT_TIERS.map(([tier, setting]) => r(`inventory.enchantParsing.${tier}EnchantColor`, `enchant_colors.${setting}`, namedColor)),
  r(EXPERIMENT_ADDONS, "experiment_solvers"),
  r("inventory.experimentationTable.addons.highlightNextClick", "experiment_solvers", undefined, [EXPERIMENT_ADDONS]),
  r("inventory.experimentationTable.addons.preventMisclicks", "experiment_solvers.block_wrong", whileOn("inventory.experimentationTable.addons.enabled")),
  r("inventory.experimentationTable.superpairs.clickedItemsVisible.enabled", "experiment_solvers"),
  r("inventory.experimentationTable.superpairs.clickedItemsVisible.enabled", "experiment_solvers.superpairs_items"),
  r("inventory.experimentationTable.superpairs.highlightPairs", "experiment_solvers.superpairs_highlights"),
  ...both("inventory.personalCompactor.enabled", "container_preview", "compactors"),
  r(STACKING_ENCHANT_PROGRESS, "tooltip_info", as.ifTrue(true), ["inventory.enchantParsing.colorParsing"]),
  r(STACKING_ENCHANT_PROGRESS, "tooltip_info.stacking_enchant_progress", whileOn("inventory.enchantParsing.colorParsing")),
  ...EVOLVING_ITEM_TIMES.map((from) => r(from, "tooltip_info", as.ifTrue(true))),
  ...any(EVOLVING_ITEM_TIMES, "tooltip_info.evolving_item_progress"),
  r("inventory.itemNumberAsStackSize", "item_badges.menu_level", as.whenOn(listsAny(LEVELED_MENU_ITEMS), true)),
  r(TAB_WIDGETS_ON, "tab_hud", showsOnlyPortedTabWidgets),
  r(TAB_WIDGETS, "tab_hud.widgets", entriesAs(TAB_WIDGET_NAMES), [TAB_WIDGETS_ON]),
  r("gui.customScoreboard.enabled", "custom_scoreboard"),
  r(`${SCOREBOARD}.scoreboardEntries`, "custom_scoreboard.entries", scoreboardLines),
  r(`${SCOREBOARD}.scoreboardEntries`, "custom_scoreboard.order", scoreboardOrder),
  r("gui.customScoreboard.display.mayor.showMayorPerks", "custom_scoreboard.mayor_details[Perks]"),
  r("gui.customScoreboard.display.mayor.showTimeTillNextMayor", "custom_scoreboard.mayor_details[Timer]"),
  r("gui.customScoreboard.display.maxwell.showMagicalPower", "custom_scoreboard.magical_power"),
  r("gui.customScoreboard.display.showProfileName", "custom_scoreboard.profile_name"),
  r("gui.customScoreboard.background.enabled", "custom_scoreboard.background"),
  r("gui.customScoreboard.background.outline.enabled", "custom_scoreboard.outline"),
  r(`${SCOREBOARD}.background.color`, "custom_scoreboard.background_color", color),
  r(`${SCOREBOARD}.background.outline.colorTop`, "custom_scoreboard.outline_color", color),
  r(`${SCOREBOARD}.display.hideVanillaScoreboard`, "custom_scoreboard.hide_vanilla"),
  r(`${SCOREBOARD}.display.numberFormat`, "custom_scoreboard.number_format", as.text),
  r(`${SCOREBOARD}.display.numberDisplayFormat`, "custom_scoreboard.number_display", as.map(NUMBER_STYLES)),
  r(`${SCOREBOARD}.display.textAlignment`, "custom_scoreboard.line_align", as.map(ALIGNMENTS)),
  r(`${SCOREBOARD}.display.arrow.arrowAmountDisplay`, "custom_scoreboard.arrow_percent", oneOf("PERCENTAGE")),
  r(`${SCOREBOARD}.display.mayor.showExtraMayor`, "custom_scoreboard.mayor_details[Minister]"),
  r(`${SCOREBOARD}.display.party.showPartyEverywhere`, "custom_scoreboard.party_everywhere"),
  r(`${SCOREBOARD}.display.party.maxPartyList`, "custom_scoreboard.party_limit", partyLinesWithYou),
  r(`${SCOREBOARD}.display.titleAndFooter.alignTitle`, "custom_scoreboard.title_align", as.map(ALIGNMENTS)),
  r(`${SCOREBOARD}.display.titleAndFooter.customTitle`, "custom_scoreboard.custom_title", ampersandColors,
    [`${SCOREBOARD}.display.titleAndFooter.useCustomTitle`]),
  r("gui.timeFormat24h", "custom_scoreboard.time_24h"),
  ...sectionRules(SYSTEM_INFO_SECTIONS, "gui.tpsDisplay", ["show_server_tps"]),

  // ---- misc ----
  ...either(["misc.pets.display", "misc.pets.display.general.enabled"], "pet_hud"),
  r("misc.pets.highlightInMenu.enabled", "pet_extras.active_highlight"),
  r("misc.pets.petExperienceToolTip.petDisplay", "pet_extras.exp_progress"),
  r("misc.petCandy.showCandy", "pet_extras.candy_count"),
  r("misc.lastServers.enabled", "previous_servers"),
  r("misc.lastServers.warnTime", "previous_servers.warn_window", as.scale(1 / 60)),
  r("misc.hideArmor.mode", "no_render", noneOf("OFF")),
  r("misc.hideArmor.mode", "no_render.players[Own Armor]", oneOf("OWN", "ALL")),
  r("misc.hideArmor.mode", "no_render.players[Other Players Armor]", oneOf("OTHERS", "ALL")),
  ...either(["misc.commands.tabComplete.warps", "misc.commands.tabComplete.gfsSack"], "command_completions"),
  r("misc.hidePiggyScoreboard", "custom_scoreboard.prefix_piggy", as.ifTrue("Purse")),
  r("misc.navigation.pathfinding.startFromEye", "navigation.start_from_eye"),
  r("misc.pets.display.text.equippedPet.nameLevel", "pet_hud.show_level"),
  r("inventory.middleClickFix", "input_tweaks"),
  r("inventory.middleClickFix", "input_tweaks.middle_click_fix"),
  ...both("inventory.auctions.highlightAuctions", "market_overlay", "highlight_orders"),
  r("misc.partyCommands.pingCommand", "party_commands"),
  r("misc.partyCommands.pingCommand", "party_commands.ping"),
  r("misc.lastServers.enabled", "previous_servers.warn_rejoin"),
  r("misc.trevorTheTrapper.solver", "trapper_helpers"),
  r("misc.trevorTheTrapper.solver", "trapper_helpers.highlight_animal"),
  r("misc.trevorTheTrapper.mobDiedMessage", "trapper_helpers.animal_died_alert"),
  r("misc.trevorTheTrapper.readyTitle", "trapper_helpers.ready_alert"),
  r("misc.trevorTheTrapper.dataTracker", "trapper_helpers.pelt_tracker"),
  r("misc.minions.hopperProfitDisplay", "minion_helper"),
  ...both("misc.hideExplosions", "no_render", "particles[Explosions]"),
  ...both("misc.hideFireOverlay", "no_render", "overlays[Fire]"),
  ...both("misc.hideExpBottles", "no_render", "world[Exp Orbs]"),
  ...both("misc.particleHiders.hideFireBlockParticles", "no_render", "particles[Flame and Smoke]"),
  r("misc.nonGodPotEffect.displayEnabled", "effect_timers"),
  r("misc.commands.betterWiki.enabled", "wiki_lookup"),
  r("misc.commands.betterWiki.wikiKeybind", "wiki_lookup.key", skyhanniKey),
  ...both(`${CHAT_WAYPOINTS}.enabled`, "waypoints", "read_chat"),
  r(`${CHAT_WAYPOINTS}.color`, "waypoints.color", color),
  r(`${CHAT_WAYPOINTS}.duration`, "waypoints.chat_lifetime", as.num),

  r("skillProgress.enabled", "skill_progress"),
  r("skillProgress.skillETADisplayConfig.enabled", "skill_progress", as.ifTrue(true)),
  r("skillProgress.skillETADisplayConfig.enabled", "skill_progress.show_eta"),
  r("hunting.lassoDisplay", "lasso_timer"),
  r("hunting.shardTracker.enabled", "hunting_tracker.shard_tracker"),
  r("hunting.safari.checklist.enabled", "hunting_tracker.safari_checklist"),
  r("hunting.fusionKeybinds.repeatFusionKeybind", "hunting_menus.repeat_fusion_key", skyhanniKey),
  r("hunting.fusionKeybinds.confirmFusionKeybind", "hunting_menus.confirm_fusion_key", skyhanniKey),
  r("inventory.attributeShards.huntingBoxValue", "hunting_menus.hunting_box_value"),
  ...HUNTING_MOBS.map((mob) => r(`hunting.mobHighlight.${mob}.enabled`, `shard_mob_highlights.mobs[${mob[0].toUpperCase()}${mob.slice(1)}]`)),
  r("foraging.tracker.enabled", "foraging_tracker"),
  r("foraging.tracker.onlyHoldingAxe", "foraging_tracker.only_holding_axe"),
  r("foraging.trees.progress.enabled", "tree_progress.tree_progress"),
  r("foraging.trees.progress.onlyHoldingAxe", "tree_progress.tree_progress_axe_only"),
  r("foraging.trees.muteBreaking", "tree_progress.mute_tree_breaking"),
  r("foraging.mutePhantoms", "galatea.silence_phantoms"),
  r("foraging.muteFusionMachine", "galatea.mute_fusion_machine"),
  ...either(["foraging.moongladeBeacon.enabled", "foraging.foragingBeacon.enabled"], "galatea.tuner_solver"),
  r("foraging.hotf.levelStackSize", "hotf.hotf_levels"),
  r("foraging.hotf.whispersFor10Levels", "hotf.tooltip_details"),
  r("foraging.honeyhiveReminder.enabled", "torrhus_canyon.honeyhive_reminder"),
  r("foraging.honeyhiveReminder.queenBeeNotification", "torrhus_canyon.queen_bee_alert"),

  // ---- hud positions ----
  // A SkyHanni Position stays one value (see flattenObject); as.skyhanniHud turns it into gsm's HudBounds.
  hud("gui.customScoreboard.position", "custom_scoreboard.hud", undefined, scoreboardHud),
  hud("gui.mayorOverlay.position", "mayor.mayor_hud"),
  hud("skillProgress.displayPosition", "skill_progress.hud"),
  hud("misc.pets.displayPos", "pet_hud.hud", "misc.pets.display.general.position"),
  hud("misc.pets.display.general.position", "pet_hud.hud"),
  hud("misc.nonGodPotEffect.position", "effect_timers.hud"),
  hud("misc.trevorTheTrapper.position", "trapper_helpers.trapper_hud"),
  hud("inventory.itemPickupLog.position", "item_pickup_log.hud"),
  { ...hud("dungeon.showMileStonesDisplayPos", "run_timer.hud"), when: ["dungeon.showMilestonesDisplay"] },
  hud("dungeon.deathCounterPos", "dungeon_teammates.death_hud"),
  hud("dungeon.creationCooldown.position", "dungeon_timer_huds.requeue_hud"),
  hud("garden.visitors.shoppingList.position", "visitors.shopping_list"),
  hud("garden.visitors.dropsStatistics.pos", "visitors.visitor_stats"),
  hud("garden.cropMilestones.progressDisplayPos", "crop_milestones.crop_milestone"),
  hud("garden.cropMilestones.next.displayPos", "crop_milestones.best_crops"),
  hud("garden.rareCropTracker.position", "rare_crops.rare_crops"),
  hud("garden.pests.pestProfitTracker.position", "pests.pest_profit"),
  hud("garden.pests.pestFinder.position", "pests.pests"),
  hud("garden.yawPitchDisplay.pos", "yaw_and_pitch.yaw_pitch"),
  hud("garden.greenhouse.position", "greenhouse_helper.growth_stage"),
  hud("crimsonIsle.reputationHelper.position", "crimson_reputation.reputation_hud"),
  hud("crimsonIsle.minibossTimerPosition", "crimson_bosses.boss_hud"),
  hud("combat.stackDisplayConfig.position", "crimson_armor_stacks.crimson_stacks_hud"),
  hud("combat.quiverConfig.quiverDisplay.quiverDisplayPos", "quiver_hud.hud"),
  hud("combat.deployable.position", "deployables.hud"),
  hud("combat.endIsland.dragon.displayPosition", "dragon_fight.dragon_hud"),
  hud("slayer.itemProfitTracker.pos", "slayer_profit.profit"),
  hud("rift.timer.timerPosition", "rift_info.rift_hud"),
  hud("rift.area.mirrorverse.danceRoomHelper.position", "mirrorverse.dance_hud"),
  hud("fishing.trophyFishing.display.position", "trophy_fish_tracker.tracker"),
  hud("fishing.trophyFishing.goldenFishTimer.position", "golden_fish.golden_fish_hud"),
  hud("fishing.barnTimer.pos", "barn_timer.timer"),
  hud("fishing.bobberTimer.pos", "bobber_timer.bobber_hud"),
  hud("fishing.fishingBaitDisplay.position", "fishing_bait.bait_hud"),
  hud("fishing.fishingProfitTracker.position", "fishing_profit.profit"),
  hud("fishing.totemOfCorruption.position", "totem_of_corruption.totem_hud"),
  hud("fishing.seaCreatureTracker.position", "fishing_tracker.sea_creature_hud"),
  hud("fishing.sharkFishCounterPos", "fishing_festival.festival_hud"),
  hud("mining.miningEvent.position", "mining_events.mining_events"),
  hud("mining.hotm.skyMallPosition", "mining_events.sky_mall_hud"),
  hud("mining.powderTracker.position", "powder_session.powder_hud"),
  hud("mining.crystalNucleusTracker.position", "crystal_nucleus.nucleus_hud"),
  hud("mining.fossilExcavator.profitTracker.position", "fossil_solver.excavator_profit"),
  hud("mining.glaciteMineshaft.corpseTracker.position", "mineshaft.corpse_profit"),
  hud("mining.flowstateHelper.position", "flowstate_helper.flowstate_hud"),
  hud("mining.gemstoneMoneyPerHour.position", "gemstone_tracker.gemstone_hud"),
  hud("foraging.trees.progress.position", "tree_progress.tree_progress_hud"),
  hud("foraging.tracker.position", "foraging_tracker.tracker_hud"),
  hud("hunting.safari.checklist.position", "hunting_tracker.safari_hud"),
  hud("hunting.shardTracker.position", "hunting_tracker.shard_hud"),
  hud("hunting.lassoDisplayPosition", "lasso_timer.lasso_hud"),
  hud("event.bingo.bingoCard.bingoCardPos", "bingo_card.card_hud"),
  hud("event.diana.dianaProfitTracker.position", "diana.diana_hud"),
  hud("event.winter.frozenTreasureTracker.position", "winter_island.winter_hud"),
  hud("event.spook.positionTimer", "spooky_festival.spooky_hud"),
  hud("event.hoppityEggs.unclaimedEggs.position", "hoppitys_hunt.hoppity_hud"),
];

/** SkyHanni's own default (x, y, scale) of each position above, from its config classes: one left there was never moved */
function hudDefaults(): Record<string, [number, number, number]> {
  return {
  "gui.customScoreboard.position": [10, 80, 1],
  "gui.mayorOverlay.position": [10, 10, 1],
  "skillProgress.displayPosition": [384, -105, 1],
  "misc.pets.display.general.position": [200, 200, 1],
  "misc.nonGodPotEffect.position": [10, 10, 1],
  "misc.trevorTheTrapper.position": [10, 80, 1],
  "inventory.itemPickupLog.position": [-256, 140, 1],
  "dungeon.showMileStonesDisplayPos": [10, 10, 1],
  "dungeon.deathCounterPos": [10, 10, 1],
  "dungeon.creationCooldown.position": [383, 93, 1],
  "garden.visitors.shoppingList.position": [180, 170, 1],
  "garden.visitors.dropsStatistics.pos": [5, 20, 1],
  "garden.cropMilestones.progressDisplayPos": [-400, -200, 1],
  "garden.cropMilestones.next.displayPos": [-200, -200, 1],
  "garden.rareCropTracker.position": [16, -232, 1],
  "garden.pests.pestProfitTracker.position": [20, 20, 1],
  "garden.pests.pestFinder.position": [-350, 200, 1.3],
  "garden.yawPitchDisplay.pos": [445, 225, 1],
  "garden.greenhouse.position": [180, 40, 1],
  "crimsonIsle.reputationHelper.position": [10, 10, 1],
  "crimsonIsle.minibossTimerPosition": [20, 50, 1],
  "combat.stackDisplayConfig.position": [480, -210, 1.9],
  "combat.quiverConfig.quiverDisplay.quiverDisplayPos": [260, -15, 1],
  "combat.deployable.position": [-160, -70, 1],
  "combat.endIsland.dragon.displayPosition": [120, 40, 1],
  "slayer.itemProfitTracker.pos": [20, 20, 1],
  "rift.timer.timerPosition": [10, 10, 1],
  "rift.area.mirrorverse.danceRoomHelper.position": [442, 239, 1],
  "fishing.trophyFishing.display.position": [144, 139, 1],
  "fishing.trophyFishing.goldenFishTimer.position": [50, 80, 1],
  "fishing.barnTimer.pos": [10, 10, 1],
  "fishing.bobberTimer.pos": [10, 10, 1],
  "fishing.fishingBaitDisplay.position": [260, -15, 1],
  "fishing.fishingProfitTracker.position": [20, 20, 1],
  "fishing.totemOfCorruption.position": [50, 20, 1],
  "fishing.seaCreatureTracker.position": [20, 20, 1],
  "fishing.sharkFishCounterPos": [10, 10, 1],
  "mining.miningEvent.position": [200, 60, 1],
  "mining.hotm.skyMallPosition": [100, 100, 1],
  "mining.powderTracker.position": [-274, 0, 1],
  "mining.crystalNucleusTracker.position": [20, 20, 1],
  "mining.fossilExcavator.profitTracker.position": [-380, 150, 1],
  "mining.glaciteMineshaft.corpseTracker.position": [-274, 0, 1],
  "mining.flowstateHelper.position": [-110, 9, 1],
  "mining.gemstoneMoneyPerHour.position": [189, 52, 1],
  "foraging.trees.progress.position": [30, -130, 1],
  "foraging.tracker.position": [-300, 300, 1],
  "hunting.safari.checklist.position": [80, 100, 1],
  "hunting.shardTracker.position": [80, 180, 1],
  "hunting.lassoDisplayPosition": [380, 210, 1],
  "event.bingo.bingoCard.bingoCardPos": [10, 10, 1],
  "event.diana.dianaProfitTracker.position": [20, 20, 1],
  "event.winter.frozenTreasureTracker.position": [10, 80, 1],
  "event.spook.positionTimer": [20, 20, 1],
  "event.hoppityEggs.unclaimedEggs.position": [200, 120, 1],
  };
}

function hud(from: string, to: string, defaultsOf: string = from, read: Convert = skyhanniHud): Rule {
  const def = hudDefaults()[defaultsOf];
  return { from, to, as: def ? hudValue.unlessAt(def[0], def[1], def[2], read) : read };
}

const STORED_DATA = new Set(["storage", "dev", "about"]);

const POSITION_KEYS = new Set(["x", "y", "scale", "centerX", "centerY", "ignoreCustomScale", "center"]);

function isPosition(v: Record<string, unknown>): boolean {
  return typeof v.x === "number" && typeof v.y === "number" && Object.keys(v).every((k) => POSITION_KEYS.has(k));
}

export const skyhanni: Source = {
  id: "skyhanni",
  label: "SkyHanni",
  where: "config/skyhanni/config.json",
  read({ path, json }) {
    if (!isObject(json)) return undefined;
    if (fileName(path) === LEGACY_SCOREBOARD_FILE) return { values: flattenObject(json, isPosition, SCOREBOARD) };
    if (!isObject(json.dungeon) || !(isObject(json.garden) || isObject(json.inventory) || typeof json.lastVersion === "number")) return undefined;
    const settings = Object.fromEntries(Object.entries(json).filter(([key]) => !STORED_DATA.has(key)));
    return { values: flattenObject(settings, isPosition), version: String(json.lastVersion ?? "") };
  },
  rules,
};
