import { test } from "node:test";
import assert from "node:assert/strict";
import { convertWith } from "../testing.ts";
import { skyhanni } from "./skyhanni.ts";

type Json = Record<string, unknown>;
const convertSkyhanni = (config: Json) => convertWith(skyhanni, { "config.json": { lastVersion: 146, dungeon: {}, ...config } });
const listed = (list: unknown, entry: string) => (list as string[]).includes(entry);
const position = (x: number, y: number, scale = 1) => ({ x, y, scale, centerX: false, centerY: true, ignoreCustomScale: false });

const UNBOUND = -1;
const KEY_O = 79;
const KEY_V = 86;
const KEY_X = 88;
const KEY_Z = 90;
const KEY_1 = 49;
const KEY_F7 = 296;
const LEFT_MOUSE = 0;
const MOUSE_BUTTON_5 = 4;

test("skyhanni key codes become gsm key names", () => {
  const result = convertSkyhanni({
    chat: { peekChat: KEY_X, copyChat: false },
    misc: { commands: { betterWiki: { enabled: true, wikiKeybind: KEY_O } } },
    event: { diana: { keyBindWarp: MOUSE_BUTTON_5 } },
    mining: { tunnelMaps: { enable: true, nextSpotHotkey: KEY_Z } },
    hunting: { fusionKeybinds: { repeatFusionKeybind: LEFT_MOUSE, confirmFusionKeybind: UNBOUND } },
    inventory: { auctions: { copyUnderbidKeybind: KEY_F7, autoCopyUnderbidPrice: true } },
  });
  const c = result.config;
  assert.equal(c.chat_tools.enabled, true);
  assert.equal(c.chat_tools.peek_key, "key.keyboard.x");
  assert.equal(c.chat_tools.copy_right_click, false);
  assert.equal(c.wiki_lookup.key, "key.keyboard.o");
  assert.equal(c.diana.warp_key, "key.mouse.5");
  assert.equal(c.tunnel_maps.next_spot, "key.keyboard.z");
  assert.equal(c.hunting_menus.repeat_fusion_key, "key.mouse.left");
  assert.equal(c.hunting_menus.confirm_fusion_key, "");
  assert.equal(c.auction_helpers.enabled, true);
  assert.equal(c.auction_helpers.copy_underbid_key, "key.keyboard.f7");
  assert.deepEqual(result.problems, []);
});

test("a skyhanni key code gsm cannot name is reported", () => {
  const result = convertSkyhanni({ chat: { peekChat: 7 }, misc: { commands: { betterWiki: { wikiKeybind: -100 } } } });
  assert.equal(result.config.chat_tools?.peek_key, undefined);
  assert.deepEqual(result.problems.map((p) => p.to).sort(), ["chat_tools.peek_key", "wiki_lookup.key"]);
  assert.match(result.problems[0].reason, /key code/);
});

test("skyhanni key names from its newer configs are kept when gsm knows them", () => {
  const result = convertSkyhanni({
    lastVersion: 151,
    chat: { peekChat: "key.keyboard.x" },
    misc: { commands: { betterWiki: { wikiKeybind: "key.keyboard.left.bracket" } } },
    event: { diana: { keyBindWarp: "key.mouse.5" } },
    hunting: { fusionKeybinds: { repeatFusionKeybind: "key.keyboard.unknown", confirmFusionKeybind: "key.keyboard.banana" } },
    garden: { mouseSensitivityReducer: { keybind: "key.keyboard.unknown" } },
  });
  const c = result.config;
  assert.deepEqual(c.chat_tools, { enabled: true, peek_key: "key.keyboard.x" });
  assert.equal(c.wiki_lookup.key, "key.keyboard.left.bracket");
  assert.equal(c.diana.warp_key, "key.mouse.5");
  assert.deepEqual(c.hunting_menus, { repeat_fusion_key: "" });
  assert.deepEqual(c.farming_mouse_lock, { enabled: false, reduce_key: "" });
  assert.deepEqual(result.problems.map((p) => p.to), ["hunting_menus.confirm_fusion_key"]);

  const unknown = convertSkyhanni({ chat: { peekChat: "scancode.86" } });
  assert.equal(unknown.config.chat_tools, undefined);
  assert.deepEqual(unknown.problems.map((p) => p.to), ["chat_tools.peek_key"]);
});

test("skyhanni leap keys follow the overlay and its keybind switch", () => {
  const leap = (enabled: boolean, enableKeybind: boolean) => convertSkyhanni({
    dungeon: { spiritLeapOverlay: { enabled, spiritLeapKeybindConfig: { enableKeybind, keybindOption1: KEY_V, keybindOption4: KEY_1 } } },
  }).config.spirit_leap;
  assert.equal(leap(true, true).slot_1, "key.keyboard.v");
  assert.equal(leap(true, true).slot_4, "key.keyboard.1");
  assert.equal(leap(true, false).slot_1, "");
  assert.equal(leap(false, true).slot_1, undefined);
});

test("skyhanni wardrobe and loadout keys land on gsm wardrobe keys", () => {
  const keys = (wardrobeOn: boolean, wardrobeKeys: boolean, loadoutKeys: boolean) => convertSkyhanni({
    inventory: {
      customWardrobe: { enabled: wardrobeOn, keybinds: { slotKeybindsToggle: wardrobeKeys, slot1: KEY_V, slot9: UNBOUND } },
      customLoadout: { keybinds: { slotKeybindsToggle: loadoutKeys, slot1: KEY_Z, slot12: KEY_O } },
    },
  }).config.wardrobe_keybinds;

  const both = keys(true, true, true);
  assert.equal(both.equip_1, "key.keyboard.v");
  assert.equal(both.equip_9, "");
  assert.equal(both.equip_12, "key.keyboard.o");
  assert.equal(both.enabled, undefined);

  const loadoutOnly = keys(false, true, true);
  assert.equal(loadoutOnly.equip_1, "key.keyboard.z");
  assert.equal(loadoutOnly.equip_12, "key.keyboard.o");

  assert.equal(keys(true, false, false), undefined);
});

test("skyhanni mouse reducer key converts under both config names", () => {
  const current = convertSkyhanni({ garden: { mouseSensitivityReducer: { keybind: KEY_X, lockMouse: false, reducingPercent: 10, onGround: true } } });
  assert.equal(current.config.farming_mouse_lock.enabled, true);
  assert.equal(current.config.farming_mouse_lock.reduce_key, "key.keyboard.x");
  assert.equal(current.config.farming_mouse_lock.lock_key, undefined);
  assert.equal(current.config.farming_mouse_lock.reduced_percent, 10);
  assert.equal(current.config.farming_mouse_lock.ground_only, true);

  const locking = convertSkyhanni({ garden: { sensitivityReducer: { keybind: KEY_X, lockMouse: true } } }).config.farming_mouse_lock;
  assert.equal(locking.lock_key, "key.keyboard.x");
  assert.equal(locking.reduce_key, undefined);

  const unbound = convertSkyhanni({ garden: { mouseSensitivityReducer: { keybind: UNBOUND, autoEnable: false } } }).config.farming_mouse_lock;
  assert.equal(unbound.enabled, false);
  assert.equal(unbound.reduce_key, "");
});

test("skyhanni mineshaft corpse settings convert from the stable and the beta paths", () => {
  const stable = convertSkyhanni({
    mining: { glaciteMineshaft: { corpseLocator: { enabled: true, autoSendLocation: false } } },
  }).config.mineshaft;
  assert.equal(stable.enabled, true);
  assert.equal(stable.corpse_waypoints, true);
  assert.equal(stable.corpse_chat, false);

  const beta = convertSkyhanni({
    lastVersion: 149,
    mining: { glaciteMineshaft: { waypointsConfig: { types: { foundCorpse: false }, autoShareCorpses: true } } },
  }).config.mineshaft;
  assert.equal(beta.enabled, false);
  assert.equal(beta.corpse_waypoints, false);
  assert.equal(beta.corpse_chat, true);
});

test("skyhanni settings renamed by its config updates still convert", () => {
  const old = convertSkyhanni({
    lastVersion: 127,
    slayer: { timeToKillMessage: true, vampire: { ownBoss: { twinClawsTitle: false } } },
    misc: { pets: { display: true, displayPos: position(40, 60) } },
    garden: { armorDropTracker: { enabled: true, hideChat: true } },
    foraging: { moongladeBeacon: { enabled: false } },
  }).config;
  assert.equal(old.slayer.enabled, true);
  assert.equal(old.slayer.quest_tracker, true);
  assert.equal(listed(old.slayer.chat_messages, "Kill Time"), true);
  assert.equal(listed(old.slayer.riftstalker, "Holy Ice"), false);
  assert.equal(old.pet_hud.enabled, true);
  assert.deepEqual(old.pet_hud.hud, { x: 40, y: 60 });
  assert.equal(old.rare_crops.enabled, true);
  assert.equal(old.rare_crops.hide_rare_crop_chat, true);
  assert.equal(old.galatea.tuner_solver, false);

  const renamed = convertSkyhanni({ lastVersion: 149, slayer: { vampire: { boss: { twinClawsTitle: true } } } }).config;
  assert.equal(listed(renamed.slayer.riftstalker, "Holy Ice"), true);
});

test("skyhanni settings without a gsm counterpart switch nothing on", () => {
  const result = convertSkyhanni({
    dungeon: { objectHider: { hideHealerFairy: true }, trinityHelper: { enabled: true } },
    fishing: { rareCatches: { highlight: true } },
    misc: { bits: { enableWarning: true }, highlightPartyMembers: { enabled: true } },
    combat: { endIsland: { enderNodeTracker: { enabled: true, position: position(300, 90) } } },
  });
  const c = result.config;
  assert.equal(c.no_render, undefined);
  assert.equal(c.room_info, undefined);
  assert.equal(c.lootshare_range, undefined);
  assert.equal(c.purse_and_buffs_hud, undefined);
  assert.equal(c.dungeon_teammates, undefined);
  assert.equal(c.zealots_and_nodes, undefined);
  assert.deepEqual(result.unmapped.map((u) => u.path).sort(), [
    "combat.endIsland.enderNodeTracker.enabled", "dungeon.objectHider.hideHealerFairy", "dungeon.trinityHelper.enabled",
    "fishing.rareCatches.highlight", "misc.bits.enableWarning", "misc.highlightPartyMembers.enabled",
  ]);

  assert.equal(convertSkyhanni({ fishing: { lootshareRange: true } }).config.lootshare_range.enabled, true);
});

test("skyhanni trackers, garden, chocolate factory and enchant settings convert", () => {
  const c = convertSkyhanni({
    slayer: { itemProfitTracker: { enabled: true }, itemsOnGround: { enabled: false, minimumPrice: 75000 } },
    foraging: { tracker: { enabled: true, onlyHoldingAxe: true } },
    hunting: { lassoDisplay: true, safari: { checklist: { enabled: false } }, mobHighlight: { birries: { enabled: false, color: "0:255:0:255:0" } } },
    crimsonIsle: { matriarchHelper: { enabled: true, highlight: true, highlightColor: "0:114:126:255:41" } },
    garden: {
      visitors: { shoppingList: { enabled: true, showPrice: false }, dropsStatistics: { enabled: true }, compactRewardChat: true },
      composters: { overlay: true },
      pests: { pestSpawn: { showTitle: false }, spray: { expiryNotification: true, displayEnabled: true } },
      jacobContest: { contestSummary: { enabled: true } },
    },
    inventory: {
      chocolateFactory: { enabled: true, timeTowerReminder: false, chocolateShopPrice: { enabled: true } },
      enchantParsing: { colorParsing: true, perfectEnchantColor: "CHROMA", greatEnchantColor: "GOLD", boldPerfectEnchant: true },
    },
  }).config;
  assert.equal(c.slayer_profit.enabled, true);
  assert.equal(c.slayer_profit.ground_labels, false);
  assert.equal(c.slayer_profit.minimum_value, 75000);
  assert.equal(c.foraging_tracker.enabled, true);
  assert.equal(c.foraging_tracker.only_holding_axe, true);
  assert.equal(c.lasso_timer.enabled, true);
  assert.equal(c.hunting_tracker.safari_checklist, false);
  assert.equal(listed(c.shard_mob_highlights.mobs, "Birries"), false);
  assert.equal(c.matriarch.enabled, true);
  assert.equal(c.visitors.enabled, true);
  assert.equal(c.visitors.show_shopping_list, true);
  assert.equal(c.visitors.show_prices, false);
  assert.equal(c.visitors.show_stats, true);
  assert.equal(c.visitors.compact_chat, true);
  assert.equal(c.composter_menu.enabled, true);
  assert.equal(c.composter_menu.overlay, true);
  assert.ok((c.garden_info_hud.lines as string[]).includes("Composter Levels"));
  assert.equal(c.pests.enabled, true);
  assert.equal(listed(c.pests.show, "Pests HUD"), true);
  assert.equal(listed(c.pests.alerts, "Pest Spawn"), false);
  assert.equal(listed(c.pests.show, "Highlight Pests"), false);
  assert.equal(listed(c.pests.alerts, "Spray Expired"), true);
  assert.equal(c.jacob_contest_summary.enabled, true);
  assert.equal(c.jacob_contest_summary.chat_summary, true);
  assert.equal(c.chocolate_factory.time_tower_reminder, false);
  assert.equal(c.chocolate_factory.shop_price, true);
  assert.equal(c.enchant_colors.enabled, true);
  assert.equal(c.enchant_colors.great_color, 0xffffaa00 | 0);
  assert.equal(c.enchant_colors.perfect_color, undefined);
  assert.equal(c.enchant_colors.bold_perfect, true);

  const pearlsOff = convertSkyhanni({ crimsonIsle: { matriarchHelper: { enabled: true, highlight: false } } }).config;
  assert.equal(pearlsOff.matriarch.enabled, false);
});

test("skyhanni slayer fight settings convert", () => {
  const c = convertSkyhanni({
    slayer: {
      slayerMinibossHighlight: true,
      endermen: { highlightNukekebi: false, beacon: { highlightBeacon: false, showWarning: true, beaconColor: "0:255:255:0:88" } },
      blazes: { firePitsWarning: true, firePillarDisplay: false, hellion: { daggers: true, markRightHellionShield: true, coloredMobs: true } },
      vampire: { twinclawsDelay: 300, ownBoss: { twinClawsTitle: true }, killerSpring: { highlight: false } },
    },
    combat: { damageIndicator: { enabled: false, enderSlayer: { laserPhaseTimer: true } } },
  }).config;
  assert.equal(listed(c.slayer.highlights, "Minibosses"), true);
  assert.equal(listed(c.slayer.voidgloom, "Beacons and Nukekubi"), true);
  assert.equal(c.slayer.beacon_color, 0xffff0058 | 0);
  assert.equal(listed(c.slayer.voidgloom, "Lazer Timer"), false);
  assert.equal(listed(c.slayer.inferno, "Fire Pits"), true);
  assert.equal(listed(c.slayer.inferno, "Attunements and Pillars"), true);
  assert.equal(listed(c.slayer.inferno, "Dagger Hint"), true);
  assert.equal(listed(c.slayer.inferno, "Attunement Highlights"), true);
  assert.equal(listed(c.slayer.riftstalker, "Holy Ice"), true);
  assert.equal(c.slayer.holy_ice_delay, 300);
  assert.equal(listed(c.slayer.riftstalker, "Killer Springs"), false);
  assert.equal(c.slayer.tarantula, undefined);
  assert.equal(c.slayer.quest_tracker, undefined);
});

test("skyhanni lists and enums pick gsm options", () => {
  const c = convertSkyhanni({
    mining: {
      notifications: { enabled: true, notifications: ["MINESHAFT_SPAWN", "COLD"], coldThreshold: 50 },
      gemstoneMoneyPerHour: { enabled: true, gemstoneType: "FLAWLESS" },
    },
    fishing: { totemOfCorruption: { showOverlay: false, outlineType: "WIREFRAME", warnWhenAboutToExpire: 5 } },
    misc: { hideArmor: { mode: "OTHERS" }, lastServers: { enabled: true, warnTime: 120 } },
    gui: { customScoreboard: { enabled: true, display: {
      numberDisplayFormat: "COLOR_NUMBER_TEXT", textAlignment: "CENTER", arrow: { arrowAmountDisplay: "PERCENTAGE" },
      titleAndFooter: { useCustomTitle: true, customTitle: "&&6&&lSKYBLOCK", alignTitle: "RIGHT" },
    } } },
    event: { diana: { rareMobsSharing: { shareMobToggles: { minosInquisitor: true, sphinx: false, kingMinos: true, manticore: false } } } },
    crimsonIsle: { reputationHelper: { rescueMission: { hostagePath: true, variant: "TWO" } } },
    garden: { cropStartLocation: { enabled: true, mode: "LAST_FARMED" }, eliteFarmersLeaderboards: { enabled: true, display: ["WEIGHT", "PEST"] } },
  }).config;
  assert.equal(c.cold.enabled, true);
  assert.equal(c.cold.cold_alert, true);
  assert.equal(c.cold.cold_threshold, -50);
  assert.equal(c.mineshaft.mineshaft_alert, true);
  assert.equal(c.gemstone_tracker.sell_as, "Flawless");
  assert.equal(c.totem_of_corruption.enabled, true);
  assert.equal(c.totem_of_corruption.totem_overlay, false);
  assert.equal(c.totem_of_corruption.totem_range, true);
  assert.equal(c.totem_of_corruption.totem_warning_seconds, 5);
  assert.equal(c.no_render.enabled, true);
  assert.equal(listed(c.no_render.players, "Own Armor"), false);
  assert.equal(listed(c.no_render.players, "Other Players Armor"), true);
  assert.equal(c.previous_servers.warn_window, 2);
  assert.equal(c.custom_scoreboard.number_display, "number first");
  assert.equal(c.custom_scoreboard.line_align, "center");
  assert.equal(c.custom_scoreboard.title_align, "right");
  assert.equal(c.custom_scoreboard.arrow_percent, true);
  assert.equal(c.custom_scoreboard.custom_title, "&6&lSKYBLOCK");
  assert.deepEqual(c.diana.shared_mob_types, ["Minos Inquisitor", "King Minos"]);
  assert.equal(c.rescue_mission.enabled, true);
  assert.equal(c.rescue_mission.rescue_variant, "2");
  assert.equal(c.crop_start_location.mode, "last farmed");
  assert.equal(c.garden_info_hud.enabled, true);
  assert.ok((c.garden_info_hud.lines as string[]).includes("Farming Weight"));
  assert.ok((c.garden_info_hud.lines as string[]).includes("Visitors"));
});

test("a skyhanni setting also switches on the gsm feature it lives in", () => {
  const c = convertSkyhanni({
    dungeon: { deathCounterDisplay: true, architectNotifier: true, creationCooldown: { enabled: true } },
    slayer: { cocoonTitle: true },
    mining: { highlightCommissionMobs: true, highlightPrecisionMiningParticles: true, crystalHollowsAreaWalls: { enabled: true } },
    rift: { area: { colosseum: { tentacleWaypoints: true, bactePhaseDisplay: true }, mirrorverse: { craftingRoom: { enabled: true } } } },
  }).config;
  for (const feature of [
    "dungeon_teammates", "puzzle_timers", "dungeon_timer_huds", "slayer", "commission_waypoints", "pickaxe_ability",
    "crystal_hollows", "colosseum", "mirrorverse",
  ]) assert.equal(c[feature].enabled, true, feature);
  assert.equal(c.colosseum.tentacle_hits, true);
});

test("skyhanni hud positions still at their default are skipped", () => {
  const defaults = convertSkyhanni({
    garden: { pests: { pestFinder: { position: position(-350, 200, 1.3) } } },
    event: {
      diana: { dianaProfitTracker: { position: position(20, 20) } },
      winter: { frozenTreasureTracker: { position: position(10, 80) } },
      spook: { positionTimer: position(20, 20) },
    },
    misc: { pets: { displayPos: position(200, 200) } },
  }).config;
  assert.equal(defaults.pests, undefined);
  assert.equal(defaults.diana, undefined);
  assert.equal(defaults.winter_island, undefined);
  assert.equal(defaults.spooky_festival, undefined);
  assert.equal(defaults.pet_hud, undefined);

  const moved = convertSkyhanni({
    garden: { pests: { pestFinder: { position: position(8, 192) } } },
    event: {
      diana: { dianaProfitTracker: { position: position(-120, 40) } },
      winter: { frozenTreasureTracker: { position: position(10, -80, 1.5) } },
      spook: { positionTimer: position(60, 20) },
    },
  }).config;
  assert.deepEqual(moved.pests.pests, { x: 8, y: 192 });
  assert.deepEqual(moved.diana.diana_hud, { x: -120, y: 40, anchor: "TOP_RIGHT" });
  assert.deepEqual(moved.winter_island.winter_hud, { x: 10, y: -80, scale: 1.5, anchor: "BOTTOM_LEFT" });
  assert.deepEqual(moved.spooky_festival.spooky_hud, { x: 60, y: 20 });
});

test("skyhanni scoreboard position follows its alignment settings", () => {
  const placed = (alignment: Json | undefined, pos = position(1161, 290)) =>
    convertSkyhanni({ gui: { customScoreboard: { position: pos, display: alignment ? { alignment } : {} } } }).config.custom_scoreboard?.hud;
  const aligned = (horizontalAlignment: string, verticalAlignment: string, margin = 0) => ({ horizontalAlignment, verticalAlignment, margin });
  assert.deepEqual(placed(aligned("RIGHT", "CENTER")), { anchor: "CENTER_RIGHT" });
  assert.deepEqual(placed(aligned("RIGHT", "BOTTOM", 6)), { x: -6, y: -6, anchor: "BOTTOM_RIGHT" });
  assert.deepEqual(placed(aligned("LEFT", "TOP", 6), position(6, 6, 1.5)), { x: 6, y: 6, scale: 1.5 });
  assert.deepEqual(placed(aligned("CENTER", "CENTER", 6)), { anchor: "CENTER" });
  assert.deepEqual(placed(aligned("DONT_ALIGN", "CENTER", 6), position(-40, 290)), { x: -40, anchor: "CENTER_RIGHT" });
  assert.deepEqual(placed(aligned("DONT_ALIGN", "DONT_ALIGN", 6)), { x: 1161, y: 290 });
  assert.deepEqual(placed(undefined), { x: 1161, y: 290 });
  assert.equal(placed(aligned("RIGHT", "CENTER"), position(10, 80)), undefined);
});

test("skyhanni scoreboard lines, their order and the party size convert", () => {
  const c = convertSkyhanni({ gui: { customScoreboard: {
    scoreboardEntries: ["TITLE", "LOBBY_CODE", "EMPTY_LINE", "PURSE", "SKYBLOCK_XP", "COOKIE", "SLAYER", "PARTY", "EXTRA"],
    display: { party: { maxPartyList: 4 } },
  } } }).config.custom_scoreboard;
  assert.deepEqual(c, {
    entries: ["Title", "Lobby", "Purse", "Skyblock level", "Slayer quest", "Party"],
    order: "Title, Lobby, Purse, Skyblock level, Slayer quest, Party",
    party_limit: 5,
  });
});

test("the scoreboard skyhanni moved to its own file converts", () => {
  const result = convertWith(skyhanni, {
    "config/skyhanni/config.json": { lastVersion: 151, dungeon: {}, garden: {} },
    "config/skyhanni/legacy-custom-scoreboard.json": {
      enabled: true, scoreboardEntries: ["DATE", "TITLE"], position: position(1161, 290),
      display: { alignment: { horizontalAlignment: "RIGHT", verticalAlignment: "CENTER", margin: 0 } },
    },
  });
  assert.deepEqual(result.config, {
    custom_scoreboard: { enabled: true, entries: ["Date", "Title"], hud: { anchor: "CENTER_RIGHT" }, order: "Date, Title" },
  });
  assert.deepEqual(result.unmapped, []);
});

test("skyhanni dungeon creation cooldown and spring boots leave the gsm run timer alone", () => {
  const c = convertSkyhanni({ dungeon: { creationCooldown: { enabled: true }, springBootsNotification: true } }).config;
  assert.deepEqual(c, { dungeon_timer_huds: { enabled: true, requeue_cooldown: true, spring_boots: true } });
});

test("skyhanni stored data and dev flags are not listed as unmapped", () => {
  const result = convertSkyhanni({
    storage: { gardenJacobFarmingContestTimes: { loaded: true } },
    dev: { debug: { enabled: true } },
    about: { autoUpdates: true },
    misc: { somethingNew: true },
  });
  assert.deepEqual(result.unmapped.map((u) => u.path), ["misc.somethingNew"]);
});

test("skyhanni quest warning follows its own switch, not the title option", () => {
  const warning = (questWarning: boolean, questWarningTitle: boolean) =>
    listed(convertSkyhanni({ slayer: { questWarning, questWarningTitle } }).config.slayer.quest_alerts, "Quest Warning");
  assert.equal(warning(true, false), true);
  assert.equal(warning(false, true), false);
});

test("skyhanni mirrorverse parkour helpers share the gsm parkour routes", () => {
  const mirrorverse = (lavaMaze: boolean, tubulator: boolean) => convertSkyhanni({ rift: { area: { mirrorverse: {
    lavaMazeConfig: { enabled: lavaMaze }, tubulatorConfig: { enabled: tubulator }, upsideDownParkour: { enabled: false },
  } } } }).config.mirrorverse;
  assert.deepEqual(mirrorverse(false, true), { enabled: true, mirrorverse_waypoints: true });
  assert.deepEqual(mirrorverse(false, false), { enabled: false, mirrorverse_waypoints: false });
});

test("skyhanni contest times and fortune share one gsm setting", () => {
  const { config } = convertSkyhanni({ garden: { jacobContest: {
    ffForContest: false, timesNeeded: { enabled: true }, personalBests: { increaseFF: true },
  } } });
  assert.deepEqual(config.garden_menus, { enabled: true, contest_targets: true });
  assert.deepEqual(config.jacob_contest_summary, { enabled: true, personal_best: true });
});

test("skyhanni small helpers with a gsm counterpart convert", () => {
  const { config, unmapped } = convertSkyhanni({
    misc: {
      hidePiggyScoreboard: true,
      commands: { tabComplete: { gfsSack: true } },
      navigation: { pathfinding: { startFromEye: true } },
      trevorTheTrapper: { readyTitle: true },
    },
    inventory: { middleClickFix: true, auctions: { highlightAuctions: true } },
    event: { bingo: { bingoCard: { enabled: true, bingoSplashGuide: true } }, diana: { warnOnChainComp: true } },
  });
  assert.equal(config.custom_scoreboard.prefix_piggy, "Purse");
  assert.equal(config.command_completions.enabled, true);
  assert.equal(config.navigation.start_from_eye, true);
  assert.equal(config.trapper_helpers.ready_alert, true);
  assert.deepEqual(config.input_tweaks, { enabled: true, middle_click_fix: true });
  assert.deepEqual(config.market_overlay, { enabled: true, highlight_orders: true });
  assert.deepEqual(config.bingo_card, { enabled: true, goal_tips: true });
  assert.equal(listed(config.diana.burrows, "Use Spade Reminder"), true);
  assert.deepEqual(unmapped, []);
});

test("skyhanni dungeon message filter becomes the gsm hidden messages", () => {
  const filtered = (types: string[]) => convertSkyhanni({
    chat: { dungeonFilteredMessageTypes: types },
    dungeon: { clickedBlocks: { enabled: true, chestColor: "0:178:85:255:85" } },
  }).config;
  const hiding = filtered(["PREPARE", "START", "PUZZLE", "END"]);
  assert.equal(hiding.dungeon_cleanup.enabled, true);
  assert.deepEqual(hiding.dungeon_cleanup.hidden_messages, ["prep and start", "puzzle chatter", "essence rewards"]);
  assert.equal(hiding.secret_clicks.secret_box_color, 0xb255ff55 | 0);
  assert.equal(filtered([]).dungeon_cleanup.enabled, false);
  assert.deepEqual(filtered([]).dungeon_cleanup.hidden_messages, []);
});

test("skyhanni chat hiders outside the filter list turn the gsm chat filter on", () => {
  const sacks = convertSkyhanni({ chat: { filterType: { empty: false }, hideSacksChange: true } }).config.chat_filter;
  assert.equal(sacks.enabled, true);
  assert.deepEqual(sacks.hide, ["sack changes"]);
  const autopet = convertSkyhanni({ chat: { filterType: { empty: false } }, misc: { pets: { hideAutopet: true } } }).config.chat_filter;
  assert.equal(autopet.enabled, true);
  assert.deepEqual(autopet.hide, ["Autopet"]);
});

test("skyhanni damage indicator and compact double hook have no gsm counterpart", () => {
  const { config, unmapped } = convertSkyhanni({
    combat: { damageIndicator: { enabled: true } },
    fishing: { compactDoubleHook: true },
  });
  assert.equal(config.mob_health_bars, undefined);
  assert.equal(config.sea_creature_alert, undefined);
  assert.deepEqual(unmapped.map((u) => u.path).sort(), ["combat.damageIndicator.enabled", "fishing.compactDoubleHook"]);
});

test("skyhanni trophy display and tooltip land on the matching gsm trophy settings", () => {
  const c = convertSkyhanni({ fishing: { trophyFishing: {
    totalFishCaught: false,
    display: { enabled: true },
    chatMessages: { tooltip: true, goldAlert: false, diamondAlert: true },
  } } }).config.trophy_fish_tracker;
  assert.equal(c.enabled, true);
  assert.equal(c.profile_counts, true);
  assert.equal(c.session_tracker, undefined);
  assert.equal(c.tooltip_counts, false);
  assert.deepEqual(c.rarity_alerts, ["diamond"]);
  const off = convertSkyhanni({ fishing: { trophyFishing: { display: { enabled: false } } } }).config.trophy_fish_tracker;
  assert.equal(off?.profile_counts, undefined);
});

test("skyhanni slayer remaining kills turn on the gsm quest tracker", () => {
  const current = convertSkyhanni({ slayer: { slayerRemainingKills: { display: true } } }).config.slayer;
  assert.equal(current.enabled, true);
  assert.equal(current.quest_tracker, true);
  const old = convertSkyhanni({ slayer: { remainingKills: true } }).config.slayer;
  assert.equal(old.quest_tracker, true);
});

test("skyhanni crystal highlighter, miniboss timer and skill eta convert", () => {
  const c = convertSkyhanni({
    mining: { crystalHighlighter: { enabled: true } },
    crimsonIsle: { minibossRespawnTimer: true },
    skillProgress: { enabled: false, skillETADisplayConfig: { enabled: true } },
  }).config;
  assert.deepEqual(c.crystal_hollows, { enabled: true, nucleus_barriers: true });
  assert.equal(c.crimson_bosses.enabled, true);
  assert.deepEqual(c.skill_progress, { enabled: true, show_eta: true });
});

test("skyhanni rift volts, punchcard overlay and soul color convert", () => {
  const c = convertSkyhanni({ rift: {
    punchcard: { highlight: true, gui: false },
    enigmaSoulWaypoints: { enabled: true, color: "0:245:219:27:198" },
    area: { dreadfarm: { voltCrux: { voltRange: false, voltMoodMeter: true } } },
  } }).config;
  assert.equal(c.rift_info.punchcard, false);
  assert.equal(c.rift_info.enabled, false);
  assert.equal(c.enigma_souls.missing_color, 0xf5db1bc6 | 0);
  assert.deepEqual(c.dreadfarm, { enabled: true, volt_lightning: false, volt_mood: true });
});

test("skyhanni garden timers add their gsm garden lines and brass prices count as skymart prices", () => {
  const c = convertSkyhanni({ garden: {
    skyMart: { brassPrice: true },
    visitors: { timer: { enabled: true }, compactRewardChat: true, hideChat: false, dropsStatistics: { enabled: false } },
    jacobContest: { nextContest: { display: true } },
  } }).config;
  assert.deepEqual(c.garden_menus, { enabled: true, skymart_prices: true });
  const lines = c.garden_info_hud.lines as string[];
  assert.ok(["Visitors", "Next Visitor", "Jacob Contest"].every((line) => lines.includes(line)));
  assert.equal(c.visitors.compact_chat, true);
  assert.equal(c.visitors.hide_dialogue, false);
  assert.equal(c.visitors.alert_rarities, undefined);
  assert.equal(c.visitors.charmed_alert, undefined);
});

test("the old skyhanni sensitivity reducer switch and factor convert", () => {
  const c = convertSkyhanni({ garden: { sensitivityReducer: { enabled: true, reducingFactor: 20 } } }).config.farming_mouse_lock;
  assert.equal(c.enabled, true);
  assert.equal(c.auto_reduce, true);
  assert.equal(c.reduced_percent, 5);
});

test("skyhanni diana burrow colors and ignored warps convert", () => {
  const c = convertSkyhanni({ event: { diana: {
    burrowCustomization: { startBurrowColor: "0:255:85:255:85", mobBurrowColor: "0:255:255:85:85", treasureBurrowColor: "0:255:255:170:0" },
    ignoredWarpsList: ["TAYLOR", "DA"],
  } } }).config.diana;
  assert.equal(c.start_color, 0xff55ff55 | 0);
  assert.equal(c.mob_color, 0xffff5555 | 0);
  assert.equal(c.treasure_color, 0xffffaa00 | 0);
  assert.deepEqual(c.warps, ["hub", "castle", "wizard", "crypt", "stonks", "museum"]);
});

test("skyhanni tps, item value and milestone displays land on the features gsm has them in", () => {
  const result = convertSkyhanni({
    dungeon: { showMilestonesDisplay: true, showMileStonesDisplayPos: position(40, 50) },
    gui: { tpsDisplay: true, tpsDisplayPosition: position(60, 70) },
    inventory: { estimatedItemValues: { enabled: true } },
  });
  assert.deepEqual(result.config, {
    item_value_tooltip: { enabled: true, estimated_value: true },
    run_timer: { enabled: true, hud: { x: 40, y: 50 }, lines: ["Class Milestone"] },
    system_info_hud: {
      enabled: true, show_clock: false, show_coords: false, show_cps: false, show_facing: false, show_fps: false, show_ping: false,
      show_server_tps: true, show_tps: false,
    },
  });
  assert.deepEqual(result.problems, []);
  assert.deepEqual(result.unmapped, []);
  const off = convertSkyhanni({
    dungeon: { showMilestonesDisplay: false, showMileStonesDisplayPos: position(40, 50) }, inventory: { estimatedItemValues: { enabled: false } },
  });
  assert.deepEqual(off.config, { item_value_tooltip: { estimated_value: false } });
});

test("skyhanni features gsm does not have stay listed", () => {
  const result = convertSkyhanni({
    mining: { kingTalisman: { enabled: true, position: position(1, 2) } },
    misc: { kickDuration: { enabled: true }, glowingMushroomHighlighter: { enabled: true } },
  });
  assert.deepEqual(result.config, {});
  assert.deepEqual(result.unmapped.map((entry) => entry.path).sort(), [
    "mining.kingTalisman.enabled", "misc.glowingMushroomHighlighter.enabled", "misc.kickDuration.enabled",
  ]);
});

test("skyhanni cake tracker, raffle tasks and chocolate warnings convert", () => {
  const c = convertSkyhanni({
    event: { anniversaryCelebration400: { highlightDailyTasks: false } },
    inventory: {
      cakeTracker: { enabled: true },
      chocolateFactory: { chocolateUpgradeWarnings: { upgradeWarning: true }, rabbitWarning: { rabbitWarningLevel: "NONE" } },
    },
  }).config;
  assert.equal(c.reminders.new_year_cake_helper, true);
  assert.equal(c.century_raffle.raffle_tasks, false);
  assert.equal(c.chocolate_factory.upgrade_ready_alert, true);
  assert.equal(c.chocolate_factory.stray_rabbit_alert, false);
});

test("skyhanni tooltip extras, compactor overlay and menu levels convert", () => {
  const c = convertSkyhanni({ inventory: {
    personalCompactor: { enabled: true },
    enchantParsing: { colorParsing: true, stackingEnchantProgress: true },
    evolvingItems: { timeHeldInLore: false, timeLeftInLore: true },
    itemNumberAsStackSize: ["NEW_YEAR_CAKE", "COLLECTION_LEVEL"],
  } }).config;
  assert.deepEqual(c.container_preview, { enabled: true, compactors: true });
  assert.deepEqual(c.tooltip_info, { enabled: true, stacking_enchant_progress: true, evolving_item_progress: true });
  assert.equal(c.item_badges.menu_level, true);
  const plain = convertSkyhanni({ inventory: {
    enchantParsing: { colorParsing: false, stackingEnchantProgress: true },
    itemNumberAsStackSize: ["NEW_YEAR_CAKE"],
  } }).config;
  assert.equal(plain.tooltip_info.enabled, undefined);
  assert.equal(plain.tooltip_info.stacking_enchant_progress, false);
  assert.equal(plain.item_badges, undefined);
});

test("skyhanni tab widgets move to the gsm tab hud only when gsm has every shown widget", () => {
  const tab = (display: string[]) => convertSkyhanni({ gui: { tabWidget: { enabled: true, display } } }).config.tab_hud;
  assert.deepEqual(tab(["PET", "PLAYER_LIST", "STATS"]), { enabled: true, widgets: ["Pet", "Players", "Stats"] });
  assert.equal(tab(["PET", "SOULFLOW"]).enabled, false);
  assert.equal(tab([]).enabled, false);
});

test("skyhanni chat coordinate waypoints become gsm chat waypoints", () => {
  const c = convertSkyhanni({ misc: { patcherCoordsWaypoint: { enabled: true, color: "0:194:75:197:64", duration: 90 } } }).config.waypoints;
  assert.equal(c.enabled, true);
  assert.equal(c.read_chat, true);
  assert.equal(c.color, 0xc24bc540 | 0);
  assert.equal(c.chat_lifetime, 90);
});

test("skyhanni pest traps, visitor highlight, blocks per second and optimal speed convert", () => {
  const on = convertSkyhanni({ garden: {
    pests: { pestTrap: { warningConfig: { enabledWarnings: ["NO_BAIT", "UNPLACED_TRAPS"] } } },
    visitors: { highlightStatus: "COLOR" },
    cropMilestones: { progress: false, text: ["TITLE", "BLOCKS_PER_SECOND"] },
    gardenBpsTracker: { showDisplay: true, uptimeDisplayText: ["TITLE", "BPS"] },
    optimalSpeeds: { showOnHUD: false, warning: true, customSpeed: {
      wheat: 93, netherWart: 116, melon: 400, sunMoonFlower: 300, cactus: 464, mushroom: 900,
    } },
  } }).config;
  assert.ok(!listed(on.pests.alerts, "Pest Trap Full"));
  assert.ok(listed(on.pests.alerts, "Pest Trap No Bait"));
  assert.ok(listed(on.pests.alerts, "Pest Spawn"));
  assert.equal(on.visitors.enabled, true);
  assert.equal(on.visitors.highlight, true);
  assert.equal(on.garden_info_hud.enabled, true);
  assert.ok(listed(on.garden_info_hud.lines, "Blocks per Second"));
  assert.ok(listed(on.garden_info_hud.lines, "Farming Speed"));
  assert.equal(on.garden_info_hud.speed_warning, true);
  assert.equal(on.garden_info_hud.custom_speeds, "nether wart 116, melon 400, sunflower 300, moonflower 300");

  const off = convertSkyhanni({ garden: {
    pests: { pestTrap: { warningConfig: { enabledWarnings: [] } } },
    visitors: { highlightStatus: "NAME" },
    cropMilestones: { progress: true, text: ["TITLE", "CROPS_PER_MINUTE"] },
    optimalSpeeds: { showOnHUD: false, warning: false, customSpeed: { wheat: 93, melon: 155 } },
  } }).config;
  assert.ok(!listed(off.pests.alerts, "Pest Trap Full"));
  assert.ok(!listed(off.pests.alerts, "Pest Trap No Bait"));
  assert.equal(off.visitors.highlight, false);
  assert.equal(off.visitors.enabled, undefined);
  assert.equal(off.garden_info_hud.enabled, undefined);
  assert.ok(!listed(off.garden_info_hud.lines, "Blocks per Second"));
  assert.ok(!listed(off.garden_info_hud.lines, "Farming Speed"));
  assert.ok(listed(off.garden_info_hud.lines, "Visitors"));
  assert.equal(off.garden_info_hud.speed_warning, false);
  assert.equal(off.garden_info_hud.custom_speeds, undefined);
});
