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
SKIP_S = 10  # connecting and the first board fit are not steady streaming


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


def arrival_kpis(rows, prefix):
    """Throughput, fps, jitter and stalls from packet arrivals (arrival_ms, pts_us, bytes)."""
    rows = [r for r in rows if float(r["arrival_ms"]) >= SKIP_S * 1000]

    if len(rows) < 10:
        return None

    seconds = (float(rows[-1]["arrival_ms"]) - float(rows[0]["arrival_ms"])) / 1000
    jitter, stalls, stall_ms = 0.0, 0, 0.0

    for a, b in zip(rows, rows[1:]):
        arrival = float(b["arrival_ms"]) - float(a["arrival_ms"])
        expected = (int(b["pts_us"]) - int(a["pts_us"])) / 1000

        if expected <= 0:
            continue

        jitter += (abs(arrival - expected) - jitter) / 16  # RFC 3550, as on the phone

        if arrival > max(200, 3 * expected):
            stalls += 1
            stall_ms += arrival - expected

    return {
        prefix + "mbps": sum(int(r["bytes"]) for r in rows) * 8 / 1e6 / max(seconds, 1e-6),
        prefix + "fps": len(rows) / max(seconds, 1e-6), prefix + "jitter_ms": jitter,
        prefix + "stalls": stalls, prefix + "stall_s": stall_ms / 1000
    }


def transport_kpis(base):
    """One DownlinkTrial run (Part D): arrivals on the phone, plus time to the first packet."""

    try:
        rows = list(csv.DictReader(open(base + ".down-phone.csv")))
        info = dict(line.strip().split("=", 1) for line in open(base + ".down-phone.txt")
                    if "=" in line)
    except OSError:
        return None

    kpis = arrival_kpis(rows, "")

    if kpis:
        kpis["first_packet_ms"] = float(info.get("first_packet_ms", -1))

    return kpis


def uplink_kpis(base):
    """KPIs of one uplink run from run-NN.up-vm.csv (arrivals) and .up-phone.csv/.txt (sends)."""

    try:
        vm = list(csv.DictReader(open(base + ".up-vm.csv")))
        phone = list(csv.DictReader(open(base + ".up-phone.csv")))
        info = dict(line.strip().split("=", 1) for line in open(base + ".up-phone.txt")
                    if "=" in line)
    except OSError:
        return None

    # A frame flushed after the run ended (once 86 s late) is not part of it.
    try:
        end_ms = (json.load(open(base + ".json"))["seconds"] + 5) * 1000
    except (OSError, KeyError, ValueError):
        end_ms = float("inf")

    vm = [r for r in vm if SKIP_S * 1000 <= float(r["arrival_ms"]) <= end_ms]

    if len(vm) < 10:
        return None

    seconds = (float(vm[-1]["arrival_ms"]) - float(vm[0]["arrival_ms"])) / 1000
    jitter, stalls, stall_ms = 0.0, 0, 0.0

    for a, b in zip(vm, vm[1:]):
        arrival = float(b["arrival_ms"]) - float(a["arrival_ms"])
        expected = (int(b["pts_us"]) - int(a["pts_us"])) / 1000

        if expected <= 0:
            continue

        jitter += (abs(arrival - expected) - jitter) / 16  # RFC 3550, as on the phone

        if arrival > max(200, 3 * expected):
            stalls += 1
            stall_ms += arrival - expected

    rtts = sorted(
        int(r["ack_ms"]) - int(r["sent_ms"]) for r in phone
        if int(r["ack_ms"]) >= 0 and int(r["sent_ms"]) >= SKIP_S * 1000)
    pick = lambda q: rtts[min(len(rtts) - 1, int(q * len(rtts)))] if rtts else 0
    return {
        "up_mbps": sum(int(r["bytes"]) for r in vm) * 8 / 1e6 / max(seconds, 1e-6),
        "up_fps": len(vm) / max(seconds, 1e-6),
        "up_jitter_ms": jitter,
        "up_stalls": stalls,
        "up_stall_s": stall_ms / 1000,
        "up_sender_drops": float(info.get("sender_drops", 0)),
        "rtt_p50_ms": pick(.5),
        "rtt_p95_ms": pick(.95),
        "connect_ms": float(info.get("connect_ms", 0)),
        "lost_acks": sum(1 for r in phone if int(r["ack_ms"]) < 0),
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

    names = args or sorted(d for d in os.listdir(os.path.join(ROOT, "raw"))
                           if os.path.isdir(os.path.join(ROOT, "raw", d)))
    out = []

    for name in names:
        transport = sorted(glob.glob(os.path.join(ROOT, "raw", name, "run-*.down-phone.csv")))

        for protocol in ("h3", "h1") if transport else ():
            bases = [p[:-len(".down-phone.csv")] for p in transport]
            pairs = [(b, json.load(open(b + ".json"))) for b in bases
                     if os.path.exists(b + ".json")]
            pairs = [(b, m) for b, m in pairs
                     if m.get("protocol") == protocol and (not radio or m.get("radio") == radio)]
            runs = [k for k in (transport_kpis(b) for b, _ in pairs) if k]

            if not runs:
                continue

            print(
                f"\n{name} ({protocol}): {len(runs)} runs, network {sorted({m.get('phone_ssid') for _, m in pairs})}"
            )
            print(f"  {'KPI':14s} {'mean':>8s} {'median':>8s} {'sd':>8s} {'p95':>8s}")

            for key in runs[0]:
                mean, median, sd, p95 = describe([r[key] for r in runs])
                print(f"  {key:14s} {mean:8.2f} {median:8.2f} {sd:8.2f} {p95:8.2f}")
                out.append({
                    "condition": f"{name}-{protocol}", "kpi": key, "runs": len(runs), "mean": mean,
                    "median": median, "sd": sd, "p95": p95
                })

        if transport:
            continue

        uplink = sorted(glob.glob(os.path.join(ROOT, "raw", name, "run-*.up-vm.csv")))

        if uplink:
            bases = [p[:-len(".up-vm.csv")] for p in uplink]
            meta = [
                json.load(open(b + ".json")) if os.path.exists(b + ".json") else {} for b in bases
            ]

            if radio:
                kept = [(b, m) for b, m in zip(bases, meta) if m.get("radio") == radio]
                bases, meta = [b for b, _ in kept], [m for _, m in kept]

            runs = [k for k in (uplink_kpis(b) for b in bases) if k]

            if runs:
                print(
                    f"\n{name} (uplink): {len(runs)} runs, network {sorted({m.get('phone_ssid') for m in meta})}"
                )
                print(f"  {'KPI':14s} {'mean':>8s} {'median':>8s} {'sd':>8s} {'p95':>8s}")

                for key in runs[0]:
                    mean, median, sd, p95 = describe([r[key] for r in runs])
                    print(f"  {key:14s} {mean:8.2f} {median:8.2f} {sd:8.2f} {p95:8.2f}")
                    out.append({
                        "condition": name, "kpi": key, "runs": len(runs), "mean": mean,
                        "median": median, "sd": sd, "p95": p95
                    })

            continue

        paths = sorted(glob.glob(os.path.join(ROOT, "raw", name, "run-*.csv")))
        meta = [
            json.load(open(p[:-4] + ".json")) if os.path.exists(p[:-4] + ".json") else {}
            for p in paths
        ]

        if radio:  # keep only the runs labelled with this radio
            kept = [(p, m) for p, m in zip(paths, meta) if m.get("radio") == radio]
            paths, meta = [p for p, _ in kept], [m for _, m in kept]

        runs = [k for k in (run_kpis(p) for p in paths) if k]

        if not runs:
            continue

        radios = sorted({m.get("radio") for m in meta if m.get("radio")})
        minutes = sum(m.get("seconds", 0) for m in meta) / 60
        # Older CSVs have no stream_source column: those were live glasses.
        sources = sorted({
            r.get("stream_source") or "live-glasses"
            for p in glob.glob(os.path.join(ROOT, "raw", name, "run-*.csv"))
            for r in csv.DictReader(open(p))
        } - {"unknown"})
        print(
            f"\n{name}: {len(runs)} runs, {minutes:.0f} min, network {sorted({m.get('phone_ssid') for m in meta})}, source {sources}"
            + (f", radio {radios}" if radios else ""))
        print(f"  {'KPI':14s} {'mean':>8s} {'median':>8s} {'sd':>8s} {'p95':>8s}")

        for key in runs[0]:
            mean, median, sd, p95 = describe([r[key] for r in runs])
            print(f"  {key:14s} {mean:8.2f} {median:8.2f} {sd:8.2f} {p95:8.2f}")
            out.append({
                "condition": name, "kpi": key, "runs": len(runs), "mean": mean, "median": median,
                "sd": sd, "p95": p95
            })

    if out:
        with open(os.path.join(ROOT, "summary.csv"), "w", newline="") as f:
            writer = csv.DictWriter(f, fieldnames=list(out[0]))
            writer.writeheader()
            writer.writerows(out)


if __name__ == "__main__":
    main()
