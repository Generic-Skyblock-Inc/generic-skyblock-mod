import { convert, readFiles, type ConvertOptions, type Result, type Source } from "./engine.ts";

export function convertWith(source: Source, files: Record<string, unknown>, options: ConvertOptions = {}): Result {
  const uploaded = Object.entries(files).map(([path, json]) => ({ path, text: typeof json === "string" ? json : JSON.stringify(json) }));
  const { statuses, inputs } = readFiles([source], uploaded);
  const refused = statuses.filter((s) => !s.source).map((s) => `${s.path}: ${s.refused}`);
  if (refused.length) throw new Error(`${source.id} did not read ${refused.join(", ")}`);
  return convert(inputs, options);
}
