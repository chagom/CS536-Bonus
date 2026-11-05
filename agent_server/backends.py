"""Model backends. Each turns (system prompt, history, new turn) into a reply dict.

To add a provider, subclass Backend, read its key from MODEL_API_KEY, convert the
provider-neutral history into the provider's message format (text + JPEG image per
turn), ask for the JSON reply described in prompt.REPLY_FORMAT, and register it in
create_backend(). The server validates and trims whatever comes back.
"""

import json
import os

from prompt import describe_snapshot


class Backend:
    name = "base"

    def respond(self, system_prompt, history, turn):
        """history: list of {"turn": <earlier request body>, "reply": <reply dict>}."""
        raise NotImplementedError

    @staticmethod
    def turn_text(turn):
        """Text part of a turn; the snapshot image is sent alongside it."""
        snapshot = describe_snapshot(turn["snapshot"])
        if turn["kind"] == "user":
            return f"Learner: {turn['text']}\n\nSnapshot:\n{snapshot}"
        return f"[APP EVENT, not the learner speaking]\n{snapshot}"

    @staticmethod
    def parse_reply(text):
        """Extracts the JSON object from a model's text reply."""
        start, end = text.find("{"), text.rfind("}")
        if start < 0 or end <= start:
            raise ValueError(f"model reply had no JSON object: {text[:200]!r}")
        return json.loads(text[start:end + 1])


class DummyBackend(Backend):
    """No model. Lets the phone, triggers, and server be tested end to end."""

    name = "dummy"

    def respond(self, system_prompt, history, turn):
        snapshot = turn["snapshot"]
        has_image = bool(snapshot.get("image_jpeg_base64"))
        if turn["kind"] == "user":
            return {
                "speak": f"No model is connected yet. I heard: {turn['text']}",
                "progress": None,
                "glasses": {"message": "Model not connected", "level": 0},
            }
        if snapshot.get("trigger") == "board_found":
            return {
                "speak": "I can see the breadboard. The assistant model is not connected yet.",
                "progress": None,
                "glasses": None,
            }
        return {
            "speak": None,
            "progress": None,
            "glasses": {"message": f"Saw board ({snapshot.get('trigger')})"
                        + ("" if has_image else ", no image"), "level": 0},
        }


def create_backend(name):
    backends = {DummyBackend.name: DummyBackend}
    if name not in backends:
        raise SystemExit(f"Unknown MODEL_BACKEND '{name}'. Available: {', '.join(backends)}")
    backend = backends[name]()
    if name != DummyBackend.name and not os.environ.get("MODEL_API_KEY"):
        raise SystemExit("Set MODEL_API_KEY in the environment (never in the app).")
    return backend
