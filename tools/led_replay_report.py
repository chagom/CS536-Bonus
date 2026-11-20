import re, sys, collections
STEPS = [("empty", 22), ("resistor I10-G15", 65), ("LED A26/A27", 95), ("button E8,E10/F8,F10", 128),
         ("yellow C26-F15", 171), ("red lead RJ1:2", 256), ("black lead RJ2:2", 298),
         ("red jumper RJ1:5-J8", 441), ("black jumper RJ2:28-E27", 541), ("complete", 577),
         ("yellow out", 637), ("yellow wrong C26-F20", 705), ("yellow fixed", 758), ("end", 815)]
t0, rows = None, []
for line in open(sys.argv[1], errors="ignore"):
    m = re.match(r"\s*(\d+\.\d+)\s+\d+\s+\d+\s+\w\s+(\w+): (.*)", line)
    if not m: continue
    t = float(m[1])
    if t0 is None and m[2] == "BoardTracker": t0 = t
    if t0 is not None: rows.append((t - t0, m[2], m[3]))
def top(c, n=3): return ", ".join(f"{k} {100*v/max(1,sum(c.values())):.0f}%" for k, v in c.most_common(n))
for (name, lo), (_, hi) in zip(STEPS, STEPS[1:]):
    res, led, btn, pos, gnd, jum, prob, grid = (collections.Counter() for _ in range(8))
    for t, tag, msg in rows:
        if not lo <= t < hi: continue
        if tag == "ResistorDetector":
            m = re.match(r"([A-J]\d+-[A-J]\d+)", msg); res[m[1] if m else "-"] += 1
        elif tag == "PartDetector":
            m = re.match(r"LED (\S+), button (.*?) \|", msg)
            if m: led[m[1]] += 1; btn[m[2]] += 1
        elif tag == "PowerDetector" and msg.startswith("+5V"):
            m = re.match(r"\+5V (?:red wire into (\S+)|not seen), GND (?:black wire into (\S+)|not seen)", msg)
            if m: pos[m[1] or "-"] += 1; gnd[(m[2] or "-").rstrip("|").strip()] += 1
        elif tag == "JumperDetector":
            m = re.match(r"\d+ confirmed: (.*?)\|", msg); jum[m[1].strip(", ") or "-"] += 1
        elif tag == "Scaffolding" and msg.startswith("level"):
            prob[msg.split("|")[1].strip()[:70]] += 1
        elif tag == "BoardTracker" and "confidence" in msg:
            grid[msg.split()[0]] += 1
    print(f"== {name} ({lo}-{hi} s)  grid: {top(grid,2)}")
    print(f"   resistor: {top(res)}\n   LED: {top(led)}\n   button: {top(btn,2)}")
    print(f"   +5V: {top(pos)} | GND: {top(gnd)}\n   jumpers: {top(jum,3)}")
    if prob: print(f"   hint: {top(prob,2)}")
