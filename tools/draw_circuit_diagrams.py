"""Draws breadboard wiring diagrams for the phone app from the recorded ground truth.

Writes SVG files; render to PNG with Chrome (see main).
"""
import os
import subprocess
import sys

P = 22                      # hole pitch
X0, Y0 = 70, 150            # column 1, top rail (Y0 is set per diagram)
COLS = 30
ROWS = "ABCDEFGHIJ"
COLOR = {"red": "#dc2626", "black": "#111827", "yellow": "#eab308", "blue": "#2563eb",
         "white": "#f8fafc", "green": "#16a34a"}


def col_x(c):
    return X0 + (c - 1) * P


def row_y(r):
    i = ROWS.index(r)
    return Y0 + 2 * P + 14 + i * P + (16 if i >= 5 else 0)


def rails():
    return {"RA2": Y0, "RA1": Y0 + P, "RJ1": row_y("J") + P + 14, "RJ2": row_y("J") + 2 * P + 14}


def bottom():
    return rails()["RJ2"] + 22


def hole(name):
    """'A14' or 'RA1:17' -> (x, y)."""
    if ":" in name:
        rail, c = name.split(":")
        return col_x(int(c)), rails()[rail]
    return col_x(int(name[1:])), row_y(name[0])


class Svg:
    def __init__(self, w, h):
        self.w, self.h, self.parts = w, h, []

    def add(self, s):
        self.parts.append(s)

    def text(self, x, y, s, size=13, weight=400, anchor="middle", fill="#111827"):
        self.add(f'<text x="{x}" y="{y}" font-size="{size}" font-weight="{weight}" '
                 f'text-anchor="{anchor}" fill="{fill}">{s}</text>')

    def wire(self, pts, color):
        d = "M" + " L".join(f"{x},{y}" for x, y in pts)
        outline = "#94a3b8" if color == "white" else "#00000022"
        self.add(f'<path d="{d}" fill="none" stroke="{outline}" stroke-width="8" '
                 f'stroke-linecap="round" stroke-linejoin="round"/>')
        self.add(f'<path d="{d}" fill="none" stroke="{COLOR[color]}" stroke-width="5" '
                 f'stroke-linecap="round" stroke-linejoin="round"/>')
        for x, y in (pts[0], pts[-1]):
            self.add(f'<circle cx="{x}" cy="{y}" r="4.5" fill="{COLOR[color]}" stroke="#334155" stroke-width="1"/>')

    def done(self):
        return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {self.w} {self.h}" '
                f'width="{self.w}" height="{self.h}" font-family="Helvetica, Arial, sans-serif">'
                f'<rect width="{self.w}" height="{self.h}" fill="#ffffff"/>' + "".join(self.parts) + "</svg>")


def breadboard(s, plus_rails, minus_rails):
    left, right = col_x(1) - 26, col_x(COLS) + 26
    RAIL = rails()
    s.add(f'<rect x="{left}" y="{Y0 - 22}" width="{right - left}" height="{RAIL["RJ2"] - Y0 + 44}" '
          f'rx="10" fill="#f5f5f4" stroke="#d6d3d1" stroke-width="2"/>')
    s.add(f'<rect x="{left + 8}" y="{row_y("E") + 12}" width="{right - left - 16}" height="12" '
          f'rx="3" fill="#e7e5e4"/>')
    for rail, y in RAIL.items():
        sign = "+" if rail in plus_rails else "−"
        color = "#dc2626" if rail in plus_rails else "#2563eb"
        s.add(f'<line x1="{left + 18}" y1="{y + (-9 if rail in ("RA2", "RJ1") else 9)}" '
              f'x2="{right - 18}" y2="{y + (-9 if rail in ("RA2", "RJ1") else 9)}" stroke="{color}" stroke-width="1.5"/>')
        s.text(left + 9, y + 4, sign, 14, 700, fill=color)
        for c in range(1, COLS + 1):
            s.add(f'<rect x="{col_x(c) - 3}" y="{y - 3}" width="6" height="6" rx="1" fill="#57534e"/>')
    for r in ROWS:
        s.text(left + 10, row_y(r) + 4, r, 10, fill="#78716c")
        for c in range(1, COLS + 1):
            s.add(f'<rect x="{col_x(c) - 3}" y="{row_y(r) - 3}" width="6" height="6" rx="1" fill="#57534e"/>')
    for c in (1, 5, 10, 15, 20, 25, 30):
        s.text(col_x(c), row_y("A") - 9, str(c), 9, fill="#78716c")
        s.text(col_x(c), row_y("J") + 17, str(c), 9, fill="#78716c")


def button(s, cols, rows, color, label):
    (c1, c2), (r1, r2) = cols, rows
    x1, x2 = col_x(c1) - 9, col_x(c2) + 9
    y1, y2 = row_y(r1) - 9, row_y(r2) + 9
    s.add(f'<rect x="{x1}" y="{y1}" width="{x2 - x1}" height="{y2 - y1}" rx="4" fill="#1f2937" opacity=".85"/>')
    cx, cy = (x1 + x2) / 2, (y1 + y2) / 2
    s.add(f'<rect x="{cx - 17}" y="{cy - 17}" width="34" height="34" rx="6" fill="{color}"/>')
    for c in (c1, c2):
        for r in (r1, r2):
            x, y = hole(f"{r}{c}")
            s.add(f'<circle cx="{x}" cy="{y}" r="3.5" fill="#d1d5db"/>')
    s.text(cx, y2 + 15, label, 11, 700)


def runner():
    global Y0
    Y0 = 186
    s = Svg(780, bottom() + 52)
    s.text(390, 28, "Arduino Runner Game", 20, 700)
    ax, ay, aw = 150, 42, 480
    s.add(f'<rect x="{ax}" y="{ay}" width="{aw}" height="44" rx="8" fill="#0e7490"/>')
    s.text(ax + 12, ay + 28, "Arduino UNO R4", 13, 700, "start", "#ecfeff")
    pins = {"D2": 330, "D12": 380, "SDA": 440, "SCL": 480, "5V": 540, "GND": 590}
    for name, x in pins.items():
        s.add(f'<rect x="{x - 8}" y="{ay + 30}" width="16" height="10" rx="2" fill="#164e63"/>')
        s.text(x, ay + 22, name, 11, 700, fill="#ecfeff")
    breadboard(s, ("RA2", "RJ1"), ("RA1", "RJ2"))

    # OLED on E14-E17, body over F-J
    ox1, ox2 = col_x(12) - 10, col_x(19) + 10
    s.add(f'<rect x="{ox1}" y="{row_y("E") - 12}" width="{ox2 - ox1}" height="{row_y("J") - row_y("E") + 26}" '
          f'rx="6" fill="#1e3a8a"/>')
    s.add(f'<rect x="{ox1 + 14}" y="{row_y("F") - 4}" width="{ox2 - ox1 - 28}" height="{row_y("J") - row_y("F") + 6}" '
          f'rx="3" fill="#0b1020"/>')
    s.text((ox1 + ox2) / 2, row_y("H") + 4, "OLED", 13, 700, fill="#93c5fd")
    for c, name in zip((14, 15, 16, 17), ("SDA", "SCK", "VDD", "GND")):
        x, y = hole(f"E{c}")
        s.add(f'<circle cx="{x}" cy="{y}" r="4" fill="#fbbf24"/>')
        s.text(x, y + 16, name, 8, 700, fill="#e0e7ff")
    button(s, (4, 6), ("D", "G"), "#ef4444", "Jump")
    button(s, (24, 26), ("D", "G"), "#3b82f6", "Duck")
    # jumpers on the board
    s.wire([hole("A17"), hole("RA1:17")], "black")
    s.wire([hole("A16"), hole("RA2:16")], "red")
    s.wire([hole("A4"), hole("RA1:4")], "black")
    s.wire([hole("A24"), hole("RA1:24")], "black")
    # leads and signal wires to the Arduino, one lane each between the Arduino and the board
    for h, n, color, lane in (("RA2:2", "5V", "red", 98), ("RA1:2", "GND", "black", 107),
                              ("A6", "D2", "white", 116), ("A14", "SDA", "yellow", 125),
                              ("A15", "SCL", "blue", 134), ("A26", "D12", "green", 143)):
        x, y = hole(h)
        px = pins[n]
        s.wire([(x, y), (x, lane), (px, lane), (px, ay + 40)], color)
    legend(s, bottom() + 30, [("red", "5V"), ("black", "GND"), ("yellow", "SDA → A14"),
                              ("blue", "SCL → A15"), ("white", "pin 2 → A6"), ("green", "pin 12 → A26")])
    return s.done()


def led_button():
    global Y0
    Y0 = 100
    s = Svg(780, bottom() + 52)
    s.text(390, 28, "LED with Push Button", 20, 700)
    s.text(390, 52, "Holes A–E in one column are connected; so are F–J.", 12, 400, fill="#57534e")
    breadboard(s, ("RJ1", "RA2"), ("RJ2", "RA1"))
    button(s, (8, 10), ("E", "F"), "#e5e7eb", "Button")
    # resistor I10-G15
    (x1, y1), (x2, y2) = hole("I10"), hole("G15")
    s.add(f'<line x1="{x1}" y1="{y1}" x2="{x2}" y2="{y2}" stroke="#9ca3af" stroke-width="2.5"/>')
    mx, my = (x1 + x2) / 2, (y1 + y2) / 2
    s.add(f'<rect x="{mx - 18}" y="{my - 7}" width="36" height="14" rx="7" fill="#60a5fa" '
          f'transform="rotate(-22 {mx} {my})"/>')
    s.text(mx, my + 24, "Resistor", 11, 700)
    for q in ((x1, y1), (x2, y2)):
        s.add(f'<circle cx="{q[0]}" cy="{q[1]}" r="3.5" fill="#9ca3af"/>')
    # LED: long leg A21, short leg A22, dome above row A
    (ax_, ay_), (kx, _) = hole("A21"), hole("A22")
    cx = (ax_ + kx) / 2
    s.add(f'<line x1="{ax_}" y1="{ay_}" x2="{cx - 4}" y2="{ay_ - 14}" stroke="#9ca3af" stroke-width="2"/>')
    s.add(f'<line x1="{kx}" y1="{ay_}" x2="{cx + 4}" y2="{ay_ - 14}" stroke="#9ca3af" stroke-width="2"/>')
    s.add(f'<circle cx="{cx}" cy="{ay_ - 20}" r="9" fill="#ef4444" stroke="#991b1b" stroke-width="1"/>')
    s.text(cx + 34, ay_ - 16, "LED", 11, 700)
    s.text(ax_ - 9, ay_ - 8, "+", 11, 700, fill="#dc2626")
    # wires
    s.wire([hole("B21"), (col_x(21), row_y("E") + 18), (col_x(15), row_y("E") + 18), hole("F15")], "yellow")
    s.wire([hole("RJ1:5"), hole("J8")], "red")
    s.wire([hole("E22"), (col_x(22), row_y("E") + 18), (col_x(28) + 11, row_y("E") + 18),
            (col_x(28) + 11, rails()["RJ2"]), hole("RJ2:28")], "black")
    # supply leads from outside
    rx, ry = hole("RJ1:2")
    bx, by = hole("RJ2:2")
    s.wire([(rx, ry), (rx - 40, ry)], "red")
    s.wire([(bx, by), (bx - 40, by)], "black")
    s.text(rx - 48, ry + 4, "+5 V", 11, 700, "end", "#dc2626")
    s.text(bx - 48, by + 4, "GND", 11, 700, "end")
    legend(s, bottom() + 30, [("red", "+5 V"), ("black", "GND"), ("yellow", "LED + to resistor")])
    return s.done()


def legend(s, y, items):
    x = 40
    for color, label in items:
        s.add(f'<line x1="{x}" y1="{y}" x2="{x + 22}" y2="{y}" stroke="{COLOR[color]}" stroke-width="5" '
              f'stroke-linecap="round"/>')
        if color == "white":
            s.add(f'<line x1="{x}" y1="{y}" x2="{x + 22}" y2="{y}" stroke="#94a3b8" stroke-width="7" '
                  f'stroke-linecap="round" opacity=".35"/>')
        s.text(x + 28, y + 4, label, 12, 400, "start")
        x += 34 + 7 * len(label) + 18


# --- Schematics ---------------------------------------------------------------

def line(s, pts, color="#111827", w=2.5):
    d = "M" + " L".join(f"{x},{y}" for x, y in pts)
    if color == COLOR["white"]:
        s.add(f'<path d="{d}" fill="none" stroke="#94a3b8" stroke-width="{w + 2}" stroke-linejoin="round"/>')
    s.add(f'<path d="{d}" fill="none" stroke="{color}" stroke-width="{w}" stroke-linejoin="round" stroke-linecap="round"/>')


def dot(s, x, y, color="#111827"):
    s.add(f'<circle cx="{x}" cy="{y}" r="4" fill="{color}"/>')


DONE, TODO, NOW = "#111827", "#cbd5e1", "#f59e0b"


def ground(s, x, y, color=DONE):
    s.add(f'<path d="M{x},{y} V{y + 10} M{x - 12},{y + 10} H{x + 12} M{x - 8},{y + 15} H{x + 8} '
          f'M{x - 4},{y + 20} H{x + 4}" stroke="{color}" stroke-width="2.5" fill="none"/>')


def width(color):
    return 5 if color == NOW else 2.5


def resistor_v(s, x, y1, y2, label, color=DONE):
    n, w = 6, 9
    step = (y2 - y1 - 20) / n
    pts = [(x, y1), (x, y1 + 10)]
    for i in range(n):
        pts.append((x + (w if i % 2 == 0 else -w), y1 + 10 + step * (i + .5)))
    pts += [(x, y2 - 10), (x, y2)]
    line(s, pts, color, width(color))
    s.text(x + 22, (y1 + y2) / 2 + 4, label, 13, 700, "start")


def led_v(s, x, y1, y2, label, color=DONE):
    m = (y1 + y2) / 2
    line(s, [(x, y1), (x, m - 12)], color, width(color))
    line(s, [(x, m + 12), (x, y2)], color, width(color))
    s.add(f'<path d="M{x - 13},{m - 12} H{x + 13} L{x},{m + 10} Z" fill="#fecaca" stroke="{color}" '
          f'stroke-width="{width(color)}"/>')
    line(s, [(x - 13, m + 12), (x + 13, m + 12)], color, width(color))
    for dy in (-6, 4):
        s.add(f'<path d="M{x + 16},{m + dy} l12,-8 m-5,0 h5 v5" stroke="#dc2626" stroke-width="2" fill="none"/>')
    s.text(x + 40, m + 4, label, 13, 700, "start")
    s.text(x - 18, m - 14, "+", 13, 700, "end", "#dc2626")


def button_h(s, m, y, label, color=DONE):
    """A push button centered at m; its two leads end at m - 18 and m + 18."""
    for x in (m - 18, m + 18):
        dot(s, x, y, color)
    line(s, [(m - 22, y - 12), (m + 22, y - 12)], color, width(color))
    line(s, [(m, y - 12), (m, y - 24)], color, width(color))
    line(s, [(m - 8, y - 24), (m + 8, y - 24)], color, width(color))
    s.text(m, y + 22, label, 13, 700)


def block(s, x, y, w, h, title, pins, side, fill, outline=DONE):
    s.add(f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="8" fill="{fill}" stroke="{outline}" '
          f'stroke-width="{6 if outline == NOW else 2}"/>')
    s.text(x + w / 2, y + 24, title, 14, 700, fill="#ffffff")
    for name, py in pins:
        px = x + w if side == "right" else x
        s.add(f'<rect x="{px - 5}" y="{py - 5}" width="10" height="10" fill="#111827"/>')
        s.text(px - 10 if side == "right" else px + 10, py + 4, name, 12, 700,
               "end" if side == "right" else "start", "#ffffff")


def state(order, now):
    """Color of each connection: done before `now`, highlighted at `now`, faint after."""
    if now is None:
        return lambda k: DONE
    i = order.index(now)
    return lambda k: DONE if order.index(k) < i else NOW if k == now else TODO


LED_ORDER = ["parts", "power", "button_res", "res_led", "led_gnd", "test"]
RUNNER_ORDER = ["parts", "5v", "gnd", "sda", "scl", "d2", "jump_gnd", "d12", "duck_gnd", "test"]


def led_button_schematic(now=None):
    c = state(LED_ORDER, now)
    parts = NOW if now == "parts" else DONE
    s = Svg(560, 400)
    s.text(280, 30, "LED with Push Button", 20, 700)
    x0, y0, xr, m = 90, 110, 380, 200
    s.text(x0 - 8, y0 + 5, "+5 V", 14, 700, "end", "#dc2626")
    dot(s, x0, y0, "#dc2626")
    line(s, [(x0, y0), (m - 18, y0)], c("power"), width(c("power")))
    button_h(s, m, y0, "Button", parts)
    line(s, [(m + 18, y0), (xr, y0), (xr, 140)], c("button_res"), width(c("button_res")))
    resistor_v(s, xr, 140, 220, "Resistor", parts)
    line(s, [(xr, 220), (xr, 240)], c("res_led"), width(c("res_led")))
    led_v(s, xr, 240, 320, "LED (long leg +)", parts)
    line(s, [(xr, 320), (xr, 340)], c("led_gnd"), width(c("led_gnd")))
    ground(s, xr, 340, c("led_gnd"))
    s.text(xr - 20, 362, "GND", 14, 700, "end")
    return s.done()


def runner_schematic(now=None):
    c = state(RUNNER_ORDER, now)
    parts = NOW if now == "parts" else DONE
    s = Svg(700, 470)
    s.text(350, 30, "Arduino Runner Game", 20, 700)
    ys = {"5V": 110, "GND": 150, "SDA": 190, "SCL": 230, "D2": 300, "D12": 380}
    block(s, 50, 70, 150, 350, "Arduino UNO R4", [(k, v) for k, v in ys.items()], "right", "#0e7490")
    oled = {"VDD": 110, "GND": 150, "SDA": 190, "SCK": 230}
    block(s, 480, 70, 150, 190, "OLED (I2C)", [(k, v) for k, v in oled.items()], "left", "#1e3a8a", parts)
    for a, b, k in (("5V", "VDD", "5v"), ("GND", "GND", "gnd"), ("SDA", "SDA", "sda"), ("SCL", "SCK", "scl")):
        line(s, [(205, ys[a]), (475, oled[b])], c(k), width(c(k)))
    s.text(340, ys["SCL"] - 8, "the OLED labels SCL as SCK", 11, 400, fill="#57534e")
    for pin, label, sig, gnd in (("D2", "Jump", "d2", "jump_gnd"), ("D12", "Duck", "d12", "duck_gnd")):
        y = ys[pin]
        line(s, [(205, y), (342, y)], c(sig), width(c(sig)))
        button_h(s, 360, y, f"{label} button", parts)
        line(s, [(378, y), (520, y), (520, y + 12)], c(gnd), width(c(gnd)))
        ground(s, 520, y + 12, c(gnd))
        s.text(560, y + 30, "GND", 12, 700, "start")
    return s.done()


# --- Step-by-step guide images: the schematic with one connection highlighted ---

def all_guides():
    return ([(f"guide_runner_{i + 1:02d}", runner_schematic(k)) for i, k in enumerate(RUNNER_ORDER)]
            + [(f"guide_led_{i + 1:02d}", led_button_schematic(k)) for i, k in enumerate(LED_ORDER)])


def main(out, scale="2"):
    os.makedirs(out, exist_ok=True)
    chrome = "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"
    for name, svg in [("circuit_runner", runner_schematic()), ("circuit_led_button", led_button_schematic()),
                      ("board_runner", runner()), ("board_led_button", led_button())] + all_guides():
        path = os.path.join(out, name + ".svg")
        with open(path, "w", encoding="utf-8") as f:
            f.write(svg)
        w, h = svg.split('width="')[1].split('"')[0], svg.split('height="')[1].split('"')[0]
        html = os.path.join(out, name + ".html")
        with open(html, "w", encoding="utf-8") as f:
            f.write(f'<html><body style="margin:0">{svg}</body></html>')
        if os.path.exists(chrome):
            subprocess.run([chrome, "--headless", "--disable-gpu", "--hide-scrollbars",
                            f"--force-device-scale-factor={scale}", f"--window-size={w},{h}",
                            f"--screenshot={os.path.join(out, name + '.png')}", "file://" + os.path.abspath(html)],
                           stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            os.remove(html)


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "screenshots/diagrams", sys.argv[2] if len(sys.argv) > 2 else "2")
