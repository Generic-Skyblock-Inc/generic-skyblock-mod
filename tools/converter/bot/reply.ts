import { gsmFeatures, type FileStatus } from "../convert/engine.ts";
import type { Outcome } from "../convert/run.ts";
import { windowText, type Window } from "../convert/screen.ts";
import { sources } from "../convert/sources/index.ts";

export type ReplyFile = { attachment: Buffer; name: string };
export type ReplyEmbed = { title: string; color: number; description: string; fields: { name: string; value: string }[] };
export type Reply = { content: string; embeds: ReplyEmbed[]; files: ReplyFile[] };

const CONTENT_LIMIT = 2000;
const FIELD_LIMIT = 1024;
const SHOWN_FILES = 12;
const SHOWN_FEATURES = 15;
const GREEN = 0x3ba55c;

const SETUP_NAMES: Record<string, string> = {
  shortcuts: "shortcuts",
  hotkeys: "hotkeys",
  "chat-tabs": "chat tabs",
  "inventory-buttons": "inventory buttons",
  "item-favourites": "item favourites",
  "waypoint-groups": "waypoint groups",
  "dungeon-waypoints": "dungeon waypoints",
  "secret-routes": "secret routes",
};

export const WHERE_FILES = sources.map((s) => `**${s.label}**: \`${s.where}\``).join("\n");

export const HOW_TO_LOAD = [
  "1. copy the share code",
  "2. in game run `/gsm config paste`, it reads the code from your clipboard",
  "**this replaces your whole gsm config**, features not in the code go back to default",
  "`/gsm config undo` puts your old config back",
].join("\n");

export function helpText(convertChannelId?: string): string {
  const where = convertChannelId ? `<#${convertChannelId}>` : "the convert channel";
  return [
    "## GSM Config Converter",
    `turns your settings from ${sources.map((s) => s.label).join(", ")} into a gsm config`,
    "",
    `drop your config files in ${where} or use \`/convert\``,
    "a zip of a mods config folder works too, up to 10 MB",
    "several mods are merged, a gsm feature is on when any of them had it on",
    "",
    "**Where the files are** (inside your `.minecraft` or instance folder)",
    WHERE_FILES,
    "",
    "**Loading it in game**",
    HOW_TO_LOAD,
  ].join("\n");
}

const cut = (text: string, max: number) => (text.length > max ? text.slice(0, max - 3) + "..." : text);
const plural = (n: number, word: string) => `${n} ${word}${n === 1 ? "" : "s"}`;

function fitLines(items: string[], max = FIELD_LIMIT): string {
  const out: string[] = [];
  let length = 0;
  for (let i = 0; i < items.length; i++) {
    const more = `and ${items.length - i} more`;
    const reserve = i < items.length - 1 ? more.length + 1 : 0;
    if (length + items[i].length + 1 + reserve > max) {
      out.push(more);
      break;
    }
    out.push(items[i]);
    length += items[i].length + 1;
  }
  return out.join("\n") || "none";
}

function statusLine(status: FileStatus): string {
  const name = cut(status.path, 80);
  if (!status.source) return `**${name}**: skipped, ${status.refused}`;
  return `**${name}**: ${status.source.label}${status.version ? ` (version ${cut(status.version, 30)})` : ""}`;
}

export function buildReply(outcome: Outcome, window: Window): Reply {
  const shown = outcome.statuses.slice(0, SHOWN_FILES).map(statusLine);
  if (outcome.statuses.length > SHOWN_FILES) shown.push(`and ${outcome.statuses.length - SHOWN_FILES} more files`);
  if (outcome.unrecognised) shown.push(`${plural(outcome.unrecognised, "other file")} in the zip belonged to no supported mod`);

  const result = outcome.result;
  if (!result || outcome.shareCode === undefined || outcome.configText === undefined) {
    const lines = [...shown, "", "nothing to convert, send one of these files", WHERE_FILES];
    return { content: cut(lines.join("\n"), CONTENT_LIMIT), embeds: [], files: [] };
  }

  const settingsPerFeature = new Map<string, number>();
  for (const applied of result.applied) {
    const [featureId, settingId] = applied.to.split(".", 2);
    settingsPerFeature.set(featureId, (settingsPerFeature.get(featureId) ?? 0) + (settingId ? 1 : 0));
  }
  const featureName = (id: string) => gsmFeatures.get(id)?.name ?? id;

  const summary = [`carried over **${plural(result.applied.length, "setting")}** into **${plural(settingsPerFeature.size, "gsm feature")}**`];
  const setups = result.setupSummary.filter((s) => s.kept > 0).map((s) => `${s.kept} ${SETUP_NAMES[s.id] ?? s.id}`);
  if (setups.length) summary.push(`also carried over ${setups.join(", ")}, these replace the ones you have in gsm`);
  if (result.problems.length) summary.push(`${plural(result.problems.length, "setting")} could not be used`);
  if (result.screenUsed) summary.push(`hud positions were placed for a ${windowText(window)} window, give yours with the \`screen\` option of \`/convert\``);

  const head = [...shown, "", ...summary].join("\n");
  const block = `\n**Share code**\n\`\`\`\n${outcome.shareCode}\n\`\`\``;
  const files: ReplyFile[] = [];
  let content: string;
  if (head.length + block.length <= CONTENT_LIMIT) content = head + block;
  else {
    content = cut(head, CONTENT_LIMIT - 80) + "\n**Share code** is in `gsm-share-code.txt`";
    files.push({ attachment: Buffer.from(outcome.shareCode + "\n"), name: "gsm-share-code.txt" });
  }
  files.push({ attachment: Buffer.from(outcome.configText), name: "config.json" });

  const features = [...settingsPerFeature.entries()].map(([id, count]) => {
    const on = result.config[id]?.enabled;
    const state = on === true ? " **on**" : on === false ? " off" : "";
    return `${featureName(id)}${state}${count ? `, ${plural(count, "setting")}` : ""}`;
  });
  const listed = features.slice(0, SHOWN_FEATURES);
  if (features.length > SHOWN_FEATURES) listed.push(`and ${features.length - SHOWN_FEATURES} more in config.json`);
  const fields = [{ name: `Converted Features (${features.length})`, value: fitLines(listed) }];
  if (result.problems.length) {
    fields.push({
      name: `Could Not Be Used (${result.problems.length})`,
      value: fitLines(result.problems.map((p) => `\`${cut(p.from, 60)}\` to ${featureName(p.to.split(".")[0])}: ${cut(p.reason, 80)}`)),
    });
  }
  if (result.unmapped.length) {
    const labels = new Map(sources.map((s) => [s.id, s.label]));
    fields.push({
      name: `No GSM Match (${result.unmapped.length})`,
      value: fitLines(result.unmapped.map((u) => `\`${cut(u.path, 70)}\` (${labels.get(u.mod) ?? u.mod})`)),
    });
  }
  const embed: ReplyEmbed = {
    title: "Load It in Game",
    color: GREEN,
    description: `${HOW_TO_LOAD}\n\`config.json\` is the same settings as a file`,
    fields,
  };
  return { content, embeds: [embed], files };
}
