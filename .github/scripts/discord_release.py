import json
import os
import time
import urllib.error
import urllib.request

API = "https://discord.com/api/v10"
TOKEN = os.environ["DISCORD_BOT_TOKEN"]
VERSION = os.environ["VERSION"]
RELEASE_URL = os.environ["RELEASE_URL"]
RELEASES_CHANNEL = os.environ["RELEASES_CHANNEL"]
UPDATES_ROLE = os.environ["UPDATES_ROLE"]
EMBED_LIMIT = 4000
FORUMS = [
    (os.environ["BUG_FORUM"], "fixed", f"fixed in v{VERSION}"),
    (os.environ["SUGGESTION_FORUM"], "done", f"added in v{VERSION}"),
]


def call(method, path, body=None):
    data = json.dumps(body).encode() if body is not None else None
    request = urllib.request.Request(API + path, method=method, data=data, headers={
        "Authorization": f"Bot {TOKEN}",
        "User-Agent": "DiscordBot (https://github.com/Generic-Skyblock-Incorporated/generic-skyblock-mod, 1.0)",
        "Content-Type": "application/json",
    })
    for _ in range(5):
        try:
            with urllib.request.urlopen(request, timeout=15) as response:
                raw = response.read()
                return json.loads(raw) if raw else None
        except urllib.error.HTTPError as error:
            if error.code != 429:
                raise SystemExit(f"{method} {path} failed: {error.code} {error.read().decode()[:300]}")
            time.sleep(json.loads(error.read()).get("retry_after", 1) + 0.2)
    raise SystemExit(f"{method} {path} kept hitting rate limits")


def post_release():
    with open(os.environ["NOTES_FILE"]) as file:
        notes = file.read().strip() or "no changes listed"
    if len(notes) > EMBED_LIMIT:
        notes = notes[:EMBED_LIMIT].rsplit("\n", 1)[0] + "\n..."
    message = call("POST", f"/channels/{RELEASES_CHANNEL}/messages", {
        "content": f"<@&{UPDATES_ROLE}>",
        "allowed_mentions": {"roles": [UPDATES_ROLE]},
        "embeds": [{"title": f"gsm v{VERSION}", "url": RELEASE_URL, "description": notes, "color": 0x9B6FCC}],
        "components": [{"type": 1, "components": [{"type": 2, "style": 5, "label": "download", "url": RELEASE_URL}]}],
    })
    call("POST", f"/channels/{RELEASES_CHANNEL}/messages/{message['id']}/crosspost")


def forum_threads(forum_id, guild_id):
    active = call("GET", f"/guilds/{guild_id}/threads/active")["threads"]
    archived = call("GET", f"/channels/{forum_id}/threads/archived/public?limit=100")["threads"]
    return [thread for thread in active + archived if thread.get("parent_id") == forum_id]


def close_shipped(forum_id, shipped_tag_name, text):
    forum = call("GET", f"/channels/{forum_id}")
    tags = {tag["name"]: tag["id"] for tag in forum["available_tags"]}
    shipped, released = tags[shipped_tag_name], tags["released"]
    for thread in forum_threads(forum_id, forum["guild_id"]):
        applied = thread.get("applied_tags", [])
        if shipped not in applied:
            continue
        if thread["thread_metadata"]["archived"]:
            call("PATCH", f"/channels/{thread['id']}", {"archived": False})
        call("POST", f"/channels/{thread['id']}/messages", {"content": text})
        new_tags = [tag for tag in applied if tag not in (shipped, released)] + [released]
        call("PATCH", f"/channels/{thread['id']}", {"applied_tags": new_tags, "archived": True, "locked": True})
        print(f"closed {thread['name']}")


post_release()
for forum_id, shipped_tag_name, text in FORUMS:
    close_shipped(forum_id, shipped_tag_name, text)
