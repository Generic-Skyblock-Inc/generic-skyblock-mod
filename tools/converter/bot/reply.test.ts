import { test } from "node:test";
import assert from "node:assert/strict";
import { gunzipSync } from "node:zlib";
import { convertUploads } from "../convert/run.ts";
import { DEFAULT_WINDOW } from "../convert/screen.ts";
import { sources } from "../convert/sources/index.ts";
import { convertRemoteFiles } from "./bot.ts";
import { buildReply, helpText, type Reply } from "./reply.ts";

const bytes = (value: unknown) => new TextEncoder().encode(typeof value === "string" ? value : JSON.stringify(value));
const FANCY = new RegExp("[\\u00b7\\u2013\\u2014\\u2026\\u2192\\u203a]");

function withinDiscordLimits(reply: Reply) {
  assert.ok(reply.content.length <= 2000, `content ${reply.content.length}`);
  for (const embed of reply.embeds) {
    let total = embed.title.length + embed.description.length;
    for (const field of embed.fields) {
      assert.ok(field.name.length <= 256 && field.value.length > 0 && field.value.length <= 1024, field.name);
      total += field.name.length + field.value.length;
    }
    assert.ok(total <= 6000, `embed ${total}`);
    assert.ok(embed.fields.length <= 25);
  }
  assert.ok(reply.files.length <= 10);
  assert.ok(!FANCY.test(reply.content + JSON.stringify(reply.embeds)), "fancy punctuation in the reply");
}

test("a small conversion puts the share code in the message", async () => {
  const outcome = await convertUploads([{ name: "odin-config.json", bytes: bytes([{ name: "Dungeon Map", enabled: true, settings: {} }]) }]);
  const reply = buildReply(outcome, DEFAULT_WINDOW);
  withinDiscordLimits(reply);
  const code = reply.content.match(/GSM1:[A-Za-z0-9+/=]+/)![0];
  assert.deepEqual(JSON.parse(gunzipSync(Buffer.from(code.slice(5), "base64")).toString()), { v: 1, config: { dungeon_map: { enabled: true }, _defaults: 1 } });
  assert.deepEqual(reply.files.map((f) => f.name), ["config.json"]);
  assert.match(reply.content, /odin-config\.json\*\*: Odin/);
});

test("a large conversion moves the share code to a file and stays inside the limits", async () => {
  const modules = Array.from({ length: 400 }, (_, i) => ({ name: `Made Up Module ${i} ${"x".repeat(60)}`, enabled: true, settings: { "Some Switch": true } }));
  const real = [
    { name: "Dungeon Map", enabled: true, settings: {} }, { name: "Puzzle Solvers", enabled: true, settings: { "Water Board Solver": true } },
    { name: "Terminal Solver", enabled: true, settings: {} }, { name: "Leap Menu", enabled: true, settings: {} },
  ];
  const outcome = await convertUploads([{ name: "odin-config.json", bytes: bytes([...real, ...modules]) }]);
  outcome.shareCode = "GSM1:" + "A".repeat(3000);
  const reply = buildReply(outcome, DEFAULT_WINDOW);
  withinDiscordLimits(reply);
  assert.deepEqual(reply.files.map((f) => f.name), ["gsm-share-code.txt", "config.json"]);
  assert.match(reply.embeds[0].fields.at(-1)!.value, /and \d+ more/);
});

test("nothing recognised lists where the files are", async () => {
  const reply = buildReply(await convertUploads([{ name: "a.json", bytes: bytes({ foo: 1 }) }]), DEFAULT_WINDOW);
  withinDiscordLimits(reply);
  assert.match(reply.content, /a\.json\*\*: skipped, couldnt tell/);
  assert.match(reply.content, /nothing to convert/);
  assert.equal(reply.files.length, 0);
  for (const source of sources) assert.ok(reply.content.includes(source.where), source.id);
});

test("carried over setups and the assumed window are mentioned", async () => {
  const outcome = await convertUploads([
    { name: "skyblocker.json", bytes: bytes({ version: 12, uiAndVisuals: {}, dungeons: {} }) },
    { name: "shortcuts.json", bytes: bytes({ commands: { "/ga": "/warp garden" }, commandArgs: {}, keyBindings: { "key.keyboard.f": "/pets" } }) },
  ]);
  outcome.result!.screenUsed = true;
  const reply = buildReply(outcome, { width: 2560, height: 1440, guiScale: 3 });
  withinDiscordLimits(reply);
  assert.match(reply.content, /1 shortcuts, 1 hotkeys/);
  assert.match(reply.content, /2560x1440 at gui scale 3/);
});

test("files that cannot be fetched are reported and the rest still converts", async () => {
  const files = [
    { name: "odin-config.json", size: 10, url: "ok" },
    { name: "gone.json", size: 10, url: "missing" },
    { name: "giant.zip", size: 50_000_000, url: "ok" },
  ];
  const reply = await convertRemoteFiles(files, DEFAULT_WINDOW, async (file) => {
    if (file.url === "missing") throw new Error("http 404");
    return bytes([{ name: "Dungeon Map", enabled: false, settings: {} }]);
  });
  withinDiscordLimits(reply);
  assert.match(reply.content, /gone\.json\*\*: skipped, could not read it \(http 404\)/);
  assert.match(reply.content, /giant\.zip\*\*: skipped, too big/);
  assert.match(reply.content, /GSM1:/);
});

test("help names every mod and stays inside one message", () => {
  const help = helpText("123");
  assert.ok(help.length <= 2000, String(help.length));
  assert.ok(!FANCY.test(help));
  for (const source of sources) assert.ok(help.includes(source.label), source.id);
});
