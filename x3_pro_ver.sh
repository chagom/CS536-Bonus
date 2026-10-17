#!/usr/bin/env bash
set -euo pipefail

# Part A: X3 Pro camera -> Wi-Fi -> Android Glass Viewer.
# Override these only if your setup changes.
ADB="${ADB:-${HOME}/Library/Android/sdk/platform-tools/adb}"
PROJECT_DIR="${PROJECT_DIR:-/Users/goeumcha/BonusGlass}"
GLASS_SERIAL="${GLASS_SERIAL:-A06B4A94816B563}"
PHONE_SERIAL="${PHONE_SERIAL:-ZT4228FMNW}"
ADB_PORT=5555
STREAM_PORT=8080 # The current sender hard-codes port 8080.
SENDER_PACKAGE=com.goeum.glass_sender
VIEWER_PACKAGE=com.goeum.bonusglass
SENDER_APK="$PROJECT_DIR/sender/build/outputs/apk/debug/sender-debug.apk"
VIEWER_APK="$PROJECT_DIR/app/build/outputs/apk/debug/app-debug.apk"

fail() { printf '\nERROR: %s\n' "$*" >&2; exit 1; }
require_device() {
    local state
    state="$("$ADB" -s "$1" get-state 2>/dev/null || true)"
    [[ "$state" == device ]] || fail "$2 ($1) is not ready: ${state:-not found}. Connect USB and approve USB debugging."
}
ensure_app() {
    local serial="$1" package="$2" apk="$3" label="$4" result
    result="$("$ADB" -s "$serial" shell pm path "$package" 2>/dev/null | tr -d '\r' || true)"
    if [[ "$result" == package:* ]]; then
        printf '%s is already installed; keeping its data.\n' "$label"
        return
    fi
    [[ -f "$apk" ]] || fail "$label is not installed and its APK is missing: $apk. Build the project first."
    printf '%s is missing. Installing %s ...\n' "$label" "$apk"
    "$ADB" -s "$serial" install -r "$apk" || fail "Could not install $label."
}
start_activity() {
    local serial="$1" component="$2" result
    result="$("$ADB" -s "$serial" shell am start -n "$component" 2>&1)" || fail "Could not start $component: $result"
    printf '%s\n' "$result"
    case "$result" in *Error:*|*Exception*) fail "Could not start $component." ;; esac
}

[[ -x "$ADB" ]] || fail "ADB not found: $ADB"

echo '[1/9] Checking USB devices...'
require_device "$GLASS_SERIAL" 'X3 Pro'
require_device "$PHONE_SERIAL" 'Phone'
model="$("$ADB" -s "$GLASS_SERIAL" shell getprop ro.product.model | tr -d '\r')"
[[ "$model" == ARGF20 ]] || fail "Expected X3 Pro model ARGF20; device reports '$model'. Check GLASS_SERIAL."
printf 'X3 Pro: %s (%s)\nPhone: %s\n' "$GLASS_SERIAL" "$model" "$PHONE_SERIAL"

echo '[2/9] Checking X3 Pro battery...'
battery="$("$ADB" -s "$GLASS_SERIAL" shell dumpsys battery | awk '/^[[:space:]]*level:/ {print $2; exit}' | tr -d '\r')"
if [[ "$battery" =~ ^[0-9]+$ ]]; then
    printf 'Battery: %s%%\n' "$battery"
    (( battery >= 30 )) || fail 'X3 Pro battery is below 30%; charge it before the demo.'
    (( battery >= 60 )) || echo 'WARNING: 60% or more is recommended for a longer test.'
else
    echo 'WARNING: Battery level unavailable; check it on the glasses.'
fi

echo '[3/9] Checking apps (installing only if missing)...'
ensure_app "$GLASS_SERIAL" "$SENDER_PACKAGE" "$SENDER_APK" 'Glass Camera'
ensure_app "$PHONE_SERIAL" "$VIEWER_PACKAGE" "$VIEWER_APK" 'Glass Viewer'
if ! "$ADB" -s "$GLASS_SERIAL" shell pm grant "$SENDER_PACKAGE" android.permission.CAMERA; then
    fail 'Camera permission could not be granted. Allow it on the glasses and retry.'
fi

echo '[4/9] Removing only old USB port mappings used by this demo...'
if "$ADB" -s "$GLASS_SERIAL" forward --list | awk -v s="$GLASS_SERIAL" '$1 == s && $2 == "tcp:8080" && $3 == "tcp:8080" {found=1} END {exit !found}'; then
    "$ADB" -s "$GLASS_SERIAL" forward --remove tcp:8080 || fail 'Could not remove X3 Pro demo forward.'
    echo 'Removed X3 Pro tcp:8080 -> tcp:8080 forward.'
else
    echo 'No matching X3 Pro demo forward found; other mappings were left untouched.'
fi
if "$ADB" -s "$PHONE_SERIAL" reverse --list | awk '$2 == "tcp:8080" && $3 == "tcp:8080" {found=1} END {exit !found}'; then
    "$ADB" -s "$PHONE_SERIAL" reverse --remove tcp:8080 || fail 'Could not remove phone demo reverse.'
    echo 'Removed phone tcp:8080 -> tcp:8080 reverse.'
else
    echo 'No matching phone demo reverse found; other mappings were left untouched.'
fi

echo '[5/9] Reading X3 Pro Wi-Fi address...'
glass_ip="$("$ADB" -s "$GLASS_SERIAL" shell ip -4 addr show wlan0 | awk '/inet / {split($2,a,"/"); print a[1]; exit}' | tr -d '\r')"
[[ -n "$glass_ip" ]] || fail 'X3 Pro has no Wi-Fi IPv4 address. Connect it to Wi-Fi and retry.'
printf 'X3 Pro IP: %s\n' "$glass_ip"

echo '[6/9] Testing phone-to-glasses Wi-Fi...'
if ! "$ADB" -s "$PHONE_SERIAL" shell ping -c 3 -W 2 "$glass_ip"; then
    fail 'Phone cannot reach the glasses. Check that both use a network allowing device-to-device traffic.'
fi

echo '[7/9] Preparing wireless ADB (port 5555)...'
echo 'This exposes ADB on the local network. Use only a trusted network.'
printf 'Enable wireless ADB on the X3 Pro now? [y/N] '
read -r answer
case "$answer" in y|Y|yes|YES) ;; *) fail 'Wireless ADB was not enabled.' ;; esac
"$ADB" -s "$GLASS_SERIAL" tcpip "$ADB_PORT" || fail 'Could not switch X3 Pro to wireless ADB.'
wireless_serial="${glass_ip}:${ADB_PORT}"
connected=false
for attempt in 1 2 3 4 5; do
    sleep 2
    "$ADB" connect "$wireless_serial" || true
    if [[ "$("$ADB" -s "$wireless_serial" get-state 2>/dev/null || true)" == device ]]; then
        connected=true
        break
    fi
done
[[ "$connected" == true ]] || fail "Wireless ADB did not connect to $wireless_serial. Keep USB attached and check the network/authorization."
printf 'Wireless ADB connected: %s\n' "$wireless_serial"

echo '[8/9] Restarting only the two demo apps...'
"$ADB" -s "$wireless_serial" shell am force-stop "$SENDER_PACKAGE"
start_activity "$wireless_serial" "$SENDER_PACKAGE/.MainActivity"
"$ADB" -s "$PHONE_SERIAL" shell am force-stop "$VIEWER_PACKAGE"
start_activity "$PHONE_SERIAL" "$VIEWER_PACKAGE/.MainActivity"

echo '[9/9] Ready to verify the live stream'
echo 'Check that Glass Camera says CAMERA LIVE. If not, wake/unlock the glasses and allow camera permission.'
printf 'In Glass Viewer, enter: http://%s:%s/frames\n' "$glass_ip" "$STREAM_PORT"
echo 'Tap Connect; verify the image moves and the LIVE frame count keeps increasing for at least one minute.'
echo 'You may unplug the X3 Pro USB only after wireless ADB is connected. Keep phone USB for Mac mirroring if desired.'
echo 'Wireless ADB controls the glasses on 5555; video goes directly from glasses to phone over Wi-Fi on 8080.'
echo 'This script does not verify phone playback automatically. The camera stream has no authentication; use a trusted network.'
printf 'When done, reconnect X3 Pro USB and run: "%s" -s "%s" usb\n' "$ADB" "$GLASS_SERIAL"
echo 'This returns ADB to USB mode; restarting the glasses may also disable TCP mode.'
