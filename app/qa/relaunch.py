"""Measure ordinary launcher transitions without modifying Android service selections."""
import argparse
import json
import re
import subprocess
import time

from device_observations import field, flag

PACKAGE = 'earth.plugin.android'
ACTIVITY = PACKAGE + '/com.mobilerun.portal.ui.MainActivity'
ACCESS = PACKAGE + '/com.mobilerun.portal.service.MobilerunAccessibilityService'


def assistant_role(dump, user):
    for block in re.split(r'(?=^\s*user_id=)', dump, flags=re.M):
        if re.match(r'\s*user_id=' + re.escape(user) + r'\b', block):
            match = re.search(r'name=android\.app\.role\.ASSISTANT\s+holders=([^\n}]*)', block)
            if match:
                return match[1].strip()
    raise ValueError("Could not measure Assistant role for the current user")


def resumed_activity(dump):
    match = re.search(r'(?:topResumedActivity|mResumedActivity)[:=]\s*ActivityRecord\{(\w+) u\d+ (\S+) ', dump)
    if not match:
        raise ValueError("No resumed activity")
    return match[1], match[2]


def check_unchanged(before, after):
    changed = [key for key in before if before[key] != after[key]]
    if changed:
        raise RuntimeError("Changed Android state: " + ", ".join(changed))


def accessibility_bound(services, user):
    # Android creates a ConnectionRecord before the service process receives a binder.
    for record in re.split(r'^\s*\* ServiceRecord\{', services, flags=re.M)[1:]:
        header, _, body = record.partition('\n')
        if re.search(r'\bu' + re.escape(user) + r'\s+' + re.escape(ACCESS) + r'(?=[\s}])', header):
            process = field(body, 'app')
            if process == 'null':
                return False
            if not process.startswith('ProcessRecord{'):
                raise ValueError("Unrecognized accessibility process")
            # A flag from one intent binding cannot complete another binding.
            bindings = re.split(r'^\s*\* IntentBindRecord\{', body, flags=re.M)
            candidates = bindings[1:] or bindings
            for binding in candidates:
                received = flag(binding, 'received')
                bound = flag(binding, 'hasBound')
                if received and bound:
                    return True
            return False
    if 'ACTIVITY MANAGER SERVICES' in services and '(nothing)' in services:
        return False
    raise ValueError("Could not verify the requested accessibility service")


def voice_binding(dump, user):
    lines = dump.expandtabs().splitlines()
    headers = [line for line in lines if re.match(r'^\s*mUser\s*=', line)]
    if len(headers) != 1:
        raise ValueError("Cannot identify active voice interactor")
    depth = len(headers[0]) - len(headers[0].lstrip())
    dump = '\n'.join(line for line in lines if len(line) - len(line.lstrip()) == depth)
    if field(dump, 'mUser') != user:
        raise ValueError("Voice interactor belongs to another user")
    component = field(dump, 'mComponent')
    bound = flag(dump, 'mBound')
    binder = field(dump, 'mService', optional=True)
    if bound and binder is None:
        raise ValueError("Cannot verify the voice service binder")
    return component, bound and binder != 'null'


def snapshot(shell, user):
    def setting(key):
        return shell('settings', '--user', user, 'get', 'secure', key).strip()
    services = shell('dumpsys', 'activity', 'services', ACCESS)
    voice = shell('dumpsys', 'voiceinteraction')
    component, bound = voice_binding(voice, user)
    return {
        'accessibility_enabled': ACCESS in setting('enabled_accessibility_services').split(':'),
        'accessibility_bound': accessibility_bound(services, user),
        'assistant_role': assistant_role(shell('dumpsys', 'role'), user),
        'assistant': setting('assistant'),
        'selected_voice': setting('voice_interaction_service'),
        'live_voice': component,
        'voice_bound': bound,
    }


def walk(shell):
    user = shell('am', 'get-current-user').strip()
    before = snapshot(shell, user)

    def observe(stage):
        current = snapshot(shell, user)
        print(json.dumps(dict(stage=stage, user=user, **current)), flush=True)
        check_unchanged(before, current)

    def activities():
        return shell('dumpsys', 'activity', 'activities')

    def wait_foreground(in_plugin):
        until = time.monotonic() + 8
        while time.monotonic() < until:
            dump = activities()
            try:
                token, activity = resumed_activity(dump)
            except ValueError:
                time.sleep(0.2)
                continue
            if activity.startswith(PACKAGE + '/') == in_plugin:
                return token
            time.sleep(0.2)
        raise RuntimeError("Android did not complete the expected activity transition")

    def launch():
        result = shell('am', 'start', '-W', '--user', user, '-a', 'android.intent.action.MAIN',
                       '-c', 'android.intent.category.LAUNCHER', '-n', ACTIVITY)
        if re.search(r'^\s*(?:Error|Exception|SecurityException)\b', result, re.I | re.M):
            raise RuntimeError("Android rejected the launcher intent")
        return wait_foreground(True)

    print(json.dumps(dict(stage="baseline", user=user, **before)), flush=True)
    launch()
    observe("opened")
    shell('input', 'keyevent', 'KEYCODE_HOME')
    wait_foreground(False)
    observe("background")
    token = launch()
    observe("returned")
    shell('input', 'keyevent', 'KEYCODE_BACK')
    wait_foreground(False)
    observe("left_via_back")
    reopened = launch()
    observe("reopened")
    if reopened == token:
        raise RuntimeError("Back retained the activity instance. Only background/return verified.")
    print("Back exited the old activity. Relaunch created a new instance.")


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--serial', required=True)
    args = parser.parse_args()

    def shell(*command):
        return subprocess.check_output(['adb', '-s', args.serial, 'shell', *command],
                                       text=True, timeout=20)
    walk(shell)
