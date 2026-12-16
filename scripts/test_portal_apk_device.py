import unittest
from check_portal_apk import verify_binding


class InstalledExecutorTest(unittest.TestCase):
    fork = "earth.plugin.android/com.mobilerun.portal.service.MobilerunAccessibilityService"
    upstream = "com.mobilerun.portal/com.mobilerun.portal.service.MobilerunAccessibilityService"

    def test_fork_bound_in_selected_user(self):
        bindings = (f"  * ServiceRecord{{abc u0 {self.fork}}}\n"
                    "      requested=true received=true hasBound=true doRebind=false\n"
                    f"          ConnectionRecord{{123 u0 CR {self.fork}:@456}}")
        verify_binding(self.fork, 0, self.fork, bindings)

    def test_pending_or_stale_connection_cannot_pass(self):
        stale = f"  * ConnectionRecord{{123 u0 CR {self.fork}:@456}}"
        pending = f"  * ServiceRecord{{abc u0 {self.fork}}}\n    requested=true received=false hasBound=false"
        for dump in (stale, pending + "\n" + stale):
            with self.assertRaises(ValueError):
                verify_binding(self.fork, 0, self.fork, dump)

    def test_other_installation_same_class_does_not_qualify(self):
        with self.assertRaises(ValueError):
            verify_binding(self.fork, 0, self.upstream, f"ConnectionRecord{{123 u0 CR {self.upstream}:@456}}")

    def test_grant_alone_or_binding_for_another_profile_does_not_qualify(self):
        for bindings in ("", f"ConnectionRecord{{123 u10 CR {self.fork}:@456}}"):
            with self.assertRaises(ValueError):
                verify_binding(self.fork, 0, self.fork, bindings)
