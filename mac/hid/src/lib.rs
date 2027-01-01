//! EuroNav híd Macre. Az ETS2 bővítményként tölti be, ezért a játékkal együtt indul és áll le.
//! Ugyanazt szolgálja ki, mint a Windows-híd: élő telemetria WebSocketen és a `tiles` mappa HTTP-n.
#![forbid(unsafe_code)]
#![recursion_limit = "512"]

mod destination;
mod save;
mod server;
mod telemetry;

use std::env;
use std::path::PathBuf;
use std::sync::{Arc, Mutex};
use std::time::SystemTime;

use scs_sdk_plugin::sdk::{TelemetryApiVersion, TrailerIndex, channels, configuration, game};
use scs_sdk_plugin::{
    ChannelUpdate, Game, GameCompatibility, PluginCompatibility, PluginContext, PluginMetadata,
    PluginResult, TelemetryEvent, TelemetryEventKind, TelemetryPlugin,
};

use server::Server;
use telemetry::{Live, Snapshot};

const PORT: u16 = 25555;

static GAMES: [GameCompatibility; 1] =
    [GameCompatibility::new(Game::EuroTruckSimulator2, game::ets2::V1_14)];

#[derive(Default)]
struct Bridge {
    now: Snapshot,
    /// A játék itt adja át a kész képkockát a kiszolgáló szálainak.
    shared: Arc<Mutex<Snapshot>>,
    server: Option<Server>,
}

impl Bridge {
    fn publish(&mut self) {
        self.now.taken = Some(SystemTime::now());
        let mut shared = server::lock(&self.shared);
        shared.taken = self.now.taken;
        shared.live = self.now.live;
    }

    fn publish_all(&mut self) {
        self.now.taken = Some(SystemTime::now());
        server::lock(&self.shared).clone_from(&self.now);
    }
}

/// Egy helyen sorolja fel, melyik csatorna melyik mezőbe kerül.
macro_rules! channels {
    ($($field:ident <- $module:ident :: $name:ident),* $(,)?) => {
        fn subscribe(context: &mut PluginContext<'_>) -> PluginResult {
            $(context.subscribe_optional(channels::$module::$name)?;)*
            Ok(())
        }

        fn store(live: &mut Live, update: ChannelUpdate<'_>) {
            $(if let Some(value) = update.value(channels::$module::$name) {
                live.$field = value;
                return;
            })*
        }
    };
}

channels! {
    placement <- truck::WORLD_PLACEMENT,
    speed <- truck::SPEED,
    game_minutes <- common::GAME_TIME,
    rest_minutes <- common::NEXT_REST_STOP,
    speed_limit <- truck::NAVIGATION_SPEED_LIMIT,
    route_meters <- truck::NAVIGATION_DISTANCE,
    route_seconds <- truck::NAVIGATION_TIME,
    rpm <- truck::ENGINE_RPM,
    gear <- truck::DISPLAYED_GEAR,
    cruise_control <- truck::CRUISE_CONTROL,
    fuel <- truck::FUEL,
    fuel_consumption <- truck::FUEL_AVERAGE_CONSUMPTION,
    fuel_range <- truck::FUEL_RANGE,
    adblue <- truck::ADBLUE,
    air_pressure <- truck::BRAKE_AIR_PRESSURE,
    oil_temperature <- truck::OIL_TEMPERATURE,
    oil_pressure <- truck::OIL_PRESSURE,
    water_temperature <- truck::WATER_TEMPERATURE,
    battery_voltage <- truck::BATTERY_VOLTAGE,
    odometer <- truck::ODOMETER,
    retarder <- truck::RETARDER_LEVEL,
    parking_brake <- truck::PARKING_BRAKE,
    motor_brake <- truck::MOTOR_BRAKE,
    blinker_left <- truck::LBLINKER,
    blinker_right <- truck::RBLINKER,
    low_beam <- truck::LIGHT_LOW_BEAM,
    high_beam <- truck::LIGHT_HIGH_BEAM,
    hazard <- truck::HAZARD_WARNING,
    wear_engine <- truck::WEAR_ENGINE,
    wear_transmission <- truck::WEAR_TRANSMISSION,
    wear_cabin <- truck::WEAR_CABIN,
    wear_chassis <- truck::WEAR_CHASSIS,
    wear_wheels <- truck::WEAR_WHEELS,
    fuel_warning <- truck::FUEL_WARNING,
    adblue_warning <- truck::ADBLUE_WARNING,
    air_pressure_warning <- truck::BRAKE_AIR_PRESSURE_WARNING,
    air_pressure_emergency <- truck::BRAKE_AIR_PRESSURE_EMERGENCY,
    oil_pressure_warning <- truck::OIL_PRESSURE_WARNING,
    water_temperature_warning <- truck::WATER_TEMPERATURE_WARNING,
    battery_voltage_warning <- truck::BATTERY_VOLTAGE_WARNING,
    job_cargo_damage <- job::CARGO_DAMAGE,
}

fn subscribe_trailer(context: &mut PluginContext<'_>) -> PluginResult {
    let first = TrailerIndex::ZERO;
    context.subscribe_trailer_optional(channels::trailer::CONNECTED, first)?;
    context.subscribe_trailer_optional(channels::trailer::CARGO_DAMAGE, first)?;
    context.subscribe_trailer_optional(channels::trailer::WEAR_CHASSIS, first)?;
    context.subscribe_trailer_optional(channels::trailer::WEAR_WHEELS, first)?;
    context.subscribe_trailer_optional(channels::trailer::WEAR_BODY, first)
}

fn store_trailer(live: &mut Live, update: ChannelUpdate<'_>) {
    if let Some(value) = update.value(channels::trailer::CONNECTED) {
        live.trailer_attached = value;
    } else if let Some(value) = update.value(channels::trailer::CARGO_DAMAGE) {
        live.trailer_cargo_damage = value;
    } else if let Some(value) = update.value(channels::trailer::WEAR_CHASSIS) {
        live.trailer_chassis = value;
    } else if let Some(value) = update.value(channels::trailer::WEAR_WHEELS) {
        live.trailer_wheels = value;
    } else if let Some(value) = update.value(channels::trailer::WEAR_BODY) {
        live.trailer_body = value;
    }
}

impl TelemetryPlugin for Bridge {
    fn metadata(&self) -> PluginMetadata {
        PluginMetadata::new("EuroNav hid", env!("CARGO_PKG_VERSION"))
    }

    fn compatibility(&self) -> PluginCompatibility {
        PluginCompatibility::new(TelemetryApiVersion::V1_01, &GAMES)
    }

    fn initialize(&mut self, context: &mut PluginContext<'_>) -> PluginResult {
        self.now = Snapshot::default();
        self.now.live.paused = true;
        self.shared = Arc::default();

        context.subscribe_event(TelemetryEventKind::FrameEnd)?;
        context.subscribe_event(TelemetryEventKind::Paused)?;
        context.subscribe_event(TelemetryEventKind::Started)?;
        context.subscribe_event(TelemetryEventKind::Configuration)?;
        subscribe(context)?;
        subscribe_trailer(context)?;

        let home = PathBuf::from(env::var_os("HOME").unwrap_or_default());
        let tiles = home.join("EuroNav").join("tiles");
        context.message(format_args!("EuroNav: port {PORT}, map folder {}", tiles.display()));
        self.server = Some(Server::start(PORT, home, tiles, Arc::clone(&self.shared)));
        Ok(())
    }

    fn channel(&mut self, _context: &mut PluginContext<'_>, update: ChannelUpdate<'_>) {
        if update.trailer_index().is_some() {
            store_trailer(&mut self.now.live, update);
            return;
        }
        if update.is(channels::truck::WORLD_PLACEMENT) {
            self.now.live.placed = true;
        }
        store(&mut self.now.live, update);
    }

    fn event(&mut self, _context: &mut PluginContext<'_>, event: TelemetryEvent<'_>) {
        match event {
            TelemetryEvent::FrameEnd => self.publish(),
            TelemetryEvent::Paused => {
                self.now.live.paused = true;
                self.publish();
            }
            TelemetryEvent::Started => {
                self.now.live.paused = false;
                self.publish();
            }
            TelemetryEvent::Configuration(change) => {
                if change.is(configuration::ids::TRUCK) {
                    self.now.truck.read(change);
                } else if change.is(configuration::ids::JOB) {
                    self.now.job.read(change);
                } else {
                    return;
                }
                self.publish_all();
            }
            _ => {}
        }
    }

    fn shutdown(&mut self, _context: &mut PluginContext<'_>) {
        // A játék ezután eltávolíthatja a bővítményt a memóriából: egy szál sem futhat tovább.
        if let Some(server) = self.server.take() {
            server.stop();
        }
    }
}

scs_sdk_plugin::export_plugin!(Bridge::default());
