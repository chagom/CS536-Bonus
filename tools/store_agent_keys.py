"""Stores the assistant's keys in this macOS user's Keychain, not in the repository. Run it
yourself in a terminal; never paste a key into code, a .env file, Git or a chat. Press Return
to leave an item unchanged. Use a restricted project key with a small hard spend limit."""
import subprocess
from getpass import getpass

ACCOUNT = "agent-server"


def store(service, value):
    # -U updates the item if it already exists.
    subprocess.run(
        ["security", "add-generic-password", "-U", "-a", ACCOUNT, "-s", service, "-w", value],
        check=True)
    print(f"Saved in Keychain as '{service}'.")


if key := getpass("OpenAI API key (hidden, Return to skip): "):
    store("BonusGlass.AgentServer.OpenAI", key)

if key := getpass("Azure Speech key (optional, hidden, Return to skip): "):
    store("BonusGlass.AgentServer.AzureSpeechKey", key)
    store("BonusGlass.AgentServer.AzureSpeechRegion", input("Azure region, e.g. eastus: ").strip())

if key := getpass("ElevenLabs API key (optional, hidden, Return to skip): "):
    store("BonusGlass.AgentServer.ElevenLabs", key)

print("Done. Restart the assistant server to use new keys.")
