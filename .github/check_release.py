"""Skip completed uploads on rerun; never replace a different build of the same version."""
import base64
import hashlib
import json
import os
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request, urlopen


def fetch(url, auth):
    request = Request(url, headers={"User-Agent": "MrRoxandi/MAnimals"})
    request.add_unredirected_header("Authorization", auth)
    try:
        with urlopen(request, timeout=60) as response:
            return response.read()
    except HTTPError as error:
        if error.code != 404:
            raise
        return None


def verified(destination, matches):
    if not matches:
        raise SystemExit(f"{destination}: incomplete upload or different artifact for this version")
    with open(os.environ["GITHUB_OUTPUT"], "a") as output:
        print(f"{destination}=yes", file=output)


def check():
    env = os.environ
    version = env["VERSION"]
    tag = f"v{version}"
    jar = Path(f"manimals-plugin/build/libs/MAnimals-{version}.jar")
    data = jar.read_bytes()
    token = env["GITHUB_TOKEN"]
    repo = env["GITHUB_REPOSITORY"]
    release = fetch(f"https://api.github.com/repos/{repo}/releases/tags/{tag}", f"Bearer {token}")
    if release is not None:
        info = json.loads(release)
        digest = "sha256:" + hashlib.sha256(data).hexdigest()
        assets = [asset for asset in info["assets"] if asset["name"] == jar.name]
        verified("github", info["tag_name"] == tag and not info["draft"] and
                 all(asset.get("digest") == digest for asset in assets))
        if not assets:
            verified("upload_jar", True)

    auth = base64.b64encode(f"{env['GITHUB_ACTOR']}:{token}".encode()).decode()
    base = f"https://maven.pkg.github.com/{repo}/dev/roxandi/manimals/manimals-api/{version}"
    names = [f"manimals-api-{version}{suffix}.jar" for suffix in ("", "-sources")]
    remote = [fetch(f"{base}/{name}", f"Basic {auth}") for name in names]
    if any(item is not None for item in remote):
        verified("api", remote == [(Path("manimals-api/build/libs") / name).read_bytes() for name in names])

    project = env.get("MODRINTH_PROJECT")
    if project:
        result = fetch(f"https://api.modrinth.com/v2/project/{project}/version/{version}", env["MODRINTH_TOKEN"])
        if result is not None:
            info = json.loads(result)
            verified("modrinth", info["version_number"] == version and any(
                file["hashes"]["sha512"] == hashlib.sha512(data).hexdigest() for file in info["files"]
            ))


if __name__ == "__main__":
    check()
