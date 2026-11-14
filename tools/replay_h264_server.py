#!/usr/bin/env python3
"""Replays a recorded glasses stream so the phone app can be tested without the glasses.

Serves GET /h264 exactly like sender/H264StreamServer (same headers and packet framing),
paced by the recorded presentation times, looping. Also serves GET /snapshot from the
stills recorded alongside (x3pro_<time>_stillN.jpg), cycling through them.

Usage:
    python3 tools/replay_h264_server.py recordings/x3pro_<time>.h264stream
    python3 tools/replay_h264_server.py <recording> --start 540 --end 800   # only that part, in seconds
    adb -s <glasses> forward --remove tcp:8081  # if the glasses are still plugged in
    adb -s <glasses> forward --remove tcp:8082
    adb -s <phone> reverse tcp:8081 tcp:8081    # and tcp:8082 for /snapshot
Then force-stop the phone app and connect to http://127.0.0.1:8081/h264 as usual. Removing a
forward does not close a stream already running over it, so a connected app would stay on
the live glasses video.

Over Wi-Fi, standing in for the glasses (phone and laptop on the same network, no cable):
    python3 tools/replay_h264_server.py <recording> --wifi
and connect the phone to the address it prints. Anyone on that network can then watch the
recording, so use it only for test recordings.
"""
import argparse
import subprocess
import glob
import itertools
import socket
import struct
import sys
import threading
import time


def load(path):
    data = open(path, "rb").read()
    end = data.index(b"\r\n\r\n") + 4
    headers, body, packets, offset = data[:end], data[end:], [], 0
    while offset + 16 <= len(body):
        length, pts, flags = struct.unpack(">iqi", body[offset:offset + 16])
        if length <= 0 or offset + 16 + length > len(body):
            break
        packets.append((pts, body[offset:offset + 16 + length]))
        offset += 16 + length
    return headers, packets


def starts_with_keyframe(packet):
    """True when the access unit holds an IDR picture, where a decoder can start."""
    data, offset = packet[16:], 0
    while True:
        offset = data.find(b"\x00\x00\x01", offset)
        if offset < 0 or offset + 3 >= len(data):
            return False
        if data[offset + 3] & 0x1f == 5:
            return True
        offset += 3


def clip(packets, start, end):
    """Keeps the config packet and the frames in the range, starting at the keyframe before it."""
    config, frames = packets[0], packets[1:]
    first_pts = frames[0][0]
    begin = 0
    for index, (pts, packet) in enumerate(frames):
        if (pts - first_pts) / 1e6 > start:
            break
        if starts_with_keyframe(packet):
            begin = index
    kept = [f for f in frames[begin:] if end is None or (f[0] - first_pts) / 1e6 <= end]
    print(f"clip starts at {(frames[begin][0] - first_pts) / 1e6:.1f} s", flush=True)
    return [config] + kept


def serve_stream(client, headers, packets):
    with client:
        try:
            client.recv(4096)
            client.sendall(headers)
            config, frames = packets[0], packets[1:]
            client.sendall(config[1])
            for loop in itertools.count():
                start = time.monotonic()
                first = frames[0][0]
                for pts, packet in frames:
                    delay = (pts - first) / 1e6 - (time.monotonic() - start)
                    if delay > 0:
                        time.sleep(delay)
                    client.sendall(packet)
                print(f"loop {loop + 1} finished", flush=True)
        except (BrokenPipeError, ConnectionResetError):
            print("client disconnected", flush=True)


def serve_control(client, stills):
    """Port 8082: stills for /snapshot; the glasses display commands are accepted and ignored."""
    with client:
        request = client.recv(4096)
        if request.startswith((b"GET /listen", b"GET /tap-answer")):
            # Like glasses where nobody speaks; /tap-answer is held open as the real one is.
            if request.startswith(b"GET /tap-answer"):
                time.sleep(25)
            client.sendall(b"HTTP/1.1 204 No Content\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
            return
        if not request.startswith(b"GET /snapshot"):
            client.sendall(b"HTTP/1.1 200 OK\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
            return
        jpeg = open(next(stills), "rb").read()
        client.sendall(b"HTTP/1.1 200 OK\r\nContent-Type: image/jpeg\r\nContent-Length: "
                       + str(len(jpeg)).encode() + b"\r\nConnection: close\r\n\r\n" + jpeg)


def listen(port, handler, host="127.0.0.1"):
    server = socket.socket()
    server.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    server.bind((host, port))
    server.listen()
    while True:
        client, _ = server.accept()
        threading.Thread(target=handler, args=(client,), daemon=True).start()


def wifi_address():
    out = subprocess.run(["ipconfig", "getifaddr", "en0"], capture_output=True, text=True).stdout
    return out.strip() or "NO-WI-FI-ADDRESS"


def main(path, start=0, end=None, wifi=False):
    headers, packets = load(path)
    packets = clip(packets, start, end)
    stills = sorted(glob.glob(path.rsplit(".", 1)[0] + "_still*.jpg"))
    host = "0.0.0.0" if wifi else "127.0.0.1"
    print(f"{len(packets)} packets; {len(stills)} stills; serving :8081/h264 and :8082/snapshot")
    print("Streaming URL for the phone: http://%s:8081/h264" % (wifi_address() if wifi else "127.0.0.1"))
    if stills:
        cycle = itertools.cycle(stills)
        threading.Thread(target=listen, args=(8082, lambda c: serve_control(c, cycle), host),
                         daemon=True).start()
    listen(8081, lambda c: serve_stream(c, headers, packets), host)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("recording")
    parser.add_argument("--start", type=float, default=0)
    parser.add_argument("--end", type=float)
    parser.add_argument("--wifi", action="store_true",
                        help="serve on this laptop's network address instead of USB-only localhost")
    options = parser.parse_args()
    main(options.recording, options.start, options.end, options.wifi)
