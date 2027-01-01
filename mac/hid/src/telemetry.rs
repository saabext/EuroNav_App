//! A játék állapota és a belőle készülő üzenet. A mezők neve és mértékegysége ugyanaz,
//! mint a Windows-hídban (`bridge/TelemetryPayload.cs`, `bridge/ScsSharedMemoryReader.cs`).

use std::f64::consts::TAU;
use std::time::{SystemTime, UNIX_EPOCH};

use scs_sdk_plugin::ConfigurationEvent;
use scs_sdk_plugin::sdk::DPlacement;
use scs_sdk_plugin::sdk::configuration::attributes;
use serde_json::{Value, json};

use crate::save::SavedDestination;

/// Képkockánként változó adatok, az SDK mértékegységeiben.
#[derive(Clone, Copy, Default)]
pub struct Live {
    pub paused: bool,
    /// Igaz, ha már érkezett valódi pozíció; a főmenüben még nincs.
    pub placed: bool,
    pub placement: DPlacement,
    pub speed: f32,
    pub game_minutes: u32,
    pub rest_minutes: i32,
    pub speed_limit: f32,
    pub route_meters: f32,
    pub route_seconds: f32,
    pub rpm: f32,
    pub gear: i32,
    pub cruise_control: f32,
    pub fuel: f32,
    pub fuel_consumption: f32,
    pub fuel_range: f32,
    pub adblue: f32,
    pub air_pressure: f32,
    pub oil_temperature: f32,
    pub oil_pressure: f32,
    pub water_temperature: f32,
    pub battery_voltage: f32,
    pub odometer: f32,
    pub retarder: u32,
    pub parking_brake: bool,
    pub motor_brake: bool,
    pub blinker_left: bool,
    pub blinker_right: bool,
    pub low_beam: bool,
    pub high_beam: bool,
    pub hazard: bool,
    pub wear_engine: f32,
    pub wear_transmission: f32,
    pub wear_cabin: f32,
    pub wear_chassis: f32,
    pub wear_wheels: f32,
    pub fuel_warning: bool,
    pub adblue_warning: bool,
    pub air_pressure_warning: bool,
    pub air_pressure_emergency: bool,
    pub oil_pressure_warning: bool,
    pub water_temperature_warning: bool,
    pub battery_voltage_warning: bool,
    pub job_cargo_damage: f32,
    pub trailer_attached: bool,
    pub trailer_cargo_damage: f32,
    pub trailer_chassis: f32,
    pub trailer_wheels: f32,
    pub trailer_body: f32,
}

#[derive(Clone, Default)]
pub struct Truck {
    brand: String,
    name: String,
    fuel_capacity: f32,
    adblue_capacity: f32,
    max_rpm: f32,
}

impl Truck {
    pub fn read(&mut self, event: ConfigurationEvent<'_>) {
        *self = Self {
            brand: event.string_owned(attributes::BRAND).unwrap_or_default(),
            name: event.string_owned(attributes::NAME).unwrap_or_default(),
            fuel_capacity: event.get(attributes::FUEL_CAPACITY).unwrap_or_default(),
            adblue_capacity: event.get(attributes::ADBLUE_CAPACITY).unwrap_or_default(),
            max_rpm: event.get(attributes::RPM_LIMIT).unwrap_or_default(),
        };
    }
}

#[derive(Clone, Default)]
pub struct Job {
    active: bool,
    cargo: String,
    cargo_mass: f32,
    cargo_loaded: bool,
    source_city: String,
    source_company: String,
    source_company_id: String,
    destination_city: String,
    destination_company: String,
    destination_company_id: String,
    income: u64,
    deadline: u32,
}

impl Job {
    /// A fuvar végén üres esemény jön, ettől minden mező alaphelyzetbe áll.
    pub fn read(&mut self, event: ConfigurationEvent<'_>) {
        let text = |attribute| event.string_owned(attribute).map(|t| t.trim().to_owned()).unwrap_or_default();
        *self = Self {
            active: event.has_attributes(),
            cargo: text(attributes::CARGO),
            cargo_mass: event.get(attributes::CARGO_MASS).unwrap_or_default(),
            cargo_loaded: event.get(attributes::IS_CARGO_LOADED).unwrap_or_default(),
            source_city: text(attributes::SOURCE_CITY),
            source_company: text(attributes::SOURCE_COMPANY),
            source_company_id: text(attributes::SOURCE_COMPANY_ID),
            destination_city: text(attributes::DESTINATION_CITY),
            destination_company: text(attributes::DESTINATION_COMPANY),
            destination_company_id: text(attributes::DESTINATION_COMPANY_ID),
            income: event.get(attributes::INCOME).unwrap_or_default(),
            deadline: event.get(attributes::DELIVERY_TIME).unwrap_or_default(),
        };
    }
}

/// Egy pillanatkép. Az időbélyeg a mérésé, nem a küldésé: a telefon ebből simítja a mozgást.
#[derive(Clone, Default)]
pub struct Snapshot {
    pub taken: Option<SystemTime>,
    pub live: Live,
    pub truck: Truck,
    pub job: Job,
}

/// Véges szám; a JSON nem ismer végtelent és NaN-t.
fn n(value: f32) -> f64 {
    if value.is_finite() { f64::from(value) } else { 0.0 }
}

fn share(value: f32) -> f64 {
    n(value).clamp(0.0, 1.0)
}

fn round1(value: f64) -> f64 {
    (value * 10.0).round() / 10.0
}

fn or(text: &str, fallback: &str) -> String {
    if text.is_empty() { fallback.to_owned() } else { text.to_owned() }
}

impl Snapshot {
    pub fn route_meters(&self) -> f64 {
        n(self.live.route_meters).max(0.0)
    }

    pub fn speed_kmh(&self) -> f64 {
        n(self.live.speed).abs() * 3.6
    }

    /// Van-e a telemetriában fuvarcél.
    pub fn has_job_destination(&self) -> bool {
        !self.job.destination_city.is_empty()
    }

    /// `needed`: a játékban van cél, de a telemetria nem mondja meg, hol.
    pub fn message(&self, needed: bool, gps: Option<&SavedDestination>) -> Value {
        let Self { live, truck, job, .. } = self;
        let timestamp = self
            .taken
            .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
            .map_or(0, |d| d.as_millis() as u64);
        let wear = [live.wear_engine, live.wear_transmission, live.wear_cabin, live.wear_chassis, live.wear_wheels]
            .map(share);
        let worst = |parts: &[f64]| round1(parts.iter().copied().fold(0.0, f64::max) * 100.0);
        let trailer = [live.trailer_chassis, live.trailer_body, live.trailer_wheels, live.trailer_cargo_damage]
            .map(|part| if live.trailer_attached { share(part) } else { 0.0 });
        let limit = if live.speed_limit > 0.0 { round1(n(live.speed_limit) * 3.6) } else { 0.0 };
        let on_job = job.active || self.has_job_destination();
        let remaining = if on_job { job.deadline.saturating_sub(live.game_minutes) } else { 0 };
        let days = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"];
        let minutes = live.game_minutes;
        let position = live.placement.position;
        let route_seconds = n(live.route_seconds).max(0.0);

        json!({
            "timestamp": timestamp,
            "source": "lan-websocket",
            "gamePaused": live.paused,
            "truck": {
                "x": position.x,
                "y": position.y,
                "z": position.z,
                "heading": -n(live.placement.orientation.heading) * TAU,
                "speedKmh": self.speed_kmh(),
                "speedLimitKmh": if limit > 0.0 { limit } else { 80.0 },
                "rpm": n(live.rpm),
                "maxRpm": if truck.max_rpm > 500.0 { n(truck.max_rpm) } else { 2500.0 },
                "gear": live.gear,
                "cruiseControlKmh": n(live.cruise_control).max(0.0) * 3.6,
                "fuelLiters": n(live.fuel),
                "fuelCapacityLiters": if truck.fuel_capacity > 50.0 { n(truck.fuel_capacity) } else { 800.0 },
                "fuelAvgConsumptionLPer100Km":
                    if live.fuel_consumption > 0.0 { n(live.fuel_consumption) * 100.0 } else { 32.0 },
                "fuelRangeKm": n(live.fuel_range).max(0.0),
                "adblueLiters": n(live.adblue),
                "adblueCapacityLiters": if truck.adblue_capacity > 5.0 { n(truck.adblue_capacity) } else { 90.0 },
                "airPressurePsi": n(live.air_pressure),
                "oilTempC": n(live.oil_temperature),
                "oilPressurePsi": n(live.oil_pressure),
                "waterTempC": n(live.water_temperature),
                "batteryVoltage": n(live.battery_voltage),
                "odometerKm": n(live.odometer),
                "retarderLevel": live.retarder,
                "parkingBrake": live.parking_brake,
                "engineBrake": live.motor_brake,
                "blinkerLeft": live.blinker_left,
                "blinkerRight": live.blinker_right,
                "lightsLowBeam": live.low_beam,
                "lightsHighBeam": live.high_beam,
                "lightsHazard": live.hazard,
                "brand": or(&truck.brand, "Scania"),
                "model": or(&truck.name, "Truck"),
                "damagePercent": worst(&wear),
                "wear": {
                    "engine": wear[0],
                    "transmission": wear[1],
                    "cabin": wear[2],
                    "chassis": wear[3],
                    "wheels": wear[4],
                },
                "warnings": {
                    "fuelWarning": live.fuel_warning,
                    "adblueWarning": live.adblue_warning,
                    "airPressureWarning": live.air_pressure_warning,
                    "airPressureEmergency": live.air_pressure_emergency,
                    "oilPressureWarning": live.oil_pressure_warning,
                    "waterTemperatureWarning": live.water_temperature_warning,
                    "batteryVoltageWarning": live.battery_voltage_warning,
                },
            },
            "trailer": {
                "attached": live.trailer_attached,
                "damagePercent": worst(&trailer[..3]),
                "chassisDamage": trailer[0],
                "bodyDamage": trailer[1],
                "wheelsDamage": trailer[2],
                "cargoDamage": trailer[3],
            },
            "job": {
                "onJob": on_job,
                "active": on_job,
                "cargo": job.cargo,
                "cargoName": job.cargo,
                "cargoMass": round1(n(job.cargo_mass)),
                "cargoMassTonnes": round1(n(job.cargo_mass) / 1000.0),
                "sourceCity": job.source_city,
                "sourceCompany": job.source_company,
                "destinationCity": job.destination_city,
                "destinationCompany": job.destination_company,
                "sourceCompanyId": job.source_company_id,
                "destinationCompanyId": job.destination_company_id,
                "cargoLoaded": job.cargo_loaded,
                "income": job.income,
                "incomeEur": job.income,
                "jobDeadlineTime": job.deadline,
                "remainingDeliveryTime": remaining,
                "remainingDeliveryMinutes": remaining,
                "cargoDamage": if on_job { share(live.job_cargo_damage).max(trailer[3]) } else { trailer[3] },
            },
            "driver": {
                "nextRestStopMinutes": live.rest_minutes.max(0),
                "gameTimeLabel": format!("{:02}:{:02}", minutes % 1440 / 60, minutes % 60),
                "gameDay": days[(minutes / 1440 % 7) as usize],
            },
            "navigation": {
                "navigationDistance": self.route_meters(),
                "navigationTime": route_seconds,
                "navigationSpeedLimit": limit,
                "distanceRemainingMeters": self.route_meters(),
                "timeRemainingSeconds": route_seconds,
                "destinationNeeded": needed,
                "destination": gps.map(|d| json!({
                    "x": d.x,
                    "z": d.z,
                    "pickupCompanyId": d.pickup_company_id,
                    "pickupCityId": d.pickup_city_id,
                    "targetCompanyId": d.target_company_id,
                    "targetCityId": d.target_city_id,
                })),
            },
        })
    }
}
