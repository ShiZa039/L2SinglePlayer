// What the launcher sets up and updates: the stages, the steps of setup\ that make them, what each of them says on the screen, and which
// stages this folder lacks. Only data and rules, nothing is run here: that is setup_job.rs. The steps are not changed for the launcher,
// so their words are repeated here; the test the_words_of_the_steps compares them with the files of setup\.

use std::fs;
use std::path::Path;

use serde::Serialize;

use crate::hidden_step::FailureKind;
use crate::local_db;
use crate::project_git::Folder;
use crate::running::{self, Activity, Java, Observed};
use crate::state::{is_for_the_wizard, local_database_is_broken, schema, Component, Condition, Log, Schema};
use crate::world_part::plain_path;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum StageId {
    /// Whether the new version fits this folder, before anything is touched.
    Look,
    Asleep,
    Download,
    Replace,
    Core,
    Database,
    Schema,
    Bots,
    Geodata,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum PhaseId {
    Look,
    Asleep,
    Checks,
    Git,
    Java,
    Ant,
    Mobius,
    Build,
    DbDownload,
    DbUnpack,
    DbMake,
    UnpackServer,
    DbRoot,
    DbImport,
    Sources,
    Hooks,
    Compile,
    Deploy,
    Rules,
    Geodata,
    Fetch,
    Snapshot,
    Check,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum JobKind {
    Install,
    Update,
}

/// The file that grows while it is downloaded, from the project folder.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Growing {
    File(&'static str),
    /// The `*.part` of a folder.
    Parts(&'static str),
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Load {
    pub file: Growing,
    /// None - the size is not known before the end.
    pub total: Option<u64>,
}

#[derive(Debug, PartialEq, Eq)]
pub struct Phase {
    pub id: PhaseId,
    /// It begins when a line of the screen begins with one of these. The first phase of a step begins with the step.
    pub marks: &'static [&'static str],
    /// Usual seconds, on the computer of the owner.
    pub seconds: u64,
    pub load: Option<Load>,
}

impl Phase {
    /// Only when there is no Git on the computer.
    pub fn optional(&self) -> bool {
        self.id == PhaseId::Git
    }
}

const fn phase(id: PhaseId, marks: &'static [&'static str], seconds: u64) -> Phase {
    Phase { id, marks, seconds, load: None }
}

const fn download(id: PhaseId, marks: &'static [&'static str], seconds: u64, file: Growing, total: Option<u64>) -> Phase {
    Phase { id, marks, seconds, load: Some(Load { file, total }) }
}

/// -ArchiveBytes of steps 28 and 32.
pub const GIT_BYTES: u64 = 52_686_313;
pub const MARIADB_BYTES: u64 = 106_623_921;
const GIT_FILES: Growing = Growing::Parts(r"backup\git");

const LOOK: &[Phase] = &[phase(PhaseId::Look, &[], 3)];
const ASLEEP: &[Phase] = &[phase(PhaseId::Asleep, &[], 45)];
const CORE: &[Phase] = &[
    phase(PhaseId::Checks, &[], 2),
    download(PhaseId::Git, &["  Git not found - running step 28"], 20, GIT_FILES, Some(GIT_BYTES)),
    download(PhaseId::Java, &["===== JDK 27"], 25, Growing::File(r"tools\jdk27.zip"), None),
    download(PhaseId::Ant, &["===== Apache Ant"], 15, Growing::File(r"tools\ant.zip"), None),
    phase(PhaseId::Mobius, &["===== L2J Mobius core"], 30),
    phase(PhaseId::Build, &["===== ant build"], 95),
];
const DATABASE: &[Phase] = &[
    download(PhaseId::DbDownload, &[], 35, Growing::Parts(r"backup\mariadb"), Some(MARIADB_BYTES)),
    phase(PhaseId::DbUnpack, &["Archive: "], 5),
    phase(PhaseId::DbMake, &["Port: "], 30),
];
const SCHEMA: &[Phase] = &[
    phase(PhaseId::UnpackServer, &[], 115),
    phase(PhaseId::DbRoot, &["== 3. MariaDB root login =="], 15),
    phase(PhaseId::DbImport, &["== 7. Import SQL schema =="], 25),
];
const BOTS: &[Phase] = &[
    // The words are those of the update, which runs step 09 itself.
    phase(PhaseId::Sources, &["== Step 09: rebuild"], 4),
    phase(PhaseId::Hooks, &["== 3. Hooks =="], 3),
    phase(PhaseId::Compile, &["== 5. Ant build =="], 100),
    phase(PhaseId::Deploy, &["== 6. Deploy jars =="], 10),
    phase(PhaseId::Rules, &["== 8. Server rules"], 5),
];
const GEODATA: &[Phase] = &[phase(PhaseId::Geodata, &[], 15)];
const DOWNLOAD: &[Phase] = &[
    download(PhaseId::Git, &["Git not found - running step 28"], 20, GIT_FILES, Some(GIT_BYTES)),
    phase(PhaseId::Fetch, &["Downloading branch "], 25),
];
const REPLACE: &[Phase] = &[
    phase(PhaseId::Snapshot, &["== Snapshot and switch", "== Leftovers"], 10),
    phase(PhaseId::Check, &["== Check =="], 5),
];

pub fn phases(stage: StageId) -> &'static [Phase] {
    match stage {
        StageId::Look => LOOK,
        StageId::Asleep => ASLEEP,
        StageId::Download => DOWNLOAD,
        StageId::Replace => REPLACE,
        StageId::Core => CORE,
        StageId::Database => DATABASE,
        StageId::Schema => SCHEMA,
        StageId::Bots => BOTS,
        StageId::Geodata => GEODATA,
    }
}

/// The usual time of the stages; the download of Git is not in it.
pub fn usual_seconds(stages: &[StageId]) -> u64 {
    stages.iter().flat_map(|stage| phases(*stage)).filter(|phase| !phase.optional()).map(|phase| phase.seconds).sum()
}

/// The screen of a step: step 01 has no other log, so it goes under its name, as its .bat does.
const SCREEN: &str = r"setup\logs\launcher_step.log";

/// A step of setup\.
#[derive(Debug, PartialEq, Eq)]
pub struct StepFile {
    /// As in "SETUP 09 FINISHED".
    pub number: &'static str,
    pub file: &'static str,
    pub log: &'static str,
    pub screen: &'static str,
    /// It refuses while any server works on this computer; the others only touch what no server uses, or look themselves.
    pub needs_rest: bool,
}

const fn step(number: &'static str, file: &'static str, log: &'static str, needs_rest: bool) -> StepFile {
    StepFile { number, file, log, screen: SCREEN, needs_rest }
}

const CORE_LOG: &str = r"setup\logs\01_setup.log";
const STEP_CORE: StepFile = StepFile { screen: CORE_LOG, ..step("01", r"setup\01_setup.ps1", CORE_LOG, false) };
const STEP_DATABASE: StepFile = step("32", r"setup\32_local_db.ps1", r"setup\logs\32_local_db.log", false);
const STEP_SCHEMA: StepFile = step("02", r"setup\02_database.ps1", r"setup\logs\02_database.log", false);
const STEP_BOTS: StepFile = step("09", r"setup\09_build_bots.ps1", r"setup\logs\09_build_bots.log", true);
const STEP_GEODATA: StepFile = step("06", r"setup\06_geodata.ps1", r"setup\logs\06_geodata.log", false);
const STEP_UPDATE: StepFile = step("23", r"setup\23_update.ps1", r"setup\logs\23_update.log", true);

/// Whoever runs one of these changes the folder; step 28 is run by 01 and 23.
const FILES: [&str; 7] = [
    STEP_CORE.file,
    STEP_SCHEMA.file,
    STEP_GEODATA.file,
    STEP_BOTS.file,
    STEP_UPDATE.file,
    r"setup\28_git.ps1",
    STEP_DATABASE.file,
];

/// One run of a step.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Run {
    pub step: &'static StepFile,
    pub args: Vec<String>,
    /// The stages it goes through.
    pub stages: Vec<StageId>,
}

/// What a press of the button has come to: the core alone makes it.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Order {
    pub kind: JobKind,
    /// The branch of the update that is looked at before all else.
    pub look: Option<String>,
    /// The world is put to sleep before the first step.
    pub asleep: bool,
    pub runs: Vec<Run>,
}

impl Order {
    pub fn stages(&self) -> Vec<StageId> {
        let before = [self.look.is_some().then_some(StageId::Look), self.asleep.then_some(StageId::Asleep)];
        before.into_iter().flatten().chain(stages_of(&self.runs)).collect()
    }
}

pub fn stages_of<'a>(runs: impl IntoIterator<Item = &'a Run>) -> Vec<StageId> {
    runs.into_iter().flat_map(|run| &run.stages).copied().collect()
}

/// The steps that make these stages of the installation.
pub fn runs_of(stages: &[StageId]) -> Vec<Run> {
    stages.iter().copied().filter_map(run_of).collect()
}

fn run_of(stage: StageId) -> Option<Run> {
    let step = match stage {
        StageId::Core => &STEP_CORE,
        StageId::Database => &STEP_DATABASE,
        StageId::Schema => &STEP_SCHEMA,
        StageId::Bots => &STEP_BOTS,
        StageId::Geodata => &STEP_GEODATA,
        // Of the update: one step makes them all.
        StageId::Look | StageId::Asleep | StageId::Download | StageId::Replace => return None,
    };
    Some(Run { step, args: Vec::new(), stages: vec![stage] })
}

fn update_to(branch: &str) -> Run {
    let args = vec!["-Branch".to_string(), branch.to_string()];
    Run { step: &STEP_UPDATE, args, stages: vec![StageId::Download, StageId::Replace, StageId::Bots] }
}

/// The channel of a folder from a ZIP, as the player has picked it. Only the two an archive is given out from.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Channel {
    Main,
    Stage,
}

impl Channel {
    pub fn of(word: &str) -> Option<Self> {
        match word {
            "main" => Some(Self::Main),
            "stage" => Some(Self::Stage),
            _ => None,
        }
    }

    fn branch(self) -> &'static str {
        match self {
            Self::Main => "main",
            Self::Stage => "stage",
        }
    }
}

/// What the player has pressed.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Wish {
    Install,
    /// The channel counts only for a folder from a ZIP: any other has its own.
    Update(Option<Channel>),
}

impl Wish {
    pub fn kind(self) -> JobKind {
        match self {
            Wish::Install => JobKind::Install,
            Wish::Update(_) => JobKind::Update,
        }
    }
}

/// What lies in geodata_src when the geodata is not installed.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Geodata {
    /// An archive .zip or the files .l2j: step 06 installs them.
    Zip,
    /// Only .l2d: the wizard converts them.
    L2d,
    /// Only .7z or .rar: to be unpacked by hand.
    Packed,
    None,
}

/// Why what is missing cannot be made here. An update is not hindered by it.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum InstallClosed {
    /// The core has to be built, and the path of the folder is not one for that.
    Path,
    /// The project is older than the launcher: it has no file of a step.
    NoStep,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct InstallPlan {
    /// What is missing, in the order it is made. Empty - everything the launcher makes is in place.
    pub stages: Vec<StageId>,
    pub seconds: u64,
    /// None - the geodata is installed.
    pub geodata: Option<Geodata>,
    pub closed: Option<InstallClosed>,
}

/// The two stages of the database. One of the system is not touched, whether its step 02 has finished or not.
fn database_stages(root: &Path, log: Log) -> Vec<StageId> {
    if is_for_the_wizard(root, log) {
        return Vec::new();
    }
    let unfinished = matches!(schema(root, log), Schema::NoServer | Schema::NotFinished);
    let make = local_db::mark(root).map_or(unfinished, |mark| local_database_is_broken(root, mark));
    // Step 32 may take another port, and only step 02 tells it to the server; the tables it finds there are left alone.
    let fill = make || unfinished;
    [make.then_some(StageId::Database), fill.then_some(StageId::Schema)].into_iter().flatten().collect()
}

/// There is no server, and only the wizard can unpack one: the bots and the geodata have nowhere to go.
fn waits_for_the_wizard(root: &Path, log: Log) -> bool {
    is_for_the_wizard(root, log) && schema(root, log) == Schema::NoServer
}

fn install_closed(root: &Path, stages: &[StageId]) -> Option<InstallClosed> {
    let is_here = |run: &Run| root.join(run.step.file).is_file();
    if stages.contains(&StageId::Core) && !path_fits(root) {
        Some(InstallClosed::Path)
    } else if !runs_of(stages).iter().all(is_here) {
        Some(InstallClosed::NoStep)
    } else {
        None
    }
}

/// `components` - of the same look.
pub fn install_plan(root: &Path, components: &[Component], log: Log) -> InstallPlan {
    let lacks = |id: &str| components.iter().any(|one| one.id == id && one.state != Condition::Ok);
    let core = lacks("core");
    let geodata = lacks("geodata").then(|| geodata_source(&root.join(GEODATA_SOURCE)));
    let mut stages = Vec::new();
    stages.extend(core.then_some(StageId::Core));
    stages.extend(database_stages(root, log));
    if !waits_for_the_wizard(root, log) {
        stages.extend((core || lacks("bots")).then_some(StageId::Bots));
        stages.extend((geodata == Some(Geodata::Zip)).then_some(StageId::Geodata));
    }
    InstallPlan { seconds: usual_seconds(&stages), closed: install_closed(root, &stages), stages, geodata }
}

/// What is left to make when the core is made: step 01 may have set the server aside, and all that was in it is missing now. What was
/// `planned` stays: the bots are built anew on a new core whatever their last build was.
pub fn rest_after_core(root: &Path, components: &[Component], log: Log, planned: &[StageId]) -> Result<Vec<StageId>, FailureKind> {
    if waits_for_the_wizard(root, log) {
        return Err(FailureKind::WizardDatabase);
    }
    let missing = install_plan(root, components, log).stages;
    let mut stages = vec![StageId::Database, StageId::Schema, StageId::Bots, StageId::Geodata];
    stages.retain(|stage| planned.contains(stage) || missing.contains(stage));
    Ok(stages)
}

pub const GEODATA_SOURCE: &str = "geodata_src";

/// By the rules of step 06: a .zip is unpacked beside itself into a folder of its name, once; files count in every folder below.
fn geodata_source(folder: &Path) -> Geodata {
    let mut found = Found::default();
    found.look(folder, true);
    match found {
        Found { ready: true, .. } | Found { new_zip: true, .. } => Geodata::Zip,
        Found { l2d: true, .. } => Geodata::L2d,
        Found { packed: true, .. } => Geodata::Packed,
        // Unpacked, and nothing one knows is in it: the step will say what it has found.
        Found { old_zip: true, .. } => Geodata::Zip,
        _ => Geodata::None,
    }
}

#[derive(Default)]
struct Found {
    /// 22_18.l2j
    ready: bool,
    l2d: bool,
    packed: bool,
    new_zip: bool,
    old_zip: bool,
}

impl Found {
    fn look(&mut self, folder: &Path, top: bool) {
        for entry in fs::read_dir(folder).into_iter().flatten().flatten() {
            if self.ready || self.new_zip {
                return;
            }
            // A link is no folder here: it may lead anywhere.
            let Ok(kind) = entry.file_type() else {
                continue;
            };
            let path = entry.path();
            if kind.is_dir() {
                self.look(&path, false);
                continue;
            }
            let name = entry.file_name().to_string_lossy().to_ascii_lowercase();
            let (name, extension) = name.rsplit_once('.').unwrap_or((&name, ""));
            match extension {
                "l2j" => self.ready |= is_region(name),
                "l2d" => self.l2d |= is_region(name),
                "7z" | "rar" => self.packed = true,
                "zip" if top && path.with_extension("").is_dir() => self.old_zip = true,
                "zip" if top => self.new_zip = true,
                _ => {}
            }
        }
    }
}

/// "22_18"
fn is_region(name: &str) -> bool {
    matches!(name.as_bytes(), [a, b, b'_', c, d] if [a, b, c, d].into_iter().all(u8::is_ascii_digit))
}

/// The server can be built in this folder: the rule of step 01 (a space, a letter that is not English, Program Files).
pub fn path_fits(root: &Path) -> bool {
    let path = root.to_string_lossy();
    path.is_ascii() && !path.contains(char::is_whitespace) && !path.to_lowercase().contains(r"\program files")
}

/// The game server and the login server of any folder.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Servers {
    Down,
    Up,
    /// Windows did not say.
    Unknown,
}

pub fn servers(seen: &Observed) -> Servers {
    let (game, login) = running::servers(seen);
    let is = |activity: Activity| game.activity == activity || login.activity == activity;
    // Another program on the port of a server stands in no step's way, but it may be a server Windows does not show.
    let in_doubt = seen.processes.is_none() || seen.java.values().any(|java| *java == Java::Hidden);
    if is(Activity::Running) || is(Activity::Starting) || is(Activity::Stopping) || is(Activity::Silent) {
        Servers::Up
    } else if is(Activity::Unknown) || (is(Activity::Occupied) && in_doubt) {
        Servers::Unknown
    } else {
        Servers::Down
    }
}

/// Why neither the installation nor the update can be begun.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Closed {
    /// The servers work, and they cannot be put to sleep from here.
    World,
    Unknown,
    /// A step works in this folder.
    Busy,
}

/// `can_sleep` - the world of this folder can be put to sleep from here; `busy` - a step works.
pub fn closed(servers: Servers, can_sleep: bool, busy: bool) -> Option<Closed> {
    if busy {
        return Some(Closed::Busy);
    }
    match servers {
        Servers::Unknown => Some(Closed::Unknown),
        Servers::Up if !can_sleep => Some(Closed::World),
        _ => None,
    }
}

/// A press of the button against what the fresh check says. `sleep` - the player has agreed to put the world to sleep; `own_database` -
/// the folder has a database of its own (or a part of one), and a version without step 32 would leave it with a world that does not wake.
pub fn order(
    wish: Wish,
    sleep: bool,
    closed: Option<Closed>,
    needs_sleep: bool,
    own_database: bool,
    plan: &InstallPlan,
    folder: &Folder,
) -> Result<Order, FailureKind> {
    match closed {
        Some(Closed::Busy) => return Err(FailureKind::Busy),
        Some(Closed::World | Closed::Unknown) => return Err(FailureKind::Closed),
        None if needs_sleep && !sleep => return Err(FailureKind::Closed),
        None => {}
    }
    let (kind, asleep) = (wish.kind(), needs_sleep);
    match wish {
        Wish::Install if plan.closed.is_some() || plan.stages.is_empty() => Err(FailureKind::Closed),
        Wish::Install => Ok(Order { kind, look: None, asleep, runs: runs_of(&plan.stages) }),
        Wish::Update(picked) => {
            let branch = match folder {
                Folder::Git { branch, channel: true, .. } => branch.as_str(),
                Folder::Zip => picked.map(Channel::branch).ok_or(FailureKind::Closed)?,
                Folder::Git { .. } | Folder::Own => return Err(FailureKind::Closed),
            };
            let look = own_database.then(|| branch.to_string());
            Ok(Order { kind, look, asleep, runs: vec![update_to(branch)] })
        }
    }
}

/// Whether one of these command lines runs a step of this folder: from a window of the wizard, or left by a launcher that was closed.
/// Steps 01 and 06 have no locks, so there is no other way to know.
pub fn a_step_runs(lines: &[String], root: &Path) -> bool {
    let files = FILES.map(|file| plain_path(&root.join(file).to_string_lossy()));
    lines.iter().map(|line| plain_path(line)).any(|line| files.iter().any(|file| line.contains(file)))
}
