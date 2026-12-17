import { test } from "node:test";
import assert from "node:assert/strict";
import {
  buildSetups, mergePortable, resolveIslandMode,
  type PortableInventoryButton, type PortableWaypoint, type PortableWaypointGroup,
} from "./setups.ts";
import { shareJson } from "./share.ts";

const SECTION = String.fromCharCode(0xa7);
const NEWLINE = String.fromCharCode(0x0a);
const TAB = String.fromCharCode(0x09);
const BELL = String.fromCharCode(0x07);
const NEXT_LINE = String.fromCharCode(0x85);
const NO_BREAK_SPACE = String.fromCharCode(0xa0);
const IDEOGRAPHIC_SPACE = String.fromCharCode(0x3000);
const LINE_SEPARATOR = String.fromCharCode(0x2028);
const HIGH_SURROGATE = String.fromCharCode(0xd83d);
const GRIN = String.fromCodePoint(0x1f600);
const SLASH = "/";
const MAX_COMMAND_LENGTH = 32500;
const DEFAULT_COLOR = -11141291;

const shortcuts = (...pairs: [alias: string, command: string][]) =>
  buildSetups({ shortcuts: pairs.map(([alias, command]) => ({ alias, command })) });
const hotkeys = (...pairs: [key: string, command: string][]) =>
  buildSetups({ hotkeys: pairs.map(([key, command]) => ({ key, command })) });
const buttons = (...inventoryButtons: PortableInventoryButton[]) => buildSetups({ inventoryButtons });
const groups = (...waypointGroups: PortableWaypointGroup[]) => buildSetups({ waypointGroups });
const savedGroups = (...waypointGroups: PortableWaypointGroup[]) => groups(...waypointGroups).setups["waypoint-groups"]?.groups ?? [];
const point: PortableWaypoint = { x: 1, y: 2, z: 3 };
const group = (overrides: Partial<PortableWaypointGroup> = {}): PortableWaypointGroup =>
  ({ name: "route", island: "hub", waypoints: [point], ...overrides });

test("no input gives no sections and no summary", () => {
  assert.deepEqual(buildSetups({}), { setups: {}, summary: [] });
  assert.deepEqual(buildSetups(mergePortable({}, {})), { setups: {}, summary: [] });
  assert.deepEqual(buildSetups({ shortcuts: [], hotkeys: [], waypointGroups: [], inventoryButtons: [] }), { setups: {}, summary: [] });
});

test("a section with only unusable entries is left out but still counted", () => {
  const built = buildSetups({
    shortcuts: [{ alias: "two words", command: "x" }],
    hotkeys: [{ key: "nothing", command: "x" }],
    inventoryButtons: [{ x: 0, y: 0, command: "" }],
    waypointGroups: [group({ island: "atlantis" })],
  });
  assert.deepEqual(built.setups, {});
  assert.deepEqual(built.summary, [
    { id: "shortcuts", kept: 0, dropped: 1 },
    { id: "hotkeys", kept: 0, dropped: 1 },
    { id: "inventory-buttons", kept: 0, dropped: 1 },
    { id: "waypoint-groups", kept: 0, dropped: 1 },
  ]);
});

test("only the four fed sections are ever emitted", () => {
  const built = buildSetups({
    shortcuts: [{ alias: "pa", command: "p accept" }],
    hotkeys: [{ key: "key.keyboard.g", command: "pets" }],
    inventoryButtons: [{ x: 0, y: 0, command: "pets" }],
    waypointGroups: [group()],
  });
  assert.deepEqual(Object.keys(built.setups), ["shortcuts", "hotkeys", "inventory-buttons", "waypoint-groups"]);
  assert.deepEqual(built.summary.map((s) => [s.id, s.kept, s.dropped]), [
    ["shortcuts", 1, 0], ["hotkeys", 1, 0], ["inventory-buttons", 1, 0], ["waypoint-groups", 1, 0],
  ]);
});

test("shortcuts become an alias to command object", () => {
  const built = shortcuts(["pa", "p accept"], ["warp_dh-2", "warp dungeon_hub"]);
  assert.deepEqual(built.setups.shortcuts, { pa: "p accept", "warp_dh-2": "warp dungeon_hub" });
  assert.deepEqual(built.summary, [{ id: "shortcuts", kept: 2, dropped: 0 }]);
});

test("shortcut aliases are trimmed, lose one leading slash and are lowercased", () => {
  assert.deepEqual(shortcuts([`  ${SLASH}PA${TAB}`, "p accept"]).setups.shortcuts, { pa: "p accept" });
  assert.deepEqual(shortcuts([`${SLASH} Dh`, "warp dungeon_hub"]).setups.shortcuts, { dh: "warp dungeon_hub" });
});

test("shortcut commands are cleaned like sanitizeCommand", () => {
  const clean = (command: string) => shortcuts(["a", command]).setups.shortcuts?.a;
  assert.equal(clean(`${SLASH}warp hub`), "warp hub");
  assert.equal(clean(` ${SLASH}${SLASH} ${SLASH}warp hub  `), "warp hub");
  assert.equal(clean(`${SECTION}a${SLASH}warp ${SECTION}lhub${SECTION}r`), "warp hub");
  assert.equal(clean(`warp hub${SECTION}`), "warp hub");
  assert.equal(clean(`warp${NEWLINE}${BELL} hub${NEXT_LINE}`), "warp hub");
  assert.equal(clean(`${SECTION}${NEWLINE}warp hub`), "warp hub");
  assert.equal(clean(`${NO_BREAK_SPACE}${IDEOGRAPHIC_SPACE}warp hub${IDEOGRAPHIC_SPACE}`), "warp hub");
  assert.equal(clean(`ac ${SECTION}${GRIN}hello ${GRIN}`), `ac hello ${GRIN}`);
  assert.equal(clean(`ac hi${HIGH_SURROGATE}`), "ac hi");
  assert.equal(clean(`pc a${SLASH}b ${SLASH}c`), `pc a${SLASH}b ${SLASH}c`);
});

test("shortcuts that cannot be made valid are dropped", () => {
  const built = shortcuts(
    ["two words", "x"], ["", "x"], [SLASH, "x"], [SLASH.repeat(2) + "x", "x"], ["ä", "x"], ["a.b", "x"], ["gsm", "config"],
    [`${SLASH}GSM`, "config"], ["empty", ""], ["slashes", ` ${SLASH}${SLASH} `], ["codes", `${SECTION}a${SECTION}b`],
    ["long", "x".repeat(MAX_COMMAND_LENGTH + 1)], ["ok", "x".repeat(MAX_COMMAND_LENGTH)],
  );
  assert.deepEqual(Object.keys(built.setups.shortcuts ?? {}), ["ok"]);
  assert.deepEqual(built.summary, [{ id: "shortcuts", kept: 1, dropped: 12 }]);
});

test("shortcut values of the wrong type are dropped", () => {
  const built = buildSetups({ shortcuts: [{ alias: 5, command: "x" }, { alias: "a", command: null }] as never });
  assert.deepEqual(built, { setups: {}, summary: [{ id: "shortcuts", kept: 0, dropped: 2 }] });
});

test("the first of duplicate shortcut aliases wins", () => {
  const built = shortcuts(["pa", "p accept"], [`${SLASH}PA`, "party all"], [" pa ", "p leave"], ["pl", "p leave"]);
  assert.deepEqual(built.setups.shortcuts, { pa: "p accept", pl: "p leave" });
  assert.deepEqual(built.summary, [{ id: "shortcuts", kept: 2, dropped: 2 }]);
});

test("an alias named like a gsm default shortcut is kept", () => {
  assert.deepEqual(shortcuts(["dh", `${SLASH}warp dungeon_hub`], ["f7", "joininstance catacombs_floor_seven"]).setups.shortcuts, {
    dh: "warp dungeon_hub", f7: "joininstance catacombs_floor_seven",
  });
});

test("an alias named like an object builtin survives into the share json", () => {
  const built = shortcuts(["__proto__", "p accept"], ["constructor", "p leave"]);
  assert.equal(shareJson({}, built.setups), JSON.stringify({ v: 1, config: { _defaults: 1 }, setups: { shortcuts: { ["__proto__"]: "p accept", constructor: "p leave" } } }));
  assert.ok(shareJson({}, built.setups).includes('"__proto__":"p accept"'));
});

test("hotkeys become a hotkeys list with no islands", () => {
  const built = hotkeys(["key.keyboard.g", `${SLASH}pets`], ["key.mouse.4", "wardrobe"], ["key.keyboard.keypad.7", "ec"]);
  assert.deepEqual(built.setups.hotkeys, {
    hotkeys: [
      { key: "key.keyboard.g", command: "pets", islands: [] },
      { key: "key.mouse.4", command: "wardrobe", islands: [] },
      { key: "key.keyboard.keypad.7", command: "ec", islands: [] },
    ],
  });
  assert.deepEqual(built.summary, [{ id: "hotkeys", kept: 3, dropped: 0 }]);
});

test("hotkey keys and commands are normalised", () => {
  assert.deepEqual(hotkeys([" KEY.Keyboard.F6 ", ` ${SLASH}${SECTION}aequipment `]).setups.hotkeys?.hotkeys, [
    { key: "key.keyboard.f6", command: "equipment", islands: [] },
  ]);
});

test("every key name both game versions know is accepted", () => {
  const names = [
    "key.keyboard.0", "key.keyboard.z", "key.keyboard.f1", "key.keyboard.f24", "key.keyboard.keypad.0", "key.keyboard.keypad.subtract",
    "key.keyboard.num.lock", "key.keyboard.grave.accent", "key.keyboard.left.shift", "key.keyboard.right.win", "key.keyboard.page.down",
    "key.keyboard.print.screen", "key.keyboard.world.2", "key.keyboard.space", "key.mouse.left", "key.mouse.middle", "key.mouse.8",
  ];
  assert.deepEqual(hotkeys(...names.map((name): [string, string] => [name, "pets"])).setups.hotkeys?.hotkeys.map((h) => h.key), names);
});

test("hotkeys with an unusable key are dropped", () => {
  const built = hotkeys(
    ["", "pets"], ["key.keyboard.unknown", "pets"], ["key.keyboard.65", "pets"], ["scancode.30", "pets"], ["key.keyboard.f25", "pets"],
    ["key.keyboard.volume.up", "pets"], ["key.mouse.9", "pets"], ["g", "pets"], ["key.keyboard.g", "pets"],
  );
  assert.deepEqual(built.setups.hotkeys?.hotkeys, [{ key: "key.keyboard.g", command: "pets", islands: [] }]);
  assert.deepEqual(built.summary, [{ id: "hotkeys", kept: 1, dropped: 8 }]);
});

test("hotkeys with an unusable command are dropped", () => {
  const built = hotkeys(
    ["key.keyboard.g", ""], ["key.keyboard.h", SLASH], ["key.keyboard.j", "x".repeat(MAX_COMMAND_LENGTH + 1)],
    ["key.keyboard.k", "x".repeat(MAX_COMMAND_LENGTH)],
  );
  assert.deepEqual(built.setups.hotkeys?.hotkeys.map((h) => h.key), ["key.keyboard.k"]);
  assert.deepEqual(built.summary, [{ id: "hotkeys", kept: 1, dropped: 3 }]);
});

test("a repeated hotkey is dropped, one key with two commands is kept", () => {
  const built = hotkeys(["key.keyboard.g", "pets"], ["KEY.KEYBOARD.G", `${SLASH}pets`], ["key.keyboard.g", "wardrobe"]);
  assert.deepEqual(built.setups.hotkeys?.hotkeys.map((h) => h.command), ["pets", "wardrobe"]);
  assert.deepEqual(built.summary, [{ id: "hotkeys", kept: 2, dropped: 1 }]);
});

test("inventory buttons become a buttons list", () => {
  const built = buttons(
    { x: -20, y: 4, anchor: "BOTTOM_RIGHT", icon: "minecraft:ender_chest", command: `${SLASH}ec` },
    { x: 2, y: -18, command: "pets" },
  );
  assert.deepEqual(built.setups["inventory-buttons"], {
    buttons: [
      { x: -20, y: 4, anchor: "BOTTOM_RIGHT", icon: "minecraft:ender_chest", command: "ec" },
      { x: 2, y: -18, anchor: "TOP_LEFT", icon: "barrier", command: "pets" },
    ],
  });
  assert.deepEqual(built.summary, [{ id: "inventory-buttons", kept: 2, dropped: 0 }]);
});

test("button commands are cleaned like cleanCommand", () => {
  const clean = (command: string) => buttons({ x: 0, y: 0, command }).setups["inventory-buttons"]?.buttons[0]?.command;
  assert.equal(clean(`  ${SLASH}${SLASH} warp hub ${NEWLINE}`), "warp hub");
  assert.equal(clean(`${SLASH} ${SLASH}warp hub`), "warp hub");
  assert.equal(clean(`warp${BELL} hub${HIGH_SURROGATE}`), "warp hub");
  assert.equal(clean(`ac ${SECTION}ahello`), `ac ${SECTION}ahello`);
  assert.equal(clean("x".repeat(255)), "x".repeat(255));
});

test("buttons gsm would never run are dropped", () => {
  const built = buttons(
    { x: 0, y: 0, command: "" }, { x: 0, y: 0, command: ` ${SLASH}${TAB}` }, { x: 0, y: 0, command: "x".repeat(256) },
    { x: 0, y: 0, command: "x".repeat(300) }, { x: 0, y: 0, command: `warp${LINE_SEPARATOR}hub` },
    { x: 0, y: 0, command: `${SECTION}a${SECTION}b` }, { x: 0, y: 0, command: `${SECTION}a`.repeat(100) + "x".repeat(60) },
    { x: Number.NaN, y: 0, command: "pets" }, { x: 0, y: Number.POSITIVE_INFINITY, command: "pets" },
    { x: 0, y: 0, anchor: "MIDDLE" as never, command: "pets" }, { x: "4" as never, y: 0, command: "pets" },
    { x: 0, y: 0, command: `${SECTION}a` + "x".repeat(254) },
  );
  assert.deepEqual(built.setups["inventory-buttons"]?.buttons.map((b) => b.command.length), [256]);
  assert.deepEqual(built.summary, [{ id: "inventory-buttons", kept: 1, dropped: 11 }]);
});

test("button icons are cleaned like cleanIcon and fall back to barrier", () => {
  const icon = (raw: string | undefined) => buttons({ x: 0, y: 0, icon: raw, command: "pets" }).setups["inventory-buttons"]?.buttons[0]?.icon;
  assert.equal(icon(" Diamond_Sword "), "diamond_sword");
  assert.equal(icon("MINECRAFT:PLAYER_HEAD"), "minecraft:player_head");
  assert.equal(icon(undefined), "barrier");
  assert.equal(icon(""), "barrier");
  assert.equal(icon("   "), "barrier");
  assert.equal(icon("skull:eyJ0ZXh0dXJlcyI6e319"), "barrier");
  assert.equal(icon("firmament:aspect_of_the_end"), "barrier");
  assert.equal(icon("diamond sword"), "barrier");
  assert.equal(icon("minecraft:"), "barrier");
});

test("button offsets are whole and stay within 4096", () => {
  const built = buttons({ x: 10.6, y: -3.2, command: "a" }, { x: 9000, y: -9000, command: "b" }, { x: -0.2, y: 4096, command: "c" });
  assert.deepEqual(built.setups["inventory-buttons"]?.buttons.map((b) => [b.x, b.y]), [[11, -3], [4096, -4096], [0, 4096]]);
});

test("at most 64 buttons are kept", () => {
  const many = Array.from({ length: 70 }, (_, index): PortableInventoryButton => ({ x: index * 20, y: 0, command: `warp ${index}` }));
  const built = buttons({ x: 0, y: 0, command: "" }, ...many);
  const kept = built.setups["inventory-buttons"]?.buttons ?? [];
  assert.equal(kept.length, 64);
  assert.equal(kept[0].command, "warp 0");
  assert.equal(kept[63].command, "warp 63");
  assert.deepEqual(built.summary, [{ id: "inventory-buttons", kept: 64, dropped: 7 }]);
});

test("a repeated button is dropped", () => {
  const built = buttons(
    { x: 4, y: 4, icon: "chest", command: "storage" }, { x: 4, y: 4, anchor: "TOP_LEFT", icon: " CHEST", command: `${SLASH}storage` },
    { x: 4, y: 4, icon: "chest", command: "ec" },
  );
  assert.deepEqual(built.setups["inventory-buttons"]?.buttons.map((b) => b.command), ["storage", "ec"]);
  assert.deepEqual(built.summary, [{ id: "inventory-buttons", kept: 2, dropped: 1 }]);
});

test("waypoint groups become a groups list keyed by locraw mode", () => {
  const built = groups({
    name: "Gemstones", island: "Crystal Hollows", color: 0x55ffff, ordered: true, enabled: false,
    waypoints: [{ x: 512, y: 64, z: 513, name: "Ruby" }, { x: 600, y: 70, z: 601 }],
  });
  assert.deepEqual(built.setups["waypoint-groups"], {
    groups: [{
      name: "Gemstones", island: "crystal_hollows", enabled: false, color: 0xff55ffff | 0,
      waypoints: [{ x: 512, y: 64, z: 513, name: "Ruby" }, { x: 600, y: 70, z: 601 }], ordered: true,
    }],
  });
  assert.deepEqual(built.summary, [{ id: "waypoint-groups", kept: 1, dropped: 0 }]);
});

test("waypoint group defaults match gsm", () => {
  assert.deepEqual(savedGroups(group()), [
    { name: "route", island: "hub", enabled: true, color: DEFAULT_COLOR, waypoints: [{ x: 1, y: 2, z: 3 }], ordered: false },
  ]);
});

test("group colors are opaque signed ints", () => {
  const color = (raw: number | undefined) => savedGroups(group({ color: raw }))[0].color;
  assert.equal(color(0xff0000), -65536);
  assert.equal(color(0x80112233), 0xff112233 | 0);
  assert.equal(color(0xff112233 | 0), 0xff112233 | 0);
  assert.equal(color(0), -16777216);
  assert.equal(color(undefined), DEFAULT_COLOR);
  assert.equal(color(1.5), DEFAULT_COLOR);
  assert.equal(color(Number.NaN), DEFAULT_COLOR);
  assert.equal(color(2 ** 32), DEFAULT_COLOR);
  assert.ok(savedGroups(group({ color: 0xffffffff }))[0].color >= -(2 ** 31));
});

test("group names are cleaned like cleanName", () => {
  const name = (raw: string) => savedGroups(group({ name: raw }))[0].name;
  assert.equal(name(`  ${SECTION}aRuby ${SECTION}lRoute${NEWLINE} `), "Ruby Route");
  assert.equal(name("n".repeat(40)), "n".repeat(32));
  assert.equal(name("a".repeat(31) + " b"), "a".repeat(31));
  assert.equal(name("a".repeat(31) + GRIN), "a".repeat(31));
  assert.equal(name(" ".repeat(50) + "x"), "x");
  assert.equal(name(""), "imported");
  assert.equal(name(`${SECTION}a ${TAB}`), "imported");
});

test("waypoint labels are cleaned like cleanLabel", () => {
  const label = (raw: string | undefined) => savedGroups(group({ waypoints: [{ ...point, name: raw }] }))[0].waypoints[0];
  assert.deepEqual(label(` ${SECTION}cRuby${BELL} 1 `), { ...point, name: "Ruby 1" });
  assert.deepEqual(label("l".repeat(60)), { ...point, name: "l".repeat(48) });
  assert.deepEqual(label("l".repeat(47) + GRIN), { ...point, name: "l".repeat(47) });
  assert.deepEqual(label(`Ruby${SECTION}`), { ...point, name: `Ruby${SECTION}` });
  assert.deepEqual(label(""), point);
  assert.deepEqual(label(`${TAB} `), point);
  assert.deepEqual(label(undefined), point);
});

test("waypoint coordinates are floored blocks inside the world", () => {
  const saved = savedGroups(group({
    waypoints: [
      { x: 1.9, y: 70.5, z: -0.5 }, { x: -30_000_000, y: -2048, z: 30_000_000 }, { x: 30_000_001, y: 0, z: 0 }, { x: 0, y: 2049, z: 0 },
      { x: 0, y: -2048.5, z: 0 }, { x: Number.NaN, y: 0, z: 0 }, { x: 0, y: 0, z: Number.POSITIVE_INFINITY }, { x: "1" as never, y: 0, z: 0 },
    ],
  }))[0].waypoints;
  assert.deepEqual(saved, [{ x: 1, y: 70, z: -1 }, { x: -30_000_000, y: -2048, z: 30_000_000 }]);
});

test("groups without a usable waypoint or island are dropped", () => {
  const built = groups(
    group({ name: "none", waypoints: [] }), group({ name: "bad", waypoints: [{ x: 0, y: 9999, z: 0 }] }), group({ name: "where", island: "" }),
    group({ name: "old", island: "combat_2" }), group({ name: "any", island: "ANY" }), group({ name: "kept" }),
  );
  assert.deepEqual(built.setups["waypoint-groups"]?.groups.map((g) => g.name), ["kept"]);
  assert.deepEqual(built.summary, [{ id: "waypoint-groups", kept: 1, dropped: 5 }]);
});

test("a group keeps its first 2000 waypoints", () => {
  const waypoints = Array.from({ length: 2005 }, (_, index): PortableWaypoint => ({ x: index, y: 64, z: 0 }));
  const saved = savedGroups(group({ waypoints: [{ x: 0, y: 5000, z: 0 }, ...waypoints] }))[0].waypoints;
  assert.equal(saved.length, 2000);
  assert.deepEqual(saved[1999], { x: 1999, y: 64, z: 0 });
});

test("groups sharing a name on one island get numbered, repeats are dropped", () => {
  const other = [{ x: 9, y: 9, z: 9 }];
  const built = groups(
    group({ name: "Route" }), group({ name: "route", waypoints: other }), group({ name: "ROUTE", color: 1 }), group({ name: "Route" }),
    group({ name: "Route", island: "Dwarven Mines" }), group({ name: "Route", island: "mining_3" }),
    group({ name: "Route", island: "Glacite Tunnels", waypoints: other }), group({ name: "route 2", waypoints: other }),
  );
  assert.deepEqual(built.setups["waypoint-groups"]?.groups.map((g) => [g.island, g.name]), [
    ["hub", "Route"], ["hub", "route 2"], ["hub", "ROUTE 3"], ["mining_3", "Route"], ["mining_3", "Route 2"], ["hub", "route 2 2"],
  ]);
  assert.deepEqual(built.summary, [{ id: "waypoint-groups", kept: 6, dropped: 2 }]);
});

test("islands resolve from locraw mode ids", () => {
  const modes = [
    "dynamic", "hub", "dark_auction", "farming_1", "foraging_1", "foraging_2", "foraging_3", "mining_1", "mining_2", "mining_3",
    "crystal_hollows", "mineshaft", "combat_1", "combat_3", "crimson_isle", "garden", "dungeon_hub", "dungeon", "kuudra", "rift",
    "fishing_1", "lotus_atoll", "winter", "safari",
  ];
  for (const mode of modes) assert.equal(resolveIslandMode(mode), mode, mode);
  assert.equal(resolveIslandMode(" MINING_3 "), "mining_3");
  assert.equal(resolveIslandMode("instanced"), "kuudra");
});

test("islands resolve from hypixel names and area names", () => {
  const names: [string, string][] = [
    ["Crystal Hollows", "crystal_hollows"], ["Dwarven Mines", "mining_3"], ["Glacite Tunnels", "mining_3"], ["Glacite Mineshafts", "mineshaft"],
    ["Private Island", "dynamic"], ["Your Island", "dynamic"], ["The Farming Islands", "farming_1"], ["The Park", "foraging_1"],
    ["Spider's Den", "combat_1"], [`Spider${String.fromCharCode(0x2019)}s Den`, "combat_1"], ["The End", "combat_3"],
    ["Crimson Isle", "crimson_isle"], ["The Garden", "garden"], ["Dungeon Hub", "dungeon_hub"], ["Catacombs", "dungeon"],
    ["Dungeons", "dungeon"], ["Kuudra's Hollow", "kuudra"], ["The Rift", "rift"], ["Backwater Bayou", "fishing_1"], ["Galatea", "foraging_2"],
    ["Moonglade Marsh", "foraging_2"], ["Torrhus Canyon", "foraging_3"], ["Jerry's Workshop", "winter"], ["Critter Safari", "safari"],
    ["Lotus Atoll", "lotus_atoll"], ["Gold Mine", "mining_1"], ["Deep Caverns", "mining_2"], ["Dark Auction", "dark_auction"],
    ["Crystal Nucleus", "crystal_hollows"], ["Khazad-dûm", "crystal_hollows"], [`${SECTION}bcrystal  hollows `, "crystal_hollows"],
  ];
  for (const [name, mode] of names) assert.equal(resolveIslandMode(name), mode, name);
});

test("islands resolve from other mods enum names", () => {
  const names: [string, string][] = [
    ["CRYSTAL_HOLLOWS", "crystal_hollows"], ["GLACITE_TUNNELS", "mining_3"], ["SPIDERS_DEN", "combat_1"], ["THE_FARMING_ISLAND", "farming_1"],
    ["WINTER_ISLAND", "winter"], ["KUUDRAS_HOLLOW", "kuudra"], ["GLACITE_MINESHAFTS", "mineshaft"], ["THE_RIFT", "rift"],
    ["PRIVATE_ISLAND_GUEST", "dynamic"], ["GARDEN_GUEST", "garden"], ["GOLD_MINES", "mining_1"], ["SPIDER_DEN", "combat_1"],
    ["KUUDRA_ARENA", "kuudra"], ["THE_FARMING_ISLANDS", "farming_1"], ["WINTER", "winter"], ["SpiderDen", "combat_1"],
    ["FarmingIsland", "farming_1"], ["JerryWorkshop", "winter"], ["KuudraHollow", "kuudra"], ["TheGarden", "garden"],
    ["MoongladeMarsh", "foraging_2"], ["Home", "dynamic"], ["End", "combat_3"], ["Park", "foraging_1"], ["TheBarn", "farming_1"],
    ["JERRYS_WORKSHOP", "winter"], ["THE_CATACOMBS", "dungeon"],
  ];
  for (const [name, mode] of names) assert.equal(resolveIslandMode(name), mode, name);
});

test("unknown islands do not resolve", () => {
  for (const name of ["", " ", "atlantis", "unknown", "UNKNOWN", "NONE", "ANY", "combat_2", "Blazing Fortress", "_", "Singleplayer", "mining_4"]) {
    assert.equal(resolveIslandMode(name), undefined, name);
  }
});

test("sections merged from two sources keep their order and dedupe across them", () => {
  const first = { shortcuts: [{ alias: "pa", command: "p accept" }], hotkeys: [{ key: "key.keyboard.g", command: "pets" }] };
  const second = { shortcuts: [{ alias: "PA", command: "p all" }, { alias: "pl", command: "p leave" }], hotkeys: [{ key: "key.keyboard.g", command: "pets" }] };
  const built = buildSetups(mergePortable(first, second));
  assert.deepEqual(built.setups, {
    shortcuts: { pa: "p accept", pl: "p leave" },
    hotkeys: { hotkeys: [{ key: "key.keyboard.g", command: "pets", islands: [] }] },
  });
  assert.deepEqual(built.summary, [{ id: "shortcuts", kept: 2, dropped: 1 }, { id: "hotkeys", kept: 1, dropped: 1 }]);
});
