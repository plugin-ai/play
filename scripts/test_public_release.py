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
