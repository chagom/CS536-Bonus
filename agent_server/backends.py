"""Model backends. Each turns (system prompt, history, new turn) into a reply dict.

To add a provider, subclass Backend, read its key from MODEL_API_KEY, convert the
provider-neutral history into the provider's message format (text + JPEG image per
turn), ask for the JSON reply described in prompt.REPLY_FORMAT, and register it in
create_backend(). The server validates and trims whatever comes back.
"""

import json
import logging
import os
import re
import urllib.error
import urllib.request

from prompt import describe_snapshot

log = logging.getLogger("agent_server")


class Backend:
    name = "base"

    def respond(self, system_prompt, history, turn):
        """history: list of {"turn": <earlier request body>, "reply": <reply dict>}."""
        raise NotImplementedError

    def _model_for(self, turn):
        return self.name

    @staticmethod
    def turn_text(turn):
        """Text part of a turn; the snapshot image is sent alongside it."""
        snapshot = describe_snapshot(turn["snapshot"])
        if turn["kind"] == "user":
            asked = turn.get("answer_to")
            who = f'Learner, answering your question "{asked}"' if asked else "Learner"
            return f"{who}: {turn['text']}\n\nSnapshot:\n{snapshot}"
        return f"[APP EVENT, not the learner speaking]\n{snapshot}"

    @staticmethod
    def parse_reply(text):
        """Extracts the reply from a model's text, keeping what it can if the JSON is cut off.

        A learner should still hear the answer when the output limit truncates the JSON or
        the model answers in plain text. Progress and glasses notes are dropped in that case.
        """
        start, end = text.find("{"), text.rfind("}")
        if start >= 0 and end > start:
            try:
                return json.loads(text[start:end + 1])
            except json.JSONDecodeError:
                pass
        speak = Backend._salvage_speak(text) if start >= 0 else text.strip()
        if not speak:
            raise RuntimeError(f"model reply was unusable: {text[:200]!r}")
        log.warning("model reply was not valid JSON; kept only the spoken text")
        return {"speak": speak, "progress": None, "glasses": None}

    @staticmethod
    def _salvage_speak(text):
        match = re.search(r'"speak"\s*:\s*"((?:[^"\\]|\\.)*)("?)', text)
        if not match:
            return ""
        value, closed = match.group(1), match.group(2)
        if value.endswith("\\") and not value.endswith("\\\\"):
            value = value[:-1]
        try:
            value = json.loads('"' + value + '"')
        except json.JSONDecodeError:
            return ""
        if not closed:
            # Cut off mid-sentence: speak only the sentences that finished.
            ends = [value.rfind(mark) for mark in ".!?"]
            if max(ends) > 0:
                value = value[:max(ends) + 1]
        return value.strip()


class DummyBackend(Backend):
    """No model. Lets the phone, triggers, and server be tested end to end.

    DUMMY_REPLIES=leaky gives away the fix on every turn but board_found, to try the level gate.
    """

    name = "dummy"
    LEAKY = {
        "user": {"speak": "Move the red wire from E14 into the + rail.", "progress": {
            "completed": [], "incorrect": [], "next_step": "Plug the red wire into RA1:5", "summary": ""},
            "glasses": {"message": "Red wire to RA1", "level": 4},
            "look": {"seen": "red wire in E14, not on the + rail", "kind": "confirm", "holes": ["E14"]}},
        "event": {"speak": "The red wire should go into the + rail, not E14.", "progress": None,
                  "glasses": None, "look": {"seen": "red wire in E14", "kind": "notice", "holes": ["E14"]}},
    }

    def __init__(self, replies=None):
        self.leaky = (replies or os.environ.get("DUMMY_REPLIES")) == "leaky"

    def respond(self, system_prompt, history, turn):
        snapshot = turn["snapshot"]
        if self.leaky and snapshot.get("trigger") != "board_found":
            return json.loads(json.dumps(self.LEAKY[turn["kind"]]))
        has_image = bool(snapshot.get("image_jpeg_base64"))
        if turn["kind"] == "user":
            return {
                "speak": "No model is connected yet. I heard{}: {}".format(
                    " your answer" if turn.get("answer_to") else "", turn["text"]),
                "progress": None,
                "glasses": {"message": "Model not connected", "level": 0},
            }
        if has_image and "screen dark" in str(snapshot.get("wire_summary")):
            # Lets the phone's handling of a look be tried without a paid model.
            return {
                "speak": "The two wires at the display look crossed. Want a hint?",
                "progress": {"completed": ["dino_power", "dino_jump"], "incorrect": ["dino_sda"],
                             "next_step": "", "summary": "Dummy progress"},
                "glasses": {"message": "Display wires crossed?", "level": 1},
                "look": {"seen": "Dummy look: display wires", "kind": "notice", "holes": ["E14", "E17"],
                         "also_seen": ["white wire, Arduino 5V to + rail"], "checked": ["plus5v"]},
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


class OpenAIBackend(Backend):
    """OpenAI Responses API backend, using only Python's standard library.

    The key is read on the laptop when the server starts.  It is never returned
    to the phone or written to the repository.  Earlier turns are sent as text
    only; the current turn is the one that includes the board image.  This keeps
    useful conversational continuity without repeatedly uploading old frames.
    """

    name = "openai"
    endpoint = "https://api.openai.com/v1/responses"
    max_history_turns = 4
    # Room for the spoken answer plus the progress JSON; reasoning models also spend this
    # budget on reasoning, and a reply cut off here loses its progress update.
    max_output_tokens = 800

    def __init__(self):
        self.api_key = os.environ.get("OPENAI_API_KEY") or os.environ.get("MODEL_API_KEY")
        # Conversation is cheap by default. A stronger model can be reserved for the
        # relatively rare requests that actually contain a current board image.
        legacy_model = os.environ.get("OPENAI_MODEL")
        self.text_model = os.environ.get("OPENAI_TEXT_MODEL", legacy_model or "gpt-6-luna")
        self.vision_model = os.environ.get("OPENAI_VISION_MODEL", legacy_model or self.text_model)
        self.image_detail = os.environ.get("OPENAI_IMAGE_DETAIL", "high")
        # A tutor reply needs a quick look, not long deliberation; with the default effort the
        # model spent the whole output budget thinking and took about 10 s.
        self.reasoning_effort = os.environ.get("OPENAI_REASONING_EFFORT", "low")
        self.timeout_seconds = int(os.environ.get("MODEL_TIMEOUT_SECONDS", "60"))

    def respond(self, system_prompt, history, turn):
        payload = {
            "model": self._model_for(turn),
            "instructions": system_prompt,
            "input": self._input(history, turn),
            "max_output_tokens": self.max_output_tokens,
        }
        if self.reasoning_effort:
            payload["reasoning"] = {"effort": self.reasoning_effort}
        request = urllib.request.Request(
            self.endpoint,
            data=json.dumps(payload).encode("utf-8"),
            headers={
                "Authorization": "Bearer " + self.api_key,
                "Content-Type": "application/json",
            },
            method="POST",
        )
        try:
            with urllib.request.urlopen(request, timeout=self.timeout_seconds) as response:
                result = json.loads(response.read().decode("utf-8"))
        except urllib.error.HTTPError as error:
            detail = error.read().decode("utf-8", errors="replace")[:1000]
            raise RuntimeError("OpenAI API returned HTTP {}: {}".format(error.code, detail)) from error
        except urllib.error.URLError as error:
            raise RuntimeError("Could not reach the OpenAI API: {}".format(error.reason)) from error
        if result.get("status") == "incomplete":
            log.warning("model reply incomplete: %s", result.get("incomplete_details"))
        usage = result.get("usage") or {}
        # Where the time goes: image tokens count as input, thinking as reasoning output.
        log.info("model tokens: input %s, output %s (reasoning %s), image detail %s",
                 usage.get("input_tokens"), usage.get("output_tokens"),
                 (usage.get("output_tokens_details") or {}).get("reasoning_tokens"),
                 self.image_detail if turn["snapshot"].get("image_jpeg_base64") else "-")
        return self.parse_reply(self._output_text(result))

    def _model_for(self, turn):
        return self.vision_model if turn["snapshot"].get("image_jpeg_base64") else self.text_model

    def _input(self, history, turn):
        items = []
        for earlier in history[-self.max_history_turns:]:
            earlier_turn = earlier["turn"]
            items.append({
                "role": "user",
                "content": [{"type": "input_text", "text": self.turn_text(earlier_turn)}],
            })
            prior_reply = earlier["reply"]
            prior_progress = prior_reply.get("progress") or {}
            prior_text = prior_reply.get("speak") or prior_progress.get("summary", "")
            if prior_text:
                items.append({
                    "role": "assistant",
                    "content": [{"type": "output_text", "text": prior_text}],
                })

        content = [{"type": "input_text", "text": self.turn_text(turn)}]
        image = turn["snapshot"].get("image_jpeg_base64")
        if image:
            # The app already produces JPEG, so do not decode/re-encode it on the server.
            content.append({
                "type": "input_image",
                "image_url": "data:image/jpeg;base64," + image,
                # The tutor reads wires and display pins from it; "low" is too coarse for that.
                "detail": self.image_detail,
            })
        items.append({"role": "user", "content": content})
        return items

    @staticmethod
    def _output_text(result):
        # Responses normally includes output_text.  The fallback supports the
        # documented output-item shape too, which is useful for mocked tests.
        if isinstance(result.get("output_text"), str):
            return result["output_text"]
        text = []
        for item in result.get("output", []):
            for content in item.get("content", []):
                if content.get("type") == "output_text":
                    text.append(content.get("text", ""))
        return "\n".join(text)


def create_backend(name):
    backends = {DummyBackend.name: DummyBackend, OpenAIBackend.name: OpenAIBackend}
    if name not in backends:
        raise SystemExit(f"Unknown MODEL_BACKEND '{name}'. Available: {', '.join(backends)}")
    if name == OpenAIBackend.name and not (os.environ.get("OPENAI_API_KEY") or os.environ.get("MODEL_API_KEY")):
        raise SystemExit("Set OPENAI_API_KEY (or MODEL_API_KEY) in the laptop environment, never in the app.")
    backend = backends[name]()
    return backend
