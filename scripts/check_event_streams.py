#!/usr/bin/env python3
"""
Automated smoke test for Portal device event streaming.

What it covers:
1) Local WebSocket default unsolicited device events (legacy raw frames)
2) Local WebSocket RPC opt-in events (`?eventFormat=rpc`)
3) Local raw PING/PONG compatibility
4) A small automated event set: notification post + app enter
"""

from __future__ import annotations

import argparse
import asyncio
import json
import re
import subprocess
import sys
import time
from contextlib import suppress
from dataclasses import dataclass
from pathlib import Path
from typing import Any
from urllib.parse import urlencode, unquote_plus


APP_AUTHORITY = "earth.plugin.android"
DEFAULT_LOCAL_PORT = 8081
DEFAULT_TIMEOUT_SEC = 15.0
websockets = None


class SmokeError(RuntimeError):
    pass


def require_websockets() -> Any:
    global websockets
    if websockets is not None:
        return websockets
    try:
        import websockets as websockets_module
    except ModuleNotFoundError as exc:
        raise SmokeError(
            "python package 'websockets' is required; install it with "
            "`python3 -m pip install websockets`"
        ) from exc
    websockets = websockets_module
    return websockets


def log(message: str) -> None:
    print(message, flush=True)


def run_subprocess(cmd: list[str]) -> tuple[int, str, str]:
    result = subprocess.run(cmd, capture_output=True, text=True)
    return result.returncode, result.stdout.strip(), result.stderr.strip()


def adb_prefix(device: str | None) -> list[str]:
    return ["adb", "-s", device] if device else ["adb"]


def adb_forward(device: str | None, port: int) -> None:
    code, out, err = run_subprocess(
        adb_prefix(device) + ["forward", f"tcp:{port}", f"tcp:{port}"]
    )
    if code != 0:
        raise SmokeError(f"adb forward failed: {err or out or 'unknown error'}")
    log(f"[ok] adb forward tcp:{port} -> tcp:{port}")


def adb_forward_remove(device: str | None, port: int) -> None:
    run_subprocess(adb_prefix(device) + ["forward", "--remove", f"tcp:{port}"])


def parse_content_provider_output(raw_output: str) -> Any | None:
    lines = raw_output.strip().splitlines()
    for line in lines:
        line = line.strip()
        if "result=" in line:
            json_str = line.split("result=", 1)[1].strip()
            try:
                return json.loads(json_str)
            except json.JSONDecodeError:
                return json_str
        if line.startswith("{") or line.startswith("["):
            try:
                return json.loads(line)
            except json.JSONDecodeError:
                continue

    raw_output = raw_output.strip()
    if not raw_output:
        return None
    try:
        return json.loads(raw_output)
    except json.JSONDecodeError:
        return raw_output


def ensure_provider_insert_success(raw_output: str) -> None:
    lowered = raw_output.lower()
    if "status=error" not in lowered:
        return

    message = "unknown provider error"
    match = re.search(r"status=error&message=([^\s]+)", raw_output)
    if match:
        message = unquote_plus(match.group(1))
    raise SmokeError(message)


def fetch_token_from_adb(device: str | None) -> str:
    code, out, err = run_subprocess(
        adb_prefix(device)
        + ["shell", "content", "query", "--uri", f"content://{APP_AUTHORITY}/auth_token"]
    )
    if code != 0:
        raise SmokeError(
            f"failed to fetch auth token via adb: {err or out or 'unknown error'}"
        )

    parsed = parse_content_provider_output(out)
    if isinstance(parsed, dict):
        token = parsed.get("result") or parsed.get("token")
        if isinstance(token, str) and token.strip():
            log("[ok] fetched auth token from content provider")
            return token.strip()
    if isinstance(parsed, str) and parsed.strip():
        log("[ok] fetched auth token from content provider")
        return parsed.strip().strip('"')
    raise SmokeError("unable to parse auth token from adb output")


def provider_insert(device: str | None, uri: str, binds: list[tuple[str, str, Any]]) -> str:
    cmd = adb_prefix(device) + ["shell", "content", "insert", "--uri", uri]
    for key, kind, value in binds:
        if kind == "b":
            rendered = "true" if bool(value) else "false"
        else:
            rendered = str(value)
        cmd += ["--bind", f"{key}:{kind}:{rendered}"]

    code, out, err = run_subprocess(cmd)
    if code != 0:
        raise SmokeError(f"provider insert failed for {uri}: {err or out or 'unknown error'}")
    ensure_provider_insert_success(out)
    return out


def ensure_websocket_server_enabled_via_adb(device: str | None, port: int) -> None:
    provider_insert(
        device,
        f"content://{APP_AUTHORITY}/toggle_websocket_server",
        [("enabled", "b", True), ("port", "i", port)],
    )
    log(f"[ok] requested local WebSocket enable on port {port}")


def post_notification(device: str | None, tag: str, title: str, text: str) -> None:
    code, out, err = run_subprocess(
        adb_prefix(device)
        + [
            "shell",
            "cmd",
            "notification",
            "post",
            "-t",
            title,
            tag,
            text,
        ]
    )
    if code != 0:
        raise SmokeError(f"failed to post notification: {err or out or 'unknown error'}")
    log("[ok] posted notification via adb shell cmd notification post")


def launch_settings(device: str | None) -> None:
    code, out, err = run_subprocess(
        adb_prefix(device)
        + ["shell", "am", "start", "-a", "android.settings.SETTINGS"]
    )
    if code != 0:
        raise SmokeError(f"failed to launch Settings: {err or out or 'unknown error'}")
    log("[ok] launched Android Settings via adb")


def go_home(device: str | None) -> None:
    run_subprocess(adb_prefix(device) + ["shell", "input", "keyevent", "KEYCODE_HOME"])
    log("[info] sent HOME keyevent")


def truncate_json(value: Any, limit: int = 180) -> str:
    text = json.dumps(value, ensure_ascii=False, default=str)
    if len(text) <= limit:
        return text
    return text[:limit] + "..."


@dataclass
class CheckResult:
    name: str
    ok: bool
    detail: str
    required: bool = True


@dataclass
class EventRecord:
    transport: str
    envelope: str
    event_type: str | None
    timestamp: Any
    payload: Any
    raw: Any
    category: str
    received_at: float
    received_at_ms: int

    def to_jsonl(self) -> str:
        return json.dumps(
            {
                "transport": self.transport,
                "envelope": self.envelope,
                "eventType": self.event_type,
                "timestamp": self.timestamp,
                "payload": self.payload,
                "raw": self.raw,
                "category": self.category,
                "receivedAtMs": self.received_at_ms,
            },
            ensure_ascii=False,
            default=str,
        )


class EventRecorder:
    def __init__(self, transport: str, expect_legacy: bool) -> None:
        self.transport = transport
        self.expect_legacy = expect_legacy
        self.event_queue: asyncio.Queue[EventRecord] = asyncio.Queue()
        self.pong_queue: asyncio.Queue[EventRecord] = asyncio.Queue()
        self.records: list[EventRecord] = []

    async def record_text(self, text: str) -> None:
        received_at = time.monotonic()
        received_at_ms = int(time.time() * 1000)
        try:
            parsed = json.loads(text)
        except json.JSONDecodeError:
            record = EventRecord(
                transport=self.transport,
                envelope="nonjson",
                event_type=None,
                timestamp=None,
                payload=None,
                raw=text,
                category="nonjson",
                received_at=received_at,
                received_at_ms=received_at_ms,
            )
            self.records.append(record)
            log(f"[info][{self.transport}] non-json frame: {text[:200]}")
            return

        if not isinstance(parsed, dict):
            record = EventRecord(
                transport=self.transport,
                envelope="json",
                event_type=None,
                timestamp=None,
                payload=None,
                raw=parsed,
                category="other",
                received_at=received_at,
                received_at_ms=received_at_ms,
            )
            self.records.append(record)
            return

        if parsed.get("type") == "PONG":
            record = EventRecord(
                transport=self.transport,
                envelope="legacy",
                event_type="PONG",
                timestamp=parsed.get("timestamp"),
                payload=parsed.get("payload"),
                raw=parsed,
                category="pong",
                received_at=received_at,
                received_at_ms=received_at_ms,
            )
            self.records.append(record)
            await self.pong_queue.put(record)
            log(f"[ok][{self.transport}] received raw PONG")
            return

        event_record = self._normalize_device_event(parsed, received_at, received_at_ms)
        if event_record is not None:
            self.records.append(event_record)
            await self.event_queue.put(event_record)
            log(
                f"[event][{self.transport}][{event_record.envelope}] "
                f"{event_record.event_type} {truncate_json(event_record.payload)}"
            )
            return

        category = "rpc_response" if parsed.get("id") is not None else "other"
        record = EventRecord(
            transport=self.transport,
            envelope="json",
            event_type=None,
            timestamp=None,
            payload=None,
            raw=parsed,
            category=category,
            received_at=received_at,
            received_at_ms=received_at_ms,
        )
        self.records.append(record)
        if category != "rpc_response":
            log(f"[info][{self.transport}] ignored message: {truncate_json(parsed)}")

    def _normalize_device_event(
        self,
        message: dict[str, Any],
        received_at: float,
        received_at_ms: int,
    ) -> EventRecord | None:
        if self.expect_legacy:
            event_type = message.get("type")
            if not isinstance(event_type, str):
                return None
            return EventRecord(
                transport=self.transport,
                envelope="legacy",
                event_type=event_type,
                timestamp=message.get("timestamp"),
                payload=message.get("payload"),
                raw=message,
                category="device_event",
                received_at=received_at,
                received_at_ms=received_at_ms,
            )

        if message.get("method") != "events/device":
            return None
        params = message.get("params")
        if not isinstance(params, dict):
            return None
        event_type = params.get("type")
        if not isinstance(event_type, str):
            return None
        return EventRecord(
            transport=self.transport,
            envelope="rpc",
            event_type=event_type,
            timestamp=params.get("timestamp"),
            payload=params.get("payload"),
            raw=message,
            category="device_event",
            received_at=received_at,
            received_at_ms=received_at_ms,
        )

    async def wait_for_event(
        self,
        accepted_types: set[str],
        *,
        since: float,
        timeout: float,
    ) -> EventRecord:
        deadline = time.monotonic() + timeout
        while True:
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                accepted = ", ".join(sorted(accepted_types))
                raise SmokeError(
                    f"{self.transport}: timed out waiting for event types [{accepted}]"
                )
            record = await asyncio.wait_for(self.event_queue.get(), timeout=remaining)
            if record.received_at < since:
                continue
            if record.event_type in accepted_types:
                return record

    async def wait_for_pong(self, *, since: float, timeout: float) -> EventRecord:
        deadline = time.monotonic() + timeout
        while True:
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                raise SmokeError(f"{self.transport}: timed out waiting for raw PONG")
            record = await asyncio.wait_for(self.pong_queue.get(), timeout=remaining)
            if record.received_at >= since:
                return record


class LocalEventClient:
    def __init__(self, transport: str, uri: str, expect_legacy: bool) -> None:
        self.transport = transport
        self.uri = uri
        self.recorder = EventRecorder(transport, expect_legacy=expect_legacy)
        self.websocket: Any = None
        self.recv_task: asyncio.Task | None = None

    async def start(self) -> None:
        ws = require_websockets()
        self.websocket = await ws.connect(
            self.uri,
            ping_interval=20,
            ping_timeout=20,
            max_size=8 * 1024 * 1024,
        )
        self.recv_task = asyncio.create_task(self._recv_loop())
        log(f"[ok] connected {self.transport}")

    async def stop(self) -> None:
        if self.recv_task:
            self.recv_task.cancel()
            with suppress(asyncio.CancelledError):
                await self.recv_task
            self.recv_task = None
        if self.websocket is not None:
            await self.websocket.close()
            self.websocket = None

    async def send_json(self, payload: dict[str, Any]) -> None:
        if self.websocket is None:
            raise SmokeError(f"{self.transport}: websocket is not connected")
        await self.websocket.send(json.dumps(payload))

    async def _recv_loop(self) -> None:
        assert self.websocket is not None
        async for raw_msg in self.websocket:
            if isinstance(raw_msg, bytes):
                log(f"[info][{self.transport}] ignored binary frame ({len(raw_msg)} bytes)")
                continue
            await self.recorder.record_text(raw_msg)


def build_local_ws_uri(port: int, token: str, event_format: str | None) -> str:
    params: dict[str, str] = {"token": token}
    if event_format:
        params["eventFormat"] = event_format
    return f"ws://localhost:{port}/?{urlencode(params)}"


def write_jsonl_log(repo_root: Path, recorders: list[EventRecorder]) -> Path:
    log_dir = repo_root / "build" / "event-smoke"
    log_dir.mkdir(parents=True, exist_ok=True)
    log_path = log_dir / f"event_smoke_{time.strftime('%Y%m%d_%H%M%S')}.jsonl"
    records = sorted(
        (record for recorder in recorders for record in recorder.records),
        key=lambda record: record.received_at,
    )
    with log_path.open("w", encoding="utf-8") as handle:
        for record in records:
            handle.write(record.to_jsonl())
            handle.write("\n")
    return log_path


async def connect_local_client(
    transport: str,
    uri: str,
    expect_legacy: bool,
    timeout: float,
) -> LocalEventClient:
    deadline = time.monotonic() + timeout
    last_error: Exception | None = None
    while True:
        try:
            client = LocalEventClient(transport, uri, expect_legacy)
            await client.start()
            return client
        except Exception as exc:
            last_error = exc
            if time.monotonic() >= deadline:
                break
            await asyncio.sleep(0.75)
    raise SmokeError(f"failed to connect {transport}: {last_error}")


async def expect_event(
    recorder: EventRecorder,
    transport_label: str,
    event_label: str,
    accepted_types: set[str],
    since: float,
    timeout: float,
) -> CheckResult:
    try:
        record = await recorder.wait_for_event(
            accepted_types,
            since=since,
            timeout=timeout,
        )
        return CheckResult(
            name=f"{transport_label} {event_label}",
            ok=True,
            detail=f"{record.event_type} via {record.envelope}",
        )
    except Exception as exc:
        return CheckResult(
            name=f"{transport_label} {event_label}",
            ok=False,
            detail=str(exc),
        )


def print_summary(results: list[CheckResult], log_path: Path) -> None:
    log("\nSummary")
    for result in results:
        status = "PASS" if result.ok else "FAIL"
        suffix = "" if result.required else " (observational)"
        log(f"- [{status}] {result.name}{suffix}: {result.detail}")
    log(f"- [INFO] Raw log: {log_path}")


async def main_async(args: argparse.Namespace) -> int:
    repo_root = Path(__file__).resolve().parent.parent
    results: list[CheckResult] = []
    recorders: list[EventRecorder] = []
    local_default: LocalEventClient | None = None
    local_rpc: LocalEventClient | None = None
    local_forwarded = False
    try:
        ensure_websocket_server_enabled_via_adb(args.adb_device, args.local_port)
        token = fetch_token_from_adb(args.adb_device)
        adb_forward(args.adb_device, args.local_port)
        local_forwarded = True

        local_default = await connect_local_client(
            "local_default",
            build_local_ws_uri(args.local_port, token, event_format=None),
            expect_legacy=True,
            timeout=args.timeout_sec,
        )
        local_rpc = await connect_local_client(
            "local_rpc",
            build_local_ws_uri(args.local_port, token, event_format="rpc"),
            expect_legacy=False,
            timeout=args.timeout_sec,
        )
        recorders.extend([local_default.recorder, local_rpc.recorder])

        ping_started = time.monotonic()
        await local_default.send_json({"type": "PING", "timestamp": int(time.time() * 1000)})
        await local_default.recorder.wait_for_pong(
            since=ping_started,
            timeout=args.timeout_sec,
        )
        results.append(CheckResult("local_default ping/pong", True, "raw PONG received"))

        await asyncio.sleep(1.0)

        notification_tag = f"portal_smoke_{int(time.time())}"
        notification_since = time.monotonic()
        post_notification(args.adb_device, notification_tag, "Portal Smoke", "event smoke")

        results.extend(await asyncio.gather(*(
            expect_event(recorder, recorder.transport, "notification", {"NOTIFICATION", "NOTIFICATION_POSTED"}, notification_since, args.timeout_sec)
            for recorder in recorders
        )))

        app_since = time.monotonic()
        launch_settings(args.adb_device)

        results.extend(await asyncio.gather(*(
            expect_event(recorder, recorder.transport, "app_entered", {"APP_ENTERED"}, app_since, args.timeout_sec)
            for recorder in recorders
        )))

        go_home(args.adb_device)

        if args.manual_window_sec > 0:
            log(
                f"[info] manual observation window: {args.manual_window_sec:.1f}s "
                "(unlock / network / other manual events are observational only)"
            )
            await asyncio.sleep(args.manual_window_sec)
            results.append(
                CheckResult(
                    "manual observation window",
                    True,
                    f"listened for {args.manual_window_sec:.1f}s",
                    required=False,
                )
            )

        return_code = 0 if all(result.ok or not result.required for result in results) else 1
        log_path = write_jsonl_log(repo_root, recorders)
        print_summary(results, log_path)
        return return_code

    finally:
        if local_default is not None:
            await local_default.stop()
        if local_rpc is not None:
            await local_rpc.stop()
        if local_forwarded:
            adb_forward_remove(args.adb_device, args.local_port)


def build_arg_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description="Automated Portal event smoke test.")
    parser.add_argument("--adb-device", default=None, help="adb serial for -s")
    parser.add_argument(
        "--mode",
        choices=("local",),
        default="local",
        help=argparse.SUPPRESS,
    )
    parser.add_argument(
        "--local-port",
        type=int,
        default=DEFAULT_LOCAL_PORT,
        help=f"local WebSocket port (default: {DEFAULT_LOCAL_PORT})",
    )
    parser.add_argument(
        "--timeout-sec",
        type=float,
        default=DEFAULT_TIMEOUT_SEC,
        help=f"timeout per required wait (default: {DEFAULT_TIMEOUT_SEC})",
    )
    parser.add_argument(
        "--manual-window-sec",
        type=float,
        default=0.0,
        help="optional extra passive observation window after automated checks",
    )
    return parser


def main() -> int:
    parser = build_arg_parser()
    args = parser.parse_args()

    try:
        return asyncio.run(main_async(args))
    except KeyboardInterrupt:
        log("\nInterrupted.")
        return 130
    except SmokeError as exc:
        log(f"[fail] {exc}")
        return 1


if __name__ == "__main__":
    sys.exit(main())
