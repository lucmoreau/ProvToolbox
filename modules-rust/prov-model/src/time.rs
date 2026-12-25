//! Times, read and written as `ProvFactory.newISOTime` does in Java: any time of XML Schema is read, and is written in the zone of the
//! machine, cut to milliseconds. `2026-07-01T10:00:00Z` is `2026-07-01T11:00:00.000+01:00` in London.
//!
//! The zone is what the C library says: the environment variable `TZ`, or the system's. A machine without tables of time zones takes
//! every name of a zone as UTC, without a word: see [`zone`].

use crate::error::ModelError;
use std::sync::{Once, OnceLock};

const DAY: i64 = 86_400;
/// 1582-10-15T00:00:00, in local time: before it, Java writes dates in the Julian calendar
const GREGORIAN: i64 = -12_219_292_800;

/// 1900-01-01T00:00:00Z: Java's tables begin there
const FIRST_OF_TABLES: i64 = -2_208_988_800;

/// The time that a text gives, as Java writes it in a document
pub fn iso_time(text: &str) -> Result<String, ModelError> {
    let (instant, milliseconds) = Reader::read(text).ok_or(ModelError::NotATime)?;
    Ok(write(instant, milliseconds))
}

/// The machine's zone as it is now, for a log: `BST +01:00`
pub fn zone() -> String {
    let now = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map_or(0, |d| d.as_secs() as i64);
    let (offset, name) = local(now);
    format!("{name} {}{:02}:{:02}", if offset < 0 { '-' } else { '+' }, offset.abs() / 3600, offset.abs() / 60 % 60)
}

/// The offset of local time at an instant, in seconds, as Java has it: before its tables begin, it is the zone's present offset without
/// summer time, where the system says what the local solar time was
fn offset(instant: i64) -> i64 {
    if instant >= FIRST_OF_TABLES {
        return local(instant).0;
    }
    static STANDARD: OnceLock<i64> = OnceLock::new();
    // the present: any recent year will do, and a fixed one gives the same answer every day
    *STANDARD.get_or_init(|| [1, 7].map(|month| local(days(2026, month, 1) * DAY).0).into_iter().min().unwrap_or(0))
}

/// The offset of local time at an instant, in seconds, and the zone's abbreviation, as the system has them
fn local(instant: i64) -> (i64, String) {
    static TZ: Once = Once::new();
    extern "C" {
        fn tzset();
    }
    // Safety: tzset reads the environment, once, and localtime_r writes in `tm` alone; the abbreviation is a C string that the library keeps
    unsafe {
        TZ.call_once(|| tzset());
        let mut tm: libc::tm = std::mem::zeroed();
        // (the type is time_t, by its use: the crate libc marks its name for musl as one that will change)
        let time = instant as _;
        if libc::localtime_r(&time, &mut tm).is_null() {
            return (0, "UTC".to_string());
        }
        let name = if tm.tm_zone.is_null() { String::new() } else { std::ffi::CStr::from_ptr(tm.tm_zone).to_string_lossy().into_owned() };
        (tm.tm_gmtoff as i64, name)
    }
}

/// The instant of a local time. When clocks go back, a time names two instants: Java takes the later. When they go forward, it may name
/// none: Java counts with the offset before the change.
fn instant_of(local_time: i64) -> i64 {
    let (before, after) = (offset(local_time - DAY), offset(local_time + DAY));
    let instants = [before, after].into_iter().map(|offset| local_time - offset).filter(|t| t + offset(*t) == local_time);
    instants.max().unwrap_or(local_time - before)
}

fn write(instant: i64, milliseconds: u32) -> String {
    let offset = offset(instant);
    let time = instant + offset;
    let (days, seconds) = (time.div_euclid(DAY), time.rem_euclid(DAY));
    let (year, month, day) = if time < GREGORIAN { julian_date(days) } else { date(days) };
    // there is no year 0: the one before 1 is -1
    let year = if year > 0 { format!("{year:04}") } else { format!("-{:04}", 1 - year) };
    let minutes = offset / 60;
    let zone = match minutes {
        0 => "Z".to_string(),
        _ => format!("{}{:02}:{:02}", if minutes < 0 { '-' } else { '+' }, minutes.abs() / 60, minutes.abs() % 60),
    };
    format!("{year}-{month:02}-{day:02}T{:02}:{:02}:{:02}.{milliseconds:03}{zone}", seconds / 3600, seconds / 60 % 60, seconds % 60)
}

/// The days from 1970-01-01 to a date of the Gregorian calendar, the year 0 being the one before 1
fn days(year: i64, month: i64, day: i64) -> i64 {
    let year = if month <= 2 { year - 1 } else { year }; // years from March: a leap day is the last one
    let of_year = (153 * ((month + 9) % 12) + 2) / 5 + day - 1;
    year * 365 + year.div_euclid(4) - year.div_euclid(100) + year.div_euclid(400) + of_year - 719_468
}

/// The date of the Gregorian calendar, from the days since 1970-01-01
fn date(days: i64) -> (i64, i64, i64) {
    let days = days + 719_468;
    let era = days.div_euclid(146_097);
    let of_era = days.rem_euclid(146_097);
    let year = (of_era - of_era / 1460 + of_era / 36_524 - of_era / 146_096) / 365;
    from_march(era * 400 + year, of_era - (365 * year + year / 4 - year / 100))
}

/// The date of the Julian calendar
fn julian_date(days: i64) -> (i64, i64, i64) {
    let days = days + 719_470;
    let era = days.div_euclid(1461);
    let of_era = days.rem_euclid(1461);
    let year = (of_era - of_era / 1460) / 365;
    from_march(era * 4 + year, of_era - 365 * year)
}

fn from_march(year: i64, of_year: i64) -> (i64, i64, i64) {
    let month = (5 * of_year + 2) / 153;
    let day = of_year - (153 * month + 2) / 5 + 1;
    if month < 10 { (year, month + 3, day) } else { (year + 1, month - 9, day) }
}

fn days_in_month(year: i64, month: i64) -> i64 {
    match month {
        2 if year % 4 == 0 && (year % 100 != 0 || year % 400 == 0) => 29,
        2 => 28,
        4 | 6 | 9 | 11 => 30,
        _ => 31,
    }
}

/// Reads the forms of XML Schema, as the JDK's `XMLGregorianCalendar`: a date with a time, a date, a time, a year with or without its
/// month, `--MM-DD`, `--MM` and `---DD`, each with an optional zone
struct Reader<'a> {
    text: &'a [u8],
}

impl Reader<'_> {
    /// The instant, in seconds, and its milliseconds
    fn read(text: &str) -> Option<(i64, u32)> {
        let text = text.trim_matches([' ', '\t', '\n', '\r']);
        let bytes = text.as_bytes();
        // the JDK chooses the form from these signs alone
        let form = if bytes.contains(&b'T') {
            "Y-M-DTt"
        } else if bytes.get(2) == Some(&b':') {
            "t"
        } else if text.starts_with("---") {
            "---D"
        } else if text.starts_with("--") {
            if matches!(bytes.len(), 4 | 5 | 10) { "--M" } else { "--M-D" }
        } else {
            let end = if bytes.contains(&b':') { bytes.len().saturating_sub(6) } else { bytes.len() };
            match bytes.iter().take(end).skip(1).filter(|b| **b == b'-').count() {
                0 => "Y",
                1 => "Y-M",
                _ => "Y-M-D",
            }
        };
        let mut reader = Reader { text: bytes };
        let (mut year, mut month, mut day, mut seconds, mut milliseconds) = (None, None, None, 0, 0);
        for part in form.bytes() {
            match part {
                b'Y' => year = Some(reader.year()?),
                b'M' => month = Some(reader.two(1..=12)?),
                b'D' => day = Some(reader.two(1..=31)?),
                b't' => (seconds, milliseconds) = reader.time()?,
                sign => reader.skip(sign)?,
            }
        }
        let zone = reader.zone()?;
        if !reader.text.is_empty() {
            return None;
        }
        if day.is_none() && seconds == DAY {
            seconds = 0; // 24:00:00 alone: no day to add one to
        }
        // there is no year 0 in what is read: -1 is the year before 1
        let proleptic = year.map(|y| if y < 0 { y + 1 } else { y });
        if let (Some(month), Some(day)) = (month, day) {
            if day > days_in_month(year.map_or(2000, |y: i64| y.abs()), month) {
                return None;
            }
        }
        let time = days(proleptic.unwrap_or(1970), month.unwrap_or(1), day.unwrap_or(1)) * DAY + seconds;
        Some((zone.map_or_else(|| instant_of(time), |offset| time - offset), milliseconds))
    }

    fn skip(&mut self, sign: u8) -> Option<()> {
        let (first, rest) = self.text.split_first()?;
        self.text = rest;
        (*first == sign).then_some(())
    }

    fn digits(&mut self, most: usize) -> &str {
        let length = self.text.iter().take(most).take_while(|b| b.is_ascii_digit()).count();
        let (digits, rest) = self.text.split_at(length);
        self.text = rest;
        std::str::from_utf8(digits).expect("digits")
    }

    fn two(&mut self, range: std::ops::RangeInclusive<i64>) -> Option<i64> {
        let digits = self.digits(2);
        let value = digits.parse().ok().filter(|_| digits.len() == 2)?;
        range.contains(&value).then_some(value)
    }

    fn year(&mut self) -> Option<i64> {
        let negative = self.text.first() == Some(&b'-');
        if negative {
            self.skip(b'-')?;
        }
        let digits = self.digits(usize::MAX);
        if digits.len() < 4 || digits.len() > 9 {
            return None;
        }
        let year: i64 = digits.parse().ok().filter(|y| *y != 0)?;
        Some(if negative { -year } else { year })
    }

    /// `hh:mm:ss`, with a fraction: the seconds since midnight, and the milliseconds
    fn time(&mut self) -> Option<(i64, u32)> {
        let hours = self.two(0..=24)?;
        self.skip(b':')?;
        let minutes = self.two(0..=59)?;
        self.skip(b':')?;
        let seconds = self.two(0..=60)?;
        let mut milliseconds = 0;
        if self.text.first() == Some(&b'.') {
            self.skip(b'.')?;
            let fraction = self.digits(usize::MAX);
            if fraction.is_empty() {
                return None;
            }
            milliseconds = format!("{fraction:0<3.3}").parse().ok()?;
        }
        // 24:00:00 is the midnight that ends the day
        (hours < 24 || (minutes == 0 && seconds == 0)).then_some((hours * 3600 + minutes * 60 + seconds, milliseconds))
    }

    /// The offset in seconds; `None` in it if the text gives no zone
    fn zone(&mut self) -> Option<Option<i64>> {
        let sign = match self.text.first() {
            None => return Some(None),
            Some(b'Z') => return self.skip(b'Z').map(|_| Some(0)),
            Some(b'+') => 1,
            Some(b'-') => -1,
            _ => return None,
        };
        self.text = &self.text[1..];
        let hours = self.two(0..=99)?;
        self.skip(b':')?;
        let minutes = self.two(0..=99)?;
        let offset = hours * 60 + minutes;
        (offset <= 14 * 60).then_some(Some(sign * offset * 60))
    }
}
