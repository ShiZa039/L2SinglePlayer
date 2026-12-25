// Whether the update (step 23) or the build (step 09) of the project runs now. The rule of the setup wizard: Test-L2StepLock of
// setup\00_wizard_steps.ps1. The step keeps its lock file open for writing and lets others only read it, so an attempt to open the
// file for writing is refused. The file stays after the step: that it is there means nothing.

use std::fs::OpenOptions;
use std::path::Path;

use windows::Win32::Foundation::ERROR_ACCESS_DENIED;

use crate::text::is_absent;

const LOCKS: [&str; 2] = [r"setup\logs\23_update.lock", r"setup\logs\09_build_bots.lock"];

/// The file is never made or changed, and it is closed at once.
pub fn is_held(lock: &Path) -> bool {
    match OpenOptions::new().read(true).write(true).open(lock) {
        Ok(_) => false,
        // As in the wizard: no file, or a file closed to us for good, is no sign of a step; any other refusal is.
        Err(e) => !is_absent(&e) && e.raw_os_error() != Some(ERROR_ACCESS_DENIED.0 as i32),
    }
}

pub fn step_runs(root: &Path) -> bool {
    LOCKS.iter().any(|lock| is_held(&root.join(lock)))
}
