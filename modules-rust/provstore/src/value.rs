//! The values of a record, and their text in the record's line.
//!
//! The line of a record is hashed, and the digest must be the one the Java store computes for the same record. So each value is
//! written as Java writes it there: a number by `String.valueOf`, a time by `Instant.toString`. A value this module cannot write
//! as Java does is refused, not approximated.

use std::fmt;

/// A value of a record, as the database holds it.
#[derive(Debug, Clone, PartialEq)]
pub enum Value {
    Null,
    Int(i32),
    Long(i64),
    Double(f64),
    Float(f32),
    Bool(bool),
    Text(String),
    /// A `timestamptz`: microseconds since 1970-01-01T00:00:00Z.
    Timestamp(i64),
}

/// A value that has no text in a line.
#[derive(Debug, Clone, PartialEq)]
pub enum ValueError {
    /// A time outside the years that are written here as the Java store writes them: before 1583 its calendar is not this one
    /// (the Julian calendar, through JDBC), and after 9999 the year has a sign.
    TimeOutOfRange(i64),
}

impl fmt::Display for ValueError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            ValueError::TimeOutOfRange(micros) => write!(f, "the time {micros} µs from 1970 is outside the years 1583 to 9999: it is not written, for want of knowing how the Java store would write it"),
        }
    }
}

impl std::error::Error for ValueError {}

impl Value {
    /// The text of the value in a line, before any escaping; none for a missing value.
    pub fn text(&self) -> Result<Option<String>, ValueError> {
        Ok(Some(match self {
            Value::Null => return Ok(None),
            Value::Int(i) => i.to_string(),
            Value::Long(l) => l.to_string(),
            Value::Double(d) => java_double(*d),
            Value::Float(x) => java_float(*x),
            Value::Bool(b) => b.to_string(),
            Value::Text(t) => t.clone(),
            Value::Timestamp(micros) => java_instant(*micros)?,
        }))
    }
}

/// `Double.toString` of Java 19 and later.
pub fn java_double(d: f64) -> String {
    java_decimal(d.is_nan(), d.is_infinite(), d.is_sign_negative(), d == 0.0, &format!("{:e}", d.abs()), &format!("{:.1e}", d.abs()), |s| {
        s.parse::<f64>().map(|p| p == d.abs()).unwrap_or(false)
    })
}

/// `Float.toString` of Java 19 and later.
pub fn java_float(x: f32) -> String {
    java_decimal(x.is_nan(), x.is_infinite(), x.is_sign_negative(), x == 0.0, &format!("{:e}", x.abs()), &format!("{:.1e}", x.abs()), |s| {
        s.parse::<f32>().map(|p| p == x.abs()).unwrap_or(false)
    })
}

/// Java's rendering of a binary floating-point number.
///
/// `shortest` is the shortest decimal that reads back as the number (`d[.ddd]e[-]n`), which is also Java's choice, except that Java
/// never chooses among decimals of one digit: when the shortest has one, it takes the decimal of two digits nearest to the number
/// among those that read back as it. `two` is the number rounded to two digits; `reads_back` tells whether a decimal is the number.
/// Then Java writes plain notation from 10⁻³ up to 10⁷, and `d.dddE[-]n` elsewhere, with at least one digit after the point.
fn java_decimal(nan: bool, infinite: bool, negative: bool, zero: bool, shortest: &str, two: &str, reads_back: impl Fn(&str) -> bool) -> String {
    if nan {
        return "NaN".into();
    }
    let sign = if negative { "-" } else { "" };
    if infinite {
        return format!("{sign}Infinity");
    }
    if zero {
        return format!("{sign}0.0");
    }
    let chosen = if !shortest.contains('.') && two != shortest && reads_back(two) { two } else { shortest };
    let (mantissa, exponent) = chosen.split_once('e').expect("an exponent");
    let exponent: i32 = exponent.parse().expect("a number");
    let mut digits: String = mantissa.chars().filter(|c| *c != '.').collect();
    while digits.len() > 1 && digits.ends_with('0') {
        digits.pop();
    }
    let mut s = String::from(sign);
    if (-3..7).contains(&exponent) {
        if exponent < 0 {
            s.push_str("0.");
            s.extend(std::iter::repeat('0').take((-exponent - 1) as usize));
            s.push_str(&digits);
        } else {
            let whole = exponent as usize + 1;
            if digits.len() <= whole {
                s.push_str(&digits);
                s.extend(std::iter::repeat('0').take(whole - digits.len()));
                s.push_str(".0");
            } else {
                s.push_str(&digits[..whole]);
                s.push('.');
                s.push_str(&digits[whole..]);
            }
        }
    } else {
        s.push_str(&digits[..1]);
        s.push('.');
        s.push_str(if digits.len() > 1 { &digits[1..] } else { "0" });
        s.push('E');
        s.push_str(&exponent.to_string());
    }
    s
}

/// `Instant.toString` of a time in microseconds since 1970: `2024-03-01T10:20:30Z`, with 3 or 6 decimals of the second when it has them.
pub fn java_instant(micros: i64) -> Result<String, ValueError> {
    let seconds = micros.div_euclid(1_000_000);
    let fraction = micros.rem_euclid(1_000_000);
    let days = seconds.div_euclid(86_400);
    let of_day = seconds.rem_euclid(86_400);
    // days to a civil date, in the proleptic Gregorian calendar (H. Hinnant's algorithm)
    let z = days + 719_468;
    let era = z.div_euclid(146_097);
    let day_of_era = z.rem_euclid(146_097);
    let year_of_era = (day_of_era - day_of_era / 1_460 + day_of_era / 36_524 - day_of_era / 146_096) / 365;
    let day_of_year = day_of_era - (365 * year_of_era + year_of_era / 4 - year_of_era / 100);
    let mp = (5 * day_of_year + 2) / 153;
    let day = day_of_year - (153 * mp + 2) / 5 + 1;
    let month = if mp < 10 { mp + 3 } else { mp - 9 };
    let year = year_of_era + era * 400 + i64::from(month <= 2);
    if !(1583..=9999).contains(&year) {
        return Err(ValueError::TimeOutOfRange(micros));
    }
    let mut s = format!("{year:04}");
    s.push_str(&format!("-{month:02}-{day:02}T{:02}:{:02}:{:02}", of_day / 3600, of_day % 3600 / 60, of_day % 60));
    if fraction != 0 {
        if fraction % 1000 == 0 {
            s.push_str(&format!(".{:03}", fraction / 1000));
        } else {
            s.push_str(&format!(".{fraction:06}"));
        }
    }
    s.push('Z');
    Ok(s)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn doubles_as_java_writes_them() {
        for (d, text) in [
            (0.0, "0.0"),
            (-0.0, "-0.0"),
            (1.0, "1.0"),
            (-12.5, "-12.5"),
            (100.0, "100.0"),
            (0.001, "0.001"),
            (0.0001, "1.0E-4"),
            (9_999_999.0, "9999999.0"),
            (1.0e7, "1.0E7"),
            (1.234e-5, "1.234E-5"),
            (1.0e23, "1.0E23"),
            (0.1 + 0.2, "0.30000000000000004"),
            (f64::MAX, "1.7976931348623157E308"),
            (f64::MIN_POSITIVE, "2.2250738585072014E-308"),
            (5e-324, "4.9E-324"),
            (1e-323, "9.9E-324"),
            (2e-323, "2.0E-323"),
            (f64::NAN, "NaN"),
            (f64::NEG_INFINITY, "-Infinity"),
        ] {
            assert_eq!(java_double(d), text);
        }
        assert_eq!(java_float(1.1), "1.1");
        assert_eq!(java_float(1.0e10), "1.0E10");
        assert_eq!(java_float(f32::from_bits(1)), "1.4E-45");
    }

    #[test]
    fn instants_as_java_writes_them() {
        for (micros, text) in [
            (0, "1970-01-01T00:00:00Z"),
            (1_709_288_430_000_000, "2024-03-01T10:20:30Z"),
            (1_709_288_430_120_000, "2024-03-01T10:20:30.120Z"),
            (1_709_288_430_000_001, "2024-03-01T10:20:30.000001Z"),
            (-1, "1969-12-31T23:59:59.999999Z"),
            (951_782_400_000_000, "2000-02-29T00:00:00Z"),
            (-12_212_553_600_000_000, "1583-01-01T00:00:00Z"),
            (253_402_300_799_999_999, "9999-12-31T23:59:59.999999Z"),
        ] {
            assert_eq!(java_instant(micros).unwrap(), text);
        }
        assert!(java_instant(253_402_300_800_000_000).is_err());
        assert!(java_instant(-12_212_553_600_000_001).is_err());
    }
}
