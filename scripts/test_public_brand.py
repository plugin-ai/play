"""The public entry points and Android presentation resources belong to Plugin."""
from pathlib import Path
import re
import unittest
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parents[1]
OLD_NAME = re.compile(r"mobilerun|droidrun", re.IGNORECASE)


class PublicBrandTest(unittest.TestCase):
    def test_upstream_brand_assets_are_not_packaged(self):
        """The APK must not ship the adopted upstream logo artwork."""
        forbidden = {"logo.png", "portal.png", "Frame 27.png"}
        tracked = {
            path.name
            for path in ROOT.rglob("*")
            if path.is_file() and ".git" not in path.parts
        }
        self.assertTrue(forbidden.isdisjoint(tracked))

    def test_public_entry_points(self):
        for path in ["README.md", "ios/README.md", ".github/workflows/pr-test-build.yml",
                     ".github/workflows/build-and-release.yml", ".github/workflows/deploy-r2.yml"]:
            with self.subTest(path=path):
                self.assertIsNone(OLD_NAME.search((ROOT / path).read_text()))

    def test_localized_labels_and_resource_names(self):
        for path in (ROOT / "app/src/main/res").rglob("*.xml"):
            root = ElementTree.parse(path).getroot()
            for node in root:
                name = node.get("name", "")
                with self.subTest(path=path.name, name=name):
                    self.assertIsNone(OLD_NAME.search(name))
                    if node.tag == "string":
                        self.assertIsNone(OLD_NAME.search("".join(node.itertext())))

    def test_handset_source_keeps_vendor_names_at_compatibility_boundaries(self):
        # Existing installations retain their Android components, PendingIntents,
        # preference files and SQLite store. External auth/model values are opaque.
        component = r"Mobilerun(?:AccessibilityService|ContentProvider|NotificationListener|KeyboardIME)"
        wire = re.compile(
            r"\bcom\.mobilerun\.portal\b|" + component + r"\b|"
            r"\bmobilerun_(?:config|device|secrets|sms|audio|triggers)\b|"
            r"\bmobilerun-sms-(?:result|\$origin-result)\b|"
            r"\b(?:api|cloud)\.mobilerun\.ai\b|"
            r"\bmobilerun-portal\b|\bmobilerun/mobile-agent-fast\b"
        )
        for path in (ROOT / "app/src/main").rglob("*"):
            if path.suffix not in {".xml", ".java", ".kt"}:
                continue
            with self.subTest(path=path.relative_to(ROOT)):
                self.assertIsNone(OLD_NAME.search(re.sub(component, "", str(path.relative_to(ROOT)))))
                for number, line in enumerate(path.read_text().splitlines(), 1):
                    if OLD_NAME.search(line):
                        self.assertIsNone(OLD_NAME.search(wire.sub("", line)), f"{path.name}:{number}")
