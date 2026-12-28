//! The drawing of a document, by the program `dot` of Graphviz.
//!
//! The text goes to the program's standard input, and the drawing comes from its standard output: nothing is written to a file. The
//! program is given a limited time, and only so many run at once: more requests wait. What it says is not logged, since it repeats
//! the text; only how it ended, and the line it complains of.

use crate::Config;
use std::path::{Path, PathBuf};
use std::process::Stdio;
use std::sync::Arc;
use std::time::Duration;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::process::Command;
use tokio::sync::Semaphore;

/// The program `dot`, and the limits of its use.
pub struct Dot {
    pub program: PathBuf,
    timeout: Duration,
    at_once: Semaphore,
}

/// Why there is no drawing. It says nothing of what the document holds.
#[derive(Debug, Clone, PartialEq)]
pub enum Failure {
    /// Stopped, after the seconds that it is given: 504.
    TooLong(u64),
    /// Graphviz does not accept the text, or cannot be run: 500.
    Refused(String),
}

/// Whether there is a program at this path.
fn is_program(path: &Path) -> bool {
    use std::os::unix::fs::PermissionsExt;
    path.metadata().is_ok_and(|file| file.is_file() && file.permissions().mode() & 0o111 != 0)
}

/// A program by its path or, if that is only a name, in the directories of `path`.
fn find(program: &str, path: Option<std::ffi::OsString>) -> Option<PathBuf> {
    if program.contains('/') {
        return Some(PathBuf::from(program)).filter(|program| is_program(program));
    }
    std::env::split_paths(&path?).filter(|directory| !directory.as_os_str().is_empty()).map(|directory| directory.join(program)).find(|program| is_program(program))
}

impl Dot {
    /// The program that the configuration names, or else the one that is found in `PATH`; none if there is none, or if the
    /// configuration names it as an empty text. An error if the one that it names is not there.
    pub fn new(config: &Config) -> Result<Option<Arc<Dot>>, String> {
        let program = match config.dot.as_deref().map(str::trim) {
            Some("") => return Ok(None),
            Some(named) => Some(find(named, std::env::var_os("PATH")).ok_or_else(|| format!("the configuration: dot is a program: {named} is not"))?),
            None => find("dot", std::env::var_os("PATH")),
        };
        let at_once = config.dot_at_once.unwrap_or_else(|| std::thread::available_parallelism().map_or(1, usize::from));
        Ok(program.map(|program| Arc::new(Dot { program, timeout: Duration::from_secs(config.dot_timeout), at_once: Semaphore::new(at_once) })))
    }

    /// The SVG of a text in Graphviz's notation. Waits while as many drawings as may be are under way.
    pub async fn svg(&self, text: String) -> Result<Vec<u8>, Failure> {
        let _leave = self.at_once.acquire().await.expect("the semaphore is not closed");
        // (SERVER_NAME tells Graphviz that it runs for a server: it then reads no file that the text names, such as an image.
        // The program ends with this call: when the time is out, and when the call is dropped)
        let mut dot = Command::new(&self.program).arg("-Tsvg").env("SERVER_NAME", "provstore").stdin(Stdio::piped()).stdout(Stdio::piped()).stderr(Stdio::piped()).kill_on_drop(true).spawn().map_err(|e| Failure::Refused(format!("Graphviz cannot be run: {}", e.kind())))?;
        let (mut input, mut output, mut errors) = (dot.stdin.take().expect("piped"), dot.stdout.take().expect("piped"), dot.stderr.take().expect("piped"));
        let (mut drawing, mut said) = (Vec::new(), Vec::new());
        let run = async {
            let write = async {
                // (a program that refuses the text ends before it has read all of it: how it ended says so)
                let _ = input.write_all(text.as_bytes()).await;
                drop(input);
            };
            let (_, read, _) = tokio::join!(write, output.read_to_end(&mut drawing), errors.read_to_end(&mut said));
            read.and(dot.wait().await)
        };
        let ended = tokio::time::timeout(self.timeout, run).await;
        match ended {
            Ok(Ok(status)) if status.success() => Ok(drawing),
            Ok(Ok(status)) => Err(Failure::Refused(format!("Graphviz refused the document ({status}{})", line_of(&String::from_utf8_lossy(&said))))),
            Ok(Err(e)) => Err(Failure::Refused(format!("Graphviz could not be read: {}", e.kind()))),
            Err(_) => {
                // (waits for its end: nothing of it stays)
                let _ = dot.kill().await;
                Err(Failure::TooLong(self.timeout.as_secs()))
            }
        }
    }
}

/// The line that Graphviz complains of, from what it says, which has the text as well.
fn line_of(said: &str) -> String {
    let number: String = said.split_once(" in line ").map_or("", |(_, rest)| rest).chars().take_while(char::is_ascii_digit).collect();
    if number.is_empty() { number } else { format!(", line {number}") }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_program_is_found_by_its_path_or_its_name() {
        assert_eq!(find("/bin/sh", None), Some("/bin/sh".into()));
        assert_eq!(find("sh", Some("/nowhere::/bin".into())), Some("/bin/sh".into()));
        for (program, path) in [("/bin", None), ("/nowhere/dot", None), ("sh", None), ("sh", Some("/nowhere".into())), ("no such program", Some("/bin".into()))] {
            assert_eq!(find(program, path), None, "{program}");
        }
    }

    #[test]
    fn what_graphviz_says_is_not_repeated() {
        assert_eq!(line_of("Error: <stdin>: syntax error in line 12 near 'secret'"), ", line 12");
        assert_eq!(line_of("Error: not well-formed (invalid token) in line 3 \n... secret"), ", line 3");
        assert_eq!(line_of("secret in line of sight"), "");
        assert_eq!(line_of(""), "");
    }
}
