import { Client, GatewayIntentBits, MessageFlags, type Attachment, type Message } from "discord.js";
import type { FileStatus } from "../convert/engine.ts";
import { convertUploads, isAcceptedUpload, MAX_ZIP_BYTES, type Upload } from "../convert/run.ts";
import { DEFAULT_WINDOW, parseWindow, screenOf, type Window } from "../convert/screen.ts";
import { buildReply, helpText, WHERE_FILES, type Reply } from "./reply.ts";

const ATTACHMENT_HOSTS = ["cdn.discordapp.com", "media.discordapp.net"];
const FETCH_TIMEOUT_MS = 10_000;
const MAX_UPLOADS = 10;
const FILE_OPTIONS = ["file1", "file2", "file3", "file4", "file5"];
const ATTACHMENT_OPTION = 11;
const STRING_OPTION = 3;

export type RemoteFile = { name: string; size: number; url: string };

export type BotOptions = {
  token: string;
  api?: string;
  convertChannelId: string;
  welcomeChannelId?: string;
  log?: (line: string) => void;
};

async function fetchAttachment(file: RemoteFile): Promise<Uint8Array> {
  const url = new URL(file.url);
  if (url.protocol !== "https:" || !ATTACHMENT_HOSTS.includes(url.hostname)) throw new Error("not a discord attachment");
  const response = await fetch(url, { signal: AbortSignal.timeout(FETCH_TIMEOUT_MS), redirect: "error" });
  if (!response.ok) throw new Error(`http ${response.status}`);
  const bytes = new Uint8Array(await response.arrayBuffer());
  if (bytes.length > MAX_ZIP_BYTES) throw new Error("too big, at most 10 MB");
  return bytes;
}

export async function convertRemoteFiles(
  files: RemoteFile[], window: Window, fetchFile: (file: RemoteFile) => Promise<Uint8Array> = fetchAttachment,
): Promise<Reply> {
  const failed: FileStatus[] = [];
  const uploads: Upload[] = [];
  for (const file of files.slice(0, MAX_UPLOADS)) {
    if (file.size > MAX_ZIP_BYTES) {
      failed.push({ path: file.name, refused: "too big, at most 10 MB" });
      continue;
    }
    try {
      uploads.push({ name: file.name, bytes: await fetchFile(file) });
    } catch (error) {
      failed.push({ path: file.name, refused: `could not read it (${(error as Error).message})` });
    }
  }
  if (files.length > MAX_UPLOADS) failed.push({ path: `${files.length - MAX_UPLOADS} more`, refused: `only the first ${MAX_UPLOADS} files are read` });
  const outcome = await convertUploads(uploads, { screen: screenOf(window), guiScale: window.guiScale });
  return buildReply({ ...outcome, statuses: [...failed, ...outcome.statuses] }, window);
}

export async function startConverterBot(options: BotOptions): Promise<Client> {
  const log = options.log ?? ((line: string) => console.log(`[gsm-converter] ${line}`));
  const client = new Client({
    intents: [GatewayIntentBits.Guilds, GatewayIntentBits.GuildMessages, GatewayIntentBits.MessageContent],
    ...(options.api ? { rest: { api: options.api } } : {}),
  });
  const remote = (attachment: Attachment): RemoteFile => ({ name: attachment.name, size: attachment.size, url: attachment.url });

  client.on("interactionCreate", async (interaction) => {
    if (!interaction.isChatInputCommand()) return;
    try {
      if (interaction.commandName === "help") {
        await interaction.reply({ content: helpText(options.convertChannelId), flags: MessageFlags.Ephemeral });
        return;
      }
      if (interaction.commandName !== "convert") return;
      const screen = interaction.options.getString("screen");
      const window = screen ? parseWindow(screen) : DEFAULT_WINDOW;
      if (!window) {
        await interaction.reply({ content: "write the screen option like `1920x1080 gui 2`", flags: MessageFlags.Ephemeral });
        return;
      }
      await interaction.deferReply();
      const files = FILE_OPTIONS.map((name) => interaction.options.getAttachment(name)).filter((a): a is Attachment => !!a).map(remote);
      await interaction.editReply(await convertRemoteFiles(files, window));
      log(`/convert by ${interaction.user.username}: ${files.length} file(s)`);
    } catch (error) {
      log(`interaction failed: ${(error as Error).stack ?? error}`);
      const message = { content: "something went wrong converting that, try again" };
      const send = interaction.deferred || interaction.replied
        ? interaction.editReply(message)
        : interaction.reply({ ...message, flags: MessageFlags.Ephemeral });
      await send.catch((failure: Error) => log(`could not report the failure: ${failure.message}`));
    }
  });

  client.on("messageCreate", async (message: Message) => {
    if (message.author.bot || message.channelId !== options.convertChannelId || message.attachments.size === 0) return;
    try {
      const accepted = [...message.attachments.values()].filter((a) => isAcceptedUpload(a.name));
      if (!accepted.length) {
        await message.reply({ content: `send a mod's config file or a zip of your config folder\n${WHERE_FILES}`, allowedMentions: { repliedUser: false } });
        return;
      }
      if (message.channel.isSendable()) await message.channel.sendTyping().catch((failure: Error) => log(`typing failed: ${failure.message}`));
      const reply = await convertRemoteFiles(accepted.map(remote), parseWindow(message.content) ?? DEFAULT_WINDOW);
      await message.reply({ ...reply, allowedMentions: { repliedUser: false } });
      log(`message by ${message.author.username}: ${accepted.length} file(s)`);
    } catch (error) {
      log(`message failed: ${(error as Error).stack ?? error}`);
      await message
        .reply({ content: "something went wrong converting that, try again", allowedMentions: { repliedUser: false } })
        .catch((failure: Error) => log(`could not report the failure: ${failure.message}`));
    }
  });

  const ready = new Promise<void>((resolve) => client.once("clientReady", () => resolve()));
  await client.login(options.token);
  await ready;

  if (options.welcomeChannelId) {
    const channel = await client.channels.fetch(options.welcomeChannelId);
    if (!channel?.isSendable() || !("messages" in channel)) throw new Error("the welcome channel cannot be written to");
    const recent = await channel.messages.fetch({ limit: 20 });
    if (!recent.some((m: Message) => m.author.id === client.user!.id)) {
      const posted = await channel.send({ content: helpText(options.convertChannelId) });
      await posted.pin().catch((failure: Error) => log(`pin failed: ${failure.message}`));
    }
  }
  return client;
}

export const COMMANDS = [
  {
    name: "convert",
    description: "Convert config files from other skyblock mods to a gsm config",
    options: [
      { type: ATTACHMENT_OPTION, name: "file1", description: "A config file or a zip of your config folder", required: true },
      ...FILE_OPTIONS.slice(1).map((name) => ({ type: ATTACHMENT_OPTION, name, description: "Another config file" })),
      { type: STRING_OPTION, name: "screen", description: "Your window size and gui scale for hud positions, like 1920x1080 gui 2" },
    ],
  },
  { name: "help", description: "Where each mod keeps its config file and how to load the result in game" },
];
