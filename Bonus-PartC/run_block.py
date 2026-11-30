"""One network block of the replay benchmark, in a row:
    python3 Bonus-PartC/run_block.py pal3 --runs 10            # down up tr cv
    python3 Bonus-PartC/run_block.py home down up --runs 2
60 s per run, replayed from the VM."""
import argparse
import os
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "Bonus-PartC"))
import vm_env

PHONE = "ZT4228FMNW"
OPTIONS = {
    "down": ["--cv", "off"], "cv": ["--cv", "on"], "up": ["--direction", "up"],
    "tr": ["--direction", "transport"]
}


def wake(phone=PHONE):
    subprocess.run(["adb", "-s", phone, "shell", "input", "keyevent", "KEYCODE_WAKEUP"])
    subprocess.run(["adb", "-s", phone, "shell", "wm", "dismiss-keyguard"])


def trials(*args):
    # caffeinate keeps the Mac awake through the run.
    subprocess.run(
        ["caffeinate", "-i", sys.executable, "-u", "Bonus-PartC/run_trials.py", *map(str, args)],
        cwd=ROOT)


def battery(phone=PHONE):
    out = subprocess.run(["adb", "-s", phone, "shell", "dumpsys", "battery"], capture_output=True,
                         text=True).stdout
    print(*[line.strip() for line in out.splitlines() if line.strip().startswith("level")])


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("network")  # label: home, pal3, 5g
    parser.add_argument("parts", nargs="*")  # down up tr cv (default all)
    parser.add_argument("--runs", type=int, default=2)
    args = parser.parse_args()
    parts = args.parts or list(OPTIONS)

    if set(parts) - set(OPTIONS): parser.error("parts are down, up, tr, cv")

    vm_env.load()

    for part in parts:
        wake()
        trials(f"{part}-{args.network}", "--network", "remote", "--url", os.environ["URL"],
               "--runs", args.runs, "--seconds", 60, *OPTIONS[part])

    battery()
