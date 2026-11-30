"""Live glasses links, 10 x 60 s with the demo settings (1280x960 H.264, CV, auto zoom):
    python3 Bonus-PartC/run_live.py l1     # USB, glasses and phone on the Mac
    python3 Bonus-PartC/run_live.py l2     # Wi-Fi Direct; unplug the glasses when told
The condition name is L1-usb-<where> or L2-p2p-<where> (--where, default site)."""
import argparse
import subprocess
import time

from run_block import trials, wake, battery

GLASSES = "A06B4A94816B563"
DEMO = ["--demo", "on", "--circuit", "arduino-dino-game"]


def glasses_plugged():
    return GLASSES in subprocess.run(["adb", "devices"], capture_output=True, text=True).stdout


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("link", choices=["l1", "l2"])
    parser.add_argument("--where", default="site")
    parser.add_argument("--runs", type=int, default=10)
    args = parser.parse_args()
    network = "usb" if args.link == "l1" else "p2p"
    name = f"{args.link.upper()}-{network}-{args.where}"
    wake()

    # Sets the stream size and bitrate on the glasses (and, for L2, opens the group).
    trials(f"{args.link.upper()}-setup", "--network", network, "--runs", 1, "--seconds", 10,
           "--size", "1280x960", "--bitrate", "default", "--zoom", "off", *DEMO)
    subprocess.run([
        "adb", "-s", GLASSES, "shell", "am", "start", "-n", "com.goeum.glass_sender/.MainActivity",
        "--es", "stream_codec", "avc"
    ], capture_output=True)

    if args.link == "l2":
        print("unplug the glasses now")

        while glasses_plugged():
            time.sleep(2)

    for run in range(args.runs):
        wake()
        trials(name, "--network", network, "--runs", 1, "--seconds", 60, "--screen", "--zoom", "on", *DEMO)

    battery()
