import asyncio
import ssl
import tempfile
import unittest
from pathlib import Path

import portal_local_qa


class LocalQaTransportTest(unittest.IsolatedAsyncioTestCase):
    async def test_rebuilt_apk_reopens_through_already_running_bridge(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            portal_local_qa.prepare_tls(root)
            ca = root / "res/raw/portal_qa_ca.pem"
            old_client = ssl.create_default_context(cafile=str(ca))

            requests = []

            async def read_result(reader, writer):
                request = await reader.readuntil(b"\r\n\r\n")
                requests.append(request.splitlines()[0])
                writer.write(b"original saved result")
                await writer.drain()
                writer.close()
                await writer.wait_closed()

            async with await asyncio.start_server(read_result, "127.0.0.1", 0) as runtime:
                async with await portal_local_qa.bridge(root, runtime.sockets[0].getsockname()[1], 0) as proxy:
                    port = proxy.sockets[0].getsockname()[1]

                    async def reopen(client):
                        reader, writer = await asyncio.open_connection(
                            "127.0.0.1", port, ssl=client, server_hostname="localhost")
                        try:
                            writer.write(b"GET /jobs/original/result HTTP/1.0\r\n\r\n")
                            await writer.drain()
                            return await reader.read()
                        finally:
                            writer.close()
                            await writer.wait_closed()

                    self.assertEqual(await reopen(old_client), b"original saved result")
                    ca.unlink()  # A clean build generates a new trust bundle.
                    portal_local_qa.prepare_tls(root)
                    new_client = ssl.create_default_context(cafile=str(ca))
                    self.assertEqual(await reopen(new_client), b"original saved result")
                    with self.assertRaises(ssl.SSLCertVerificationError):
                        await reopen(old_client)
                    self.assertEqual(requests, [b"GET /jobs/original/result HTTP/1.0"] * 2)

    async def test_apk_trusts_only_its_build_ca_and_reaches_the_loopback_runtime(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            portal_local_qa.prepare_tls(root)
            public = root / "res/raw/portal_qa_ca.pem"
            self.assertEqual([public], list((root / "res/raw").iterdir()))
            self.assertNotIn(b"PRIVATE KEY", public.read_bytes())
            first = public.read_bytes()
            portal_local_qa.prepare_tls(root)
            self.assertEqual(first, public.read_bytes())

            async def backend(reader, writer):
                self.assertEqual(b"GET /v1/plugin/runtime/check HTTP/1.0\r\n\r\n", await reader.readuntil(b"\r\n\r\n"))
                writer.write(b"HTTP/1.0 200 OK\r\nContent-Length: 2\r\n\r\nok")
                await writer.drain()
                writer.close()

            async with await asyncio.start_server(backend, "127.0.0.1", 0) as runtime:
                port = runtime.sockets[0].getsockname()[1]
                async with await portal_local_qa.bridge(root, port, 0) as proxy:
                    listen = proxy.sockets[0].getsockname()[1]
                    with self.assertRaises(ssl.SSLCertVerificationError):
                        await asyncio.open_connection("127.0.0.1", listen, ssl=ssl.create_default_context(), server_hostname="localhost")
                    client = ssl.create_default_context(cafile=str(public))
                    reader, writer = await asyncio.open_connection("127.0.0.1", listen, ssl=client, server_hostname="localhost")
                    writer.write(b"GET /v1/plugin/runtime/check HTTP/1.0\r\n\r\n")
                    await writer.drain()
                    self.assertTrue((await reader.read()).endswith(b"\r\n\r\nok"))
                    writer.close()
                    await writer.wait_closed()


if __name__ == "__main__":
    unittest.main()
