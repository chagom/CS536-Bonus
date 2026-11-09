"""Offline contract tests for the laptop model backend."""

import json
import os
import unittest
from unittest.mock import patch

# Importing the server must not open the real Arduino port or a network socket.
os.environ.setdefault("ARDUINO_LINK", "off")

import backends
import prompt
import server


class SpeechLimitTest(unittest.TestCase):
    def test_keeps_two_sentences(self):
        self.assertEqual("One. Two?", prompt.limit_speech("One. Two? Three! Four."))

    def test_short_answer_is_untouched(self):
        self.assertEqual("Use hole E12.", prompt.limit_speech(" Use hole E12. "))

    def test_server_applies_the_limit(self):
        reply = server.normalize_reply({"speak": "One. Two. Three."}, {"nets": []})
        self.assertEqual("One. Two.", reply["speak"])


class CallBudgetTest(unittest.TestCase):
    def test_stops_at_the_limit(self):
        budget = server.CallBudget(2)
        self.assertEqual([True, True, False, False], [budget.take() for _ in range(4)])
        self.assertEqual(2, budget.used)

    def test_zero_means_no_limit(self):
        budget = server.CallBudget(0)
        self.assertTrue(all(budget.take() for _ in range(100)))


class FakeResponse:
    def __init__(self, payload):
        self.payload = payload

    def read(self):
        return json.dumps(self.payload).encode("utf-8")

    def __enter__(self):
        return self

    def __exit__(self, *args):
        return False


class OpenAIBackendTest(unittest.TestCase):
    def setUp(self):
        self.old_key = os.environ.get("OPENAI_API_KEY")
        os.environ["OPENAI_API_KEY"] = "test-key"

    def tearDown(self):
        if self.old_key is None:
            os.environ.pop("OPENAI_API_KEY", None)
        else:
            os.environ["OPENAI_API_KEY"] = self.old_key

    @patch("backends.urllib.request.urlopen")
    def test_sends_current_image_and_parses_json_reply(self, urlopen):
        urlopen.return_value = FakeResponse({"output_text": json.dumps({
            "speak": "The resistor is connected.", "progress": None, "glasses": None,
        })})
        backend = backends.OpenAIBackend()
        reply = backend.respond("system", [], {
            "kind": "user", "text": "Does this look right?",
            "snapshot": {"board_tracked": True, "image_jpeg_base64": "aW1hZ2U="},
        })
        self.assertEqual("The resistor is connected.", reply["speak"])
        request = urlopen.call_args.args[0]
        payload = json.loads(request.data.decode("utf-8"))
        self.assertEqual("gpt-6-luna", payload["model"])
        current_content = payload["input"][-1]["content"]
        self.assertEqual("input_image", current_content[1]["type"])
        self.assertIn("data:image/jpeg;base64,aW1hZ2U=", current_content[1]["image_url"])

    def test_routes_text_and_image_turns_to_separate_models(self):
        with patch.dict(os.environ, {"OPENAI_TEXT_MODEL": "text-model",
                                     "OPENAI_VISION_MODEL": "vision-model"}):
            backend = backends.OpenAIBackend()
        self.assertEqual("text-model", backend._model_for({"snapshot": {}}))
        self.assertEqual("vision-model", backend._model_for({
            "snapshot": {"image_jpeg_base64": "image"},
        }))

    def test_history_has_no_old_images(self):
        backend = backends.OpenAIBackend()
        items = backend._input([{
            "turn": {"kind": "user", "text": "Earlier", "snapshot": {"image_jpeg_base64": "old"}},
            "reply": {"speak": "Earlier reply"},
        }], {"kind": "user", "text": "Now", "snapshot": {}})
        self.assertEqual(3, len(items))
        self.assertEqual(1, len(items[0]["content"]))
        self.assertEqual("output_text", items[1]["content"][0]["type"])

    def test_truncated_json_still_speaks_the_finished_sentences(self):
        reply = backends.Backend.parse_reply(
            '{"speak": "The LED needs a resistor. It limits the curr')
        self.assertEqual("The LED needs a resistor.", reply["speak"])
        self.assertIsNone(reply["progress"])

    def test_json_cut_off_after_speak_keeps_all_of_it(self):
        reply = backends.Backend.parse_reply(
            '{"speak": "Check \\"E12\\" first", "progress": {"completed": ["pow')
        self.assertEqual('Check "E12" first', reply["speak"])

    def test_plain_text_reply_is_spoken(self):
        self.assertEqual("Yes, that looks fine.",
                         backends.Backend.parse_reply("Yes, that looks fine.")["speak"])

    def test_unusable_reply_is_a_model_failure(self):
        for text in ("", '{"progress": {"comp'):
            with self.assertRaises(RuntimeError):
                backends.Backend.parse_reply(text)

    def test_complete_json_is_returned_whole(self):
        reply = backends.Backend.parse_reply('{"speak": null, "progress": {"completed": []}}')
        self.assertIsNone(reply["speak"])
        self.assertEqual([], reply["progress"]["completed"])

    def test_output_limit_leaves_room_for_the_progress_json(self):
        self.assertGreaterEqual(backends.OpenAIBackend().max_output_tokens, 600)

    def test_history_allows_a_silent_event_reply(self):
        backend = backends.OpenAIBackend()
        items = backend._input([{
            "turn": {"kind": "event", "snapshot": {}},
            "reply": {"speak": None, "progress": None},
        }], {"kind": "user", "text": "Now", "snapshot": {}})
        self.assertEqual(2, len(items))


if __name__ == "__main__":
    unittest.main()
