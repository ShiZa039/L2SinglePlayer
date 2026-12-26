// Everything outside the project folder. The tests put their own in its place: they must neither see the real servers nor start
// anything.

use std::ffi::OsStr;
use std::io;
use std::path::Path;

use crate::folder_processes::{self, Process};
use crate::health::{self, Health};
use crate::hidden_step::{self, End, Going, Step};
use crate::launch;
use crate::local_http::{self, Answer, HttpError, Request};
use crate::memory::Program;
use crate::running::{self, Observed};
use crate::setup_plan::Run;
use crate::state::Places;
use crate::update_check::{self, GitEnd};
use crate::win;
use crate::win_memory::{self, Memory};

const POWERSHELL: &str = "powershell.exe";

pub trait Outside: Send + Sync {
    fn places(&self, root: &Path) -> Places;
    fn observe(&self) -> Observed;
    fn health(&self, port: u16) -> Health;
    /// None - Windows did not tell.
    fn memory(&self) -> Option<Memory>;
    /// Empty when Windows did not tell.
    fn programs(&self) -> Vec<Program>;
    fn wake(&self, root: &Path) -> io::Result<()>;
    fn play(&self, root: &Path) -> io::Result<()>;
    /// Waits for the end of the step.
    fn run_step(&self, root: &Path, step: &Step) -> io::Result<End>;
    /// Starts a step of the installation or of the update with its screen written to this file, and does not wait for it.
    fn start_step(&self, root: &Path, run: &Run, screen: &Path) -> io::Result<Box<dyn Going>>;
    /// The command lines of the powershell.exe at work; those closed to us are left out: a step runs under the same user.
    fn powershells(&self) -> io::Result<Vec<String>>;
    /// `inside` - about the project folder; else the folder is only where a Git may be.
    fn git(&self, root: &Path, inside: bool, args: &[&str]) -> GitEnd;
    /// An address in the browser or a folder in Explorer.
    fn open(&self, target: &OsStr) -> io::Result<()>;
    /// One request to the web server of the game server on 127.0.0.1 (module_api.rs builds it).
    fn module_api(&self, request: &Request) -> Result<Answer, HttpError>;
    /// The servers, the models and the consoles of this computer, of whatever folder.
    fn folder_processes(&self) -> io::Result<Vec<Process>>;
    /// Ends this very process; Ok also when it is there no more.
    fn end_process(&self, process: &Process) -> io::Result<()>;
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

    fn memory(&self) -> Option<Memory> {
        win_memory::memory().ok()
    }

    fn programs(&self) -> Vec<Program> {
        win_memory::programs().unwrap_or_default()
    }

    fn wake(&self, root: &Path) -> io::Result<()> {
        launch::wake(root)
    }

    fn play(&self, root: &Path) -> io::Result<()> {
        launch::play(root)
    }

    fn run_step(&self, root: &Path, step: &Step) -> io::Result<End> {
        hidden_step::run(root, step)
    }

    fn start_step(&self, root: &Path, run: &Run, screen: &Path) -> io::Result<Box<dyn Going>> {
        Ok(Box::new(hidden_step::start(root, run.step.file, &run.args, screen)?))
    }

    fn powershells(&self) -> io::Result<Vec<String>> {
        let list = win::processes()?;
        let ours = list.iter().filter(|process| process.name.eq_ignore_ascii_case(POWERSHELL));
        Ok(ours.filter_map(|process| win::command_line(process.pid).ok().flatten()).collect())
    }

    fn git(&self, root: &Path, inside: bool, args: &[&str]) -> GitEnd {
        update_check::git(root, inside, args)
    }

    fn open(&self, target: &OsStr) -> io::Result<()> {
        launch::open(target, None)
    }

    fn module_api(&self, request: &Request) -> Result<Answer, HttpError> {
        local_http::send(request)
    }

    fn folder_processes(&self) -> io::Result<Vec<Process>> {
        folder_processes::list()
    }

    fn end_process(&self, process: &Process) -> io::Result<()> {
        folder_processes::end(process)
    }
}
