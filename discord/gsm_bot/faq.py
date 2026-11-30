from dataclasses import dataclass

from .server import BUG_FORUM, SUPPORT_CHANNEL


@dataclass(frozen=True)
class Entry:
    key: str
    title: str
    body: str


ENTRIES = [
    Entry("install", "how do i install it", (
        "1. install fabric loader for your minecraft version\n"
        "2. put fabric api and fabric language kotlin in your mods folder\n"
        "3. get the gsm jar for your version with `/latest` and drop it in mods"
    )),
    Entry("versions", "which version do i need", (
        "gsm works on minecraft 26.2 and 26.3\n"
        "use `gsm-26.2-x.jar` on 26.2 and `gsm-26.3-x.jar` on 26.3\n"
        "needs java 25 or newer"
    )),
    Entry("menu", "how do i open the menu", (
        "right shift or `/gsm` opens the menu\n"
        "most features are off by default so turn on what you want\n"
        "`/gsm hud` moves hud stuff around"
    )),
    Entry("apikey", "museum, party secrets or profile viewer dont work", (
        "those need your own hypixel api key\n"
        "make one at https://developer.hypixel.net and paste it in the menu"
    )),
    Entry("natives", "the menu doesnt open on first launch", (
        "the ui lib is downloaded into `.minecraft/gsm/natives` on first launch\n"
        "check your internet or firewall and restart the game"
    )),
    Entry("logs", "where are my logs", (
        "logs are in `.minecraft/logs/latest.log`\n"
        "crashes are in `.minecraft/crash-reports`\n"
        f"drop the file in <#{SUPPORT_CHANNEL}> or your bug post and the bot reads it"
    )),
    Entry("bugs", "how do i report a bug", (
        f"make a post in <#{BUG_FORUM}>, one per bug\n"
        "say your minecraft and gsm version and attach latest.log"
    )),
    Entry("safe", "will i get banned", (
        "gsm only shows info and doesnt play for you\n"
        "using mods on hypixel is still at your own risk"
    )),
]

BY_KEY = {entry.key: entry for entry in ENTRIES}
