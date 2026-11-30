"""Part D uplink A/B over the cellular uplink (iPhone tethering): the H.264 and H.265 clips
alternate, 60 s each, from the phone to the VM's uplink receiver. Run it in your own terminal:
after each run it asks what the iPhone showed (5G, LTE or both).
    python3 Bonus-PartD/run_ab.py --pairs 5"""
import argparse
import os
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "Bonus-PartC"))
import vm_env
from run_block import trials, wake, battery

CLIP = "recordings/x3pro-stand-1280-{}-01.h264stream"

if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--pairs", type=int, default=5)
    parser.add_argument("--start", choices=["avc", "hevc"],
                        default="avc")  # hevc resumes after an H.264 run
    args = parser.parse_args()
    vm_env.load()
    order = ["avc", "hevc"] * args.pairs

    for codec in order[order.index(args.start):]:
        wake()
        trials(f"D-up-{codec}", "--network", "remote", "--url", os.environ["URL"], "--direction",
               "up", "--seconds", 60, "--runs", 1, "--ask-radio", "--clip", CLIP.format(codec))

    battery()
