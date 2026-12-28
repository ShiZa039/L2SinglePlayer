// The work of a launcher that was closed in the middle of it, by its record (setup_record.rs): the step still works, and the work goes on
// from where it is; or it has ended meanwhile, and its log says how; or the step works for somebody else, and its log is not opened.
// Here is only what is found, setup_job.rs does the rest.

use std::io::Read;
use std::path::{Path, PathBuf};
use std::time::{Duration, SystemTime};

use crate::hidden_step::{written, FailureKind, Going, Sought, StepFailure};
use crate::job_end::settle;
use crate::outside::Outside;
use crate::project_git;
use crate::setup_job::{AtWork, Fallen, JobEnd, JobResult};
use crate::setup_plan::{only_aside, runs_file, runs_of, JobKind, Order, StepFile, Stranger};
use crate::setup_progress::{Progress, StageState};
use crate::setup_record::{Clock, Record};
use crate::step_lock::is_held;
use crate::step_words::Said;
use crate::text::open_shared;

pub enum Found {
    /// `fallen` - what had failed beside the server before this step.
    Goes { progress: Box<Progress>, order: Order, step: AtWork, fallen: Option<Fallen> },
    /// `log` - of the last step.
    Over { end: JobEnd, log: Option<PathBuf>, record: Record },
    /// The step works, and not for this launcher: how the work of the record ended cannot be read yet.
    Elsewhere(Stranger),
    /// The step of the record has ended, and Windows does not tell whether somebody else runs the same one.
    Unknown,
}

pub fn look(root: &Path, record: Record, outside: &dyn Outside) -> Found {
    match outside.find_step(record.process) {
        Sought::Works(going) => goes(root, record, going),
        Sought::Closed => Found::Elsewhere(record.stranger()),
        Sought::Gone => match runs_elsewhere(root, record.run.step, outside) {
            Some(true) => Found::Elsewhere(record.stranger()),
            Some(false) => {
                let log = Some(root.join(record.run.step.log)).filter(|log| log.is_file());
                Found::Over { end: over(root, &record), log, record }
            }
            None => Found::Unknown,
        },
    }
}

/// The wizard may have begun the same step anew: it writes the log of the record, and a reader would make it lose a line. None - Windows
/// does not tell. The lock is for a step of the administrator, whose command line is closed to us; a step without one has no such file.
fn runs_elsewhere(root: &Path, step: &StepFile, outside: &dyn Outside) -> Option<bool> {
    let lines = outside.powershells().ok()?;
    Some(runs_file(&lines, root, step.file) || is_held(&root.join(step.log).with_extension("lock")))
}

/// The record has only the name of a stage that failed beside the server and was not waited for. Why it did, its log tells, unless somebody
/// has run that step since.
fn fallen(root: &Path, record: &Record) -> Option<Fallen> {
    let past = record.stages.iter().find(|past| past.state == StageState::Failed)?;
    let step = runs_of(&[past.id]).pop()?.step;
    // The record keeps whole milliseconds: the end may have been a part of one later.
    let ended = past.ended.map(|ended| ended + Duration::from_millis(1));
    let is_its_own = |time: SystemTime| past.begun.is_none_or(|begun| time >= begun) && ended.is_none_or(|ended| time <= ended);
    let log = Some(root.join(step.log)).filter(|log| written(log).is_some_and(is_its_own));
    let told = log.and_then(|log| Said::by(step, None, &log, &log).failure());
    Some(Fallen { stage: past.id, failure: told.unwrap_or_else(|| StepFailure::plain(FailureKind::Failed)) })
}

fn goes(root: &Path, record: Record, going: Box<dyn Going>) -> Found {
    let clock = Clock::now();
    let begun = clock.instant(record.step_begun()).min(clock.instant);
    let mut progress = record.progress(&clock);
    progress.begin(&record.run.stages, begun);
    let mut step = AtWork::new(root, &record.run, going, record.log_before);
    // Its words are not of this moment: a phase told of long ago has come far already.
    let said = written(&step.screen).map_or(begun, |time| clock.instant(time)).clamp(begun, clock.instant);
    progress.hear(&step.hear(), said);
    if only_aside([&record.run].into_iter().chain(&record.rest)) {
        progress.go_to_background();
    }
    let fallen = fallen(root, &record);
    let runs = [record.run].into_iter().chain(record.rest).collect();
    Found::Goes { progress: Box::new(progress), order: Order { kind: record.kind, look: None, asleep: false, runs }, step, fallen }
}

/// The step works no more: how the work ended. Nothing is begun from here - whether it goes on is for the player to say.
fn over(root: &Path, record: &Record) -> JobEnd {
    let step = record.run.step;
    let (screen, log) = (root.join(step.screen), root.join(step.log));
    // The last sign of life; its own end was seen by nobody.
    let signs = [written(&log).filter(|time| Some(*time) != record.log_before), written(&screen)];
    let last = signs.into_iter().flatten().max().unwrap_or(SystemTime::UNIX_EPOCH);
    // Only the spans count here, and an Instant of long ago may not be possible: the clock begins with the work.
    let clock = Clock { time: record.begun, ..Clock::now() };
    let begun = clock.instant(record.step_begun());
    let ended = clock.instant(last).max(begun);
    let mut progress = record.progress(&clock);
    progress.begin(&record.run.stages, begun);
    let mut words = Vec::new();
    if let Ok(mut screen) = open_shared(&screen) {
        // What was read before an error is kept.
        let _ = screen.read_to_end(&mut words);
    }
    progress.hear(&words, ended);
    let result = match Said::by(step, record.log_before, &log, &screen) {
        Said::Finished => {
            progress.end(ended);
            match record.rest.first() {
                Some(next) => JobResult::Broken { stage: next.stages[0] },
                None => {
                    let changed = || project_git::look(root).sha().map(str::to_string) != record.commit;
                    JobResult::Done { changed: record.kind == JobKind::Install || changed() }
                }
            }
        }
        said => {
            let stage = progress.stage_id().unwrap_or(record.run.stages[0]);
            match said.failure() {
                Some(failure) => {
                    progress.fail(ended);
                    JobResult::Failed { stage, failure }
                }
                None => {
                    progress.break_off();
                    JobResult::Broken { stage }
                }
            }
        }
    };
    let (result, also) = settle(result, fallen(root, record));
    JobEnd { kind: record.kind, result, also, stages: progress.stages(ended), seconds: progress.seconds(ended) }
}
