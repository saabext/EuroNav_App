#!/bin/bash
# A Mac-híd telepítése vagy frissítése:   bash telepit.sh [a játék .app csomagja]
# Eltávolítás:                            bash telepit.sh [a játék .app csomagja] --torles
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
NAME=libeuronav_hid.dylib
REMOVE=
ARGS=()
for a in "$@"; do if [ "$a" = "--torles" ]; then REMOVE=1; else ARGS+=("$a"); fi; done
GAME=${ARGS[0]:-"$HOME/Library/Application Support/Steam/steamapps/common/Euro Truck Simulator 2/Euro Truck Simulator 2.app"}
PLUGINS="$GAME/Contents/MacOS/plugins"
TILES="$HOME/EuroNav/tiles"

if [ ! -d "$GAME/Contents/MacOS" ]; then
  echo "Nem találom a játékot itt: $GAME"
  echo "Steamben: jobb gomb a játékon > Kezelés > Helyi fájlok tallózása."
  echo "Ezután indítsd újra ezt a parancsot, a végére tegyél egy szóközt, húzd ide a játék ikonját, és nyomj Entert."
  exit 1
fi
if pgrep -x eurotrucks2 >/dev/null; then
  echo "Az ETS2 még fut. Lépj ki belőle, és indítsd újra ezt a parancsot."
  exit 1
fi
if [ -n "$REMOVE" ]; then
  rm -f "$PLUGINS/$NAME"
  echo "Kész, a híd eltávolítva. A térkép itt maradt: $TILES"
  exit 0
fi

mkdir -p "$PLUGINS" "$TILES"
rm -f "$PLUGINS/libeuronav_proba.dylib"   # a korábbi próbabővítmény már nem kell
cp "$HERE/$NAME" "$PLUGINS/$NAME"
# A letöltött fájl jelölését csak erről az egy fájlról vesszük le, a rendszer védelme bekapcsolva marad.
xattr -d com.apple.quarantine "$PLUGINS/$NAME" 2>/dev/null || true

echo "Kész, a híd telepítve. A játékkal együtt indul és áll le."
echo
if [ -f "$TILES/TileMapInfo.json" ]; then
  echo "Térkép: rendben ($TILES)"
else
  echo "Térkép: még hiányzik. A tiles mappa tartalmát ide másold: $TILES"
  echo "        (Finderben Cmd+Shift+H, majd EuroNav > tiles; a TileMapInfo.json közvetlenül ebben legyen.)"
fi
FOUND=
for i in $(ifconfig -l 2>/dev/null); do
  IP=$(ipconfig getifaddr "$i" 2>/dev/null || true)
  if [ -n "$IP" ]; then FOUND=1; echo "Az appba írandó IP-cím: $IP"; fi
done
[ -n "$FOUND" ] || echo "Most nincs hálózat. Az IP-cím: Rendszerbeállítások > Wi-Fi > Részletek."
