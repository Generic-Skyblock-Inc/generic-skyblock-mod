import { test } from "node:test";
import assert from "node:assert/strict";
import { gunzipSync } from "node:zlib";
import {
  as, convert, defaultWith, gsmFeatures, hudText, PEST_SECTIONS, readFiles, ruleTarget, sectionRules, type Result, type Rule, type Source,
} from "./engine.ts";
import { sources } from "./sources/index.ts";
import { odin } from "./sources/odin.ts";
import { skyblocker } from "./sources/skyblocker.ts";
import { skyhanni } from "./sources/skyhanni.ts";
import { configFile, shareCode } from "./share.ts";
import { convertWith } from "./testing.ts";

for (const source of sources) {
  test(`${source.id}: every rule points at a gsm feature or setting`, () => {
    const bad: string[] = [];
    for (const rule of source.rules) {
      const { featureId, settingId, entry } = ruleTarget(rule.to);
      const feature = gsmFeatures.get(featureId);
      const setting = feature?.settings.find((s) => s.id === settingId);
      if (!feature) bad.push(`${rule.from} -> ${rule.to}: no feature`);
      else if (settingId && !setting) bad.push(`${rule.from} -> ${rule.to}: no setting`);
      else if (setting?.local) bad.push(`${rule.from} -> ${rule.to}: local setting`);
      else if (entry && !setting?.options?.includes(entry)) bad.push(`${rule.from} -> ${rule.to}: no entry`);
      else if (!settingId && !feature.toggleable) bad.push(`${rule.from} -> ${rule.to}: feature cannot be switched`);
    }
    assert.deepEqual(bad, []);
  });
}

test("sources have distinct ids and say where their file is", () => {
  assert.equal(new Set(sources.map((s) => s.id)).size, sources.length);
  for (const source of sources) assert.ok(source.label && source.where, source.id);
});

test("a plain rule never switches off what a combined rule for the same target has on", () => {
  const plain: Rule = { from: "off", to: "system_info_hud.show_fps" };
  const combined: Rule = { from: "on", to: "system_info_hud.show_fps", merge: "combine" };
  for (const rules of [[plain, combined], [combined, plain]]) {
    assert.equal(convertRules(rules, { on: true, off: false }).config.system_info_hud.show_fps, true);
  }
});

function convertRules(rules: Rule[], values: Record<string, unknown>): Result {
  const source: Source = { id: "skyblocker", label: "test", where: "test", read: () => undefined, rules };
  return convert([{ source, values: new Map(Object.entries(values)) }]);
}

test("combined rules keep a switch on when any rule turns it on and join their lists", () => {
  const rules: Rule[] = [
    { from: "hud", to: "slayer.quest_tracker", merge: "combine" },
    { from: "alerts", to: "slayer.quest_tracker", merge: "combine" },
    { from: "hud", to: "slayer.chat_messages[Kill Time]" },
    { from: "alerts", to: "slayer.chat_messages[Kill Time]" },
    { from: "splits", to: "run_timer.lines", as: as.ifTrue(["Splits"]), merge: "combine" },
    { from: "clock", to: "run_timer.lines", as: as.ifTrue(["In Game Time", "Lag"]), merge: "combine" },
    { from: "lag", to: "run_timer.lines", as: as.whenOn(as.bool, ["Lag", "Solo 300"]), merge: "combine" },
    { from: "weight", to: "garden_info_hud.lines", as: defaultWith("garden_info_hud.lines", ["Farming Weight"]), merge: "combine" },
    { from: "level", to: "garden_info_hud.lines", as: defaultWith("garden_info_hud.lines", ["Garden Level"]), merge: "combine" },
  ];
  const c = convertRules(rules, { hud: true, alerts: false, splits: true, clock: true, lag: true, weight: true, level: true }).config;
  assert.equal(c.slayer.quest_tracker, true);
  assert.equal((c.slayer.chat_messages as string[]).includes("Kill Time"), false);
  assert.deepEqual(c.run_timer.lines, ["Splits", "In Game Time", "Lag", "Solo 300"]);
  const gardenLines = c.garden_info_hud.lines as string[];
  assert.equal(new Set(gardenLines).size, gardenLines.length);
  for (const line of ["Visitors", "Farming Weight", "Garden Level"]) assert.ok(gardenLines.includes(line), line);

  const off = convertRules(rules, { hud: false, alerts: false, splits: false, lag: false, weight: false }).config;
  assert.equal(off.slayer.quest_tracker, false);
  assert.equal(off.run_timer, undefined);
  assert.equal(off.garden_info_hud, undefined);
});

test("section switches turn a merged feature on with only the imported sections", () => {
  const rules = [
    ...sectionRules(PEST_SECTIONS, "highlighter", ["show[Highlight Pests]"]),
    ...sectionRules(PEST_SECTIONS, "tracker", ["show[Pests HUD]", "alerts[Pest Spawn]"]),
  ];
  const listed = (pests: Record<string, unknown>, target: string) => {
    const { settingId, entry } = ruleTarget(`pests.${target}`);
    return (pests[settingId!] as string[]).includes(entry!);
  };
  const one = convertRules(rules, { highlighter: true, tracker: false }).config.pests;
  assert.equal(one.enabled, true);
  for (const target of PEST_SECTIONS.switches) assert.equal(listed(one, target), target === "show[Highlight Pests]", target);

  const both = convertRules(rules, { highlighter: true, tracker: true }).config.pests;
  assert.deepEqual(
    PEST_SECTIONS.switches.filter((target) => listed(both, target)).sort(),
    ["alerts[Pest Spawn]", "show[Highlight Pests]", "show[Pests HUD]"],
  );

  const none = convertRules(rules, { highlighter: false, tracker: false }).config.pests;
  assert.equal(none.enabled, undefined);
  assert.equal(listed(none, "show[Highlight Pests]"), false);
  assert.equal(listed(none, "show[Vacuum Trail Waypoint]"), true);
});

test("parts of client tweaks switched on by different mods all stay on", () => {
  const noammFile = {
    path: "config/NoammAddons/config.json",
    text: JSON.stringify({ version: 1, config: [{ name: "Camera", enabled: true, configSettings: { "Disable Front Camera": true } }], hud: [] }),
  };
  const nofrillsFile = {
    path: "config/NoFrills/Configuration.json",
    text: JSON.stringify({ unfocusedTweaks: { enabled: true }, noFrontPerspective: { enabled: false }, noLoadingScreen: { enabled: false } }),
  };
  for (const files of [[noammFile, nofrillsFile], [nofrillsFile, noammFile]]) {
    const { inputs } = readFiles(sources, files);
    assert.deepEqual(inputs.map((input) => input.source.id).sort(), ["noamm", "nofrills"]);
    const tweaks = convert(inputs).config.client_tweaks;
    assert.equal(tweaks.enabled, true);
    assert.equal(tweaks.camera, true);
    assert.equal(tweaks.unfocused, true);
    assert.equal(tweaks.skip_loading_screens, false);
  }
});

const odinConfig = JSON.stringify([
  {
    name: "Puzzle Solvers", enabled: true,
    settings: { "Water Board Solver": false, "Tracer Color First": "#00FF00FF", "Blaze Solver Lines": 3, "Boulder Style": "OUTLINE" },
  },
  { name: "Simon Says", enabled: true, settings: { "First Color": "#55FF557F", "Block Wrong Clicks": true } },
  { name: "Arrow Align", enabled: false, settings: {} },
  { name: "Dungeon Map", enabled: false, settings: { "Room Text": "ROOM_SECRETS" } },
  { name: "Wardrobe Keybinds", enabled: true, settings: { "Next Page": "key.keyboard.right" } },
  { name: "Mage Beam", enabled: true, settings: { "Duration": 40 } },
  { name: "Something New", enabled: true, settings: {} },
]);

test("odin config converts", () => {
  const result = convertWith(odin, { "odin-config.json": odinConfig });
  const c = result.config;
  assert.equal(c.dungeon_puzzles.enabled, true);
  assert.deepEqual(c.dungeon_puzzles.solvers, [
    "Teleport Maze", "Creeper Beams", "Boulder", "Ice Fill", "Blaze", "Tic Tac Toe", "Ice Path", "Three Weirdos", "Quiz",
  ]);
  assert.equal(c.dungeon_puzzles.do_now_color, undefined); // the water board solver is off
  assert.equal(c.dungeon_puzzles.blaze_count, 3);
  assert.equal(c.dungeon_puzzles.filled_boxes, false);
  assert.equal(c.device_solvers.enabled, true); // simon on, arrow align off: any on wins
  assert.deepEqual(c.device_solvers.solvers, ["Simon Says", "Arrows Device", "Lights On"]);
  assert.equal(c.device_solvers.next_color, 0x7f55ff55 | 0);
  assert.equal(c.dungeon_map.enabled, false);
  assert.equal(c.dungeon_map.room_text, "secrets");
  assert.equal(c.wardrobe_keybinds.next_page, "key.keyboard.right");
  assert.equal(c.mage_beam.duration_ms, 2000);
  assert.deepEqual(result.problems, []);
  assert.ok(result.unmapped.some((u) => u.path === "something new"));
});

test("share code is what the mod reads", async () => {
  const code = await shareCode({ dungeon_map: { enabled: false } });
  assert.match(code, /^GSM1:/);
  const json = JSON.parse(gunzipSync(Buffer.from(code.slice(5), "base64")).toString("utf8"));
  assert.deepEqual(json, { v: 1, config: { dungeon_map: { enabled: false }, _defaults: 1 } });
  assert.deepEqual(JSON.parse(configFile({ dungeon_map: { enabled: false } })), { dungeon_map: { enabled: false }, _defaults: 1 });
});

test("other files are refused with a reason", () => {
  const refusal = (text: string) => readFiles(sources, [{ path: "a.json", text }]).statuses[0].refused;
  assert.match(refusal("nope")!, /not json/);
  assert.match(refusal(JSON.stringify({ dungeon_map: { enabled: true } }))!, /already a gsm config/);
  assert.match(refusal(JSON.stringify({ foo: 1 }))!, /couldnt tell/);
});

test("files of one mod merge and a later file wins", () => {
  const first = JSON.stringify([{ name: "Dungeon Map", enabled: true, settings: {} }]);
  const second = JSON.stringify([{ name: "Dungeon Map", enabled: false, settings: {} }]);
  const { statuses, inputs } = readFiles(sources, [{ path: "a.json", text: first }, { path: "b.json", text: second }]);
  assert.deepEqual(statuses.map((s) => s.source?.id), ["odin", "odin"]);
  assert.equal(inputs.length, 1);
  assert.equal(convert(inputs).config.dungeon_map.enabled, false);
});

test("comments and trailing commas are read", () => {
  const text = '// odin\n[{ "name": "Dungeon Map", /* on */ "enabled": true, "settings": { "url": "http://x//y", }, },]';
  const { statuses } = readFiles(sources, [{ path: "a.jsonc", text }]);
  assert.equal(statuses[0].source?.id, "odin");
});

test("odin hud positions carry over", () => {
  const result = convertWith(odin, { "odin-config.json": [
    { name: "Dungeon Map", enabled: true, settings: { "Dungeon Map": { x: 12, y: 30, scale: 1.5, enabled: true, scaled: true } } },
    // Odin's release (0.4.1) writes no "scaled" flag: GUI units all the same
    { name: "Puzzle HUD", enabled: true, settings: { "Puzzle HUD": { x: 500, y: 300, scale: 1, enabled: true } } },
    { name: "Puzzle Solvers", enabled: true, settings: { "Quiz Timer Hud": { x: 0, y: 40, scale: 5, enabled: false, scaled: true } } },
    // never moved (Odin's default): gsm keeps its own placement
    { name: "Blessing Display", enabled: true, settings: { "Blessing Display": { x: 10, y: 10, scale: 1, enabled: true } } },
    // the release's name for the dev branch's "Inactive Waypoints"
    { name: "Terminals Status", enabled: true, settings: { "Term Info": { x: 0, y: 72, scale: 2.5, enabled: true } } },
  ] });
  assert.deepEqual(result.config.dungeon_map.map_hud, { x: 12, y: 30, scale: 1.5 });
  assert.deepEqual(result.config.dungeon_puzzles.quiz_timer_hud, { y: 40, scale: 3 }); // odin goes to 5, gsm to 3
  assert.equal(result.config.dungeon_puzzles.quiz_timer, false);
  assert.deepEqual(result.config.puzzle_timers.puzzle_hud, { x: 500, y: 300 });
  assert.equal(result.config.blessings_hud?.hud, undefined);
  assert.deepEqual(result.config.terminal_progress.terminal_progress, { y: 72, scale: 2.5 });
  assert.equal(result.config.terminal_progress.inactive_waypoints, true);
  assert.deepEqual(result.problems, []);
});

test("skyhanni hud positions carry over, negative = from the right or bottom", () => {
  const position = (x: number, y: number, scale = 1, ignoreCustomScale = false) =>
    ({ x, y, scale, centerX: false, centerY: true, ignoreCustomScale });
  const result = convertWith(skyhanni, { "config.json": {
    dungeon: { deathCounterPos: position(12, 14), showMilestonesDisplay: true, showMileStonesDisplayPos: position(10, 10) },
    garden: { cropMilestones: { progressDisplayPos: position(-400, -200, 2.5) } },
    gui: { globalScale: 1.2, customScoreboard: { position: position(-10, 80) }, mayorOverlay: { position: position(5, 6, 2, true) } },
    lastVersion: 1,
  } });
  const c = result.config;
  assert.deepEqual(c.custom_scoreboard.hud, { x: -10, y: 80, scale: 1.2, anchor: "TOP_RIGHT" });
  assert.deepEqual(c.crop_milestones.crop_milestone, { x: -400, y: -200, scale: 3, anchor: "BOTTOM_RIGHT" });
  assert.deepEqual(c.dungeon_teammates.death_hud, { x: 12, y: 14, scale: 1.2 });
  assert.deepEqual(c.run_timer, { enabled: true, lines: ["Class Milestone"] }); // still at SkyHanni's default: never moved
  assert.deepEqual(c.mayor.mayor_hud, { x: 5, y: 6 }); // ignoreCustomScale: scale 1
  assert.deepEqual(result.problems, []);
  assert.ok(!result.unmapped.some((u) => u.path.includes("center")));
  assert.equal(hudText(c.custom_scoreboard.hud), "x -10, y 80, top right, scale 1.2");
});

test("skyblocker hud positions carry over", () => {
  const result = convertWith(skyblocker, { "skyblocker.json": {
    uiAndVisuals: {},
    dungeons: {
      dungeonMap: { mapX: 2, mapY: 4, mapScaling: 1.25 },
      dungeonScore: { scoreX: 29, scoreY: 134, scoreScaling: 0.25 },
    },
  } });
  assert.deepEqual(result.config.dungeon_map.map_hud, { x: 2, y: 4, scale: 1.18 });
  assert.deepEqual(result.config.dungeon_score.position, { x: 29, y: 134, scale: 0.5 }); // gsm's smallest scale
  assert.deepEqual(result.problems, []);
});
