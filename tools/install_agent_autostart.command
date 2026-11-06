#!/bin/zsh
# Installs the Keychain-backed server as this user's launchd job.
# Run it yourself once after storing the key. It does not create, read, or print a key.

set -euo pipefail

readonly ROOT_DIR="/Users/goeumcha/BonusGlass"
readonly LABEL="com.goeum.bonusglass.agent-server"
readonly SOURCE="$ROOT_DIR/tools/$LABEL.plist"
readonly TARGET="$HOME/Library/LaunchAgents/$LABEL.plist"
readonly DOMAIN="gui/$(/usr/bin/id -u)"

if [[ ! -f "$SOURCE" ]]; then
  echo "Missing launch agent template: $SOURCE" >&2
  exit 1
fi

/bin/mkdir -p "$HOME/Library/LaunchAgents" "$HOME/Library/Logs"
/bin/cp "$SOURCE" "$TARGET"
/bin/launchctl bootout "$DOMAIN/$LABEL" 2>/dev/null || true
/bin/launchctl bootstrap "$DOMAIN" "$TARGET"
echo "Installed $LABEL. It starts now and automatically after your next login."
echo "To stop it: launchctl bootout $DOMAIN/$LABEL"
