import { convert, readFiles, type FileStatus, type Result, type Screen, type Source, type UploadedFile } from "./engine.ts";
import { configFile, shareCode } from "./share.ts";
import { sources as allSources } from "./sources/index.ts";
import { isZip, unzip, ZipError, type ZipLimits } from "./zip.ts";

export const MAX_FILE_BYTES = 8 * 1024 * 1024;
export const MAX_ZIP_BYTES = 10 * 1024 * 1024;
export const ZIP_LIMITS: ZipLimits = { maxEntries: 800, maxEntryBytes: MAX_FILE_BYTES, maxTotalBytes: 32 * 1024 * 1024 };

const CONFIG_FILE = new RegExp("\\.(json|jsonc|json5)$", "i");
const ZIP_FILE = new RegExp("\\.zip$", "i");
const BACKUP_FOLDER = new RegExp("(^|/)(backups?|old|history|\\.trash)/", "i");

export type Upload = { name: string; bytes: Uint8Array };

export type Outcome = {
  statuses: FileStatus[];
  unrecognised: number;
  result?: Result;
  shareCode?: string;
  configText?: string;
};

export type RunOptions = { screen?: Screen; guiScale?: number; sources?: Source[] };

export function isAcceptedUpload(name: string): boolean {
  return CONFIG_FILE.test(name) || ZIP_FILE.test(name);
}

export async function convertUploads(uploads: Upload[], options: RunOptions = {}): Promise<Outcome> {
  const sources = options.sources ?? allSources;
  const decoder = new TextDecoder();
  const statuses: FileStatus[] = [];
  const direct: UploadedFile[] = [];
  const packed: UploadedFile[] = [];

  for (const upload of uploads) {
    if (!isZip(upload.bytes)) {
      if (upload.bytes.length > MAX_FILE_BYTES) statuses.push({ path: upload.name, refused: `too big, at most ${MAX_FILE_BYTES / (1024 * 1024)} MB` });
      else direct.push({ path: upload.name, text: decoder.decode(upload.bytes) });
      continue;
    }
    if (upload.bytes.length > MAX_ZIP_BYTES) {
      statuses.push({ path: upload.name, refused: "too big, at most 10 MB" });
      continue;
    }
    try {
      const wanted = (path: string) => CONFIG_FILE.test(path) && !BACKUP_FOLDER.test(path.replace(/\\/g, "/"));
      for (const entry of await unzip(upload.bytes, wanted, ZIP_LIMITS)) packed.push({ path: entry.path, text: decoder.decode(entry.bytes) });
    } catch (error) {
      if (!(error instanceof ZipError)) throw error;
      statuses.push({ path: upload.name, refused: error.message });
    }
  }

  const fromPacked = readFiles(sources, packed);
  const known = new Set(fromPacked.statuses.filter((s) => s.source).map((s) => s.path));
  const unrecognised = packed.length - known.size;
  const read = readFiles(sources, [...packed.filter((f) => known.has(f.path)), ...direct]);
  statuses.push(...read.statuses);
  if (!read.inputs.length) return { statuses, unrecognised };

  const result = convert(read.inputs, { screen: options.screen, guiScale: options.guiScale });
  return {
    statuses,
    unrecognised,
    result,
    shareCode: await shareCode(result.config, result.setups),
    configText: configFile(result.config),
  };
}
