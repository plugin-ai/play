"""Run build-profile contract tests with the same JDK used for Gradle."""
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

class BackendProfileTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(cls.temp.cleanup)
        main = Path(cls.temp.name) / "Probe.java"
        main.write_text("""
import earth.plugin.build.BackendProfile;
public class Probe {
    public static void main(String[] args) {
        BackendProfile p = BackendProfile.resolve(args[0].equals("-") ? null : args[0],
                args[1].equals("-") ? null : args[1]);
        System.out.println(p.identity + "\\n" + p.runtime + "\\n" + p.applicationId);
    }
}
""")
        subprocess.run(["javac", "-d", cls.temp.name, str(ROOT/"buildSrc/src/main/java/earth/plugin/build/BackendProfile.java"), str(main)], check=True)

    def resolve(self, identity="-", runtime="-", valid=True):
        result = subprocess.run(["java", "-cp", self.temp.name, "Probe", identity, runtime], text=True, capture_output=True)
        self.assertEqual(result.returncode == 0, valid, (identity, runtime, result.stderr))
        return result.stdout.splitlines()

    def test_default_and_equivalent_explicit_pair_keep_installed_identity(self):
        default = self.resolve()
        self.assertEqual(default, ["https://api.plugin.earth/v1/b2cuser", "https://live.plugin.earth/v1/plugin/runtime", "earth.plugin.android"])
        self.assertEqual(default, self.resolve("HTTPS://API.PLUGIN.EARTH:443/v1/b2cuser/", default[1]))

    def test_authority_is_specific_to_the_normalized_pair_and_supports_reverse_proxy_mounts(self):
        one = self.resolve("HTTPS://ID.Example.ORG:443/proxy/v1/identity/", "https://jobs.example.org:8443/runtime/")
        self.assertEqual(one[:2], ["https://id.example.org/proxy/v1/identity", "https://jobs.example.org:8443/runtime"])
        self.assertRegex(one[2], r"^earth\.plugin\.android\.backend\.b[0-9a-f]{32}$")
        self.assertEqual(one, self.resolve(one[0], one[1]))
        self.assertNotEqual(one[2], self.resolve(one[0], one[1] + "/other")[2])
        self.assertNotEqual(one[2], self.resolve(one[0] + "/other", one[1])[2])

    def test_bad_or_mixed_backends_fail_before_build(self):
        good = "https://selfhost.example/control"
        for bad in ["-", "", "http://host/path", "https://u:p@host/path", "https://host/path?q=p", "https://host/path#f",
                    "https://host/a/../b", "https://host/%2e%2e/b", "https://host//x", "https://host:0", "https://host:65536",
                    "https://host:/path", "https://host/\\bad", " https://host/path", "https://host/%2Fother"]:
            with self.subTest(bad=bad):
                self.resolve(bad, good, valid=False)
                self.resolve(good, bad, valid=False)
        self.resolve("https://api.plugin.earth/v1/b2cuser", good, valid=False)
        self.resolve(good, "https://live.plugin.earth/v1/plugin/runtime", valid=False)

if __name__ == "__main__":
    unittest.main()
