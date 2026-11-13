#!/bin/zsh
# Runs the assistant server on this network for a wireless demo, in this terminal. Ctrl-C ends it.
# Every request from another device must carry the access code, which is kept in macOS Keychain.
# The usual localhost-only background server is stopped meanwhile and started again on exit.

set -euo pipefail

readonly ROOT_DIR="/Users/goeumcha/BonusGlass"
readonly LABEL="com.goeum.bonusglass.agent-server"
readonly PLIST="$HOME/Library/LaunchAgents/$LABEL.plist"
readonly CODE_SERVICE="BonusGlass.AgentServer.AccessCode"
readonly CODE_ACCOUNT="agent-server"

if ! code=$(security find-generic-password -a "$CODE_ACCOUNT" -s "$CODE_SERVICE" -w 2>/dev/null); then
  code=$(openssl rand -hex 4)
  security add-generic-password -a "$CODE_ACCOUNT" -s "$CODE_SERVICE" -w "$code"
fi

launchctl bootout "gui/$(id -u)/$LABEL" 2>/dev/null || true
trap 'launchctl bootstrap "gui/$(id -u)" "$PLIST" 2>/dev/null || true' EXIT

address=$(ipconfig getifaddr en0 || echo "NO-WI-FI-ADDRESS")
echo "Assistant server URL: http://$address:${AGENT_SERVER_PORT:-8095}"
echo "Access code: $code"

export AGENT_SERVER_HOST=0.0.0.0
export AGENT_ACCESS_CODE="$code"
unset code
/bin/zsh "$ROOT_DIR/tools/start_agent_server.command"
