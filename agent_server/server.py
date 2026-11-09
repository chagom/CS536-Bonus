#!/usr/bin/env python3
"""BonusGlass agent server.

Runs on the laptop and holds the model API key, so the phone app never does.
The phone sends one request per turn (a learner question or an automatic board
check) with a fresh board snapshot; the server asks the model and returns what
to say, the progress judgment, and an optional note for the glasses.

Usage:
    MODEL_BACKEND=dummy python3 agent_server/server.py        # no model, for wiring tests
    AGENT_SERVER_SAVE_DIR=agent_server/captures ...           # also save every board image
    OPENAI_API_KEY=... MODEL_BACKEND=openai \\
        OPENAI_TEXT_MODEL=gpt-6-luna OPENAI_VISION_MODEL=gpt-6-luna \\
        python3 agent_server/server.py

Reach it from the phone over USB with:
    adb -s <phone> reverse tcp:8095 tcp:8095

Protocol (JSON over HTTP):
    GET  /health
    POST /v1/session  {"circuit": {...}}                     -> {"session_id": "..."}
    POST /v1/turn     {"session_id", "kind": "user"|"event",
                       "text"?, "snapshot": {...}}            -> {"speak", "progress", "glasses"}
"""

import base64
import json
import logging
import os
import threading
import time
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

from arduino_link import ArduinoLink
from backends import create_backend
from prompt import build_system_prompt, limit_speech

PORT = int(os.environ.get("AGENT_SERVER_PORT", "8095"))
MAX_BODY_BYTES = 8 * 1024 * 1024
# Paid model calls allowed per server start, so a stuck loop or a long rehearsal cannot run up
# the bill. AGENT_MAX_MODEL_CALLS=0 removes the limit; restarting the server starts a new count.
MAX_MODEL_CALLS = int(os.environ.get("AGENT_MAX_MODEL_CALLS", "30"))
# Optional: keep every board image the model sees, for debugging and study records.
SAVE_DIR = os.environ.get("AGENT_SERVER_SAVE_DIR")

log = logging.getLogger("agent_server")


class Session:
    def __init__(self, circuit):
        self.circuit = circuit
        self.system_prompt = build_system_prompt(circuit)
        # Provider-neutral history; each backend converts it to its own message format.
        self.history = []
        self.lock = threading.Lock()


sessions = {}
sessions_lock = threading.Lock()
backend = create_backend(os.environ.get("MODEL_BACKEND", "dummy"))
# The Arduino's own wiring self-check (USB serial or Wi-Fi), added to every turn when present.
# ARDUINO_LINK=off disables it, e.g. for tests.
arduino = None
if os.environ.get("ARDUINO_LINK", "on") != "off":
    arduino = ArduinoLink(os.environ.get("ARDUINO_PORT")).start(
        int(os.environ.get("ARDUINO_UDP_PORT", "8097")))


class CallBudget:
    """Counts paid model calls; the dummy backend costs nothing and is never limited."""

    def __init__(self, limit):
        self.limit = limit
        self.used = 0
        self.lock = threading.Lock()

    def take(self):
        with self.lock:
            if self.limit > 0 and self.used >= self.limit:
                return False
            self.used += 1
            return True


budget = CallBudget(MAX_MODEL_CALLS if backend.name != "dummy" else 0)
BUDGET_REPLY = {"speak": None, "progress": None,
                "glasses": {"message": "Assistant call limit reached", "level": 0}}


def validate_turn(body):
    if body.get("kind") not in ("user", "event"):
        raise ValueError("kind must be 'user' or 'event'")
    if body["kind"] == "user" and not str(body.get("text", "")).strip():
        raise ValueError("a user turn needs text")
    if not isinstance(body.get("snapshot"), dict):
        raise ValueError("snapshot is required")


def save_snapshot_image(session_id, body):
    image = body["snapshot"].get("image_jpeg_base64")
    if not SAVE_DIR or not image:
        return
    os.makedirs(SAVE_DIR, exist_ok=True)
    name = "{}_{}_{}_{}.jpg".format(time.strftime("%Y%m%d-%H%M%S"), session_id[:8], body["kind"],
                                   body["snapshot"].get("trigger", "unknown"))
    with open(os.path.join(SAVE_DIR, name), "wb") as file:
        file.write(base64.b64decode(image))


def normalize_reply(reply, circuit):
    """Keeps only well-formed fields so a misbehaving model cannot crash the phone."""
    net_ids = {net["id"] for net in circuit.get("nets", [])}
    speak = reply.get("speak")
    speak = limit_speech(speak) if isinstance(speak, str) and speak.strip() else None

    progress = reply.get("progress")
    if isinstance(progress, dict):
        progress = {
            "completed": [n for n in progress.get("completed", []) if n in net_ids],
            "incorrect": [n for n in progress.get("incorrect", []) if n in net_ids],
            "next_step": str(progress.get("next_step", "")),
            "summary": str(progress.get("summary", "")),
        }
    else:
        progress = None

    glasses = reply.get("glasses")
    if isinstance(glasses, dict) and str(glasses.get("message", "")).strip():
        level = glasses.get("level", 2)
        glasses = {
            "message": str(glasses["message"])[:60],
            "level": max(0, min(4, level if isinstance(level, int) else 2)),
        }
    else:
        glasses = None
    return {"speak": speak, "progress": progress, "glasses": glasses}


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path == "/health":
            self.send_json(200, {"ok": True, "backend": backend.name, "model_calls_used": budget.used,
                                 "model_calls_limit": budget.limit})
        elif self.path == "/v1/arduino":
            self.send_json(200, arduino.feed() if arduino is not None
                           else {"available": False, "presses": []})
        else:
            self.send_json(404, {"error": "not found"})

    def do_POST(self):
        try:
            body = self.read_json()
            if self.path == "/v1/session":
                circuit = body.get("circuit")
                if not isinstance(circuit, dict):
                    raise ValueError("circuit is required")
                session_id = uuid.uuid4().hex
                with sessions_lock:
                    sessions[session_id] = Session(circuit)
                log.info("session %s started for %s", session_id[:8], circuit.get("name"))
                self.send_json(200, {"session_id": session_id})
            elif self.path == "/v1/turn":
                validate_turn(body)
                with sessions_lock:
                    session = sessions.get(body.get("session_id"))
                if session is None:
                    self.send_json(404, {"error": "unknown session"})
                    return
                save_snapshot_image(body["session_id"], body)
                if arduino is not None:
                    body["snapshot"]["arduino"] = arduino.describe()
                if not budget.take():
                    log.warning("model call limit reached (%d); no call made", budget.limit)
                    self.send_json(200, BUDGET_REPLY)
                    return
                with session.lock:
                    started = time.time()
                    reply = backend.respond(session.system_prompt, session.history, body)
                    log.info("model took %.1f s", time.time() - started)
                    reply = normalize_reply(reply, session.circuit)
                    session.history.append({"turn": body, "reply": reply})
                trigger = body["snapshot"].get("trigger")
                log.info("turn %s/%s -> speak=%r", body["kind"], trigger, reply["speak"])
                self.send_json(200, reply)
            else:
                self.send_json(404, {"error": "not found"})
        except ValueError as error:
            self.send_json(400, {"error": str(error)})
        except Exception as error:  # the backend failed; tell the phone instead of hanging
            log.exception("turn failed")
            self.send_json(502, {"error": f"model call failed: {error}"})

    def read_json(self):
        length = int(self.headers.get("Content-Length", "0"))
        if length <= 0 or length > MAX_BODY_BYTES:
            raise ValueError("missing or oversized body")
        return json.loads(self.rfile.read(length))

    def send_json(self, status, payload):
        data = json.dumps(payload).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def log_message(self, fmt, *args):
        log.debug(fmt, *args)


def main():
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
    # Bind to localhost only: the phone reaches it through adb reverse, not the network.
    host = os.environ.get("AGENT_SERVER_HOST", "127.0.0.1")
    server = ThreadingHTTPServer((host, PORT), Handler)
    log.info("agent server on http://%s:%d using backend '%s'", host, PORT, backend.name)
    server.serve_forever()


if __name__ == "__main__":
    main()
