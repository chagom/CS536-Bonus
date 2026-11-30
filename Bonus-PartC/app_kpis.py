"""AI-app KPIs (Part B user experience) from the app's session logs.

    python3 Bonus-PartC/app_kpis.py <session.jsonl> [more ...]
    python3 Bonus-PartC/app_kpis.py --metrics run-01.csv <session.jsonl>   # adds board tracking uptime

Session logs are written by the phone app to files/sessions/*.jsonl (one JSON event per line,
with elapsed_ms since the session started). Per session:
  completion_s      session start -> every connection DONE (blank if never)
  first_hint_s      a problem appears -> its first spoken hint (median over problems); the ladder
                    waits on purpose before level 1, so this includes that wait
  ai_response_ms    learner's question (utterance) -> the model's reply turn (median, p95)
  ai_failure_rate   model errors / model calls
  model_calls       model turns
  attempts, failed_attempts, max_level, disconnects
  tracking_uptime   with --metrics: share of dashboard rows where the board was tracked
"""
import csv
import json
import statistics
import sys


def pct(values, q):
    values = sorted(values)
    return values[min(len(values) - 1, int(q * len(values)))] if values else None


def session_kpis(path):
    events = [json.loads(line) for line in open(path, encoding="utf-8") if line.strip()]
    kpis = {
        "session": events[0].get("session_id") if events else path,
        "circuit": events[0].get("circuit") if events else None,
        "condition": events[0].get("condition") if events else None
    }
    completion = None
    first_hint = []
    open_problems = {}
    asks, replies = [], []
    calls = errors = attempts = failed = disconnects = 0
    max_level = 0

    for e in events:
        t, kind = e["elapsed_ms"], e["type"]

        if kind == "progress" and completion is None:
            states = list(e.get("states", {}).values())

            if states and all(str(s).startswith("DONE") for s in states):
                completion = t / 1000
        elif kind == "problem" and e.get("problem"):
            open_problems.setdefault(e["problem"], t)
        elif kind == "hint_line" and e.get("problem") in open_problems:
            first_hint.append((t - open_problems.pop(e["problem"])) / 1000)
        elif kind == "utterance":
            asks.append(t)
        elif kind == "model_turn":
            calls += 1

            if e.get("kind") == "user" and len(replies) < len(asks):
                replies.append(t - asks[len(replies)])
        elif kind == "model_error":
            errors += 1
        elif kind == "attempt":
            attempts += 1
            failed += e.get("result") == "failed"
        elif kind == "level":
            max_level = max(max_level, e.get("level", 0))
        elif kind == "disconnect":
            disconnects += 1

    kpis.update({
        "duration_s": events[-1]["elapsed_ms"] / 1000 if events else 0,
        "completion_s": completion,
        "first_hint_s": statistics.median(first_hint) if first_hint else None,
        "ai_response_ms": statistics.median(replies) if replies else None,
        "ai_response_p95_ms": pct(replies, .95),
        "ai_failure_rate": errors / (calls + errors) if calls + errors else None,
        "model_calls": calls,
        "attempts": attempts,
        "failed_attempts": failed,
        "max_level": max_level,
        "disconnects": disconnects,
    })
    return kpis


def tracking_uptime(metrics_csv):
    rows = list(csv.DictReader(open(metrics_csv)))
    return sum(r["tracking_state"] in ("TRACKING", "DETECTED")
               for r in rows) / len(rows) if rows else None


def main():
    args = sys.argv[1:]
    metrics = None

    if args[:1] == ["--metrics"]:
        metrics, args = args[1], args[2:]

    rows = [session_kpis(p) for p in args]

    if metrics:
        for r in rows:
            r["tracking_uptime"] = tracking_uptime(metrics)

    if not rows:
        sys.exit(__doc__)

    keys = list(rows[0])
    print("\t".join(keys))

    for r in rows:
        print("\t".join(
            "-" if r[k] is None else f"{r[k]:.2f}" if isinstance(r[k], float) else str(r[k])
            for k in keys))


if __name__ == "__main__":
    main()
