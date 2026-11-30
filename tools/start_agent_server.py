"""Starts the laptop-only assistant server. The OpenAI key comes from OPENAI_API_KEY if set,
else from the macOS Keychain (tools/store_agent_keys.py). With neither, it runs the dummy
backend: canned replies, no key, no network. The server binds to
127.0.0.1; the phone reaches it through `adb reverse tcp:8095 tcp:8095`."""
import os
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ACCOUNT = "agent-server"


def keychain(service):
    try:
        return subprocess.run(
            ["security", "find-generic-password", "-a", ACCOUNT, "-s", service, "-w"],
            capture_output=True, text=True).stdout.strip()
    except FileNotFoundError:  # not macOS
        return ""


env = dict(os.environ)

# The voice services are optional; the app falls back to the phone's own voice.
for name, service in {
        "OPENAI_API_KEY": "OpenAI", "AZURE_SPEECH_KEY": "AzureSpeechKey",
        "AZURE_SPEECH_REGION": "AzureSpeechRegion", "ELEVENLABS_API_KEY": "ElevenLabs"
}.items():
    if not env.get(name): env[name] = keychain("BonusGlass.AgentServer." + service)

if not env["OPENAI_API_KEY"]:
    print("No OpenAI key: running the dummy backend (canned replies, no model calls).")
    env["MODEL_BACKEND"] = "dummy"

# Safe defaults, not secrets; set them in the terminal to override.
for name, value in {
        "MODEL_BACKEND": "openai", "OPENAI_TEXT_MODEL": "gpt-6-luna",
        "OPENAI_VISION_MODEL": "gpt-6-luna"
}.items():
    env.setdefault(name, value)

os.chdir(ROOT)
os.execve(sys.executable, [sys.executable, "-B", "agent_server/server.py"], env)
