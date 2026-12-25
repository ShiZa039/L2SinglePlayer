// Runs a step of the setup folder without a window, as its .bat would: the same script, only nobody has to press a key after it.
// The input is closed, so a question of the step gets an empty answer at once.

use std::fs;
use std::io;
use std::os::windows::process::CommandExt;
use std::path::Path;
use std::process::{Command, Stdio};
use std::time::{Duration, Instant, SystemTime};

use serde::Serialize;
use windows::Win32::System::Threading::CREATE_NO_WINDOW;

use crate::text::{last_log_end, read_text, FileText};
use crate::win;

/// In the folder of Windows itself: a search by PATH could find another program with this name.
const POWERSHELL: &str = r"WindowsPowerShell\v1.0\powershell.exe";
/// Between two looks whether the step is over.
const LOOK: Duration = Duration::from_millis(50);

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Step {
    /// From the project folder.
    pub file: &'static str,
    /// Made by the core alone: nothing of the page gets here.
    pub args: Vec<String>,
    /// A step that takes longer is stopped.
    pub limit: Duration,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum End {
    /// The exit code.
    Code(i32),
    TimedOut,
}

/// The thread of the call waits for the end of the step.
pub fn run(root: &Path, step: &Step) -> io::Result<End> {
    let mut child = Command::new(win::system_folder()?.join(POWERSHELL))
        .args(["-NoProfile", "-ExecutionPolicy", "Bypass", "-File"])
        .arg(root.join(step.file))
        .args(&step.args)
        .current_dir(root)
        .stdin(Stdio::null())
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .creation_flags(CREATE_NO_WINDOW.0)
        .spawn()?;
    let started = Instant::now();
    loop {
        if let Some(status) = child.try_wait()? {
            return Ok(End::Code(status.code().unwrap_or(-1)));
        }
        if started.elapsed() >= step.limit {
            // Refused only when it has just ended by itself; the wait is short either way.
            let _ = child.kill();
            child.wait()?;
            return Ok(End::TimedOut);
        }
        std::thread::sleep(LOOK);
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum FailureKind {
    /// Windows did not start it, or PowerShell refused to run the script.
    NotStarted,
    TimedOut,
    Failed,
    /// The same step runs already.
    Busy,
    /// Something stands in its way; the fresh state says what.
    Closed,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct StepFailure {
    pub kind: FailureKind,
    /// The words of Windows or the last line of the log, as they are.
    pub details: Option<String>,
}

impl StepFailure {
    pub fn plain(kind: FailureKind) -> Self {
        Self { kind, details: None }
    }
}

/// When a file was written last; None - there is no file.
pub fn written(file: &Path) -> Option<SystemTime> {
    fs::metadata(file).and_then(|meta| meta.modified()).ok()
}

/// The exit code of a step that has ended by itself.
pub fn exit_code(end: io::Result<End>) -> Result<i32, StepFailure> {
    match end {
        Err(error) => Err(StepFailure { kind: FailureKind::NotStarted, details: Some(error.to_string()) }),
        Ok(End::TimedOut) => Err(StepFailure::plain(FailureKind::TimedOut)),
        Ok(End::Code(code)) => Ok(code),
    }
}

/// How a step with a log has ended; None - well. `before` - when the log was written last before the step: every step begins it
/// anew, so an old log says nothing of this run, least of all "FINISHED".
pub fn failure(end: io::Result<End>, log: &Path, before: Option<SystemTime>, finished: &str) -> Option<StepFailure> {
    let code = match exit_code(end) {
        Ok(code) => code,
        Err(failure) => return Some(failure),
    };
    let silent = written(log) == before;
    let text = match read_text(log) {
        FileText::Text(text) if !silent => text,
        _ => String::new(),
    };
    if code == 0 && last_log_end(&text) == Some(finished) {
        return None;
    }
    let last = text.lines().map(str::trim).rfind(|line| !line.is_empty());
    Some(StepFailure {
        // An error before the first line of the log: not one line of the script ran.
        kind: if silent && code != 0 { FailureKind::NotStarted } else { FailureKind::Failed },
        details: Some(last.map_or_else(|| format!("exit code {code}"), str::to_string)),
    })
}
