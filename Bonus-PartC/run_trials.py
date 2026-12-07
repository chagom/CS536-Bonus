"""One field-trial condition: the phone streams for a fixed time, then its metrics, log and
run settings are saved under Bonus-PartC/raw/<condition>/.

  python3 Bonus-PartC/run_trials.py down-pal3 --network remote --runs 10 --seconds 60
"""
import argparse
import json
import os
import re
import secrets
import subprocess
import sys
import time
import urllib.request
from xml.sax.saxutils import escape

# GLASSES = "A06B4A94816B563"
GLASSES = os.environ.get("GLASSES", "A06B4A94816B563")  # GLASSES=YM00DEC8P06379 for the Air2
APP = "com.goeum.bonusglass"
ROOT = os.path.dirname(os.path.abspath(__file__))


def adb(*args, serial=None, check=False):
    cmd = ["adb"] + (["-s", serial] if serial else []) + list(args)
    return subprocess.run(cmd, capture_output=True, text=True, check=check).stdout


def say(text):   # printed only: a spoken line would reach the room through HDMI
    print(">", text, flush=True)


def glasses_plugged():
    return any(
        line.startswith(GLASSES) and line.endswith("device")
        for line in adb("devices").splitlines())


def phone_serial():
    if os.environ.get("PHONE"):
        return os.environ["PHONE"]

    # If no phone is specified in the environment, try to find one connected via USB
    for line in adb("devices").splitlines()[1:]:
        serial = line.split("\t")[0]

        if line.endswith("device") and serial != GLASSES and not serial.startswith("emulator"):
            return serial

    sys.exit("Plug the phone in by USB (and allow USB debugging).")  # this is serial connection


def glasses_ip():
    # ip -4 addr show wlan0 -> "    inet 192.168.4.31/22 brd 192.168.7.255 scope global wlan0"
    out = adb("shell", "ip", "-4", "addr", "show", "wlan0", serial=GLASSES)
    m = re.search(r"inet (\d+\.\d+\.\d+\.\d+)", out)
    return m[1] if m else None


def ssid(serial):
    # dumpsys wifi -> ... SSID: "GE", BSSID: aa:bb:cc:dd:ee:ff ... -> GE
    m = re.search(r'SSID: "?([^",]+)', adb("shell", "dumpsys", "wifi", serial=serial))
    return m[1] if m else "unknown"


def wifi_link(serial):
    """Signal, access point, band and rate the phone's Wi-Fi had at the end of the run."""
    # The mWifiInfo line of dumpsys wifi, e.g.
    #   mWifiInfo SSID: "GE", BSSID: aa:bb:cc:dd:ee:ff, ..., RSSI: -59, Link speed: 433Mbps,
    #   ..., Frequency: 5280MHz, ..., Wi-Fi standard: 11ac, ...
    # -> {"bssid": "aa:bb:cc:dd:ee:ff", "rssi_dbm": -59, "link_mbps": 433, "freq_mhz": 5280,
    #     "standard": "11ac"}
    out = adb("shell", "dumpsys", "wifi", serial=serial)
    info = re.search(r"mWifiInfo (.*)", out)
    line = info[1] if info else ""

    fields = {
        "bssid": r"BSSID: ([0-9a-f:]+)", "rssi_dbm": r"RSSI: (-?\d+)",
        "link_mbps": r"Link speed: (\d+)", "freq_mhz": r"Frequency: (\d+)",
        "standard": r"Wi-Fi standard: (\w+)"
    }
    found = {k: re.search(v, line) for k, v in fields.items()}

    # Convert the matched values to integers where possible, otherwise keep as strings
    return {
        k: (int(m[1]) if m and m[1].lstrip("-").isdigit() else m[1] if m else None)
        for k, m in found.items()
    }


def on_group(phone, name):
    # On the group the phone has an address like "inet 192.168.49.23/24" on wlan0.
    return ssid(phone) == name and "inet 192.168.49." in adb("shell", "ip", "-4", "addr", "show",
                                                             "wlan0", serial=phone)


def ask_radio(run):
    """What the tethering iPhone showed during the run: 5G, LTE or mixed."""
    labels = {"5g": "5G", "5": "5G", "lte": "LTE", "l": "LTE", "mixed": "mixed", "m": "mixed"}
    answer = ""

    while answer not in labels:
        answer = input(f"  run {run} radio [5g/lte/mixed]: ").strip().lower()

    return labels[answer]


# Campus Wi-Fi (PAL3.0) drops traffic between two devices on it, so the glasses open their own
# Wi-Fi Direct group. Android always gives the group owner 192.168.49.1.
def join_glasses_group(phone):
    name, password = "DIRECT-bg-BonusGlass", secrets.token_urlsafe(12)

    if on_group(phone, name):  # joined before: the glasses may be unplugged now
        return "192.168.49.1"

    if not glasses_plugged():
        sys.exit("Plug the glasses in once to open the Wi-Fi Direct group.")

    # Grant location permission and start the glasses' Wi-Fi Direct group
    adb("shell", "pm", "grant", "com.goeum.glass_sender", "android.permission.ACCESS_FINE_LOCATION",
        serial=GLASSES)
    adb("shell", "am", "start", "-S", "-n", "com.goeum.glass_sender/.MainActivity", "--es",
        "p2p_name", name, "--es", "p2p_pass", password, serial=GLASSES)
    time.sleep(5)

    # Retry joining the Wi-Fi Direct group up to 45 times, reconnecting every 15 attempts
    for attempt in range(45):  # the phone sometimes falls back to a saved network first
        if attempt % 15 == 0:
            adb("shell", "cmd", "wifi", "connect-network", name, "wpa2", password, serial=phone)

        if on_group(phone, name):
            return "192.168.49.1"

        time.sleep(1)

    # Twice the glasses had switched their own Wi-Fi off; check that first.
    sys.exit("The phone did not join the glasses' Wi-Fi Direct group.")


def run_uplink(args, phone):
    """Uplink runs: the phone streams a clip to tools/uplink_receiver.py on the VM (port 9082).
    VM_SSH is "user@host" for the key in VM_SSH_KEY (default ~/.ssh/bonusglass_azure); the
    access code comes from REPLAY_ACCESS_CODE. Saves run-NN.up-phone.csv/.txt, run-NN.up-vm.csv
    and run-NN.json."""
    target, code = os.environ.get("VM_SSH"), os.environ.get("REPLAY_ACCESS_CODE")

    if not target or not code:
        sys.exit("--direction up needs VM_SSH and REPLAY_ACCESS_CODE.")

    key = os.environ.get("VM_SSH_KEY", os.path.expanduser("~/.ssh/bonusglass_azure"))
    ssh = ["ssh", "-i", key, "-o", "ConnectTimeout=15", target]
    host = target.split("@")[1]
    clip = os.path.basename(args.clip)

    # The clip goes into the app's files with run-as (shell cannot write there).
    with open(os.path.join(os.path.dirname(ROOT), args.clip), "rb") as f:
        subprocess.run([
            "adb", "-s", phone, "exec-in",
            f"run-as {APP} sh -c 'mkdir -p files/uplink; cat > files/uplink/{clip}'"
        ], stdin=f, check=True)

    out_dir = os.path.join(ROOT, "raw", args.condition)
    os.makedirs(out_dir, exist_ok=True)
    first = 1 + sum(1 for name in os.listdir(out_dir) if name.endswith(".json"))

    for run in range(first, first + args.runs):
        say(f"Uplink run {run}.")
        before = set(
            subprocess.run(ssh + ["ls ~/uplink"], capture_output=True, text=True).stdout.split())
        started = time.time()
        result = subprocess.run([
            "adb", "-s", phone, "shell", "am", "instrument", "-w", "-e", "class",
            f"{APP}.UplinkTrial", "-e", "host", host, "-e", "port", "9082", "-e", "code", code,
            "-e", "seconds",
            str(args.seconds), "-e", "clip", clip,
            f"{APP}.test/androidx.test.runner.AndroidJUnitRunner"
        ], capture_output=True, text=True).stdout
        name = os.path.join(out_dir, f"run-{run:02d}")

        for remote, local in (("phone.csv", ".up-phone.csv"), ("phone.txt", ".up-phone.txt")):
            with open(name + local, "w") as f:
                f.write(
                    adb("exec-out", "run-as", APP, "cat", f"files/uplink/{remote}", serial=phone))

        time.sleep(2)
        after = subprocess.run(ssh + ["ls ~/uplink"], capture_output=True, text=True).stdout.split()
        new = sorted(set(after) - before)

        if new:
            with open(name + ".up-vm.csv", "w") as f:
                f.write(
                    subprocess.run(ssh + [f"cat ~/uplink/{new[-1]}"], capture_output=True,
                                   text=True).stdout)

        meta = {
            "condition": args.condition, "run": run, "start_unix": started, "seconds": args.seconds,
            "direction": "up", "network": args.network, "phone_ssid": ssid(phone),
            "phone_wifi": wifi_link(phone), "vm": host, "clip": clip, "ok": "OK (1 test)" in result
        }

        if args.ask_radio: meta["radio"] = ask_radio(run)

        with open(name + ".json", "w") as f:
            json.dump(meta, f, indent=1)

        print(f"  saved {name}.up-* ({'ok' if meta['ok'] else 'FAILED'}, {meta['phone_ssid']})",
              flush=True)
        time.sleep(3)

    say("All runs done.")


def run_transport(args, phone):
    """Part D: the instrumented DownlinkTrial alternates HTTP/3 (QUIC_HOST, the VM's certificate
    name, code QUIC_ACCESS_CODE) and HTTP/1.1 (VM_HOST, code REPLAY_ACCESS_CODE) runs, so both see
    the same network minutes. Saves run-NN.down-phone.csv/.txt and run-NN.json, protocol in each.
    HTTP/3 did not help (slower first packet, same stalls), so Part D changed the codec instead."""
    hosts = {
        "h3": (os.environ.get("QUIC_HOST"), os.environ.get("QUIC_ACCESS_CODE")),
        "h1": (os.environ.get("VM_HOST"), os.environ.get("REPLAY_ACCESS_CODE"))
    }

    if not all(h and c for h, c in hosts.values()):
        sys.exit("--direction transport needs QUIC_HOST, QUIC_ACCESS_CODE, VM_HOST and REPLAY_ACCESS_CODE")

    out_dir = os.path.join(ROOT, "raw", args.condition)
    os.makedirs(out_dir, exist_ok=True)
    first = 1 + sum(1 for name in os.listdir(out_dir) if name.endswith(".json"))

    for run in range(first, first + args.runs):
        protocol = "h3" if run % 2 else "h1"
        host, code = hosts[protocol]
        say(f"Run {run}, {'QUIC' if protocol == 'h3' else 'TCP'}.")
        started = time.time()
        result = subprocess.run([
            "adb", "-s", phone, "shell", "am", "instrument", "-w", "-e", "class",
            f"{APP}.DownlinkTrial", "-e", "protocol", protocol, "-e", "host", host, "-e", "code",
            code, "-e", "seconds",
            str(args.seconds), f"{APP}.test/androidx.test.runner.AndroidJUnitRunner"
        ], capture_output=True, text=True).stdout

        name = os.path.join(out_dir, f"run-{run:02d}")

        for remote, local in (("phone.csv", ".down-phone.csv"), ("phone.txt", ".down-phone.txt")):
            with open(name + local, "w") as f:
                f.write(
                    adb("exec-out", "run-as", APP, "cat", f"files/downlink/{remote}", serial=phone))

        meta = {
            "condition": args.condition, "run": run, "start_unix": started, "seconds": args.seconds,
            "direction": "transport", "protocol": protocol, "phone_ssid": ssid(phone),
            "phone_wifi": wifi_link(phone), "ok": "OK (1 test)" in result
        }

        if args.ask_radio: meta["radio"] = ask_radio(run)

        with open(name + ".json", "w") as f:
            json.dump(meta, f, indent=1)

        print(f"  saved {name}.down-* ({protocol}, {'ok' if meta['ok'] else 'FAILED'}, {meta['phone_ssid']})", flush=True)
        time.sleep(3)

    say("All runs done.")


def fetch(url, timeout=5):
    try:
        with urllib.request.urlopen(url, timeout=timeout) as reply:
            return reply.read().decode("utf-8", "replace")
    except OSError as error:
        return f"unavailable: {error}"


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("condition")  # name of the set, e.g. down-pal3
    parser.add_argument("--runs", type=int, default=10)
    parser.add_argument("--seconds", type=int, default=120)
    parser.add_argument("--network", choices=["wifi", "usb", "p2p", "remote"], default="wifi")
    parser.add_argument("--zoom", choices=["on", "off"], default="off")
    parser.add_argument("--circuit", default="led-button")
    parser.add_argument("--cv", choices=["on", "off"], default="on")
    # The iPhone kept switching between 5G and LTE by itself, so each run gets a label.
    parser.add_argument("--ask-radio", action="store_true", help="ask 5G or LTE after each run")
    parser.add_argument("--url")
    parser.add_argument("--assistant")
    parser.add_argument("--direction", choices=["down", "up", "transport"], default="down",
                        help="transport: HTTP/3 and HTTP/1.1 in turn")
    parser.add_argument("--size", help="e.g. 1920x1440, or default")
    parser.add_argument("--bitrate", help="bit/s, or default")
    parser.add_argument("--demo", choices=["on", "off"], default="off", help="faster hint ladder")
    parser.add_argument("--screen", action="store_true", help="record the phone screen")
    parser.add_argument("--home", action="store_true",
                        help="open the app's home screen; tap through setup on the phone")
    parser.add_argument("--clip", default="recordings/x3pro-controlled-01-clip060-120.h264stream")
    args = parser.parse_args()

    if args.network == "remote" and not os.environ.get("REPLAY_ACCESS_CODE"):
        import vm_env  # the VM's address and access codes, never printed
        vm_env.load()

    if args.network == "remote" and not args.url:
        args.url = os.environ.get("URL")

    phone = phone_serial()

    if args.direction == "up":
        run_uplink(args, phone)
        return

    if args.direction == "transport":
        run_transport(args, phone)
        return

    if args.network != "remote" and (args.size or args.bitrate):
        if not glasses_plugged():
            sys.exit("Plug the glasses in to change the stream size or bitrate.")

        # Read when the sender starts and kept there, so it restarts before any P2P join.
        adb("shell", "am", "start", "-S", "-n", "com.goeum.glass_sender/.MainActivity",
            *(["--es", "stream_size", args.size] if args.size else []),
            *(["--es", "stream_bitrate", args.bitrate] if args.bitrate else []), serial=GLASSES)
        time.sleep(3)

    if args.network == "usb":
        adb("forward", "tcp:8081", "tcp:8081", serial=GLASSES)
        adb("forward", "tcp:8082", "tcp:8082", serial=GLASSES)

        for port in ("8081", "8082"):
            adb("reverse", f"tcp:{port}", f"tcp:{port}", serial=phone)

        host = "127.0.0.1"
    elif args.network == "remote":
        # A fixed Azure VM, not a tunnel to the Mac: a Cloudflare Quick Tunnel delivered the
        # stream in 0.3 s bursts, which looked like stalls on every network.
        if not args.url or not os.environ.get("REPLAY_ACCESS_CODE"):
            sys.exit("--network remote needs --url and REPLAY_ACCESS_CODE.")

        host = None
    elif args.network == "p2p":
        host = join_glasses_group(phone)
    else:
        host = os.environ.get("GLASSES_IP") or glasses_ip()

        if not host:
            sys.exit("Glasses address unknown: plug the glasses in by USB or set GLASSES_IP.")

    if args.network != "remote" and glasses_plugged():
        adb("shell", "am", "start", "-n", "com.goeum.glass_sender/.MainActivity", serial=GLASSES)

    adb("forward", "tcp:8090", "tcp:8090", serial=phone)
    out_dir = os.path.join(ROOT, "raw", args.condition)
    os.makedirs(out_dir, exist_ok=True)
    first = 1 + sum(1 for name in os.listdir(out_dir) if name.endswith(".csv"))
    endpoint = args.url if args.network == "remote" else f"http://{host}:8081/h264"
    # With --home the setup screen fills its fields from here, so the real server goes in.
    code = os.environ.get("AGENT_ACCESS_CODE", "") if args.home else ""
    server = args.assistant if args.home and args.assistant else "http://127.0.0.1:9"
    prefs = (f'<map><string name="endpoint">{endpoint}</string>'
             f'<string name="assistant_server">{escape(server)}</string>'
             f'<string name="assistant_code">{escape(code)}</string></map>')

    for run in range(first, first + args.runs):
        adb("shell", "am", "force-stop", APP, serial=phone)
        subprocess.run([
            "adb", "-s", phone, "exec-in",
            f"run-as {APP} sh -c 'mkdir -p shared_prefs; cat > shared_prefs/MainActivity.xml'"
        ], input=prefs, text=True, check=False)
        demo = f'<map><boolean name="demo_on" value="{str(args.demo == "on").lower()}" /></map>'
        subprocess.run([
            "adb", "-s", phone, "exec-in",
            f"run-as {APP} sh -c 'cat > shared_prefs/assembly_demo.xml'"
        ], input=demo, text=True, check=False)
        adb("logcat", "-c", serial=phone)

        if glasses_plugged():  # adb logcat waits forever for a device that is not there
            adb("logcat", "-c", serial=GLASSES)

        say(f"Run {run}. Look at the board.")
        started = time.time()

        if args.home:
            adb("shell", "am", "start", "--activity-clear-task", "-n", f"{APP}/.ui.HomeActivity",
                serial=phone)
            say("Home screen: Start, pick the circuit, choose RayNeo X3 Pro live video.")
        else:
            adb(
                # A fresh task: otherwise Android may relaunch the last run's intent from Recents.
                "shell", "am", "start", "--activity-clear-task", "-n", f"{APP}/.MainActivity",
                "--es", "assembly.circuit_id",
                args.circuit, "--es", "assembly.input_mode", "x3_pro", "--es", "assembly.condition",
                args.condition, "--es", "assembly.auto_zoom", args.zoom, "--ez", "disable_vision",
                str(args.cv == "off").lower(),
                *(["--es", "assembly.stream_code", os.environ["REPLAY_ACCESS_CODE"]]
                  if args.network == "remote" else []),
                *(["--es", "assembly.assistant_server", args.assistant] if args.assistant else []),
                # An empty argument vanishes in adb shell and breaks am start: send only a real code.
                *(["--es", "assembly.assistant_code", os.environ["AGENT_ACCESS_CODE"]]
                  if args.assistant and os.environ.get("AGENT_ACCESS_CODE") else []), serial=phone)

        screen = subprocess.Popen([
            "adb", "-s", phone, "shell", "screenrecord", "--time-limit",
            str(min(args.seconds, 180)), "/sdcard/Movies/bg-run.mp4"
        ]) if args.screen else None
        time.sleep(args.seconds)
        name = os.path.join(out_dir, f"run-{run:02d}")

        if screen:
            try:
                screen.wait(timeout=10)
            except subprocess.TimeoutExpired:
                screen.terminate()
                time.sleep(2)

            subprocess.run(["adb", "-s", phone, "pull", "/sdcard/Movies/bg-run.mp4", name + ".mp4"],
                           capture_output=True)

        csv = fetch("http://127.0.0.1:8090/api/metrics.csv")

        with open(name + ".csv", "w") as f:
            f.write(csv)

        pid = adb("shell", "pidof", APP, serial=phone).strip()

        with open(name + ".log", "w") as f:
            f.write(
                adb("logcat", "-d", "-v", "epoch", *(["--pid", pid] if pid else []), serial=phone))

        # The app's session log (AI-app KPIs, Bonus-PartC/app_kpis.py): the newest one is this run's.
        sessions = f"/sdcard/Android/data/{APP}/files/sessions"  # readable by adb shell, not run-as
        newest = adb("shell", f"ls -t {sessions} | head -1", serial=phone).strip()

        if newest.endswith(".jsonl"):
            with open(name + ".session.jsonl", "w") as f:
                f.write(adb("exec-out", "cat", f"{sessions}/{newest}", serial=phone))

        glasses_log = adb("logcat", "-d", "-v", "epoch", "-s", "StreamStats", "StreamGap",
                          serial=GLASSES) if glasses_plugged() else ""

        if glasses_log.strip():  # sender timing (camera, encoder, queue, socket), live glasses only
            with open(name + ".glasses.log", "w") as f:
                f.write(glasses_log)

        meta = {
            "condition": args.condition, "run": run, "start_unix": started, "seconds": args.seconds,
            "network": args.network, "phone_ssid": ssid(phone), "phone_wifi": wifi_link(phone),
            "glasses_host": host or args.url, "auto_zoom": args.zoom, "stream_size": args.size
            or "as set", "stream_bitrate": args.bitrate or "as set", "demo": args.demo,
            "screen": args.screen, "cv": args.cv, "circuit": args.circuit, "phone": phone,
            "glasses_camera": fetch(f"http://{host}:8082/camera").strip() if host else
            "n/a (replay)", "rows": max(0,csv.count("\n") - 1), "assistant": args.assistant
        }

        if args.ask_radio: meta["radio"] = ask_radio(run)

        with open(name + ".json", "w") as f:
            json.dump(meta, f, indent=1)

        adb("shell", "am", "force-stop", APP, serial=phone)
        print(f"  saved {name}.csv ({meta['rows']} rows, {meta['phone_ssid']})", flush=True)

        if meta["rows"] == 0:
            say("No measurements came in. Check the glasses video.")

        time.sleep(3)

    say("All runs done.")


if __name__ == "__main__":
    main()
