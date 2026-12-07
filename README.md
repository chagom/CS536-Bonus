# BonusGlass: an EDITH for learning circuits

The idea: put on smart glasses, build an Arduino circuit, and have something like EDITH watching
over your shoulder. Not one that just tells you the answer, though. When you get stuck it helps a
little at a time: first a question, then a box around the area that's wrong, then a tighter box,
and only at the end does the AI tell you exactly what to move. The less you need, the less it says.

How it works: the glasses stream their camera to an Android phone. The phone finds the breadboard, reads which parts and wires are where, 
compares that with the circuit you're building, and draws hints back in the glasses. A small server on the laptop calls a vision model 
for the last hint step and for your questions. The demo circuit is a little Arduino runner game on an OLED with two buttons.

<img src="docs/images/phone-tracking.jpg" width="420" alt="The phone tracking the breadboard">

*The phone tracking the board: green is the board outline, yellow is a hint box.*

CS536 project, so a lot of it is about the network: how the video gets from the glasses to the phone and what each network does to it.

| Part | What | Where to look | Tag |
|---|---|---|---|
| A | Streaming the glasses' camera to the phone | [Bonus-PartA](Bonus-PartA/README.md) | `BONUS-PartA` |
| B | The assistant: tracking, checking, hints, AI | [Bonus-PartB](Bonus-PartB/README.md) | `BONUS-PartB` |
| C | Measuring the stream over different networks | [Bonus-PartC](Bonus-PartC/README.md) | `BONUS-PartC` |
| D | H.265 for the 5G uplink | [Bonus-PartD](Bonus-PartD/README.md) | `BONUS-PartD` |

## Code

- `app/`: the phone app (tracking, circuit checks, hint ladder, dashboard)
- `sender/`: the glasses app (camera, H.264/H.265 stream, display)
- `agent_server/`: the laptop server that talks to the vision model
- `arduino/`: the runner game and its wiring self-check
- `Bonus-PartC/`, `Bonus-PartD/`, `tools/`: measurement and helper scripts

## Build Video: [from fresh build to AI hints in the glasses](https://youtu.be/D9bDtBY8HpE)

## Demo Video: [Progressive hints in the Dino game with missing wires](https://youtu.be/5wxfa7hEgfo)

## Quick start

```bash
./gradlew :app:installDebug :sender:installDebug
./gradlew :app:testDebugUnitTest
python3 tools/start_agent_server.py
```

Then follow [Part B](Bonus-PartB/README.md) to connect the glasses and run the demo.
