// Whether the launcher itself has a newer version: the list of the releases of the main repository on GitHub, asked for by the curl.exe
// of Windows. It is the only request here, nothing of this computer goes with it, and no release is downloaded: the player does it in the
// browser. Not one word of the answer is shown or opened as it came - only the numbers of the versions, taken apart and put together anew.
// Which of the two numbers is news for this folder is decided by the page (src\launcherRelease.ts).

use std::ffi::OsStr;
use std::process::Command;
use std::time::Duration;

use serde::{Deserialize, Serialize};
use serde_json::Value;

use crate::outside::Outside;
use crate::project::{one_question, Inspector};
use crate::update_check::{last_line, run, ProgramEnd};
use crate::win;

pub const RELEASES: &str = "https://api.github.com/repos/ViacheslavNechyporenko/L2SinglePlayer/releases?per_page=30";
const PAGE: &str = "https://github.com/ViacheslavNechyporenko/L2SinglePlayer/releases/tag/";
/// Other releases of the repository are none of ours.
const TAG: &str = "launcher-v";
/// installer\build_setup.ps1 makes it.
pub const SETUP_FILE: &str = "L2SinglePlayer-setup.exe";
const UPLOADED: &str = "uploaded";
/// curl ends by itself after 20 seconds; this is for one that does not.
const LIMIT: Duration = Duration::from_secs(25);
/// "-q" is good only as the first one: the .curlrc of the player is not for us. There is no "-L": whoever sends us elsewhere is not followed.
/// The code of the answer goes on a line of its own after it.
pub const ARGS: [&str; 14] = [
    "-q",
    "-sS",
    "--proto",
    "=https",
    "--connect-timeout",
    "10",
    "--max-time",
    "20",
    "--user-agent",
    "L2SinglePlayer-launcher",
    "--header",
    "Accept: application/vnd.github+json",
    "--write-out",
    "\\n%{http_code}",
];

/// A trial version goes before the release of the same number, as semver has it.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
enum Stage {
    Beta(u32),
    Release,
}

/// "0.2.0" or "0.2.0-beta.1". The order of the fields is the order of the versions.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
pub struct Number {
    major: u32,
    minor: u32,
    patch: u32,
    stage: Stage,
}

impl Number {
    pub fn parse(text: &str) -> Option<Self> {
        let (numbers, stage) = match text.split_once('-') {
            None => (text, Stage::Release),
            Some((numbers, rest)) => (numbers, Stage::Beta(part(rest.strip_prefix("beta.")?).filter(|beta| *beta > 0)?)),
        };
        let mut parts = numbers.split('.').map(part);
        let number = Self { major: parts.next()??, minor: parts.next()??, patch: parts.next()??, stage };
        parts.next().is_none().then_some(number)
    }
}

impl std::fmt::Display for Number {
    fn fmt(&self, to: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(to, "{}.{}.{}", self.major, self.minor, self.patch)?;
        match self.stage {
            Stage::Beta(beta) => write!(to, "-beta.{beta}"),
            Stage::Release => Ok(()),
        }
    }
}

/// No sign, no zeros before it: the number put together again must be the same text.
fn part(text: &str) -> Option<u32> {
    let plain = text.len() <= 9 && text.bytes().all(|byte| byte.is_ascii_digit()) && (text == "0" || !text.starts_with('0'));
    plain.then(|| text.parse().ok()).flatten()
}

pub fn page_of(number: Number) -> String {
    format!("{PAGE}{TAG}{number}")
}

/// What is taken of a release (docs.github.com, "List releases"). One of another shape is not ours.
#[derive(Deserialize)]
struct Release {
    tag_name: String,
    draft: bool,
    prerelease: bool,
    assets: Vec<Asset>,
}

#[derive(Deserialize)]
struct Asset {
    name: String,
    state: String,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum ReleaseAnswer {
    Answered,
    /// This Windows has no curl.exe.
    NoCurl,
    /// `details` - the words of curl, if there were any.
    NoAnswer,
    /// GitHub answered something else: too many questions, no such repository. `details` - the code of the answer.
    Refused,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct LauncherAnswer {
    pub kind: ReleaseAnswer,
    /// The last version for everybody and the last one for trial; None - there is none.
    pub release: Option<String>,
    pub trial: Option<String>,
    pub details: Option<String>,
}

impl LauncherAnswer {
    fn silent(kind: ReleaseAnswer, details: Option<String>) -> Self {
        Self { kind, release: None, trial: None, details }
    }
}

/// None - it is no list of releases at all.
fn numbers(body: &str) -> Option<(Option<Number>, Option<Number>)> {
    let list: Vec<Value> = serde_json::from_str(body).ok()?;
    let ours = list.into_iter().filter_map(|value| serde_json::from_value::<Release>(value).ok()).filter_map(|release| {
        let ready = release.assets.iter().any(|asset| asset.name == SETUP_FILE && asset.state == UPLOADED);
        let number = Number::parse(release.tag_name.strip_prefix(TAG)?)?;
        (ready && !release.draft).then_some((number, release.prerelease || number.stage != Stage::Release))
    });
    let (trials, releases): (Vec<_>, Vec<_>) = ours.partition(|(_, trial)| *trial);
    let last = |list: Vec<(Number, bool)>| list.into_iter().map(|(number, _)| number).max();
    Some((last(releases), last(trials)))
}

pub fn check(outside: &dyn Outside) -> LauncherAnswer {
    let out = match outside.curl(&[&ARGS[..], &[RELEASES]].concat()) {
        ProgramEnd::Absent => return LauncherAnswer::silent(ReleaseAnswer::NoCurl, None),
        ProgramEnd::TimedOut => return LauncherAnswer::silent(ReleaseAnswer::NoAnswer, None),
        ProgramEnd::Code { code: 0, out, .. } => out,
        ProgramEnd::Code { err, .. } => return LauncherAnswer::silent(ReleaseAnswer::NoAnswer, last_line(&err)),
    };
    let (body, code) = out.rsplit_once('\n').unwrap_or_default();
    match (code.trim(), numbers(body)) {
        ("200", Some((release, trial))) => LauncherAnswer {
            kind: ReleaseAnswer::Answered,
            release: release.map(|number| number.to_string()),
            trial: trial.map(|number| number.to_string()),
            details: None,
        },
        (code, _) => LauncherAnswer::silent(ReleaseAnswer::Refused, code.parse::<u16>().ok().map(|code| format!("HTTP {code}"))),
    }
}

/// Only the one of Windows: a curl.exe in PATH may be anybody's.
pub fn curl(args: &[&str]) -> ProgramEnd {
    let end = win::system_folder().and_then(|folder| {
        let mut command = Command::new(folder.join("curl.exe"));
        command.args(args).current_dir(folder);
        run(command, LIMIT)
    });
    end.unwrap_or(ProgramEnd::Absent)
}

impl Inspector {
    /// Whatever the folder is, and also when there is none: the launcher is a program of its own.
    pub fn check_launcher(&self) -> LauncherAnswer {
        one_question(&self.launcher, || check(&*self.outside))
    }

    pub fn open_launcher_page(&self, version: &str) -> Result<(), String> {
        let number = Number::parse(version).ok_or("notAVersion")?;
        self.outside.open(OsStr::new(&page_of(number))).map_err(|error| error.to_string())
    }
}
