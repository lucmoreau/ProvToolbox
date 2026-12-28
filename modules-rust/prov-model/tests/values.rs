//! Numbers and times against what Java writes (`java/References.java`). The variable `PROV_MODEL_REFERENCES` names another directory
//! of reference files than the one of the repository.

use prov_model::{escape_local_name, number, time};
use std::path::PathBuf;

fn references() -> PathBuf {
    std::env::var_os("PROV_MODEL_REFERENCES").map_or_else(|| PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("tests/reference"), PathBuf::from)
}

fn read(file: &str) -> String {
    let path = references().join(file);
    std::fs::read_to_string(&path).unwrap_or_else(|e| panic!("{}: {e}", path.display()))
}

#[test]
fn numbers_are_written_as_in_java() {
    let mut wrong = vec![];
    let text = read("numbers.txt");
    for line in text.lines() {
        let fields: Vec<&str> = line.split('\t').collect();
        let double = f64::from_bits(fields[0].parse::<i64>().unwrap() as u64);
        let float = f32::from_bits(fields[2].parse::<i32>().unwrap() as u32);
        if number::double(double) != fields[1] || number::float(float) != fields[3] {
            wrong.push(format!("{line} | {} {}", number::double(double), number::float(float)));
        }
    }
    assert!(wrong.is_empty(), "{} of {}:\n{}", wrong.len(), text.lines().count(), wrong[..wrong.len().min(10)].join("\n"));
}

#[test]
fn local_names_are_escaped_as_in_java() {
    for line in read("names.txt").lines() {
        let (given, expected) = line.split_once('\t').unwrap();
        assert_eq!(escape_local_name(given), expected, "{given}");
    }
}

const ZONES: [&str; 6] = ["UTC", "Europe/London", "America/New_York", "Asia/Kolkata", "Australia/Lord_Howe", "Europe/Dublin"];

/// The zone belongs to the process: each is looked at by a process of its own, which runs the test below.
#[test]
fn times_are_written_as_in_java() {
    for zone in ZONES {
        let out = std::process::Command::new(std::env::current_exe().unwrap())
            .args(["--ignored", "--exact", "times_of_the_zone_of_this_process"])
            .env("TZ", zone)
            .output()
            .unwrap();
        assert!(out.status.success(), "{zone}: {}", String::from_utf8_lossy(&out.stdout));
        assert!(String::from_utf8_lossy(&out.stdout).contains("1 passed"), "{zone}: the test did not run");
    }
}

#[test]
#[ignore = "run by times_are_written_as_in_java, once for each zone"]
fn times_of_the_zone_of_this_process() {
    let zone = std::env::var("TZ").expect("TZ");
    let text = read(&format!("times-{}.txt", zone.replace('/', "-")));
    let mut wrong = vec![];
    for line in text.lines() {
        let (given, expected) = line.split_once('\t').unwrap();
        let written = time::iso_time(given).unwrap_or_else(|_| "!".to_string());
        if written != expected {
            wrong.push(format!("{line} | {written}"));
        }
    }
    assert!(wrong.is_empty(), "{} of {}:\n{}", wrong.len(), text.lines().count(), wrong[..wrong.len().min(12)].join("\n"));
}
