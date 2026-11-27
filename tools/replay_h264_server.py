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

Like the glasses' sender, a client that falls behind does not build up a backlog: the
recording is released at its own pace into a one-packet queue, and when the queue is still
full the waiting packet is dropped and sending resumes at the next key frame. The drop count
of this run (replay_server_drops) goes in the upper 16 bits of each packet's flags, where the
glasses put theirs; the value recorded at capture (original_capture_drops) is removed and
only printed. Responses carry "X-Stream-Source: replay" so the phone can tell the two apart.

Behind a public URL (Cloudflare Tunnel), set REPLAY_ACCESS_CODE in the environment: requests
without a matching X-Access-Code header then get 403. Never put the code in a URL or a file.
"""
import argparse
import hmac
import json
import os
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


def flags_of(packet):
    return struct.unpack(">i", packet[12:16])[0]


def with_drops(packet, drops):
    """The packet with its upper 16 flag bits set to this run's drop count."""
    flags = (flags_of(packet) & 0xFFFF) | min(drops, 0x7FFF) << 16
    return packet[:12] + struct.pack(">i", flags) + packet[16:]


def is_keyframe(packet):
    return bool(flags_of(packet) & 1) or starts_with_keyframe(packet)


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


class OneSlotQueue:
    """The glasses' MAX_QUEUE_SIZE = 1: a packet that finds the slot still full drops the waiting
    one, and unless it is a key frame itself, everything up to the next key frame."""

    def __init__(self):
        self.cond = threading.Condition()
        self.slot = None
        self.waiting_for_key = False
        self.drops = 0
        self.closed = False

    def put(self, packet):
        with self.cond:
            key = is_keyframe(packet)
            if self.slot is not None:
                self.drops += 1
                self.slot = None
                self.waiting_for_key = True
            if self.waiting_for_key:
                if not key:
                    self.drops += 1
                    return
                self.waiting_for_key = False
            self.slot = packet
            self.cond.notify()

    def take(self):
        with self.cond:
            while self.slot is None and not self.closed:
                self.cond.wait(1)
            packet, self.slot = self.slot, None
            return packet, self.drops

    def close(self):
        with self.cond:
            self.closed = True
            self.cond.notify()


def produce(queue, frames, loops=None):
    """Releases the frames at their recorded pace, looping."""
    for loop in itertools.count() if loops is None else range(loops):
        start = time.monotonic()
        first = frames[0][0]
        for pts, packet in frames:
            if queue.closed:
                return
            delay = (pts - first) / 1e6 - (time.monotonic() - start)
            if delay > 0:
                time.sleep(delay)
            queue.put(packet)
        print(f"loop {loop + 1} finished", flush=True)
    queue.close()


def replay_headers(headers):
    return headers[:-2] + b"X-Stream-Source: replay\r\n\r\n"


ACCESS_CODE = os.environ.get("REPLAY_ACCESS_CODE", "")
FORBIDDEN = b"HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"


def allowed(request):
    if not ACCESS_CODE:
        return True
    for line in request.split(b"\r\n")[1:]:
        name, _, value = line.partition(b":")
        if name.strip().lower() == b"x-access-code":
            return hmac.compare_digest(value.strip(), ACCESS_CODE.encode())
    return False


def serve_stream(client, headers, packets, loops=None, sndbuf=None):
    queue, sent, started = OneSlotQueue(), 0, time.monotonic()
    if sndbuf:
        client.setsockopt(socket.SOL_SOCKET, socket.SO_SNDBUF, sndbuf)
    with client:
        try:
            if not allowed(client.recv(4096)):
                client.sendall(FORBIDDEN)
                print("refused a request without the access code", flush=True)
                return
            client.sendall(replay_headers(headers))
            config, frames = packets[0], packets[1:]
            client.sendall(with_drops(config[1], 0))
            threading.Thread(target=produce, args=(queue, frames, loops), daemon=True).start()
            while True:
                packet, drops = queue.take()
                if packet is None:
                    break
                client.sendall(with_drops(packet, drops))
                sent += 1
        except (BrokenPipeError, ConnectionResetError):
            print("client disconnected", flush=True)
        finally:
            queue.close()
            print("replay-stats " + json.dumps({"sent": sent, "replay_server_drops": queue.drops,
                                                "seconds": round(time.monotonic() - started, 1)}), flush=True)


def serve_control(client, stills):
    """Port 8082: stills for /snapshot; the glasses display commands are accepted and ignored."""
    with client:
        request = client.recv(4096)
        if not allowed(request):
            client.sendall(FORBIDDEN)
            return
        if request.startswith((b"GET /listen", b"GET /tap-answer")):
            # Like glasses where nobody speaks; /tap-answer is held open as the real one is.
            if request.startswith(b"GET /tap-answer"):
                time.sleep(25)
            client.sendall(b"HTTP/1.1 204 No Content\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
            return
        if not request.startswith(b"GET /snapshot"):
            if request.startswith(b"GET /overlay"):   # what the glasses would draw
                print("overlay " + request.split(b" ")[1].decode(errors="replace"), flush=True)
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
    try:   # macOS; elsewhere (a VM) use its public address
        out = subprocess.run(["ipconfig", "getifaddr", "en0"], capture_output=True, text=True).stdout
    except OSError:
        out = ""
    return out.strip() or "<this machine's address>"


def main(path, start=0, end=None, wifi=False, port=8081):
    headers, packets = load(path)
    packets = clip(packets, start, end)
    original = max(flags_of(p) >> 16 for _, p in packets)
    print(f"original_capture_drops (in the recording, not sent): {original}")
    stills = sorted(glob.glob(path.rsplit(".", 1)[0] + "_still*.jpg"))
    host = "0.0.0.0" if wifi else "127.0.0.1"
    print(f"{len(packets)} packets; {len(stills)} stills; serving :{port}/h264 and :8082/snapshot", flush=True)
    print("Streaming URL for the phone: http://%s:%d/h264" % (wifi_address() if wifi else "127.0.0.1", port), flush=True)
    if stills:
        cycle = itertools.cycle(stills)
        threading.Thread(target=listen, args=(8082, lambda c: serve_control(c, cycle), host),
                         daemon=True).start()
    listen(port, lambda c: serve_stream(c, headers, packets), host)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("recording")
    parser.add_argument("--start", type=float, default=0)
    parser.add_argument("--end", type=float)
    parser.add_argument("--port", type=int, default=8081)
    parser.add_argument("--wifi", action="store_true",
                        help="serve on this laptop's network address instead of USB-only localhost")
    options = parser.parse_args()
    main(options.recording, options.start, options.end, options.wifi, options.port)
