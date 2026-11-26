#!/usr/bin/env python3
"""BonusGlass agent server.

Runs on the laptop and holds the model API key, so the phone app never does.
The phone sends one request per turn (a learner question or an automatic board
check) with a fresh board snapshot; the server asks the model and returns what
to say, the progress judgment, and an optional note for the glasses.

Usage:
    MODEL_BACKEND=dummy python3 agent_server/server.py        # no model, for wiring tests
    AGENT_SERVER_SAVE_DIR=agent_server/captures ...           # also save every board image
    AGENT_SERVER_LOG_DIR=agent_server/sessions ...            # one JSONL file of turns per session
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
import hmac
import json
import logging
import os
import re
import threading
import time
import urllib.error
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

from arduino_link import ArduinoLink
from backends import create_backend
from level_gate import gate
from prompt import build_system_prompt, limit_speech
from speech import Speech

PORT = int(os.environ.get("AGENT_SERVER_PORT", "8095"))
ACCESS_CODE = os.environ.get("AGENT_ACCESS_CODE", "")
# Behind a tunnel every request arrives from localhost, so the code must be asked of everyone.
REQUIRE_CODE = os.environ.get("AGENT_REQUIRE_CODE") == "1"
MAX_BODY_BYTES = 8 * 1024 * 1024
MAX_AUDIO_BYTES = 1024 * 1024   # about 30 s of 16 kHz mono; answers are a few seconds
# Paid model calls allowed per server start, so a stuck loop or a long rehearsal cannot run up
# the bill. AGENT_MAX_MODEL_CALLS=0 removes the limit; restarting the server starts a new count.
MAX_MODEL_CALLS = int(os.environ.get("AGENT_MAX_MODEL_CALLS", "30"))
# Optional: keep every board image the model sees, for debugging and study records.
SAVE_DIR = os.environ.get("AGENT_SERVER_SAVE_DIR")
# Optional: one JSONL file per session with every turn and reply (no images), for the study.
LOG_DIR = os.environ.get("AGENT_SERVER_LOG_DIR")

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

    def take(self, kind="user"):
        """The last fifth of the calls is kept for questions, so a chatty session can't use them."""
        with self.lock:
            spendable = self.limit if kind == "user" else self.limit - self.limit // 5
            if self.limit > 0 and self.used >= spendable:
                return False
            self.used += 1
            return True


budget = CallBudget(MAX_MODEL_CALLS if backend.name != "dummy" else 0)
BUDGET_REPLY = {"speak": None, "progress": None,
                "glasses": {"message": "Assistant call limit reached", "level": 0}}
QUIET_REPLY = {"speak": None, "progress": None, "glasses": None}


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


def append_log(session_id, record):
    if not LOG_DIR:
        return
    os.makedirs(LOG_DIR, exist_ok=True)
    record = {"t_ms": int(time.time() * 1000), "session_id": session_id, **record}
    with open(os.path.join(LOG_DIR, session_id + ".jsonl"), "a", encoding="utf-8") as file:
        file.write(json.dumps(record) + "\n")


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
    return {"speak": speak, "progress": progress, "glasses": glasses, "look": normalize_look(reply.get("look"))}


LOOK_KINDS = ("notice", "show_me", "confirm")
# Checklist items the camera often cannot tick; the tutor ticks them after seeing or asking.
CHECKLIST_ITEMS = ("plus5v", "gnd")


def normalize_look(look):
    if not isinstance(look, dict):
        return None
    seen = str(look.get("seen") or "").strip()[:120]
    kind = look.get("kind") if look.get("kind") in LOOK_KINDS else None
    holes = look.get("holes") if isinstance(look.get("holes"), list) else []
    holes = [h.strip().upper() for h in holes
             if isinstance(h, str) and re.fullmatch(r"[A-Ja-j][0-9]{1,2}", h.strip())][:8]
    also = look.get("also_seen") if isinstance(look.get("also_seen"), list) else []
    also = [str(item).strip()[:40] for item in also if str(item).strip()][:4]
    checked = look.get("checked") if isinstance(look.get("checked"), list) else []
    checked = [item for item in CHECKLIST_ITEMS if item in checked]
    if not seen and kind is None and not also and not checked:
        return None
    return {"seen": seen, "kind": kind, "holes": holes, "also_seen": also, "checked": checked}


def is_loopback(address):
    return address.startswith("127.") or address == "::1"


def access_allowed(client_address, supplied_code, required_code, everyone=False):
    """This laptop (and a phone on adb reverse) needs no code; anything arriving over the network does.
    With everyone=True (AGENT_REQUIRE_CODE=1, behind a tunnel) localhost needs it too."""
    if is_loopback(client_address) and not everyone:
        return True
    return bool(required_code) and hmac.compare_digest(
        (supplied_code or "").encode("utf-8"), required_code.encode("utf-8"))


speech = Speech()


class Handler(BaseHTTPRequestHandler):
    def refused(self):
        if access_allowed(self.client_address[0], self.headers.get("X-Access-Code"), ACCESS_CODE, REQUIRE_CODE):
            return False
        log.warning("refused a request from %s: wrong access code", self.client_address[0])
        self.send_json(401, {"error": "wrong access code"})
        return True

    def do_GET(self):
        if self.refused():
            return
        if self.path == "/health":
            self.send_json(200, {"ok": True, "backend": backend.name, "model_calls_used": budget.used,
                                 "model_calls_limit": budget.limit, "voice": speech.available, "listen": speech.can_listen})
        elif self.path == "/v1/arduino":
            self.send_json(200, arduino.feed() if arduino is not None
                           else {"available": False, "presses": []})
        else:
            self.send_json(404, {"error": "not found"})

    def do_POST(self):
        if self.refused():
            return
        try:
            if self.path == "/v1/transcribe":
                length = int(self.headers.get("Content-Length", "0"))
                if length <= 44 or length > MAX_AUDIO_BYTES:
                    raise ValueError("missing or oversized audio")
                wav = self.rfile.read(length)
                if not speech.can_listen:
                    self.send_json(503, {"error": "no speech-to-text service available"})
                    return
                try:
                    text, confidence = speech.transcribe(wav)
                except (urllib.error.URLError, OSError, ValueError) as error:
                    log.warning("speech-to-text failed: %s", error)
                    self.send_json(502, {"error": "speech-to-text failed"})
                    return
                self.send_json(200, {"text": text, "confidence": confidence})
                return
            body = self.read_json()
            if self.path == "/v1/speech":
                text = str(body.get("text", "")).strip()
                if not text:
                    raise ValueError("text is required")
                audio, provider = speech.synthesize(text) if speech.available else (None, None)
                if audio is None:
                    self.send_json(503, {"error": "no voice service available"})
                    return
                self.send_response(200)
                self.send_header("Content-Type", "audio/mpeg")
                self.send_header("Content-Length", str(len(audio)))
                self.send_header("X-Voice-Provider", provider)
                self.end_headers()
                self.wfile.write(audio)
                return
            if self.path == "/v1/session":
                circuit = body.get("circuit")
                if not isinstance(circuit, dict):
                    raise ValueError("circuit is required")
                session_id = uuid.uuid4().hex
                with sessions_lock:
                    sessions[session_id] = Session(circuit)
                log.info("session %s started for %s", session_id[:8], circuit.get("name"))
                append_log(session_id, {"type": "session_start", "circuit": circuit.get("id"),
                                        "backend": backend.name})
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
                if not budget.take(body["kind"]):
                    log.warning("model call limit reached (%d); no call made", budget.limit)
                    self.send_json(200, BUDGET_REPLY if budget.used >= budget.limit else QUIET_REPLY)
                    return
                model = backend._model_for(body)
                with session.lock:
                    started = time.time()
                    reply = backend.respond(session.system_prompt, session.history, body)
                    took = time.time() - started
                    log.info("model took %.1f s", took)
                    raw = normalize_reply(reply, session.circuit)
                    # What the learner hears stays within the help level; history keeps that too.
                    reply, rule = gate(raw, body)
                    reply["filtered"] = rule
                    session.history.append({"turn": body, "reply": reply})
                trigger = body["snapshot"].get("trigger")
                log.info("turn %s/%s model=%s help=%s text=%r answer_to=%r -> speak=%r%s", body["kind"], trigger,
                         model, body.get("help"), body.get("text"), body.get("answer_to"), reply["speak"],
                         f" (filtered {rule}: {raw['speak']!r})" if rule else "")
                append_log(body["session_id"], {
                    "type": "turn", "kind": body["kind"], "trigger": trigger, "text": body.get("text"),
                    "answer_to": body.get("answer_to"), "help": body.get("help"), "model": model,
                    "took_s": round(took, 2), "filtered": rule, "raw_reply": raw if rule else None,
                    "image": bool(body["snapshot"].get("image_jpeg_base64")),
                    "wire_summary": body["snapshot"].get("wire_summary"), "reply": reply})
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
    # Localhost unless asked otherwise; on the network every request must carry the access code.
    host = os.environ.get("AGENT_SERVER_HOST", "127.0.0.1")
    if (REQUIRE_CODE or not is_loopback(host)) and not ACCESS_CODE:
        raise SystemExit("AGENT_ACCESS_CODE is required when the server is on the network")
    server = ThreadingHTTPServer((host, PORT), Handler)
    log.info("agent server on http://%s:%d using backend '%s'", host, PORT, backend.name)
    server.serve_forever()


if __name__ == "__main__":
    main()
