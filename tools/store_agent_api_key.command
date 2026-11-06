#!/bin/zsh
# Stores the BonusGlass-only OpenAI project key in this macOS user's Keychain.
# Run this yourself in Terminal or Finder. Do not paste the key into source code,
# a .env file, Git, or a chat.

set -euo pipefail

readonly SERVICE="BonusGlass.AgentServer.OpenAI"
readonly ACCOUNT="agent-server"

echo "This stores an API key in your macOS Keychain, not in this repository."
echo "Create a restricted BonusGlass project key with a small hard spend limit first."
read -rs "api_key?OpenAI API key: "
echo

if [[ -z "$api_key" ]]; then
  echo "No key entered; nothing was changed." >&2
  exit 1
fi

# -U updates the one Keychain item if it already exists.
/usr/bin/security add-generic-password -U -a "$ACCOUNT" -s "$SERVICE" -w "$api_key"
unset api_key
echo "Saved in Keychain as '$SERVICE'. You can now run start_agent_server.command."
