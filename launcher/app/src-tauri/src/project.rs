// The answer of the commands of the page. A check, a start or a step of the setup (all but the report) runs alone: a second call
// waits for the first one. So two clicks start one world - the second sees the first - and the world never starts while its
// settings change or its database stops.

use std::collections::BTreeMap;
use std::ffi::OsStr;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, MutexGuard, PoisonError, TryLockError};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use serde::Serialize;

use crate::author_settings::{self, ApiMemo, AuthorSettings, Outcome, Rejected, ScreenState, SettingAnswer, World};
use crate::hidden_step::{self, FailureKind, Step, StepFailure};
use crate::launch;
use crate::llm_slots::{self, LlmSlots, LogMemo};
use crate::local_db;
use crate::local_http::Request;
use crate::memory::{self, Limit, MemoryQuestion, Parts, WorldMemory};
use crate::outside::Outside;
use crate::pages::{self, Page, Pages, PagesState};
use crate::project_git;
use crate::report::{self, Report, ReportState};
use crate::root::{find_root, ProjectRoot};
use crate::running::{self, Activity, Answers, ModelService, Observed, Running, CHAT_MODEL_PORT, MEMORY_MODEL_PORT};
use crate::server_memory::{self, Change, ErrorMemo, ServerMemory, VARIANTS};
use crate::server_rates::{self, ServerRates};
use crate::setup_job::{self, Known, Setup, SetupJob};
use crate::setup_plan::{self, Channel, Servers, Wish, GEODATA_SOURCE};
use crate::sleep_view::SleepView;
use crate::sleeper::{Place, Sleeper};
use crate::state::build_record::HashMemo;
use crate::state::{memory_model_bytes, Component, Log, Places};
use crate::step_lock::step_runs;
use crate::update_check::{self, UpdateAnswer};
use crate::verdict::{judge, Action, Facts, Verdict};
use crate::wake::Wake;
use crate::world_action::{self, ActionAnswer, WorldAction};
use crate::world_part::Kind;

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
    /// Whether the memory is enough for the world; only while the world can be woken. None - not known.
    pub memory: Option<WorldMemory>,
    /// How the world is put to sleep or restarted, and whether it can be; None without a project folder.
    pub sleep: Option<SleepView>,
    /// The four below are None without a project folder.
    pub server_memory: Option<ServerMemory>,
    pub server_rates: Option<ServerRates>,
    pub pages: Option<Pages>,
    pub report: Option<Report>,
    /// The slots of the bot AI model; None without a project folder or without the model.
    pub llm_slots: Option<LlmSlots>,
    /// Only in the answer of wake_world: nothing was started, the player is asked first.
    pub memory_question: Option<MemoryQuestion>,
    /// Only in the answer of a command that ran a step of the setup: the step did not go well.
    /// So is an installation or an update that was not begun.
    pub step_failure: Option<StepFailure>,
    /// The installation and the update; None without a project folder.
    pub setup: Option<Setup>,
}

/// The logs of the steps.
const SETUP_LOGS: &str = r"setup\logs";

/// The page looks once a second while the world falls asleep; without a look for longer than this the launcher looks itself.
const NEGLECTED: Duration = Duration::from_millis(1500);

/// What the checks remember between them.
#[derive(Default)]
struct Memo {
    hashes: HashMemo,
    errors: ErrorMemo,
    model_log: LogMemo,
    database: local_db::Alone,
    /// The last look at the files the steps write: while a step runs they are not opened (setup_job.rs).
    known: Option<Known>,
}

pub struct Inspector {
    version: String,
    given_root: Option<PathBuf>,
    start: PathBuf,
    outside: Arc<dyn Outside>,
    /// Held for a whole check, start or change of the server memory.
    memo: Mutex<Memo>,
    /// Held only while the servers are looked at: the window asks too, and it cannot wait for a check or for a start.
    wake: Mutex<Wake>,
    /// Held while a report is made: minutes, so it is apart from the rest.
    report: Mutex<()>,
    /// Held while the settings of the bots are read or written: never inside a check, so a start never waits for the web server.
    api: Mutex<ApiMemo>,
    /// Held while an action of the world is under way: a test of the cloud takes up to two minutes, so it is apart from `api`.
    action: Mutex<()>,
    /// Puts the world to sleep and restarts it. It has locks of its own, and the thread of the window only asks whether it is busy.
    sleeper: Arc<Sleeper>,
    /// The installation and the update: on a thread and with a lock of their own.
    setup: Arc<SetupJob>,
    /// Held while GitHub is asked for a new version; when the last answer came, and what it was.
    update: Mutex<Option<(Instant, UpdateAnswer)>>,
}

/// What both locks keep stays usable after a panic: it is changed in one go.
fn lock<T>(mutex: &Mutex<T>) -> MutexGuard<'_, T> {
    mutex.lock().unwrap_or_else(PoisonError::into_inner)
}

impl Inspector {
    /// `start` - the folder of the exe: the project is looked for from it upwards unless a root is given.
    pub fn new(version: &str, given_root: Option<PathBuf>, start: PathBuf, outside: impl Outside + 'static) -> Self {
        Self {
            version: version.to_string(),
            given_root,
            start,
            outside: Arc::new(outside),
            memo: Mutex::default(),
            wake: Mutex::default(),
            report: Mutex::default(),
            api: Mutex::default(),
            action: Mutex::default(),
            sleeper: Arc::default(),
            setup: Arc::default(),
            update: Mutex::default(),
        }
    }

    /// While a step replaces the files of the folder, the mark it is known by may be missing for a moment.
    fn root(&self) -> ProjectRoot {
        match self.setup.root() {
            Some(path) => ProjectRoot::Found { path },
            None => find_root(self.given_root.as_deref(), &self.start),
        }
    }

    /// A step changes the server. The locks of the steps are not even touched while one of ours runs: it takes its lock with one try.
    fn updating(&self, root: &Path) -> bool {
        self.setup.busy() || step_runs(root)
    }

    pub fn inspect(&self) -> ProjectState {
        self.check(&mut lock(&self.memo))
    }

    /// Starts the world if the fresh check allows it. Otherwise nothing is started, and the answer says why.
    /// `anyway` - the player knows that the memory may be not enough. It answers this one question and opens nothing else.
    pub fn wake_world(&self, anyway: bool) -> Result<ProjectState, String> {
        let mut memo = lock(&self.memo);
        let mut state = self.check(&mut memo);
        let (ProjectRoot::Found { path }, Some(Action::Wake)) = (&state.root, state.verdict.action) else {
            return Ok(state);
        };
        if let Some(memory) = state.memory.filter(|memory| memory.short && !anyway) {
            let programs = memory::heaviest(&self.outside.programs(), std::process::id());
            state.memory_question = Some(MemoryQuestion { memory, programs });
            return Ok(state);
        }
        // The check may have waited half a second for a silent model: one more look right before the start.
        let Some(before) = self.take_the_start(path) else {
            return Ok(self.check(&mut memo));
        };
        let started = self.outside.wake(path);
        // The minute for the server counts from here: the question may have taken long.
        let wake = if started.is_ok() { Wake::Asked(Instant::now()) } else { before };
        *lock(&self.wake) = wake;
        started.map_err(|error| error.to_string())?;
        self.sleeper.forget();
        self.setup.forget();
        // "Waking" already, by what was remembered.
        Ok(self.check(&mut memo))
    }

    /// Nothing of the server runs this very moment, and no step of the setup changes it.
    fn server_rests(&self, root: &Path) -> bool {
        let (game, login) = running::servers(&self.outside.observe());
        game.activity == Activity::Stopped && login.activity == Activity::Stopped && !self.updating(root)
    }

    /// Remembers the start if nothing stands in its way this very moment, and tells what was remembered before. Before the start
    /// itself: Windows may ask the player something first, and the window may be closed meanwhile.
    fn take_the_start(&self, root: &Path) -> Option<Wake> {
        let mut wake = lock(&self.wake);
        let free = !self.sleeper.busy() && self.server_rests(root) && !local_db::busy(root);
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

    /// `variant` - its number in VARIANTS: nothing else of the page gets into the step.
    pub fn set_server_memory(&self, variant: usize) -> Result<ProjectState, String> {
        let gb = VARIANTS.get(variant).ok_or_else(|| format!("no variant {variant} of the server memory"))?;
        self.change_server_memory(Change::Set(*gb))
    }

    pub fn undo_server_memory(&self) -> Result<ProjectState, String> {
        self.change_server_memory(Change::Undo)
    }

    /// Runs the step if the fresh check allows it; the answer is what the file says after it, not what was asked for.
    fn change_server_memory(&self, change: Change) -> Result<ProjectState, String> {
        let mut memo = lock(&self.memo);
        let mut state = self.check(&mut memo);
        let ProjectRoot::Found { path } = &state.root else {
            return Ok(state);
        };
        let allowed = state.server_memory.as_ref().is_some_and(|memory| memory.allows(change));
        // The same last look as before a start.
        if !allowed || !self.server_rests(path) {
            state = self.check(&mut memo);
            state.step_failure = Some(StepFailure::plain(FailureKind::Closed));
            return Ok(state);
        }
        Ok(self.after_step(&mut memo, path, &change.step(), server_memory::LOG, change.finished()))
    }

    /// Runs a step that writes a log and checks again: the answer is what the files say after it, not what was asked for.
    fn after_step(&self, memo: &mut Memo, path: &Path, step: &Step, log: &str, finished: &str) -> ProjectState {
        let log = path.join(log);
        let before = hidden_step::written(&log);
        let end = self.outside.run_step(path, step);
        let failure = hidden_step::failure(end, &log, before, finished);
        ProjectState { step_failure: failure, ..self.check(memo) }
    }

    /// `values` - the numbers for the file by their keys: server_rates::Change::of lets only plain numbers into the step.
    pub fn set_server_rates(&self, values: &BTreeMap<String, String>) -> Result<ProjectState, String> {
        self.change_server_rates(&server_rates::Change::of(values)?)
    }

    pub fn undo_server_rates(&self) -> Result<ProjectState, String> {
        self.change_server_rates(&server_rates::Change::Undo)
    }

    /// Runs step 33 if the fresh check allows it. The world may live: the server reads the file only at its start.
    fn change_server_rates(&self, change: &server_rates::Change) -> Result<ProjectState, String> {
        let mut memo = lock(&self.memo);
        let mut state = self.check(&mut memo);
        let ProjectRoot::Found { path } = &state.root else {
            return Ok(state);
        };
        if !state.server_rates.as_ref().is_some_and(|rates| rates.allows(change)) {
            state.step_failure = Some(StepFailure::plain(FailureKind::Closed));
            return Ok(state);
        }
        Ok(self.after_step(&mut memo, path, &change.step(), server_rates::LOG, server_rates::FINISHED))
    }

    /// Runs step 30 if the fresh check allows it. `slots` - only one of llm_slots::VARIANTS gets into the step; the answer is what
    /// the file says after it, not what was asked for. The world may live: the model reads the file only at its start.
    pub fn set_llm_slots(&self, slots: u32) -> Result<ProjectState, String> {
        let change = llm_slots::Change::of(slots).ok_or_else(|| format!("no variant {slots} of the slots"))?;
        let mut memo = lock(&self.memo);
        let mut state = self.check(&mut memo);
        let ProjectRoot::Found { path } = &state.root else {
            return Ok(state);
        };
        if !state.llm_slots.as_ref().is_some_and(|slots| slots.locked.is_none()) {
            state.step_failure = Some(StepFailure::plain(FailureKind::Closed));
            return Ok(state);
        }
        Ok(self.after_step(&mut memo, path, &change.step(), llm_slots::LOG, llm_slots::FINISHED))
    }

    /// Stops the database of this folder if the fresh check says that it stayed at work without the world.
    pub fn stop_database(&self) -> Result<ProjectState, String> {
        let mut memo = lock(&self.memo);
        let mut state = self.check(&mut memo);
        let ProjectRoot::Found { path } = &state.root else {
            return Ok(state);
        };
        let stuck = state.running.database.local.as_ref().is_some_and(|local| local.stuck);
        let look = || {
            let (seen, wake) = self.look_at_servers();
            local_db::look(path, &seen, wake.under_way(), self.updating(path))
        };
        // The same last look as before a start: the world may have been woken by hand meanwhile.
        let Some(pid) = look().and_then(|look| look.alone).filter(|_| stuck) else {
            state = self.check(&mut memo);
            state.step_failure = Some(StepFailure::plain(FailureKind::Closed));
            return Ok(state);
        };
        let before = local_db::log_length(path);
        let end = self.outside.run_step(path, &local_db::stop_step());
        let still_works = look().is_some_and(|look| look.pid == Some(pid));
        let failure = local_db::stop_failure(end, path, before, still_works);
        state = self.check(&mut memo);
        state.step_failure = failure;
        Ok(state)
    }

    /// Sets up what is missing. `sleep` - the player agrees to put the world to sleep first. Does not wait for the end of it.
    pub fn install_server(&self, sleep: bool) -> ProjectState {
        self.set_up(Wish::Install, sleep)
    }

    /// `channel` - only for a folder from a ZIP, which has none of its own.
    pub fn update_project(&self, sleep: bool, channel: Option<&str>) -> Result<ProjectState, String> {
        let channel = channel.map(|word| Channel::of(word).ok_or("notAChannel")).transpose()?;
        Ok(self.set_up(Wish::Update(channel), sleep))
    }

    fn set_up(&self, wish: Wish, sleep: bool) -> ProjectState {
        let mut memo = lock(&self.memo);
        let state = self.check(&mut memo);
        let (ProjectRoot::Found { path }, Some(setup)) = (&state.root, &state.setup) else {
            return state;
        };
        // The second press of the same button: the work of the first one is what it has asked for.
        if setup.job.as_ref().is_some_and(|job| job.kind == wish.kind()) {
            return state;
        }
        let step_failure = self.begin_job(path, setup, wish, sleep).err();
        ProjectState { step_failure, ..self.check(&mut memo) }
    }

    fn begin_job(&self, root: &Path, setup: &Setup, wish: Wish, sleep: bool) -> Result<(), StepFailure> {
        let plain = StepFailure::plain;
        let Setup { closed, needs_sleep, install, folder, .. } = setup;
        let own_database = local_db::mark(root).is_some();
        let order = setup_plan::order(wish, sleep, *closed, *needs_sleep, own_database, install, folder).map_err(plain)?;
        // Asked only here and before every step: with every check it would be too much.
        setup_job::no_other_step(root, &*self.outside)?;
        // The same last look as before a start.
        let (seen, wake) = self.look_at_servers();
        if !order.asleep && (wake.under_way() || setup_plan::servers(&seen) != Servers::Down) {
            return Err(plain(FailureKind::Closed));
        }
        let begun = self.setup.begin(root, order, self.outside.clone(), self.sleeper.clone());
        begun.map_err(|error| StepFailure { kind: FailureKind::NotStarted, details: Some(error.to_string()) })
    }

    /// Asks GitHub whether there is a new version. Seconds, so no check waits for it. A second question at the same time is not sent:
    /// it gets the answer of the first one.
    pub fn check_update(&self) -> UpdateAnswer {
        let asked = Instant::now();
        let mut last = lock(&self.update);
        if let Some((_, answer)) = last.as_ref().filter(|(at, _)| *at > asked) {
            return answer.clone();
        }
        let answer = match self.root() {
            ProjectRoot::Found { path } if !self.updating(&path) && !local_db::lock_is_held(&path) => {
                update_check::check(&path, &project_git::look(&path), &*self.outside)
            }
            _ => UpdateAnswer::closed(),
        };
        *last = Some((Instant::now(), answer.clone()));
        answer
    }

    /// Opens the log of the step that runs or ran last, or the folder of the logs.
    pub fn open_setup_log(&self) -> Result<ProjectState, String> {
        self.open_of_project(|root| {
            let log = self.setup.log().filter(|log| log.is_file());
            // No step has run here yet: there is no folder of the logs either.
            log.or_else(|| Some(root.join(SETUP_LOGS)).filter(|folder| folder.is_dir())).unwrap_or_else(|| root.join("setup"))
        })
    }

    /// Where the player puts the archive with the geodata.
    pub fn open_geodata_folder(&self) -> Result<ProjectState, String> {
        self.open_of_project(|root| {
            let folder = Some(root.join(GEODATA_SOURCE)).filter(|folder| folder.is_dir());
            folder.unwrap_or_else(|| root.to_path_buf())
        })
    }

    fn open_of_project(&self, target: impl FnOnce(&Path) -> PathBuf) -> Result<ProjectState, String> {
        let state = self.check(&mut lock(&self.memo));
        if let ProjectRoot::Found { path } = &state.root {
            self.outside.open(target(path).as_os_str()).map_err(|error| error.to_string())?;
        }
        Ok(state)
    }

    /// Opens a page of the game server in the browser if the fresh check finds it there.
    pub fn open_page(&self, page: Page) -> Result<ProjectState, String> {
        let state = self.check(&mut lock(&self.memo));
        if let Some(Pages { state: PagesState::Open, port: Some(port), .. }) = &state.pages {
            self.outside.open(OsStr::new(&page.address(*port))).map_err(|error| error.to_string())?;
        }
        Ok(state)
    }

    pub fn open_logs(&self) -> Result<ProjectState, String> {
        let state = self.check(&mut lock(&self.memo));
        if let ProjectRoot::Found { path } = &state.root {
            if let Some(folder) = report::logs_folder(path) {
                self.outside.open(folder.as_os_str()).map_err(|error| error.to_string())?;
            }
        }
        Ok(state)
    }

    /// Makes and opens the report; None - it went well. The checks and the start of the world go on meanwhile.
    pub fn make_report(&self) -> Option<StepFailure> {
        let _alone = match self.report.try_lock() {
            Ok(alone) => alone,
            Err(TryLockError::Poisoned(left)) => left.into_inner(),
            Err(TryLockError::WouldBlock) => return Some(StepFailure::plain(FailureKind::Busy)),
        };
        let closed = Some(StepFailure::plain(FailureKind::Closed));
        let ProjectRoot::Found { path } = self.root() else {
            return closed;
        };
        report::refresh(&path);
        let Some(last) = report::last_record(&path).filter(|_| report::look(&path).state == ReportState::Ready) else {
            return closed;
        };
        let before = report::last_report(&path);
        let end = self.outside.run_step(&path, &report::step(report::hours(SystemTime::now(), last)));
        report::failure(end, before, report::last_report(&path))
    }

    /// The settings of the bots now: a fresh look at the servers and at the pages, no full check.
    pub fn author_settings(&self) -> AuthorSettings {
        let mut memo = lock(&self.api);
        let Some((root, pages, pid)) = self.api_world() else {
            return AuthorSettings::plain(ScreenState::NoRoot);
        };
        let world = World { root: &root, pages: &pages, pid };
        author_settings::look(&world, &|request| self.outside.module_api(request), &mut memo)
    }

    /// Writes one key on a live world of this folder; the answer has the fresh list. Err - nothing was sent: the key is not one
    /// of the list, or the value is not one line.
    pub fn set_author_setting(&self, key: &str, value: &str) -> Result<SettingAnswer, String> {
        let mut memo = lock(&self.api);
        let Some((root, pages, pid)) = self.api_world() else {
            return Ok(SettingAnswer { outcome: Outcome::Closed, settings: AuthorSettings::plain(ScreenState::NoRoot) });
        };
        let world = World { root: &root, pages: &pages, pid };
        // The code of the reason: the page has its words.
        author_settings::write(&world, key, value, &|request| self.outside.module_api(request), &mut memo)
            .map_err(|rejected| rejected.code().to_string())
    }

    /// One action of the world, only on the server of this folder. Err - nothing was sent: the action is not one of the list, or
    /// another one is under way (it is not waited for).
    pub fn world_action(&self, action: serde_json::Value) -> Result<ActionAnswer, String> {
        let code = |rejected: Rejected| rejected.code().to_string();
        let action = WorldAction::of(action).map_err(code)?;
        if action.is_of_the_sleep() {
            return Err(code(Rejected::NotAnAction));
        }
        let _alone = match self.action.try_lock() {
            Ok(alone) => alone,
            Err(TryLockError::Poisoned(left)) => left.into_inner(),
            Err(TryLockError::WouldBlock) => return Err(code(Rejected::Busy)),
        };
        let ask = |request: &Request| self.outside.module_api(request);
        // The lock of the settings only for the look at the server: they are read and written while the action goes on.
        let port = {
            let mut memo = lock(&self.api);
            let Some((root, pages, pid)) = self.api_world() else {
                return Ok(ActionAnswer::plain(Outcome::Closed));
            };
            author_settings::live_port(&World { root: &root, pages: &pages, pid }, &ask, &mut memo)
        };
        Ok(match port {
            Ok(port) => world_action::run(&action, port, &ask),
            Err(closed) => ActionAnswer::plain(closed.outcome),
        })
    }

    /// A deed of the sleeper between two checks: the page sees what the world came to at once.
    fn with_sleeper(&self, deed: impl FnOnce(&Sleeper, Place)) -> ProjectState {
        let mut memo = lock(&self.memo);
        if let ProjectRoot::Found { path } = self.root() {
            deed(&self.sleeper, Place { root: &path, outside: &*self.outside });
        }
        self.check(&mut memo)
    }

    /// Asks the server to stop the world and follows it: when the game server has gone, the rest of this folder is ended.
    /// `close` - the window closes itself then. What stands in its way is in the answer.
    pub fn sleep_world(&self, close: bool) -> ProjectState {
        self.begin_sleep(Kind::Stop, close)
    }

    /// Asks the server to restart itself; nothing else is touched.
    pub fn restart_world(&self) -> ProjectState {
        self.begin_sleep(Kind::Restart, false)
    }

    /// Not while the server is set up or updated: that work puts the world to sleep itself.
    fn begin_sleep(&self, goal: Kind, close: bool) -> ProjectState {
        self.with_sleeper(|sleeper, place| {
            if !self.setup.busy() {
                sleeper.begin(place, goal, close);
            }
        })
    }

    pub fn cancel_world_stop(&self) -> ProjectState {
        self.with_sleeper(|sleeper, place| sleeper.cancel(place))
    }

    /// The answer to the question about a server that does not end. `force` - it is ended, and what it has not written is lost.
    pub fn answer_stuck(&self, force: bool) -> ProjectState {
        self.with_sleeper(|sleeper, place| sleeper.answer(place, force))
    }

    /// The world goes on falling asleep, the window stays.
    pub fn keep_launcher_open(&self) -> ProjectState {
        self.with_sleeper(|sleeper, _| sleeper.keep_open())
    }

    /// From a thread of its own every second: the page of a hidden window may be asleep itself. Whether the window has to close now.
    pub fn look_after_the_sleep(&self) -> bool {
        if self.sleeper.is_neglected(NEGLECTED) {
            if let ProjectRoot::Found { path } = self.root() {
                self.sleeper.look(Place { root: &path, outside: &*self.outside }, &self.look_at_servers().0);
            }
        }
        self.sleeper.takes_the_close()
    }

    /// The folder, the pages as a check judges them, and the game server on its port.
    fn api_world(&self) -> Option<(PathBuf, Pages, Option<u32>)> {
        let ProjectRoot::Found { path } = self.root() else {
            return None;
        };
        let (seen, wake) = self.look_at_servers();
        let game = running::game(&seen);
        // As in a check: a server that stops is not one that starts.
        let activity = match (game.activity, wake) {
            (Activity::Starting, Wake::Stopping(_)) => Activity::Stopping,
            (activity, _) => activity,
        };
        let listener = |port| seen.listener(port, &game.pids);
        let pages = pages::judge(pages::read_port(&path), activity, wake.under_way(), listener);
        let pid = game.pids.first().copied();
        Some((path, pages, pid))
    }

    /// Whether a server works or is on its way up, or is set up right now. Only the servers are looked at: quick enough for the thread of
    /// the window.
    pub fn world_lives(&self) -> bool {
        if self.sleeper.busy() || self.setup.busy() {
            return true;
        }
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

    /// What is in the folder; `writes` - a step may be writing there right now.
    fn know(&self, memo: &mut Memo, places: &Places, writes: bool) -> Known {
        if !writes {
            let known = Known::look(places, &mut memo.hashes, Log::AtRest);
            memo.known = Some(known.clone());
            return known;
        }
        let before = memo.known.as_ref().filter(|known| known.root == places.root).cloned();
        // The launcher was opened in the middle of a step: the logs stay closed, and what is found without them is not remembered.
        before.unwrap_or_else(|| Known::look(places, &mut memo.hashes, Log::BeingWritten))
    }

    /// `busy` - a step works in the folder.
    fn setup_view(&self, known: &Known, seen: &Observed, up: bool, can_sleep: bool, busy: bool) -> Setup {
        let (job, last) = self.setup.view();
        let servers = if up { Servers::Up } else { setup_plan::servers(seen) };
        let busy = busy || job.is_some();
        Setup {
            job,
            last,
            closed: setup_plan::closed(servers, can_sleep, busy),
            needs_sleep: !busy && can_sleep && servers == Servers::Up,
            install: known.install.clone(),
            folder: known.folder.clone(),
            unfinished: known.unfinished,
        }
    }

    fn check(&self, memo: &mut Memo) -> ProjectState {
        let root = self.root();
        let path = match &root {
            ProjectRoot::Found { path } => Some(path.as_path()),
            ProjectRoot::NotFound { .. } => None,
        };
        // Before anything is read: whose logs may be opened depends on it.
        let written = path.is_some_and(|path| self.updating(path));
        // Step 02 keeps this lock too, but only in a folder with a database of its own. Step 32 alone writes none of what is read here.
        let database_step = path.is_some_and(local_db::busy);
        let places = path.map(|path| self.outside.places(path));
        let known = places.as_ref().map(|places| self.know(memo, places, written || database_step));
        let components = known.as_ref().map(|known| known.components.clone()).unwrap_or_default();
        let installed = known.as_ref().map(|known| known.models).unwrap_or_default();
        let missing_files = path.map(launch::missing_files).unwrap_or_default();
        let project_version = known.as_ref().and_then(|known| known.version.clone());
        // After the long part: what runs is as fresh as it can be.
        let (seen, wake) = self.look_at_servers();
        let slept = path.map(|root| self.sleeper.look(Place { root, outside: &*self.outside }, &seen));
        let (sleep, power) = slept.map_or((None, None), |(view, power)| (Some(view), power));
        let updating = written || path.is_some_and(|path| self.updating(path));
        let setup = known.as_ref().map(|known| {
            let up = wake.under_way() || sleep.as_ref().is_some_and(|sleep| sleep.busy);
            let can_sleep = sleep.as_ref().is_some_and(|sleep| sleep.can_sleep);
            self.setup_view(known, &seen, up, can_sleep, updating || local_db::lock_is_held(&known.root))
        });
        let job = setup.as_ref().and_then(|setup| setup.job.as_ref()).map(|job| job.kind);
        let sleep = sleep.map(|sleep| SleepView {
            can_sleep: sleep.can_sleep && job.is_none(),
            can_restart: sleep.can_restart && job.is_none(),
            ..sleep
        });
        let mut running = running::decide(&seen, installed, self.ask_models(&seen));
        if matches!(wake, Wake::Stopping(_)) && running.game_server.activity == Activity::Starting {
            running.game_server.activity = Activity::Stopping;
        }
        let database = path.and_then(|path| local_db::look(path, &seen, wake.under_way(), updating));
        memo.database = memo.database.seen(database.as_ref().and_then(|look| look.alone), Instant::now());
        if let Some(look) = &database {
            running.database = look.service(memo.database.stuck());
        }
        let verdict = judge(Facts {
            root_found: path.is_some(),
            components: &components,
            running: &running,
            wake,
            power,
            job,
            can_install: setup.as_ref().is_some_and(Setup::can_install),
            updating,
            database_busy: database.as_ref().is_some_and(|look| look.busy),
            database_lost: database.as_ref().is_some_and(|look| look.lost),
            missing_files,
        });
        let computer = self.outside.memory();
        let total = computer.map(|computer| computer.total);
        let world = Parts {
            limit: path.map_or(Limit::Unknown, server_memory::read_limit),
            // Only a model that start_llm.bat will start takes its memory.
            memory_model: places.as_ref().and_then(memory_model_bytes).filter(|_| installed.memory_starts),
            chat_model: installed.chat,
            game: true,
        };
        let memory = computer.filter(|_| verdict.action == Some(Action::Wake)).and_then(|computer| {
            // What runs already has its memory, and a model whose port is taken will not start.
            let to_come = |model: &ModelService| matches!(model.service.activity, Activity::Stopped | Activity::Unknown);
            let to_come = Parts {
                memory_model: world.memory_model.filter(|_| to_come(&running.memory_model)),
                chat_model: world.chat_model && to_come(&running.chat_model),
                game: !seen.game_is_open(),
                ..world
            };
            memory::compare(to_come, computer)
        });
        let server_memory = path.map(|root| ServerMemory {
            limit: world.limit,
            total,
            variants: server_memory::variants(total, world),
            can_undo: server_memory::can_undo(root),
            out_of_memory: memo.errors.out_of_memory(root, running.game_server.activity == Activity::Stopped),
            locked: server_memory::lock(&running, wake.under_way(), updating, server_memory::has_step(root), world.limit),
        });
        let pages = path.map(|root| {
            let game_server = running::game(&seen).pids;
            let listener = |port| seen.listener(port, &game_server);
            pages::judge(pages::read_port(root), running.game_server.activity, wake.under_way(), listener)
        });
        let report = path.map(report::look);
        let server_rates = path.map(|root| server_rates::look(root, updating));
        let llm_slots = path
            .filter(|_| installed.chat)
            .map(|root| llm_slots::look(root, llm_slots::model_pid(&seen), &mut memo.model_log, updating));
        ProjectState {
            version: self.version.clone(),
            project_version,
            checked_at: SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_millis() as u64),
            verdict,
            root,
            components,
            running,
            memory,
            sleep,
            server_memory,
            server_rates,
            pages,
            report,
            llm_slots,
            memory_question: None,
            step_failure: None,
            setup,
        }
    }

    #[cfg(test)]
    pub fn sleeper(&self) -> &Sleeper {
        &self.sleeper
    }

    /// As if the database had been left alone that much earlier.
    #[cfg(test)]
    pub fn age_the_database(&self, by: std::time::Duration) {
        let mut memo = lock(&self.memo);
        memo.database = memo.database.older(by);
    }

    #[cfg(test)]
    pub fn hashes_computed(&self) -> usize {
        lock(&self.memo).hashes.computed
    }

    #[cfg(test)]
    pub fn error_logs_read(&self) -> usize {
        lock(&self.memo).errors.read
    }

    #[cfg(test)]
    pub fn model_logs_read(&self) -> usize {
        lock(&self.memo).model_log.read
    }
}
