"""Physical Android walk. Requires an unlocked setup-complete fixture, adb, and a Mac speaker near the phone."""
import argparse
import json
import os
import re
import subprocess
import tempfile
import time
import urllib.request

from device_observations import field, flag, section

PACKAGE = "earth.plugin.android"
RUNTIME = "https://live.plugin.earth/v1/plugin/runtime"
PHRASES = [
    "What is seven plus six? Answer in one short sentence.",
    "What is twice thirteen? Answer in one short sentence.",
]


def command(*args):
    return subprocess.check_output(args, text=True, timeout=20).strip()


def shell(*args):
    return command("adb", "shell", *args)


def request(url, token="", body=None):
    headers = {"Accept": "application/json", "User-Agent": "PluginAndroid-QA/0.1"}
    if token:
        headers["Authorization"] = "Bearer " + token
    encoded = None
    if body is not None:
        headers["Content-Type"] = "application/json"
        encoded = json.dumps(body).encode()
    req = urllib.request.Request(url, data=encoded, headers=headers)
    with urllib.request.urlopen(req, timeout=20) as response:
        return json.load(response)


def visible_keyguard(user, policy, require_secure=False, allow_occluded=False):
    direct, body = section(policy, "KeyguardServiceDelegate")
    owner = field(direct, "currentUser", optional=True)
    showing = flag(direct, "showing")
    if owner in (None, "-10000"):
        monitor, _ = section(body, "KeyguardStateMonitor")
        owner = field(monitor, "mCurrentUserId")
        if flag(monitor, "mIsShowing") != showing:
            raise ValueError("Keyguard monitor and delegate disagree on visibility")
    if owner != user or not showing:
        return False
    if require_secure and not flag(direct, "secure"):
        return False
    if allow_occluded:
        return showing
    visible = flag(direct, "showingAndNotOccluded", optional=True)
    occluded = flag(direct, "occluded", optional=True)
    if visible is None and occluded is None:
        raise ValueError("Cannot verify keyguard occlusion")
    if visible is not None and occluded == visible:
        raise ValueError("Keyguard occlusion observations disagree")
    return visible if visible is not None else not occluded


def secure_keyguard_visible(user, trust, policy):
    current = re.findall(r'^\s*User .*?\(id=(\d+),[^)]*\) \(current\):(.*)$', trust, re.M)
    if len(current) != 1:
        raise ValueError("Cannot verify current user in Android trust diagnostics")
    owner, state = current[0]
    return owner == user and flag(state.replace(',', ' '), 'deviceLocked') and visible_keyguard(user, policy, require_secure=True)


def locked(user):
    return (shell("am", "get-current-user") == user
            and secure_keyguard_visible(user, shell("dumpsys", "trust"), shell("dumpsys", "window", "policy")))


def asleep(power):
    values = set(re.findall(r'^\s*m?Wakefulness\s*[:=]\s*(\w+)', power, re.M | re.I))
    if len(values) != 1 or next(iter(values)).lower() not in {"asleep", "awake", "dreaming", "dozing"}:
        raise ValueError("Could not verify wakefulness")
    return values.pop().lower() == "asleep"


def committed_exchanges(messages):
    prompt = None
    for message in messages:
        text = " ".join(p.get("text", "") for p in message["parts"]).strip().lower()
        if message["role"].upper() == "USER":
            prompt = text
        elif (prompt and message["role"].upper() == "ASSISTANT" and
              message.get("kind") == "FINAL_RESPONSE" and message.get("state") == "COMMITTED"):
            yield prompt, text
            prompt = None


def assert_answers(token, prior_ids, runtime):
    # Assistant invocations originate independent task drafts. Pair each
    # committed answer with its own user turn in its admitted conversation.
    expected = [
        (r'\b(7|seven)\s*(plus|\+)\s*(6|six)\b', r'\b(13|thirteen)\b'),
        (r'\btwice (13|thirteen)\b', r'\b(26|twenty[ -]six)\b'),
    ]
    matches = [[] for _ in expected]
    for row in request(runtime + "/agents?limit=40", token)["agents"]:
        agent = row["agentId"]
        if agent in prior_ids:
            continue
        thread = request(runtime + "/agents/" + agent + "/thread", token)
        for prompt, answer in committed_exchanges(thread["messages"]):
            for index, (question, result) in enumerate(expected):
                if re.search(question, prompt) and re.search(result, answer):
                    matches[index].append(agent)
    if any(len(ids) != 1 for ids in matches):
        raise AssertionError("Expected one newly saved answer to each spoken task")
    print("Verified two spoken tasks and their committed answers in", *(ids[0] for ids in matches), flush=True)


def capture_ready(events, sent, force_fallback):
    if not events or events.count("Speaking…") != sent:
        return False
    listening = {"Listening…", "Listening on device…", "Listening with Ollama…"}
    if force_fallback and sent == 0:
        return "Listening…" in events[:-1] and events[-1] == "Listening on device…"
    return events[-1] in listening


def invoke_assistant(shell, route):
    if route == "keyevent":
        response = shell("input", "keyevent", "KEYCODE_ASSIST")
    elif route == "voice-service":
        help_text = shell("cmd", "voiceinteraction", "help")
        if not re.search(r'^\s*show(?:\s|$)', help_text, re.M):
            raise ValueError("The device does not advertise the voice-service show command")
        response = shell("cmd", "voiceinteraction", "show")
    else:
        raise ValueError("Unknown assistant invocation route")
    if re.search(r'unknown command|permission denial|securityexception|no shell command|^error:', response, re.I | re.M):
        raise ValueError("Android rejected the assistant invocation")
    print("Invoked assistant via", route, flush=True)


def walk(rank1, fallback, assist_route="keyevent"):
    runtime = "https://preprod-rank1-live.plugin.earth/v1/plugin/runtime" if rank1 else RUNTIME
    control = "https://preprod-control.plugin.earth" if rank1 else "https://api.plugin.earth"
    otp=os.environ["PLUGIN_QA_OTP"]
    phone=os.environ["PLUGIN_QA_PHONE"]
    token=request(control+"/v1/b2cuser/login",body={
        "mode":"PHONENUMBER_OTP","userType":"B2C_CUSTOMER","countryCode":"+91",
        "phoneNumber":phone,"otp":int(otp)})["token"]
    old={r["agentId"] for r in request(runtime+"/agents?limit=40",token)["agents"]}
    assert PACKAGE in shell("settings","get","secure","voice_interaction_service")
    print("APK",shell("pm","path",PACKAGE),flush=True)
    user = shell("am", "get-current-user")
    shell("input","keyevent","KEYCODE_HOME")
    shell("input","keyevent","KEYCODE_SLEEP")
    for _ in range(50):
        if locked(user):
            break
        time.sleep(1)
    assert locked(user)
    if not asleep(shell("dumpsys", "power")):
        raise AssertionError("Device did not enter sleep")
    with tempfile.TemporaryFile(mode="w+") as trace:
        watch = subprocess.Popen(["adb","logcat","-T","1","-v","epoch","-s",
                                  "PluginVoice:I","PluginVoiceProvider:I","*:S"], stdout=trace)
        try:
            started = int(shell("date","+%s"))
            invoke_assistant(shell, assist_route)
            sent = 0
            deadline = time.monotonic()+180
            while time.monotonic()<deadline:
                # Separate read offset so consuming a snapshot never moves logcat's write cursor.
                log = os.pread(trace.fileno(),os.fstat(trace.fileno()).st_size,0).decode(errors="replace")
                lines = [line for line in map(str.strip, log.splitlines()) if line[:1].isdigit() and float(line.split()[0])>=started]
                events = [line.split("PluginVoice:",1)[1].strip() for line in lines if "PluginVoice:" in line]
                if sent < len(PHRASES) and capture_ready(events, sent, fallback):
                    assert locked(user)
                    time.sleep(.45)
                    subprocess.run(["say","-v","Rishi","-r","145",PHRASES[sent]],check=True)
                    sent+=1
                if sent == len(PHRASES) and capture_ready(events, sent, fallback):
                    assert locked(user)
                    assert_answers(token,old,runtime)
                    return
                time.sleep(.15)
        finally:
            watch.terminate()
            watch.wait(timeout=5)
    raise AssertionError("Timed out before both replies reached Android playback completion")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--rank1", action="store_true")
    parser.add_argument("--fallback", action="store_true", help="leave the Android recognizer's first window silent")
    parser.add_argument("--assist-route", choices=("keyevent", "voice-service"), default="keyevent")
    args = parser.parse_args()
    walk(args.rank1, args.fallback, args.assist_route)
