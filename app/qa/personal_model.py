"""Run the Android personal-mode walk with a scoped local credential and a real hosted model."""
import argparse
import hmac
import http.server
import json
import os
from pathlib import Path
import secrets
import ssl
import subprocess
import threading
import time
import urllib.error
import urllib.request

PACKAGE = "earth.plugin.android.personalqa"
PORT = 28769
MARKER = "cache/personal-eval-launch"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--model", required=True)
    parser.add_argument("--provider-base", required=True)
    parser.add_argument("--tls-dir", type=Path, required=True)
    args = parser.parse_args()
    base = urllib.parse.urlsplit(args.provider_base)
    if base.scheme != "https" or not base.hostname or base.username or base.password or base.query or base.fragment:
        parser.error("Provide a plain HTTPS API base.")
    key = os.environ.pop("PERSONAL_EVAL_PROVIDER_KEY")
    scoped = secrets.token_hex(24)
    exchanges = []

    def adb(*parameters, check=True):
        return subprocess.run(["adb", "-s", args.serial, *parameters], check=check,
                              stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True).stdout

    class NoRedirect(urllib.request.HTTPRedirectHandler):
        def redirect_request(self, *unused):
            return None

    class Relay(http.server.BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def log_message(self, *unused):
            pass

        def do_POST(self):
            if (self.path != "/v1/chat/completions" or len(exchanges) >= 4 or
                    not hmac.compare_digest(self.headers.get("Authorization", ""), "Bearer " + scoped)):
                self.send_error(403)
                return
            body = self.rfile.read(int(self.headers["Content-Length"]))
            msg = json.loads(body)
            if msg.get("model") != args.model:
                self.send_error(400)
                return
            req = urllib.request.Request(args.provider_base.rstrip("/") + "/chat/completions", data=body,
                headers={"Authorization": "Bearer " + key, "Content-Type": "application/json"})
            try:
                with urllib.request.build_opener(NoRedirect).open(req, timeout=150) as response:
                    data = response.read()
                answer = json.loads(data)["choices"][0]["message"]
                calls = [c["function"]["name"] for c in answer.get("tool_calls") or []]
                if any(name != "version" for name in calls):
                    self.send_error(422, "Outside read-only fixture scope")
                    return
                last = msg["messages"][-1]
                receipt = json.loads(last["content"]) if last["role"] == "tool" else {}
                version = receipt.get("result") if receipt.get("status") == "success" else None
                grounded = bool(version and isinstance(version, str) and version in (answer.get("content") or ""))
                exchanges.append((calls, grounded))
                print("Provider tool request" if calls else "Provider answer", calls or {"matches_device_receipt": grounded}, flush=True)
                self.send_response(200)
                self.send_header("Content-Type","application/json")
                self.send_header("Content-Length",str(len(data)))
                self.send_header("Connection","close")
                self.end_headers()
                self.wfile.write(data)
                self.close_connection = True
            except urllib.error.HTTPError as error:
                self.send_error(error.code)
            except (OSError, ValueError, KeyError):
                self.send_error(502, "Provider exchange failed")

    def instrument(method, parameters):
        adb("shell", "run-as", PACKAGE, "rm", "-f", MARKER)
        proc = subprocess.Popen(["adb", "-s", args.serial, "shell", "am", "instrument", "-w", "-e", "class",
                    "earth.plugin.android.PersonalModelDeviceTest#" + method, *parameters,
                    PACKAGE + ".test/androidx.test.runner.AndroidJUnitRunner"], stdout=subprocess.PIPE, text=True)
        deadline = time.monotonic() + 45
        while proc.poll() is None and time.monotonic() < deadline:
            if adb("shell","run-as",PACKAGE,"cat",MARKER,check=False).strip() == "ready":
                adb("shell","am","start","-W","-a","android.intent.action.MAIN","-c","android.intent.category.LAUNCHER",
                    "-n",PACKAGE+"/com.mobilerun.portal.ui.MainActivity")
                break
            time.sleep(.2)
        out, _ = proc.communicate(timeout=210)
        print(out.replace(scoped,"<scoped key>"),flush=True)
        if "OK (1 test)" not in out or "FAILURES" in out:
            raise SystemExit("Android journey failed")

    if f"tcp:{PORT} " in adb("reverse","--list"):
        raise SystemExit("QA relay port already in use on the device")
    with http.server.ThreadingHTTPServer(("127.0.0.1",PORT),Relay) as server:
        tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        tls.load_cert_chain(args.tls_dir/"localhost.pem",args.tls_dir/"localhost.key")
        server.socket = tls.wrap_socket(server.socket, server_side=True)
        threading.Thread(target=server.serve_forever,daemon=True).start()
        try:
            adb("reverse", f"tcp:{PORT}",f"tcp:{PORT}")
            instrument("submitFromSignedOutHome",["-e","relayKey",scoped,"-e","model",args.model])
            if not any("version" in calls for calls,_ in exchanges) or not any(grounded for _,grounded in exchanges):
                raise SystemExit("No model answer grounded in the device's version receipt")
        finally:
            server.shutdown()
            adb("reverse","--remove",f"tcp:{PORT}",check=False)
    adb("shell","am","force-stop",PACKAGE)
    instrument("reopenWithProviderOffline",["-e","offline","true"])


if __name__ == "__main__":
    main()
