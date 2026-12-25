//! Java's notation for numbers: `Double.toString` and `Float.toString`, as they are from JDK 19 on.

use std::fmt::LowerExp;
use std::str::FromStr;

/// `Double.toString`: `1.0E10`, `0.001`, `123.0`
pub fn double(d: f64) -> String {
    text(d, d.is_nan(), d.is_infinite(), d.is_sign_negative(), d == 0.0 || (1e-3..1e7).contains(&d.abs()))
}

/// `Float.toString`
pub fn float(f: f32) -> String {
    text(f, f.is_nan(), f.is_infinite(), f.is_sign_negative(), f == 0.0 || (1e-3..1e7).contains(&f.abs()))
}

fn text<T: LowerExp + FromStr + PartialEq + Copy>(value: T, nan: bool, infinite: bool, negative: bool, plain: bool) -> String {
    if nan {
        return "NaN".to_string();
    }
    let sign = if negative { "-" } else { "" };
    if infinite {
        return format!("{sign}Infinity");
    }
    let shortest = shortest(value);
    let (mantissa, exponent) = shortest.split_once('e').expect("an exponent");
    let exponent: i32 = exponent.parse().expect("an exponent");
    let digits: String = mantissa.chars().filter(char::is_ascii_digit).collect();
    if !plain {
        let (first, rest) = digits.split_at(1);
        return format!("{sign}{first}.{}E{exponent}", if rest.is_empty() { "0" } else { rest });
    }
    if exponent < 0 {
        return format!("{sign}0.{}{digits}", "0".repeat((-exponent - 1) as usize));
    }
    let whole = exponent as usize + 1; // how many digits are before the point
    if digits.len() <= whole {
        format!("{sign}{digits}{}.0", "0".repeat(whole - digits.len()))
    } else {
        format!("{sign}{}.{}", &digits[..whole], &digits[whole..])
    }
}

/// The shortest digits that read back as the value. When two of that length are as near, Rust takes the greater and Java the even one:
/// Rust's rounding to a given number of digits takes the even one too, so it is asked for the same length.
/// Java never goes below two digits, so a value such as 2.0E-3 is looked at with two: `4.9E-324`, not `5E-324`.
fn shortest<T: LowerExp + FromStr + PartialEq + Copy>(value: T) -> String {
    let shortest = format!("{value:e}");
    let mantissa = shortest.split('e').next().expect("a mantissa").trim_start_matches('-');
    let decimals = mantissa.len().saturating_sub(2).max(1);
    let even = format!("{value:.decimals$e}");
    if even != shortest && even.parse().map_or(false, |read: T| read == value) {
        let (mantissa, exponent) = even.split_once('e').expect("an exponent");
        return format!("{}e{exponent}", mantissa.trim_end_matches('0').trim_end_matches('.'));
    }
    shortest
}
