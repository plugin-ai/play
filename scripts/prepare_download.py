"""Expose the verified, versioned release APK at a stable GitHub download URL."""
import hashlib
import json
from pathlib import Path
import shutil


def prepare(folder: Path):
    source, = folder.glob("earth.plugin.android-*.apk")
    expected = json.loads((folder / "latest.json").read_text())["sha256"]
    download = folder / "Plugin.apk"
    shutil.copyfile(source, download)
    digest = hashlib.sha256()
    with download.open("rb") as apk:
        for chunk in iter(lambda: apk.read(1024 * 1024), b""):
            digest.update(chunk)
    if digest.hexdigest() != expected:
        download.unlink()
        raise ValueError("Downloaded artifact does not match the signed APK in latest.json")
    (folder / "Plugin.apk.sha256").write_text(f"{expected}  Plugin.apk\n")


if __name__ == "__main__":
    prepare(Path("artifacts"))
