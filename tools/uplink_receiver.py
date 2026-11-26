#!/usr/bin/env python3
"""Receives an uplink stream from the phone (Part C), for the VM.

The phone sends "POST /up HTTP/1.1" with an X-Access-Code header, a blank line, then packets in
the glasses' framing (length, pts, flags, data). Each packet is acknowledged at once with its
8-byte sequence number, so the phone can time round trips without synced clocks. Arrivals go
to <out>/<start time>-<peer>.csv: seq, arrival_ms (monotonic), pts_us, bytes, flags.

    REPLAY_ACCESS_CODE=... python3 uplink_receiver.py --port 9082 --out ~/uplink
"""
import argparse
import hmac
import os
import socket
import struct
import threading
import time

ACCESS_CODE = os.environ.get("REPLAY_ACCESS_CODE", "")


def read_exact(conn, n):
    data = b""
    while len(data) < n:
        chunk = conn.recv(n - len(data))
        if not chunk:
            raise ConnectionError("closed")
        data += chunk
    return data


def handle(conn, peer, out):
    with conn:
        head = b""
        while not head.endswith(b"\r\n\r\n") and len(head) < 8192:
            chunk = conn.recv(1)
            if not chunk:
                return
            head += chunk
        code = b""
        for line in head.split(b"\r\n")[1:]:
            name, _, value = line.partition(b":")
            if name.strip().lower() == b"x-access-code":
                code = value.strip()
        if ACCESS_CODE and not hmac.compare_digest(code, ACCESS_CODE.encode()):
            conn.sendall(b"HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\n\r\n")
            print("refused", peer[0], flush=True)
            return
        conn.sendall(b"HTTP/1.1 200 OK\r\nX-Uplink: ready\r\n\r\n")
        conn.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        name = os.path.join(out, time.strftime("%Y%m%d-%H%M%S") + f"-{peer[0]}.csv")
        rows, seq, started = [], 0, time.monotonic()
        try:
            while True:
                length, pts, flags = struct.unpack(">iqi", read_exact(conn, 16))
                read_exact(conn, length)
                rows.append((seq, round((time.monotonic() - started) * 1000, 3), pts, length + 16, flags))
                conn.sendall(struct.pack(">q", seq))
                seq += 1
        except (ConnectionError, OSError):
            pass
        with open(name, "w") as f:
            f.write("seq,arrival_ms,pts_us,bytes,flags\n")
            f.writelines(",".join(map(str, r)) + "\n" for r in rows)
        print(f"uplink-stats {peer[0]} packets={len(rows)} seconds={time.monotonic() - started:.1f} -> {name}",
              flush=True)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--port", type=int, default=9082)
    parser.add_argument("--out", default=os.path.expanduser("~/uplink"))
    args = parser.parse_args()
    os.makedirs(args.out, exist_ok=True)
    server = socket.socket()
    server.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    server.bind(("0.0.0.0", args.port))
    server.listen()
    print(f"uplink receiver on :{args.port}, writing to {args.out}", flush=True)
    while True:
        conn, peer = server.accept()
        threading.Thread(target=handle, args=(conn, peer, args.out), daemon=True).start()


if __name__ == "__main__":
    main()
