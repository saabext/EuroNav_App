#!/bin/bash
# Az app próbája szimulátorban, a híd-utánzattal: bash szimulator.sh <EuroNav.app> <tiles mappa>
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
OUT=$(mktemp -d)
python3 "$HERE/hid.py" "$2" >"$OUT/hid.txt" 2>&1 &
BRIDGE=$!
trap 'kill $BRIDGE 2>/dev/null || true' EXIT
DEVICE=$(xcrun simctl list devices available | grep -E 'iPhone (Air|16) \(' | tail -1 | grep -oE '[0-9A-F-]{36}')
xcrun simctl list devices available | grep "$DEVICE"
xcrun simctl boot "$DEVICE"
xcrun simctl bootstatus "$DEVICE" >/dev/null
xcrun simctl status_bar "$DEVICE" override --time 9:41 || true
xcrun simctl install "$DEVICE" "$1"
SIMCTL_CHILD_EURONAV_TESZT=1 xcrun simctl launch --console-pty --terminate-running-process "$DEVICE" com.euronav.app -host 127.0.0.1 >"$OUT/app.txt" 2>&1 &
shot() {
  xcrun simctl io "$DEVICE" screenshot "$OUT/$1.png" >/dev/null 2>&1
  sips -Z 1000 -s format jpeg -s formatOptions 55 "$OUT/$1.png" --out "$OUT/$1.jpg" >/dev/null
  # A képek a naplóból is visszanyerhetők: a kép neve után egy base64-sor.
  echo "SHOT $1 $(base64 -i "$OUT/$1.jpg" | tr -d '\n')"
}
sleep 35; shot elso
sleep 15; shot masodik
echo "--- app"; head -c 6000 "$OUT/app.txt"
echo "--- híd"; sed -E 's/ HTTP.*" / /' "$OUT/hid.txt" | sort | uniq -c | sort -rn | head -30
xcrun simctl spawn "$DEVICE" launchctl list | grep -q com.euronav.app || { echo "HIBA: az app leállt"; exit 1; }
grep -q 'GET /telemetry' "$OUT/hid.txt" && grep -q 'ping' "$OUT/hid.txt" || { echo "HIBA: nincs élő kapcsolat"; exit 1; }
for f in TileMapInfo.json route4.bin map.bin signs3.bin; do grep -q "GET /tiles/$f.* 200" "$OUT/hid.txt" || { echo "HIBA: nem töltötte le: $f"; exit 1; }; done
echo "OK   az app fut, kapcsolódik, letölti a térképet"
