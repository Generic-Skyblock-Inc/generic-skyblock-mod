import json
import os
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
import uuid
from pathlib import Path

API = "https://api.modrinth.com/v2"
TOKEN = os.environ["MODRINTH_TOKEN"]
PROJECT = os.environ["MODRINTH_PROJECT"]
VERSION = os.environ["VERSION"]
USER_AGENT = f"Generic-Skyblock-Incorporated/generic-skyblock-mod/{VERSION}"
JAR_NAME = re.compile(r"^gsm-(?P<minecraft>[0-9.]+)-" + re.escape(VERSION) + r"\.jar$")
DEPENDENCIES = [
    {"project_id": "P7dR8mSH", "dependency_type": "required"},
    {"project_id": "Ha28R6CL", "dependency_type": "required"},
]


def call(method, path, body=None, content_type=None):
    headers = {"Authorization": TOKEN, "User-Agent": USER_AGENT}
    if content_type:
        headers["Content-Type"] = content_type
    request = urllib.request.Request(API + path, method=method, data=body, headers=headers)
    try:
        with urllib.request.urlopen(request, timeout=120) as response:
            return json.loads(response.read())
    except urllib.error.HTTPError as error:
        raise SystemExit(f"{method} {path} failed: {error.code} {error.read().decode()[:500]}")


def multipart(data, jar):
    boundary = uuid.uuid4().hex
    parts = [
        f"--{boundary}\r\nContent-Disposition: form-data; name=\"data\"\r\n"
        f"Content-Type: application/json\r\n\r\n".encode(),
        json.dumps(data).encode(),
        f"\r\n--{boundary}\r\nContent-Disposition: form-data; name=\"file\"; filename=\"{jar.name}\"\r\n"
        f"Content-Type: application/java-archive\r\n\r\n".encode(),
        jar.read_bytes(),
        f"\r\n--{boundary}--\r\n".encode(),
    ]
    return b"".join(parts), f"multipart/form-data; boundary={boundary}"


def main(jar_paths):
    with open(os.environ["NOTES_FILE"]) as file:
        notes = file.read().strip()
    project_id = call("GET", f"/project/{urllib.parse.quote(PROJECT)}")["id"]
    published = {version["version_number"] for version in call("GET", f"/project/{project_id}/version")}
    jars = [Path(path) for path in jar_paths]
    if not jars:
        raise SystemExit("no jars given")
    for jar in jars:
        match = JAR_NAME.match(jar.name)
        if not match:
            raise SystemExit(f"{jar.name} doesnt look like gsm-<minecraft>-{VERSION}.jar")
        minecraft = match["minecraft"]
        version_number = f"{VERSION}+{minecraft}"
        if version_number in published:
            print(f"{version_number} already on modrinth")
            continue
        body, content_type = multipart({
            "project_id": project_id,
            "name": f"gsm {VERSION} for {minecraft}",
            "version_number": version_number,
            "changelog": notes,
            "dependencies": DEPENDENCIES,
            "game_versions": [minecraft],
            "loaders": ["fabric"],
            "environment": "client_only",
            "version_type": "release",
            "featured": True,
            "status": "listed",
            "file_parts": ["file"],
            "primary_file": "file",
        }, jar)
        created = call("POST", "/version", body, content_type)
        print(f"published {version_number} as {created['id']}")


if __name__ == "__main__":
    main(sys.argv[1:])
