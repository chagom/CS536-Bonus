"""Offline tests for reading the Arduino's wiring self-check."""

import unittest

import prompt
from arduino_link import ArduinoLink


class ArduinoLinkTest(unittest.TestCase):
    def test_port_is_held_only_while_asked_for(self):
        link = ArduinoLink()
        self.assertFalse(link.wanted(now=100.0))
        link.feed(now=100.0)
        self.assertTrue(link.wanted(now=110.0))
        self.assertFalse(link.wanted(now=116.0))

    def test_nothing_before_the_first_report(self):
        self.assertIsNone(ArduinoLink().describe(now=100))

    def test_display_found(self):
        link = ArduinoLink()
        link.handle_line("STATUS oled=0x3c pin2=up pin12=up", now=100)
        text = link.describe(now=100.5)
        self.assertIn("answers on I2C at 0x3c", text)
        self.assertIn("no button press", text)

    def test_display_missing(self):
        link = ArduinoLink()
        link.handle_line("STATUS oled=none pin2=up pin12=up", now=100)
        self.assertIn("does NOT answer", link.describe(now=101))

    def test_press_names_the_pin(self):
        link = ArduinoLink()
        link.handle_line("STATUS oled=0x3c pin2=up pin12=up", now=100)
        link.handle_line("PRESS pin12", now=100.2)
        self.assertIn("pin 12 0 s ago", link.describe(now=100.4))

    def test_same_press_over_usb_and_wifi_counts_once(self):
        link = ArduinoLink()
        link.handle_line("PRESS pin2", now=100)
        link.handle_line("PRESS pin2", now=100.05)
        link.handle_line("PRESS pin12", now=100.06)
        link.handle_line("PRESS pin2", now=101)
        self.assertEqual([p["pin"] for p in link.feed(now=101)["presses"]], ["pin2", "pin12", "pin2"])

    def test_feed_needs_a_recent_status(self):
        link = ArduinoLink()
        self.assertFalse(link.feed(now=100)["available"])
        link.handle_line("STATUS oled=0x3c pin2=up pin12=up", now=100)
        self.assertTrue(link.feed(now=101)["available"])
        self.assertTrue(link.feed(now=101)["display_answers"])
        self.assertFalse(link.feed(now=110)["available"])

    def test_old_presses_are_dropped(self):
        link = ArduinoLink()
        link.handle_line("PRESS pin2", now=10)
        link.handle_line("STATUS oled=0x3c pin2=up pin12=up", now=100)
        self.assertNotIn("pin 2", link.describe(now=100))

    def test_silence_means_unplugged(self):
        link = ArduinoLink()
        link.handle_line("STATUS oled=0x3c pin2=up pin12=up", now=100)
        self.assertIn("unplugged or unpowered", link.describe(now=110))

    def test_snapshot_text_carries_it(self):
        text = prompt.describe_snapshot({"trigger": "periodic", "arduino": "Arduino self-check: x"})
        self.assertIn("Arduino self-check: x", text)


if __name__ == "__main__":
    unittest.main()
