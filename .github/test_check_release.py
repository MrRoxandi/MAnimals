import hashlib
import os
import unittest
from unittest.mock import patch

from check_release import channel, main, missing, notes


class ReleaseTest(unittest.TestCase):
    def test_beta_routes_one_jar_to_three_channels_and_preview_uploads_nothing(self):
        env = dict(RELEASE_TAG="v0.1.0-beta.1", GITHUB_REF="refs/tags/v0.1.0-beta.1",
                   GITHUB_EVENT_NAME="workflow_dispatch", GITHUB_REPOSITORY="owner/repo",
                   GAME_VERSIONS="1.21.11", MODRINTH_PROJECT_ID="project", MODRINTH_TOKEN="test",
                   HANGAR_PROJECT="MAnimals", HANGAR_OWNER="owner", HANGAR_API_KEY="test", GH_TOKEN="test")
        with patch.dict(os.environ, env), patch("check_release.Path.read_bytes", return_value=b"jar"), \
                patch("check_release.Path.read_text", return_value="## [0.1.0-beta.1]\nPreview"), \
                patch("check_release.fetch") as fetch, patch("check_release.upload") as upload, \
                patch("check_release.subprocess.run") as gh, patch("builtins.print"):
            main()
            fetch.assert_not_called()
            upload.assert_not_called()
            gh.assert_not_called()
            os.environ["GITHUB_EVENT_NAME"] = "push"
            fetch.side_effect = [{"token": "test"}, {"namespace": {"owner": "owner"}},
                                 {"id": "project"}, None, None, None]
            main()
            mod, hangar = upload.call_args_list
            self.assertEqual(mod.args[3]["version_type"], "beta")
            self.assertEqual(hangar.args[3]["channel"], "Beta")
            with self.subTest(platform="Modrinth"):
                self.assertEqual(mod.args[3]["dependencies"],
                                 [{"project_id": "4h8rX3rt", "dependency_type": "optional"}])
            with self.subTest(platform="Hangar"):
                self.assertEqual(hangar.args[3]["pluginDependencies"],
                                 {"PAPER": [{"name": "BetterModel", "required": False}]})
            self.assertEqual(mod.args[-1], hangar.args[-1])
            self.assertIn(str(mod.args[-1]), gh.call_args.args[0])
            self.assertIn("--prerelease", gh.call_args.args[0])
            self.assertIn("--latest=false", gh.call_args.args[0])

    def test_channels(self):
        self.assertEqual(channel("v0.1.0"), "release")
        self.assertEqual(channel("v0.1.0-beta.12"), "beta")
        for tag in ("api-v1.0.0", "v0.1", "v0.1.0-alpha", "v0.1.0-beta.0"):
            with self.assertRaises(SystemExit):
                channel(tag)

    def test_notes_are_version_specific(self):
        log = "## [Unreleased]\nfuture\n## [0.1.0] - today\nhello\n## [older]\nold"
        self.assertEqual(notes(log, "0.1.0"), "hello")
        with self.assertRaises(SystemExit):
            notes(log, "0.1.0-beta.1")

    def test_resume_only_matching_uploads(self):
        jar = b"jar"
        sha = hashlib.sha256(jar).hexdigest()
        github = {"tag_name": "v0.1.0", "draft": False, "prerelease": False, "assets": []}
        mod = {"version_number": "0.1.0", "version_type": "release",
               "files": [{"hashes": {"sha512": hashlib.sha512(jar).hexdigest()}}]}
        hangar = {"name": "0.1.0", "channel": {"name": "Release"},
                  "downloads": {"PAPER": {"fileInfo": {"sha256Hash": sha}}}}
        self.assertEqual(missing("0.1.0", jar, github, None, None), {"asset", "modrinth", "hangar"})
        github["assets"].append({"name": "MAnimals-0.1.0.jar", "digest": "sha256:" + sha})
        self.assertFalse(missing("0.1.0", jar, github, mod, hangar))
        for site in (github, mod, hangar):
            with self.assertRaises(SystemExit):
                missing("0.1.0", b"changed", github if site is github else None,
                        mod if site is mod else None, hangar if site is hangar else None)
        hangar["channel"]["name"] = "Beta"
        with self.assertRaises(SystemExit):
            missing("0.1.0", jar, github, mod, hangar)
