"""Check or update the packaged remote-job grant from its Android-owned profile."""
import argparse
import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
JAVA_PATH = Path("src/main/java/earth/plugin/portal/PortalJobGrant.java")
OPERATOR_PATH = Path("packages/opencode/src/plugin-agent/android/portal-job-grant.json")


def stock_step_limits():
    source = ROOT / "app/src/main/java/earth/plugin/portal/taskprompt"
    def constant(file, name):
        matches = re.findall(r"^\s*const val " + name + r" = ([0-9_]+)\s*$",
                             (source / file).read_text(), re.MULTILINE)
        if len(matches) != 1:
            raise ValueError(f"Review the upstream {name} declaration in {file}")
        return int(matches[0].replace("_", ""))
    settings = "TaskPromptSettingsConstraints.kt"
    return {"min": constant(settings, "MIN_MAX_STEPS"),
            "max": constant(settings, "MAX_MAX_STEPS"),
            "default": constant("PortalCloudClient.kt", "DEFAULT_MAX_STEPS")}


def render(profile, limits):
    operations = profile["operations"]
    if profile["version"] != 1:
        raise ValueError("Unsupported Portal grant version")
    cases = []
    recipients = []
    for method, operation in operations.items():
        recipient = operation["recipient"]
        if recipient not in {"NONE", "FOCUSED", "KEY"}:
            raise ValueError(f"Missing or unknown recipient for {method}")
        recipients.append(f"            case {json.dumps(method)}: return Recipient.{recipient};")
        required = operation.get("required", {})
        optional = operation.get("optional", {})
        if required.keys() & optional.keys():
            raise ValueError(f"Conflicting field declarations for {method}")
        # Count only required and actually present optional fields, rejecting all extra keys.
        count = str(len(required)) + "".join(
            f' + (params.containsKey({json.dumps(key)}) ? 1 : 0)' for key in optional)
        checks = [f"params.size() == {count}"]
        for key, kind in required.items():
            checks.append(f'{kind}(params.get({json.dumps(key)}))')
        for key, kind in optional.items():
            quoted = json.dumps(key)
            checks.append(f'(!params.containsKey({quoted}) || {kind}(params.get({quoted})))')
        cases.append(f'            case {json.dumps(method)}:\n                return ' +
                     "\n                        && ".join(checks) + ";")
    template = (ROOT / "contracts/PortalJobGrant.java.in").read_text()
    return (template.replace("@STEP_MIN@", str(limits["min"]))
            .replace("@STEP_MAX@", str(limits["max"]))
            .replace("@STEP_DEFAULT@", str(limits["default"]))
            .replace("@METHODS@", ", ".join(map(json.dumps, operations)))
            .replace("@KEYS@", ", ".join(map(str, profile["keyCodes"])))
            .replace("@RECIPIENTS@", "\n".join(recipients))
            .replace("@CASES@", "\n".join(cases))).encode()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--appserver", type=Path, help="plugin-agent-appserver directory")
    parser.add_argument("--operator", type=Path, help="harness repository root")
    parser.add_argument("--write", action="store_true")
    args = parser.parse_args()
    raw = (ROOT / "contracts/portal-job-grant.json").read_bytes()
    profile = json.loads(raw)
    limits = stock_step_limits()
    java = render(profile, limits)
    targets = {ROOT / "app" / JAVA_PATH: java}
    if args.appserver:
        targets[args.appserver / JAVA_PATH] = java
    if args.operator:
        targets[args.operator / OPERATOR_PATH] = (json.dumps({**profile, "taskSteps": limits}, indent=2) + "\n").encode()
    for path, expected in targets.items():
        if path.exists() and path.read_bytes() == expected:
            continue
        if not args.write:
            raise SystemExit(f"Stale or missing Portal grant: {path}")
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(expected)


if __name__ == "__main__":
    main()
