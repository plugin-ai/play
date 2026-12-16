import unittest
from unittest.mock import patch
from relaunch import ACCESS, snapshot, assistant_role, check_unchanged, resumed_activity, walk

class RelaunchTest(unittest.TestCase):
    def test_uses_foreground_users_role(self):
        dump = "user_id=0\n name=android.app.role.ASSISTANT\n holders=plugin\nuser_id=10\n name=android.app.role.ASSISTANT\n holders=google"
        self.assertEqual(assistant_role(dump, "0"), "plugin")
        self.assertEqual(assistant_role(dump, "10"), "google")
        with self.assertRaises(ValueError):
            assistant_role(dump, "11")

    def test_service_switch_fails_even_when_role_does_not_change(self):
        before = dict(role="plugin", voice="plugin")
        with self.assertRaises(RuntimeError):
            check_unchanged(before, dict(role="plugin", voice="google"))

    def test_exit_evidence_includes_activity_instance(self):
        dump = " mResumedActivity: ActivityRecord{a23 u0 earth.plugin.android/.Activity t42}"
        self.assertEqual(resumed_activity(dump), ("a23", "earth.plugin.android/.Activity"))

    def test_walk_uses_only_launcher_home_and_back(self):
        current = "launcher"
        token = 1
        events = []
        def shell(*args):
            nonlocal current, token
            if args == ("am", "get-current-user"):
                return "0"
            if args == ("dumpsys", "activity", "activities"):
                return f"mResumedActivity: ActivityRecord{{{token} u0 {current}/.Main t42}}"
            if args == ("am", "start", "-W", "--user", "0", "-a", "android.intent.action.MAIN",
                        "-c", "android.intent.category.LAUNCHER", "-n",
                        "earth.plugin.android/com.mobilerun.portal.ui.MainActivity"):
                current = "earth.plugin.android"
                events.append("launcher")
                return "Status: ok"
            if args in (("input", "keyevent", "KEYCODE_HOME"), ("input", "keyevent", "KEYCODE_BACK")):
                current = "home"
                if args[-1] == "KEYCODE_BACK":
                    token += 1
                events.append(args[-1])
                return ""
            self.fail(f"Unexpected device mutation or probe: {args}")
        with patch("relaunch.snapshot", return_value={"assistant_role":"plugin", "live_voice":"google"}), patch("builtins.print"):
            walk(shell)
        self.assertEqual(events, ["launcher", "KEYCODE_HOME", "launcher", "KEYCODE_BACK", "launcher"])

    def test_pending_accessibility_bind_is_not_a_live_service(self):
        def record(user, process, flags):
            return (f"  * ServiceRecord{{0123 u{user} {ACCESS}}}\n"
                    f"    app={process}\n      {flags}\n"
                    f"      ConnectionRecord{{abcd u{user} CR FGSA {ACCESS}:@abc}}\n")
        pending = record("0", "null", "requested=false received=false hasBound=false")
        bound = record("0", "ProcessRecord{123}", "requested=true received=true hasBound=true")
        other = bound.replace(" u0 ", " u10 ")
        def observe(services):
            def shell(*args):
                if args[:2] == ("dumpsys", "activity"):
                    return services
                if args[:2] == ("dumpsys", "role"):
                    return "user_id=0\n name=android.app.role.ASSISTANT\n holders=test"
                if args[:2] == ("dumpsys", "voiceinteraction"):
                    return "mUser=0\nmComponent=test\nmBound=true mService=Voice@123"
                return ACCESS
            return snapshot(shell, "0")["accessibility_bound"]
        self.assertFalse(observe(pending + other))
        self.assertTrue(observe(bound))
