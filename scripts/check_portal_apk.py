"""Check the installed artifact's application, launcher and device/voice services."""
import argparse
import re
import subprocess
from zipfile import ZipFile
from pathlib import Path


def check(apk, aapt, expected_package="earth.plugin.android"):
    def dump(kind, *args):
        return subprocess.check_output([aapt, "dump", kind, apk, *args], text=True)

    # The adopted Portal executor has no independent vendor billing authority.
    with ZipFile(apk) as archive:
        contract = (Path(__file__).resolve().parents[1] / "contracts/portal-job-grant.json").read_bytes()
        if "assets/portal-job-grant.json" not in archive.namelist() or archive.read("assets/portal-job-grant.json") != contract:
            raise ValueError("APK does not contain the canonical device tool contract")
        for name in archive.namelist():
            if re.fullmatch(r"classes(?:[0-9]+)?\.dex", name) and b"/api/commerce/balance" in archive.read(name):
                raise ValueError("Retired upstream balance client remains in the APK")

    manifest = dump("xmltree", "AndroidManifest.xml")
    summary = dump("badging")
    if re.findall(r"^package: name='([^']+)'", summary, re.MULTILINE) != [expected_package]:
        raise ValueError(f"Expected installation package {expected_package}")
    providers = re.findall(r"^\s*E: provider[^\n]*\n((?:[ \t]*A:[^\n]*\n)+)", manifest, re.MULTILINE)
    portal = [block for block in providers if '"com.mobilerun.portal.service.MobilerunContentProvider"' in block]
    authority = r'android:authorities(?:\([^)]*\))?="([^"]+)"'
    if len(portal) != 1 or re.findall(authority, portal[0]) != [expected_package]:
        raise ValueError(f"Missing Portal provider authority {expected_package}")
    if re.findall(r"launchable-activity: name='([^']+)'", summary) != [
        "com.mobilerun.portal.ui.MainActivity"
    ]:
        raise ValueError("Portal must own the Plugin launcher")
    if any(component in manifest for component in ("com.mobilerun.portal.service.ReverseConnectionService",
                                                    "com.mobilerun.portal.service.ReverseConnectionRestartReceiver",
                                                    "earth.plugin.portal.service.ReverseConnectionService",
                                                    "earth.plugin.portal.service.ReverseConnectionRestartReceiver")):
        raise ValueError("Legacy unscoped remote executor remains registered in Plugin APK")
    for component in (
        "com.mobilerun.portal.PortalApplication",
        "com.mobilerun.portal.service.MobilerunAccessibilityService",
        "earth.plugin.android.PluginAssistant",
        "earth.plugin.android.VoiceSessionService",
    ):
        if '"' + component + '"' not in manifest:
            raise ValueError(f"Missing component {component}")
    print("Verified Plugin APK with Portal launcher, executor and voice services")


def verify_binding(component, user, enabled, connections):
    package, _, service = component.partition("/")
    def expand(value):
        owner, _, name = value.partition("/")
        return owner + "/" + (owner + name if name.startswith(".") else name)

    if component not in {expand(entry) for entry in enabled.strip().split(":")}:
        raise ValueError(f"Accessibility is disabled for {component} in Android user {user}")
    names = [component]
    if service.startswith(package + "."):
        names.append(package + "/" + service[len(package):])
    component_pattern = "|".join(re.escape(name) for name in names)
    # ConnectionRecord entries can outlive an instrumented or killed service process.
    for block in re.split(r"(?m)^  \* ", connections):
        header = block.partition("\n")[0]
        if not re.match(rf"ServiceRecord\{{\S+ u{user} (?:{component_pattern})\}}", header):
            continue
        if re.search(r"\brequested=true received=true hasBound=true\b", block):
            return
    raise ValueError(f"Android has no live binding for {component} in user {user}")


def check_device(serial, user, package):
    def shell(*args):
        return subprocess.check_output(["adb", "-s", serial, "shell", *args], text=True)

    component = package + "/com.mobilerun.portal.service.MobilerunAccessibilityService"
    enabled = shell("settings", "--user", str(user), "get", "secure", "enabled_accessibility_services")
    services = shell("dumpsys", "activity", "services", package)
    verify_binding(component, user, enabled, services)
    print(f"Verified bound Portal executor in {package}, Android user {user}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk")
    parser.add_argument("--expected-package", default="earth.plugin.android")
    parser.add_argument("--aapt", default="aapt")
    parser.add_argument("--serial", help="Also verify the executor on this enrolled device")
    parser.add_argument("--user", type=int, help="Android user ID on the selected device")
    args = parser.parse_args()
    if (args.serial is None) != (args.user is None):
        parser.error("--serial and --user must be supplied together")
    check(args.apk, args.aapt, args.expected_package)
    if args.serial:
        check_device(args.serial, args.user, args.expected_package)
