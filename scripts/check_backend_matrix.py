"""Check Gradle's generated Android routing constants for default and self-hosted builds."""
import argparse
import hashlib
import re
import subprocess
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
CONFIG = ROOT / "app/build/generated/source/buildConfig/debug/earth/plugin/portal/BuildConfig.java"
PLUGIN = ("https://api.plugin.earth/v1/b2cuser", "https://live.plugin.earth/v1/plugin/runtime")
CUSTOM = ("https://identity.example.org/v1/b2cuser", "https://runtime.example.org/v1/plugin/runtime")


def check(gradle, flags):
    def generate(properties):
        return subprocess.run(
            [gradle, *flags, *properties, ":app:generateDebugBuildConfig", "-x", "prepareSpeech"],
            cwd=ROOT, text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
        )

    for expected in [PLUGIN, CUSTOM, (CUSTOM[0], CUSTOM[1] + "/second")]:
        props = [] if expected == PLUGIN else [
            f"-PpluginIdentityBaseUrl={expected[0]}", f"-PpluginRuntimeBaseUrl={expected[1]}",
        ]
        result = generate(props)
        if result.returncode:
            raise RuntimeError(result.stdout)
        constants = dict(re.findall(r'public static final String (\w+) = "([^"]+)";', CONFIG.read_text()))
        if expected != PLUGIN:
            digest = hashlib.sha256("\n".join(expected).encode()).hexdigest()[:32]
            expected_package = "earth.plugin.android.backend.b" + digest
        else:
            expected_package = "earth.plugin.android"
        actual = constants["PLUGIN_IDENTITY"], constants["PLUGIN_RUNTIME"], constants["APPLICATION_ID"]
        if actual != (*expected, expected_package):
            raise AssertionError((actual, expected, expected_package))
        print(f"Verified {actual[2]}")

    partial = generate([f"-PpluginIdentityBaseUrl={CUSTOM[0]}"])
    if partial.returncode == 0 or "Set pluginIdentityBaseUrl and pluginRuntimeBaseUrl together." not in partial.stdout:
        raise AssertionError("Gradle must reject a partial endpoint pair before emitting an APK")
    print("Verified Gradle rejects a partial backend configuration")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--gradle", default=str(ROOT / "gradlew"))
    args, flags = parser.parse_known_args()
    check(args.gradle, flags)
