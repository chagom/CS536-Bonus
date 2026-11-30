# Part C: network measurements

I wanted to know which network hurts the stream the most, so I kept one fixed server and changed
only the phone's network. The server is a small Azure VM that replays a recorded glasses stream.
I measured the phone on home Wi-Fi, campus Wi-Fi (PAL3.0) and 5G through my iPhone's tethering:
downlink (VM to phone), uplink (phone to VM), HTTP/3 vs HTTP/1.1, and the downlink again with
the vision running. I also measured the real glasses over USB (L1) and Wi-Fi Direct (L2).

Every run saves the phone's metrics, its log and the run settings under `Bonus-PartC/raw/`.

## Before you start

The phone goes on the Mac's USB for every run. Install the app and the test APK:

```bash
./gradlew :app:installDebug :app:installDebugAndroidTest :sender:installDebug
```

Then start the VM. It costs about $0.04 an hour, so stop it when you're done:

```bash
az vm start -g bonusglass-vm -n bonusglass-replay
```

You don't need to set anything else. The scripts read the VM's address and access codes through
`vm_env.py` (from my Keychain, or from the VM itself) and never print them.

## One network

Connect the phone to the network you want to test, then:

```bash
python3 Bonus-PartC/run_block.py pal3 --runs 10
```

This runs downlink, uplink, HTTP/3 vs HTTP/1.1 and vision-on, 10 runs of 60 s each, about 50
minutes. The first word is just a label (`home`, `pal3`, `5g`). To run one part only:
`python3 Bonus-PartC/run_block.py 5g up --runs 10`. On 5G the iPhone kept switching between 5G
and LTE, so I added `--ask-radio` to `run_trials.py` to write down what it showed after each run.

## The real glasses

Same settings as the demo (1280x960 H.264, vision and auto zoom on), 10 runs:

```bash
python3 Bonus-PartC/run_live.py l1 --where home
python3 Bonus-PartC/run_live.py l2 --where site
```

For L2 the glasses need the cable once to open the Wi-Fi Direct group, and the script tells you
when to unplug them. I did L2 wearing the glasses at the demo site (BRNG 2280), and L1 at home
with the glasses on a desk. USB has no radio, so where you run L1 doesn't matter much.

## Results

```bash
python3 Bonus-PartC/summarize.py
```

This prints mean, median, sd and p95 for every condition and also writes `summary.csv`.
`app_kpis.py` reads the app's own session log. In these runs nobody was building a circuit, so
only the share of time the board was tracked has a value; the hint and AI columns stay empty:

```bash
python3 Bonus-PartC/app_kpis.py --metrics Bonus-PartC/raw/L2-p2p-site/run-01.csv Bonus-PartC/raw/L2-p2p-site/run-01.session.jsonl
```

Don't forget the VM:

```bash
az vm deallocate -g bonusglass-vm -n bonusglass-replay
```

## Results

Replay from the VM, 10 runs of 60 s per network. Counted over the last 50 s of each run (the
first 10 s is connecting); means, RTT is the median:

| | Home Wi-Fi | PAL3.0 | 5G (iPhone tethering) |
|---|---|---|---|
| Downlink jitter | 2.4 ms | 5.7 ms | 22.2 ms |
| Downlink stalls | 0 | 0.4 | 2.3 |
| Uplink delivered (of 4.8 Mbps) | 4.75 Mbps | 4.75 Mbps | 3.84 Mbps |
| Uplink stalls / time stalled | 0 / 0 s | 0.2 / 0.0 s | 11.2 / 8.5 s |
| Uplink RTT | 14 ms | 15 ms | 166 ms |
| Board found / grid fitted, vision on | 95% / 92% | 95% / 92% | 96% / 92% |

HTTP/3 vs HTTP/1.1 changed nothing useful: on 5G 15.4 vs 17.6 fps and 568 vs 193 ms to the
first packet. The real glasses, 10 runs each:

| | L1 USB (home) | L2 Wi-Fi Direct (BRNG 2280) |
|---|---|---|
| fps / Mbps | 29.6 / 7.88 | 29.4 / 7.78 |
| Stalls | 0 | 4.6 |
| Frames dropped by the glasses | 0.6 | 7.2 |

So the downlink is fine everywhere, and the 5G uplink is the bottleneck.

![Uplink, PAL3.0 vs 5G](../docs/images/uplink-5g.svg)
