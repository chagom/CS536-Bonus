"""Reads the Arduino's wiring self-check over USB serial, so the assistant knows what the camera
cannot see: whether the display answers on I2C and which pin a button press arrives on.

The runner game sketch prints, once a second,
    STATUS oled=0x3C pin2=up pin12=up        (oled=none when nothing answers)
and on every press
    PRESS pin2   /   PRESS pin12

Lines arrive two ways, and both feed the same state:
- USB serial: the port is found automatically (/dev/cu.usbmodem*) unless ARDUINO_PORT is set,
  and is opened again after the board is unplugged. It is held only while the phone asks for
  Arduino reports, and let go after IDLE_RELEASE_SECONDS without a request, so uploading a sketch
  from the Arduino IDE works whenever no session is running.
- Wi-Fi: UDP datagrams on ARDUINO_UDP_PORT (default 8097), one line each, when the sketch has a
  secrets.h. Only these status lines are accepted; nothing else is read from the network.
Only Python's standard library is used.
"""

import socket

import glob
import select
import logging
import os
import termios
import threading
import time

log = logging.getLogger("agent_server")

# Seconds without a STATUS line before the board counts as unplugged or unpowered. A display
# without power holds the I2C bus, and each search for it then takes about 9 s.
STALE_SECONDS = 20.0
# A search for the display slower than this means the bus is held, not just unanswered.
SLOW_SEARCH = 3.0
# How long a press stays worth mentioning.
PRESS_MEMORY_SECONDS = 30.0
# The same press can arrive twice, over USB and over Wi-Fi, and a contact can bounce.
SAME_PRESS_SECONDS = 0.2
# Let go of the USB port after this long without a request for Arduino reports.
IDLE_RELEASE_SECONDS = 15.0


class ArduinoLink:
    def __init__(self, port=None):
        self.port = port
        self.lock = threading.Lock()
        self.last_status_at = None
        self.status_gap = None    # seconds between the last two STATUS lines
        self.oled = None          # "0x3C", "none", or None before the first STATUS
        self.presses = []         # (time, "pin2" or "pin12", running id)
        self.press_count = 0
        self.source = None        # address of the last Wi-Fi sender
        self.wanted_at = None     # when the phone last asked for Arduino reports
        self.thread = threading.Thread(target=self._run, name="arduino-link", daemon=True)

    def start(self, udp_port=None):
        self.thread.start()
        if udp_port:
            threading.Thread(target=self._listen_udp, args=(udp_port,), name="arduino-udp",
                             daemon=True).start()
        return self

    def _listen_udp(self, port):
        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        if hasattr(socket, "SO_REUSEPORT"):   # lets tools/wifi_check.py listen alongside
            sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEPORT, 1)
        # Every interface: the Arduino is on the Wi-Fi network, not on this machine.
        sock.bind(("0.0.0.0", port))
        log.info("arduino link listening for Wi-Fi reports on UDP %d", port)
        while True:
            data, sender = sock.recvfrom(512)
            line = data.decode(errors="replace").strip()
            if line.startswith(("STATUS ", "PRESS ")):
                self.handle_line(line)
                if self.source != sender[0]:
                    self.source = sender[0]
                    log.info("arduino reports arriving over Wi-Fi from %s", sender[0])

    # ---- reading ----
    def want(self, now=None):
        """Someone needs Arduino reports: open (or keep) the USB port."""
        self.wanted_at = time.time() if now is None else now

    def wanted(self, now=None):
        now = time.time() if now is None else now
        return self.wanted_at is not None and now - self.wanted_at < IDLE_RELEASE_SECONDS

    def _find_port(self):
        if self.port:
            return self.port if os.path.exists(self.port) else None
        ports = sorted(glob.glob("/dev/cu.usbmodem*"))
        return ports[0] if ports else None

    def _run(self):
        while True:
            port = self._find_port() if self.wanted() else None
            if not port:
                time.sleep(1)
                continue
            try:
                self._read(port)
            except OSError as error:
                log.info("arduino link closed (%s)", error)
            time.sleep(1)

    def _read(self, port):
        fd = os.open(port, os.O_RDONLY | os.O_NOCTTY)
        try:
            attrs = termios.tcgetattr(fd)
            attrs[4] = attrs[5] = termios.B115200
            attrs[3] &= ~(termios.ICANON | termios.ECHO)
            attrs[0] = attrs[1] = 0
            termios.tcsetattr(fd, termios.TCSANOW, attrs)
            log.info("arduino link reading %s", port)
            pending = b""
            while self.wanted():
                if not select.select([fd], [], [], 1.0)[0]:
                    continue
                chunk = os.read(fd, 256)
                if not chunk:
                    raise OSError("port closed")
                pending += chunk
                while b"\n" in pending:
                    line, pending = pending.split(b"\n", 1)
                    self.handle_line(line.decode(errors="replace").strip())
            log.info("arduino link let go of %s (no requests for %.0f s)", port, IDLE_RELEASE_SECONDS)
        finally:
            os.close(fd)

    def handle_line(self, line, now=None):
        now = time.time() if now is None else now
        with self.lock:
            if line.startswith("STATUS "):
                fields = dict(part.split("=", 1) for part in line.split()[1:] if "=" in part)
                self.oled = fields.get("oled")
                if self.last_status_at is not None:
                    self.status_gap = now - self.last_status_at
                self.last_status_at = now
            elif line.startswith("PRESS "):
                pin = line.split()[1]
                if any(p[1] == pin and now - p[0] < SAME_PRESS_SECONDS for p in self.presses):
                    return
                self.press_count += 1
                self.presses.append((now, pin, self.press_count))
                self.presses = [p for p in self.presses if now - p[0] < PRESS_MEMORY_SECONDS]

    # ---- reporting ----
    def feed(self, now=None):
        """Recent presses for the phone's button check, with ids so it reads each one once."""
        self.want(now)
        now = time.time() if now is None else now
        with self.lock:
            available = (self.last_status_at is not None
                         and now - self.last_status_at <= STALE_SECONDS)
            return {"available": available,
                    "display_answers": available and self.oled not in (None, "none"),
                    "presses": [{"id": i, "pin": pin} for t, pin, i in self.presses
                                if now - t < PRESS_MEMORY_SECONDS]}

    def describe(self, now=None):
        """One line for the model, or None when no self-checking Arduino was ever seen."""
        self.want(now)
        now = time.time() if now is None else now
        with self.lock:
            if self.last_status_at is None:
                return None
            if now - self.last_status_at > STALE_SECONDS:
                return ("Arduino self-check (USB): no report for {:.0f} s, so the Arduino is "
                        "unplugged or unpowered".format(now - self.last_status_at))
            parts = []
            if self.oled == "none" and self.status_gap is not None and self.status_gap < SLOW_SEARCH:
                parts.append("the display does NOT answer on I2C, but the bus is free, so the "
                             "display has power: its SDA or SCK wire is missing or loose")
            elif self.oled == "none" and self.status_gap is not None:
                parts.append("the display does NOT answer on I2C and holds the bus (each search "
                             "takes {:.0f} s): the display has no power (VDD or GND wire out), "
                             "or SDA and SCK are swapped".format(self.status_gap))
            elif self.oled == "none":
                parts.append("the display does NOT answer on I2C (SDA/SCL swapped or loose, "
                             "or the display has no power or ground)")
            elif self.oled:
                parts.append("the display answers on I2C at {}, so SDA, SCL, power and ground "
                             "to it are right".format(self.oled))
            recent = [p for p in self.presses if now - p[0] < PRESS_MEMORY_SECONDS]
            if recent:
                parts.append("button presses arrived on " + ", ".join(
                    "{} {:.0f} s ago".format(pin.replace("pin", "pin "), now - t) for t, pin, _ in recent[-4:]))
            else:
                parts.append("no button press in the last {:.0f} s".format(PRESS_MEMORY_SECONDS))
            return "Arduino self-check (measured on the Arduino itself, reliable): " + "; ".join(parts)
