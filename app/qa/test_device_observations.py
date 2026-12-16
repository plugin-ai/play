import unittest

from unittest.mock import Mock
from relaunch import ACCESS, accessibility_bound, voice_binding
from locked_voice_walk import visible_keyguard, asleep, invoke_assistant


class DeviceObservations(unittest.TestCase):
    def test_live_voice_requires_binder_when_reported(self):
        dump = "mUser = 0\nmComponent = test/.Voice\nmService=null mBound = true"
        self.assertEqual(("test/.Voice", False), voice_binding(dump, "0"))
        self.assertEqual(("test/.Voice", True), voice_binding(dump.replace("null", "Voice@123"), "0"))
        with self.assertRaises(ValueError):
            voice_binding(dump.replace("mBound", "unknown"), "0")

    def test_service_flags_can_be_reordered(self):
        dump = f"* ServiceRecord{{abc u0 {ACCESS}}}\n app = ProcessRecord{{abc}}\n hasBound = true requested=true received=true"
        self.assertTrue(accessibility_bound(dump, "0"))
        with self.assertRaises(ValueError):
            accessibility_bound("Permission Denial", "0")
        with self.assertRaises(ValueError):
            accessibility_bound(dump.replace("received=true", "vendorField=true"), "0")

    def test_visibility_can_be_proven_independently_of_credentials(self):
        dump = """ KeyguardServiceDelegate:
     currentUser = -10000
     showing = true
     occluded = false
     secure = false
     KeyguardStateMonitor
         mCurrentUserId=0
         mIsShowing=true
"""
        self.assertTrue(visible_keyguard("0", dump))
        self.assertFalse(visible_keyguard("10", dump))
        with self.assertRaises(ValueError):
            visible_keyguard("0", dump.replace("occluded", "unknown"))
        with self.assertRaises(ValueError):
            visible_keyguard("0", dump.replace("mIsShowing=true", "mIsShowing=false"))
        with self.assertRaises(ValueError):
            visible_keyguard("0", "Can't find service: window")

    def test_session_binding_does_not_substitute_for_assistant_binding(self):
        dump = "  mUser=0\n  mComponent=plugin\n  mBound=true mService=null\n    mBound=true mService=Session@a"
        self.assertEqual(("plugin", False), voice_binding(dump, "0"))
        with self.assertRaises(ValueError):
            voice_binding(dump, "10")
        with self.assertRaises(ValueError):
            voice_binding("mUser=0\nmComponent=plugin\nmBound=true", "0")

    def test_overlay_can_cover_a_showing_lock_screen(self):
        policy = "KeyguardServiceDelegate\n  currentUser=0\n  showing=true\n  showingAndNotOccluded=true\n  occluded=true"
        with self.assertRaises(ValueError):
            visible_keyguard("0", policy)
        self.assertTrue(visible_keyguard("0", policy, allow_occluded=True))

    def test_variant_power_output_and_missing_service(self):
        self.assertTrue(asleep("  Wakefulness: Asleep"))
        self.assertFalse(asleep("mWakefulness=Awake"))
        with self.assertRaises(ValueError):
            asleep("No shell command implementation.")

    def test_assistant_command_requires_advertised_support(self):
        unsupported = Mock(return_value="No shell command implementation.")
        with self.assertRaises(ValueError):
            invoke_assistant(unsupported, "voice-service")
        unsupported.assert_called_once_with("cmd", "voiceinteraction", "help")
        supported = Mock(side_effect=["VoiceInteraction commands:\n  show", ""])
        invoke_assistant(supported, "voice-service")
        self.assertEqual(("cmd", "voiceinteraction", "show"), supported.call_args.args)
        with self.assertRaises(ValueError):
            invoke_assistant(Mock(return_value="Unknown command: keyevent"), "keyevent")
