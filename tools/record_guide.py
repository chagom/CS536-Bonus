#!/usr/bin/env python3
"""Talks the wearer through a recording in RECORDING_PLAN.md, so nobody has to count seconds.

For each step it says what to do and waits for Enter. It then waits for the hold time, takes
the still, and logs the time. Start the raw stream recording first, in another terminal.

    python3 tools/record_guide.py x3pro-controlled-01
    python3 tools/record_guide.py x3pro-controlled-01 --from 6   # continue from step 6
    python3 tools/record_guide.py x3pro-runner-01 --plan runner  # the two-button game circuit
"""
import argparse
import subprocess
import time
import urllib.request

# (still name, what to do, what to say, seconds to hold)
LED_BUTTON_STEPS = [
    ("empty", "Empty board", "Look at the empty board.", 10),
    ("resistor", "Resistor I10-G15", "Plug the resistor into I10 and G15.", 8),
    ("led", "LED long leg A21, short leg A22", "Plug the LED's long leg into A21 and the short leg into A22.", 8),
    ("button", "Button E8/F8, E10/F10", "Plug the button into E8, F8, E10 and F10.", 8),
    ("yellow", "Yellow wire B21-F15", "Plug the yellow wire into B21 and F15.", 8),
    ("red-lead", "Red power lead from outside to J-side + rail, column 2", "Plug the red power lead, from outside the board, into the plus rail on the J side, next to column 2.", 8),
    ("black-lead", "Black power lead from outside to J-side - rail, column 2", "Plug the black power lead, from outside the board, into the minus rail on the J side, next to column 2.", 8),
    ("red-jumper", "Red jumper J-side + rail column 5 - J8", "Plug the red jumper into the plus rail next to column 5 and J8.", 8),
    ("black-jumper", "Black jumper J-side - rail column 28 - E22", "Plug the black jumper into the minus rail next to column 28 and E22.", 8),
    ("complete", "Complete, leave it", "Complete. Keep looking at it.", 12),
    ("press", "Hold the button, the LED lights", "Hold the button down. The LED should light up.", 6),
    ("removed", "Remove the yellow wire", "Remove the yellow wire.", 25),
    ("wrong", "Yellow wire wrongly in B21-F20", "Plug the yellow wire into B21 and F20.", 12),
    ("fixed", "Fix the yellow wire to B21-F15", "Plug the yellow wire back into B21 and F15.", 12),
]
RUNNER_STEPS = [
    ("empty", "Empty board, Arduino above the board (row A side), USB unplugged", "Look at the empty board. Keep the USB unplugged.", 10),
    ("oled", "OLED pins E14 SDA, E15 SCK, E16 VDD, E17 GND, screen facing down", "Plug the OLED pins into E14 to E17. SDA is 14, GND is 17.", 8),
    ("jump-button", "Large jump button on the left D4/G4, D6/G6", "Plug the jump button on the left into D4, G4, D6 and G6.", 8),
    ("duck-button", "Large crouch button on the right D24/G24, D26/G26", "Plug the crouch button on the right into D24, G24, D26 and G26.", 8),
    ("red-lead", "Red power lead Arduino 5V - A-side + rail, column 2", "Plug the red power lead into Arduino 5V and the plus rail on the A side, next to column 2.", 8),
    ("black-lead", "Black power lead Arduino GND - A-side - rail, column 2", "Plug the black power lead into Arduino GND and the minus rail on the A side, next to column 2.", 8),
    ("oled-gnd", "Black jumper - rail column 17 - A17 (OLED GND), straight", "Plug a black jumper straight into A17 and the minus rail hole next to column 17.", 8),
    ("oled-vdd", "Red jumper + rail column 16 - A16 (OLED VDD), straight", "Plug a red jumper straight into A16 and the plus rail hole next to column 16.", 8),
    ("jump-gnd", "Black jumper - rail column 4 - A4, straight", "Plug a black jumper straight into A4 and the minus rail hole next to column 4.", 8),
    ("duck-gnd", "Black jumper - rail column 24 - A24", "Plug a black jumper straight into A24 and the minus rail hole next to column 24.", 8),
    ("scl", "Blue wire A15 - Arduino SCL", "Plug the blue wire into A15 and Arduino SCL.", 8),
    ("sda", "Yellow wire A14 - Arduino SDA", "Plug the yellow wire into A14 and Arduino SDA.", 8),
    ("jump-signal", "White wire A6 - Arduino pin 2", "Plug the white wire into A6 and Arduino pin 2.", 8),
    ("duck-signal", "Green wire A26 - Arduino pin 12", "Plug the green wire into A26 and Arduino pin 12.", 8),
    ("complete", "Complete, plug in USB and check the screen lights", "Plug in the USB and watch the screen light up.", 12),
    ("swap-off", "Unplug USB, swap the A14 and A15 wires at the Arduino", "Unplug the USB and swap the blue and yellow wires at the Arduino.", 10),
    ("swap-on", "Plug in USB, the screen should stay dark", "Plug in the USB. The screen should stay dark.", 12),
    ("fixed", "Unplug USB, fix, plug USB back in", "Unplug the USB, fix the wires, and plug it back in.", 12),
]
# Live-demo path on the LED circuit: two failed tries on the same wire, two questions, then the fix.
LED_DEMO_STEPS = [
    ("ready", "Everything but the yellow wire is in", "Everything is in except the yellow wire. Look at the board.", 8),
    ("wrong1", "Yellow wire wrongly in B21-F20", "Plug the yellow wire into B21 and F20.", 7),
    ("wrong2", "Move the F20 end to F18, still wrong", "Move the yellow wire's F20 end to F18.", 7),
    ("stuck", "Stuck: hands away, just look", "Now act stuck. Keep your hands away and just look at the board.", 15),
    ("ask", "Say you are not sure, out loud", "Say out loud: I'm not sure what's wrong.", 10),
    ("fixed", "Move the yellow wire to B21-F15", "Move the yellow wire to F15.", 8),
    ("press", "Hold the button, the LED lights", "Hold the button down. The LED should light up.", 6),
]
# Same path on the game circuit, USB unplugged: the screen's VDD jumper shorts to GND, then to SDA.
RUNNER_DEMO_STEPS = [
    ("ready", "Everything but the OLED VDD red jumper is in, USB unplugged", "Everything is in except the red jumper for the screen. Keep the USB unplugged.", 8),
    ("wrong1", "Red jumper + rail column 16 - A17, wrong", "Plug the red jumper into the plus rail next to column 16 and A17.", 7),
    ("wrong2", "Move the A17 end to A14, still wrong", "Move the red jumper's A17 end to A14.", 7),
    ("stuck", "Stuck: hands away, just look", "Now act stuck. Keep your hands away and just look at the board.", 15),
    ("ask", "Say you are not sure, out loud", "Say out loud: I'm not sure what's wrong.", 10),
    ("fixed", "Move the red jumper to A16", "Move the red jumper to A16.", 8),
    ("power", "Plug in the USB, the screen lights", "Plug in the USB. The screen should light up.", 10),
    ("press", "Press the jump button", "Press the jump button.", 6),
]
MOTION_STEPS = [
    ("motion", "Turn the head slowly left and right", "Look at the finished board and slowly turn your head left and right.", 15),
    ("near", "Look from close", "Move a little closer to the board.", 10),
    ("far", "Look from farther", "Move a little away from the board.", 10),
    ("occluded", "Cover half the board with a hand", "Cover half the board with your hand.", 10),
    ("uncovered", "Remove the hand and keep looking", "Take your hand away and keep looking.", 10),
]


def setup(steps, keep):
    """Building steps before a demo, short holds; already done means just press Enter."""
    return [(still, "Setup: " + label, spoken, 2) for still, label, spoken, _ in steps if still in keep]


LED_SETUP = setup(LED_BUTTON_STEPS, {"resistor", "led", "button", "red-lead", "black-lead", "red-jumper", "black-jumper"})
RUNNER_SETUP = setup(RUNNER_STEPS, {"oled", "jump-button", "duck-button", "red-lead", "black-lead", "oled-gnd",
                                    "jump-gnd", "duck-gnd", "scl", "sda", "jump-signal", "duck-signal"})
PLANS = {"led-button": LED_BUTTON_STEPS, "runner": RUNNER_STEPS,
         "led-demo": LED_SETUP + LED_DEMO_STEPS, "runner-demo": RUNNER_SETUP + RUNNER_DEMO_STEPS}
HANDS_AWAY_SECONDS = 1


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("name")
    parser.add_argument("--from", dest="first", type=int, default=1)
    parser.add_argument("--plan", choices=PLANS, default="led-button")
    parser.add_argument("--motion", action="store_true", help="end with the motion and occlusion steps")
    parser.add_argument("--dry-run", action="store_true", help="no voice, stills or waiting")
    args = parser.parse_args()
    steps = PLANS[args.plan] + (MOTION_STEPS if args.motion else [])

    def say(text):
        print("  >", text, flush=True)
        if not args.dry_run:
            subprocess.run(["say", "-v", "Samantha", text], check=False)

    def wait(seconds):
        if not args.dry_run:
            time.sleep(seconds)

    with open(f"recordings/{args.name}_events.txt", "a", encoding="utf-8") as log:
        for number, (still, label, spoken, hold) in enumerate(steps, 1):
            if number < args.first:
                continue
            print(f"\n[{number}/{len(steps)}] {label}", flush=True)
            say(spoken)
            note = input("  Enter when done, or type what went wrong first > ").strip()
            placed = time.strftime("%H:%M:%S")
            if note:
                say("Noted.")
            wait(HANDS_AWAY_SECONDS)
            say("Hands away.")
            wait(hold)
            path = f"recordings/{args.name}_still{number:02d}-{still}.jpg"
            saved = "dry run"
            if not args.dry_run:
                try:
                    with urllib.request.urlopen("http://127.0.0.1:8082/snapshot", timeout=15) as reply:
                        data = reply.read()
                    with open(path, "wb") as file:
                        file.write(data)
                    saved = path
                except OSError as error:
                    saved = f"still failed: {error}"
                    say("The photo failed.")
            print(f"  {saved}", flush=True)
            log.write(f"{number}\t{placed}\t{label}\thold {hold}s\t{saved}"
                      + (f"\tMISTAKE {note}" if note else "") + "\n")
            log.flush()
    say("All done.")


if __name__ == "__main__":
    main()
