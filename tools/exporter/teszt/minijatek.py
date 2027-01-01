"""Apró, mesterséges ETS2-mappa az exportáló és az útvonalkészítő próbájához: python3 minijatek.py <mappa> [városok száma].
Városonként egy kereszteződés-elem céggel, garázzsal, kúttal, szervizzel, parkolóval; köztük kétirányú utak, egy komp és
egy sebességmérő kamera. A formátumok a ts-map és a SectorReader olvasói szerintiek."""
import math, pathlib, random, struct, sys, zipfile

CH = "0123456789abcdefghijklmnopqrstuvwxyz_"
token = lambda t: sum((CH.index(c) + 1) * 38 ** i for i, c in enumerate(t))
p = struct.pack
files = {}


def sii(name, body):
    files[name] = ("SiiNunit\n{\n" + body + "\n}\n").encode()


def icon(path, color):
    files[path + ".mat"] = f'effect : "ui" {{\n\ttexture : "texture" {{\n\t\tsource : "{path.split("/")[-1]}.tobj"\n\t}}\n}}\n'.encode()
    files[path + ".tobj"] = b"\0" * 0x30 + ("/" + path + ".dds").encode()
    head = bytearray(128)
    struct.pack_into("<4sIIII", head, 0, b"DDS ", 124, 0x100F, 32, 32)
    struct.pack_into("<IIIIIIII", head, 0x4C, 32, 0x41, 0, 32, 0xFF0000, 0xFF00, 0xFF, 0xFF000000)
    files[path + ".dds"] = bytes(head) + p("<I", color) * 1024


def turn(r):
    """Kvaternió a játék tárolási sorrendjében; r: a ts-map szerinti irány (0 észak, pi/2 kelet)."""
    return math.cos(r / 2), 0.0, -math.sin(r / 2), 0.0


def prefab():
    """Kelet-nyugati, 40 m hosszú elem két sávívvel, fölötte telephely a kiszolgálópontokkal."""
    east, west = (math.sqrt(.5), 0, -math.sqrt(.5), 0), (math.sqrt(.5), 0, math.sqrt(.5), 0)
    nodes = b""
    for x, go_in, go_out in ((-20, 0, 1), (20, 1, 0)):
        nodes += b"\0" * 16 + p("<6f", x, 0, 0, 1 if x < 0 else -1, 0, 0) + p("<8i", go_in, *[-1] * 7) + p("<8i", go_out, *[-1] * 7)
    curves = b""
    for a, b, z, q in ((-20, 20, 2.25, east), (20, -20, -2.25, west)):
        curves += (b"\0" * 8 + p("<II", 0, 0) + p("<6f", a, 0, z, b, 0, z) + p("<8f", *q, *q) + p("<f", 40) + p("<8i", *[-1] * 8)
                   + p("<iiiQI", 0, 0, -1, 0, 0))
    spots = [(3, 0), (4, 4), (7, 8), (13, 12), (15, 16), (16, 20)]  # kút, szerviz, kereskedő, cég, garázs, közvetítő
    spawns = b"".join(p("<7fII", -10 + x, 0, -30 if kind != 3 else -90, 1, 0, 0, 0, kind, 0) for kind, x in spots)
    points = b""
    for i, (x, z, lanes, near) in enumerate([(-20, 0, 1, [1]), (20, 0, 1, [0]), (-30, -60, 13, [3, 5]), (30, -60, 13, [4, 2]),
                                             (30, -10, 13, [5, 3]), (-30, -10, 13, [2, 4])]):
        points += p("<BBBBbB2x", 0, lanes, 2, 0, 0, 0) + p("<3f", x, 0, z) + p("<6i", *(near + [-1] * (6 - len(near)))) + p("<I", len(near))
    trigger = p("<IQ", 1, token("hud_parking")) + b"\0" * 16 + p("<3f", -8, 0, -50) + b"\0" * 8
    parts = [nodes, curves, b"", b"", spawns, b"", b"", b"", points, trigger, b"", b""]
    head = 48 + 4 * len(parts)
    offsets, at = [], head
    for part in parts:
        offsets.append(at)
        at += len(part)
    return p("<12I", 0x18, 2, 2, 0, 0, len(spots), 0, 0, 6, 1, 0, 0) + p(f"<{len(parts)}I", *offsets) + b"".join(parts)


def build(folder, cities):
    random.seed(1)
    side = math.ceil(math.sqrt(cities))
    places = [((i % side) * 3000 - side * 1500, (i // side) * 3000 - side * 1500) for i in range(cities)]
    names = [f"varos{i}" for i in range(cities)]
    sii("def/city.base.sii", "\n".join(f'@include "city/{n}.sui"' for n in names))
    for i, n in enumerate(names):
        files[f"def/city/{n}.sui"] = (f'city_data : city.{n} {{\n\tcity_name: "Város {i}"\n\tcity_name_localized: "@@{n}@@"\n'
                                      f'\tcountry: {"poland" if i % 2 else "ireland"}\n}}\n').encode()
    sii("def/country.base.sii", '@include "country/poland.sui"\n@include "country/ireland.sui"')
    for i, n in enumerate(("poland", "ireland"), 1):
        files[f"def/country/{n}.sui"] = (f'country_data : country.data.{n} {{\n\tcountry_id: {i}\n\tname: "{n.title()}"\n'
                                         f'\tcountry_code: "{n[:2]}"\n\tpos: (0, 0, 0)\n}}\n').encode()
    sii("locale/hu_hu/local.sii", "localization_db : .loc {\n" + "".join(f'\tkey[]: "{n}"\n\tval[]: "Magyar {n}"\n' for n in names) + "}")
    sii("def/world/road_look.template.sii", 'road_look : road.minta {\n\tname: "minta"\n\tlanes_left[]: traffic_lane.road.local\n'
                                            '\tlanes_right[]: traffic_lane.road.local\n\troad_offset: 0\n}')
    sii("def/world/prefab.baseline.sii", 'prefab_model : prefab.minta {\n\tprefab_desc: "/prefab/cross/minta.ppd"\n\tcategory: "x"\n}')
    files["prefab/cross/minta.ppd"] = prefab()
    sii("def/world/sign.baseline.sii", 'sign_model : sign.kamera {\n\tsign_name: "k"\n\tmodel_desc: "/model/speedcamera/speed_camera.pmd"\n}')
    sii("def/world/model.baseline.sii", 'model_def : model.haz {\n\tmodel_desc: "/model/building/house_01.pmd"\n}')
    files["model/building/house_01.pmg"] = b"\x15gmP" + b"\0" * 28 + p("<10f", 0, 5, 0, 20, -8, 0, -6, 8, 10, 6)
    sii("def/world/semaphore_profile.sii", 'tr_sem_prof : tr_sem_prof.minta {\n\ttype[0]: traffic_light\n}')
    sii("def/ferry/connection/a.b.sii", "ferry_connection : conn.kikotoa.kikotob {\n\tprice: 1\n\ttime: 1\n\tdistance: 1\n}")
    for name, color in (("gas_ico", 0xFFFF0000), ("service_ico", 0xFF00FF00), ("dealer_ico", 0xFF0000FF), ("garage_large_ico", 0xFFFFFF00),
                        ("recruitment_ico", 0xFFFF00FF), ("parking_ico", 0xFF00FFFF)):
        icon("material/ui/map/" + name, color)
    icon("material/ui/company/small/gnt", 0xFF123456)

    uid = iter(range(0x1000, 1 << 40))
    nodes, items = [], []

    def node(x, z, r):
        u = next(uid)
        nodes.append(p("<Q3i4fQQI", u, round(x * 256), 0, round(z * 256), *turn(r), 0, 0, 0))
        return u

    def item(kind, x, z, body):
        u = next(uid)
        items.append(p("<IQ3f", kind, u, x, 0, z) + b"\0" * 28 + body)
        return u

    def road(a, b, x, z):
        item(3, x, z, b"\0" * 9 + p("<Q", token("minta")) + b"\0" * 0xB4 + p("<QQI", a, b, 0))

    for i, (x, z) in enumerate(places):
        r = math.pi / 2
        west, east = node(x - 20, z, r), node(x + 20, z, r)
        block = item(4, x, z, b"\0" * 5 + p("<QQI", token("minta"), 0, 0) + p("<IQQ", 2, west, east) + p("<IQ", 0, 0) + b"\0" * 2 + b"\0" * 24 + b"\0" * 8)
        item(6, x, z, b"\0" * 5 + p("<QQQQI", token(names[i]), block, token("gnt"), west, 0))
        item(12, x, z, b"\0" * 5 + p("<QffQ", token(names[i]), 100, 100, west))
        item(5, x, z + 60, b"\0" * 5 + p("<QQQI", token("haz"), 0, 0, 0) + p("<Q", node(x, z + 60, 0)) + p("<3f", 1, 1, 1) + b"\0" * 16)
        # út a sor következő városáig, 300 m-es darabokban; a sorok végén visszakanyarodik a következő sorba
        last = i % side == side - 1 or i == cities - 1
        goal = None if last else (x + 3000 - 20, z)
        before, bx = east, x + 20
        for k in range(1, 10 if goal else 4):
            nx = bx + 300
            n = node(nx, z, r)
            road(before, n, (bx + nx) / 2, z)
            before, bx = n, nx
        places_next = (i + 1, before) if goal else None
        if places_next:
            links.append((before, bx, i + 1, z))
        first = i % side == 0
        if first:
            n = node(x - 320, z, r)
            road(n, west, x - 170, z)
        wests.append(west)
        if i == 0:
            item(36, x + 500, z + 6, b"\0" * 5 + p("<QQ", token("kamera"), node(x + 500, z + 6, r)) + b"\0" * 16 + b"\0" + p("<Q", 0))
    for before, bx, k, z in links:
        road(before, wests[k], bx + 100, z)
    data = p("<I12x", 904) + p("<I", len(items)) + b"".join(items) + p("<I", len(nodes)) + b"".join(nodes) + p("<I", 0)
    files["map/europe.mbd"] = b"\0" * 16
    files["map/europe/sec+0000+0000.base"] = data

    folder = pathlib.Path(folder)
    folder.mkdir(parents=True, exist_ok=True)
    folders = {"/".join(n.split("/")[:k]) for n in files for k in range(1, n.count("/") + 1)}
    with zipfile.ZipFile(folder / "base.scs", "w", zipfile.ZIP_DEFLATED) as z:
        for name in sorted(folders):
            z.writestr(name + "/", b"", zipfile.ZIP_STORED)  # az olvasó a 0 méretről ismeri fel a mappát
        for name, content in files.items():
            z.writestr(name, content)
    print(f"{cities} város, {len(items)} elem, {len(nodes)} csomópont")


links, wests = [], []
build(sys.argv[1], int(sys.argv[2]) if len(sys.argv) > 2 else 9)
