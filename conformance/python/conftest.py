"""K3: the unchanged workos Python SDK (10.9.0) against this stack.

The suite runs against env-c, the plain-HTTP environment on http://localhost:8090, so that Python needs
neither the stack's local CA nor a resolver entry for the *.localhost hosts.
"""
import json
import os
import pathlib
import random
import threading
import time
from http.server import BaseHTTPRequestHandler, HTTPServer

import pytest
from workos import WorkOSClient

ROOT = pathlib.Path(__file__).resolve().parents[2]
EVIDENCE = ROOT / "conformance" / "evidence" / "python"
PASSWORD = "correct horse battery staple"


@pytest.fixture(scope="session")
def env():
    stack = json.loads((ROOT / "local" / "stack.json").read_text())
    return stack["envs"]["env-c"]


@pytest.fixture(scope="session")
def workos(env):
    return WorkOSClient(api_key=env["apiKey"], client_id=env["clientId"], base_url=env["origin"] + "/")


@pytest.fixture()
def tag():
    return f"{int(time.time() * 1000):x}{random.randrange(16 ** 4):04x}"


@pytest.fixture()
def evidence(request):
    """Collects what a test wants on record and writes it to evidence/python/<test>.json."""
    data = {"sdk": "workos (Python) 10.9.0", "test": request.node.name}
    yield data
    EVIDENCE.mkdir(parents=True, exist_ok=True)
    (EVIDENCE / f"{request.node.name}.json").write_text(json.dumps(data, indent=2, default=str))


class _Hook(BaseHTTPRequestHandler):
    def do_POST(self):  # noqa: N802
        body = self.rfile.read(int(self.headers.get("content-length", 0)))
        self.server.got.append({"headers": dict(self.headers), "body": body})
        self.send_response(200)
        self.end_headers()
        self.wfile.write(b"ok")

    def log_message(self, *args):
        pass


@pytest.fixture()
def receiver():
    """A webhook receiver on this machine; the Keycloak container reaches it as host.docker.internal."""
    server = HTTPServer(("0.0.0.0", 0), _Hook)
    server.got = []
    threading.Thread(target=server.serve_forever, daemon=True).start()
    server.url = f"http://host.docker.internal:{server.server_address[1]}/hook"
    yield server
    server.shutdown()
