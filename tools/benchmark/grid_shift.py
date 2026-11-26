#!/usr/bin/env python3
"""Per frame, how far the whole grid sat from the truth (columns, rows), read from the resistor,
buttons and wires that are within one hole; and what the lattice fit decided in that frame.

    python3 tools/benchmark/grid_shift.py x3pro-controlled-01 [--turned]
"""
import collections
import json
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from score import ROOT, place  # noqa: E402
from truth import RECORDINGS, state_at  # noqa: E402


def offsets(truth_holes, seen_holes):
    """Offsets (dcol, drow) that map every truth hole onto a seen hole, trying both orders."""
    found = []
    for order in (seen_holes, list(reversed(seen_holes))):
        d = set()
        for t, s in zip(truth_holes, order):
            pt, ps = place(t), place(s)
            if t == "OFF" or not pt or not ps or pt[0] != ps[0]:
                continue
            d.add((ps[2] - pt[2], ps[1] - pt[1] if pt[0] == "row" else 0))
        if len(d) == 1:
            found.append(d.pop())
    return found


def main():
    args = sys.argv[1:]
    name = [a for a in args if not a.startswith("-")][0]
    suffix = "-turned" if "--turned" in args else ""
    rows = [json.loads(l) for l in open(os.path.join(ROOT, "recordings", "bench", name, f"results{suffix}.jsonl"))]
    truth = RECORDINGS[name]
    table = collections.Counter()
    for row in rows:
        if not row.get("grid"):
            continue
        state = state_at(truth, row["step"])
        votes = collections.Counter()
        if "resistor" in state and row.get("resistor"):
            votes.update(offsets(state["resistor"], row["resistor"]))
        for key, ends in state.items():
            if key.startswith("wire+"):
                color = key.split("+")[1].rstrip("0123456789")
                for c, a, b in row.get("wires", []):
                    if c == color:
                        votes.update(o for o in offsets(ends, [a, b]) if max(map(abs, o)) <= 1)
        shift = votes.most_common(1)[0][0] if votes else None
        fit = row.get("fit", "")
        key = " ".join(fit.split()[0:4]) + " | " + " ".join(fit.split()[6:8])
        table[(shift, fit.split()[3] if fit else "?", fit.split()[7] if fit else "?")] += 1
    print("shift (dcol, drow) | extra | sure -> frames")
    for (shift, extra, sure), n in sorted(table.items(), key=lambda kv: -kv[1])[:20]:
        print(f"  {str(shift):10s} extra {extra:>2s} sure {sure:5s}  {n}")


if __name__ == "__main__":
    main()
