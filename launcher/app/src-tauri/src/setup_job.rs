// The installation and the update at work: looks at the new version, puts the world to sleep when it has to, runs the ready steps of
// setup\ one after another and tells how far they are. On a thread of its own and with a lock of its own: the checks go on meanwhile.
// While a step runs, its own log is not opened: the step opens it anew for every line, and a reader makes it lose that line. All it
// says is on its screen too, and the screen is written to a file of the launcher - that one is read.
// The bot AI model and the game come last and touch no server: from there on the work goes on in the background, and all but another work
// is open again. When one of these two fails, the other is made all the same.
// A launcher that is closed leaves the step at work: a step broken off in the middle is worse than one nobody looks at. The next one finds
// it by the record (setup_record.rs, takeover.rs) and goes on; when the step has ended meanwhile, the player decides. Of two launchers
// that are open only one works on a folder (job_lock.rs), and for the other one its steps are those of a stranger.

use std::collections::VecDeque;
use std::fs;
use std::io::{self, Read};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, MutexGuard, PoisonError};
use std::time::{Duration, Instant, SystemTime};

use serde::Serialize;

use crate::hidden_step::{written, FailureKind, Going, StepFailure};
use crate::job_end::settle;
pub use crate::job_end::{Awake, Fallen, JobEnd, JobResult, Unfit};
use crate::job_lock::{is_taken, JobLock};
use crate::local_db::{self, Mark};
use crate::outside::Outside;
use crate::project_client::FolderJob;
use crate::project_git::{self, Folder};
use crate::repair_plan::{self, Repairs};
use crate::setup_plan::{
    self, a_step_runs, install_plan, installs_the_model, is_unfinished, only_aside, runs_of, servers, stages_of, Closed, Growing,
    InstallPlan, JobKind, LlmOffer, Order, Run, Servers, StageId, Stranger,
};
use crate::setup_progress::{Job, Progress, StageState};
use crate::setup_record::{self, Record};
use crate::sleep::{Outcome, Saved};
use crate::sleeper::{Place, Sleeper};
use crate::state::build_record::HashMemo;
use crate::state::{check_all, models, schema, Component, Log, Models, Places, Schema};
use crate::step_lock::{aside_step_runs, step_runs};
use crate::step_words::judge;
use crate::strangers::Strangers;
use crate::takeover::{self, Found};
use crate::text::{open_shared, read_text, FileText};
use crate::update_check::knows_local_database;
use crate::video_card::Choice;
use crate::world_part::Kind;

/// Between two looks at a step or at a world that falls asleep.
const LOOK: Duration = Duration::from_millis(if cfg!(test) { 5 } else { 500 });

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
    pub repair: Repairs,
}

impl Known {
    pub fn look(places: &Places, hashes: &mut HashMemo, choice: &Choice, log: Log) -> Self {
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
            install: install_plan(root, &components, choice, log),
            repair: repair_plan::look(root, &components, log),
            components,
            folder: project_git::look(root),
            unfinished: is_unfinished(root),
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
    /// What "Repair" can do here, and why not.
    pub repair: Repairs,
}

impl Setup {
    pub fn can_install(&self) -> bool {
        self.closed.is_none() && self.install.closed.is_none() && !self.install.stages.is_empty()
    }

    /// The work that changes the server; None also when only the bot AI model or the game is being set up.
    pub fn server_job(&self) -> Option<JobKind> {
        self.job.as_ref().filter(|job| !job.background).map(|job| job.kind)
    }

    /// Our work has a stage like this, and it is not over.
    pub fn goes_to(&self, is: impl Fn(StageId) -> bool) -> bool {
        let is_ahead = |state: StageState| matches!(state, StageState::Waiting | StageState::Running);
        self.job.iter().flat_map(|job| &job.stages).any(|stage| is(stage.id) && is_ahead(stage.state))
    }

    /// Step 37 works or is to come, whoever has begun it.
    pub fn loads_the_game(&self) -> bool {
        matches!(self.closed, Some(Closed::ClientElsewhere | Closed::OwnFolder)) || self.goes_to(|stage| stage == StageId::Client)
    }

    /// The tables of the database are still to be made, though the log of step 02 says that they are there.
    pub fn lacks_tables(&self) -> bool {
        self.job.is_none() && self.install.stages.contains(&StageId::Schema)
    }
}

#[derive(Default)]
struct State {
    work: Option<Progress>,
    /// The project folder of the work that goes on, or of the last one.
    root: PathBuf,
    /// How the last one has ended; None - there was none, or a new one goes on.
    last: Option<JobEnd>,
    /// What the button "log" opens: of the step that runs - its screen.
    log: Option<PathBuf>,
    /// Kept for as long as the work goes on.
    lock: Option<JobLock>,
    /// The record in the folder is of this work.
    recorded: bool,
}

/// The record of the work that broke off and that `State::last` tells of, with its folder: it stays there for the next launcher.
type Told = Option<(PathBuf, Record)>;

/// Only this very record: another launcher may have gone on with the work and written its own.
fn erase(told: &mut Told, _lock: &JobLock) {
    if let Some((root, record)) = told.take() {
        if setup_record::read(&root).as_ref() == Some(&record) {
            setup_record::forget(&root);
        }
    }
}

#[derive(Default)]
pub struct SetupJob {
    /// Held for a moment only.
    state: Mutex<State>,
    /// Taken before `state`, and held while a record is looked at and while a work begins.
    told: Mutex<Told>,
    strangers: Strangers,
    /// The other work with a thread of its own: step 37 in the folder of the player. Never beside a work of `state`.
    pub folder: Arc<FolderJob>,
}

impl SetupJob {
    fn lock(&self) -> MutexGuard<'_, State> {
        self.state.lock().unwrap_or_else(PoisonError::into_inner)
    }

    fn told(&self) -> MutexGuard<'_, Told> {
        self.told.lock().unwrap_or_else(PoisonError::into_inner)
    }

    /// The work changes the server. Once it does not, it never does again.
    pub fn holds_server(&self) -> bool {
        self.lock().work.as_ref().is_some_and(|progress| !progress.in_background())
    }

    /// A step changes the server, of this launcher or not. The locks of the steps are not even touched while one is known to run: it takes
    /// its lock with one try. The steps of the bot AI model and of the game are none of these (step_lock.rs).
    pub fn changes_server(&self, root: &Path) -> bool {
        self.holds_server() || self.strangers.seen() == Some(Stranger::Server) || step_runs(root)
    }

    /// For every check, before the locks are touched. A step of our own is no stranger: nobody is asked while a work goes on.
    pub fn look_for_strangers(&self, root: &Path, outside: &dyn Outside) {
        if !self.goes() {
            self.strangers.look(root, outside);
        }
    }

    /// A step stood in the way of a press.
    pub fn met_a_stranger(&self) {
        self.strangers.ask_again();
    }

    /// A step of ours works, or is to come.
    pub fn goes(&self) -> bool {
        self.folder.work().is_some() || self.root().is_some()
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

    /// Step 08 or 37 works without this launcher. While a work of ours goes on their locks are not even touched: a step takes its lock with
    /// one try.
    fn aside_elsewhere(&self, root: &Path) -> Option<Stranger> {
        if self.goes() {
            return None;
        }
        let seen = self.strangers.seen().filter(|step| *step != Stranger::Server);
        seen.max(aside_step_runs(root))
    }

    /// The words about a work that broke off are over when nothing of it is left to do. The answer - what is left of it and cannot be seen
    /// in the folder. `at_rest` - no step works.
    fn go_over_the_last(&self, known: &Known, at_rest: bool) -> Vec<StageId> {
        let mut told = self.told();
        let Some((_, record)) = told.as_ref().filter(|(root, _)| *root == known.root) else {
            return Vec::new();
        };
        let Some(last) = self.lock().last.clone() else {
            return Vec::new();
        };
        if at_rest && last.is_done_since(known, record) {
            self.drop_last(&mut told);
            return Vec::new();
        }
        last.left_unseen(known, record)
    }

    /// With the record it was read from.
    fn drop_last(&self, told: &mut Told) {
        self.lock().last = None;
        let lock = told.as_ref().and_then(|(root, _)| JobLock::take(root).ok());
        if let Some(lock) = lock {
            erase(told, &lock);
        }
    }

    /// `busy` - a step that changes the server works in the folder; `choice` - by the video cards of this computer.
    pub fn look(&self, known: &Known, servers: Servers, can_sleep: bool, busy: bool, choice: &Choice) -> Setup {
        // Once for the whole look: it may end at any moment.
        let own_folder = self.folder.work().is_some();
        let elsewhere = if own_folder { None } else { self.aside_elsewhere(&known.root) };
        // While a step works, what is in the folder is not known for sure.
        let left = self.go_over_the_last(known, !busy && !own_folder && elsewhere.is_none());
        let (job, last) = self.view();
        let busy = busy || job.is_some();
        let mut install = known.install.clone().with_left(&known.root, &left);
        // Its files may be in place and the test of them has failed: the step is offered again all the same.
        if last.as_ref().is_some_and(JobEnd::failed_at_llm) && installs_the_model(&known.root) {
            install.llm.get_or_insert_with(|| LlmOffer::of(choice));
        }
        Setup {
            job,
            last,
            closed: if own_folder { Some(Closed::OwnFolder) } else { setup_plan::closed(servers, can_sleep, busy, elsewhere) },
            needs_sleep: !busy && can_sleep && servers == Servers::Up,
            install,
            folder: known.folder.clone(),
            unfinished: known.unfinished,
            repair: known.repair.clone(),
        }
    }

    pub fn log(&self) -> Option<PathBuf> {
        self.lock().log.clone()
    }

    /// What Windows does when the launcher dies.
    #[cfg(test)]
    pub fn lose_the_lock(&self) {
        self.lock().lock = None;
    }

    /// The world was started after it: its words are over.
    pub fn forget(&self) {
        self.drop_last(&mut self.told());
    }

    /// Before anything else is done with a folder: a launcher that was closed may have left a step at work here, and one that is open may
    /// be closed at any moment. The locks of the steps are not touched before this is known.
    pub fn take_over(self: &Arc<Self>, root: &Path, outside: &Arc<dyn Outside>, sleeper: &Arc<Sleeper>) {
        let mut told = self.told();
        // Begun while this look waited for its turn.
        if self.root().is_none() {
            let elsewhere = self.look_at_the_record(&mut told, root, outside, sleeper);
            self.strangers.told_by_record(root, elsewhere);
        }
    }

    /// Some - its step works, and not for this launcher: the record is left as it is, and the next look comes back to it.
    fn look_at_the_record(
        self: &Arc<Self>,
        told: &mut Told,
        root: &Path,
        outside: &Arc<dyn Outside>,
        sleeper: &Arc<Sleeper>,
    ) -> Option<Stranger> {
        let record = setup_record::read(root);
        if JobLock::is_held(root) {
            // Before its first step the other launcher has no record, and nobody knows what comes: the server then.
            return Some(record.map_or(Stranger::Server, |record| record.stranger()));
        }
        let is_told = |record: &Record| told.as_ref().is_some_and(|(of, one)| of == root && one == record);
        if record.is_none_or(|record| is_told(&record)) {
            return None;
        }
        // Not given: another launcher was quicker, and the next look will tell of it.
        let lock = JobLock::take(root).ok()?;
        // Whoever had the lock a moment ago may have changed it.
        let record = setup_record::read(root)?;
        let commit = record.commit.clone();
        match takeover::look(root, record, &**outside) {
            Found::Goes { progress, order, step, fallen } => {
                let log = Some(step.screen.clone());
                *told = None;
                *self.lock() =
                    State { work: Some(*progress), root: root.to_path_buf(), last: None, log, lock: Some(lock), recorded: true };
                // Without a thread the next look tries once more.
                let _ = self.spawn(root, order, Some(UnderWay { step, commit, fallen }), outside.clone(), sleeper.clone());
            }
            Found::Over { end, log, record } => {
                // Of a work that broke off it is told until it is done, also by the next launcher.
                *told = matches!(end.result, JobResult::Broken { .. }).then(|| (root.to_path_buf(), record));
                if told.is_none() {
                    setup_record::forget(root);
                }
                *self.lock() = State { root: root.to_path_buf(), last: Some(end), log, ..State::default() };
            }
            Found::Elsewhere(step) => return Some(step),
            Found::Unknown => {}
        }
        None
    }

    /// Err - another launcher works here, or Windows gave no lock or no thread. One at a time: with one at work nothing is begun.
    pub fn begin(
        self: &Arc<Self>,
        root: &Path,
        order: Order,
        outside: Arc<dyn Outside>,
        sleeper: Arc<Sleeper>,
    ) -> Result<(), StepFailure> {
        let mut told = self.told();
        if self.root().is_some() {
            return Ok(());
        }
        let lock = JobLock::take_patiently(root)
            .map_err(|error| if is_taken(&error) { StepFailure::plain(FailureKind::Busy) } else { not_started(error) })?;
        if told.as_ref().is_some_and(|(of, _)| of == root) {
            erase(&mut told, &lock);
        }
        *told = None;
        let work = Progress::new(order.kind, &order.stages(), Instant::now());
        *self.lock() = State { work: Some(work), root: root.to_path_buf(), lock: Some(lock), ..State::default() };
        self.spawn(root, order, None, outside, sleeper).map_err(not_started)
    }

    /// `under_way` - the first step of the order works already.
    fn spawn(
        self: &Arc<Self>,
        root: &Path,
        order: Order,
        under_way: Option<UnderWay>,
        outside: Arc<dyn Outside>,
        sleeper: Arc<Sleeper>,
    ) -> io::Result<()> {
        let worker = Worker { job: self.clone(), root: root.to_path_buf(), order, outside, sleeper };
        let started = std::thread::Builder::new().name("setup".into()).spawn(move || worker.run(under_way));
        if started.is_err() {
            *self.lock() = State { root: root.to_path_buf(), ..State::default() };
        }
        started.map(drop)
    }
}

fn not_started(error: io::Error) -> StepFailure {
    StepFailure { kind: FailureKind::NotStarted, details: Some(error.to_string()) }
}

/// Err - a step works in this folder, or Windows does not tell.
pub fn no_other_step(root: &Path, outside: &dyn Outside) -> Result<(), StepFailure> {
    let lines = outside.powershells();
    let lines = lines.map_err(|error| StepFailure { kind: FailureKind::Closed, details: Some(error.to_string()) })?;
    if a_step_runs(&lines, root).is_some() {
        return Err(StepFailure::plain(FailureKind::Busy));
    }
    Ok(())
}

/// A step at work: just started, or found by its record.
pub struct AtWork {
    going: Box<dyn Going>,
    /// When its log was written last before it.
    before: Option<SystemTime>,
    pub screen: PathBuf,
    log: PathBuf,
    /// The screen, read as far as it has been heard.
    file: Option<fs::File>,
}

impl AtWork {
    pub fn new(root: &Path, run: &Run, going: Box<dyn Going>, before: Option<SystemTime>) -> Self {
        let (screen, log) = (root.join(run.step.screen), root.join(run.step.log));
        Self { going, before, file: open_shared(&screen).ok(), screen, log }
    }

    /// What is new on the screen.
    pub fn hear(&mut self) -> Vec<u8> {
        let mut bytes = Vec::new();
        if let Some(file) = &mut self.file {
            // What was read before an error is kept, the rest comes next time.
            let _ = file.read_to_end(&mut bytes);
        }
        bytes
    }
}

/// The work of a launcher that was closed, at the step that works.
struct UnderWay {
    step: AtWork,
    /// Of the folder before the work.
    commit: Option<String>,
    /// What had failed beside the server before the step.
    fallen: Option<Fallen>,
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
    fn run(self, under_way: Option<UnderWay>) {
        // Whatever happens here, the page must not be left with a work that never ends.
        let result = catch_unwind(AssertUnwindSafe(|| self.go(under_way)));
        let (result, also) = result.unwrap_or_else(|_| (self.failed(StepFailure::plain(FailureKind::Failed)), None));
        let is_busy = |failure: &StepFailure| failure.kind == FailureKind::Busy;
        let met = matches!(&result, JobResult::Failed { failure, .. } if is_busy(failure));
        if met || also.as_ref().is_some_and(|fallen| is_busy(&fallen.failure)) {
            self.job.met_a_stranger();
        }
        let mut state = self.job.lock();
        // One this work has not written is of a launcher that died a moment ago, and its step may work.
        if state.recorded {
            setup_record::forget(&self.root);
        }
        let now = Instant::now();
        state.last = state.work.take().map(|progress| JobEnd {
            kind: self.order.kind,
            result,
            also,
            stages: progress.stages(now),
            seconds: progress.seconds(now),
        });
        state.lock = None;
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

    /// What comes before the first step; Some - it will not be.
    fn prepare(&self) -> Option<JobResult> {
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
                return Some(JobResult::NotFit { why });
            }
            self.progress(|progress, now| progress.end(now));
        }
        if self.order.asleep {
            self.progress(|progress, now| progress.begin(&[StageId::Asleep], now));
            if let Some(why) = self.put_to_sleep() {
                self.progress(|progress, now| progress.fail(now));
                return Some(JobResult::NotAsleep { why });
            }
            self.progress(|progress, now| progress.end(now));
        }
        None
    }

    fn go(&self, under_way: Option<UnderWay>) -> (JobResult, Option<Fallen>) {
        let version = || project_git::look(&self.root).sha().map(str::to_string);
        let (mut at_work, before, mut fallen) = match under_way {
            Some(UnderWay { step, commit, fallen }) => (Some(step), commit, fallen),
            None => {
                if let Some(result) = self.prepare() {
                    return (result, None);
                }
                (None, version(), None)
            }
        };
        let mut runs = VecDeque::from(self.order.runs.clone());
        while let Some(run) = runs.pop_front() {
            // Whatever the server needed is done and has ended well: a failure of it does not come this far.
            if only_aside([&run].into_iter().chain(&runs)) {
                self.progress(|progress, _| progress.go_to_background());
            }
            // The one found by its record is in the progress already.
            let step = at_work.take().map_or_else(|| self.begin(&run, before.as_deref()), Ok);
            if let Err(failure) = step.and_then(|step| self.follow(&run, step)) {
                let result = self.failed(failure);
                match result {
                    // The next one of the two does not need this one.
                    JobResult::Failed { stage, failure } if stage.is_aside() && !runs.is_empty() => {
                        fallen = Some(Fallen { stage, failure });
                        continue;
                    }
                    result => return settle(result, fallen),
                }
            }
            self.progress(|progress, now| progress.end(now));
            // Step 01 may have set the server aside: what was planned after it is not all that is missing now.
            let (true, Some(next)) = (self.changes_the_plan(&run), runs.front()) else {
                continue;
            };
            match self.rest_after_core(&stages_of(&runs)) {
                Ok(stages) => {
                    self.progress(|progress, _| progress.replan(&stages));
                    runs = runs_of(&stages).into();
                }
                Err(failure) => {
                    self.progress(|progress, now| progress.begin(&next.stages, now));
                    return (self.failed(failure), None);
                }
            }
        }
        settle(JobResult::Done { changed: self.order.kind == JobKind::Install || version() != before }, fallen)
    }

    /// A rebuild makes only what it was asked for, unless step 01 has taken the server away.
    fn changes_the_plan(&self, run: &Run) -> bool {
        let is_core = run.stages.iter().any(|stage| matches!(stage, StageId::Core | StageId::CoreFresh));
        is_core && (self.order.kind != JobKind::Rebuild || schema(&self.root, Log::AtRest) == Schema::NoServer)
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
        // Asked by the rule of the offer: the project may have become an older one since.
        let is_llm = run.stages.iter().any(|stage| stage.is_llm());
        let is_aside = only_aside([run]);
        if !self.root.join(file).is_file() || (is_llm && !installs_the_model(&self.root)) {
            return Err(StepFailure { kind: FailureKind::NoStep, details: Some(file.to_string()) });
        }
        // An installation taken over from another launcher comes here without a press.
        let makes_server = !is_aside && !run.stages.contains(&StageId::Replace);
        let unfinished = is_unfinished(&self.root);
        // Another world is on its way: only its own work goes on, or an update that first puts the files of the project right.
        let is_own = is_aside || self.order.kind.moves_the_world() || (unfinished && !makes_server);
        if (makes_server && unfinished) || (!is_own && repair_plan::pending(&self.root).is_some()) {
            return Err(StepFailure::plain(FailureKind::Closed));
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

    /// `commit` - of the folder before the work.
    fn begin(&self, run: &Run, commit: Option<&str>) -> Result<AtWork, StepFailure> {
        self.progress(|progress, now| progress.begin(&run.stages, now));
        self.may_begin(run)?;
        let (screen, log) = (self.root.join(run.step.screen), self.root.join(run.step.log));
        if let Some(folder) = screen.parent() {
            fs::create_dir_all(folder).map_err(not_started)?;
        }
        let before = written(&log);
        let going = self.outside.start_step(&self.root, run, &screen).map_err(not_started)?;
        // At once: the launcher may be closed at any moment, and without the record the next one knows nothing of the step.
        let record = going.identity().and_then(|process| {
            self.progress(|progress, _| Record::of(progress, run, process, before, commit.map(str::to_string)))
        });
        setup_record::keep(&self.root, record.as_ref());
        let mut state = self.job.lock();
        state.recorded = true;
        state.log = Some(screen);
        drop(state);
        Ok(AtWork::new(&self.root, run, going, before))
    }

    /// Until the step ends.
    fn follow(&self, run: &Run, mut step: AtWork) -> Result<(), StepFailure> {
        let code = loop {
            // Asked before the reading: after its end the step says nothing more.
            let code = step.going.code();
            self.look(&step.hear());
            match code {
                Ok(None) => std::thread::sleep(LOOK),
                Ok(Some(code)) => break code,
                Err(error) => return Err(StepFailure { kind: FailureKind::Failed, details: Some(error.to_string()) }),
            }
        };
        // The step is over: its log may be read.
        if written(&step.log).is_some() {
            self.job.lock().log = Some(step.log.clone());
        }
        judge(run.step, code, step.before, &step.log, &step.screen).map_or(Ok(()), Err)
    }

    /// `said` - what is new on the screen; and the size of what is being downloaded.
    fn look(&self, said: &[u8]) {
        let grows = self.progress(|progress, now| {
            progress.hear(said, now);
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
    // One of a download that broke off long ago may lie beside it.
    let last_part = |folder: &str, start: &str| {
        let is_part = |name: &str| name.starts_with(start) && name.to_ascii_lowercase().ends_with(".part");
        let parts = fs::read_dir(root.join(folder)).ok()?.flatten().filter(|entry| is_part(&entry.file_name().to_string_lossy()));
        parts.filter_map(|entry| look(entry.path())).max_by_key(|meta| meta.modified().ok())
    };
    let meta = match file {
        Growing::File(file) => look(root.join(file)),
        Growing::Parts(folder) => last_part(folder, ""),
        Growing::Named { folder, start } => last_part(folder, start),
    };
    meta.map(|meta| meta.len())
}
