"""A telefon szerepét játssza: python3 teszt.py <jatek program> <bővítmény>. A 25555-ös port legyen szabad."""
import base64, hashlib, http.client, json, math, os, pathlib, re, socket, struct, subprocess, sys, tempfile, time, zlib

HERE = pathlib.Path(__file__).resolve().parent
PORT = 25555
home = pathlib.Path(tempfile.mkdtemp(prefix="euronav teszt "))
tiles = home / "EuroNav" / "tiles"


def check(ok, what):
    print("OK  " if ok else "HIBA", what, flush=True)
    if not ok:
        game.kill()
        sys.exit(1)


class Phone:
    """Saját, egyszerű WebSocket-kliens, hogy a teszt ne ugyanazt a könyvtárat használja, mint a híd."""

    def __init__(self, wait=5):
        end = time.time() + wait
        while True:
            try:
                self.s = socket.create_connection(("127.0.0.1", PORT), 3)
                break
            except OSError:
                if time.time() > end:
                    raise
                time.sleep(0.05)
        key = base64.b64encode(os.urandom(16)).decode()
        self.s.sendall(f"GET /telemetry HTTP/1.1\r\nHost: x\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                       f"Sec-WebSocket-Key: {key}\r\nSec-WebSocket-Version: 13\r\n\r\n".encode())
        answer = b""
        while not answer.endswith(b"\r\n\r\n"):
            answer += self.take(1)
        accept = base64.b64encode(hashlib.sha1((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").encode()).digest())
        assert b" 101 " in answer and accept in answer, answer

    def take(self, n):
        data = b""
        while len(data) < n:
            part = self.s.recv(n - len(data))
            if not part:
                raise EOFError
            data += part
        return data

    def frame(self):
        a, b = self.take(2)
        size = b & 127
        if size == 126:
            size, = struct.unpack(">H", self.take(2))
        return a & 15, self.take(size)

    def message(self):
        while True:
            kind, data = self.frame()
            if kind == 1:
                return json.loads(data)

    def until(self, test, what, wait=8):
        end = time.time() + wait
        while time.time() < end:
            m = self.message()
            if test(m):
                check(True, what)
                return m
        check(False, f"{what}; utolsó üzenet: {m}")

    def ping(self, text):
        mask = b"\1\2\3\4"
        self.s.sendall(bytes([0x89, 0x80 | len(text)]) + mask + bytes(c ^ mask[i % 4] for i, c in enumerate(text)))


def get(path, method="GET", link=None):
    c = link or http.client.HTTPConnection("127.0.0.1", PORT, timeout=5)
    c.request(method, path)
    r = c.getresponse()
    return r.status, r.read(), r.headers


def names(node):
    """A JSON mezőnevei, objektumonként."""
    return {k: names(v) if isinstance(v, dict) else None for k, v in node.items()}


def windows_names():
    """Ugyanez a Windows-híd forrásából."""
    source = (HERE / "../../../bridge/TelemetryPayload.cs").read_text("utf-8-sig")
    classes = {name: re.findall(r'JsonPropertyName\("(\w+)"\)\]\s*public (\w+)', body)
               for name, body in re.findall(r"class (\w+)\s*\{(.*?)\n\}", source, re.S)}
    build = lambda c: {k: build(t) if t in classes else None for k, t in classes[c]}
    return build("TelemetryFrameDto")


def save_file(x, z):
    """Mentés a játék formátumában: BSII, zlib, AES-256-CBC (openssl)."""
    u = lambda *v: struct.pack(f"<{len(v)}I", *v)
    s = lambda t: u(len(t.encode())) + t.encode()
    letters = "0123456789abcdefghijklmnopqrstuvwxyz_"
    token = lambda t: sum((letters.index(c) + 1) * 38 ** i for i, c in enumerate(t))
    ident = lambda t: bytes([len(t.split("."))]) + b"".join(struct.pack("<Q", token(p)) for p in t.split("."))
    far = lambda n: b"\xff" + struct.pack("<Q", n)
    shape = lambda n, name, fields: u(0) + b"\1" + u(n) + s(name) + b"".join(u(t) + s(f) for t, f in fields) + u(0)
    data = b"BSII" + u(3)
    data += shape(1, "economy", [(0x01, "name"), (0x02, "texts"), (0x06, "floats"), (0x3c, "stored_gps_ahead_waypoints"), (0x35, "flag")])
    data += u(1) + ident("economy") + s("árvíz") + u(2) + s("a") + s("bc") + u(3) + b"\0" * 12 + u(2) + far(10) + far(11) + b"\1"
    data += shape(2, "player", [(0x39, "selected_job"), (0x19, "place")]) + u(2) + ident("player") + far(20) + b"\0" * 32
    data += shape(3, "gps_waypoint_storage", [(0x11, "nav_node_position"), (0x31, "uid")])
    for n, px, pz in ((10, 1, 2), (11, x, z)):
        data += u(3) + far(n) + struct.pack("<3i", int(px * 256), 0, int(pz * 256)) + b"\0" * 8
    data += shape(4, "job_info", [(0x3b, "source_company"), (0x3b, "target_company"), (0x25, "distance")])
    data += u(4) + far(20) + ident("company.volatile.gnt.uppsala") + ident("company.volatile.itcc.dublin") + u(9) + u(0) + b"\0"
    key = re.search(r'FromHexString\("(\w+)"\)', (HERE / "../../../bridge/SaveReader.cs").read_text("utf-8-sig")).group(1)
    iv = os.urandom(16)
    packed = subprocess.run(["openssl", "enc", "-aes-256-cbc", "-K", key, "-iv", iv.hex()], input=zlib.compress(data),
                            stdout=subprocess.PIPE, check=True).stdout
    return b"ScsC" + b"\0" * 32 + iv + u(len(data)) + packed


(tiles / "Tiles" / "3" / "4").mkdir(parents=True)
picture = os.urandom(300_000)
(tiles / "Tiles" / "3" / "4" / "5.png").write_bytes(picture)
(tiles / "TileMapInfo.json").write_text('{"map":{}}')
(tiles / "8" / "1").mkdir(parents=True)
(tiles / "8" / "1" / "2.png").write_bytes(b"lapos")
(tiles / "ékezetes fájl.json").write_text("{}")
(home / "EuroNav" / "titok.txt").write_text("titok")
os.symlink(home / "EuroNav" / "titok.txt", tiles / "kifele.txt")

game = subprocess.Popen(sys.argv[1:3], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True,
                        env={**os.environ, "HOME": str(home)})
say = lambda line: (game.stdin.write(line + "\n"), game.stdin.flush())
check(game.stdout.readline() == "kesz\n", "a bővítmény elindul")

phone = Phone()
begin = time.time()
check([phone.message(), phone.message()] == [{"heartbeat": True}] * 2 and 0.5 < time.time() - begin < 3, "menüben életjel másodpercenként")
check(get("/")[1] == b'{"status":"waiting_for_ets2"}', "pillanatkép a menüben")

say("vezet")
m = phone.until(lambda m: m.get("gamePaused") is False, "vezetéskor élő adat")
t = m["truck"]
check((t["y"], t["z"], t["speedKmh"], t["speedLimitKmh"], t["gear"]) == (58.5, -8451.25, 72.0, 90.0, 12), "pozíció, sebesség, korlátozás")
check(math.isclose(t["heading"], -0.75 * 2 * math.pi), "irány a Windows-híd szerint")
check((t["brand"], t["model"], t["fuelCapacityLiters"], t["maxRpm"], t["fuelLiters"], t["fuelAvgConsumptionLPer100Km"], t["damagePercent"])
      == ("Škoda", 'Próba "1"', 600.0, 2100.0, 410.5, 25.0, 12.5), "kamion adatai")
check(m["driver"] == {"nextRestStopMinutes": 420, "gameTimeLabel": "08:05", "gameDay": "Thu"}, "játékidő és pihenő")
for left in (541, 540, 539, 538, 61, 0):
    say(f"piheno {left}")
    phone.until(lambda m: m["driver"]["nextRestStopMinutes"] == left, f"a hátralévő vezetési idő követi a játékot ({left} perc)")
check(m["trailer"]["attached"] and m["trailer"]["damagePercent"] == 50.0, "pótkocsi")
check(m["job"]["onJob"] is False and m["navigation"]["destinationNeeded"] is False, "nincs fuvar, nincs cél")

naps = []
for _ in range(20):
    begin = time.perf_counter()
    time.sleep(0.05)
    naps.append((time.perf_counter() - begin) * 1000)
# Túlterhelt virtuális gépen minden várakozás megnyúlik: ennyiszer lassabb a valóságosnál.
slack = max(1, sum(naps) / 20 / 50)
print(f"     a gép időzítője: 50 ms helyett átlag {sum(naps) / 20:.0f}, legrosszabb {max(naps):.0f} ms")
while time.time() * 1000 - phone.message()["timestamp"] > 100:
    pass  # a várakozás alatt felgyűlt üzenetek
frames, arrived = [], []
for _ in range(60):
    frames.append(phone.message())
    arrived.append(time.time())
stamps = [f["timestamp"] for f in frames]
gaps = [(b - a) * 1000 for a, b in zip(arrived, arrived[1:])]
rate = 59 / (arrived[-1] - arrived[0])
print(f"     {rate:.1f} üzenet/s, leghosszabb szünet {max(gaps):.0f} ms, képkocka/s a játékban legalább {len(set(stamps)) * rate / 60:.1f}")
check(18 / slack < rate < 21, f"üzenetek a gép tempójában, elvárt legalább {18 / slack:.1f}/s ({rate:.1f})")
check(abs(time.time() * 1000 - stamps[-1]) < 500 * slack, "friss időbélyeg")
check(all(b["truck"]["x"] > a["truck"]["x"] for a, b in zip(frames, frames[1:]) if b["timestamp"] > a["timestamp"]), "a pozíció halad")

phone.ping(b"euronav")
while (got := phone.frame())[0] != 10:
    pass
check(got[1] == b"euronav", "ping-válasz")

say("fuvar")
j = phone.until(lambda m: m["job"]["onJob"], "fuvar megérkezik")["job"]
check((j["cargo"], j["cargoMassTonnes"], j["cargoLoaded"], j["sourceCity"], j["destinationCity"], j["destinationCompanyId"], j["income"], j["remainingDeliveryMinutes"])
      == ("Őszibarack", 15.3, True, "Győr", "Dublin", "itcc", 19200, 715), "fuvar adatai")
say("cel 50000")
phone.until(lambda m: m["navigation"]["distanceRemainingMeters"] == 50000 and not m["navigation"]["destinationNeeded"], "fuvarnál nem kell mentés")
say("fuvar-vege")
phone.until(lambda m: not m["job"]["onJob"] and m["job"]["cargo"] == "" and m["navigation"]["destinationNeeded"]
            and m["navigation"]["destination"] is None, "fuvar vége, a cél helye még ismeretlen")

save = home / "Library/Application Support/Steam/userdata/1/227300/remote/profiles/ABC/save/autosave"
save.mkdir(parents=True)
(save / "game.sii").write_bytes(b"ScsC" + b"x" * 50)
time.sleep(2.5)
(save / "game.sii").write_bytes(save_file(-45000.5, 1234.25))
m = phone.until(lambda m: m["navigation"]["destination"], "cél a mentésből")
check(m["navigation"]["destination"] == {"x": -45000.5, "z": 1234.25, "pickupCompanyId": "gnt", "pickupCityId": "uppsala",
                                         "targetCompanyId": "itcc", "targetCityId": "dublin"}, "a cél helye és cégei")
check(names(m) == windows_names(), "pontosan a Windows-híd mezői")
os.utime(save / "game.sii", (time.time() - 100,) * 2)
time.sleep(2.5)
say("allas")
say("cel 90000")
phone.until(lambda m: m["navigation"]["distanceRemainingMeters"] == 90000 and m["navigation"]["destination"] is None, "régi mentés új célnál nem számít")

link = http.client.HTTPConnection("127.0.0.1", PORT, timeout=5)
status, body, headers = get("/tiles/Tiles/3/4/5.png", link=link)
check(status == 200 and body == picture and headers["Content-Type"] == "image/png" and headers["Cache-Control"] == "public, max-age=86400", "térképcsempe")
kept = link.sock
check(get("/tiles/TileMapInfo.json", link=link)[1] == b'{"map":{}}' and link.sock is kept, "több kérés egy kapcsolaton")
check(get("/tiles/Tiles/8/1/2.png")[1] == b"lapos", "csempék Tiles almappa nélkül")
check(get("/tiles/%C3%A9kezetes%20f%C3%A1jl.json")[0] == 200, "ékezetes fájlnév")
status, body, headers = get("/tiles/Tiles/3/4/5.png", "HEAD")
check(status == 200 and body == b"" and headers["Content-Length"] == "300000", "HEAD")
check(get("/", "OPTIONS")[0] == 204, "OPTIONS")
for bad in ("/tiles/Tiles/9/9/9.png", "/tiles/", "/tiles/Tiles", "/tiles/../titok.txt", "/tiles/%2e%2e/titok.txt", "/tiles/Tiles/..%2f../titok.txt",
            "/tiles/%2e%2e%5ctitok.txt", "/tiles//etc/passwd", "/tiles/kifele.txt", "/tiles/%zz", "/tiles/a%00b"):
    check(get(bad)[0] == 404, f"nem érhető el: {bad}")

# Egy telefon, amelyik nem olvas, nem tarthatja fel a többit.
stuck = Phone()
say("szunet")
phone.until(lambda m: m["gamePaused"], "szünet")
say("vezet")
phone.until(lambda m: not m["gamePaused"], "folytatás")

say("ujraindit")
line = game.stdout.readline()
check(float(line.split()[1]) < 1.5 * slack, f"gyors leállás nyitott kapcsolatokkal ({line.split()[1]} s)")
try:
    while True:
        phone.message()
except (EOFError, OSError):
    check(True, "leálláskor a kapcsolat lezárul")
check(game.stdout.readline() == "kesz\n" and Phone().message() == {"heartbeat": True}, "újraindulás ugyanazon a porton")
say("vege")
game.stdout.readline()
slow = float(game.stdout.readline().split()[1])
check(game.wait(5) == 0 and slow < 20 * slack, f"tiszta kilépés; a játék szálán a leghosszabb képkocka {slow} ms")
