#!/bin/zsh
# Stores the voice service keys (Azure Speech, ElevenLabs) in this macOS user's Keychain.
# Run this yourself in Terminal. Do not paste the keys into source code, a .env file, Git,
# or a chat. Press Return on a prompt to leave that item unchanged.

set -euo pipefail

readonly ACCOUNT="agent-server"

store() {
  local service="$1" value="$2"
  /usr/bin/security add-generic-password -U -a "$ACCOUNT" -s "$service" -w "$value"
  echo "Saved in Keychain as '$service'."
}

echo "This stores voice keys in your macOS Keychain, not in this repository."
read -rs "azure_key?Azure Speech KEY 1 (hidden, Return to skip): "; echo
if [[ -n "$azure_key" ]]; then
  read -r "azure_region?Azure region, for example eastus or koreacentral: "
  store "BonusGlass.AgentServer.AzureSpeechKey" "$azure_key"
  store "BonusGlass.AgentServer.AzureSpeechRegion" "$azure_region"
fi
unset azure_key
read -rs "eleven_key?ElevenLabs API key (hidden, Return to skip): "; echo
if [[ -n "$eleven_key" ]]; then
  store "BonusGlass.AgentServer.ElevenLabs" "$eleven_key"
fi
unset eleven_key
echo "Done. Restart the assistant server to use them."
