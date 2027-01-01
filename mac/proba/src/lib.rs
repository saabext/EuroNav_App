//! Próbabővítmény: kiderül vele, hogy az ETS2 a Macen betölti-e a saját bővítményünket,
//! és megkapjuk-e a telemetriát. Másodpercenként egy sort ír az `EuroNav-proba.txt` fájlba.
#![forbid(unsafe_code)]

use std::env;
use std::fs::{File, OpenOptions};
use std::io::{self, Write};
use std::path::PathBuf;
use std::time::{Duration, Instant};

use scs_sdk_plugin::sdk::{DPlacement, TelemetryApiVersion, channels, game};
use scs_sdk_plugin::{
    ChannelUpdate, Game, GameCompatibility, PluginCompatibility, PluginContext, PluginMetadata,
    PluginResult, TelemetryEvent, TelemetryEventKind, TelemetryPlugin,
};

const FILE_NAME: &str = "EuroNav-proba.txt";
/// Ennél nagyobb fájlt elölről kezdünk, hogy egy ottfelejtett próba se teleírja a lemezt.
const MAX_BYTES: u64 = 1024 * 1024;
const INTERVAL: Duration = Duration::from_secs(1);

static GAMES: [GameCompatibility; 1] =
    [GameCompatibility::new(Game::EuroTruckSimulator2, game::ets2::V1_00)];

#[derive(Default)]
struct Probe {
    file: Option<File>,
    last_line: Option<Instant>,
    paused: bool,
    speed_ms: Option<f32>,
    placement: Option<DPlacement>,
    game_minutes: Option<u32>,
}

impl Probe {
    /// A saját mappa gyökere: a Dokumentumok és az Íróasztal a játéktól engedélyt kérne.
    fn open() -> io::Result<(PathBuf, File)> {
        let home = env::var_os("HOME").ok_or(io::ErrorKind::NotFound)?;
        let path = PathBuf::from(home).join(FILE_NAME);
        let too_big = std::fs::metadata(&path).is_ok_and(|m| m.len() > MAX_BYTES);
        let mut options = OpenOptions::new();
        options.create(true);
        if too_big { options.write(true).truncate(true) } else { options.append(true) };
        let file = options.open(&path)?;
        Ok((path, file))
    }

    fn write(&mut self, line: &str) {
        // Írási hiba (pl. megtelt lemez) nem zavarhatja a játékot: a próba egyszerűen elhallgat.
        if let Some(file) = &mut self.file {
            let full = file.metadata().is_ok_and(|m| m.len() > MAX_BYTES);
            if full || writeln!(file, "{line}").is_err() {
                self.file = None;
            }
        }
    }

    fn line(&self) -> String {
        let time = self.game_minutes.map_or("--:--".into(), |m| {
            format!("{:02}:{:02}", m % 1440 / 60, m % 60)
        });
        let speed = self.speed_ms.map_or("nincs adat".into(), |v| format!("{:.1} km/h", v.abs() * 3.6));
        let place = self.placement.map_or("nincs adat".into(), |p| {
            format!(
                "x={:.1} y={:.1} z={:.1} irány={:.4}",
                p.position.x, p.position.y, p.position.z, p.orientation.heading
            )
        });
        format!("játékidő {time} | {speed} | {place}")
    }

    fn frame(&mut self) {
        if self.paused || self.last_line.is_some_and(|t| t.elapsed() < INTERVAL) {
            return;
        }
        self.last_line = Some(Instant::now());
        let line = self.line();
        self.write(&line);
    }
}

impl TelemetryPlugin for Probe {
    fn metadata(&self) -> PluginMetadata {
        PluginMetadata::new("EuroNav proba", env!("CARGO_PKG_VERSION"))
    }

    fn compatibility(&self) -> PluginCompatibility {
        PluginCompatibility::new(TelemetryApiVersion::V1_00, &GAMES)
    }

    fn initialize(&mut self, context: &mut PluginContext<'_>) -> PluginResult {
        *self = Self { paused: true, ..Self::default() };
        match Self::open() {
            Ok((path, file)) => {
                self.file = Some(file);
                context.message(format_args!("EuroNav proba: {}", path.display()));
            }
            Err(error) => context.error(format_args!("EuroNav proba: nem irhato a fajl: {error}")),
        }
        let header = format!(
            "=== EuroNav próba {} | {} | telemetria-séma {}.{} ===",
            env!("CARGO_PKG_VERSION"),
            context.game().name(),
            context.game().schema_version().major(),
            context.game().schema_version().minor(),
        );
        self.write(&header);

        context.subscribe_event(TelemetryEventKind::FrameEnd)?;
        context.subscribe_event(TelemetryEventKind::Paused)?;
        context.subscribe_event(TelemetryEventKind::Started)?;
        context.subscribe(channels::truck::SPEED)?;
        context.subscribe(channels::truck::WORLD_PLACEMENT)?;
        context.subscribe_optional(channels::common::GAME_TIME)
    }

    fn channel(&mut self, _context: &mut PluginContext<'_>, update: ChannelUpdate<'_>) {
        if update.is(channels::truck::SPEED) {
            self.speed_ms = update.value(channels::truck::SPEED);
        } else if update.is(channels::truck::WORLD_PLACEMENT) {
            self.placement = update.value(channels::truck::WORLD_PLACEMENT);
        } else if update.is(channels::common::GAME_TIME) {
            self.game_minutes = update.value(channels::common::GAME_TIME);
        }
    }

    fn event(&mut self, _context: &mut PluginContext<'_>, event: TelemetryEvent<'_>) {
        match event {
            TelemetryEvent::FrameEnd => self.frame(),
            TelemetryEvent::Paused => {
                self.paused = true;
                self.write("-- szünet --");
            }
            TelemetryEvent::Started => {
                self.paused = false;
                self.write("-- vezetés --");
            }
            _ => {}
        }
    }

    fn shutdown(&mut self, _context: &mut PluginContext<'_>) {
        self.write("=== vége ===");
        self.file = None;
    }
}

scs_sdk_plugin::export_plugin!(Probe::default());
