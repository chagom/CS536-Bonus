#!/usr/bin/env python3
"""Checks the replay server's one-packet queue with a synthetic recording (GOP of 10).

    python3 tools/test_replay_h264_server.py
"""
import os
import socket
import struct
import sys
import threading
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import replay_h264_server as replay

FPS, GOP, SIZE, CAPTURE_DROPS = 30, 10, 20_000, 1234
HEADERS = b"HTTP/1.1 200 OK\r\nContent-Type: application/x-bonusglass-h264\r\nConnection: close\r\n\r\n"


def packet(pts, key, body=b"\x00\x00\x00\x01\x65"):
    flags = (1 if key else 0) | CAPTURE_DROPS << 16
    data = body + bytes(SIZE)
    return pts, struct.pack(">iqi", len(data), pts, flags) + data


def recording(seconds):
    config = (0, struct.pack(">iqi", 5, 0, 2 | CAPTURE_DROPS << 16) + b"\x00\x00\x00\x01\x67")
    return [config] + [packet(i * 1_000_000 // FPS, i % GOP == 0, b"\x00\x00\x00\x01" + (b"\x65" if i % GOP == 0 else b"\x41"))
                       for i in range(seconds * FPS)]


def run(read_delay, seconds=8, buffers=32_768):
    server = socket.socket()
    server.bind(("127.0.0.1", 0))
    server.listen()
    port = server.getsockname()[1]
    packets = recording(seconds)
    threading.Thread(target=lambda: replay.serve_stream(server.accept()[0], HEADERS, packets, 1, buffers),
                     daemon=True).start()
    client = socket.socket()
    client.setsockopt(socket.SOL_SOCKET, socket.SO_RCVBUF, buffers)
    client.connect(("127.0.0.1", port))
    client.sendall(b"GET /h264 HTTP/1.1\r\n\r\n")
    stream = client.makefile("rb")
    head = b""
    while not head.endswith(b"\r\n\r\n"):
        head += stream.read(1)
    rows, start = [], None
    while True:
        header = stream.read(16)
        if len(header) < 16:
            break
        length, pts, flags = struct.unpack(">iqi", header)
        data = stream.read(length)
        now = time.monotonic()
        if flags & 2:   # codec config
            continue
        start = start if start is not None else now - pts / 1e6
        rows.append((pts, flags, data, now - start - pts / 1e6))
        time.sleep(read_delay)
    return head, rows


def main():
    head, fast = run(0)
    assert b"X-Stream-Source: replay" in head
    assert all(f >> 16 == 0 for _, f, _, _ in fast), "fast reader saw drops or capture drops leaked"
    print(f"fast reader: {len(fast)} frames, 0 drops, max lag {max(r[3] for r in fast) * 1000:.0f} ms")

    head, slow = run(0.1, seconds=15)   # reads 10 frames/s of a 30 frame/s stream
    drops = slow[-1][1] >> 16
    assert drops > 0, "slow reader saw no drops"
    resumes = [i for i in range(1, len(slow)) if slow[i][1] >> 16 > slow[i - 1][1] >> 16]
    assert resumes and all(slow[i][1] & 1 for i in resumes), "did not resume at a key frame"
    # Only the socket buffers can hold a backlog: the lag levels off instead of growing.
    lags = [r[3] for r in slow]
    third = len(lags) // 3
    middle, last = sum(lags[third:2 * third]) / third, sum(lags[2 * third:]) / (len(lags) - 2 * third)
    assert last < middle + .3 and max(lags) < 4, "lag keeps growing"
    print(f"slow reader: {len(slow)} frames, {drops} replay_server_drops, {len(resumes)} resumes all on key frames, "
          f"lag middle third {middle * 1000:.0f} ms, last third {last * 1000:.0f} ms (levels off)")
    print("OK")


if __name__ == "__main__":
    main()
