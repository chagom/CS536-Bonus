#!/usr/bin/env bash

set -euo pipefail

# Device and port settings. They can be overridden with environment variables.
ADB="${ADB:-$HOME/Library/Android/sdk/platform-tools/adb}"
GLASS_USB_SERIAL="${GLASS_USB_SERIAL:-YM00DEC8P06371}"
PHONE_SERIAL="${PHONE_SERIAL:-c1a1aa06}"
ADB_PORT="${ADB_PORT:-5555}"
STREAM_PORT="${STREAM_PORT:-8080}"

fail() {
    echo "ERROR: $*" >&2
    exit 1
}

require_device() {
    local serial="$1"
    local name="$2"
    local state

    state="$($ADB -s "$serial" get-state 2>/dev/null || true)"
    [[ "$state" == "device" ]] || fail "$name is not ready ($serial: ${state:-not found})."
}

[[ -x "$ADB" ]] || fail "ADB was not found at $ADB"

echo "[1/8] Checking USB devices..."
require_device "$GLASS_USB_SERIAL" "INMO Air 2"
require_device "$PHONE_SERIAL" "OnePlus"

echo "[2/8] Checking the Air 2 battery..."
battery_level="$($ADB -s "$GLASS_USB_SERIAL" shell dumpsys battery \
    | awk '/^[[:space:]]*level:/ {print $2; exit}' \
    | tr -d '\r')"

if [[ -n "$battery_level" ]]; then
    echo "Air 2 battery: ${battery_level}%"
    if (( battery_level < 30 )); then
        fail "Charge the Air 2 before starting the streaming demo."
    elif (( battery_level < 60 )); then
        echo "WARNING: 60% or more is recommended for the one-minute test."
    fi
fi

echo "[3/8] Removing old USB streaming routes..."
$ADB -s "$GLASS_USB_SERIAL" forward --remove-all || true
$ADB -s "$PHONE_SERIAL" reverse --remove-all || true

echo "[4/8] Reading the Air 2 Wi-Fi address..."
glass_ip="$($ADB -s "$GLASS_USB_SERIAL" shell ip addr show wlan0 \
    | awk '/inet / {split($2, address, "/"); print address[1]; exit}' \
    | tr -d '\r')"

[[ -n "$glass_ip" ]] || fail "The Air 2 is not connected to Wi-Fi."
echo "Air 2 Wi-Fi address: $glass_ip"

echo "[5/8] Enabling wireless ADB on port $ADB_PORT..."
$ADB -s "$GLASS_USB_SERIAL" tcpip "$ADB_PORT"

wireless_serial="${glass_ip}:${ADB_PORT}"
echo "[6/8] Connecting wireless ADB to $wireless_serial..."
sleep 2
$ADB connect "$wireless_serial"
require_device "$wireless_serial" "Air 2 wireless ADB"

echo "[7/8] Testing OnePlus-to-Air 2 Wi-Fi connectivity..."
if ! $ADB -s "$PHONE_SERIAL" shell ping -c 3 "$glass_ip"; then
    fail "The Wi-Fi network blocks communication between the OnePlus and Air 2."
fi

echo "[8/8] Starting both applications..."
$ADB -s "$wireless_serial" shell am force-stop com.goeum.glass_sender
$ADB -s "$wireless_serial" shell am start \
    -n com.goeum.glass_sender/.MainActivity >/dev/null

$ADB -s "$PHONE_SERIAL" shell am force-stop com.goeum.bonusglass
$ADB -s "$PHONE_SERIAL" shell am start \
    -n com.goeum.bonusglass/.MainActivity >/dev/null

echo
echo "Wireless setup completed."
echo "Air 2 wireless ADB: $wireless_serial"
echo "Glass Viewer endpoint: http://${glass_ip}:${STREAM_PORT}/frames"
echo "Browser test page:     http://${glass_ip}:${STREAM_PORT}/"
echo
echo "You may now unplug only the Air 2 USB cable."
echo "Keep the OnePlus connected by USB for Android Studio screen mirroring."
echo "Enter the Glass Viewer endpoint above and tap Connect."
