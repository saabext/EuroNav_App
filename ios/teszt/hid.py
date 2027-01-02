"""Híd-utánzat a szimulátoros próbához: python3 hid.py <tiles mappa>. A mini játék 2 városos térképén vezet kelet felé."""
import base64, hashlib, http.server, json, math, pathlib, socketserver, struct, sys, time, urllib.parse

tiles = pathlib.Path(sys.argv[1]).resolve()
started = []  # az első kapcsolódás ideje: az első képen így a sebességmérő kamera előtt jár a kamion
NIGHT = pathlib.Path(sys.argv[2])  # amíg ez a fájl létezik, a játékban éjszaka van


def frame():
    clock = "22:05" if NIGHT.exists() else "12:05"
    started or started.append(time.time())
    t = time.time() - started[0]
    speed = 12.0
    x = -2900 + (t * speed) % 2800
    return {
        "timestamp": int(time.time() * 1000), "source": "teszt", "gamePaused": False,
        "truck": {"x": x, "y": 0, "z": -2997.75, "heading": math.pi / 2, "speedKmh": speed * 3.6, "speedLimitKmh": 80,
                  "fuelLiters": 640, "fuelCapacityLiters": 1000, "fuelCapacity": 1000},
        "trailer": {"attached": True},
        "job": {"onJob": True, "cargo": "Erdészeti faanyag", "cargoMassTonnes": 15.3, "cargoLoaded": True, "sourceCity": "Város 0", "sourceCompany": "Gnt",
                "sourceCompanyId": "gnt", "destinationCity": "Város 1", "destinationCompany": "Gnt", "destinationCompanyId": "gnt",
                "income": 19200, "remainingDeliveryMinutes": 715, "cargoDamage": 0},
        "driver": {"nextRestStopMinutes": 420, "gameTimeLabel": clock, "gameDay": "Mon"},
        "navigation": {"navigationSpeedLimit": 80, "distanceRemainingMeters": max(0, -20 - x), "timeRemainingSeconds": 600, "destinationNeeded": False,
                       "destination": None},
    }


class Handler(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, text, *args):
        print(text % args, flush=True)

    def do_GET(self):
        if self.headers.get("Upgrade", "").lower() == "websocket":
            key = self.headers["Sec-WebSocket-Key"] + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
            self.send_response(101)
            self.send_header("Upgrade", "websocket")
            self.send_header("Connection", "Upgrade")
            self.send_header("Sec-WebSocket-Accept", base64.b64encode(hashlib.sha1(key.encode()).digest()).decode())
            self.end_headers()
            self.connection.settimeout(0.05)
            self.close_connection = True
            while True:
                data = json.dumps(frame()).encode()
                self.wfile.write(b"\x81\x7e" + struct.pack(">H", len(data)) + data)
                try:
                    head = self.connection.recv(2)
                    if not head:
                        return
                    body = self.connection.recv(4 + (head[1] & 127))
                    if head[0] & 15 == 9:
                        mask, body = body[:4], body[4:]
                        self.wfile.write(bytes([0x8A, len(body)]) + bytes(c ^ mask[i % 4] for i, c in enumerate(body)))
                        print("ping", flush=True)
                except TimeoutError:
                    pass
        path = tiles / urllib.parse.unquote(self.path).removeprefix("/tiles/")
        if path.is_file():
            data = path.read_bytes()
            self.send_response(200)
            self.send_header("Cache-Control", "public, max-age=86400")
        else:
            data = b""
            self.send_response(404)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)


class Server(socketserver.ThreadingMixIn, http.server.HTTPServer):
    daemon_threads = True


Server(("0.0.0.0", 25555), Handler).serve_forever()
