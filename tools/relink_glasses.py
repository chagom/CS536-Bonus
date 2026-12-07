"""Brings the glasses link back mid-demo: glasses Wi-Fi on, Wi-Fi Direct group up, phone joined.

The phone app is left running; it reconnects to the stream by itself.
  python3 tools/relink_glasses.py
"""
import os
import secrets
import subprocess
import sys
import time

GLASSES = os.environ.get("GLASSES", "A06B4A94816B563")
PHONE = os.environ.get("PHONE", "ZT4228FMNW")
NAME = "DIRECT-bg-BonusGlass"


def adb(serial, *args):
    return subprocess.run(["adb", "-s", serial, "shell", *args], capture_output=True,
                          text=True).stdout


def phone_on_group():
    return "inet 192.168.49." in adb(PHONE, "ip", "-4", "addr", "show", "wlan0")


def main():
    # The glasses have switched their own Wi-Fi off more than once; the group needs it.
    if "disabled" in adb(GLASSES, "cmd", "wifi", "status"):
        print("Glasses Wi-Fi was off: turning it on.")
        adb(GLASSES, "cmd", "wifi", "set-wifi-enabled", "enabled")
        time.sleep(3)

    password = secrets.token_urlsafe(12)
    adb(GLASSES, "pm", "grant", "com.goeum.glass_sender",
        "android.permission.ACCESS_FINE_LOCATION")
    adb(GLASSES, "am", "start", "-S", "-n", "com.goeum.glass_sender/.MainActivity",
        "--es", "p2p_name", NAME, "--es", "p2p_pass", password)
    time.sleep(5)

    # The phone sometimes falls back to a saved network first: ask again every 15 s.
    for attempt in range(45):
        if attempt % 15 == 0:
            adb(PHONE, "cmd", "wifi", "connect-network", NAME, "wpa2", password)

        if phone_on_group():
            print("Linked: the phone is on the glasses' group, the stream comes back by itself.")
            return

        time.sleep(1)

    sys.exit("The phone did not join. Check that both are plugged in, then run this again.")


if __name__ == "__main__":
    main()
