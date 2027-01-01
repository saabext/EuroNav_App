//! Kiszolgáló a helyi hálózaton: WebSocket-telemetria, a `tiles` mappa fájljai és egy JSON-pillanatkép.
//! A játék folyamatában fut, ezért a játék szálát sosem várakoztatja, és leálláskor minden szála véget ér.

use std::collections::HashMap;
use std::fs::File;
use std::io::{self, ErrorKind, Read, Write};
use std::net::{Shutdown, TcpListener, TcpStream};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Condvar, Mutex, MutexGuard, PoisonError};
use std::thread::{self, JoinHandle};
use std::time::{Duration, Instant, SystemTime};

use tungstenite::handshake::derive_accept_key;
use tungstenite::protocol::{Role, WebSocketConfig};
use tungstenite::{Message, WebSocket};

use crate::destination::{self, Save, Tracker};
use crate::telemetry::Snapshot;

const FRAME: Duration = Duration::from_millis(50);
const HEARTBEAT: Duration = Duration::from_secs(1);
const SAVE_CHECK: Duration = Duration::from_secs(2);
/// Ennyi ideig nem fogadott küldés után a telefon elérhetetlen (pl. hálózatot váltott).
const STUCK: Duration = Duration::from_secs(3);
const IDLE: Duration = Duration::from_secs(60);
const MAX_HEADER: usize = 16 * 1024;
const MAX_CONNECTIONS: usize = 64;

/// Egy elhasalt szál után is használható az adat: mindig egészben írjuk felül.
pub fn lock<T>(mutex: &Mutex<T>) -> MutexGuard<'_, T> {
    mutex.lock().unwrap_or_else(PoisonError::into_inner)
}

/// A legutóbbi üzenet; `number` minden új üzenetnél nő.
#[derive(Clone, Default)]
struct Latest {
    number: u64,
    text: Option<Arc<str>>,
}

struct Shared {
    stop: AtomicBool,
    tiles: PathBuf,
    latest: Mutex<Latest>,
    /// Új üzenetnél és leálláskor ébreszti a telefonok szálait.
    news: Condvar,
    /// A nyitott kapcsolatok, hogy leálláskor azonnal lezárhassuk őket.
    open: Mutex<HashMap<u64, TcpStream>>,
}

impl Shared {
    fn stopped(&self) -> bool {
        self.stop.load(Ordering::Relaxed)
    }

    /// Alszik, de leálláskor hamar visszatér.
    fn rest(&self, time: Duration) {
        let end = Instant::now() + time;
        while !self.stopped() {
            let left = end.saturating_duration_since(Instant::now());
            if left.is_zero() {
                break;
            }
            thread::sleep(left.min(Duration::from_millis(50)));
        }
    }
}

pub struct Server {
    shared: Arc<Shared>,
    threads: Vec<JoinHandle<()>>,
}

impl Server {
    pub fn start(port: u16, home: PathBuf, tiles: PathBuf, game: Arc<Mutex<Snapshot>>) -> Self {
        let shared = Arc::new(Shared {
            stop: AtomicBool::new(false),
            tiles,
            latest: Mutex::default(),
            news: Condvar::new(),
            open: Mutex::default(),
        });
        let save = Arc::new(Mutex::new(None::<Save>));
        let needed = Arc::new(AtomicBool::new(false));
        let mut threads = Vec::new();
        {
            let shared = Arc::clone(&shared);
            threads.push(thread::spawn(move || listen(&shared, port)));
        }
        {
            let (shared, save, needed) = (Arc::clone(&shared), Arc::clone(&save), Arc::clone(&needed));
            threads.push(thread::spawn(move || watch_saves(&shared, &home, &save, &needed)));
        }
        {
            let shared = Arc::clone(&shared);
            threads.push(thread::spawn(move || prepare(&shared, &game, &save, &needed)));
        }
        Self { shared, threads }
    }

    pub fn stop(self) {
        self.shared.stop.store(true, Ordering::Relaxed);
        self.shared.news.notify_all();
        for stream in lock(&self.shared.open).values() {
            let _ = stream.shutdown(Shutdown::Both);
        }
        for thread in self.threads {
            let _ = thread.join();
        }
    }
}

/// Másodpercenként legfeljebb hússzor üzenetet készít a játék legutóbbi képkockájából.
fn prepare(shared: &Shared, game: &Mutex<Snapshot>, save: &Mutex<Option<Save>>, needed: &AtomicBool) {
    let mut tracker = Tracker::default();
    let mut next = Instant::now();
    while !shared.stopped() {
        let frame = lock(game).clone();
        let text = frame.live.placed.then(|| {
            let need = tracker.update(&frame, SystemTime::now());
            needed.store(need, Ordering::Relaxed);
            let save = lock(save);
            let gps = save.as_ref().filter(|s| need && tracker.is_fresh(s)).and_then(|s| s.destination.as_ref());
            Arc::from(frame.message(need, gps).to_string())
        });
        if text.is_some() {
            let mut latest = lock(&shared.latest);
            latest.number += 1;
            latest.text = text;
            drop(latest);
            shared.news.notify_all();
        }
        next = (next + FRAME).max(Instant::now());
        thread::sleep(next - Instant::now().min(next));
    }
}

/// Kétmásodpercenként megnézi, van-e újabb mentés; csak akkor olvassa be, ha szükség van rá.
fn watch_saves(shared: &Shared, home: &Path, save: &Mutex<Option<Save>>, needed: &AtomicBool) {
    while !shared.stopped() {
        if needed.load(Ordering::Relaxed) {
            let previous = lock(save).clone();
            // Írás közben elkapott vagy ismeretlen formátumú mentésnél marad az előző.
            if let Ok(Some(newer)) = destination::newer_save(home, previous.as_ref()) {
                *lock(save) = Some(newer);
            }
        }
        shared.rest(SAVE_CHECK);
    }
}

fn listen(shared: &Arc<Shared>, port: u16) {
    let mut clients: Vec<JoinHandle<()>> = Vec::new();
    let mut number = 0;
    while !shared.stopped() {
        // Foglalt portnál (pl. fut még egy híd) újra próbálkozunk.
        let listener = match TcpListener::bind(("0.0.0.0", port)) {
            Ok(listener) if listener.set_nonblocking(true).is_ok() => listener,
            _ => {
                shared.rest(Duration::from_secs(2));
                continue;
            }
        };
        while !shared.stopped() {
            clients.retain(|client| !client.is_finished());
            match listener.accept() {
                Ok((stream, _)) if clients.len() < MAX_CONNECTIONS => {
                    number += 1;
                    let (shared, id) = (Arc::clone(shared), number);
                    clients.push(thread::spawn(move || serve(&shared, id, stream)));
                }
                Ok(_) => {}
                Err(e) if matches!(e.kind(), ErrorKind::WouldBlock | ErrorKind::Interrupted | ErrorKind::ConnectionAborted) => {
                    thread::sleep(Duration::from_millis(10));
                }
                Err(_) => {
                    shared.rest(Duration::from_secs(1));
                    break;
                }
            }
        }
    }
    for client in clients {
        let _ = client.join();
    }
}

fn serve(shared: &Shared, id: u64, stream: TcpStream) {
    if let Ok(copy) = stream.try_clone() {
        lock(&shared.open).insert(id, copy);
        // A leállás már lezárhatta a listában lévőket, mielőtt ez belekerült volna.
        if !shared.stopped() {
            let _ = talk(shared, stream);
        }
        if let Some(stream) = lock(&shared.open).remove(&id) {
            let _ = stream.shutdown(Shutdown::Both);
        }
    }
}

fn is_timeout(error: &io::Error) -> bool {
    matches!(error.kind(), ErrorKind::WouldBlock | ErrorKind::TimedOut | ErrorKind::Interrupted)
}

#[derive(Default)]
struct Request {
    method: String,
    path: String,
    keep_alive: bool,
    websocket_key: Option<String>,
}

/// A fejléc hossza és tartalma; `None`, ha még nem érkezett meg egészben.
fn parse(buffer: &[u8]) -> io::Result<Option<(usize, Request)>> {
    let mut headers = [httparse::EMPTY_HEADER; 64];
    let mut raw = httparse::Request::new(&mut headers);
    let length = match raw.parse(buffer).map_err(|e| io::Error::new(ErrorKind::InvalidData, e))? {
        httparse::Status::Complete(length) => length,
        httparse::Status::Partial => return Ok(None),
    };
    let mut request = Request {
        method: raw.method.unwrap_or_default().to_owned(),
        path: raw.path.unwrap_or_default().to_owned(),
        keep_alive: raw.version == Some(1),
        websocket_key: None,
    };
    let (mut upgrade, mut key) = (false, None);
    for header in raw.headers {
        let value = String::from_utf8_lossy(header.value);
        match header.name.to_ascii_lowercase().as_str() {
            "connection" if value.to_ascii_lowercase().contains("close") => request.keep_alive = false,
            "upgrade" => upgrade = value.eq_ignore_ascii_case("websocket"),
            "sec-websocket-key" => key = Some(value.trim().to_owned()),
            // Törzset nem várunk; ha mégis jön, a kapcsolat a válasz után lezárul.
            "content-length" | "transfer-encoding" if value.trim() != "0" => request.keep_alive = false,
            _ => {}
        }
    }
    request.websocket_key = key.filter(|_| upgrade);
    Ok(Some((length, request)))
}

/// Egy HTTP-kapcsolat kérései egymás után; WebSocket-kérésnél átadja a kapcsolatot.
fn talk(shared: &Shared, mut stream: TcpStream) -> io::Result<()> {
    // macOS-en a fogadott kapcsolat örökli a figyelő nem várakozó módját.
    stream.set_nonblocking(false)?;
    stream.set_nodelay(true)?;
    stream.set_read_timeout(Some(Duration::from_millis(250)))?;
    stream.set_write_timeout(Some(STUCK))?;
    let mut buffer = Vec::new();
    let mut chunk = [0; 4096];
    let mut active = Instant::now();
    while !shared.stopped() && active.elapsed() < IDLE {
        if let Some((length, request)) = parse(&buffer)? {
            buffer.drain(..length);
            if let Some(key) = &request.websocket_key {
                write!(
                    stream,
                    "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n\
                     Sec-WebSocket-Accept: {}\r\n\r\n",
                    derive_accept_key(key.as_bytes())
                )?;
                return stream_telemetry(shared, stream, buffer);
            }
            respond(shared, &mut stream, &request)?;
            if !request.keep_alive {
                return Ok(());
            }
            active = Instant::now();
            continue;
        }
        if buffer.len() > MAX_HEADER {
            return Ok(());
        }
        match stream.read(&mut chunk) {
            Ok(0) => return Ok(()),
            Ok(count) => buffer.extend_from_slice(&chunk[..count]),
            Err(e) if is_timeout(&e) => {}
            Err(e) => return Err(e),
        }
    }
    Ok(())
}

fn stream_telemetry(shared: &Shared, stream: TcpStream, early: Vec<u8>) -> io::Result<()> {
    let config = WebSocketConfig::default()
        .max_message_size(Some(64 * 1024))
        .max_frame_size(Some(64 * 1024));
    let mut socket = WebSocket::from_partially_read(stream, early, Role::Server, Some(config));
    let mut sent = 0;
    let mut sent_at = Instant::now() - HEARTBEAT;
    while !shared.stopped() {
        let latest = {
            let latest = lock(&shared.latest);
            let (latest, _) = shared
                .news
                .wait_timeout_while(latest, Duration::from_millis(200), |l| l.number == sent && !shared.stopped())
                .unwrap_or_else(PoisonError::into_inner);
            latest.clone()
        };
        let message = match latest.text {
            Some(text) if latest.number != sent => Some(text.to_string()),
            // A játék még a menüben van: életjel, hogy a telefon tudja, a híd él.
            None if sent_at.elapsed() >= HEARTBEAT => Some("{\"heartbeat\":true}".to_owned()),
            _ => None,
        };
        if let Some(message) = message {
            socket.send(Message::text(message)).map_err(io::Error::other)?;
            sent = latest.number;
            sent_at = Instant::now();
        }
        if !answer(&mut socket)? {
            return Ok(());
        }
    }
    Ok(())
}

/// Várakozás nélkül feldolgozza, ami a telefontól jött (ping, lezárás). Hamis, ha a telefon elköszönt.
fn answer(socket: &mut WebSocket<TcpStream>) -> io::Result<bool> {
    socket.get_ref().set_nonblocking(true)?;
    let open = loop {
        match socket.read() {
            Ok(Message::Close(_)) => break false,
            Ok(_) => {}
            Err(tungstenite::Error::Io(e)) if is_timeout(&e) => break true,
            Err(e) => return Err(io::Error::other(e)),
        }
    };
    socket.get_ref().set_nonblocking(false)?;
    // A könyvtár az olvasáskor sorba tett választ (pong, lezárás) itt küldi el.
    match socket.flush() {
        Ok(()) | Err(tungstenite::Error::ConnectionClosed) => Ok(open),
        Err(e) => Err(io::Error::other(e)),
    }
}

const CORS: &str = "Access-Control-Allow-Origin: *\r\n\
                    Access-Control-Allow-Methods: GET, HEAD, OPTIONS\r\n\
                    Access-Control-Allow-Headers: Content-Type, Accept\r\n";

fn head(stream: &mut TcpStream, request: &Request, status: &str, length: u64, extra: &str) -> io::Result<()> {
    let connection = if request.keep_alive { "keep-alive" } else { "close" };
    let text = format!(
        "HTTP/1.1 {status}\r\nContent-Length: {length}\r\nConnection: {connection}\r\n{CORS}{extra}\r\n"
    );
    stream.write_all(text.as_bytes())
}

fn respond(shared: &Shared, stream: &mut TcpStream, request: &Request) -> io::Result<()> {
    let body = match request.method.as_str() {
        "GET" => true,
        "HEAD" => false,
        "OPTIONS" => return head(stream, request, "204 No Content", 0, ""),
        _ => return head(stream, request, "405 Method Not Allowed", 0, "Allow: GET, HEAD, OPTIONS\r\n"),
    };
    let path = request.path.split(['?', '#']).next().unwrap_or_default();
    let Some(file) = path.strip_prefix("/tiles/") else {
        let text = lock(&shared.latest).text.clone();
        let text = text.as_deref().unwrap_or("{\"status\":\"waiting_for_ets2\"}");
        head(stream, request, "200 OK", text.len() as u64, "Content-Type: application/json; charset=utf-8\r\n")?;
        return if body { stream.write_all(text.as_bytes()) } else { Ok(()) };
    };
    // Az üres (tenger) csempék hiánya szabályos: 404.
    let Some((mut file, length, path)) = open_tile(&shared.tiles, file) else {
        return head(stream, request, "404 Not Found", 0, "");
    };
    let extension = path.extension().and_then(|e| e.to_str()).unwrap_or_default().to_ascii_lowercase();
    let (kind, age) = match extension.as_str() {
        "png" => ("image/png", 86400),
        "jpg" | "jpeg" => ("image/jpeg", 86400),
        "webp" => ("image/webp", 86400),
        "json" => ("application/json; charset=utf-8", 300),
        _ => ("application/octet-stream", 86400),
    };
    head(stream, request, "200 OK", length, &format!("Content-Type: {kind}\r\nCache-Control: public, max-age={age}\r\n"))?;
    if body {
        let copied = io::copy(&mut (&mut file).take(length), stream)?;
        if copied != length {
            // A fájl közben megrövidült: a csonka választ a kapcsolat lezárása jelzi.
            return Err(ErrorKind::UnexpectedEof.into());
        }
    }
    Ok(())
}

fn open_tile(root: &Path, url_path: &str) -> Option<(File, u64, PathBuf)> {
    let relative = decode(url_path)?;
    let root = root.canonicalize().ok()?;
    let find = |relative: &str| {
        let parts: Vec<_> = relative.split('/').filter(|part| !part.is_empty()).collect();
        if parts.is_empty() || parts.iter().any(|part| *part == ".." || part.contains(['\\', '\0'])) {
            return None;
        }
        // A feloldott útvonal a mappán belül kell maradjon, hivatkozáson át sem vezethet ki.
        let path = root.join(parts.join("/")).canonicalize().ok().filter(|path| path.starts_with(&root))?;
        let file = File::open(&path).ok()?;
        let data = file.metadata().ok().filter(|data| data.is_file())?;
        Some((file, data.len(), path))
    };
    // A képek közvetlenül a tiles mappában is lehetnek, Tiles almappa nélkül.
    find(&relative).or_else(|| find(relative.strip_prefix("Tiles/")?))
}

fn decode(text: &str) -> Option<String> {
    let mut bytes = Vec::with_capacity(text.len());
    let mut rest = text.bytes();
    while let Some(byte) = rest.next() {
        if byte == b'%' {
            let digit = |b: Option<u8>| char::from(b?).to_digit(16);
            let (high, low) = (digit(rest.next())?, digit(rest.next())?);
            bytes.push((high * 16 + low) as u8);
        } else {
            bytes.push(byte);
        }
    }
    String::from_utf8(bytes).ok()
}
