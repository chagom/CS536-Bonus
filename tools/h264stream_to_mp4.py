#!/usr/bin/env python3
"""Converts a recorded glasses stream (curl -i of GET /h264) to a raw .h264 and an .mp4.

Recording format: HTTP response headers, then packets of
  int32 length | int64 presentation time (us) | int32 MediaCodec flags | <length> bytes
(see sender/H264StreamServer.writePacket). Packets are Annex-B H.264 access units.

Usage: python3 tools/h264stream_to_mp4.py recordings/x3pro_<time>.h264stream
"""
import struct
import subprocess
import sys


def main(path):
    data = open(path, "rb").read()
    header_end = data.index(b"\r\n\r\n") + 4
    headers = data[:header_end].decode("ascii", "replace")
    body = data[header_end:]
    raw = bytearray()
    times = []
    offset = 0
    while offset + 16 <= len(body):
        length, pts, flags = struct.unpack(">iqi", body[offset:offset + 16])
        offset += 16
        if length <= 0 or offset + length > len(body):
            break
        raw += body[offset:offset + length]
        times.append(pts)
        offset += length
    base = path.rsplit(".", 1)[0]
    open(base + ".h264", "wb").write(raw)
    seconds = (times[-1] - times[1]) / 1e6 if len(times) > 2 else 0
    fps = (len(times) - 2) / seconds if seconds > 0 else 30
    rotation = 0
    for line in headers.splitlines():
        if line.lower().startswith("x-video-rotation:"):
            rotation = int(line.split(":")[1])
    # Keep the frames as recorded (sensor orientation), and store the display rotation.
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-r", f"{fps:.2f}", "-i", base + ".h264",
                    "-c", "copy", "-metadata:s:v", f"rotate={rotation}", base + ".mp4"], check=True)
    print(f"{len(times)} packets, {seconds:.1f} s, {fps:.1f} fps, rotation {rotation} -> {base}.mp4")
    print(headers.strip())


if __name__ == "__main__":
    main(sys.argv[1])
