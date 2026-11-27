"""Runs field trials: the phone app streams from the glasses for a fixed time, then its metrics
CSV, its log and the run's conditions are saved. No model calls (the assistant URL is dead).

  python3 Bonus-PartC/run_trials.py pal3 --runs 10 --seconds 120              # Part C
  python3 Bonus-PartC/run_trials.py pal3-zoom --zoom off --runs 3 --seconds 90   # Part D, before
  python3 Bonus-PartC/run_trials.py pal3-zoom --zoom on  --runs 3 --seconds 90   # Part D, after

The phone is on USB (adb control only). The video goes over the network named by --network:
"wifi" streams from the glasses' Wi-Fi address, "usb" through adb forward/reverse, "p2p" over a
Wi-Fi Direct group the glasses open (for networks that block device-to-device traffic), and
"remote" from --url, a replay server on a VM or behind a public URL. For "remote", REPLAY_ACCESS_CODE in
the environment is handed to the app as a launch extra; it is not saved anywhere.
Saved under Bonus-PartC/raw/<condition>/ (git-ignored).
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

GLASSES = "A06B4A94816B563"
APP = "com.goeum.bonusglass"
ROOT = os.path.dirname(os.path.abspath(__file__))


def adb(*args, serial=None, check=False):
    cmd = ["adb"] + (["-s", serial] if serial else []) + list(args)
    return subprocess.run(cmd, capture_output=True, text=True, check=check).stdout


def say(text):
    print(">", text, flush=True)
    subprocess.run(["say", "-v", "Samantha", text], check=False)


def glasses_plugged():
    return any(line.startswith(GLASSES) and line.endswith("device") for line in adb("devices").splitlines())


def phone_serial():
    if os.environ.get("PHONE"):
        return os.environ["PHONE"]
    for line in adb("devices").splitlines()[1:]:
        serial = line.split("\t")[0]
        if line.endswith("device") and serial != GLASSES and not serial.startswith("emulator"):
            return serial
    sys.exit("Plug the phone in by USB (and allow USB debugging).")


def glasses_ip():
    out = adb("shell", "ip", "-4", "addr", "show", "wlan0", serial=GLASSES)
    m = re.search(r"inet (\d+\.\d+\.\d+\.\d+)", out)
    return m[1] if m else None


def ssid(serial):
    m = re.search(r'SSID: "?([^",]+)', adb("shell", "dumpsys", "wifi", serial=serial))
    return m[1] if m else "unknown"


def join_glasses_group(phone):
    name, password = "DIRECT-bg-BonusGlass", secrets.token_urlsafe(12)
    adb("shell", "pm", "grant", "com.goeum.glass_sender", "android.permission.ACCESS_FINE_LOCATION", serial=GLASSES)
    adb("shell", "am", "start", "-S", "-n", "com.goeum.glass_sender/.MainActivity", "--es", "p2p_name", name,
        "--es", "p2p_pass", password, serial=GLASSES)
    time.sleep(5)
    for attempt in range(45):   # the phone sometimes falls back to a saved network first
        if attempt % 15 == 0:
            adb("shell", "cmd", "wifi", "connect-network", name, "wpa2", password, serial=phone)
        if ssid(phone) == name and "inet 192.168.49." in adb("shell", "ip", "-4", "addr", "show", "wlan0", serial=phone):
            return "192.168.49.1"
        time.sleep(1)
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
        subprocess.run(["adb", "-s", phone, "exec-in", f"run-as {APP} sh -c 'mkdir -p files/uplink; cat > files/uplink/{clip}'"],
                       stdin=f, check=True)
    out_dir = os.path.join(ROOT, "raw", args.condition)
    os.makedirs(out_dir, exist_ok=True)
    first = 1 + sum(1 for name in os.listdir(out_dir) if name.endswith(".json"))
    for run in range(first, first + args.runs):
        say(f"Uplink run {run}.")
        before = set(subprocess.run(ssh + ["ls ~/uplink"], capture_output=True, text=True).stdout.split())
        started = time.time()
        result = subprocess.run(["adb", "-s", phone, "shell", "am", "instrument", "-w", "-e", "class", f"{APP}.UplinkTrial",
                                 "-e", "host", host, "-e", "port", "9082", "-e", "code", code,
                                 "-e", "seconds", str(args.seconds), "-e", "clip", clip,
                                 f"{APP}.test/androidx.test.runner.AndroidJUnitRunner"],
                                capture_output=True, text=True).stdout
        name = os.path.join(out_dir, f"run-{run:02d}")
        for remote, local in (("phone.csv", ".up-phone.csv"), ("phone.txt", ".up-phone.txt")):
            with open(name + local, "w") as f:
                f.write(adb("exec-out", "run-as", APP, "cat", f"files/uplink/{remote}", serial=phone))
        time.sleep(2)
        after = subprocess.run(ssh + ["ls ~/uplink"], capture_output=True, text=True).stdout.split()
        new = sorted(set(after) - before)
        if new:
            with open(name + ".up-vm.csv", "w") as f:
                f.write(subprocess.run(ssh + [f"cat ~/uplink/{new[-1]}"], capture_output=True, text=True).stdout)
        meta = {"condition": args.condition, "run": run, "start_unix": started, "seconds": args.seconds,
                "direction": "up", "network": args.network, "phone_ssid": ssid(phone), "vm": host,
                "clip": clip, "ok": "OK (1 test)" in result}
        if args.ask_radio:
            say("What did the iPhone show?")
            answer = ""
            while answer not in ("5", "l", "m"):
                answer = input(f"  run {run}: iPhone showed 5 = 5G only, l = LTE only, m = both: ").strip().lower()
            meta["radio"] = {"5": "5G", "l": "LTE", "m": "mixed"}[answer]
        with open(name + ".json", "w") as f:
            json.dump(meta, f, indent=1)
        print(f"  saved {name}.up-* ({'ok' if meta['ok'] else 'FAILED'}, {meta['phone_ssid']})", flush=True)
        time.sleep(3)
    say("All runs done.")


def run_transport(args, phone):
    """Part D: the instrumented DownlinkTrial alternates HTTP/3 (QUIC_HOST, the VM's certificate
    name, code QUIC_ACCESS_CODE) and HTTP/1.1 (VM_HOST, code REPLAY_ACCESS_CODE) runs, so both see
    the same network minutes. Saves run-NN.down-phone.csv/.txt and run-NN.json, protocol in each."""
    hosts = {"h3": (os.environ.get("QUIC_HOST"), os.environ.get("QUIC_ACCESS_CODE")),
             "h1": (os.environ.get("VM_HOST"), os.environ.get("REPLAY_ACCESS_CODE"))}
    if not all(h and c for h, c in hosts.values()):
        sys.exit("--direction transport needs QUIC_HOST, QUIC_ACCESS_CODE, VM_HOST and REPLAY_ACCESS_CODE.")
    out_dir = os.path.join(ROOT, "raw", args.condition)
    os.makedirs(out_dir, exist_ok=True)
    first = 1 + sum(1 for name in os.listdir(out_dir) if name.endswith(".json"))
    for run in range(first, first + args.runs):
        protocol = "h3" if run % 2 else "h1"
        host, code = hosts[protocol]
        say(f"Run {run}, {'QUIC' if protocol == 'h3' else 'TCP'}.")
        started = time.time()
        result = subprocess.run(["adb", "-s", phone, "shell", "am", "instrument", "-w", "-e", "class",
                                 f"{APP}.DownlinkTrial", "-e", "protocol", protocol, "-e", "host", host,
                                 "-e", "code", code, "-e", "seconds", str(args.seconds),
                                 f"{APP}.test/androidx.test.runner.AndroidJUnitRunner"],
                                capture_output=True, text=True).stdout
        name = os.path.join(out_dir, f"run-{run:02d}")
        for remote, local in (("phone.csv", ".down-phone.csv"), ("phone.txt", ".down-phone.txt")):
            with open(name + local, "w") as f:
                f.write(adb("exec-out", "run-as", APP, "cat", f"files/downlink/{remote}", serial=phone))
        meta = {"condition": args.condition, "run": run, "start_unix": started, "seconds": args.seconds,
                "direction": "transport", "protocol": protocol, "phone_ssid": ssid(phone),
                "ok": "OK (1 test)" in result}
        if args.ask_radio:
            say("What did the iPhone show?")
            answer = ""
            while answer not in ("5", "l", "m"):
                answer = input(f"  run {run}: iPhone showed 5 = 5G only, l = LTE only, m = both: ").strip().lower()
            meta["radio"] = {"5": "5G", "l": "LTE", "m": "mixed"}[answer]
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
    parser.add_argument("condition", help="name for this set, e.g. pal3, home, usb, pal3-zoom")
    parser.add_argument("--runs", type=int, default=10)
    parser.add_argument("--seconds", type=int, default=120)
    parser.add_argument("--network", choices=["wifi", "usb", "p2p", "remote"], default="wifi")
    parser.add_argument("--zoom", choices=["on", "off"], default="off")
    parser.add_argument("--circuit", default="led-button")
    parser.add_argument("--cv", choices=["on", "off"], default="on")
    parser.add_argument("--ask-radio", action="store_true",
                        help="after each run, ask what the tethering iPhone showed (5G, LTE or both)")
    parser.add_argument("--url", help="stream URL for --network remote, e.g. https://….trycloudflare.com/h264")
    parser.add_argument("--assistant", help="assistant server URL (the VM tunnel, e.g. http://<vm>:9095); "
                        "its code comes from AGENT_ACCESS_CODE. Without it the assistant URL points nowhere.")
    parser.add_argument("--direction", choices=["down", "up", "transport"], default="down",
                        help="up: the phone sends --clip to the VM's uplink receiver (needs VM_SSH); "
                             "transport: HTTP/3 and HTTP/1.1 downlink runs in turn (no CV), for Part D")
    parser.add_argument("--clip", default="recordings/x3pro-controlled-01-clip060-120.h264stream")
    args = parser.parse_args()

    phone = phone_serial()
    if args.direction == "up":
        run_uplink(args, phone)
        return
    if args.direction == "transport":
        run_transport(args, phone)
        return
    if args.network == "usb":
        adb("forward", "tcp:8081", "tcp:8081", serial=GLASSES)
        adb("forward", "tcp:8082", "tcp:8082", serial=GLASSES)
        for port in ("8081", "8082"):
            adb("reverse", f"tcp:{port}", f"tcp:{port}", serial=phone)
        host = "127.0.0.1"
    elif args.network == "remote":
        if not args.url or not os.environ.get("REPLAY_ACCESS_CODE"):
            sys.exit("--network remote needs --url and REPLAY_ACCESS_CODE.")
        host = None
    elif args.network == "p2p":
        host = join_glasses_group(phone)
    else:
        host = os.environ.get("GLASSES_IP") or glasses_ip()
        if not host:
            sys.exit("Glasses address unknown: plug the glasses in by USB or set GLASSES_IP.")
    if args.network != "remote":
        adb("shell", "am", "start", "-n", "com.goeum.glass_sender/.MainActivity", serial=GLASSES)
    adb("forward", "tcp:8090", "tcp:8090", serial=phone)
    out_dir = os.path.join(ROOT, "raw", args.condition)
    os.makedirs(out_dir, exist_ok=True)
    first = 1 + sum(1 for name in os.listdir(out_dir) if name.endswith(".csv"))
    endpoint = args.url if args.network == "remote" else f"http://{host}:8081/h264"
    prefs = (f'<map><string name="endpoint">{endpoint}</string>'
             '<string name="assistant_server">http://127.0.0.1:9</string></map>')

    for run in range(first, first + args.runs):
        adb("shell", "am", "force-stop", APP, serial=phone)
        subprocess.run(["adb", "-s", phone, "exec-in",
                        f"run-as {APP} sh -c 'mkdir -p shared_prefs; cat > shared_prefs/MainActivity.xml'"],
                       input=prefs, text=True, check=False)
        adb("logcat", "-c", serial=phone)
        if glasses_plugged():   # adb logcat waits forever for a device that is not there
            adb("logcat", "-c", serial=GLASSES)
        say(f"Run {run}. Look at the board.")
        started = time.time()
        adb("shell", "am", "start", "-n", f"{APP}/.MainActivity", "--es", "assembly.circuit_id", args.circuit,
            "--es", "assembly.input_mode", "x3_pro", "--es", "assembly.condition", args.condition,
            "--es", "assembly.auto_zoom", args.zoom, "--ez", "disable_vision", str(args.cv == "off").lower(),
            *(["--es", "assembly.stream_code", os.environ["REPLAY_ACCESS_CODE"]] if args.network == "remote" else []),
            *(["--es", "assembly.assistant_server", args.assistant,
               "--es", "assembly.assistant_code", os.environ.get("AGENT_ACCESS_CODE", "")] if args.assistant else []),
            serial=phone)
        time.sleep(args.seconds)
        name = os.path.join(out_dir, f"run-{run:02d}")
        csv = fetch("http://127.0.0.1:8090/api/metrics.csv")
        with open(name + ".csv", "w") as f:
            f.write(csv)
        pid = adb("shell", "pidof", APP, serial=phone).strip()
        with open(name + ".log", "w") as f:
            f.write(adb("logcat", "-d", "-v", "epoch", *(["--pid", pid] if pid else []), serial=phone))
        # The app's session log (AI-app KPIs, Bonus-PartC/app_kpis.py): the newest one is this run's.
        sessions = f"/sdcard/Android/data/{APP}/files/sessions"   # readable by adb shell, not run-as
        newest = adb("shell", f"ls -t {sessions} | head -1", serial=phone).strip()
        if newest.endswith(".jsonl"):
            with open(name + ".session.jsonl", "w") as f:
                f.write(adb("exec-out", "cat", f"{sessions}/{newest}", serial=phone))
        glasses_log = adb("logcat", "-d", "-v", "epoch", "-s", "StreamStats", "StreamGap",
                          serial=GLASSES) if glasses_plugged() else ""
        if glasses_log.strip():   # sender timing (camera, encoder, queue, socket), live glasses only
            with open(name + ".glasses.log", "w") as f:
                f.write(glasses_log)
        meta = {"condition": args.condition, "run": run, "start_unix": started, "seconds": args.seconds,
                "network": args.network, "phone_ssid": ssid(phone), "glasses_host": host or args.url,
                "auto_zoom": args.zoom, "cv": args.cv, "circuit": args.circuit, "phone": phone,
                "glasses_camera": fetch(f"http://{host}:8082/camera").strip() if host else "n/a (replay)",
                "rows": max(0, csv.count("\n") - 1), "assistant": args.assistant}
        if args.ask_radio:
            say("What did the iPhone show?")
            answer = ""
            while answer not in ("5", "l", "m"):
                answer = input(f"  run {run}: iPhone showed 5 = 5G only, l = LTE only, m = both: ").strip().lower()
            meta["radio"] = {"5": "5G", "l": "LTE", "m": "mixed"}[answer]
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
