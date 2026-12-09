import { REST, Routes } from "discord.js";
import { COMMANDS, startConverterBot } from "./bot.ts";

function required(name: string): string {
  const value = process.env[name];
  if (!value) {
    console.error(`${name} is not set`);
    process.exit(2);
  }
  return value;
}

const token = required("DISCORD_TOKEN");
const convertChannelId = required("CONVERT_CHANNEL_ID");
const client = await startConverterBot({ token, convertChannelId, welcomeChannelId: process.env.WELCOME_CHANNEL_ID });

const rest = new REST().setToken(token);
const applicationId = client.application!.id;
const guildId = process.env.GUILD_ID;
const route = guildId ? Routes.applicationGuildCommands(applicationId, guildId) : Routes.applicationCommands(applicationId);
for (const command of COMMANDS) await rest.post(route, { body: command });
console.log(`[gsm-converter] ready as ${client.user!.tag}, ${COMMANDS.length} commands registered ${guildId ? `in guild ${guildId}` : "globally"}`);
