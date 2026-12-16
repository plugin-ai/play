"""The public Android account entry must not regain a browser or loopback transport."""
import unittest
from pathlib import Path
from xml.etree import ElementTree

MAIN = Path(__file__).resolve().parents[1] / "app/src/main"
IDENTITY = MAIN / "java/earth/plugin/android"

class NativeEntryTest(unittest.TestCase):
    def test_native_entry_has_no_browser_return(self):
        manifest = ElementTree.parse(MAIN / "AndroidManifest.xml")
        components = [a.get("{http://schemas.android.com/apk/res/android}name")
                      for a in manifest.findall(".//activity")]
        self.assertNotIn("earth.plugin.android.GoogleSignInReturnActivity", components)
        self.assertFalse((IDENTITY / "NativeGoogleSignIn.java").exists())
        self.assertNotIn("Intent.ACTION_VIEW", (IDENTITY / "VoiceSettingsActivity.java").read_text())

    def test_voice_settings_names_the_account_being_signed_out(self):
        settings = (IDENTITY / "VoiceSettingsActivity.java").read_text()
        self.assertIn('button("Sign out of Plugin",this::logout)', settings)

if __name__ == "__main__":
    unittest.main()
