//! A game.sii mentés (ScsC: AES-256-CBC és zlib; benne BSII bináris egységek) kiolvasása. Csak olvas.
//! A mezők sorrendjét és típusát a fájl maga írja le, ezért a számunkra érdektelen egységeket átugorjuk.
//! Megegyezik a Windows-híd olvasójával (`bridge/SaveReader.cs`).

use std::collections::HashMap;

use aes::Aes256;
use cbc::Decryptor;
use cbc::cipher::{BlockModeDecrypt, KeyIvInit, block_padding::Pkcs7};

const KEY: [u8; 32] = [
    0x2a, 0x5f, 0xcb, 0x17, 0x91, 0xd2, 0x2f, 0xb6, 0x02, 0x45, 0xb3, 0xd8, 0x36, 0x9e, 0xd0, 0xb2, 0xc2, 0x73,
    0x71, 0x56, 0x3f, 0xbf, 0x1f, 0x3c, 0x9e, 0xdf, 0x6b, 0x11, 0x82, 0x5a, 0x5d, 0x0a,
];
/// Sérült fájl se foglalhasson ennél többet a játék memóriájából.
const MAX_BYTES: usize = 256 * 1024 * 1024;

/// A játékban beállított GPS-cél. Az azonosítók csak fel nem vett fuvarnál ismertek.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct SavedDestination {
    pub x: f64,
    pub z: f64,
    pub pickup_company_id: String,
    pub pickup_city_id: String,
    pub target_company_id: String,
    pub target_city_id: String,
}

type Result<T> = std::result::Result<T, String>;

struct Reader<'a> {
    data: &'a [u8],
    at: usize,
    version: u32,
}

impl Reader<'_> {
    fn take(&mut self, count: usize) -> Result<&[u8]> {
        let end = self.at.checked_add(count).filter(|end| *end <= self.data.len()).ok_or("csonka mentés")?;
        let part = &self.data[self.at..end];
        self.at = end;
        Ok(part)
    }

    fn skip(&mut self, count: usize, size: usize) -> Result<()> {
        self.take(count.checked_mul(size).ok_or("hibás mentés")?).map(|_| ())
    }

    fn u8(&mut self) -> Result<u8> {
        Ok(self.take(1)?[0])
    }

    fn u32(&mut self) -> Result<u32> {
        Ok(u32::from_le_bytes(self.take(4)?.try_into().map_err(|_| "hibás mentés")?))
    }

    fn u64(&mut self) -> Result<u64> {
        Ok(u64::from_le_bytes(self.take(8)?.try_into().map_err(|_| "hibás mentés")?))
    }

    fn text(&mut self) -> Result<String> {
        let length = self.u32()? as usize;
        Ok(String::from_utf8_lossy(self.take(length)?).into_owned())
    }

    fn id(&mut self) -> Result<String> {
        let parts = self.u8()?;
        if parts == 255 {
            return Ok(format!("_{:x}", self.u64()?));
        }
        let names = (0..parts).map(|_| self.u64().map(token)).collect::<Result<Vec<_>>>()?;
        Ok(names.join("."))
    }

    fn size(&self, kind: u32) -> usize {
        match kind {
            0x35 => 1,
            0x29 | 0x2b => 2,
            0x05 | 0x25 | 0x27 | 0x2f | 0x37 => 4,
            0x03 | 0x07 | 0x31 | 0x33 | 0x41 => 8,
            0x09 | 0x11 => 12,
            0x17 => 16,
            0x19 if self.version > 1 => 32,
            0x19 => 28,
            _ => 0,
        }
    }

    fn skip_one(&mut self, kind: u32) -> Result<()> {
        match (self.size(kind), kind) {
            (0, 0x01) => {
                let length = self.u32()? as usize;
                self.skip(length, 1)
            }
            (0, _) if is_id(kind) => {
                let parts = self.u8()?;
                self.skip(if parts == 255 { 1 } else { parts.into() }, 8)
            }
            (0, _) => Err(format!("ismeretlen mezőtípus: {kind:x}")),
            (size, _) => self.skip(1, size),
        }
    }

    fn skip_field(&mut self, kind: u32) -> Result<()> {
        if self.size(kind) > 0 || kind == 0x01 || is_id(kind) {
            return self.skip_one(kind);
        }
        let count = self.u32()? as usize;
        let element = kind.wrapping_sub(1);
        match self.size(element) {
            0 => (0..count).try_for_each(|_| self.skip_one(element)),
            size => self.skip(count, size),
        }
    }
}

fn is_id(kind: u32) -> bool {
    matches!(kind, 0x39 | 0x3b | 0x3d)
}

fn is_id_list(kind: u32) -> bool {
    matches!(kind, 0x3a | 0x3c | 0x3e)
}

fn token(value: u64) -> String {
    const LETTERS: &[u8] = b"0123456789abcdefghijklmnopqrstuvwxyz_";
    let mut value = value & (u64::MAX >> 1);
    let mut text = String::new();
    while value != 0 {
        if let Some(index) = (value % 38).checked_sub(1) {
            text.push(LETTERS[index as usize] as char);
        }
        value /= 38;
    }
    text
}

/// `company.volatile.gnt.uppsala` → (`gnt`, `uppsala`)
fn company(id: &str) -> (String, String) {
    match id.split('.').collect::<Vec<_>>()[..] {
        ["company", _, name, city] => (name.to_owned(), city.to_owned()),
        _ => Default::default(),
    }
}

fn unpack(file: &[u8]) -> Result<Vec<u8>> {
    if file.len() < 56 {
        return Err("csonka mentés".into());
    }
    if !file.starts_with(b"ScsC") {
        return Ok(file.to_vec());
    }
    let packed = Decryptor::<Aes256>::new_from_slices(&KEY, &file[36..52])
        .map_err(|e| e.to_string())?
        .decrypt_padded_vec::<Pkcs7>(&file[56..])
        .map_err(|_| "a mentés nem fejthető vissza")?;
    miniz_oxide::inflate::decompress_to_vec_zlib_with_limit(&packed, MAX_BYTES)
        .map_err(|_| "a mentés nem csomagolható ki".into())
}

/// `None`, ha a mentésben nincs beállított cél.
pub fn read(file: &[u8]) -> Result<Option<SavedDestination>> {
    let data = unpack(file)?;
    if !data.starts_with(b"BSII") {
        return Err("nem bináris mentés".into());
    }
    let mut r = Reader { data: &data, at: 4, version: 0 };
    r.version = r.u32()?;

    let mut units: HashMap<u32, (String, Vec<(u32, String)>)> = HashMap::new();
    let mut waypoints: HashMap<String, (f64, f64)> = HashMap::new();
    let mut jobs: HashMap<String, (String, String)> = HashMap::new();
    let (mut last, mut job) = (None, None);
    let (mut economy_seen, mut player_seen) = (false, false);

    while r.at < data.len() {
        let kind = r.u32()?;
        if kind == 0 {
            if r.u8()? == 0 {
                break;
            }
            let number = r.u32()?;
            let name = r.text()?;
            let mut fields = Vec::new();
            loop {
                let field = r.u32()?;
                if field == 0 {
                    break;
                }
                fields.push((field, r.text()?));
                if field == 0x37 {
                    for _ in 0..r.u32()? {
                        r.u32()?;
                        r.text()?;
                    }
                }
            }
            units.insert(number, (name, fields));
            continue;
        }

        let (unit, fields) = units.get(&kind).ok_or("ismeretlen egység a mentésben")?;
        let id = r.id()?;
        let economy = unit == "economy" && !economy_seen;
        let player = unit == "player" && !player_seen;
        economy_seen |= economy;
        player_seen |= player;
        let (mut source, mut target) = (String::new(), String::new());
        for (field, name) in fields {
            match (unit.as_str(), name.as_str()) {
                ("economy", "stored_gps_ahead_waypoints") if economy && is_id_list(*field) => {
                    for _ in 0..r.u32()? {
                        last = Some(r.id()?); // az utolsó a végcél
                    }
                }
                ("player", "selected_job") if player && is_id(*field) => job = Some(r.id()?),
                ("job_info", "source_company") if is_id(*field) => source = r.id()?,
                ("job_info", "target_company") if is_id(*field) => target = r.id()?,
                ("gps_waypoint_storage", "nav_node_position") if *field == 0x11 => {
                    // Fixpontos koordináta: 1/256 méter.
                    let x = r.u32()? as i32;
                    r.u32()?;
                    let z = r.u32()? as i32;
                    waypoints.insert(id.clone(), (f64::from(x) / 256.0, f64::from(z) / 256.0));
                }
                _ => r.skip_field(*field)?,
            }
        }
        if unit == "job_info" {
            jobs.insert(id, (source, target));
        }
    }

    let Some(&(x, z)) = last.and_then(|id| waypoints.get(&id)) else { return Ok(None) };
    let (from, to) = job.and_then(|id| jobs.remove(&id)).unwrap_or_default();
    let (pickup_company_id, pickup_city_id) = company(&from);
    let (target_company_id, target_city_id) = company(&to);
    Ok(Some(SavedDestination { x, z, pickup_company_id, pickup_city_id, target_company_id, target_city_id }))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn serult_fajl_hibat_ad_es_nem_omlik_ossze() {
        assert!(read(b"").is_err());
        assert!(read(&[b'x'; 100]).is_err());
        let mut broken = b"ScsC".to_vec();
        broken.resize(56 + 64, 7);
        assert!(read(&broken).is_err());
        let mut endless = b"BSII\x03\0\0\0\0\0\0\0\x01".to_vec();
        endless.resize(60, 0xff);
        assert!(read(&endless).is_err());
    }
}
