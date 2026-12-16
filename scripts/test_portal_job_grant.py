import json
import subprocess
import sys
import tempfile
import unittest

from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
PROFILE = ROOT / "contracts/portal-job-grant.json"
JAVA = Path("app/src/main/java/earth/plugin/portal/PortalJobGrant.java")
SYNC = ROOT / "scripts/sync_portal_job_grant.py"


class GrantDistributionTest(unittest.TestCase):
    def test_shipped_policy_is_current_and_cannot_drift_between_consumers(self):
        with tempfile.TemporaryDirectory() as directory:
            server, operator = (Path(directory) / name for name in ("server", "operator"))
            java = server / "src/main/java/earth/plugin/portal/PortalJobGrant.java"
            profile = operator / "packages/opencode/src/plugin-agent/android/portal-job-grant.json"
            java.parent.mkdir(parents=True)
            profile.parent.mkdir(parents=True)
            args = [sys.executable, str(SYNC), "--appserver", str(server), "--operator", str(operator)]
            subprocess.run([sys.executable, str(SYNC)], check=True)
            subprocess.run(args + ["--write"], check=True)
            self.assertEqual(java.read_bytes(), (ROOT / JAVA).read_bytes())
            projected = json.loads(profile.read_text())
            self.assertEqual(projected.pop("taskSteps"), {"min": 1, "max": 1000, "default": 100})
            self.assertEqual(projected, json.loads(PROFILE.read_text()))
            subprocess.run(args, check=True)
            java.write_text(java.read_text().replace("case \"swipe\":", "case \"drift\":"))
            self.assertNotEqual(subprocess.run(args, capture_output=True).returncode, 0)
            java.write_bytes((ROOT / JAVA).read_bytes())
            profile.write_text("{}")
            self.assertNotEqual(subprocess.run(args, capture_output=True).returncode, 0)
