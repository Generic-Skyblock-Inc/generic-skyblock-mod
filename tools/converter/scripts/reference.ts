import { readFileSync, writeFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { gunzipSync, gzipSync } from "node:zlib";
import { convert, readFiles, type Screen, type UploadedFile } from "../convert/engine.ts";
import { sources } from "../convert/sources/index.ts";

type ReferenceCase = {
  kind: string;
  tag: string;
  sources: string[];
  files: UploadedFile[];
  screen: Screen;
  guiScale: number;
};

const here = dirname(fileURLToPath(import.meta.url));
const mod = resolve(process.env.GSM_MOD_DIR ?? resolve(here, "../../.."));
const folder = resolve(process.argv[2] ?? resolve(mod, "src/test/resources/configimport"));
const rulesFile = resolve(folder, "reference-rules.json");
const casesFile = resolve(folder, "reference-tests.jsonl.gz");

const rules = Object.fromEntries(
  sources.map((source) => [source.id, source.rules.map((rule) => (rule.merge ? [rule.from, rule.to, rule.merge] : [rule.from, rule.to]))]),
);
writeFileSync(rulesFile, JSON.stringify(rules));

function record(input: ReferenceCase): Record<string, unknown> {
  const { kind, tag, files, screen, guiScale } = input;
  const wanted = input.sources.map((id) => {
    const source = sources.find((s) => s.id === id);
    if (!source) throw new Error(`reference case names unknown source ${id}`);
    return source;
  });
  const { statuses, inputs } = readFiles(wanted, files);
  const result = convert(inputs, { screen, guiScale });
  const keys = ({ mod, from, to }: { mod: string; from: string; to: string }) => ({ mod, from, to });
  return {
    kind,
    tag,
    sources: input.sources,
    files,
    statuses: statuses.map((s) => ({ path: s.path, source: s.source?.id ?? null, version: s.version ?? null, refused: s.refused ?? null })),
    mods: inputs.map((i) => i.source.id),
    screen,
    guiScale,
    config: result.config,
    setups: result.setups,
    problems: result.problems.map(keys),
    unmapped: result.unmapped,
    applied: result.applied.map(keys),
  };
}

const cases = gunzipSync(readFileSync(casesFile)).toString("utf8").split("\n").filter((line) => line.trim() !== "");
const recorded = cases.map((line) => JSON.stringify(record(JSON.parse(line) as ReferenceCase)));
writeFileSync(casesFile, gzipSync(recorded.join("\n") + "\n"));

const ruleCount = Object.values(rules).reduce((sum, list) => sum + list.length, 0);
console.log(`wrote ${ruleCount} rules and ${recorded.length} cases to ${folder}`);
