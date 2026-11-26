#!/usr/bin/env python3
"""Summarizes field-trial CSVs from run_trials.py: one line per condition, with each KPI's
mean, median, standard deviation and 95th percentile over its runs.

  python3 Bonus-PartC/summarize.py                 # every condition under Bonus-PartC/raw
  python3 Bonus-PartC/summarize.py pal3 home       # only these
  python3 Bonus-PartC/summarize.py --radio 5G 5g   # only runs where the iPhone stayed on 5G
Writes Bonus-PartC/summary.csv as well.
"""
import csv
import glob
import json
import os
import statistics
import sys

ROOT = os.path.dirname(os.path.abspath(__file__))
SKIP_S = 10   # connecting and the first board fit are not steady streaming


def run_kpis(path):
    rows = list(csv.DictReader(open(path)))
    if not rows:
        return None
    t0 = int(rows[0]["unix_time_ms"])
    rows = [r for r in rows if int(r["unix_time_ms"]) - t0 >= SKIP_S * 1000] or rows
    num = lambda r, k: float(r.get(k) or 0)
    seen = [r for r in rows if r["tracking_state"] in ("TRACKING", "DETECTED")]
    last, first = rows[-1], rows[0]
    return {
        "fps": statistics.mean(num(r, "received_fps") for r in rows),
        "mbps": statistics.mean(num(r, "application_mbps") for r in rows),
        "jitter_ms": statistics.mean(num(r, "arrival_jitter_ms") for r in rows),
        "stalls": num(last, "stalls") - num(first, "stalls"),
        "stall_s": (num(last, "stall_duration_ms") - num(first, "stall_duration_ms")) / 1000,
        "decoder_drops": num(last, "decoder_drops") - num(first, "decoder_drops"),
        # Glasses sender drops, or replay_server_drops when stream_source is "replay".
        "source_drops": num(last, "sender_drops") - num(first, "sender_drops"),
        "cv_ms": statistics.mean(num(r, "cv_processing_ms") for r in rows),
        "board_found": len(seen) / len(rows),
        "grid_fit": sum(r.get("grid_fitted") == "true" for r in rows) / len(rows),
        "board_fill": statistics.mean(num(r, "board_fill") for r in seen) if seen else 0,
        "zoom": statistics.mean(num(r, "zoom") for r in rows),
    }


def describe(values):
    values = sorted(values)
    p95 = values[min(len(values) - 1, round(.95 * (len(values) - 1)))]
    sd = statistics.stdev(values) if len(values) > 1 else 0
    return statistics.mean(values), statistics.median(values), sd, p95


def main():
    args = sys.argv[1:]
    radio = None
    if args[:1] == ["--radio"]:
        radio, args = args[1], args[2:]
    names = args or sorted(d for d in os.listdir(os.path.join(ROOT, "raw")) if os.path.isdir(os.path.join(ROOT, "raw", d)))
    out = []
    for name in names:
        paths = sorted(glob.glob(os.path.join(ROOT, "raw", name, "run-*.csv")))
        meta = [json.load(open(p[:-4] + ".json")) if os.path.exists(p[:-4] + ".json") else {} for p in paths]
        if radio:   # keep only the runs labelled with this radio
            kept = [(p, m) for p, m in zip(paths, meta) if m.get("radio") == radio]
            paths, meta = [p for p, _ in kept], [m for _, m in kept]
        runs = [k for k in (run_kpis(p) for p in paths) if k]
        if not runs:
            continue
        radios = sorted({m.get("radio") for m in meta if m.get("radio")})
        minutes = sum(m.get("seconds", 0) for m in meta) / 60
        # Older CSVs have no stream_source column: those were live glasses.
        sources = sorted({r.get("stream_source") or "live-glasses"
                          for p in glob.glob(os.path.join(ROOT, "raw", name, "run-*.csv")) for r in csv.DictReader(open(p))}
                         - {"unknown"})
        print(f"\n{name}: {len(runs)} runs, {minutes:.0f} min, network {sorted({m.get('phone_ssid') for m in meta})}, source {sources}" + (f", radio {radios}" if radios else ""))
        print(f"  {'KPI':14s} {'mean':>8s} {'median':>8s} {'sd':>8s} {'p95':>8s}")
        for key in runs[0]:
            mean, median, sd, p95 = describe([r[key] for r in runs])
            print(f"  {key:14s} {mean:8.2f} {median:8.2f} {sd:8.2f} {p95:8.2f}")
            out.append({"condition": name, "kpi": key, "runs": len(runs), "mean": mean, "median": median,
                        "sd": sd, "p95": p95})
    if out:
        with open(os.path.join(ROOT, "summary.csv"), "w", newline="") as f:
            writer = csv.DictWriter(f, fieldnames=list(out[0]))
            writer.writeheader()
            writer.writerows(out)


if __name__ == "__main__":
    main()
