#!/usr/bin/env python3
"""Summarizes what the phone app recognized during a replay, from a saved logcat.

    adb -s <phone> logcat -c
    (let the replay run for at least one 90 s loop)
    adb -s <phone> logcat -d > replay.txt
    python3 tools/replay_report.py replay.txt

Truth for recordings/x3pro_20261105-164706: button A3/A5/D3/D5, yellow wire E3-H15,
resistor G15-E18, LED A18-C18. The board is fully hidden by hands for part of the video.
"""
import collections
import re
import sys


def main(path):
    tracker, grid = collections.Counter(), collections.Counter()
    wires, resistor, led, button = (collections.Counter() for _ in range(4))
    for line in open(path, errors="ignore"):
        found = re.search(r" I[ /](BoardTracker|ResistorDetector|JumperDetector|PartDetector)(?:\(\s*\d+\))?\s*: (.*)", line)
        if not found:
            continue
        tag, text = found.groups()
        if tag == "BoardTracker":
            state = text.split()[0]
            if state in ("TRACKING", "LOW_CONFIDENCE", "LOST", "DETECTED"):
                tracker[state] += 1
        elif tag == "ResistorDetector":
            grid["failed" if "not fitted" in text else "fitted"] += 1
            match = re.match(r"(?:resistor )?([A-J]\d+-[A-J]\d+)", text)
            if match:
                resistor[match.group(1)] += 1
        elif tag == "JumperDetector":
            wires.update(re.findall(r"(\w+ [A-J]\d+-[A-J]\d+);", text))
        elif tag == "PartDetector":
            match = re.match(r"LED (\S+), button (.*?) \| (?:red dome|no red dome)", text)
            if match:
                led[match.group(1)] += 1
                button[match.group(2)] += 1
    for name, counter in (("tracker", tracker), ("hole grid", grid), ("wires", wires),
                          ("resistor", resistor), ("LED", led), ("button", button)):
        print(f"{name}: {counter.most_common(6)}")


if __name__ == "__main__":
    main(sys.argv[1])
