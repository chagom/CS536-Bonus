"""Offline contract tests for the laptop model backend."""

import json
import os
import unittest
from unittest.mock import patch

# Importing the server must not open the real Arduino port or a network socket.
os.environ.setdefault("ARDUINO_LINK", "off")

import backends
import level_gate
import prompt
import server
import speech


class SpeechLimitTest(unittest.TestCase):
    def test_keeps_two_sentences(self):
        self.assertEqual("One. Two?", prompt.limit_speech("One. Two? Three! Four."))

    def test_short_answer_is_untouched(self):
        self.assertEqual("Use hole E12.", prompt.limit_speech(" Use hole E12. "))

    def test_server_applies_the_limit(self):
        reply = server.normalize_reply({"speak": "One. Two. Three."}, {"nets": []})
        self.assertEqual("One. Two.", reply["speak"])


class CallBudgetTest(unittest.TestCase):
    def test_last_calls_are_kept_for_questions(self):
        budget = server.CallBudget(10)
        self.assertEqual(8, sum(budget.take("event") for _ in range(20)))
        self.assertEqual(2, sum(budget.take("user") for _ in range(20)))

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


class LookTest(unittest.TestCase):
    def test_keeps_a_well_formed_look(self):
        reply = server.normalize_reply({"speak": "Is this wire in E14 or E15?", "look": {
            "seen": "a red wire near E14", "kind": "confirm", "holes": ["e14", "E15"]}}, {"nets": []})
        self.assertEqual({"seen": "a red wire near E14", "kind": "confirm", "holes": ["E14", "E15"],
                          "also_seen": [], "checked": []}, reply["look"])

    def test_drops_unknown_kinds_and_off_board_holes(self):
        look = server.normalize_look({"seen": "hand over the board", "kind": "panic",
                                      "holes": ["RA1:4", "pin2", 7, "J30"]})
        self.assertEqual({"seen": "hand over the board", "kind": None, "holes": ["J30"], "also_seen": [], "checked": []}, look)

    def test_keeps_a_few_short_extra_sightings(self):
        look = server.normalize_look({"seen": "", "kind": None,
                                      "also_seen": ["white wire, Arduino 5V to + rail" + "x" * 40, "", 3, "a", "b", "c"]})
        self.assertEqual(["white wire, Arduino 5V to + rail" + "x" * 8, "3", "a", "b"], look["also_seen"])

    def test_only_known_checklist_items_are_ticked(self):
        look = server.normalize_look({"seen": "red wire into + rail", "kind": None,
                                      "checked": ["gnd", "everything", "plus5v"]})
        self.assertEqual(["plus5v", "gnd"], look["checked"])

    def test_empty_look_is_none(self):
        self.assertIsNone(server.normalize_look({"seen": "", "kind": None}))
        self.assertIsNone(server.normalize_look("I see a board"))

    def test_prompt_asks_for_the_three_moves(self):
        system = prompt.build_system_prompt({"name": "x", "description": "y", "components": [], "nets": []})
        for move in ("notice", "show_me", "confirm"):
            self.assertIn(move, system)


class SpeechTest(unittest.TestCase):
    def test_recognition_result(self):
        ok = {"RecognitionStatus": "Success", "DisplayText": "Yes.",
              "NBest": [{"Confidence": 0.91, "Display": "Yes."}]}
        self.assertEqual(speech.parse_azure_recognition(ok), ("Yes.", 0.91))
        self.assertEqual(speech.parse_azure_recognition({"RecognitionStatus": "InitialSilenceTimeout"}), ("", 0.0))
        self.assertEqual(speech.parse_azure_recognition({"RecognitionStatus": "Success", "NBest": [{"Display": ""}]}), ("", 0.0))

    def test_question_end_rises(self):
        ssml = speech.azure_ssml("I can't see it. Is it in E14 or E15?", voice="v")
        self.assertIn("I can't see it.", ssml)
        self.assertIn('E14 <prosody pitch="+18%">or E15?</prosody>', ssml)

    def test_statements_are_left_alone(self):
        ssml = speech.azure_ssml("The display is lit <now>.", voice="v")
        self.assertNotIn("pitch", ssml)
        self.assertIn("&lt;now&gt;", ssml)

    def test_short_question_lifts_its_last_word(self):
        self.assertIn('Want a <prosody pitch="+18%">hint?</prosody>', speech.azure_ssml("Want a hint?", voice="v"))

    def test_no_keys_means_no_voice(self):
        with patch.dict(os.environ, {"AZURE_SPEECH_KEY": "", "AZURE_SPEECH_REGION": "", "ELEVENLABS_API_KEY": ""}):
            self.assertFalse(speech.Speech().available)


class AccessCodeTest(unittest.TestCase):
    def test_this_laptop_needs_no_code(self):
        self.assertTrue(server.access_allowed("127.0.0.1", None, "abc"))

    def test_behind_a_tunnel_localhost_needs_the_code(self):
        self.assertFalse(server.access_allowed("127.0.0.1", None, "abc", everyone=True))
        self.assertFalse(server.access_allowed("127.0.0.1", "abd", "abc", everyone=True))
        self.assertTrue(server.access_allowed("127.0.0.1", "abc", "abc", everyone=True))

    def test_network_needs_the_right_code(self):
        self.assertTrue(server.access_allowed("192.168.4.9", "abc", "abc"))
        self.assertFalse(server.access_allowed("192.168.4.9", "abd", "abc"))
        self.assertFalse(server.access_allowed("192.168.4.9", None, "abc"))

    def test_network_is_refused_when_no_code_is_set(self):
        self.assertFalse(server.access_allowed("192.168.4.9", "", ""))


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


class AnswerTurnTest(unittest.TestCase):
    def test_an_answer_is_marked_for_the_model(self):
        text = backends.Backend.turn_text({"kind": "user", "text": "E14", "snapshot": {},
                                           "answer_to": "Is it in E14 or E15?"})
        self.assertTrue(text.startswith('Learner, answering your question "Is it in E14 or E15?": E14'))
        self.assertTrue(backends.Backend.turn_text(
            {"kind": "user", "text": "Why?", "snapshot": {}}).startswith("Learner: Why?"))

    def test_prompt_says_an_answer_keeps_the_level(self):
        self.assertIn("answering your question is not a request for help", prompt.build_system_prompt({}))

    def test_session_log_appends_turns(self):
        import tempfile
        with tempfile.TemporaryDirectory() as folder, patch.object(server, "LOG_DIR", folder):
            server.append_log("abc", {"type": "turn", "text": "E14"})
            server.append_log("abc", {"type": "turn", "text": "Why?"})
            with open(os.path.join(folder, "abc.jsonl")) as file:
                lines = [json.loads(line) for line in file]
        self.assertEqual(["E14", "Why?"], [line["text"] for line in lines])
        self.assertEqual("abc", lines[0]["session_id"])


def help_turn(kind, level, problem="missing connection required_power", enforce=True, trigger="user_question"):
    return {"kind": kind, "text": "help", "snapshot": {"trigger": trigger},
            "help": {"level": level, "problem": problem, "enforce": enforce,
                     "line": f"fixed line {level}" if 1 <= level <= 3 else None}}


def spoken(text, turn):
    return level_gate.gate({"speak": text, "progress": None, "glasses": None, "look": None}, turn)


class LevelGateTest(unittest.TestCase):
    def test_hole_names_below_level_three_hear_the_fixed_line(self):
        reply, rule = spoken("Check the wire in E14.", help_turn("user", 2))
        self.assertEqual(("fixed line 2", "hole"), (reply["speak"], rule))

    def test_rails_and_pins_count_too(self):
        self.assertEqual("rail", spoken("Is it on the + rail?", help_turn("user", 1))[1])
        self.assertEqual("rail", spoken("Look at RA1.", help_turn("user", 1))[1])
        self.assertEqual("pin", spoken("Which wire goes to pin 2?", help_turn("user", 2))[1])

    def test_level_three_names_spots_but_not_the_fix(self):
        self.assertIsNone(spoken("Check the wire ends in E14 and E15.", help_turn("user", 3))[1])
        reply, rule = spoken("Move it to E15.", help_turn("user", 3))
        self.assertEqual(("fixed line 3", "fix"), (reply["speak"], rule))
        self.assertEqual("fix", spoken("Plug the red wire into the other row.", help_turn("user", 3))[1])

    def test_level_four_and_direct_are_free(self):
        self.assertIsNone(spoken("Move the red wire to E15.", help_turn("user", 4))[1])
        self.assertIsNone(spoken("Move the red wire to E15.", help_turn("user", 1, enforce=False))[1])

    def test_no_open_problem_holds_the_level_one_two_rule(self):
        reply, rule = spoken("Move the red wire to E15.", help_turn("user", 0, problem=None))
        self.assertEqual((level_gate.FALLBACK, "hole"), (reply["speak"], rule))
        self.assertEqual("rail", spoken("It goes on the + rail.", help_turn("user", 0, problem=None))[1])
        self.assertIsNone(spoken("An LED needs a resistor.", help_turn("user", 0, problem=None))[1])
        self.assertIsNone(spoken("Move the red wire to E15.", help_turn("user", 0, problem=None, enforce=False))[1])

    def test_no_open_problem_events_speak_unless_they_name_a_spot(self):
        reply, rule = spoken("Nice start, the LED is in.", help_turn("event", 0, problem=None, trigger="hands_off"))
        self.assertEqual(("Nice start, the LED is in.", None), (reply["speak"], rule))
        reply, rule = level_gate.gate({"speak": "Put the red wire into E14.", "glasses": None, "look": None,
                                       "progress": {"next_step": "Add the resistor"}},
                                      help_turn("event", 0, problem=None, trigger="periodic"))
        self.assertEqual((None, "", "event_hole,next_step"), (reply["speak"], reply["progress"]["next_step"], rule))
        reply, rule = level_gate.gate({"speak": None, "glasses": None, "look": None,
                                       "progress": {"next_step": "The resistor comes next"}},
                                      help_turn("event", 0, problem=None, trigger="periodic"))
        self.assertEqual(("The resistor comes next", None), (reply["progress"]["next_step"], rule))

    def test_the_no_problem_rule_flips_off(self):
        level_gate.NO_PROBLEM_RULE = False
        try:
            self.assertIsNone(spoken("Move the red wire to E15.", help_turn("user", 0, problem=None))[1])
        finally:
            level_gate.NO_PROBLEM_RULE = True

    def test_leaky_dummy_at_level_zero(self):
        backend = backends.DummyBackend("leaky")
        turn = help_turn("user", 0, problem=None)
        raw = server.normalize_reply(backend.respond("", [], turn), {"nets": [{"id": "required_power"}]})
        reply, rule = level_gate.gate(raw, turn)
        self.assertEqual(level_gate.FALLBACK, reply["speak"])
        self.assertTrue(rule.startswith("hole"), rule)

    def test_concepts_and_ordinary_words_pass(self):
        for text in ["An LED needs a resistor to limit the current.",
                     "SDA carries the data on the I2C bus, SCL the clock.",
                     "Every part looks fine. Each LED has a long and a short leg.",
                     "A push button joins its two sides while you press it.",
                     "The switch closes the circuit."]:
            self.assertIsNone(spoken(text, help_turn("user", 1))[1], text)

    def test_events_stay_quiet_about_the_problem(self):
        reply, rule = spoken("The red wire looks loose.", help_turn("event", 1, trigger="hands_off"))
        self.assertEqual((None, "event_quiet"), (reply["speak"], rule))
        self.assertEqual("event_hole", spoken("Something is off near E14.", help_turn("event", 2, trigger="periodic"))[1])
        self.assertIsNone(spoken("I can see the breadboard.", help_turn("event", 1, trigger="board_found"))[1])
        self.assertIsNone(spoken("Nice, the LED works now!", help_turn("event", 2, trigger="screen_lit"))[1])

    def test_next_step_seen_and_glasses_are_held_too(self):
        reply, rule = level_gate.gate({"speak": None, "glasses": {"message": "Red wire to E14", "level": 2},
                                       "progress": {"completed": [], "incorrect": [], "next_step": "Add the red wire",
                                                    "summary": ""},
                                       "look": {"seen": "red wire in E14", "kind": "notice", "holes": ["E14"]}},
                                      help_turn("event", 2, trigger="periodic"))
        self.assertEqual("", reply["progress"]["next_step"])
        self.assertEqual("", reply["look"]["seen"])
        self.assertIsNone(reply["glasses"])
        self.assertEqual("next_step,seen,glasses", rule)

    def test_leaky_dummy_replies_are_filtered(self):
        backend = backends.DummyBackend("leaky")
        circuit = {"nets": [{"id": "required_power"}]}
        turn = help_turn("user", 2)
        reply, rule = level_gate.gate(server.normalize_reply(backend.respond("", [], turn), circuit), turn)
        self.assertEqual(("fixed line 2", "hole,next_step,seen,glasses"), (reply["speak"], rule))
        turn = help_turn("event", 3, trigger="hands_off")   # holes may be named at 3, the fix not
        raw = server.normalize_reply(backend.respond("", [], turn), circuit)
        reply, rule = level_gate.gate(raw, turn)
        self.assertEqual((None, "event_fix", "red wire in E14"), (reply["speak"], rule, reply["look"]["seen"]))
        self.assertIsNone(level_gate.gate(raw, help_turn("event", 4, trigger="hands_off"))[1])


if __name__ == "__main__":
    unittest.main()
