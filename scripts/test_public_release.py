"""Exercise the download step with the same artifact layout as GitHub."""
import hashlib
import json
from pathlib import Path
from prepare_download import prepare
import tempfile
import unittest


class DownloadTest(unittest.TestCase):
    def test_signed_bytes_match_update_feed_and_download(self):
        with tempfile.TemporaryDirectory() as root:
            folder = Path(root) / "artifacts"
            folder.mkdir()
            apk = folder / "earth.plugin.android-1.apk"
            apk.write_bytes(b"test package")
            digest = hashlib.sha256(apk.read_bytes()).hexdigest()
            (folder / "latest.json").write_text(json.dumps({"sha256": digest}))
            prepare(folder)
            self.assertEqual((folder / "Plugin.apk").read_bytes(), apk.read_bytes())
            self.assertEqual((folder / "Plugin.apk.sha256").read_text().split(), [digest, "Plugin.apk"])
            apk.write_bytes(b"changed")
            with self.assertRaises(ValueError):
                prepare(folder)
            self.assertFalse((folder / "Plugin.apk").exists())

    def test_public_install_links(self):
        readme = (Path(__file__).resolve().parents[1] / "README.md").read_text()
        base = "https://github.com/plugin-ai/play/releases/latest/download/"
        page = "https://plugin.earth/download"
        self.assertIn(f"({page})", readme.split("![")[0])
        self.assertIn(f"({page})", readme.split("## Install")[1])
        self.assertNotIn(f"({base}Plugin.apk)", readme)
        workflow = Path(__file__).resolve().parents[1] / ".github/workflows/build-and-release.yml"
        self.assertIn(f"[Download Plugin for Android]({page})", workflow.read_text())
        self.assertIn(f"({base}Plugin.apk.sha256)", readme)

    def test_developer_install_is_discoverable_and_inspectable(self):
        readme = (Path(__file__).resolve().parents[1] / "README.md").read_text()
        section = readme.split("## Install", 1)[1].split("## Use my own model", 1)[0]
        self.assertIn("curl -fsS https://plugin.earth/install.sh | sh", section)
        self.assertIn("(https://plugin.earth/install.sh)", section)
        self.assertIn("USB debugging", section)
        self.assertIn("Play Protect", section)
        self.assertIn("ANDROID_SERIAL", section)
        self.assertIn("### On your phone", section)
        self.assertIn("Open `Plugin.apk`", section)
        self.assertIn("Keep Play Protect enabled", section)
        self.assertIn("### With ADB", section)
