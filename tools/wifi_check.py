#!/usr/bin/env python3
"""Checks that the Arduino's Wi-Fi reports reach this laptop, e.g. on the school network.

    python3 tools/wifi_check.py

Prints this laptop's addresses (put one in arduino/runner_game/secrets.h as LAPTOP_HOST, or
leave LAPTOP_HOST empty to broadcast), then every report that arrives on UDP 8097. Nothing
arriving while the Arduino prints "WIFI joined" on USB means the network keeps its devices
apart (common on school Wi-Fi); use a phone hotspot instead.
"""
import socket
import subprocess
import time

PORT = 8097


def addresses():
    out = subprocess.run(["ifconfig"], capture_output=True, text=True).stdout
    found = []
    for line in out.splitlines():
        line = line.strip()
        if line.startswith("inet ") and not line.startswith("inet 127."):
            found.append(line.split()[1])
    return found


def main():
    print("This laptop's address:", ", ".join(addresses()) or "(none - is Wi-Fi connected?)")
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    if hasattr(socket, "SO_REUSEPORT"):
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEPORT, 1)
    sock.bind(("0.0.0.0", PORT))
    sock.settimeout(10)
    print(f"Waiting for Arduino messages on UDP {PORT}... (Ctrl+C to stop)", flush=True)
    while True:
        try:
            data, sender = sock.recvfrom(512)
            print(time.strftime("%H:%M:%S"), sender[0], data.decode(errors="replace").strip(), flush=True)
        except socket.timeout:
            print(time.strftime("%H:%M:%S"), "nothing for 10 s", flush=True)


if __name__ == "__main__":
    main()
