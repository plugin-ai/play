import unittest
from contextlib import ExitStack
from unittest.mock import AsyncMock, patch
from urllib.parse import parse_qs, urlparse

import check_event_streams as smoke


class LocalEventSmokeTest(unittest.IsolatedAsyncioTestCase):
    async def test_default_walk_exercises_both_local_formats_without_cloud_configuration(self):
        args = smoke.build_arg_parser().parse_args(["--adb-device", "fixture"])
        clients = []

        async def connect(transport, uri, expect_legacy, timeout):
            query = parse_qs(urlparse(uri).query)
            self.assertEqual(query["token"], ["fixture-token"])
            self.assertEqual(query.get("eventFormat"), None if expect_legacy else ["rpc"])
            client = AsyncMock()
            client.recorder.transport = transport
            clients.append(client)
            return client

        with ExitStack() as stack:
            def stub(name, **kwargs):
                return stack.enter_context(patch.object(smoke, name, **kwargs))

            # The shell boundary is fail-closed for unanticipated device operations.
            stub("run_subprocess", side_effect=AssertionError("Unexpected adb command"))
            enable = stub("ensure_websocket_server_enabled_via_adb")
            stub("fetch_token_from_adb", return_value="fixture-token")
            stub("adb_forward")
            cleanup = stub("adb_forward_remove")
            stub("post_notification")
            stub("launch_settings")
            stub("go_home")
            stub("write_jsonl_log")
            stub("print_summary")
            stub("connect_local_client", side_effect=connect)
            checks = stub("expect_event", return_value=smoke.CheckResult("event", True, "ok"))
            stack.enter_context(patch.object(smoke.asyncio, "sleep", new_callable=AsyncMock))
            self.assertEqual(await smoke.main_async(args), 0)

        enable.assert_called_once_with("fixture", args.local_port)
        cleanup.assert_called_once_with("fixture", args.local_port)
        self.assertEqual({(c.args[1], c.args[2]) for c in checks.await_args_list}, {
            (transport, event)
            for transport in ("local_default", "local_rpc")
            for event in ("notification", "app_entered")
        })
        self.assertEqual(len(clients), 2)
        for client in clients:
            client.stop.assert_awaited_once()
