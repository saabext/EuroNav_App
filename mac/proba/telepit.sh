#!/bin/bash
# A próbabővítmény telepítése:   bash telepit.sh [a játék .app csomagja]
# Eltávolítás:                   bash telepit.sh [a játék .app csomagja] --torles
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
NAME=libeuronav_proba.dylib
REMOVE=
ARGS=()
for a in "$@"; do if [ "$a" = "--torles" ]; then REMOVE=1; else ARGS+=("$a"); fi; done
GAME=${ARGS[0]:-"$HOME/Library/Application Support/Steam/steamapps/common/Euro Truck Simulator 2/Euro Truck Simulator 2.app"}
BIN="$GAME/Contents/MacOS"

if [ ! -d "$BIN" ]; then
  echo "Nem találom a játékot itt: $GAME"
  echo "Steamben: jobb gomb a játékon > Kezelés > Helyi fájlok tallózása."
  echo "Ezután írd be: bash telepit.sh, tegyél utána egy szóközt, húzd ide a játék ikonját, és nyomj Entert."
  exit 1
fi
if pgrep -x eurotrucks2 >/dev/null; then
  echo "Az ETS2 még fut. Lépj ki belőle, és indítsd újra ezt a parancsot."
  exit 1
fi
if [ -n "$REMOVE" ]; then
  rm -f "$BIN/plugins/$NAME"
  echo "Kész, a próbabővítmény eltávolítva."
  exit 0
fi
mkdir -p "$BIN/plugins"
cp "$HERE/$NAME" "$BIN/plugins/$NAME"
# A letöltött fájl jelölését csak erről az egy fájlról vesszük le, a rendszer védelme bekapcsolva marad.
xattr -d com.apple.quarantine "$BIN/plugins/$NAME" 2>/dev/null || true
echo "Kész. Indítsd el az ETS2-t, vezess egy percet, majd lépj ki."
echo "Az eredmény: $HOME/EuroNav-proba.txt"
