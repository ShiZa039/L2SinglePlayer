// The whole answer of the command project_state. A check runs alone: a second call waits for the first one and then finds the
// hashes in the memo.

use std::path::{Path, PathBuf};
use std::sync::{Mutex, PoisonError};
use std::time::{SystemTime, UNIX_EPOCH};

use serde::Serialize;

use crate::root::{find_root, ProjectRoot};
use crate::running::{self, Running};
use crate::state::build_record::HashMemo;
use crate::state::{check_all, Component, Places};
use crate::text::{read_text, FileText};
use crate::verdict::{judge, Verdict};

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ProjectState {
    /// The version of the launcher.
    pub version: String,
    /// The first line of the file VERSION of the project.
    pub project_version: Option<String>,
    /// Unix time in milliseconds.
    pub checked_at: u64,
    pub root: ProjectRoot,
    /// What the Home page says.
    pub verdict: Verdict,
    /// Empty when the project folder is not found.
    pub components: Vec<Component>,
    pub running: Running,
}

pub struct Inspector {
    version: String,
    given_root: Option<PathBuf>,
    start: PathBuf,
    memo: Mutex<HashMemo>,
}

fn project_version(root: &Path) -> Option<String> {
    let FileText::Text(text) = read_text(&root.join("VERSION")) else {
        return None;
    };
    text.lines().next().map(str::trim).filter(|line| !line.is_empty()).map(str::to_string)
}

impl Inspector {
    /// `start` - the folder of the exe: the project is looked for from it upwards unless a root is given.
    pub fn new(version: &str, given_root: Option<PathBuf>, start: PathBuf) -> Self {
        Self { version: version.to_string(), given_root, start, memo: Mutex::default() }
    }

    pub fn inspect(&self) -> ProjectState {
        // The memo stays usable after a panic: an entry is added only when it is complete.
        let mut memo = self.memo.lock().unwrap_or_else(PoisonError::into_inner);
        let root = find_root(self.given_root.as_deref(), &self.start);
        let (components, project_version) = match &root {
            ProjectRoot::Found { path } => (check_all(&Places::of_project(path), &mut memo), project_version(path)),
            ProjectRoot::NotFound { .. } => (Vec::new(), None),
        };
        // After the long part: what runs is as fresh as it can be.
        let running = running::look();
        let root_found = matches!(root, ProjectRoot::Found { .. });
        ProjectState {
            version: self.version.clone(),
            project_version,
            checked_at: SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_millis() as u64),
            verdict: judge(root_found, &components, &running),
            root,
            components,
            running,
        }
    }

    #[cfg(test)]
    pub fn hashes_computed(&self) -> usize {
        self.memo.lock().unwrap_or_else(PoisonError::into_inner).computed
    }
}
