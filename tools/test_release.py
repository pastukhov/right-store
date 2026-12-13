import hashlib
import os
import runpy
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

TOOLS = Path(__file__).resolve().parent
prepare = runpy.run_path(str(TOOLS / "prepare-release.py"))["prepare"]
git = prepare.__globals__["git"]
verify = runpy.run_path(str(TOOLS / "verify-release-assets.py"))["verify"]


class ReleaseTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.addCleanup(os.chdir, Path.cwd())
        os.chdir(tmp.name)
        git("init", "-q", "-b", "main")
        git("config", "user.email", "test@example.org")
        git("config", "user.name", "Test")
        git("remote", "add", "origin", ".")
        Path("gradle").mkdir()
        Path("gradle/libs.versions.toml").write_text(
            '[versions]\nprojectVersionName = "1.9.11"\nprojectVersionCode = "30"\n')
        self.commit("README.md", "old")
        git("tag", "v1.9.11")
        self.rollout = git("rev-parse", "HEAD")

    def commit(self, file, value):
        Path(file).parent.mkdir(exist_ok=True, parents=True)
        Path(file).write_text(value)
        git("add", ".")
        git("commit", "-qm", value)
        return git("rev-parse", "HEAD")

    def test_queue_and_retry(self):
        with patch.dict(prepare.__globals__, ROLLOUT=self.rollout):
            docs = self.commit("README.md", "docs")
            self.assertIsNone(prepare("v1.9.10", docs))
            first = self.commit("feature/a", "first")
            self.commit(".github/workflows/test.yml", "ci")
            second = self.commit("core/a", "second")
            target, sha = prepare("v1.9.10", second)
            self.assertEqual(target, "1.9.12")
            self.assertEqual(git("rev-parse", sha + "^"), first)
            self.assertEqual(prepare("v1.9.10", second), (target, sha))
            with patch.dict(os.environ, GITHUB_EVENT_NAME="schedule"):
                self.assertIsNone(prepare("v1.9.10", second))
            target, sha = prepare("v1.9.12", second)
            self.assertEqual(target, "1.9.13")
            self.assertEqual(git("rev-parse", sha + "^"), second)
            self.assertIn('projectVersionCode = "32"', git("show", sha + ":gradle/libs.versions.toml"))
            self.assertIsNone(prepare("v1.9.13", second))

    def test_tag_conflict(self):
        git("tag", "v1.9.12")
        head = self.commit("androidApp/a", "new")
        with patch.dict(prepare.__globals__, ROLLOUT=self.rollout), self.assertRaises(ValueError):
            prepare("v1.9.10", head)

    def test_bad_upload(self):
        directory = Path("files")
        directory.mkdir()
        names = ["SHA256SUMS", "right-store-1.9.12-1-x86_64.pkg.tar.zst",
                 "Right-Store-x86_64.AppImage", "Right-Store-x86_64.AppImage.zsync",
                 "right-store_1.9.12-1_amd64.deb", "right-store_1.9.12-1_amd64-debian12.deb"]
        names += ["Right-Store-1.9.12" + ext for ext in
                  (".apk", ".exe", ".msi", "-windows-portable.zip", "-arm64.dmg",
                   "-arm64.pkg", "-x64.dmg", "-x64.pkg")]
        assets = []
        for name in names:
            (directory / name).write_bytes(b"x")
            assets.append(dict(name=name, state="uploaded", size=1,
                               digest="sha256:" + hashlib.sha256(b"x").hexdigest()))
        verify(directory, assets, "1.9.12")
        with self.assertRaises(ValueError):
            verify(directory, assets[:-1], "1.9.12")
        (directory / names[0]).write_bytes(b"y")
        with self.assertRaises(ValueError):
            verify(directory, assets, "1.9.12")


if __name__ == "__main__":
    unittest.main()
