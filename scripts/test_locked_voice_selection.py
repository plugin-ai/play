"""Guard against routing assistant enrollment to the speech input settings."""
import unittest
from pathlib import Path

APP = Path(__file__).resolve().parents[1] / "app/src/main/java/earth/plugin/android"


class LockedVoiceSelectionTest(unittest.TestCase):
    def test_enrollment_requests_the_invocation_role(self):
        source = (APP / "VoiceSettingsActivity.java").read_text()
        self.assertNotIn("Settings.ACTION_VOICE_INPUT_SETTINGS", source,
                         "Changing speech input does not select the invoking assistant")
        self.assertIn("createRequestRoleIntent(RoleManager.ROLE_ASSISTANT)", source)

    def test_device_provider_selection_does_not_assume_a_vendor(self):
        source = (APP / "SpeechEngine.java").read_text()
        self.assertNotIn("com.google.android", source)
        self.assertIn("createOnDeviceSpeechRecognizer", source)
        self.assertNotIn("com.google.android", (APP.parents[5] / "qa/locked_voice_walk.py").read_text())

    def test_audio_timeouts_do_not_end_a_running_task_observation(self):
        service = (APP / "VoiceSessionService.java").read_text()
        conversation = (APP / "VoiceConversation.java").read_text()
        self.assertNotIn("postDelayed(this::stopSelf", service)
        wait = conversation.split("private void waitForAnswer", 1)[1].split("private void play", 1)[0]
        self.assertIn("releaseAudioWindow()", wait)
        self.assertIn("worker.shutdownNow()", conversation)
        self.assertIn("conversation.shutdown()", service)
