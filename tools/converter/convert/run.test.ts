import { test } from "node:test";
import assert from "node:assert/strict";
import { deflateRawSync } from "node:zlib";
import { convertUploads, MAX_FILE_BYTES, ZIP_LIMITS } from "./run.ts";
import { unzip, ZipError } from "./zip.ts";

type Packed = { path: string; text: string; stored?: boolean; claimedSize?: number };

function zipOf(entries: Packed[]): Uint8Array {
  const encoder = new TextEncoder();
  const locals: Uint8Array[] = [];
  const centrals: Uint8Array[] = [];
  let offset = 0;
  for (const entry of entries) {
    const name = encoder.encode(entry.path);
    const raw = encoder.encode(entry.text);
    const data = entry.stored ? raw : new Uint8Array(deflateRawSync(raw));
    const size = entry.claimedSize ?? raw.length;
    const local = new Uint8Array(30 + name.length + data.length);
    const localView = new DataView(local.buffer);
    localView.setUint32(0, 0x04034b50, true);
    localView.setUint16(8, entry.stored ? 0 : 8, true);
    localView.setUint32(18, data.length, true);
    localView.setUint32(22, size, true);
    localView.setUint16(26, name.length, true);
    local.set(name, 30);
    local.set(data, 30 + name.length);
    const central = new Uint8Array(46 + name.length);
    const centralView = new DataView(central.buffer);
    centralView.setUint32(0, 0x02014b50, true);
    centralView.setUint16(10, entry.stored ? 0 : 8, true);
    centralView.setUint32(20, data.length, true);
    centralView.setUint32(24, size, true);
    centralView.setUint16(28, name.length, true);
    centralView.setUint32(42, offset, true);
    central.set(name, 46);
    locals.push(local);
    centrals.push(central);
    offset += local.length;
  }
  const centralSize = centrals.reduce((n, c) => n + c.length, 0);
  const end = new Uint8Array(22);
  const endView = new DataView(end.buffer);
  endView.setUint32(0, 0x06054b50, true);
  endView.setUint16(8, entries.length, true);
  endView.setUint16(10, entries.length, true);
  endView.setUint32(12, centralSize, true);
  endView.setUint32(16, offset, true);
  const out = new Uint8Array(offset + centralSize + 22);
  let at = 0;
  for (const part of [...locals, ...centrals, end]) {
    out.set(part, at);
    at += part.length;
  }
  return out;
}

const bytes = (value: unknown) => new TextEncoder().encode(typeof value === "string" ? value : JSON.stringify(value));
const odinConfig = [{ name: "Dungeon Map", enabled: true, settings: {} }];
const skyblockerConfig = { version: 12, uiAndVisuals: {}, dungeons: { dungeonMap: { enableMap: false } } };

test("a zip of a config folder is read, stored and deflated entries alike", async () => {
  const zip = zipOf([
    { path: "config/odin/odin-config.json", text: JSON.stringify(odinConfig) },
    { path: "config/skyblocker.json", text: JSON.stringify(skyblockerConfig), stored: true },
    { path: "config/sodium-options.json", text: JSON.stringify({ quality: {} }) },
    { path: "config/odin/backup/odin-config.json", text: JSON.stringify([{ name: "Dungeon Map", enabled: false, settings: {} }]) },
    { path: "config/readme.txt", text: "not json" },
  ]);
  const outcome = await convertUploads([{ name: "config.zip", bytes: zip }]);
  assert.deepEqual(outcome.statuses.map((s) => s.source?.id).sort(), ["odin", "skyblocker"]);
  assert.equal(outcome.unrecognised, 1);
  assert.equal(outcome.result!.config.dungeon_map.enabled, true);
  assert.match(outcome.shareCode!, /^GSM1:/);
});

test("a file sent next to a zip wins over the same mod inside it", async () => {
  const zip = zipOf([{ path: "odin/odin-config.json", text: JSON.stringify(odinConfig) }]);
  const direct = bytes([{ name: "Dungeon Map", enabled: false, settings: {} }]);
  const outcome = await convertUploads([{ name: "odin-config.json", bytes: direct }, { name: "config.zip", bytes: zip }]);
  assert.equal(outcome.result!.config.dungeon_map.enabled, false);
});

test("oversized and unreadable uploads are refused with a reason", async () => {
  const big = await convertUploads([{ name: "huge.json", bytes: new Uint8Array(MAX_FILE_BYTES + 1) }]);
  assert.match(big.statuses[0].refused!, /too big/);
  assert.equal(big.result, undefined);

  const junk = await convertUploads([{ name: "notes.json", bytes: bytes("hello") }]);
  assert.match(junk.statuses[0].refused!, /not json/);

  const broken = zipOf([{ path: "odin/odin-config.json", text: JSON.stringify(odinConfig) }]).slice(0, 40);
  const damaged = await convertUploads([{ name: "config.zip", bytes: new Uint8Array([0x50, 0x4b, 3, 4, ...broken.slice(4)]) }]);
  assert.match(damaged.statuses[0].refused!, /zip/);
});

test("zip limits hold", async () => {
  const lying = zipOf([{ path: "a.json", text: JSON.stringify(odinConfig), claimedSize: 4 }]);
  await assert.rejects(unzip(lying, () => true, ZIP_LIMITS), ZipError);

  const many = zipOf(Array.from({ length: 5 }, (_, i) => ({ path: `f${i}.json`, text: "{}" })));
  await assert.rejects(unzip(many, () => true, { ...ZIP_LIMITS, maxEntries: 4 }), /more than 4/);
  await assert.rejects(unzip(many, () => true, { ...ZIP_LIMITS, maxTotalBytes: 5 }), /too much data/);

  const oversized = zipOf([{ path: "a.json", text: "x".repeat(64) }, { path: "b.json", text: "{}" }]);
  const kept = await unzip(oversized, () => true, { ...ZIP_LIMITS, maxEntryBytes: 16 });
  assert.deepEqual(kept.map((e) => e.path), ["b.json"]);
});

test("setups travel in the share code and switch their feature on", async () => {
  const outcome = await convertUploads([
    { name: "skyblocker.json", bytes: bytes(skyblockerConfig) },
    { name: "shortcuts.json", bytes: bytes({ commands: { "/ga": "/warp garden" }, commandArgs: {}, keyBindings: {} }) },
  ]);
  const result = outcome.result!;
  assert.deepEqual(result.setups.shortcuts, { ga: "warp garden" });
  assert.deepEqual(result.setupSummary, [{ id: "shortcuts", kept: 1, dropped: 0 }]);
  assert.equal(result.config.command_aliases.enabled, true);
});
