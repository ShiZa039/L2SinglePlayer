// The answer of the commands project_state, wake_world and play. A check or a start runs alone: a second call waits for the first
// one. So two clicks start one world - the second sees the first - and a second check finds the hashes in the memo.

use std::io;
use std::path::{Path, PathBuf};
use std::sync::{Mutex, MutexGuard, PoisonError};
use std::time::{Instant, SystemTime, UNIX_EPOCH};

use serde::Serialize;

use crate::health::{self, Health};
use crate::launch;
use crate::root::{find_root, ProjectRoot};
use crate::running::{self, Activity, Answers, Observed, Running, CHAT_MODEL_PORT, MEMORY_MODEL_PORT};
use crate::state::build_record::HashMemo;
use crate::state::{check_all, models, Component, Places};
use crate::step_lock::step_runs;
use crate::text::{read_text, FileText};
use crate::verdict::{judge, Action, Facts, Verdict};
use crate::wake::Wake;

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

/// Everything outside the project folder. The tests put their own in its place: they must neither see the real servers nor start
/// anything.
pub trait Outside: Send + Sync {
    fn places(&self, root: &Path) -> Places;
    fn observe(&self) -> Observed;
    fn health(&self, port: u16) -> Health;
    fn wake(&self, root: &Path) -> io::Result<()>;
    fn play(&self, root: &Path) -> io::Result<()>;
}

/// This computer.
pub struct Windows;

impl Outside for Windows {
    fn places(&self, root: &Path) -> Places {
        Places::of_project(root)
    }

    fn observe(&self) -> Observed {
        running::observe()
    }

    fn health(&self, port: u16) -> Health {
        health::ask(port)
    }

    fn wake(&self, root: &Path) -> io::Result<()> {
        launch::wake(root)
    }

    fn play(&self, root: &Path) -> io::Result<()> {
        launch::play(root)
    }
}

pub struct Inspector {
    version: String,
    given_root: Option<PathBuf>,
    start: PathBuf,
    outside: Box<dyn Outside>,
    /// Held for a whole check or start.
    memo: Mutex<HashMemo>,
    /// Held only while the servers are looked at: the window asks too, and it cannot wait for a check or for a start.
    wake: Mutex<Wake>,
}

/// What both locks keep stays usable after a panic: it is changed in one go.
fn lock<T>(mutex: &Mutex<T>) -> MutexGuard<'_, T> {
    mutex.lock().unwrap_or_else(PoisonError::into_inner)
}

fn project_version(root: &Path) -> Option<String> {
    let FileText::Text(text) = read_text(&root.join("VERSION")) else {
        return None;
    };
    text.lines().next().map(str::trim).filter(|line| !line.is_empty()).map(str::to_string)
}

impl Inspector {
    /// `start` - the folder of the exe: the project is looked for from it upwards unless a root is given.
    pub fn new(version: &str, given_root: Option<PathBuf>, start: PathBuf, outside: impl Outside + 'static) -> Self {
        Self {
            version: version.to_string(),
            given_root,
            start,
            outside: Box::new(outside),
            memo: Mutex::default(),
            wake: Mutex::default(),
        }
    }

    pub fn inspect(&self) -> ProjectState {
        self.check(&mut lock(&self.memo))
    }

    /// Starts the world if the fresh check allows it. Otherwise nothing is started, and the answer says why.
    pub fn wake_world(&self) -> Result<ProjectState, String> {
        let mut memo = lock(&self.memo);
        let mut state = self.check(&mut memo);
        let (ProjectRoot::Found { path }, Some(Action::Wake)) = (&state.root, state.verdict.action) else {
            return Ok(state);
        };
        // The check may have waited half a second for a silent model: one more look right before the start.
        let Some(before) = self.take_the_start(path) else {
            return Ok(self.check(&mut memo));
        };
        let started = self.outside.wake(path);
        // The minute for the server counts from here: the question may have taken long.
        let wake = if started.is_ok() { Wake::Asked(Instant::now()) } else { before };
        *lock(&self.wake) = wake;
        started.map_err(|error| error.to_string())?;
        state.verdict = judge(Facts {
            root_found: true,
            components: &state.components,
            running: &state.running,
            wake,
            updating: false,
            missing_files: state.verdict.missing_files,
        });
        Ok(state)
    }

    /// Remembers the start if nothing stands in its way this very moment, and tells what was remembered before. Before the start
    /// itself: Windows may ask the player something first, and the window may be closed meanwhile.
    fn take_the_start(&self, root: &Path) -> Option<Wake> {
        let mut wake = lock(&self.wake);
        let (game, login) = running::servers(&self.outside.observe());
        let free = game.activity == Activity::Stopped && login.activity == Activity::Stopped && !step_runs(root);
        free.then(|| std::mem::replace(&mut *wake, Wake::Asked(Instant::now())))
    }

    /// Opens the game if the fresh check allows it.
    pub fn play(&self) -> Result<ProjectState, String> {
        let mut memo = lock(&self.memo);
        let state = self.check(&mut memo);
        if let (ProjectRoot::Found { path }, Some(Action::Play)) = (&state.root, state.verdict.action) {
            self.outside.play(path).map_err(|error| error.to_string())?;
        }
        Ok(state)
    }

    /// Whether a server works or is on its way up. Only the servers are looked at: quick enough for the thread of the window.
    pub fn world_lives(&self) -> bool {
        let (seen, wake) = self.look_at_servers();
        let (game, login) = running::servers(&seen);
        let lives = |activity: Activity| matches!(activity, Activity::Running | Activity::Starting);
        lives(game.activity) || lives(login.activity) || wake.under_way()
    }

    /// One lock for the look and for what is remembered after it: an older look must not overwrite a newer one.
    fn look_at_servers(&self) -> (Observed, Wake) {
        let mut wake = lock(&self.wake);
        let seen = self.outside.observe();
        *wake = wake.seen(&running::game(&seen), Instant::now());
        (seen, *wake)
    }

    /// Both at once: each may take half a second to say nothing.
    fn ask_models(&self, seen: &Observed) -> Answers {
        let ask = |port: u16| seen.model_listens(port).then(|| self.outside.health(port));
        std::thread::scope(|scope| {
            let memory = scope.spawn(|| ask(MEMORY_MODEL_PORT));
            Answers { chat: ask(CHAT_MODEL_PORT), memory: memory.join().unwrap_or(None) }
        })
    }

    fn check(&self, memo: &mut HashMemo) -> ProjectState {
        let root = find_root(self.given_root.as_deref(), &self.start);
        let path = match &root {
            ProjectRoot::Found { path } => Some(path.as_path()),
            ProjectRoot::NotFound { .. } => None,
        };
        let places = path.map(|path| self.outside.places(path));
        let components = places.as_ref().map(|places| check_all(places, memo)).unwrap_or_default();
        let installed = places.as_ref().map(models).unwrap_or_default();
        let missing_files = path.map(launch::missing_files).unwrap_or_default();
        let project_version = path.and_then(project_version);
        // After the long part: what runs is as fresh as it can be.
        let (seen, wake) = self.look_at_servers();
        let mut running = running::decide(&seen, installed, self.ask_models(&seen));
        if matches!(wake, Wake::Stopping(_)) && running.game_server.activity == Activity::Starting {
            running.game_server.activity = Activity::Stopping;
        }
        let updating = path.is_some_and(step_runs);
        let root_found = path.is_some();
        ProjectState {
            version: self.version.clone(),
            project_version,
            checked_at: SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_millis() as u64),
            verdict: judge(Facts { root_found, components: &components, running: &running, wake, updating, missing_files }),
            root,
            components,
            running,
        }
    }

    #[cfg(test)]
    pub fn hashes_computed(&self) -> usize {
        lock(&self.memo).computed
    }
}
