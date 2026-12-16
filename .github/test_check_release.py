import hashlib
import json
import os
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch

import check_release


class ReleaseTest(unittest.TestCase):
    def test_resume_only_matching_uploads(self):
        with TemporaryDirectory() as folder, patch.dict(os.environ, {
            "GITHUB_OUTPUT": str(Path(folder) / "outputs"), "VERSION": "1.0.0",
            "GITHUB_REPOSITORY": "owner/project", "GITHUB_ACTOR": "owner",
            "GITHUB_TOKEN": "test", "MODRINTH_PROJECT": "test", "MODRINTH_TOKEN": "test",
        }):
            output = Path(os.environ["GITHUB_OUTPUT"])
            release = {"tag_name": "v1.0.0", "draft": False, "assets": []}

            def run(api=None, mod=None):
                output.write_text("")
                replies = [json.dumps(release), api, api, mod]
                with patch.object(check_release, "fetch", side_effect=replies), \
                        patch.object(Path, "read_bytes", return_value=b"jar"):
                    check_release.check()
                return output.read_text().splitlines()

            self.assertEqual(run(), ["github=yes", "upload_jar=yes"])
            release["assets"].append({
                "name": "MAnimals-1.0.0.jar", "digest": "sha256:" + hashlib.sha256(b"jar").hexdigest(),
            })
            self.assertEqual(run(), ["github=yes"])
            self.assertEqual(run(b"jar"), ["github=yes", "api=yes"])
            mod = json.dumps({"version_number": "1.0.0", "files": [
                {"hashes": {"sha512": hashlib.sha512(b"jar").hexdigest()}},
            ]})
            self.assertEqual(run(b"jar", mod), ["github=yes", "api=yes", "modrinth=yes"])
            with self.assertRaises(SystemExit):
                run(b"different")
            release["assets"][0]["digest"] = "different"
            with self.assertRaises(SystemExit):
                run()
