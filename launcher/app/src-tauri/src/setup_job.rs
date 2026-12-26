// The installation and the update at work: looks at the new version, puts the world to sleep when it has to, runs the ready steps of
// setup\ one after another and tells how far they are. On a thread of its own and with a lock of its own: the checks go on meanwhile.
// While a step runs, its own log is not opened: the step opens it anew for every line, and a reader makes it lose that line. All it
// says is on its screen too, and the screen is written to a file of the launcher - that one is read.
// A launcher that is closed leaves the step at work: a step broken off in the middle is worse than one nobody looks at.

use std::collections::VecDeque;
use std::fs;
use std::io::{self, Read};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, MutexGuard, PoisonError};
use std::time::{Duration, Instant, SystemTime};

use serde::Serialize;

use crate::hidden_step::{written, FailureKind, StepFailure};
use crate::local_db::{self, Mark};
use crate::outside::Outside;
use crate::project_git::{self, Folder};
use crate::setup_plan::{
    self, a_step_runs, install_plan, runs_of, servers, stages_of, Closed, Growing, InstallPlan, JobKind, Order, Run, Servers, StageId,
    StepFile,
};
use crate::setup_progress::{Job, Progress, StageView};
use crate::sleep::{Outcome, Saved};
use crate::sleeper::{Place, Sleeper};
use crate::state::build_record::HashMemo;
use crate::state::{check_all, models, Component, Log, Models, Places};
use crate::text::{last_log_end, open_shared, read_text, FileText};
use crate::update_check::knows_local_database;
use crate::world_part::Kind;

/// Step 23 keeps it from the first replaced file to the last.
const UNFINISHED: &str = r"setup\logs\23_update_pending.txt";

/// Between two looks at a step or at a world that falls asleep.
const LOOK: Duration = Duration::from_millis(if cfg!(test) { 5 } else { 500 });

/// Why the world did not fall asleep as it should: with its saving confirmed and nothing of the folder left at work.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Awake {
    /// It has gone, and its log does not say that it was saved.
    Unknown,
    Forced,
    /// Something of the folder is still at work, or it is not known whether it is.
    Left,
    Cancelled,
    /// The server has not begun to stop, or it works again.
    Refused,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(tag = "kind", rename_all = "camelCase")]
pub enum JobResult {
    /// `changed` - the version of the project is another one now; always so after an installation.
    Done { changed: bool },
    Failed { stage: StageId, failure: StepFailure },
    /// No step was begun.
    NotAsleep { why: Awake },
    /// No step was begun, and the world was not touched.
    NotFit { why: Unfit },
}

/// Why the new version was not taken.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Unfit {
    /// It does not know a database in the game folder, and this folder has one: the world would not wake with it.
    NoLocalDb,
    /// There was nobody to ask or no answer.
    Unknown,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct JobEnd {
    pub kind: JobKind,
    pub result: JobResult,
    pub stages: Vec<StageView>,
    pub seconds: u64,
}

/// What a check has found in the folder by the files the steps write or replace. While a step runs none of them is opened: the checks go
/// on with what was found before it.
#[derive(Debug, Clone)]
pub struct Known {
    pub root: PathBuf,
    /// The first line of the file VERSION.
    pub version: Option<String>,
    pub components: Vec<Component>,
    pub models: Models,
    pub install: InstallPlan,
    pub folder: Folder,
    /// The last update broke off: the next one brings the files back first.
    pub unfinished: bool,
}

impl Known {
    pub fn look(places: &Places, hashes: &mut HashMemo, log: Log) -> Self {
        let root = &places.root;
        let version = match read_text(&root.join("VERSION")) {
            FileText::Text(text) => text.lines().next().map(str::trim).filter(|line| !line.is_empty()).map(str::to_string),
            FileText::Absent | FileText::Unreadable => None,
        };
        let components = check_all(places, hashes, log);
        Self {
            root: root.clone(),
            version,
            models: models(places),
            install: install_plan(root, &components, log),
            components,
            folder: project_git::look(root),
            unfinished: root.join(UNFINISHED).is_file(),
        }
    }
}

/// The part of the answer about the installation and the update.
#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Setup {
    pub job: Option<Job>,
    pub last: Option<JobEnd>,
    pub install: InstallPlan,
    pub folder: Folder,
    pub unfinished: bool,
    /// The world works, and it can be put to sleep from here: the player is asked first.
    pub needs_sleep: bool,
    /// Why neither can be begun; what closes the installation alone is in `install`.
    pub closed: Option<Closed>,
}

impl Setup {
    pub fn can_install(&self) -> bool {
        self.closed.is_none() && self.install.closed.is_none() && !self.install.stages.is_empty()
    }
}

#[derive(Default)]
struct State {
    work: Option<Progress>,
    root: PathBuf,
    /// How the last one has ended; None - there was none, or a new one goes on.
    last: Option<JobEnd>,
    /// What the button "log" opens: of the step that runs - its screen.
    log: Option<PathBuf>,
}

#[derive(Default)]
pub struct SetupJob {
    /// Held for a moment only.
    state: Mutex<State>,
}

impl SetupJob {
    fn lock(&self) -> MutexGuard<'_, State> {
        self.state.lock().unwrap_or_else(PoisonError::into_inner)
    }

    pub fn busy(&self) -> bool {
        self.lock().work.is_some()
    }

    /// The project folder of the work that goes on.
    pub fn root(&self) -> Option<PathBuf> {
        let state = self.lock();
        state.work.as_ref().map(|_| state.root.clone())
    }

    pub fn view(&self) -> (Option<Job>, Option<JobEnd>) {
        let mut state = self.lock();
        let job = state.work.as_mut().map(|progress| progress.view(Instant::now()));
        (job, state.last.clone())
    }

    pub fn log(&self) -> Option<PathBuf> {
        self.lock().log.clone()
    }

    /// The world was started after it: its words are over.
    pub fn forget(&self) {
        self.lock().last = None;
    }

    /// Err - Windows gave no thread. One at a time: with one at work nothing is begun.
    pub fn begin(self: &Arc<Self>, root: &Path, order: Order, outside: Arc<dyn Outside>, sleeper: Arc<Sleeper>) -> io::Result<()> {
        {
            let mut state = self.lock();
            if state.work.is_some() {
                return Ok(());
            }
            let work = Some(Progress::new(order.kind, &order.stages(), Instant::now()));
            *state = State { work, root: root.to_path_buf(), last: None, log: None };
        }
        let worker = Worker { job: self.clone(), root: root.to_path_buf(), order, outside, sleeper };
        let started = std::thread::Builder::new().name("setup".into()).spawn(move || worker.run());
        if started.is_err() {
            self.lock().work = None;
        }
        started.map(drop)
    }
}

/// Err - a step works in this folder, or Windows does not tell.
pub fn no_other_step(root: &Path, outside: &dyn Outside) -> Result<(), StepFailure> {
    let lines = outside.powershells();
    let lines = lines.map_err(|error| StepFailure { kind: FailureKind::Closed, details: Some(error.to_string()) })?;
    if a_step_runs(&lines, root) {
        return Err(StepFailure::plain(FailureKind::Busy));
    }
    Ok(())
}

/// The thread of one work.
struct Worker {
    job: Arc<SetupJob>,
    root: PathBuf,
    order: Order,
    outside: Arc<dyn Outside>,
    sleeper: Arc<Sleeper>,
}

impl Worker {
    fn run(self) {
        // Whatever happens here, the page must not be left with a work that never ends.
        let result = catch_unwind(AssertUnwindSafe(|| self.go()));
        let result = result.unwrap_or_else(|_| self.failed(StepFailure::plain(FailureKind::Failed)));
        let mut state = self.job.lock();
        let now = Instant::now();
        state.last = state.work.take().map(|progress| JobEnd {
            kind: self.order.kind,
            result,
            stages: progress.stages(now),
            seconds: progress.seconds(now),
        });
    }

    fn progress<T>(&self, deed: impl FnOnce(&mut Progress, Instant) -> T) -> Option<T> {
        self.job.lock().work.as_mut().map(|progress| deed(progress, Instant::now()))
    }

    fn failed(&self, failure: StepFailure) -> JobResult {
        let stage = self.progress(|progress, now| {
            progress.fail(now);
            progress.stage_id()
        });
        let first = || self.order.stages()[0];
        JobResult::Failed { stage: stage.flatten().unwrap_or_else(first), failure }
    }

    fn go(&self) -> JobResult {
        // Before the world falls asleep: an update that will not be is no reason to stop the game.
        if let Some(branch) = &self.order.look {
            self.progress(|progress, now| progress.begin(&[StageId::Look], now));
            let why = match knows_local_database(&self.root, branch, &*self.outside) {
                Some(true) => None,
                Some(false) => Some(Unfit::NoLocalDb),
                None => Some(Unfit::Unknown),
            };
            if let Some(why) = why {
                self.progress(|progress, now| progress.fail(now));
                return JobResult::NotFit { why };
            }
            self.progress(|progress, now| progress.end(now));
        }
        if self.order.asleep {
            self.progress(|progress, now| progress.begin(&[StageId::Asleep], now));
            if let Some(why) = self.put_to_sleep() {
                self.progress(|progress, now| progress.fail(now));
                return JobResult::NotAsleep { why };
            }
            self.progress(|progress, now| progress.end(now));
        }
        let version = || project_git::look(&self.root).sha().map(str::to_string);
        let before = version();
        let mut runs = VecDeque::from(self.order.runs.clone());
        while let Some(run) = runs.pop_front() {
            self.progress(|progress, now| progress.begin(&run.stages, now));
            if let Err(failure) = self.step(&run) {
                return self.failed(failure);
            }
            self.progress(|progress, now| progress.end(now));
            // Step 01 may have set the server aside: what was planned after it is not all that is missing now.
            let (true, Some(next)) = (run.stages.contains(&StageId::Core), runs.front()) else {
                continue;
            };
            match self.rest_after_core(&stages_of(&runs)) {
                Ok(stages) => {
                    self.progress(|progress, _| progress.replan(&stages));
                    runs = runs_of(&stages).into();
                }
                Err(failure) => {
                    self.progress(|progress, now| progress.begin(&next.stages, now));
                    return self.failed(failure);
                }
            }
        }
        JobResult::Done { changed: self.order.kind == JobKind::Install || version() != before }
    }

    /// By the folder as it is now.
    fn rest_after_core(&self, planned: &[StageId]) -> Result<Vec<StageId>, StepFailure> {
        // The logs of the steps are read here: somebody may have started one meanwhile.
        no_other_step(&self.root, &*self.outside)?;
        let components = check_all(&self.outside.places(&self.root), &mut HashMemo::default(), Log::AtRest);
        setup_plan::rest_after_core(&self.root, &components, Log::AtRest, planned).map_err(StepFailure::plain)
    }

    /// None - the world sleeps, and its saving is confirmed. The player may cancel the countdown or answer the question about a server
    /// that does not end meanwhile: that is seen here.
    fn put_to_sleep(&self) -> Option<Awake> {
        let place = Place { root: &self.root, outside: &*self.outside };
        self.sleeper.begin(place, Kind::Stop, false);
        loop {
            let (view, _) = self.sleeper.look(place, &self.outside.observe());
            if !view.busy {
                return awake(view.outcome.as_ref());
            }
            std::thread::sleep(LOOK);
        }
    }

    /// The last look right before a step.
    fn may_begin(&self, run: &Run) -> Result<(), StepFailure> {
        let file = run.step.file;
        if !self.root.join(file).is_file() {
            return Err(StepFailure { kind: FailureKind::NoStep, details: Some(file.to_string()) });
        }
        // Steps 01 and 06 have no locks: two at once would write over each other.
        no_other_step(&self.root, &*self.outside)?;
        let rests = || servers(&self.outside.observe()) == Servers::Down;
        // Without a whole database of the folder step 02 asks for the password of another one, and there is nobody to answer.
        let has_database = || local_db::mark(&self.root) == Some(Mark::Ready);
        if (run.step.needs_rest && !rests()) || (run.stages.contains(&StageId::Schema) && !has_database()) {
            return Err(StepFailure::plain(FailureKind::Closed));
        }
        Ok(())
    }

    fn step(&self, run: &Run) -> Result<(), StepFailure> {
        self.may_begin(run)?;
        let not_started = |error: io::Error| StepFailure { kind: FailureKind::NotStarted, details: Some(error.to_string()) };
        let (screen, log) = (self.root.join(run.step.screen), self.root.join(run.step.log));
        if let Some(folder) = screen.parent() {
            fs::create_dir_all(folder).map_err(not_started)?;
        }
        let before = written(&log);
        let mut going = self.outside.start_step(&self.root, run, &screen).map_err(not_started)?;
        self.job.lock().log = Some(screen.clone());
        let mut file = open_shared(&screen).ok();
        let code = loop {
            // Asked before the reading: after its end the step says nothing more.
            let code = going.code();
            self.look(file.as_mut());
            match code {
                Ok(None) => std::thread::sleep(LOOK),
                Ok(Some(code)) => break code,
                Err(error) => return Err(StepFailure { kind: FailureKind::Failed, details: Some(error.to_string()) }),
            }
        };
        // The step is over: its log may be read.
        if written(&log).is_some() {
            self.job.lock().log = Some(log.clone());
        }
        judge(run.step, code, before, &log, &screen).map_or(Ok(()), Err)
    }

    /// What is new on the screen, and the size of what is being downloaded.
    fn look(&self, screen: Option<&mut fs::File>) {
        let mut bytes = Vec::new();
        if let Some(screen) = screen {
            // What was read before an error is kept, the rest comes next time.
            let _ = screen.read_to_end(&mut bytes);
        }
        let grows = self.progress(|progress, now| {
            progress.hear(&bytes, now);
            progress.grows()
        });
        if let Some(file) = grows.flatten() {
            let size = size(&self.root, file);
            self.progress(|progress, _| progress.weigh(size));
        }
    }
}

fn awake(outcome: Option<&Outcome>) -> Option<Awake> {
    match outcome {
        Some(Outcome::Asleep { saved: Saved::Forced, .. }) => Some(Awake::Forced),
        Some(Outcome::Asleep { saved: Saved::Unknown, .. }) => Some(Awake::Unknown),
        Some(Outcome::Asleep { left, unread, .. }) if !left.is_empty() || !unread.is_empty() => Some(Awake::Left),
        Some(Outcome::Asleep { .. }) => None,
        Some(Outcome::Cancelled) => Some(Awake::Cancelled),
        _ => Some(Awake::Refused),
    }
}

/// The file is only asked for its size: the one who writes it is not disturbed.
fn size(root: &Path, file: Growing) -> Option<u64> {
    let look = |path: PathBuf| fs::metadata(path).ok().filter(|meta| meta.is_file());
    let meta = match file {
        Growing::File(file) => look(root.join(file)),
        // One of a download that broke off long ago may lie beside it.
        Growing::Parts(folder) => fs::read_dir(root.join(folder))
            .ok()?
            .flatten()
            .map(|entry| entry.path())
            .filter(|path| path.extension().is_some_and(|extension| extension.eq_ignore_ascii_case("part")))
            .filter_map(look)
            .max_by_key(|meta| meta.modified().ok()),
    };
    meta.map(|meta| meta.len())
}

/// How a step has ended; None - well. `before` - when its log was written last before it: an old "FINISHED" says nothing of this run.
fn judge(step: &StepFile, code: i32, before: Option<SystemTime>, log: &Path, screen: &Path) -> Option<StepFailure> {
    let text = |file: &Path| match read_text(file) {
        FileText::Text(text) => text,
        FileText::Absent | FileText::Unreadable => String::new(),
    };
    let silent = written(log) == before;
    let (log, screen) = (if silent { String::new() } else { text(log) }, text(screen));
    if code == 0 && last_log_end(&log) == Some(format!("SETUP {} FINISHED", step.number).as_str()) {
        return None;
    }
    // The steps say more after it: a stack, "the database is stopped again".
    let failed = format!("SETUP {} FAILED", step.number);
    let reason = |text: &str| text.lines().map(str::trim).rfind(|line| line.starts_with(&failed)).map(str::to_string);
    let reason = reason(&log).or_else(|| reason(&screen));
    // Not one line of the script ran.
    let not_started = silent && code != 0 && reason.is_none();
    let last = || screen.lines().map(str::trim).rfind(|line| !line.is_empty()).map(str::to_string);
    Some(StepFailure {
        kind: if not_started { FailureKind::NotStarted } else { FailureKind::Failed },
        details: Some(reason.or_else(last).unwrap_or_else(|| format!("exit code {code}"))),
    })
}
