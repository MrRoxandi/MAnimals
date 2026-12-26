"""Prepare plugin release metadata; publish only from a tag push."""
import hashlib
import json
import os
import re
import subprocess
from pathlib import Path
from tempfile import TemporaryDirectory
from urllib.error import HTTPError
from urllib.parse import urlencode
from urllib.request import Request, urlopen


def channel(tag):
    if not re.fullmatch(r"v[0-9]+\.[0-9]+\.[0-9]+(-beta\.[1-9][0-9]*)?", tag):
        raise SystemExit("Expected vX.Y.Z or vX.Y.Z-beta.N")
    return "beta" if "-" in tag else "release"


def notes(log, version):
    sections = re.split(r"^## ", log, flags=re.M)
    for section in sections:
        title, _, body = section.partition("\n")
        if title.split(" ")[0] == f"[{version}]" and body.strip():
            return body.strip()
    raise SystemExit(f"Missing release notes for {version}")


def missing(version, data, github, mod, hangar):
    kind = channel("v" + version)
    sha = hashlib.sha256(data).hexdigest()
    todo = set()
    if github is None:
        todo.add("github")
    else:
        if (github["tag_name"] != "v" + version or github["draft"]
                or github["prerelease"] != (kind == "beta")):
            raise SystemExit("GitHub release metadata conflict")
        assets = [a for a in github["assets"] if a["name"] == f"MAnimals-{version}.jar"]
        if not assets:
            todo.add("asset")
        elif assets[0].get("digest") != "sha256:" + sha:
            raise SystemExit("GitHub checksum conflict")
    if mod is None:
        todo.add("modrinth")
    elif (mod["version_number"] != version or mod["version_type"] != kind or not any(
            f["hashes"]["sha512"] == hashlib.sha512(data).hexdigest() for f in mod["files"])):
        raise SystemExit("Modrinth version conflict")
    if hangar is None:
        todo.add("hangar")
    elif (hangar["name"] != version or hangar["channel"]["name"] != kind.title()
          or hangar["downloads"]["PAPER"]["fileInfo"]["sha256Hash"] != sha):
        raise SystemExit("Hangar version conflict")
    return todo


def fetch(url, auth="", data=None):
    request = Request(url, data=data, headers={"User-Agent": "MrRoxandi/MAnimals"})
    if auth:
        request.add_unredirected_header("Authorization", auth)
    try:
        with urlopen(request, timeout=60) as response:
            return json.load(response)
    except HTTPError as error:
        if error.code == 404 and data is None:
            return None
        raise SystemExit(f"{url.split('?')[0]}: HTTP {error.code}") from None


def upload(url, token, field, metadata, file_field, jar):
    with TemporaryDirectory() as folder:
        path = Path(folder) / "metadata.json"
        path.write_text(json.dumps(metadata), encoding="utf-8")
        subprocess.run(["curl", "--silent", "--show-error", "--fail", "--max-time", "180",
                        "--user-agent", "MrRoxandi/MAnimals", "--header", "@-",
                        "--form", f"{field}=<{path};type=application/json",
                        "--form", f"{file_field}=@{jar};type=application/java-archive", url],
                       input=f"Authorization: {token}\n".encode(), check=True)


def main():
    env = os.environ
    tag = env["RELEASE_TAG"]
    kind = channel(tag)
    version = tag[1:]
    jar = Path(f"manimals-plugin/build/libs/MAnimals-{version}.jar")
    data = jar.read_bytes()
    sha = hashlib.sha256(data).hexdigest()
    log = notes(Path("CHANGELOG.md").read_text(encoding="utf-8"), version)
    repo = env["GITHUB_REPOSITORY"]
    log = log.replace("](docs/", f"](https://github.com/{repo}/blob/{tag}/docs/")
    log += f"\n\nSHA-256 `{jar.name}`: `{sha}`"
    print(kind, tag, sha)
    if env["GITHUB_EVENT_NAME"] != "push":
        print(log)
        return
    if env["GITHUB_REF"] != "refs/tags/" + tag:
        raise SystemExit("Tag mismatch")
    games = env["GAME_VERSIONS"].split()
    mod = "https://api.modrinth.com/v2"
    project = env["MODRINTH_PROJECT_ID"]
    mt = env["MODRINTH_TOKEN"]
    hangar = "https://hangar.papermc.io/api/v1"
    auth = fetch(hangar + "/authenticate?" + urlencode({"apiKey": env["HANGAR_API_KEY"]}), data=b"")
    ht = "HangarAuth " + auth["token"]
    slug = env["HANGAR_PROJECT"]
    hp = f"{hangar}/projects/{slug}"
    if fetch(hp, ht)["namespace"]["owner"] != env["HANGAR_OWNER"]:
        raise SystemExit("Unexpected Hangar owner")
    if not games or not mt or not fetch(f"{mod}/project/{project}", mt):
        raise SystemExit("Missing versions or Modrinth project access")
    todo = missing(version, data,
                   fetch(f"https://api.github.com/repos/{repo}/releases/tags/{tag}", "Bearer " + env["GH_TOKEN"]),
                   fetch(f"{mod}/project/{project}/version/{version}", mt),
                   fetch(f"{hp}/versions/{version}", ht))
    if "modrinth" in todo:
        upload(mod + "/version", mt, "data", {
            "project_id": project, "name": f"MAnimals {version}", "version_number": version,
            "version_type": kind, "changelog": log, "game_versions": games,
            "loaders": ["paper", "purpur"], "featured": kind == "release",
            "dependencies": [{"project_id": "4h8rX3rt", "dependency_type": "optional"}],
            "file_parts": ["jar"], "primary_file": "jar",
        }, "jar", jar)
    if "hangar" in todo:
        upload(hp + "/upload", ht, "versionUpload", {
            "version": version, "channel": kind.title(), "description": log,
            "platformDependencies": {"PAPER": games}, "files": [{"platforms": ["PAPER"]}],
            "pluginDependencies": {"PAPER": [{"name": "BetterModel", "required": False}]},
        }, "files", jar)
    if "github" in todo:
        flags = ["--prerelease", "--latest=false"] if kind == "beta" else ["--latest"]
        subprocess.run(["gh", "release", "create", tag, "--verify-tag", "--title",
                        f"MAnimals {version}", "--notes-file", "-", *flags, str(jar)],
                       input=log.encode(), check=True)
    elif "asset" in todo:
        subprocess.run(["gh", "release", "upload", tag, str(jar)], check=True)


if __name__ == "__main__":
    main()
