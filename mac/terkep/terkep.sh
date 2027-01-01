#!/bin/bash
# A saját térkép elkészítése a telepített ETS2-ből:  bash terkep.sh [a játék mappája]
# A játékot csak olvassa. A régi térkép addig marad a helyén, amíg az új teljesen el nem készült.
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
GAME=${1:-"$HOME/Library/Application Support/Steam/steamapps/common/Euro Truck Simulator 2"}
LEVEL=${EURONAV_SZINT:-8}
BASE="$HOME/EuroNav"
WORK="$BASE/munka"
NEW="$WORK/tiles"
RAW="$WORK/nyers"
LOG="$BASE/terkep-naplo.txt"
export LC_ALL=en_US.UTF-8

stop() { echo; echo "MEGÁLLT: $1"; echo "A mostani térkép érintetlen. Küldd el ezt a fájlt: $LOG"; exit 1; }

MONO=$(command -v mono || true)
[ -n "$MONO" ] || MONO=/Library/Frameworks/Mono.framework/Versions/Current/Commands/mono
if [ ! -x "$MONO" ]; then
  echo "Ehhez a Mono nevű ingyenes program kell. Töltsd le és telepítsd innen:"
  echo "  https://www.mono-project.com/download/stable/"
  echo "Ezután indítsd újra ezt a parancsot."
  exit 1
fi
if [ ! -f "$GAME/base.scs" ] && [ ! -f "$GAME/base_map.scs" ]; then
  echo "Nem találom a játék fájljait itt: $GAME"
  echo "Steamben: jobb gomb a játékon > Kezelés > Helyi fájlok tallózása."
  echo "Ezután indítsd újra ezt a parancsot, a végére tegyél egy szóközt, húzd ide a megnyílt mappát, és nyomj Entert."
  exit 1
fi
GAME=$(cd "$GAME" && pwd)
if pgrep -x eurotrucks2 >/dev/null; then echo "Az ETS2 még fut. Lépj ki belőle, és indítsd újra ezt a parancsot."; exit 1; fi
FREE=$(df -Pk "$HOME" | awk 'NR==2 {print int($4 / 1048576)}')
if [ "$FREE" -lt 15 ]; then echo "Kevés a hely: $FREE GB szabad, legalább 15 GB kell."; exit 1; fi

mkdir -p "$BASE"
rm -rf "$WORK"
mkdir -p "$WORK/program" "$RAW" "$NEW"
cp -R "$HERE/program/." "$WORK/program/"
# A letöltött fájlok jelölését csak a saját másolatunkról vesszük le, a rendszer védelme bekapcsolva marad.
xattr -dr com.apple.quarantine "$WORK/program" 2>/dev/null || true
# A zip nem őrzi meg, melyik fájl futtatható.
chmod -R u+rwX,u+x "$WORK/program/python/bin"
PYTHON="$WORK/program/python/bin/python3"
EXPORT="$WORK/program/export"
# Amíg ez fut, a gép ne aludjon el.
if command -v caffeinate >/dev/null; then caffeinate -i -w $$ & fi

{ date; echo "Játék: $GAME"; sw_vers 2>/dev/null || true; "$MONO" --version | head -1; ls -l "$GAME" | grep -i '\.scs$' || true; } >"$LOG" 2>&1

step() {  # step "leírás" parancs...
  local title=$1 begin=$SECONDS; shift
  echo "$title..."
  { echo; echo "=== $title"; } >>"$LOG"
  "$@" </dev/null >>"$LOG" 2>&1 || stop "$title"
  echo "   kész ($(((SECONDS - begin) / 60)) perc $(((SECONDS - begin) % 60)) mp)"
}
export_step() { (cd "$EXPORT" && "$MONO" EuroNavExport.exe "$GAME" "$@"); }
graph() { (cd "$RAW" && PYTHONIOENCODING=utf-8 PYTHONDONTWRITEBYTECODE=1 "$PYTHON" -u "$1.py"); }

echo "Térkép készítése. Közben használhatod a gépet, de a játékot most ne indítsd el."
echo
step "1/6  Térképképek rajzolása (ez a leghosszabb)" export_step --terkep="$NEW" --szint="$LEVEL"
step "2/6  Úthálózat kiolvasása" export_step --utak
step "3/6  Épületek, lámpák és kamerák kiolvasása" eval 'export_step --epuletek && export_step --lampak && export_step --kamerak'
for f in RoadData Buildings Signals Cameras; do mv "$EXPORT/$f.json.gz" "$RAW/" || stop "hiányzik: $f"; done
cp "$NEW/Cities.json" "$NEW/Overlays.json" "$WORK/program/graph/"*.py "$RAW/"
step "4/6  Útvonalhálózat építése" graph build
step "5/6  Jelzések, célpontok, épületek" eval 'graph signs && graph places && graph buildings'
step "6/6  Útvonalfájl írása" graph export
for f in route4 signs3 places buildings; do mv "$RAW/$f.bin" "$NEW/" || stop "hiányzik: $f"; done
for f in TileMapInfo.json Cities.json Overlays.json map.bin logos.bin route4.bin signs3.bin places.bin buildings.bin "Tiles/$LEVEL/0/0.png"; do
  [ -s "$NEW/$f" ] || stop "hiányzik: $f"
done
{ echo; echo "=== Méretek"; du -sh "$NEW"; ls -l "$NEW" "$RAW"; } >>"$LOG" 2>&1

# Az ellenőrzéshez egy küldhető csomag: a nyers adatok és a napló, a képek nélkül.
rm -f "$BASE/EuroNav-terkep-ellenorzes.zip"
(cd "$RAW" && zip -q "$BASE/EuroNav-terkep-ellenorzes.zip" ./*.json.gz Cities.json Overlays.json)
(cd "$NEW" && zip -q "$BASE/EuroNav-terkep-ellenorzes.zip" ./*.bin TileMapInfo.json)

OLD=
if [ -n "$(ls -A "$BASE/tiles" 2>/dev/null)" ]; then
  OLD="$BASE/tiles-regi-$(date +%Y%m%d-%H%M%S)"
  mv "$BASE/tiles" "$OLD"
else
  rm -rf "$BASE/tiles"
fi
mv "$NEW" "$BASE/tiles"
rm -rf "$WORK"
(cd "$BASE" && zip -q EuroNav-terkep-ellenorzes.zip "$(basename "$LOG")")

echo
echo "KÉSZ, az új térkép a helyén van: $BASE/tiles"
[ -z "$OLD" ] || echo "A régi térkép itt maradt: $OLD (ha az új jó, törölheted)"
if grep -q 'Could not load \(hash\|zip\) file' "$LOG"; then
  echo "FIGYELEM: néhány játékfájl nem volt olvasható, ezért a térkép hiányos lehet. Küldd el az ellenőrző csomagot."
fi
echo "A telefonon töröld az EuroNav gyorsítótárát, különben egy napig a régi képek is megjelenhetnek."
echo "Ellenőrzéshez küldd el ezt: $BASE/EuroNav-terkep-ellenorzes.zip"
