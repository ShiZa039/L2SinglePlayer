// Tests on temporary folders whose names have a space and Cyrillic letters.

mod author_pages_tests;
mod author_settings_tests;
mod fit_tests;
mod folder_processes_tests;
mod health_tests;
mod hidden_step_tests;
mod llm_slots_tests;
mod local_db_tests;
mod local_http_tests;
mod memory_tests;
mod module_api_tests;
mod pages_tests;
mod project_tests;
mod record_tests;
mod report_tests;
mod root_tests;
mod running_tests;
mod server_memory_tests;
mod server_rates_tests;
mod sleep_tests;
mod sleeper_tests;
mod start_tests;
mod step_lock_tests;
mod state_tests;
mod text_tests;
mod verdict_tests;
mod wake_tests;
mod world_part_tests;

use std::fs;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicUsize, Ordering};

static NEXT: AtomicUsize = AtomicUsize::new(0);

/// A folder in TEMP removed on drop.
pub struct TempDir(PathBuf);

impl TempDir {
    pub fn new() -> Self {
        let number = NEXT.fetch_add(1, Ordering::Relaxed);
        let path = std::env::temp_dir().join(format!("l2sp тест {} {number}", std::process::id()));
        fs::create_dir_all(&path).unwrap();
        Self(path)
    }

    pub fn path(&self) -> &Path {
        &self.0
    }

    pub fn folder(&self, relative: &str) -> PathBuf {
        let path = self.0.join(relative);
        fs::create_dir_all(&path).unwrap();
        path
    }

    pub fn file(&self, relative: &str, content: impl AsRef<[u8]>) -> PathBuf {
        let path = self.0.join(relative);
        fs::create_dir_all(path.parent().unwrap()).unwrap();
        fs::write(&path, content).unwrap();
        path
    }
}

impl Drop for TempDir {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.0);
    }
}
