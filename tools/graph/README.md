# Útvonalhálózat

1. `tools/exporter` → `RoadData.json.gz` (a játékfájlokat olvasó gépen).
2. Egy mappába: `RoadData.json.gz`, `Cities.json`, majd `python3 build.py` (graph.pkl) és `python3 export.py` (route2.bin).
3. A `route2.bin` a híd melletti `tiles` mappába kerül; a telefon onnan tölti le.
