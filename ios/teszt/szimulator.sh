#!/bin/bash
# Az app próbája szimulátorban, a híd-utánzattal: bash szimulator.sh <EuroNav.app> <tiles mappa>
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
OUT=$(mktemp -d)
python3 "$HERE/hid.py" "$2" "$OUT/ejjel" >"$OUT/hid.txt" 2>&1 &
BRIDGE=$!
trap 'kill $BRIDGE 2>/dev/null || true' EXIT
DEVICE=$(xcrun simctl list devices available | grep -E 'iPhone (Air|16) \(' | tail -1 | grep -oE '[0-9A-F-]{36}')
xcrun simctl list devices available | grep "$DEVICE"
xcrun simctl boot "$DEVICE"
xcrun simctl bootstatus "$DEVICE" >/dev/null
xcrun simctl status_bar "$DEVICE" override --time 9:41 || true
xcrun simctl install "$DEVICE" "$1"
# A frissen indult virtuális gép percekig lassú lehet: megvárjuk, amíg az app a hídhoz kapcsolódik.
connected() { grep -q 'GET /telemetry' "$OUT/hid.txt"; }
for try in 1 2 3; do
  SIMCTL_CHILD_EURONAV_TESZT=1 xcrun simctl launch --console-pty --terminate-running-process "$DEVICE" com.euronav.app -host 127.0.0.1 >"$OUT/app.txt" 2>&1 &
  for _ in $(seq 1 45); do connected && break 2; sleep 2; done
  echo "$try. indítás: 90 mp alatt nem kapcsolódott"
  head -c 3000 "$OUT/app.txt"
  CRASH=$(ls -t "$HOME/Library/Logs/DiagnosticReports"/EuroNav* 2>/dev/null | head -1 || true)
  if [ -n "$CRASH" ]; then echo "HIBA: az app összeomlott"; head -c 6000 "$CRASH"; exit 1; fi
done
connected || { echo "HIBA: az app nem indult el"; exit 1; }
shot() {
  xcrun simctl io "$DEVICE" screenshot "$OUT/$1.png" >/dev/null 2>&1
  sips -Z 1400 -s format jpeg -s formatOptions 70 "$OUT/$1.png" --out "$OUT/$1.jpg" >/dev/null
  # A képek a naplóból is visszanyerhetők: a kép neve után egy base64-sor.
  echo "SHOT $1 $(base64 -i "$OUT/$1.jpg" | tr -d '\n')"
}
sleep 20; shot elso
sleep 15; shot masodik
touch "$OUT/ejjel"; sleep 20; shot ejszaka
echo "--- app"; head -c 6000 "$OUT/app.txt"
echo "--- híd"; sed -E 's/ HTTP.*" / /' "$OUT/hid.txt" | sort | uniq -c | sort -rn | head -30
xcrun simctl spawn "$DEVICE" launchctl list | grep -q com.euronav.app || { echo "HIBA: az app leállt"; exit 1; }
grep -q 'GET /telemetry' "$OUT/hid.txt" && grep -q 'ping' "$OUT/hid.txt" || { echo "HIBA: nincs élő kapcsolat"; exit 1; }
for f in TileMapInfo.json route4.bin map.bin signs3.bin; do grep -q "GET /tiles/$f.* 200" "$OUT/hid.txt" || { echo "HIBA: nem töltötte le: $f"; exit 1; }; done
echo "OK   az app fut, kapcsolódik, letölti a térképet"
