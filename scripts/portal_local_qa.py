"""Prepare the localQa APK trust anchor and bridge its TLS connection to a loopback QA runtime."""
import argparse
import asyncio
import os
from pathlib import Path
import secrets
import ssl
import subprocess
import tempfile

PHONE_PORT = 28765


def prepare_tls(root):
    public = root / "res/raw/portal_qa_ca.pem"
    private = root / "host"
    leaf = private / "localhost.pem"
    key = private / "localhost.key"
    if public.is_file() and key.is_file() and leaf.is_file():
        check = subprocess.run(["openssl", "x509", "-checkend", "3600", "-noout", "-in", str(leaf)],
                               stdout=subprocess.DEVNULL)
        if check.returncode == 0:
            return
    public.parent.mkdir(parents=True, exist_ok=True)
    private.mkdir(parents=True, mode=0o700, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=private) as temporary:
        tmp = Path(temporary)
        cfg = tmp / "tls.cnf"
        cfg.write_text("""[req]
distinguished_name = name
[name]
[ca]
basicConstraints = critical,CA:TRUE,pathlen:0
keyUsage = critical,keyCertSign,cRLSign
subjectKeyIdentifier = hash
[server]
basicConstraints = critical,CA:FALSE
keyUsage = critical,digitalSignature,keyEncipherment
extendedKeyUsage = serverAuth
subjectKeyIdentifier = hash
authorityKeyIdentifier = keyid,issuer
subjectAltName = DNS:localhost,IP:127.0.0.1
""")

        def openssl(*args):
            subprocess.run(["openssl", *args], cwd=tmp, check=True, stdout=subprocess.DEVNULL,
                           stderr=subprocess.PIPE)

        openssl("req", "-x509", "-newkey", "rsa:2048", "-nodes", "-sha256", "-days", "2",
                "-config", "tls.cnf", "-extensions", "ca", "-subj", "/CN=Plugin local QA CA",
                "-keyout", "ca.key", "-out", "ca.pem")
        openssl("req", "-new", "-newkey", "rsa:2048", "-nodes", "-config", "tls.cnf",
                "-subj", "/CN=localhost", "-keyout", "localhost.key", "-out", "localhost.csr")
        openssl("x509", "-req", "-sha256", "-days", "1", "-in", "localhost.csr", "-CA", "ca.pem",
                "-CAkey", "ca.key", "-set_serial", str(secrets.randbits(128) + 1),
                "-extfile", "tls.cnf", "-extensions", "server", "-out", "localhost.pem")
        os.chmod(tmp / "localhost.key", 0o600)
        os.replace(tmp / "localhost.key", key)
        os.replace(tmp / "localhost.pem", leaf)
        os.replace(tmp / "ca.pem", public)


async def bridge(root, runtime_port, listen_port):
    leaf = root / "host/localhost.pem"
    key = root / "host/localhost.key"

    def server_context():
        ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        ctx.minimum_version = ssl.TLSVersion.TLSv1_2
        ctx.load_cert_chain(leaf, key)
        return ctx

    # prepare_tls publishes the leaf by atomic rename after writing its key.
    # Keep established connections on their selected context across rebuilds.
    def generation():
        stat = leaf.stat()
        return stat.st_ino, stat.st_mtime_ns

    current_generation = generation()
    tls = current_context = server_context()

    def select_context(connection, server_name, initial_context):
        nonlocal current_generation, current_context
        version = generation()
        if version != current_generation:
            current_context = server_context()
            current_generation = version
        connection.context = current_context

    tls.sni_callback = select_context

    async def forward(source, destination):
        while data := await source.read(64 * 1024):
            destination.write(data)
            await destination.drain()

    async def connected(reader, writer):
        peer = None
        pumps = []
        try:
            incoming, peer = await asyncio.open_connection("127.0.0.1", runtime_port)
            pumps = [asyncio.create_task(forward(reader, peer)), asyncio.create_task(forward(incoming, writer))]
            await asyncio.wait(pumps, return_when=asyncio.FIRST_COMPLETED)
        finally:
            for pump in pumps:
                pump.cancel()
            await asyncio.gather(*pumps, return_exceptions=True)
            if peer:
                peer.close()
            writer.close()

    return await asyncio.start_server(connected, "127.0.0.1", listen_port, ssl=tls)


async def serve(args):
    async with await bridge(args.directory, args.runtime_port, PHONE_PORT) as server:
        print(f"Local QA TLS listening on 127.0.0.1:{PHONE_PORT}", flush=True)
        await server.serve_forever()


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    commands = cli.add_subparsers(dest="action", required=True)
    for name in ("prepare", "serve"):
        command = commands.add_parser(name)
        command.add_argument("--directory", required=True, type=Path,
                             help="The app build directory's portal-local-qa child.")
        if name == "serve":
            command.add_argument("--runtime-port", required=True, type=int,
                                 help="Plain HTTP port of the isolated runtime on 127.0.0.1.")
    args = cli.parse_args()
    if args.action == "prepare":
        prepare_tls(args.directory)
    else:
        asyncio.run(serve(args))


if __name__ == "__main__":
    main()
