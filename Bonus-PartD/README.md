# Part D: H.265 for the 5G uplink

In Part C the 5G uplink was the clear problem: the glasses send about 8 Mbps and my tethering
carried a lot less. I first tried HTTP/3 between the VM and the phone, but it didn't help. So I
made the glasses send H.265 instead of H.264. The frames stay the same (every frame a key
frame), but they take about 60% of the bits. The phone reads the `X-Video-Codec` header and
picks the right decoder.

## Switch the codec

Glasses on USB. The setting stays until you change it back with `stream_codec avc`:

```bash
adb -s A06B4A94816B563 shell am start -S -n com.goeum.glass_sender/.MainActivity --es stream_codec hevc
```

## Uplink test on 5G

The phone sends a recorded H.264 clip and a recorded H.265 clip to the VM, one after the other,
60 s each, five times. Start the VM first (about $0.04 an hour):

```bash
az vm start -g bonusglass-vm -n bonusglass-replay
```

Join the phone to the iPhone's tethering and don't move during the test. After each run it asks
whether the iPhone showed 5G or LTE (`5g`, `lte` or `mixed`), so run it in your own terminal:

```bash
python3 Bonus-PartD/run_ab.py --pairs 5
python3 Bonus-PartC/summarize.py D-up-avc D-up-hevc
az vm deallocate -g bonusglass-vm -n bonusglass-replay
```

If it stops halfway after an H.264 run, `--start hevc` picks up from the H.265 run.

## Does the vision still work?

Fewer bits only help if the board and the holes are still found. I re-encoded recorded frames
at the same bitrate in both codecs and ran the recognition benchmark on them (emulator or phone):

```bash
python3 tools/benchmark/reencode.py x3pro-runner-05 hevc24 x265 2.4M 0.08M
python3 tools/benchmark/run.py --device emulator-5554 --turned x3pro-runner-05@hevc24
```

Use `x264` and a different name (e.g. `avc24`) for the H.264 side.

## Results

HTTP/3 first, VM to phone, 5 runs each protocol taking turns (Part C `tr-*` sets):

| | HTTP/1.1 (TCP) | HTTP/3 (QUIC) |
|---|---|---|
| 5G: fps | 17.6 | 15.4 |
| 5G: first packet | 193 ms | 568 ms |
| 5G: time stalled | 0.35 s | 0.45 s |
| PAL3.0 / home: first packet | 51 / 47 ms | 297 / 247 ms |

No gain anywhere, and slower to start, so I dropped it and changed the codec instead.

5G uplink A/B on 2026-11-30 (STEW 3rd-floor hallway, 1–2 bars, all runs on 5G; medians over the last
50 s of each run):

| | H.264 (8 Mbps clip) | H.265 (4.8 Mbps clip) |
|---|---|---|
| Frames arrived | 16.4 fps | 29.8 fps |
| Frames dropped by the sender, per run | 738 | 0 |
| RTT | 1749 ms | 157 ms |
| Seconds stalled | 6.7 | 1.7 |

The uplink topped out near 4.8 Mbps. H.264 overfills it; H.265 fits under it.

Vision on re-encoded frames (320 frames):

| Codec | Bitrate | Board found | Grid fitted |
|---|---|---|---|
| H.264 | 7.2 Mbps | 97.2% | 97.2% |
| H.265 | 4.9 Mbps | 98.1% | 97.8% |
| H.264 | 2.2 Mbps | 84.4% | 77.2% |
| H.265 | 2.8 Mbps | 96.2% | 95.6% |

![Vision by codec and bitrate](../docs/images/codec-vision.svg)
