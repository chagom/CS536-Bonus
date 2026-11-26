#!/usr/bin/env python3
"""Scores benchmark results against tools/benchmark/truth.py.

    python3 tools/benchmark/score.py                 # every recording with results
    python3 tools/benchmark/score.py --turned        # results-turned.jsonl (Labels B)
    python3 tools/benchmark/score.py -v x3pro-demo-stand-kit-04   # per-step detail

Per frame: board found, grid fitted, and each part that should be on the board at that step,
read as exact (same holes) or near (each end within one hole of the truth). Wires are matched
by color; an end off the board is not checked, and "RA1:?" accepts any column of that rail. "extra" counts detected wires that match no
wire on the board. Percentages are over frames where the part should be present.
"""
import json
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from truth import RECORDINGS, state_at  # noqa: E402

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
ROWS = "ABCDEFGHIJ"


def place(hole):
    """("row", index, column) for "I10", ("rail RJ1", 0, 5) for "RJ1:5"."""
    m = re.fullmatch(r"(R[AJ]\d):(\d+)", hole or "")
    if m:
        return m[1], 0, int(m[2])
    m = re.fullmatch(r"([A-J])(\d+)", hole or "")
    return ("row", ROWS.index(m[1]), int(m[2])) if m else None


def same(t, s):
    """Truth hole t matches seen hole s; "RA1:?" accepts any column of that rail."""
    if t.endswith(":?"):
        return bool(s) and s.split(":")[0] == t[:-2]
    return t == s


def near(a, b, slack=1):
    if a.endswith(":?"):
        return same(a, b)
    pa, pb = place(a), place(b)
    if not pa or not pb or pa[0] != pb[0]:
        return False
    return abs(pa[1] - pb[1]) <= slack and abs(pa[2] - pb[2]) <= slack


def pair_match(truth, seen, slack=1):
    """'exact', 'near' or None for two-ended parts, either order; "OFF" ends are not checked."""
    if not seen:
        return None
    for a, b in ((seen[0], seen[1]), (seen[1], seen[0])):
        ends = [(t, s) for t, s in zip(truth, (a, b)) if t != "OFF"]
        if all(same(t, s) for t, s in ends):
            return "exact"
        if all(near(t, s, slack) for t, s in ends):
            return "near"
    return None


def score_frame(state, row):
    marks = {}
    if "resistor" in state:
        marks["resistor"] = pair_match(state["resistor"], row.get("resistor"))
    if "led" in state:
        marks["led"] = pair_match(state["led"], row.get("led"))
    for i, button in enumerate(state.get("buttons", [])):
        best = None
        for side_a, side_b in row.get("buttons", []):
            seen = set(side_a) | set(side_b)
            if seen == set(button):
                best = "exact"
            elif best is None and all(any(near(t, s) for s in seen) for t in button):
                best = "near"
        marks[f"button{i + 1}"] = best
    for lead, key in (("red_lead", "redLead"), ("black_lead", "blackLead")):
        if lead in state:
            seen = row.get(key)
            marks[lead] = "exact" if seen == state[lead] else "near" if near(state[lead], seen, 2) else None
    wires = [(k.split("+")[1], v) for k, v in state.items() if k.startswith("wire+")]
    used = set()
    for name, ends in wires:
        color = re.sub(r"\d+$", "", name)
        best, which = None, None
        for i, (c, a, b) in enumerate(row.get("wires", [])):
            if c != color or i in used:
                continue
            m = pair_match(ends, (a, b))
            if m == "exact" or (m and best is None):
                best, which = m, i
        if which is not None:
            used.add(which)
        marks[f"wire {name}"] = best
    extra = len(row.get("wires", [])) - len(used)
    return marks, extra


def main():
    args = sys.argv[1:]
    turned = "--turned" in args
    verbose = "-v" in args
    names = [a for a in args if not a.startswith("-")] or list(RECORDINGS)
    suffix = "-turned" if turned else ""
    for name in names:
        path = os.path.join(ROOT, "recordings", "bench", name, f"results{suffix}.jsonl")
        if not os.path.exists(path):
            continue
        rows = [json.loads(line) for line in open(path)]
        truth = RECORDINGS[name.split("@")[0]]
        totals, per_step = {}, {}
        board = grid = extra = 0
        for row in rows:
            state = state_at(truth, row["step"])
            board += row["state"] in ("TRACKING", "DETECTED")
            grid += bool(row.get("grid"))
            marks, more = score_frame(state, row)
            extra += more
            for part, mark in marks.items():
                t = totals.setdefault(part, [0, 0, 0])
                t[0] += 1
                t[1] += mark == "exact"
                t[2] += mark in ("exact", "near")
                per_step.setdefault(row["step"], {}).setdefault(part, []).append(mark or "-")
        n = len(rows)
        ms = sorted(r["ms"] for r in rows)[n // 2]
        print(f"\n{name}{suffix}: {n} frames | board {board / n:.0%} | grid {grid / n:.0%} | "
              f"extra wires {extra / n:.1f}/frame | median {ms} ms/frame")
        print(f"  {'part':16s} {'frames':>6s} {'exact':>6s} {'near':>6s}")
        for part, (count, exact, close) in totals.items():
            print(f"  {part:16s} {count:6d} {exact / count:6.0%} {close / count:6.0%}")
        if verbose:
            for step in sorted(per_step):
                print(f"  step {step:2d}: " + "; ".join(f"{p} {''.join(m[0] for m in marks)}"
                                                    for p, marks in per_step[step].items()))
            if truth.get("unsure"):
                print("  unsure truth:", truth["unsure"])


if __name__ == "__main__":
    main()
