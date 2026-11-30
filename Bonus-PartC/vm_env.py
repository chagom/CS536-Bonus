"""Sets VM_HOST, QUIC_HOST, VM_SSH, URL and the access codes in os.environ, never printing
the codes. The codes live in the Keychain; the first time (VM running) they are read from the
VM through Azure, so no SSH is needed. `python3 Bonus-PartC/vm_env.py --refresh` reads them
again after a code change on the VM."""
import os
import subprocess
import sys
from pathlib import Path

GROUP, VM = "bonusglass-vm", "bonusglass-replay"
CACHE = Path(__file__).parent / "raw" / ".vm"  # host and admin, not secret
CODES = {"REPLAY_ACCESS_CODE": ".replay_code", "QUIC_ACCESS_CODE": ".quic_code"}


def run(*args):
    return subprocess.run(args, capture_output=True, text=True).stdout.strip()


def keychain(service, account="vm"):
    return run("security", "find-generic-password", "-a", account, "-s", service, "-w")


def load(refresh=False):
    if refresh or not CACHE.is_file() or not CACHE.read_text().strip():
        CACHE.parent.mkdir(parents=True, exist_ok=True)
        CACHE.write_text(" ".join(
            run("az", "vm", "show", "-d", "-g", GROUP, "-n", VM, "--query",
                "[publicIps, osProfile.adminUsername]", "-o", "tsv").split()))

    host, admin = CACHE.read_text().split()
    os.environ.update(VM_HOST=host, QUIC_HOST=host.replace(".", "-") + ".sslip.io",
                      VM_SSH=f"{admin}@{host}", URL=f"http://{host}:9081/h264")

    for var, file in CODES.items():
        service = "BonusGlass.VM." + file[1:]
        code = "" if refresh else keychain(service)

        if not code:
            out = run("az", "vm", "run-command", "invoke", "-g", GROUP, "-n", VM, "--command-id",
                      "RunShellScript", "--scripts", f"cat /home/{admin}/{file}", "--query",
                      "value[0].message", "-o", "tsv")
            lines = out.splitlines()
            code = lines[lines.index("[stdout]") + 1].strip() if "[stdout]" in lines else ""

            if code:
                run("security", "add-generic-password", "-U", "-a", "vm", "-s", service, "-w", code)

        if code: os.environ[var] = code
        else: print(f"{var}: not found (is the VM running?)")

    agent = keychain("BonusGlass.AgentServer.AccessCode", "agent-server")
    if agent: os.environ["AGENT_ACCESS_CODE"] = agent

    print(
        f"VM {host}; codes set:", *[
            name for name, var in (("replay", "REPLAY_ACCESS_CODE"), ("quic", "QUIC_ACCESS_CODE"),
                                   ("agent", "AGENT_ACCESS_CODE")) if os.environ.get(var)
        ])


if __name__ == "__main__":
    load("--refresh" in sys.argv)
