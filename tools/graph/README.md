# Útvonalhálózat

1. `tools/exporter` → `RoadData.json.gz` (a játékfájlokat olvasó gépen).
2. Egy mappába: `RoadData.json.gz`, `Cities.json`, `Overlays.json`, majd `python3 build.py` (graph.pkl) és `python3 export.py` (route3.bin).
3. A `route3.bin` a híd melletti `tiles` mappába kerül; a telefon onnan tölti le.
4. Épületek: a `tools/exporter` `--epuletek` kapcsolóval `Buildings.json.gz`-t ír, ebből `python3 buildings.py` → `buildings.bin`.
5. Jelzések: a `tools/exporter` kapcsoló nélkül `Signals.json.gz`-t ír, ebből (a `Cities.json` és `graph.pkl` mellett) `python3 signs.py` → `signs2.bin`.
