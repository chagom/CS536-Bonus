"""The replay server over HTTP/3 (QUIC), for the Part D transport comparison.

Same recording, pacing and one-packet queue as tools/replay_h264_server.py, and the same packet
framing in the response body; only the transport differs. A packet waits in the one slot until
QUIC has sent everything written before it; a packet that finds the slot full drops the waiting
one and sending resumes at the next key frame. The drop count of this run is in the upper 16 flag
bits, as with the TCP server.

    REPLAY_ACCESS_CODE=... python3 quic_replay_server.py <recording> --cert cert.pem --key key.pem --port 4433
"""
import argparse
import asyncio
import hmac
import os
import sys
import time

from aioquic.asyncio import QuicConnectionProtocol, serve
from aioquic.h3.connection import H3_ALPN, H3Connection
from aioquic.h3.events import HeadersReceived
from aioquic.quic.configuration import QuicConfiguration
from aioquic.quic.events import ProtocolNegotiated

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import replay_h264_server as replay  # noqa: E402

ACCESS_CODE = os.environ.get("REPLAY_ACCESS_CODE", "")
POLL_S = .002


class ReplayProtocol(QuicConnectionProtocol):
    recording = None   # (headers, packets), set in main

    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.h3 = None

    def quic_event_received(self, event):
        if isinstance(event, ProtocolNegotiated) and event.alpn_protocol in H3_ALPN:
            self.h3 = H3Connection(self._quic)
        if self.h3 is None:
            return
        for h3_event in self.h3.handle_event(event):
            if isinstance(h3_event, HeadersReceived):
                asyncio.ensure_future(self.stream(h3_event))

    def unsent(self, stream_id):
        """Bytes written to the stream that QUIC has not sent yet."""
        stream = self._quic._streams.get(stream_id)
        if stream is None:
            return 0
        sender = stream.sender
        return max(0, sender._buffer_stop - sender.next_offset) if not sender.buffer_is_empty else 0

    async def stream(self, request):
        headers = dict(request.headers)
        sid = request.stream_id
        code = headers.get(b"x-access-code", b"")
        if headers.get(b":path") != b"/h264" or (ACCESS_CODE and not hmac.compare_digest(code, ACCESS_CODE.encode())):
            self.h3.send_headers(sid, [(b":status", b"403")], end_stream=True)
            self.transmit()
            print("refused", flush=True)
            return
        recorded, packets = self.recording
        extra = [(k.lower(), v) for k, v in (line.split(b": ", 1) for line in recorded.split(b"\r\n")[1:] if b": " in line)
                 if k.lower().startswith(b"x-video") or k.lower() == b"content-type"]
        self.h3.send_headers(sid, [(b":status", b"200"), (b"x-stream-source", b"replay-h3")] + extra)
        config, frames = packets[0], packets[1:]
        self.h3.send_data(sid, replay.with_drops(config[1], 0), end_stream=False)
        self.transmit()
        slot, waiting_for_key, drops, sent = None, False, 0, 0
        started = time.monotonic()
        loop_start, first, i = time.monotonic(), frames[0][0], 0
        try:
            while True:
                pts, packet = frames[i]
                due = loop_start + (pts - first) / 1e6
                # Move the slot to QUIC whenever everything before it has gone out.
                while time.monotonic() < due:
                    if self._closed.is_set():
                        raise ConnectionError("closed")
                    if slot is not None and self.unsent(sid) == 0:
                        self.h3.send_data(sid, replay.with_drops(slot, drops), end_stream=False)
                        self.transmit()
                        slot, sent = None, sent + 1
                    await asyncio.sleep(POLL_S)
                key = replay.is_keyframe(packet)
                if slot is not None:
                    slot, waiting_for_key, drops = None, True, drops + 1
                if waiting_for_key and not key:
                    drops += 1
                else:
                    waiting_for_key, slot = False, packet
                i += 1
                if i == len(frames):
                    i, loop_start = 0, time.monotonic() + .033
        except Exception as error:   # the client went away
            print(f"replay-stats {{\"transport\": \"h3\", \"sent\": {sent}, \"replay_server_drops\": {drops}, "
                  f"\"seconds\": {time.monotonic() - started:.1f}}} ({type(error).__name__})", flush=True)


async def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("recording")
    parser.add_argument("--cert", required=True)
    parser.add_argument("--key", required=True)
    parser.add_argument("--port", type=int, default=4433)
    args = parser.parse_args()
    headers, packets = replay.load(args.recording)
    ReplayProtocol.recording = (headers, packets)
    configuration = QuicConfiguration(is_client=False, alpn_protocols=H3_ALPN)
    configuration.load_cert_chain(args.cert, args.key)
    await serve("0.0.0.0", args.port, configuration=configuration, create_protocol=ReplayProtocol)
    print(f"{len(packets)} packets; HTTP/3 on udp :{args.port}/h264", flush=True)
    await asyncio.Future()


if __name__ == "__main__":
    asyncio.run(main())
