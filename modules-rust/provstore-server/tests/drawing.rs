//! The running of the program that draws: here other programs in its place, which take their time, fail, or never end. No database.

use provstore_server::drawing::{Dot, Failure};
use provstore_server::Config;
use std::path::PathBuf;
use std::sync::Arc;
use std::time::{Duration, Instant};

/// A folder of its own for each test, and a program in it. The program writes its process number in the file `pid`; what it runs
/// last takes its place (`exec`), as `dot` starts no other program.
fn stand_in(test: &str, script: &str) -> (PathBuf, Config) {
    use std::os::unix::fs::PermissionsExt;
    let folder = PathBuf::from(env!("CARGO_TARGET_TMPDIR")).join(format!("drawing_{test}_{}", std::process::id()));
    std::fs::create_dir_all(&folder).unwrap();
    let program = folder.join("dot");
    std::fs::write(&program, format!("#!/bin/sh\ncd '{}'\necho $$ >> pid\n{script}\n", folder.display())).unwrap();
    std::fs::set_permissions(&program, std::fs::Permissions::from_mode(0o755)).unwrap();
    let config = Config::read(r#"{"database": "", "descriptor": "", "access": "open"}"#, &|_| None).unwrap();
    (folder, Config { dot: Some(program.display().to_string()), dot_timeout: 1, dot_at_once: Some(1), ..config })
}

fn dot(config: &Config) -> Arc<Dot> {
    Dot::new(config).unwrap().unwrap()
}

/// The processes that ran, once they have all written their number.
async fn processes(folder: &std::path::Path, count: usize) -> Vec<i32> {
    for _ in 0..500 {
        let numbers: Vec<i32> = std::fs::read_to_string(folder.join("pid")).unwrap_or_default().lines().filter_map(|l| l.parse().ok()).collect();
        if numbers.len() >= count {
            return numbers;
        }
        tokio::time::sleep(Duration::from_millis(10)).await;
    }
    panic!("{count} programs did not start");
}

/// Whether a process is there: not even as one that has ended and that nobody waited for.
fn is_there(process: i32) -> bool {
    unsafe { libc::kill(process, 0) == 0 }
}

async fn all_gone(processes: &[i32]) {
    for _ in 0..500 {
        if !processes.iter().any(|p| is_there(*p)) {
            return;
        }
        tokio::time::sleep(Duration::from_millis(10)).await;
    }
    panic!("a program stays");
}

#[tokio::test]
async fn a_large_text_goes_through() {
    // (as large as what a pipe holds, many times, both ways at once)
    let (folder, config) = stand_in("large", "exec cat");
    let text = "é\n".repeat(2_000_000);
    assert_eq!(dot(&config).svg(text.clone()).await.map(|svg| svg == text.as_bytes()), Ok(true));
    all_gone(&processes(&folder, 1).await).await;
}

#[tokio::test]
async fn a_program_that_never_ends_is_stopped() {
    let (folder, config) = stand_in("endless", "exec sleep 600");
    let started = Instant::now();
    assert_eq!(dot(&config).svg("digraph {}".into()).await, Err(Failure::TooLong(1)));
    assert!(started.elapsed() < Duration::from_secs(5), "{:?}", started.elapsed());
    // (it has ended, and was waited for, when the answer is given)
    let ran = processes(&folder, 1).await;
    assert!(!is_there(ran[0]));
    // the next drawing is not held by it
    assert_eq!(dot(&config).svg("digraph {}".into()).await, Err(Failure::TooLong(1)));
}

#[tokio::test]
async fn a_drawing_that_nobody_waits_for_is_stopped() {
    let (folder, config) = stand_in("dropped", "exec sleep 600");
    let dot = dot(&Config { dot_timeout: 600, ..config });
    let call = tokio::spawn({
        let dot = dot.clone();
        async move { dot.svg("digraph {}".into()).await }
    });
    let ran = processes(&folder, 1).await;
    assert!(is_there(ran[0]));
    call.abort();
    all_gone(&ran).await;
}

#[tokio::test]
async fn more_drawings_than_the_limit_wait() {
    let (folder, config) = stand_in("waiting", "cat > /dev/null\necho begins >> log\nsleep 0.2\necho ends >> log\necho drawn");
    // (the time that a drawing waits is not counted in the time that it is given)
    let dot = dot(&Config { dot_timeout: 2, dot_at_once: Some(2), ..config });
    let calls: Vec<_> = (0..12).map(|_| tokio::spawn({ let dot = dot.clone(); async move { dot.svg("digraph {}".into()).await } })).collect();
    for call in calls {
        assert_eq!(call.await.unwrap(), Ok(b"drawn\n".to_vec()));
    }
    let log = std::fs::read_to_string(folder.join("log")).unwrap();
    let mut at_once = 0;
    let most = log.lines().map(|line| { at_once += if line == "begins" { 1 } else { -1 }; at_once }).max();
    assert_eq!((log.lines().count(), most, at_once), (24, Some(2), 0), "{log}");
}

#[tokio::test]
async fn a_program_that_fails_says_no_value() {
    // it ends without reading the text, and says much of it
    let (_, config) = stand_in("failing", "echo \"Error: <stdin>: syntax error in line 7 near 'secret'\" >&2\nexit 3");
    let Err(Failure::Refused(reason)) = dot(&config).svg("secret\n".repeat(1_000_000)).await else { panic!("refused") };
    assert!(reason.contains("3") && reason.contains("line 7") && !reason.contains("secret"), "{reason}");
    let folder = PathBuf::from(config.dot.clone().unwrap());
    let dot = dot(&config);
    // the program is removed while the server runs
    std::fs::remove_file(folder).unwrap();
    assert!(matches!(dot.svg("secret".into()).await, Err(Failure::Refused(reason)) if !reason.contains("secret")));
}
