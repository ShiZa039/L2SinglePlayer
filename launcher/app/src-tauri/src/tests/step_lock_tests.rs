// The locks of steps 23 and 09 on real files, held the way the steps hold them.

use std::fs::{self, File, OpenOptions};
use std::os::windows::fs::OpenOptionsExt;
use std::path::Path;

use super::TempDir;
use crate::step_lock::step_runs;

pub const UPDATE: &str = r"setup\logs\23_update.lock";
pub const BUILD: &str = r"setup\logs\09_build_bots.lock";
const FILE_SHARE_READ: u32 = 1;

/// Enter-L2StepLock of the steps: open for writing, the others may only read.
pub fn hold(lock: &Path) -> File {
    OpenOptions::new().read(true).write(true).create(true).truncate(false).share_mode(FILE_SHARE_READ).open(lock).unwrap()
}

#[test]
fn held_and_left_behind() {
    let temp = TempDir::new();
    assert!(!step_runs(temp.path()), "no folder of logs");
    temp.folder(r"setup\logs");
    assert!(!step_runs(temp.path()), "no locks");
    for name in [UPDATE, BUILD] {
        let lock = temp.file(name, "token 42");
        let before = fs::metadata(&lock).unwrap().modified().unwrap();
        assert!(!step_runs(temp.path()), "{name} was left behind");
        let step = hold(&lock);
        assert!(step_runs(temp.path()), "{name} is held");
        drop(step);
        assert!(!step_runs(temp.path()), "{name} is free again");
        // Nothing is written into it.
        assert_eq!(fs::read_to_string(&lock).unwrap(), "token 42");
        assert_eq!(fs::metadata(&lock).unwrap().modified().unwrap(), before);
    }
}

#[test]
fn no_lock_is_made() {
    let temp = TempDir::new();
    let logs = temp.folder(r"setup\logs");
    assert!(!step_runs(temp.path()));
    assert_eq!(fs::read_dir(logs).unwrap().count(), 0);
}

/// The wizard takes a file that is closed for writing for a free one; so does the launcher.
#[test]
fn closed_for_writing() {
    let temp = TempDir::new();
    let lock = temp.file(UPDATE, "");
    let mut rights = fs::metadata(&lock).unwrap().permissions();
    rights.set_readonly(true);
    fs::set_permissions(&lock, rights.clone()).unwrap();
    assert!(!step_runs(temp.path()));
    #[expect(clippy::permissions_set_readonly_false, reason = "a test file of Windows, to delete it")]
    rights.set_readonly(false);
    fs::set_permissions(&lock, rights).unwrap();
}
