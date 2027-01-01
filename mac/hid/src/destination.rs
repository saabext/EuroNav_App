//! A telemetria fuvar nélkül (és a rakomány felvételéig) csak a hátralévő távolságot közli. A cél helyét a
//! játék legfrissebb mentéséből vesszük, de csak ha a mentés a cél beállítása után készült.
//! A szabályok ugyanazok, mint a Windows-hídban (`bridge/DestinationFinder.cs`).

use std::fs;
use std::path::{Path, PathBuf};
use std::time::{Duration, SystemTime};

use crate::save::{self, SavedDestination};
use crate::telemetry::Snapshot;

/// Két egymás utáni adat között ekkora eltérés (kijelzett méter) már új cél vagy újratervezés.
const JUMP: f64 = 2000.0;
/// A mentés és a telemetria közti megengedett eltérés.
const SLACK: Duration = Duration::from_secs(10);

/// Azt követi, mikor állítottak be új célt.
#[derive(Default)]
pub struct Tracker {
    distance: Option<f64>,
    changed_at: Option<SystemTime>,
    paused: bool,
    paused_at: Option<SystemTime>,
    resumed_at: Option<SystemTime>,
}

impl Tracker {
    /// Igaz, ha a játékban van cél, de a telemetria nem mondja meg, hol.
    pub fn update(&mut self, frame: &Snapshot, now: SystemTime) -> bool {
        if frame.live.paused {
            if !self.paused {
                self.paused_at = Some(now);
            }
            self.resumed_at = Some(now);
        }
        self.paused = frame.live.paused;

        let distance = frame.route_meters();
        if let Some(previous) = self.distance
            && (distance - previous).abs() > JUMP
        {
            // Menüben vagy a térképen beállított célnál a mentés már a szünet alatt elkészülhetett. Menet
            // közbeni ugrás viszont csak újratervezés letérés miatt: attól a cél ugyanaz marad.
            let after_pause = self
                .resumed_at
                .is_some_and(|t| now.duration_since(t).unwrap_or_default() < Duration::from_secs(3));
            if after_pause {
                self.changed_at = self.paused_at;
            } else if previous == 0.0 || frame.speed_kmh() < 3.0 {
                self.changed_at = Some(now);
            }
        }
        self.distance = Some(distance);
        !frame.has_job_destination() && distance > 0.0
    }

    pub fn is_fresh(&self, save: &Save) -> bool {
        self.changed_at.is_none_or(|changed| save.written + SLACK >= changed)
    }
}

/// Egy beolvasott mentés.
#[derive(Clone)]
pub struct Save {
    path: PathBuf,
    written: SystemTime,
    pub destination: Option<SavedDestination>,
}

fn subfolders(folder: &Path) -> Vec<PathBuf> {
    let Ok(entries) = fs::read_dir(folder) else { return Vec::new() };
    entries.flatten().map(|e| e.path()).filter(|p| p.is_dir()).collect()
}

/// A profilok „save” mappái: helyi profilok és Steam Cloud.
fn save_folders(home: &Path) -> Vec<PathBuf> {
    let support = home.join("Library/Application Support");
    let game = support.join("Euro Truck Simulator 2");
    let mut roots = vec![game.join("profiles"), game.join("steam_profiles")];
    roots.extend(subfolders(&support.join("Steam/userdata")).iter().map(|user| user.join("227300/remote/profiles")));
    roots.iter().flat_map(|root| subfolders(root)).map(|profile| profile.join("save")).collect()
}

/// A legfrissebb mentés, ha más, mint az előző. A félig kiírt fájl hibát ad: később újra kell próbálni.
pub fn newer_save(home: &Path, previous: Option<&Save>) -> Result<Option<Save>, String> {
    let newest = save_folders(home)
        .iter()
        .flat_map(|folder| subfolders(folder))
        .filter_map(|save| {
            let path = save.join("game.sii");
            let written = fs::metadata(&path).ok()?.modified().ok()?;
            Some((written, path))
        })
        .max();
    let Some((written, path)) = newest else { return Ok(None) };
    if previous.is_some_and(|p| p.path == path && p.written == written) {
        return Ok(None);
    }
    let data = fs::read(&path).map_err(|e| e.to_string())?;
    Ok(Some(Save { destination: save::read(&data)?, path, written }))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn at(seconds: u64) -> SystemTime {
        SystemTime::UNIX_EPOCH + Duration::from_secs(1_000_000 + seconds)
    }

    fn frame(meters: f32, speed: f32, paused: bool) -> Snapshot {
        let mut frame = Snapshot::default();
        frame.live.route_meters = meters;
        frame.live.speed = speed;
        frame.live.paused = paused;
        frame
    }

    fn save(seconds: u64) -> Save {
        Save { path: PathBuf::new(), written: at(seconds), destination: None }
    }

    #[test]
    fn nincs_cel_ha_nincs_tavolsag() {
        assert!(!Tracker::default().update(&frame(0.0, 0.0, false), at(0)));
        assert!(Tracker::default().update(&frame(5000.0, 0.0, false), at(0)));
    }

    #[test]
    fn allo_kocsinal_uj_celhoz_uj_mentes_kell() {
        let mut tracker = Tracker::default();
        tracker.update(&frame(50_000.0, 0.0, false), at(0));
        assert!(tracker.is_fresh(&save(0)));
        tracker.update(&frame(90_000.0, 0.0, false), at(100));
        assert!(!tracker.is_fresh(&save(0)));
        assert!(tracker.is_fresh(&save(95)));
    }

    #[test]
    fn szunetben_beallitott_celnal_a_szunet_kezdete_szamit() {
        let mut tracker = Tracker::default();
        tracker.update(&frame(50_000.0, 20.0, false), at(0));
        tracker.update(&frame(50_000.0, 20.0, true), at(100));
        tracker.update(&frame(50_000.0, 20.0, true), at(200));
        tracker.update(&frame(90_000.0, 20.0, false), at(201));
        assert!(tracker.is_fresh(&save(120)));
        assert!(!tracker.is_fresh(&save(50)));
    }

    #[test]
    fn menet_kozbeni_ujratervezes_nem_uj_cel() {
        let mut tracker = Tracker::default();
        tracker.update(&frame(50_000.0, 20.0, false), at(0));
        tracker.update(&frame(60_000.0, 20.0, false), at(100));
        assert!(tracker.is_fresh(&save(0)));
    }
}
