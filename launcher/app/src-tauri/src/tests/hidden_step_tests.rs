// A step without a window: small scripts of the test, run by the real Windows PowerShell.

use std::fs;
use std::time::{Duration, Instant};

use super::TempDir;
use crate::hidden_step::{run, End, Step};
use crate::win;

const FILE: &str = r"setup\step.ps1";
const ENOUGH: Duration = Duration::from_secs(60);

fn step(limit: Duration, args: &[&str]) -> Step {
    Step { file: FILE, args: args.iter().map(|one| one.to_string()).collect(), limit }
}

#[test]
fn arguments_the_code_and_a_question() {
    let temp = TempDir::new();
    // Read-Host with a closed input gets an empty answer instead of waiting for one.
    temp.file(
        FILE,
        "param([int]$Gb, [switch]$Undo)\n\
         $name = \"$(Read-Host 'Name')\".Trim()\n\
         [IO.File]::WriteAllText((Join-Path (Split-Path -Parent $PSScriptRoot) 'out.txt'), \"$Gb $Undo [$name]\")\n\
         exit 7\n",
    );
    assert_eq!(run(temp.path(), &step(ENOUGH, &["-Gb", "12"])).unwrap(), End::Code(7));
    assert_eq!(fs::read_to_string(temp.path().join("out.txt")).unwrap(), "12 False []");
    assert_eq!(run(temp.path(), &step(ENOUGH, &["-Undo"])).unwrap(), End::Code(7));
    assert_eq!(fs::read_to_string(temp.path().join("out.txt")).unwrap(), "0 True []");
}

#[test]
fn a_step_that_hangs_is_stopped() {
    let temp = TempDir::new();
    temp.file(FILE, "[IO.File]::WriteAllText(\"$PSScriptRoot\\pid.txt\", \"$PID\")\nStart-Sleep -Seconds 120\n");
    let started = Instant::now();
    assert_eq!(run(temp.path(), &step(Duration::from_secs(5), &[])).unwrap(), End::TimedOut);
    assert!(started.elapsed() < Duration::from_secs(20));
    // It is gone, not left behind.
    let pid: u32 = fs::read_to_string(temp.path().join(r"setup\pid.txt")).unwrap().parse().unwrap();
    assert!(!win::process_names().unwrap().get(&pid).is_some_and(|name| name.eq_ignore_ascii_case("powershell.exe")));
}

#[test]
fn powershell_is_taken_from_windows() {
    let system = win::system_folder().unwrap();
    assert!(system.is_absolute() && system.join(r"WindowsPowerShell\v1.0\powershell.exe").is_file(), "{system:?}");
}
