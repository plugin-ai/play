import unittest
from unittest.mock import patch

import locked_voice_walk as walk


class LockedVoiceEvidenceTest(unittest.TestCase):
    policy = """  KeyguardServiceDelegate
    showing=true
    showingAndNotOccluded=true
    secure=true
    currentUser=0
  WindowManager:
    showing=false
"""

    def test_secondary_user_lock_is_insufficient(self):
        trust = '''User "Owner" (id=0, flags=13) (current): trusted=0, deviceLocked=0
User "Work" (id=10, flags=30): trusted=0, deviceLocked=1'''
        self.assertFalse(walk.secure_keyguard_visible("0", trust, self.policy))
        self.assertTrue(walk.secure_keyguard_visible("0", trust.replace("deviceLocked=0", "deviceLocked=1"), self.policy))

    def test_evidence_must_describe_same_visible_secure_keyguard(self):
        trust = 'User "Owner" (id=0, flags=13) (current): trusted=0, deviceLocked=1'
        for change in ["secure=false", "showingAndNotOccluded=false", "currentUser=10"]:
            field = change.split("=")[0]
            with self.subTest(change=change):
                modified = "\n".join(line[:len(line) - len(line.lstrip())] + change if line.strip().startswith(field + "=")
                                     else line for line in self.policy.splitlines())
                self.assertFalse(walk.secure_keyguard_visible("0", trust, modified))

    def test_reply_belongs_to_its_utterance(self):
        def msg(role, text, **kwargs):
            return {"role": role, "parts": [{"text": text}], **kwargs}

        final = {"kind": "FINAL_RESPONSE", "state": "COMMITTED"}
        messages = [msg("USER", "first"), msg("USER", "second"),
                    msg("ASSISTANT", "stale", kind="FINAL_RESPONSE", state="DRAFT"),
                    msg("ASSISTANT", "working", kind="STATUS", state="COMMITTED"),
                    msg("ASSISTANT", "answer two", **final)]
        self.assertEqual(list(walk.committed_exchanges(messages)), [("second", "answer two")])

    def test_distinct_admitted_jobs_each_supply_their_own_saved_answer(self):
        def conversation(prompt, answer):
            return {"messages": [
                {"role": "USER", "parts": [{"text": prompt}]},
                {"role": "ASSISTANT", "kind": "FINAL_RESPONSE", "state": "COMMITTED",
                 "parts": [{"text": answer}]},
            ]}
        runtime = "https://fixture.test"
        responses = {
            runtime + "/agents?limit=40": {"agents": [{"agentId": v} for v in ["old", "a", "b"]]},
            runtime + "/agents/a/thread": conversation("What is seven plus six?", "13"),
            runtime + "/agents/b/thread": conversation("What is twice thirteen?", "26"),
        }
        with patch.object(walk, "request", side_effect=lambda url, token: responses[url]):
            walk.assert_answers("fixture", {"old"}, runtime)
            responses[runtime + "/agents/a/thread"] = conversation("What is seven plus six?", "26")
            with self.assertRaises(AssertionError):
                walk.assert_answers("fixture", {"old"}, runtime)

    def test_voice_walk_observes_capture_turns_independent_of_recognizer(self):
        self.assertTrue(walk.capture_ready(["Listening on device…"], 0, False))
        self.assertTrue(walk.capture_ready(["Listening with Ollama…"], 0, False))
        self.assertFalse(walk.capture_ready(["Listening…"], 0, True))
        self.assertTrue(walk.capture_ready(["Listening…", "Listening on device…"], 0, True))
        self.assertFalse(walk.capture_ready(["Listening…", "Listening on device…"], 1, False))
        self.assertFalse(walk.capture_ready(["Listening…", "Speaking…"], 1, False))
        self.assertTrue(walk.capture_ready(["Listening…", "Speaking…", "Listening on device…"], 1, False))
