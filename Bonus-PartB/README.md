# Part B: assembly assistant

The glasses (RayNeo X3 Pro) send their camera to the phone. The phone finds the breadboard,
checks the wiring against the Arduino Dino Game circuit, and draws hints back in the glasses.
When the hints are not enough, a small server on the laptop asks a vision model.

![Runner game circuit](../docs/images/circuit-runner.svg)

Devices I used: X3 Pro `A06B4A94816B563`, phone `ZT4228FMNW`, and a MacBook with the Arduino
plugged in. Use a real data cable for the glasses; a charging-only cable won't show up in adb.

## Build

```bash
./gradlew :app:installDebug :sender:installDebug
./gradlew :app:testDebugUnitTest
```

## Start the assistant server

```bash
python3 tools/start_agent_server.py
```

It looks for `OPENAI_API_KEY`, then my Keychain. If there is no key it still starts, but with a dummy model that gives fixed answers, so you can run everything without a key.

B-BOT's voice comes from Azure Speech, because it can raise the pitch at the end of a question (ElevenLabs is the backup). Set `AZURE_SPEECH_KEY` and `AZURE_SPEECH_REGION`, or store them with
`python3 tools/store_agent_keys.py`. Without them the phone's own text-to-speech reads the lines, just flatter.

## Run it

PAL 3.0 (campus WiFi) doesn't let the glasses and the phone talk to each other, so the glasses open a Wi-Fi Direct group and the phone joins it. Keep the phone on USB:

```bash
adb -s ZT4228FMNW reverse tcp:8095 tcp:8095
python3 Bonus-PartC/run_trials.py demo --network p2p --demo on --zoom on --circuit arduino-dino-game --assistant http://127.0.0.1:8095 --runs 1 --seconds 600
```

If Wi-Fi Direct gives you trouble, `--network usb` works too (both devices on USB). The live numbers are at `http://127.0.0.1:8090` after `adb -s ZT4228FMNW forward tcp:8090 tcp:8090`.

## Build Video: [from fresh build to AI hints in the glasses](https://youtu.be/D9bDtBY8HpE)

## Demo Video: [Progressive hints in the Dino game with missing wires](https://youtu.be/5wxfa7hEgfo)

## Zoom

`--zoom on` lets auto zoom follow the board, which helps standing a meter or so away. Seated with the board close, it kept losing the board as my head moved, so use `--zoom off` and press **Fit**: it fixes the camera to the part of the view the glasses screen covers. Then look at the board through the glasses screen. The demo video was recorded this way, seated at home.

## Alignment

The green box only lines up with the board if the display is aligned. Tap **Align**, put the yellow cross on the middle of the board and press OK. Holding **Align** does the full 5-point
alignment, but do that sitting down; standing, it came out worse. To go back to my last good alignment: `python3 tools/restore_calibration.py`.

## What to try

Plug a wire into the wrong hole and take your hands off the board. After 15 s it asks a question, then every 10 s it gets more specific (a rough box, a tighter box), and the last step
is the AI telling you exactly what to move.

## Results

| Where | Board found | Hole grid fitted |
|---|---|---|
| Seated at home, close (recorded sets) | 97–100% | 97–99% |
| Standing at the demo site (BRNG 2280), auto zoom on | 59% | 28% |
| Standing at BRNG 2280, auto zoom off | – | 0% |

Standing, the board is small in the camera view, so auto zoom matters. Wire colors were still
misread under the classroom light.
