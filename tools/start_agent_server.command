#!/bin/zsh
# Starts the laptop-only BonusGlass LLM server with a key read from macOS Keychain.
# This file contains no key. It binds only to 127.0.0.1; the phone reaches it through adb reverse.

set -euo pipefail

readonly ROOT_DIR="/Users/goeumcha/BonusGlass"
readonly SERVICE="BonusGlass.AgentServer.OpenAI"
readonly ACCOUNT="agent-server"

if [[ ! -f "$ROOT_DIR/agent_server/server.py" ]]; then
  echo "BonusGlass was not found at $ROOT_DIR" >&2
  exit 1
fi

if ! api_key=$(/usr/bin/security find-generic-password -a "$ACCOUNT" -s "$SERVICE" -w 2>/dev/null); then
  echo "No Keychain key found. Run tools/store_agent_api_key.command yourself first." >&2
  exit 1
fi

export OPENAI_API_KEY="$api_key"
unset api_key
# Optional voice services; the app falls back to the phone's own voice without them.
voice_key() { /usr/bin/security find-generic-password -a "$ACCOUNT" -s "$1" -w 2>/dev/null || true; }
export AZURE_SPEECH_KEY="$(voice_key BonusGlass.AgentServer.AzureSpeechKey)"
export AZURE_SPEECH_REGION="$(voice_key BonusGlass.AgentServer.AzureSpeechRegion)"
export ELEVENLABS_API_KEY="$(voice_key BonusGlass.AgentServer.ElevenLabs)"
export MODEL_BACKEND="${MODEL_BACKEND:-openai}"
# These are safe defaults, not secrets. Override them in this terminal if needed.
export OPENAI_TEXT_MODEL="${OPENAI_TEXT_MODEL:-gpt-6-luna}"
export OPENAI_VISION_MODEL="${OPENAI_VISION_MODEL:-gpt-6-luna}"

cd "$ROOT_DIR"
exec /usr/bin/env python3 -B agent_server/server.py
