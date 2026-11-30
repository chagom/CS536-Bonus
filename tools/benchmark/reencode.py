"""Re-encodes a bench set's frames all-intra at one bitrate, as the glasses would send them.
    python3 tools/benchmark/reencode.py x3pro-runner-05 hevc24 x265 2.4M 0.08M
    python3 tools/benchmark/reencode.py x3pro-runner-05 avc8 x264 8M 0.27M
Writes recordings/bench/<set>@<name>/ (same manifest, decoded frames) for run.py."""
import json
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

BENCH = Path(__file__).resolve().parent.parent.parent / "recordings/bench"
CODECS = {
    "x264": ["-c:v", "libx264", "-x264-params", "keyint=1"],
    "x265": ["-c:v", "libx265", "-x265-params", "keyint=1:log-level=error"]
}

src, name, encoder, rate, buffer = sys.argv[1:6]
source, out = BENCH / src, BENCH / f"{src}@{name}"
rows = [json.loads(line) for line in open(source / "manifest.jsonl")]

with tempfile.TemporaryDirectory() as tmp:
    tmp = Path(tmp)
    (tmp / "list.txt").write_text("".join(f"file '{source / r['frame']}'\nduration 0.0333\n"
                                          for r in rows))
    video = tmp / "out.mp4"
    subprocess.run([
        "ffmpeg", "-loglevel", "error", "-y", "-f", "concat", "-safe", "0", "-i", tmp / "list.txt",
        "-r", "30", "-pix_fmt", "yuv420p", *CODECS[encoder], "-preset", "veryfast", "-b:v", rate,
        "-maxrate", rate, "-bufsize", buffer, video
    ], check=True)
    bps = subprocess.run(
        ["ffprobe", "-v", "error", "-show_entries", "format=bit_rate", "-of", "csv=p=0", video],
        capture_output=True, text=True).stdout.strip()
    print(f"{out.name} {bps} bps")
    (tmp / "dec").mkdir()
    subprocess.run([
        "ffmpeg", "-loglevel", "error", "-y", "-i", video, "-fps_mode", "passthrough",
        tmp / "dec/%04d.png"
    ], check=True)

    shutil.rmtree(out, ignore_errors=True)
    out.mkdir()
    shutil.copy(source / "manifest.jsonl", out)
    decoded = sorted((tmp / "dec").iterdir())

    for i, row in enumerate(rows):
        shutil.copy(decoded[min(i, len(decoded) - 1)], out / row["frame"])
