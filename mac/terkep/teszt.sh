#!/bin/bash
# A kész csomag próbája a mini játékon: bash teszt.sh <csomag mappája> <átmeneti mappa>
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
PACK=$(cd "$1" && pwd)
mkdir -p "$2/haza mappa"
export HOME=$(cd "$2/haza mappa" && pwd)
export EURONAV_SZINT=5
GAME="$HOME/Library/Application Support/Steam/steamapps/common/Euro Truck Simulator 2"
PY=${TESZT_PYTHON:-"$PACK/program/python/bin/python3"}
fail() { echo "HIBA: $1"; cat "$HOME/EuroNav/terkep-naplo.txt" 2>/dev/null | tail -60; exit 1; }

if bash "$PACK/terkep.sh" >/dev/null; then fail "játék nélkül is lefutott"; fi
mkdir -p "$GAME" "$HOME/EuroNav/tiles"
echo regi >"$HOME/EuroNav/tiles/regi.txt"

# Hibás játékfájl: meg kell állnia, és a régi térképnek maradnia kell.
echo rossz >"$GAME/base.scs"
if bash "$PACK/terkep.sh" >"$HOME/ki.txt"; then fail "hibás játékkal is lefutott"; fi
grep -q MEGÁLLT "$HOME/ki.txt" && [ -f "$HOME/EuroNav/tiles/regi.txt" ] || fail "a régi térkép nem maradt meg"
echo "OK   hibánál megáll, a régi térkép marad"

"$PY" "$HERE/../../tools/exporter/teszt/minijatek.py" "$GAME" 9
bash "$PACK/terkep.sh" || fail "a térkép nem készült el"
grep 'nagyítás' "$HOME/EuroNav/terkep-naplo.txt"
# Nagyobb térkép, hogy a rajzolás sebessége is látszódjon (a régi térkép nélkül).
(
  export HOME="$HOME/nagy"
  mkdir -p "$HOME/jatek"
  "$PY" "$HERE/../../tools/exporter/teszt/minijatek.py" "$HOME/jatek" 1500
  EURONAV_SZINT=6 bash "$PACK/terkep.sh" "$HOME/jatek" | grep -A1 '/6'
  grep 'nagyítás' "$HOME/EuroNav/terkep-naplo.txt"
)
[ -f "$HOME"/EuroNav/tiles-regi-*/regi.txt ] || fail "nincs meg a régi térkép"
[ ! -e "$HOME/EuroNav/munka" ] || fail "ott maradt a munkamappa"
"$PY" - "$HOME/EuroNav" <<'P'
import gzip, json, pathlib, struct, sys, zipfile, zlib
base = pathlib.Path(sys.argv[1]); tiles = base / "tiles"
def check(ok, what):
    print("OK  " if ok else "HIBA", what)
    if not ok: sys.exit(1)
cities = json.loads((tiles / "Cities.json").read_text("utf-8-sig"))
check(len(cities) == 9 and cities[1]["Name"] == "Város 1" and cities[1]["LocalizedNames"].get("hu_hu") == "Magyar varos1", "városok, magyar névvel")
kinds = {o["Type"] for o in json.loads((tiles / "Overlays.json").read_text("utf-8-sig"))}
check(kinds == {"Company", "Fuel", "Garage", "Parking", "Recruitment", "Service", "TruckDealer"}, "térképikonok")
for name, magic in (("map", b"ENMP"), ("logos", b"ENLO"), ("route4", b"ENRG"), ("signs3", b"ENRS"), ("places", b"ENPL"), ("buildings", b"ENRB")):
    check(gzip.open(tiles / f"{name}.bin").read(4) == magic, f"{name}.bin")
signs = gzip.open(tiles / "signs3.bin").read()
check(5 in {signs[12 + k] for k in range(len(signs) - 12)}, "sebességmérő kamera")
info = json.loads((tiles / "TileMapInfo.json").read_text())
check(info["maxZoom"] == 5 and abs((info["x2"] - info["x1"]) - (info["y2"] - info["y1"])) < 1, "térkép kerete")
count = sum(1 for _ in (tiles / "Tiles").rglob("*.png"))
check(count == sum(4 ** z for z in range(6)), f"minden térképkép megvan ({count})")
def pixels(path):
    data = path.read_bytes(); at, body, head = 8, b"", None
    while at < len(data):
        size, kind = struct.unpack(">I4s", data[at:at + 8])
        if kind == b"IHDR": head = struct.unpack(">IIBB", data[at + 8:at + 18])
        if kind == b"IDAT": body += data[at + 8:at + 8 + size]
        at += size + 12
    return head, zlib.decompress(body)
head, _ = pixels(tiles / "Tiles/0/0/0.png")
check(head[:2] == (256, 256), "képméret")
# Az első város kereszteződésének helyén a legnagyobb nagyításon is rajz van.
side = (info["x2"] - info["x1"]) / 32
c = cities[0]
tile = tiles / "Tiles/5" / str(int((c["X"] - info["x1"]) / side)) / f'{int((c["Y"] - info["y1"]) / side)}.png'
check(len(set(pixels(tile)[1])) > 20, "a város helyén rajz van")
pack = zipfile.ZipFile(base / "EuroNav-terkep-ellenorzes.zip").namelist()
check({"RoadData.json.gz", "route4.bin", "terkep-naplo.txt"} <= {n.removeprefix("./") for n in pack}, "ellenőrző csomag")
P
