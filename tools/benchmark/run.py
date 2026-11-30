"""Runs the recognition benchmark on a phone or emulator for each recording given.
    python3 tools/benchmark/run.py --device emulator-5554 x3pro-demo-stand-kit-04 [more]
    --turned   labels for a board turned around (the app's Labels B)
    --tiles    stills: find the board in native-resolution 1280 x 960 tiles
Frames come from make_frames.py; results land in recordings/bench/<name>/."""
import argparse
import subprocess
import time
from pathlib import Path

BENCH = Path(__file__).resolve().parent.parent.parent / "recordings/bench"
APP = "com.goeum.bonusglass"

parser = argparse.ArgumentParser()
parser.add_argument("names", nargs="+")
parser.add_argument("--device", required=True)
parser.add_argument("--turned", action="store_true")
parser.add_argument("--tiles", action="store_true")
args = parser.parse_args()
adb = ["adb", "-s", args.device]
results = "results" + ("-turned" if args.turned else "") + ".jsonl"

for name in args.names:
    start = time.time()

    # The shell cannot write into another app's storage on recent Android; run-as can.
    tar = subprocess.run(["tar", "-C", BENCH, "-cf", "-", name], capture_output=True, check=True)
    subprocess.run([
        *adb, "exec-in", "run-as", APP, "sh", "-c", "mkdir -p files/bench && tar -x -C files/bench"
    ], input=tar.stdout, check=True)
    out = subprocess.run([
        *adb, "shell", "am", "instrument", "-w", "-e", "class", f"{APP}.RecognitionBenchmark", "-e",
        "recording", name, "-e", "turned",
        str(args.turned).lower(), "-e", "tiles",
        str(args.tiles).lower(), f"{APP}.test/androidx.test.runner.AndroidJUnitRunner"
    ], capture_output=True, text=True).stdout
    print(*[line for line in out.splitlines() if any(w in line for w in ("OK", "FAIL", "Error"))],
          sep="\n")

    path = BENCH / name / results
    path.write_bytes(
        subprocess.run([*adb, "exec-out", "run-as", APP, "cat", f"files/bench/{name}/{results}"],
                       capture_output=True).stdout)
    subprocess.run([*adb, "exec-out", "run-as", APP, "rm", "-r", f"files/bench/{name}"])
    lines = len(path.read_text().splitlines())
    print(f"{name}: {lines} frames in {time.time() - start:.0f} s -> {path}")
