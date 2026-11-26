#!/usr/bin/env python3
"""Pulls the frames to score from each step of a recorded session.

    python3 tools/benchmark/make_frames.py                      # every recording in truth.py
    python3 tools/benchmark/make_frames.py x3pro-demo-stand-kit-04

The guide took a still at the end of each step's hold, and every still froze the stream for
about 2 s. Matching those freezes to the stills' file times puts the event log on the video
clock. Each step's window is the hold before its still (hands away, board still). Frames are
written as PNG to recordings/bench/<name>/ with a manifest.jsonl; every packet of these
recordings is a key frame, so one packet decodes on its own.
"""
import glob
import json
import os
import re
import struct
import subprocess
import sys
import tempfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from truth import RECORDINGS  # noqa: E402

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
REC = os.path.join(ROOT, "recordings")
STEP_S = .5           # frame spacing inside a window
FREEZE_S = .6         # a PTS gap this long is a still capture


def load(path):
    data = open(path, "rb").read()
    end = data.index(b"\r\n\r\n") + 4
    headers, body, packets, config, offset = data[:end], data[end:], [], None, 0
    while offset + 16 <= len(body):
        length, pts, flags = struct.unpack(">iqi", body[offset:offset + 16])
        if length <= 0 or offset + 16 + length > len(body):
            break
        payload = body[offset + 16:offset + 16 + length]
        if flags & 2:
            config = payload
        else:
            packets.append((pts / 1e6, payload))
        offset += 16 + length
    rotation = int(re.search(rb"X-Video-Rotation: (\d+)", headers)[1]) if b"X-Video-Rotation" in headers else 0
    return config, packets, rotation


def freezes(packets):
    """Video times where a still capture froze the stream (one per still)."""
    t0, events = packets[0][0], []
    for (a, _), (b, _) in zip(packets, packets[1:]):
        if b - a > FREEZE_S and (not events or a - t0 - events[-1] > 4):
            events.append(a - t0)
    return events


def stills(name):
    found = {}
    for path in glob.glob(os.path.join(REC, f"{name}_still*.jpg")):
        step = int(re.search(r"_still(\d+)", path)[1])
        found[step] = os.path.getmtime(path)
    return found


def align(freeze_times, still_times):
    """Offset (still clock − video time) that lines up the most stills with freezes."""
    best = (0, None)
    for f in freeze_times:
        for s in still_times.values():
            offset = s - f
            hits = sum(any(abs(t - offset - g) < 1.5 for g in freeze_times) for t in still_times.values())
            if hits > best[0]:
                best = (hits, offset)
    return best


def holds(name):
    out = {}
    for line in open(os.path.join(REC, f"{name}_events.txt"), encoding="utf-8"):
        parts = line.rstrip("\n").split("\t")
        if len(parts) >= 4 and parts[0].isdigit():
            out[int(parts[0])] = float(re.search(r"hold (\d+)", parts[3])[1])
    return out


def decode(config, payload, path):
    with tempfile.NamedTemporaryFile(suffix=".h264", delete=False) as f:
        f.write(config + payload)
    subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-i", f.name, "-frames:v", "1", path], check=True)
    os.unlink(f.name)


def main(names):
    for name in names:
        truth = RECORDINGS[name]
        config, packets, rotation = load(os.path.join(REC, f"{name}.h264stream"))
        freeze_times, still_times, hold = freezes(packets), stills(name), holds(name)
        hits, offset = align(freeze_times, still_times)
        print(f"{name}: {len(freeze_times)} freezes, {len(still_times)} stills, {hits} matched", flush=True)
        if hits < len(still_times) - 2:
            print("  too few matches, skipped")
            continue
        out = os.path.join(REC, "bench", name)
        os.makedirs(out, exist_ok=True)
        t0, rows = packets[0][0], []
        for step, still_time in sorted(still_times.items()):
            still_at = min(freeze_times, key=lambda g: abs(still_time - offset - g))
            start, end = still_at - hold.get(step, 2) + .3, still_at - .15
            t = start
            while t <= end:
                pts, payload = min(packets, key=lambda p: abs(p[0] - t0 - t))
                frame = f"step{step:02d}-{t:07.2f}.png"
                decode(config, payload, os.path.join(out, frame))
                rows.append({"recording": name, "step": step, "t": round(pts - t0, 3), "frame": frame,
                             "rotation": rotation, "circuit": truth["circuit"]})
                t += STEP_S
        with open(os.path.join(out, "manifest.jsonl"), "w") as f:
            for row in rows:
                f.write(json.dumps(row) + "\n")
        print(f"  {len(rows)} frames over {len(still_times)} steps -> {out}", flush=True)


if __name__ == "__main__":
    main(sys.argv[1:] or list(RECORDINGS))
