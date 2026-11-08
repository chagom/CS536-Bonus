// Copy this file to secrets.h (which git ignores) and fill it in. Without secrets.h the game
// still runs; the wiring self-check then goes out over USB only.
#define WIFI_SSID "your network name"
#define WIFI_PASS "your network password"
// The laptop running agent_server/server.py. Leave empty to broadcast on the local network.
// tools/wifi_check.py prints the laptop's current address.
#define LAPTOP_HOST ""
#define LAPTOP_PORT 8097
