# Útvonalhálózat

1. `tools/exporter` → `RoadData.json.gz` (a játékfájlokat olvasó gépen).
2. Egy mappába: `RoadData.json.gz`, `Cities.json`, `Overlays.json`, majd `python3 build.py` (graph.pkl) és `python3 export.py` (route4.bin).
3. A `route4.bin` a híd melletti `tiles` mappába kerül; a telefon onnan tölti le.
4. Épületek: a `tools/exporter` `--epuletek` kapcsolóval `Buildings.json.gz`-t ír, ebből `python3 buildings.py` → `buildings.bin`.
5. Jelzések: a `tools/exporter` `--lampak` kapcsolóval `Signals.json.gz`-t ír, ebből (a `Cities.json` és `graph.pkl` mellett) `python3 signs.py` → `signs3.bin`.

A `signs.py` a sebességmérő kamerákhoz a `--kamerak` kapcsolós futás `Cameras.json.gz` fájlját is olvassa.

Célpontok: `python3 places.py` (`Overlays.json`, `graph.pkl`) → `places.bin`.

Cégikonok: a `tools/exporter` `--logok` kapcsolóval a telepített cégcserélő modból írja a `logos.bin`-t (gzip, big-endian: 'ENLO', verzió, darab; név, hossz, PNG), és a térképképekről eltünteti a gyári logókat.

Éles közeli nézet: a `tools/exporter` kapcsoló nélkül a `map.bin`-t írja a `Tiles` mappába (területek, csomópontok, utak, táblák; formátum: `MapShapes.cs`).

Macen mindezt a `mac/terkep/terkep.sh` végzi el egyben; a csomagot a „Build Mac map exporter” fordítás készíti. A térképképeket is az exportáló rajzolja: `--terkep=mappa [--szint=8]` (képek, `TileMapInfo.json`, `Cities.json`, `Overlays.json`, `map.bin`, `logos.bin`). Próbához mesterséges játékmappa: `tools/exporter/teszt/minijatek.py`.
