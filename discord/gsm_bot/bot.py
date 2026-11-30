import logging
import os
import re
import time
from dataclasses import dataclass

import aiohttp
import discord
from discord import app_commands
from discord.ext import tasks

from . import faq, logs, server

log = logging.getLogger("gsm_bot")

GUILD = discord.Object(server.GUILD_ID)
RELEASE_CACHE_SECONDS = 300
MAX_LOG_BYTES = 8 * 1024 * 1024
MAX_LOGS_PER_MESSAGE = 3
LOG_FILE = re.compile(r"(latest|debug)\.log$|crash-.*\.txt$|\.log$", re.IGNORECASE)
MCLOGS_LINK = re.compile(r"https?://mclo\.gs/(\w+)")
FIELD_LIMIT = 1024
WEB_ERRORS = (aiohttp.ClientError, TimeoutError)


@dataclass(frozen=True)
class Release:
    tag: str
    url: str
    published: int
    notes: str
    jars: list[tuple[str, str]]


class GsmBot(discord.Client):
    def __init__(self) -> None:
        intents = discord.Intents.default()
        intents.message_content = True
        super().__init__(
            intents=intents,
            allowed_mentions=discord.AllowedMentions.none(),
        )
        self.tree = app_commands.CommandTree(self)
        self.web: aiohttp.ClientSession | None = None
        self.cached_release: tuple[float, Release] | None = None
        self.faq_synced = False

    async def setup_hook(self) -> None:
        self.web = aiohttp.ClientSession(
            timeout=aiohttp.ClientTimeout(total=15),
            headers={"User-Agent": f"gsm-bot (https://github.com/{server.REPO})"},
        )
        register_commands(self)
        self.show_version.start()
        synced = await self.tree.sync(guild=GUILD)
        log.info("synced %d commands", len(synced))

    @property
    def session(self) -> aiohttp.ClientSession:
        if self.web is None:
            raise RuntimeError("http session is opened in setup_hook")
        return self.web

    @tasks.loop(minutes=30)
    async def show_version(self) -> None:
        try:
            release = await self.latest_release()
        except WEB_ERRORS as error:
            log.warning("github release lookup failed: %s", error)
            return
        await self.change_presence(activity=discord.Game(f"gsm {release.tag}"))

    @show_version.before_loop
    async def wait_for_gateway(self) -> None:
        await self.wait_until_ready()

    async def close(self) -> None:
        self.show_version.cancel()
        if self.web is not None:
            await self.web.close()
        await super().close()

    async def on_ready(self) -> None:
        log.info("logged in as %s", self.user)
        if not self.faq_synced:
            await sync_faq_channel(self)
            self.faq_synced = True

    async def on_message(self, message: discord.Message) -> None:
        if message.author.bot or not in_help_channel(message.channel):
            return
        texts = await collect_logs(self, message)
        embeds = [log_embed(name, logs.analyze(text)) for name, text in texts]
        embeds = [embed for embed in embeds if embed is not None]
        if embeds:
            await message.reply(embeds=embeds, mention_author=False)

    async def latest_release(self) -> Release:
        now = time.monotonic()
        if self.cached_release is not None and now - self.cached_release[0] < RELEASE_CACHE_SECONDS:
            return self.cached_release[1]
        async with self.session.get(f"https://api.github.com/repos/{server.REPO}/releases/latest") as response:
            response.raise_for_status()
            data = await response.json()
        release = Release(
            tag=data["tag_name"],
            url=data["html_url"],
            published=int(discord.utils.parse_time(data["published_at"]).timestamp()),
            notes=data.get("body") or "",
            jars=[(asset["name"], asset["browser_download_url"]) for asset in data["assets"] if asset["name"].endswith(".jar")],
        )
        self.cached_release = (now, release)
        return release


def in_help_channel(channel: discord.abc.Messageable) -> bool:
    if isinstance(channel, discord.Thread):
        return channel.parent_id == server.BUG_FORUM
    return getattr(channel, "id", None) == server.SUPPORT_CHANNEL


async def collect_logs(bot: GsmBot, message: discord.Message) -> list[tuple[str, str]]:
    texts: list[tuple[str, str]] = []
    for attachment in message.attachments:
        if len(texts) >= MAX_LOGS_PER_MESSAGE:
            break
        if LOG_FILE.search(attachment.filename) and attachment.size <= MAX_LOG_BYTES:
            texts.append((attachment.filename, (await attachment.read()).decode("utf-8", errors="replace")))
    for paste_id in MCLOGS_LINK.findall(message.content):
        if len(texts) >= MAX_LOGS_PER_MESSAGE:
            break
        try:
            async with bot.session.get(f"https://api.mclo.gs/1/raw/{paste_id}") as response:
                response.raise_for_status()
                texts.append((f"mclo.gs/{paste_id}", (await response.read())[:MAX_LOG_BYTES].decode("utf-8", errors="replace")))
        except WEB_ERRORS as error:
            log.warning("could not fetch mclo.gs/%s: %s", paste_id, error)
    return texts


def clip(text: str, limit: int = FIELD_LIMIT) -> str:
    return text if len(text) <= limit else text[: limit - 3] + "..."


def log_embed(name: str, report: logs.Report) -> discord.Embed | None:
    if not report.recognised:
        return None
    versions = [
        f"minecraft `{report.minecraft or '?'}`",
        f"loader `{report.loader or '?'}`",
        f"gsm `{report.gsm or 'not loaded'}`",
    ]
    if report.java:
        versions.append(f"java `{report.java}`")
    if report.mod_count is not None:
        versions.append(f"{report.mod_count} mods")
    embed = discord.Embed(title=name, description=" · ".join(versions), color=server.EMBED_COLOR)
    if report.problems:
        embed.add_field(name="problems", value=clip("\n".join(f"- {problem}" for problem in report.problems)), inline=False)
    if report.error:
        error = f"```{clip(report.error, 400)}```"
        if report.cause and report.cause != report.error:
            error += f"caused by\n```{clip(report.cause, 400)}```"
        embed.add_field(name="error", value=error, inline=False)
    if report.gsm_in_trace:
        embed.set_footer(text="gsm is in the stack trace")
    return embed


def faq_embed() -> discord.Embed:
    embed = discord.Embed(title="faq", color=server.EMBED_COLOR)
    for entry in faq.ENTRIES:
        embed.add_field(name=entry.title, value=entry.body, inline=False)
    embed.set_footer(text="/faq in any channel shows one of these")
    return embed


async def sync_faq_channel(bot: GsmBot) -> None:
    channel = bot.get_channel(server.FAQ_CHANNEL) or await bot.fetch_channel(server.FAQ_CHANNEL)
    embed = faq_embed()
    async for message in channel.history(limit=20, oldest_first=True):
        if message.author == bot.user:
            if not message.embeds or message.embeds[0].to_dict() != embed.to_dict():
                await message.edit(embed=embed)
                log.info("updated faq message")
            return
    await channel.send(embed=embed)
    log.info("posted faq message")


def register_commands(bot: GsmBot) -> None:
    @bot.tree.command(name="latest", description="download the latest gsm build", guild=GUILD)
    async def latest(interaction: discord.Interaction) -> None:
        try:
            release = await bot.latest_release()
        except WEB_ERRORS as error:
            log.warning("github release lookup failed: %s", error)
            await interaction.response.send_message("couldnt reach github, try again in a bit", ephemeral=True)
            return
        notes = clip(release.notes, 1500) if release.notes else "no changelog"
        embed = discord.Embed(
            title=f"gsm {release.tag}",
            url=release.url,
            description=f"released <t:{release.published}:R>\n\n{notes}",
            color=server.EMBED_COLOR,
        )
        view = discord.ui.View()
        for name, url in release.jars:
            label = name.split("-")[1] if name.count("-") >= 2 else name
            view.add_item(discord.ui.Button(label=label, url=url, emoji="\N{PACKAGE}"))
        view.add_item(discord.ui.Button(label="all releases", url=f"https://github.com/{server.REPO}/releases"))
        await interaction.response.send_message(embed=embed, view=view)

    @bot.tree.command(name="faq", description="answer a common question", guild=GUILD)
    @app_commands.describe(topic="what to answer", user="who to ping with the answer")
    @app_commands.choices(topic=[app_commands.Choice(name=entry.title, value=entry.key) for entry in faq.ENTRIES])
    async def faq_command(interaction: discord.Interaction, topic: app_commands.Choice[str], user: discord.Member | None = None) -> None:
        entry = faq.BY_KEY[topic.value]
        embed = discord.Embed(title=entry.title, description=entry.body, color=server.EMBED_COLOR)
        await interaction.response.send_message(
            content=user.mention if user else None,
            embed=embed,
            allowed_mentions=discord.AllowedMentions(users=[user] if user else False),
        )

    @bot.tree.command(name="tester", description="ping testers about a build", guild=GUILD)
    @app_commands.describe(message="what to test")
    @app_commands.default_permissions(manage_messages=True)
    async def tester(interaction: discord.Interaction, message: str) -> None:
        role = discord.Object(server.TESTER_ROLE)
        await interaction.response.send_message(
            f"<@&{server.TESTER_ROLE}> {message}",
            allowed_mentions=discord.AllowedMentions(roles=[role]),
        )


def main() -> None:
    discord.utils.setup_logging(level=logging.INFO)
    GsmBot().run(os.environ["DISCORD_BOT_TOKEN"], log_handler=None)
