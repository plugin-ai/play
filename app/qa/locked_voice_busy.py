"""Physical regression. Run on a configured Redmi during an existing voice call."""
import time

from locked_voice_walk import PACKAGE, command, locked, shell


def check():
    assert PACKAGE in shell("settings", "get", "secure", "voice_interaction_service")
    assert "source client=VOICE_COMMUNICATION" in shell("dumpsys", "audio").split("Audio event log: recording activity")[0]
    user = shell("am", "get-current-user")
    shell("input", "keyevent", "KEYCODE_SLEEP")
    time.sleep(1)
    assert "mWakefulness=Asleep" in shell("dumpsys", "power")
    assert locked(user)
    start = shell("date", "+%s")
    shell("input", "keyevent", "KEYCODE_ASSIST")
    for _ in range(30):
        logs = command("adb", "logcat", "-d", "-v", "epoch", "-s", "PluginVoice:I", "*:S")
        events = [line.split("PluginVoice: ", 1)[1] for line in logs.splitlines()
                  if "PluginVoice: " in line and float(line.split()[0]) >= float(start)]
        assert "Listening…" not in events and "Waiting for agent…" not in events, events
        if "Microphone in use by a call. Try again after the call." in events:
            assert locked(user)
            print("Locked invocation reported the busy microphone before capturing a command.")
            return
        time.sleep(.3)
    raise AssertionError("No busy microphone indication")


if __name__ == "__main__":
    check()
