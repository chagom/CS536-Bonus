"""Shows what BoardActivityMeter sees: rectified board, 40x25 blur, and the change between two samples.

Board corners are picked by hand from the frames (bottom-left, top-left, top-right, bottom-right,
so the long side runs along the width as in the app).
"""
import subprocess, sys
from pathlib import Path
import numpy as np
from PIL import Image, ImageDraw, ImageFilter, ImageOps

VIDEO = "recordings/x3pro-controlled-01.mp4"
OUT = Path("screenshots/hand-activity-2026-11-20")
PAIRS = {
    "quiet": [(720.00, [(435, 725), (435, 295), (735, 275), (750, 735)]),
              (720.25, [(435, 725), (435, 295), (735, 275), (750, 735)])],
    "hand": [(629.25, [(160, 810), (145, 385), (420, 355), (430, 800)]),
             (629.50, [(205, 875), (185, 450), (460, 420), (470, 870)])],
}
W, H, CW, CH, ZOOM = 160, 100, 40, 25, 8


def frame(t):
    png = subprocess.run(["ffmpeg", "-v", "error", "-ss", str(t), "-i", VIDEO, "-frames:v", "1",
                          "-f", "image2pipe", "-vcodec", "png", "-"], capture_output=True, check=True).stdout
    from io import BytesIO
    return Image.open(BytesIO(png)).convert("RGB")


def rectify(img, corners):
    dst = [(0, 0), (W - 1, 0), (W - 1, H - 1), (0, H - 1)]
    a, b = [], []
    for (x, y), (u, v) in zip(corners, dst):   # maps output (u,v) to input (x,y)
        a += [[u, v, 1, 0, 0, 0, -x * u, -x * v], [0, 0, 0, u, v, 1, -y * u, -y * v]]
        b += [x, y]
    coeffs = np.linalg.solve(np.array(a, float), np.array(b, float))
    return img.transform((W, H), Image.PERSPECTIVE, coeffs, Image.BILINEAR)


def coarse(rect):
    gray = ImageOps.grayscale(rect).filter(ImageFilter.GaussianBlur(3))
    return np.asarray(gray.resize((CW, CH), Image.BOX), float)


def big(arr):
    return Image.fromarray(np.clip(arr, 0, 255).astype(np.uint8)).resize((CW * ZOOM, CH * ZOOM), Image.NEAREST)


def heat(diff):
    d = np.clip(diff * 6, 0, 255).astype(np.uint8)   # x6 so small changes are visible
    rgb = np.stack([d, (d * .35).astype(np.uint8), np.zeros_like(d)], -1)
    return Image.fromarray(rgb).resize((CW * ZOOM, CH * ZOOM), Image.NEAREST)


def panel(name):
    (t0, c0), (t1, c1) = PAIRS[name]
    f0, f1 = frame(t0), frame(t1)
    g0, g1 = coarse(rectify(f0, c0)), coarse(rectify(f1, c1))
    diff = np.abs(g1 - g0)
    activity = diff.mean()
    shot = f1.copy()
    ImageDraw.Draw(shot).polygon(c1, outline=(255, 220, 0), width=5)
    shot = shot.resize((427, 320))
    tiles = [shot, rectify(f1, c1).resize((W * 2, H * 2)), big(g0), big(g1), heat(diff)]
    labels = [f"frame {t1:.2f}s + board corners", "1. rectified 160x100",
              f"2. blurred 40x25 @ {t0:.2f}s", f"3. blurred 40x25 @ {t1:.2f}s",
              f"4. |change| x6   mean = {activity:.1f}"]
    w = sum(t.width for t in tiles) + 20 * (len(tiles) + 1)
    out = Image.new("RGB", (w, 380), (24, 24, 24))
    x, d = 20, ImageDraw.Draw(out)
    for t, label in zip(tiles, labels):
        out.paste(t, (x, 40))
        d.text((x, 12), label, fill=(235, 235, 235))
        x += t.width + 20
    return out, activity


if __name__ == "__main__":
    OUT.mkdir(parents=True, exist_ok=True)
    rows = []
    for name in PAIRS:
        img, activity = panel(name)
        img.save(OUT / f"{name}.png")
        rows.append(img)
        print(f"{name}: mean change {activity:.2f}")
    sheet = Image.new("RGB", (max(r.width for r in rows), sum(r.height for r in rows)), (24, 24, 24))
    y = 0
    for r in rows:
        sheet.paste(r, (0, y))
        y += r.height
    sheet.save(OUT / "hand-activity.png")
    sys.exit(0)
