import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { basename, resolve } from "node:path";
import { convertUploads } from "../convert/run.ts";
import { DEFAULT_WINDOW, parseWindow, screenOf, windowText } from "../convert/screen.ts";

const args = process.argv.slice(2);
const screenFlag = args.indexOf("--screen");
const window = screenFlag >= 0 ? parseWindow(args[screenFlag + 1] ?? "") : DEFAULT_WINDOW;
if (screenFlag >= 0) args.splice(screenFlag, 2);
const [outDir, ...paths] = args;
if (!outDir || !paths.length || !window) {
  console.error('usage: npm run convert -- <out folder> <config files or zips...> [--screen "1920x1080 gui 2"]');
  process.exit(2);
}

const uploads = paths.map((path) => ({ name: basename(path), bytes: new Uint8Array(readFileSync(path)) }));
const outcome = await convertUploads(uploads, { screen: screenOf(window), guiScale: window.guiScale });
for (const status of outcome.statuses) {
  console.log(status.source ? `${status.path}: ${status.source.label}${status.version ? ` ${status.version}` : ""}` : `${status.path}: skipped, ${status.refused}`);
}
if (outcome.unrecognised) console.log(`${outcome.unrecognised} zip entries belonged to no supported mod`);
const result = outcome.result;
if (!result) {
  console.error("nothing to convert");
  process.exit(1);
}

const target = resolve(outDir);
mkdirSync(target, { recursive: true });
const label = [...new Set(outcome.statuses.flatMap((s) => (s.source ? [s.source.id] : [])))].join("-");
writeFileSync(resolve(target, `${label}.json`), outcome.configText!);
writeFileSync(resolve(target, `${label}.txt`), outcome.shareCode + "\n");
writeFileSync(resolve(target, `${label}.unmapped.log`), result.unmapped.map((u) => `${u.mod} ${u.path}`).join("\n") + "\n");

const features = Object.keys(result.config).length;
console.log(`${result.applied.length} settings into ${features} features, ${result.problems.length} problems, ${result.unmapped.length} switches with no match`);
for (const setup of result.setupSummary) console.log(`setup ${setup.id}: ${setup.kept} kept, ${setup.dropped} dropped`);
for (const problem of result.problems) console.log(`problem ${problem.mod} ${problem.from} -> ${problem.to}: ${problem.reason}`);
if (result.screenUsed) console.log(`hud positions placed for ${windowText(window)}`);
console.log(`wrote ${label}.json and ${label}.txt to ${target}`);
